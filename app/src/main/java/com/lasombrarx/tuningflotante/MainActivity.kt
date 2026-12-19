package com.lasombrarx.tuningflotante

import android.Manifest
import android.app.Activity
import android.content.res.ColorStateList
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    companion object {
        const val WOMPI_URL = "https://checkout.wompi.co/l/VPOS_BFAw2C"
        const val TIKTOK_URL = "https://www.tiktok.com/@la_sombrarx"
        const val TIKTOK_HANDLE = "@la_sombrarx"
        const val CREATOR = "LaSombraRX"
    }

    private lateinit var root: FrameLayout
    private var screen = "start"
    private var pendingEnable = false
    private var syncing = false
    private var mainSwitch: Switch? = null
    private var statusLabel: TextView? = null

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "enabled") runOnUiThread { syncSwitch() }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        root.setOnApplyWindowInsetsListener { v, ins ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars())
                top = b.top
                bottom = b.bottom
            } else {
                top = ins.systemWindowInsetTop
                bottom = ins.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottom)
            ins
        }
        setContentView(root)
        render()
    }

    override fun onResume() {
        super.onResume()
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefListener)
        if (pendingEnable) {
            pendingEnable = false
            if (Settings.canDrawOverlays(this)) startOverlay()
        }
        if (screen == "settings") render() else syncSwitch()
    }

    override fun onPause() {
        super.onPause()
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefListener)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (screen) {
            "settings", "gift" -> go("main")
            "howto" -> go("start")
            else -> super.onBackPressed()
        }
    }

    // ------------------------------------------------------------------
    // Navegación y render
    // ------------------------------------------------------------------

    private fun go(name: String) {
        screen = name
        render()
    }

    @Suppress("DEPRECATION")
    private fun render() {
        val p = Pal.get(this)
        root.setBackgroundColor(p.bg)
        window.statusBarColor = p.bg
        window.navigationBarColor = p.bg
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (p.light) mask else 0, mask)
        }
        root.removeAllViews()
        mainSwitch = null
        statusLabel = null
        val v = when (screen) {
            "main" -> mainScreen(p)
            "settings" -> settingsScreen(p)
            "gift" -> giftScreen(p)
            "howto" -> howtoScreen(p)
            else -> startScreen(p)
        }
        root.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // ------------------------------------------------------------------
    // Piezas de UI
    // ------------------------------------------------------------------

    private fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }

    private fun header(p: Palette, title: String, back: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(12), dp(16), dp(8))
        }
        val b = label("←", 26f, p.accent, true).apply {
            setPadding(dp(12), dp(4), dp(16), dp(4))
            setOnClickListener { go(back) }
        }
        row.addView(b)
        row.addView(label(title, 20f, p.text, true))
        return row
    }

    private fun card(p: Palette, title: String?): LinearLayout {
        val c = column().apply {
            background = roundRect(p.surface, dp(18).toFloat(), p.stroke, dp(1))
            setPadding(dp(16), dp(14), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
        }
        if (title != null) {
            c.addView(label(title.uppercase(), 12f, p.accent, true).apply {
                setPadding(0, 0, 0, dp(8))
            })
        }
        return c
    }

    private fun scrollScreen(p: Palette, title: String, back: String, build: (LinearLayout) -> Unit): View {
        val outer = column()
        outer.addView(header(p, title, back))
        val body = column().apply { setPadding(dp(16), dp(8), dp(16), dp(24)) }
        build(body)
        val sv = ScrollView(this)
        sv.addView(body)
        outer.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return outer
    }

    private fun circleBtn(p: Palette, text: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(p.text)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(p.surface)
                setStroke(dp(2), p.accent)
            }
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(10) }
            setOnClickListener { onClick() }
        }

    private fun optionRow(p: Palette, options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { i, t ->
            val on = i == selected
            val chip = TextView(this).apply {
                text = t
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (on) p.onAccent else p.text)
                background = if (on) {
                    gradientRect(p.accent, p.accent2, dp(12).toFloat())
                } else {
                    roundRect(p.surface2, dp(12).toFloat())
                }
                setPadding(dp(6), dp(12), dp(6), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    marginEnd = if (i < options.size - 1) dp(6) else 0
                }
                setOnClickListener { onPick(i) }
            }
            row.addView(chip)
        }
        return row
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir el enlace", Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------------
    // Pantalla de inicio
    // ------------------------------------------------------------------

    private fun startScreen(p: Palette): View {
        val col = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
        }
        col.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = roundRect(0x00000000, dp(36).toFloat())
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        col.addView(logo, LinearLayout.LayoutParams(dp(190), dp(190)).apply { bottomMargin = dp(18) })
        col.addView(label("TUNING", 40f, p.accent, true).apply { gravity = Gravity.CENTER })
        col.addView(label("FLOTANTE", 40f, p.accent2, true).apply { gravity = Gravity.CENTER })
        col.addView(
            label(
                "Tus diseños de Car Parking Multiplayer, flotando sobre cualquier app.",
                15f, p.sub
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, dp(36))
            }
        )
        col.addView(neonButton("▶   Iniciar", p) { go("main") }, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(
            ghostButton("Cómo usar", p) { go("howto") },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        )
        col.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))
        col.addView(label("por $CREATOR  ·  v${BuildConfig.VERSION_NAME}", 13f, p.sub).apply {
            gravity = Gravity.CENTER
        })
        return col
    }

    // ------------------------------------------------------------------
    // Pantalla principal
    // ------------------------------------------------------------------

    private fun mainScreen(p: Palette): View {
        val col = column().apply { setPadding(dp(20), dp(16), dp(20), dp(20)) }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(label("Tuning Flotante", 22f, p.text, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(circleBtn(p, "🎁") { go("gift") })
        top.addView(circleBtn(p, "⚙") { go("settings") })
        col.addView(top)

        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val c = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundRect(p.surface, dp(24).toFloat(), p.accent, dp(2))
            setPadding(dp(24), dp(28), dp(24), dp(32))
        }
        c.addView(label("Ventana flotante", 22f, p.text, true).apply { gravity = Gravity.CENTER })
        val status = label("", 14f, p.sub).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(26))
        }
        c.addView(status)

        val sw = Switch(this).apply {
            scaleX = 1.6f
            scaleY = 1.6f
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(p.accent, p.sub))
            trackTintList = ColorStateList(
                states,
                intArrayOf((p.accent and 0x00FFFFFF) or 0x66000000, p.stroke)
            )
            setOnCheckedChangeListener { _, checked ->
                if (!syncing) {
                    if (checked) enableOverlay() else disableOverlay()
                }
            }
        }
        c.addView(sw, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dp(8) })
        center.addView(c, LinearLayout.LayoutParams(MATCH, WRAP))
        center.addView(
            label("Actívala y toca el círculo que aparece para pegar un enlace o elegir una imagen.", 13f, p.sub)
                .apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(18), dp(8), 0)
                }
        )
        col.addView(center, LinearLayout.LayoutParams(MATCH, 0, 1f))

        mainSwitch = sw
        statusLabel = status
        syncSwitch()
        return col
    }

    private fun syncSwitch() {
        val sw = mainSwitch ?: return
        val on = Prefs.enabled(this)
        syncing = true
        sw.isChecked = on
        syncing = false
        statusLabel?.text = if (on) "● Activa: toca el círculo flotante" else "○ Desactivada"
    }

    private fun enableOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            pendingEnable = true
            Toast.makeText(
                this,
                "Activa \"Mostrar sobre otras apps\" para Tuning Flotante y vuelve",
                Toast.LENGTH_LONG
            ).show()
            openOverlaySettings()
            return
        }
        startOverlay()
    }

    private fun openOverlaySettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir los ajustes", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startOverlay() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        }
        val i = Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_START)
        startForegroundService(i)
        Prefs.setEnabled(this, true)
        syncSwitch()
    }

    private fun disableOverlay() {
        stopService(Intent(this, OverlayService::class.java))
        Prefs.setEnabled(this, false)
        syncSwitch()
    }

    // ------------------------------------------------------------------
    // Configuración (engranaje)
    // ------------------------------------------------------------------

    private fun settingsScreen(p: Palette): View =
        scrollScreen(p, "Configuración", "main") { body ->
            val sizeNames = listOf("Pequeño", "Mediano", "Grande")

            val t = card(p, "Tema")
            t.addView(optionRow(p, listOf("Oscuro neón", "Claro"), if (Prefs.isDark(this)) 0 else 1) {
                Prefs.setDark(this, it == 0)
                render()
            })
            body.addView(t)

            val w = card(p, "Tamaño inicial de la ventana")
            w.addView(optionRow(p, sizeNames, Prefs.windowSize(this)) {
                Prefs.setWindowSize(this, it)
                render()
            })
            body.addView(w)

            val b = card(p, "Tamaño del círculo flotante")
            b.addView(optionRow(p, sizeNames, Prefs.bubbleSize(this)) {
                Prefs.setBubbleSize(this, it)
                render()
            })
            body.addView(b)

            val f = card(p, "Ajuste de imagen por defecto")
            f.addView(optionRow(p, listOf("Completa", "Llenar ventana"), if (Prefs.fillImage(this)) 1 else 0) {
                Prefs.setFillImage(this, it == 1)
                render()
            })
            body.addView(f)

            val perm = card(p, "Permisos")
            val granted = Settings.canDrawOverlays(this)
            perm.addView(
                label(
                    if (granted) "✓ Mostrar sobre otras apps: activo" else "✗ Mostrar sobre otras apps: desactivado",
                    14f, if (granted) p.accent else p.accent2, true
                )
            )
            if (!granted) {
                perm.addView(
                    neonButton("Activar permiso", p) { openOverlaySettings() },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
                )
            }
            body.addView(perm)

            val about = card(p, "Acerca de")
            about.addView(label("Tuning Flotante", 16f, p.text, true))
            about.addView(label("Creador: $CREATOR", 14f, p.sub).apply { setPadding(0, dp(4), 0, 0) })
            about.addView(label("Versión ${BuildConfig.VERSION_NAME}", 14f, p.sub).apply { setPadding(0, dp(2), 0, 0) })
            body.addView(about)

            body.addView(
                label("Los cambios de tamaño se aplican la próxima vez que abras la ventana flotante.", 12f, p.sub)
                    .apply { setPadding(dp(4), dp(4), dp(4), 0) }
            )
        }

    // ------------------------------------------------------------------
    // Caja de regalo
    // ------------------------------------------------------------------

    private fun giftScreen(p: Palette): View =
        scrollScreen(p, "Apoya el proyecto", "main") { body ->
            val donate = card(p, "Opcional")
            donate.addView(label("Dona al creador 🎁", 22f, p.text, true))
            donate.addView(
                label(
                    "¿Quieres que Tuning Flotante siga mejorando cada día? Puedes hacer una pequeña " +
                        "donación. No es obligatoria: es totalmente opcional y se agradece muchísimo.",
                    14f, p.sub
                ).apply { setPadding(0, dp(8), 0, dp(14)) }
            )
            donate.addView(neonButton("Donar ahora", p) { openUrl(WOMPI_URL) }, LinearLayout.LayoutParams(MATCH, WRAP))
            body.addView(donate)

            val follow = card(p, "Comunidad")
            follow.addView(label("Sigue a $CREATOR", 22f, p.text, true))
            follow.addView(
                label(
                    "Sígueme en mis redes y deja un comentario con tus ideas o sugerencias para " +
                        "mejorar la app. ¡Cada día la hacemos mejor!",
                    14f, p.sub
                ).apply { setPadding(0, dp(8), 0, dp(14)) }
            )
            follow.addView(
                ghostButton("TikTok  $TIKTOK_HANDLE", p) { openUrl(TIKTOK_URL) },
                LinearLayout.LayoutParams(MATCH, WRAP)
            )
            body.addView(follow)
        }

    // ------------------------------------------------------------------
    // Cómo usar
    // ------------------------------------------------------------------

    private fun howtoScreen(p: Palette): View =
        scrollScreen(p, "Cómo usar", "start") { body ->
            val steps = listOf(
                "Toca Iniciar y activa el interruptor \"Ventana flotante\".",
                "La primera vez Android pide el permiso \"Mostrar sobre otras apps\". Actívalo y vuelve a la app.",
                "Aparece un círculo flotante. Tócalo para abrir la ventana.",
                "Pega un enlace directo a una imagen (🔗) o elige una de tu galería (🖼).",
                "Mueve la ventana arrastrándola, cambia el tamaño con la esquina ◢ y ajusta la opacidad con el control deslizante.",
                "Usa 🔒 para bloquearla, ▢/▣ para el ajuste de la imagen, — para minimizar al círculo y ✕ para cerrarla.",
                "Para abrirla otra vez, vuelve a la app y activa el interruptor."
            )
            steps.forEachIndexed { i, s ->
                val c = card(p, "Paso ${i + 1}")
                c.addView(label(s, 15f, p.text))
                body.addView(c)
            }
        }
}
