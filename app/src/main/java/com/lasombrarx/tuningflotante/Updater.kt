package com.lasombrarx.tuningflotante

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Dirección del archivo que describe la última versión (se publica en GitHub Releases). */
object UpdateConfig {
    const val VERSION_URL =
        "https://github.com/pinguiIA/tuning-flotante/releases/latest/download/version.json"
}

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val mandatory: Boolean,
    val sha256: String,
    val changelog: String
)

sealed class CheckResult {
    class Available(val info: UpdateInfo) : CheckResult()
    class UpToDate(val latestName: String, val changelog: String) : CheckResult()
    class Failed(val reason: String) : CheckResult()
}

object Updater {

    private val ui = Handler(Looper.getMainLooper())

    class Download {
        @Volatile
        var cancelled = false
    }

    // ---- ¿Instalada desde Google Play? Entonces Play se encarga de actualizar. ----
    @Suppress("DEPRECATION")
    fun installedFromPlay(ctx: Context): Boolean {
        val installer = try {
            if (Build.VERSION.SDK_INT >= 30) {
                ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
            } else {
                ctx.packageManager.getInstallerPackageName(ctx.packageName)
            }
        } catch (_: Exception) {
            null
        }
        return installer == "com.android.vending"
    }

    // ---- Buscar actualización (en segundo plano; nunca bloquea ni lanza errores) ----
    fun check(ctx: Context, callback: (CheckResult) -> Unit) {
        Thread {
            val result = try {
                fetch()
            } catch (_: Exception) {
                CheckResult.Failed("No se pudo comprobar. Revisa tu conexión a internet.")
            }
            ui.post { callback(result) }
        }.start()
    }

    private fun fetch(): CheckResult {
        val conn = URL(UpdateConfig.VERSION_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Cache-Control", "no-cache")
            val code = conn.responseCode
            if (code !in 200..299) {
                return CheckResult.Failed("El servidor de actualizaciones no respondió (código $code).")
            }
            // El archivo es pequeño: se limita a 64 KB por seguridad.
            val raw = conn.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > 64 * 1024) return CheckResult.Failed("Respuesta no válida.")
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
            val j = JSONObject(raw)
            val info = UpdateInfo(
                versionCode = j.getInt("versionCode"),
                versionName = j.optString("versionName", "").ifBlank { j.getInt("versionCode").toString() },
                downloadUrl = j.getString("downloadUrl").trim(),
                mandatory = j.optBoolean("mandatory", false),
                sha256 = j.optString("sha256", "").trim().lowercase(),
                changelog = readChangelog(j)
            )
            if (info.versionCode <= BuildConfig.VERSION_CODE) {
                return CheckResult.UpToDate(info.versionName, info.changelog)
            }
            if (!info.downloadUrl.startsWith("https://")) {
                return CheckResult.Failed("La dirección de descarga no es segura.")
            }
            return CheckResult.Available(info)
        } finally {
            conn.disconnect()
        }
    }

    /** "changelog" puede ser una lista (["a","b"]) o un texto. Se muestra como lista con viñetas. */
    private fun readChangelog(j: JSONObject): String {
        val arr = j.optJSONArray("changelog")
        if (arr != null) {
            return (0 until arr.length()).map { arr.optString(it).trim() }
                .filter { it.isNotEmpty() }.joinToString("\n") { "• $it" }
        }
        return j.optString("changelog", "").trim()
    }

    // ---- Descargar + verificar ----
    fun updatesDir(ctx: Context): File = File(ctx.cacheDir, "updates").apply { mkdirs() }

    /**
     * Descarga el APK en segundo plano. [onProgress] recibe 0..100 (o -1 si se desconoce).
     * [onDone] recibe el archivo ya verificado o un mensaje de error.
     */
    fun download(
        ctx: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
        onVerifying: () -> Unit,
        onDone: (File?, String?) -> Unit
    ): Download {
        val app = ctx.applicationContext
        val handle = Download()
        Thread {
            var error: String? = null
            var file: File? = null
            try {
                val dir = updatesDir(app)
                dir.listFiles()?.forEach { it.delete() }
                val part = File(dir, "TuningFlotante-${info.versionCode}.part")
                val target = File(dir, "TuningFlotante-${info.versionCode}.apk")

                val conn = URL(info.downloadUrl).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 15000
                    conn.readTimeout = 20000
                    conn.instanceFollowRedirects = true
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("El servidor respondió con error ($code).")
                    val total = conn.contentLengthLong
                    var done = 0L
                    var lastPct = -2
                    conn.inputStream.use { input ->
                        FileOutputStream(part).use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                if (handle.cancelled) throw InterruptedException()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                if (pct != lastPct) {
                                    lastPct = pct
                                    ui.post { if (!handle.cancelled) onProgress(pct) }
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                ui.post { if (!handle.cancelled) onVerifying() }
                val problem = verify(app, part, info)
                if (problem != null) {
                    part.delete()
                    error = problem
                } else if (!part.renameTo(target)) {
                    error = "No se pudo guardar la actualización."
                } else {
                    file = target
                }
            } catch (_: InterruptedException) {
                error = "Descarga cancelada."
            } catch (e: java.net.UnknownHostException) {
                error = "Sin conexión a internet."
            } catch (e: java.net.SocketTimeoutException) {
                error = "La descarga tardó demasiado. Inténtalo de nuevo."
            } catch (e: IllegalStateException) {
                error = e.message ?: "No se pudo descargar la actualización."
            } catch (e: Exception) {
                error = "No se pudo descargar la actualización."
            }
            val f = file
            val err = error
            ui.post { if (!handle.cancelled || err != null) onDone(f, err) }
        }.start()
        return handle
    }

    /** Devuelve null si todo está bien, o un mensaje de error claro. */
    @Suppress("DEPRECATION")
    private fun verify(ctx: Context, apk: File, info: UpdateInfo): String? {
        // 1) Huella SHA-256
        if (info.sha256.length != 64) return "La actualización no trae huella de seguridad. No se instalará."
        val md = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        if (!hex.equals(info.sha256, ignoreCase = true)) {
            return "El archivo descargado está dañado (la huella SHA-256 no coincide)."
        }

        // 2) Es el paquete correcto y la versión esperada
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
        val pi = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: return "El archivo descargado no es un APK válido."
        if (pi.packageName != ctx.packageName) return "El archivo no corresponde a esta aplicación."
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
        if (code != info.versionCode) return "La versión del archivo no coincide con la anunciada."
        if (code <= BuildConfig.VERSION_CODE) return "Ya tienes esta versión o una más nueva."

        // 3) Misma firma que la app instalada (si no, Android rechazaría la instalación)
        val newSigs = signaturesOf(pi)
        if (newSigs != null) {
            val installed = pm.getPackageInfo(ctx.packageName, flags)
            val oldSigs = signaturesOf(installed)
            if (oldSigs != null && oldSigs.isNotEmpty() && newSigs != oldSigs) {
                return "La actualización está firmada con otra llave y Android no la aceptaría. " +
                    "Desinstala la app e instala la versión nueva una sola vez."
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun signaturesOf(pi: android.content.pm.PackageInfo): Set<String>? {
        val arr: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
            val si = pi.signingInfo ?: return null
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            pi.signatures
        }
        if (arr == null) return null
        return arr.map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    // ---- Instalar con el instalador oficial de Android (nunca en silencio) ----
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openUnknownSourcesSettings(act: Activity) {
        try {
            act.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}"))
            )
        } catch (_: Exception) {
            act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
    }

    fun install(act: Activity, apk: File): Boolean {
        return try {
            val uri = Uri.parse("content://${act.packageName}.updates/${apk.name}")
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            act.startActivity(i)
            true
        } catch (_: Exception) {
            false
        }
    }
}
