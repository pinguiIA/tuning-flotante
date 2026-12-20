package com.lasombrarx.tuningflotante

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * Ventana de actualización: muestra las novedades, descarga con progreso,
 * verifica el archivo y abre el instalador oficial de Android.
 */
class UpdateDialog(private val act: Activity, private val info: UpdateInfo) {

    private val p = Pal.get(act)
    private val dialog = Dialog(act)
    private var download: Updater.Download? = null
    private var readyFile: File? = null
    private var waitingPermission = false

    private lateinit var status: TextView
    private lateinit var bar: ProgressBar
    private lateinit var primary: TextView
    private lateinit var secondary: TextView

    val isShowing: Boolean get() = dialog.isShowing

    fun show() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(!info.mandatory)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener { download?.cancelled = true }

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg(Pal.get(act).let { if (it.light) it else it }, act.dp(24).toFloat(), act.dp(2), strong = true)
            // Fondo más opaco para que el texto se lea sobre cualquier pantalla
            background = roundRect(p.surface, act.dp(24).toFloat(), p.accent, act.dp(2))
            setPadding(act.dp(22), act.dp(22), act.dp(22), act.dp(18))
        }

        card.addView(act.label("¡Nueva actualización disponible!", 20f, p.text, true))

        val versions = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, act.dp(12), 0, act.dp(4))
        }
        versions.addView(chip("Instalada  ${BuildConfig.VERSION_NAME}", p.sub, p.surface2))
        versions.addView(act.label("  →  ", 16f, p.sub, true))
        versions.addView(chip("Nueva  ${info.versionName}", p.onAccent, null))
        card.addView(versions)

        if (info.mandatory) {
            card.addView(act.label("Esta actualización es obligatoria.", 13f, p.accent2, true).apply {
                setPadding(0, act.dp(6), 0, 0)
            })
        }

        card.addView(act.label("NOVEDADES", 12f, p.accent, true).apply {
            setPadding(0, act.dp(14), 0, act.dp(6))
        })
        val log = act.label(
            info.changelog.ifBlank { "Mejoras y correcciones." }, 14f, p.text
        )
        val sv = ScrollView(act).apply {
            background = roundRect(p.surface2, act.dp(12).toFloat())
            setPadding(act.dp(12), act.dp(10), act.dp(12), act.dp(10))
            addView(log)
        }
        card.addView(sv, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            // altura máxima aproximada: el ScrollView crece hasta 180dp
        })
        sv.post {
            val max = act.dp(180)
            if (sv.height > max) sv.layoutParams = sv.layoutParams.apply { height = max }
        }

        status = act.label("", 13f, p.sub).apply {
            setPadding(0, act.dp(12), 0, 0)
            visibility = View.GONE
        }
        card.addView(status)

        bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(p.accent)
            progressBackgroundTintList = ColorStateList.valueOf(p.stroke)
            visibility = View.GONE
        }
        card.addView(bar, LinearLayout.LayoutParams(MATCH, act.dp(10)).apply { topMargin = act.dp(8) })

        primary = act.neonButton("ACTUALIZAR AHORA", p) { onPrimary() }
        primary.pressFeedback()
        card.addView(primary, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = act.dp(16) })

        secondary = act.ghostButton("MÁS TARDE", p) { later() }
        secondary.pressFeedback()
        if (info.mandatory) secondary.visibility = View.GONE
        card.addView(secondary, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = act.dp(10) })

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((act.resources.displayMetrics.widthPixels * 0.92f).toInt(), WRAP)
            setDimAmount(0.7f)
        }
        // Aparece con un pequeño efecto de escala
        card.alpha = 0f
        card.scaleX = 0.92f
        card.scaleY = 0.92f
        dialog.show()
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
    }

    private fun chip(t: String, color: Int, bg: Int?): TextView =
        TextView(act).apply {
            text = t
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color)
            setPadding(act.dp(10), act.dp(6), act.dp(10), act.dp(6))
            background = if (bg != null) roundRect(bg, act.dp(10).toFloat())
            else gradientRect(p.accent, p.accent2, act.dp(10).toFloat())
        }

    private fun setStatus(t: String, error: Boolean = false) {
        status.visibility = View.VISIBLE
        status.text = t
        status.setTextColor(if (error) p.accent2 else p.sub)
    }

    private fun later() {
        Prefs.setLaterVersion(act, info.versionCode)
        dialog.dismiss()
    }

    private fun onPrimary() {
        val f = readyFile
        if (f != null) {
            installOrAskPermission(f)
        } else {
            startDownload()
        }
    }

    private fun startDownload() {
        primary.visibility = View.GONE
        secondary.visibility = View.GONE
        bar.visibility = View.VISIBLE
        bar.isIndeterminate = false
        bar.progress = 0
        setStatus("Descargando… 0%")
        download = Updater.download(
            act, info,
            onProgress = { pct ->
                if (pct < 0) {
                    bar.isIndeterminate = true
                    setStatus("Descargando…")
                } else {
                    bar.isIndeterminate = false
                    bar.progress = pct
                    setStatus("Descargando… $pct%")
                }
            },
            onVerifying = {
                bar.isIndeterminate = true
                setStatus("Verificando el archivo…")
            },
            onDone = { file, error ->
                bar.isIndeterminate = false
                if (file == null) {
                    bar.visibility = View.GONE
                    setStatus(error ?: "No se pudo descargar la actualización.", error = true)
                    primary.text = "REINTENTAR"
                    primary.visibility = View.VISIBLE
                    if (!info.mandatory) secondary.visibility = View.VISIBLE
                } else {
                    readyFile = file
                    bar.progress = 100
                    installOrAskPermission(file)
                }
            }
        )
    }

    private fun installOrAskPermission(file: File) {
        if (!Updater.canInstall(act)) {
            waitingPermission = true
            setStatus(
                "Listo para instalar. Android necesita que permitas a Tuning Flotante instalar " +
                    "actualizaciones: toca el botón, activa \"Permitir de esta fuente\" y vuelve aquí."
            )
            primary.text = "ABRIR AJUSTES"
            primary.visibility = View.VISIBLE
            primary.setOnClickListener { Updater.openUnknownSourcesSettings(act) }
            if (!info.mandatory) secondary.visibility = View.VISIBLE
            return
        }
        waitingPermission = false
        setStatus("Abriendo el instalador de Android… confirma para actualizar.")
        primary.setOnClickListener { onPrimary() }
        if (Updater.install(act, file)) {
            primary.text = "INSTALAR DE NUEVO"
        } else {
            setStatus("No se pudo abrir el instalador.", error = true)
            primary.text = "REINTENTAR"
        }
        primary.visibility = View.VISIBLE
        if (!info.mandatory) secondary.visibility = View.VISIBLE
    }

    /** Se llama desde onResume de la actividad: si ya dio el permiso, continúa solo. */
    fun onResume() {
        val f = readyFile
        if (waitingPermission && f != null && Updater.canInstall(act)) installOrAskPermission(f)
    }

    fun dismiss() {
        download?.cancelled = true
        if (dialog.isShowing) dialog.dismiss()
    }
}
