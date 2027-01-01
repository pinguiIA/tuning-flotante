package com.lasombrarx.tuningflotante

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File

/** Destino de un archivo que se está grabando. */
class OutTarget(
    val name: String,
    val video: Boolean,
    val uri: Uri?,                       // Android 10+ (MediaStore)
    val pfd: ParcelFileDescriptor?,
    val file: File?                      // Android 8 y 9
)

class RecItem(val uri: Uri, val name: String, val size: Long, val dateMs: Long, val durationMs: Long)

/** Guardado y lectura de grabaciones en la carpeta "TuningFlotante" (MediaStore). */
object MediaOut {
    const val FOLDER = "TuningFlotante"

    /** Android 8 y 9 necesitan el permiso clásico de almacenamiento; Android 10+ no. */
    fun needsLegacyStoragePermission(c: Context): Boolean =
        Build.VERSION.SDK_INT < 29 &&
            c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    private fun legacyDir(c: Context, video: Boolean): File {
        val type = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC
        val pub = File(Environment.getExternalStoragePublicDirectory(type), FOLDER)
        if (c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
            (pub.isDirectory || pub.mkdirs())
        ) return pub
        val priv = File(c.getExternalFilesDir(type) ?: c.filesDir, FOLDER)
        priv.mkdirs()
        return priv
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 2
        while (f.exists()) { f = File(dir, "${base}_$i$ext"); i++ }
        return f
    }

    private fun collection(video: Boolean): Uri =
        if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

    private fun relPath(video: Boolean) =
        (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC) + "/" + FOLDER

    /** Crea el archivo vacío (marcado como "pendiente" en Android 10+) y lo deja abierto para escribir. */
    fun create(c: Context, name: String, video: Boolean): OutTarget {
        val mime = if (video) "video/mp4" else "audio/mp4"
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath(video))
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = c.contentResolver.insert(collection(video), v)
                ?: throw IllegalStateException("No se pudo crear el archivo en el almacenamiento")
            val pfd = c.contentResolver.openFileDescriptor(uri, "rw")
            if (pfd == null) {
                c.contentResolver.delete(uri, null, null)
                throw IllegalStateException("No se pudo abrir el archivo para escribir")
            }
            return OutTarget(name, video, uri, pfd, null)
        }
        val f = uniqueFile(legacyDir(c, video), name)
        return OutTarget(f.name, video, null, null, f)
    }

    /** Tamaño actual del archivo en escritura (0 si no se puede saber). */
    fun sizeOf(t: OutTarget): Long = try {
        t.pfd?.statSize ?: t.file?.length() ?: 0L
    } catch (_: Exception) { 0L }

    /** Cierra y deja el archivo visible. Devuelve su Uri si existe. */
    fun finish(c: Context, t: OutTarget): Uri? {
        try { t.pfd?.close() } catch (_: Exception) {}
        if (t.uri != null) {
            val v = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            c.contentResolver.update(t.uri, v, null, null)
            return t.uri
        }
        val f = t.file ?: return null
        MediaScannerConnection.scanFile(
            c, arrayOf(f.absolutePath), arrayOf(if (t.video) "video/mp4" else "audio/mp4"), null
        )
        return Uri.fromFile(f)
    }

    /** Borra un archivo a medio grabar (corto, vacío o con error). */
    fun discard(c: Context, t: OutTarget) {
        try { t.pfd?.close() } catch (_: Exception) {}
        try {
            if (t.uri != null) c.contentResolver.delete(t.uri, null, null)
            t.file?.delete()
        } catch (_: Exception) {}
    }

    /** Copia un audio ya grabado (archivo temporal) a Música/TuningFlotante. Devuelve el nombre final. */
    fun saveAudioFrom(c: Context, src: File, name: String): String {
        val t = create(c, name, video = false)
        try {
            val out: java.io.OutputStream = if (t.pfd != null)
                java.io.FileOutputStream(t.pfd.fileDescriptor)
            else java.io.FileOutputStream(t.file!!)
            out.use { o -> src.inputStream().use { it.copyTo(o) } }
            if (sizeOf(t) <= 0L) throw IllegalStateException("El archivo quedó vacío")
        } catch (e: Exception) {
            discard(c, t)
            throw e
        }
        finish(c, t)
        return t.name
    }

    /** Copia un archivo a un destino elegido por la persona (selector de archivos). */
    fun copyToUri(c: Context, src: File, dest: Uri) {
        val out = c.contentResolver.openOutputStream(dest, "w")
            ?: throw IllegalStateException("No se pudo abrir el destino")
        out.use { o -> src.inputStream().use { it.copyTo(o) } }
    }

    /** Lista lo grabado por la app (videos o audios), lo más nuevo primero. */
    fun list(c: Context, video: Boolean): List<RecItem> {
        val out = ArrayList<RecItem>()
        val dur = if (video) MediaStore.Video.Media.DURATION else MediaStore.Audio.Media.DURATION
        val proj = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED, dur
        )
        val (sel, args) = if (Build.VERSION.SDK_INT >= 29)
            Pair("${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf(relPath(video) + "%"))
        else
            Pair("${MediaStore.MediaColumns.DATA} LIKE ?", arrayOf("%/$FOLDER/%"))
        try {
            c.contentResolver.query(
                collection(video), proj, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { cur ->
                while (cur.moveToNext()) {
                    val size = cur.getLong(2)
                    if (size <= 0L) continue
                    out.add(
                        RecItem(
                            ContentUris.withAppendedId(collection(video), cur.getLong(0)),
                            cur.getString(1) ?: "?", size, cur.getLong(3) * 1000L, cur.getLong(4)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** true si se borró. */
    fun delete(c: Context, uri: Uri): Boolean = try {
        c.contentResolver.delete(uri, null, null) > 0
    } catch (_: Exception) { false }
}
