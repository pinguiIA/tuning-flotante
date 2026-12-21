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
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.animation.ValueAnimator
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
        private var splashShown = false
        private var checkedThisSession = false
    }

    private lateinit var root: FrameLayout
    private var screen = if (splashShown) "start" else "splash"
    private val ui = Handler(Looper.getMainLooper())
    private var updateDialog: UpdateDialog? = null
    private var updateStatus: TextView? = null
    private var glow: View? = null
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
        if (screen == "splash") {
            splashShown = true
            ui.postDelayed({ if (screen == "splash") go("start") }, 1300)
        }
        autoCheckUpdates()
        UpdateNotifier.schedule(this)
        handleUpdateIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
    }

    /** Si la persona tocó la notificación, se muestra el aviso de actualización directamente. */
    private fun handleUpdateIntent(i: Intent?) {
        if (i?.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATE, false) != true) return
        i.removeExtra(UpdateNotifier.EXTRA_OPEN_UPDATE)
        UpdateNotifier.clearNotification(this)
        autoCheckUpdates(force = true)
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        updateDialog?.dismiss()
        updateDialog = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefListener)
        if (pendingEnable) {
            pendingEnable = false
            if (Settings.canDrawOverlays(this)) startOverlay()
        }
        if (screen == "settings") render() else syncSwitch()
        updateDialog?.onResume()
    }

    override fun onPause() {
        super.onPause()
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefListener)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (screen) {
            "settings", "gift" -> go("main")
            "howto" -> go(if (screenBeforeHowto == "main") "main" else "start")
            else -> super.onBackPressed()
        }
    }

    // ------------------------------------------------------------------
    // Navegación y render
    // ------------------------------------------------------------------

    private fun go(name: String) {
        if (name == "howto") screenBeforeHowto = screen
        screen = name
        if (name == "main") askNotificationPermissionOnce()
        render()
    }

    @Suppress("DEPRECATION")
    private fun render() {
        val p = Pal.get(this)
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(p.bg, if (p.light) 0xFFE4E9FA.toInt() else 0xFF150F33.toInt())
        )
        window.statusBarColor = p.bg
        window.navigationBarColor = if (p.light) 0xFFE4E9FA.toInt() else 0xFF150F33.toInt()
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (p.light) mask else 0, mask)
        }
        root.removeAllViews()
        mainSwitch = null
        statusLabel = null
        updateStatus = null
        glow = null
        root.addView(WaveView(this, p), FrameLayout.LayoutParams(MATCH, MATCH))
        val v = when (screen) {
            "splash" -> splashScreen(p)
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
            pressFeedback()
        }
        row.addView(b)
        row.addView(label(title, 20f, p.text, true))
        return row
    }

    private fun card(p: Palette, title: String?): LinearLayout {
        val c = column().apply {
            background = glassBg(p, dp(20).toFloat(), dp(1))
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
        staggerIn(body)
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
                setColor(withAlpha(p.surface, 0xCC))
                setStroke(dp(2), p.accent)
            }
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(10) }
            setOnClickListener { onClick() }
            pressFeedback()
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
                    roundRect(withAlpha(p.surface2, 0xCC), dp(12).toFloat())
                }
                setPadding(dp(6), dp(12), dp(6), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    marginEnd = if (i < options.size - 1) dp(6) else 0
                }
                setOnClickListener { onPick(i) }
                pressFeedback()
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

    private fun logoView(sizeDp: Int): ImageView = ImageView(this).apply {
        setImageResource(R.drawable.logo)
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = roundRect(0x00000000, dp(sizeDp / 5).toFloat())
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        clipToOutline = true
    }

    // ------------------------------------------------------------------
    // Bienvenida (animada, ~1.3 s) e inicio
    // ------------------------------------------------------------------

    private fun splashScreen(p: Palette): View {
        val col = column().apply {
            gravity = Gravity.CENTER
            setOnClickListener { if (screen == "splash") go("start") }   // se puede saltar
        }
        val halo = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(150).toFloat()
                colors = intArrayOf(withAlpha(p.accent, 0x66), withAlpha(p.accent2, 0x00))
            }
            alpha = 0f
        }
        val frame = FrameLayout(this)
        frame.addView(halo, FrameLayout.LayoutParams(dp(300), dp(300), Gravity.CENTER))
        val logo = logoView(170)
        frame.addView(logo, FrameLayout.LayoutParams(dp(170), dp(170), Gravity.CENTER))
        col.addView(frame, LinearLayout.LayoutParams(dp(300), dp(300)))
        val t1 = label("TUNING", 34f, p.accent, true).apply { gravity = Gravity.CENTER; alpha = 0f }
        val t2 = label("FLOTANTE", 34f, p.accent2, true).apply { gravity = Gravity.CENTER; alpha = 0f }
        col.addView(t1)
        col.addView(t2)

        logo.alpha = 0f
        logo.scaleX = 0.7f
        logo.scaleY = 0.7f
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(520)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
        halo.animate().alpha(1f).setStartDelay(150).setDuration(600).start()
        t1.animate().alpha(1f).setStartDelay(350).setDuration(400).start()
        t2.animate().alpha(1f).setStartDelay(480).setDuration(400).start()
        return col
    }

    private fun startScreen(p: Palette): View {
        val col = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
        }
        col.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))
        col.addView(logoView(190), LinearLayout.LayoutParams(dp(190), dp(190)).apply { bottomMargin = dp(18) })
        col.addView(label("TUNING", 40f, p.accent, true).apply { gravity = Gravity.CENTER })
        col.addView(label("FLOTANTE", 40f, p.accent2, true).apply { gravity = Gravity.CENTER })
        col.addView(
            label("Tu referencia, siempre a la vista.", 15f, p.sub).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, dp(36))
            }
        )
        col.addView(neonButton("▶   Iniciar", p) { go("main") }.apply { pressFeedback() }, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(
            ghostButton("Cómo usar", p) { go("howto") }.apply { pressFeedback() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) }
        )
        col.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))
        col.addView(label("por $CREATOR  ·  v${BuildConfig.VERSION_NAME}", 13f, p.sub).apply {
            gravity = Gravity.CENTER
        })
        staggerIn(col)
        return col
    }

    // ------------------------------------------------------------------
    // Pantalla principal: centro de control
    // ------------------------------------------------------------------

    private fun mainScreen(p: Palette): View {
        val outer = column()
        val col = column().apply { setPadding(dp(20), dp(12), dp(20), dp(20)) }

        // Encabezado: logo + nombre + frase, con regalo y engranaje
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(logoView(52), LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(12) })
        val names = column()
        names.addView(label("Tuning Flotante", 21f, p.text, true))
        names.addView(label("Tu referencia, siempre a la vista", 12f, p.sub))
        top.addView(names, LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(circleBtn(p, "🎁") { go("gift") })
        top.addView(circleBtn(p, "⚙") { go("settings") })
        col.addView(top)

        // Tarjeta principal
        val c = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = glassBg(p, dp(26).toFloat(), dp(2), strong = true)
            setPadding(dp(20), dp(20), dp(20), dp(22))
        }
        // Ventana flotante ilustrada con el auto dentro
        val art = FrameLayout(this).apply {
            background = roundRect(withAlpha(p.bg, 0x99), dp(18).toFloat(), withAlpha(p.accent, 0xAA), dp(2))
        }
        val g = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(130).toFloat()
                colors = intArrayOf(withAlpha(p.accent2, 0x55), withAlpha(p.accent, 0x00))
            }
            alpha = 0.35f
        }
        art.addView(g, FrameLayout.LayoutParams(MATCH, MATCH))
        art.addView(CarView(this, p), FrameLayout.LayoutParams(MATCH, MATCH).apply {
            setMargins(dp(10), dp(10), dp(10), dp(10))
        })
        c.addView(art, LinearLayout.LayoutParams(MATCH, dp(130)))
        glow = g

        val status = label("", 18f, p.sub, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setPadding(0, dp(18), 0, dp(4))
        }
        c.addView(status)
        val hint = label("", 13f, p.sub).apply { gravity = Gravity.CENTER }
        c.addView(hint)

        // Interruptor (siempre accesible) + botón principal
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(4))
        }
        row.addView(label("Interruptor", 14f, p.sub), LinearLayout.LayoutParams(0, WRAP, 1f))
        val sw = Switch(this).apply {
            scaleX = 1.3f
            scaleY = 1.3f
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
        row.addView(sw)
        c.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))

        val main = neonButton("ACTIVAR VENTANA", p) {
            if (Prefs.enabled(this)) disableOverlay() else enableOverlay()
        }.apply { pressFeedback() }
        c.addView(main, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        mainButton = main
        col.addView(c, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(18) })

        // Accesos secundarios
        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun link(t: String, to: String) {
            links.addView(TextView(this).apply {
                text = t
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(p.accent)
                setPadding(dp(4), dp(14), dp(4), dp(14))
                background = glassBg(p, dp(16).toFloat(), dp(1))
                setOnClickListener { go(to) }
                pressFeedback()
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                if (links.childCount > 0) marginStart = dp(8)
            })
        }
        link("Cómo usar", "howto")
        link("Configuración", "settings")
        link("Comunidad", "gift")
        col.addView(links, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })

        col.addView(
            label("Actívala y toca el círculo que aparece para pegar un enlace o elegir una imagen.", 12f, p.sub)
                .apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(16), dp(8), 0)
                }
        )

        val sv = ScrollView(this)
        sv.addView(col)
        outer.addView(sv, LinearLayout.LayoutParams(MATCH, MATCH))

        mainSwitch = sw
        statusLabel = status
        hintLabel = hint
        syncSwitch()
        staggerIn(col)
        return outer
    }

    private var mainButton: TextView? = null
    private var hintLabel: TextView? = null

    private fun syncSwitch() {
        val sw = mainSwitch ?: return
        val on = Prefs.enabled(this)
        val p = Pal.get(this)
        syncing = true
        sw.isChecked = on
        syncing = false
        statusLabel?.apply {
            text = if (on) "VENTANA ACTIVADA" else "VENTANA DESACTIVADA"
            setTextColor(if (on) p.accent else p.sub)
        }
        hintLabel?.text = if (on) "Toca el círculo flotante para abrir la ventana" else "Actívala para empezar"
        mainButton?.text = if (on) "DESACTIVAR VENTANA" else "ACTIVAR VENTANA"
        // Efecto de iluminación al activar
        glow?.animate()?.alpha(if (on) 1f else 0.35f)?.setDuration(400)?.start()
    }

    private fun enableOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            pendingEnable = true
            syncSwitch()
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
        // Un solo servicio: si ya está activo, Android reutiliza el mismo y no se duplica la ventana.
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
    // Actualizaciones
    // ------------------------------------------------------------------

    /** Al abrir la app: consulta en segundo plano; si falla o está al día, no dice nada. */
    private fun autoCheckUpdates(force: Boolean = false) {
        if ((checkedThisSession && !force) || Updater.installedFromPlay(this)) return
        checkedThisSession = true
        Updater.check(this) { r ->
            if (isFinishing || isDestroyed) return@check
            when (r) {
                is CheckResult.Available -> {
                    Prefs.saveLatest(this, r.info.versionName, r.info.changelog)
                    // "Más tarde" se respeta, salvo que sea obligatoria
                    if (force || r.info.mandatory || Prefs.laterVersion(this) != r.info.versionCode) {
                        showUpdate(r.info)
                    }
                }
                is CheckResult.UpToDate -> Prefs.saveLatest(this, r.latestName, r.changelog)
                is CheckResult.Failed -> {}
            }
        }
    }

    /** Se pide una sola vez, para poder avisarte de nuevas versiones. */
    private fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33 || Prefs.askedNotifPermission(this)) return
        Prefs.setAskedNotifPermission(this)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
        }
    }

    private fun showUpdate(info: UpdateInfo) {
        if (updateDialog?.isShowing == true) return
        updateDialog = UpdateDialog(this, info).also { it.show() }
    }

    private fun manualCheck() {
        val st = updateStatus ?: return
        val p = Pal.get(this)
        st.setTextColor(p.sub)
        st.text = "Buscando actualizaciones…"
        Updater.check(this) { r ->
            if (isFinishing || isDestroyed) return@check
            val label = updateStatus ?: return@check
            when (r) {
                is CheckResult.Available -> {
                    Prefs.saveLatest(this, r.info.versionName, r.info.changelog)
                    label.text = "Hay una versión nueva: ${r.info.versionName}"
                    label.setTextColor(p.accent)
                    showUpdate(r.info)
                }
                is CheckResult.UpToDate -> {
                    Prefs.saveLatest(this, r.latestName, r.changelog)
                    label.text = "✓ Tienes la última versión"
                    label.setTextColor(p.accent)
                }
                is CheckResult.Failed -> {
                    label.text = r.reason
                    label.setTextColor(p.accent2)
                }
            }
        }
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

            val opValues = listOf(100, 75, 50, 25, 10)
            val o = card(p, "Opacidad inicial de la imagen")
            o.addView(optionRow(p, opValues.map { "$it%" }, opValues.indexOf(Prefs.initialOpacity(this))) {
                Prefs.setInitialOpacity(this, opValues[it])
                render()
            })
            o.addView(label("Dentro de la ventana puedes ajustarla de 5% a 100%.", 12f, p.sub).apply {
                setPadding(0, dp(8), 0, 0)
            })
            body.addView(o)

            val snap = card(p, "Acoplar el círculo a los bordes")
            snap.addView(optionRow(p, listOf("Activado", "Desactivado"), if (Prefs.snapEdges(this)) 0 else 1) {
                Prefs.setSnapEdges(this, it == 0)
                render()
            })
            body.addView(snap)

            val hap = card(p, "Vibración háptica")
            hap.addView(optionRow(p, listOf("Activada", "Desactivada"), if (Prefs.haptics(this)) 0 else 1) {
                Prefs.setHaptics(this, it == 0)
                render()
            })
            body.addView(hap)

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
                    neonButton("Activar permiso", p) { openOverlaySettings() }.apply { pressFeedback() },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
                )
            }
            // Notificaciones: la ventana funciona sin ellas, pero la notificación del servicio no se vería
            if (Build.VERSION.SDK_INT >= 33) {
                val notif = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                perm.addView(
                    label(
                        if (notif) "✓ Notificaciones: activas" else "! Notificaciones: desactivadas (la ventana funciona igual)",
                        14f, if (notif) p.accent else p.accent2, true
                    ).apply { setPadding(0, dp(8), 0, 0) }
                )
                if (!notif) {
                    perm.addView(
                        ghostButton("Abrir ajustes de notificaciones", p) {
                            try {
                                startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                                )
                            } catch (_: Exception) {
                                Toast.makeText(this, "No se pudo abrir los ajustes", Toast.LENGTH_SHORT).show()
                            }
                        }.apply { pressFeedback() },
                        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) }
                    )
                }
            }
            body.addView(perm)

            // ---- Actualizaciones ----
            val up = card(p, "Actualizaciones")
            up.addView(label("Versión instalada: ${BuildConfig.VERSION_NAME}", 14f, p.text, true))
            if (Updater.installedFromPlay(this)) {
                up.addView(label(
                    "Instalada desde Google Play: las actualizaciones las gestiona Google Play.",
                    13f, p.sub
                ).apply { setPadding(0, dp(8), 0, 0) })
            } else {
                up.addView(label("Avisarme con una notificación", 13f, p.sub).apply { setPadding(0, dp(10), 0, dp(6)) })
                up.addView(optionRow(p, listOf("Activado", "Desactivado"), if (Prefs.updateNotify(this)) 0 else 1) {
                    Prefs.setUpdateNotify(this, it == 0)
                    if (it == 0) UpdateNotifier.schedule(this) else UpdateNotifier.cancel(this)
                    render()
                })
                val st = label("", 13f, p.sub).apply { setPadding(0, dp(10), 0, 0) }
                updateStatus = st
                up.addView(
                    neonButton("BUSCAR ACTUALIZACIONES", p) { manualCheck() }.apply { pressFeedback() },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
                )
                up.addView(st)
                val log = Prefs.lastChangelog(this)
                if (log.isNotBlank()) {
                    up.addView(label("NOVEDADES  ${Prefs.lastLatestName(this)}", 12f, p.accent, true).apply {
                        setPadding(0, dp(14), 0, dp(4))
                    })
                    up.addView(label(log, 13f, p.text))
                }
            }
            body.addView(up)

            val about = card(p, "Acerca de")
            about.addView(label("Tuning Flotante", 16f, p.text, true))
            about.addView(label("Creador: $CREATOR", 14f, p.sub).apply { setPadding(0, dp(4), 0, 0) })
            about.addView(label("Versión ${BuildConfig.VERSION_NAME}", 14f, p.sub).apply { setPadding(0, dp(2), 0, 0) })
            body.addView(about)

            body.addView(
                ghostButton("Restablecer configuración", p) { confirmReset() }.apply { pressFeedback() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
            )

            body.addView(
                label("Los cambios de tamaño se aplican la próxima vez que abras la ventana flotante.", 12f, p.sub)
                    .apply { setPadding(dp(4), dp(4), dp(4), 0) }
            )
        }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle("¿Restablecer configuración?")
            .setMessage("Se recuperarán los valores predeterminados (tema, tamaños, ajuste, opacidad, bordes y vibración).")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Restablecer") { _, _ ->
                Prefs.resetSettings(this)
                UpdateNotifier.schedule(this)
                Toast.makeText(this, "Configuración restablecida", Toast.LENGTH_SHORT).show()
                render()
            }
            .show()
    }

    // ------------------------------------------------------------------
    // Caja de regalo / Comunidad
    // ------------------------------------------------------------------

    private fun giftScreen(p: Palette): View =
        scrollScreen(p, "Comunidad", "main") { body ->
            val donate = card(p, "Opcional")
            donate.background = glassBg(p, dp(22).toFloat(), dp(2), strong = true)
            donate.addView(label("Dona al creador 🎁", 22f, p.text, true))
            donate.addView(
                label(
                    "¿Quieres que Tuning Flotante siga mejorando cada día? Puedes hacer una pequeña " +
                        "donación. No es obligatoria: es totalmente opcional y se agradece muchísimo.",
                    14f, p.sub
                ).apply { setPadding(0, dp(8), 0, dp(14)) }
            )
            donate.addView(
                neonButton("Donar ahora", p) { openUrl(WOMPI_URL) }.apply { pressFeedback() },
                LinearLayout.LayoutParams(MATCH, WRAP)
            )
            body.addView(donate)

            val follow = card(p, "Comunidad")
            follow.background = glassBg(p, dp(22).toFloat(), dp(2))
            follow.addView(label("Sigue a $CREATOR", 22f, p.text, true))
            follow.addView(
                label(
                    "Sígueme en mis redes y deja un comentario con tus ideas o sugerencias para " +
                        "mejorar la app. ¡Cada día la hacemos mejor!",
                    14f, p.sub
                ).apply { setPadding(0, dp(8), 0, dp(14)) }
            )
            follow.addView(
                ghostButton("TikTok  $TIKTOK_HANDLE", p) { openUrl(TIKTOK_URL) }.apply { pressFeedback() },
                LinearLayout.LayoutParams(MATCH, WRAP)
            )
            body.addView(follow)

            val ideas = card(p, "Tus ideas")
            ideas.addView(label("¿Qué le falta a la app?", 18f, p.text, true))
            ideas.addView(
                label(
                    "Comenta en mis videos de TikTok qué función quieres ver. Las mejores ideas llegan en las próximas actualizaciones.",
                    14f, p.sub
                ).apply { setPadding(0, dp(8), 0, 0) }
            )
            body.addView(ideas)
        }

    // ------------------------------------------------------------------
    // Cómo usar
    // ------------------------------------------------------------------

    private fun howtoScreen(p: Palette): View =
        scrollScreen(p, "Cómo usar", if (screenBeforeHowto == "main") "main" else "start") { body ->
            val steps = listOf(
                "Toca Iniciar y activa el interruptor \"Ventana flotante\" (o el botón ACTIVAR VENTANA).",
                "La primera vez Android pide el permiso \"Mostrar sobre otras apps\". Actívalo y vuelve a la app.",
                "Aparece un círculo flotante. Tócalo para abrir la ventana.",
                "Pega un enlace directo a una imagen (botón de enlace) o elige una de tu galería.",
                "Mueve la ventana arrastrándola y cambia el tamaño con la esquina ◢.",
                "Con el control de opacidad (5% a 100%) puedes ver el auto del juego a través de la imagen. Toca el porcentaje para volver a 100%.",
                "Con el control de Zoom (1x a 5x) amplías la imagen y la mueves con el dedo. Al volver a 1x se centra sola. El candado cerrado bloquea mover y cambiar el tamaño de la ventana.",
                "El botón de las cuatro esquinas deja solo la imagen, sin marco ni ventana (necesita una imagen cargada). Para volver, toca el botón pequeño de la esquina.",
                "El guion minimiza la ventana al círculo y la X la cierra (y apaga el interruptor).",
                "Para abrirla otra vez, vuelve a la app y activa el interruptor."
            )
            steps.forEachIndexed { i, s ->
                val c = card(p, "Paso ${i + 1}")
                c.addView(label(s, 15f, p.text))
                body.addView(c)
            }
        }

    private var screenBeforeHowto = "start"
}
