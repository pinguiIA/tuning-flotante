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
import android.widget.EditText
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.media.projection.MediaProjectionManager
import android.text.Editable
import android.text.TextWatcher
import java.text.SimpleDateFormat
import java.util.Locale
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
        private var recoveredVoice = false
        private const val REQ_STORAGE = 53
        private const val REQ_MIC_SCREEN = 51
        private const val REQ_MIC_VOICE = 52
        private const val REQ_MIC_SWITCH = 54
        private const val REQ_CAPTURE = 61
        private const val REQ_SAF = 62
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
    private var libraryVideo = true
    private var timerLabel: TextView? = null
    private var recDot: View? = null
    private var hubWindowSub: TextView? = null
    private var hubRecSub: TextView? = null
    private var hubVoiceSub: TextView? = null
    private var renderedScreenPhase = Phase.IDLE
    private var renderedStarting = false
    private var renderedVoicePhase = Phase.IDLE
    private var renderedVoicePending = false
    private var voiceNameDraft: String? = null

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
        UpdateNotifier.ensureChannel(this)   // el canal debe existir antes de que llegue cualquier aviso
        Push.init(this)
        UpdateNotifier.schedule(this)
        handleUpdateIntent(intent)
        handleOpenIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
        handleOpenIntent(intent)
    }

    /** Las notificaciones de las grabadoras abren directamente su pantalla. */
    private fun handleOpenIntent(i: Intent?) {
        val target = i?.getStringExtra(ScreenRecordService.EXTRA_OPEN) ?: return
        i.removeExtra(ScreenRecordService.EXTRA_OPEN)
        when (target) {
            "recorder" -> go("recorder")
            "voice" -> go("voice")
            "library_video" -> { libraryVideo = true; go("library") }
        }
    }

    /** Si la persona tocó la notificación, se muestra el aviso de actualización directamente. */
    private fun handleUpdateIntent(i: Intent?) {
        // Desde la notificación propia (booleano) o desde un aviso push de Firebase (dato "tf_update" = "1")
        val fromPush = i?.getStringExtra(Push.EXTRA_KEY) == "1"
        if (i == null || (!fromPush && !i.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATE, false))) return
        i.removeExtra(UpdateNotifier.EXTRA_OPEN_UPDATE)
        i.removeExtra(Push.EXTRA_KEY)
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
        ui.removeCallbacks(ticker)
        ui.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(ticker)
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefListener)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (screen) {
            "settings", "gift", "window", "recorder", "voice" -> go("main")
            "library" -> go(if (libraryVideo) "recorder" else "voice")
            "howto" -> go(if (screenBeforeHowto == "main" || screenBeforeHowto == "window") screenBeforeHowto else "start")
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
        render(animate = true)
    }

    @Suppress("DEPRECATION")
    private fun render(animate: Boolean = false) {
        val p = Pal.get(this)
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(p.bg, if (p.light) 0xFFE4E9FA.toInt() else 0xFF120A38.toInt())
        )
        window.statusBarColor = p.bg
        window.navigationBarColor = if (p.light) 0xFFE4E9FA.toInt() else 0xFF120A38.toInt()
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
            "window" -> windowScreen(p)
            "recorder" -> recorderScreen(p)
            "voice" -> voiceScreen(p)
            "library" -> libraryScreen(p)
            "settings" -> settingsScreen(p)
            "gift" -> giftScreen(p)
            "howto" -> howtoScreen(p)
            else -> startScreen(p)
        }
        snapFonts(v)
        root.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        if (animate) {
            v.alpha = 0f
            v.translationX = dp(24).toFloat()
            v.animate().alpha(1f).translationX(0f).setDuration(220)
                .setInterpolator(DecelerateInterpolator()).start()
        }
    }

    /** Solo 4 tamaños de letra en toda la app: 12 (detalle), 14 (texto), 18 (título), 28 (grande). */
    @Suppress("DEPRECATION")
    private fun snapFonts(v: View) {
        if (v is TextView) {
            val sp = v.textSize / resources.displayMetrics.scaledDensity
            v.textSize = when {
                sp < 13.5f -> 12f
                sp < 15.5f -> 14f
                sp < 24f -> 18f
                else -> 28f
            }
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) snapFonts(v.getChildAt(i))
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

    private fun windowScreen(p: Palette): View {
        val outer = column()
        val col = column().apply { setPadding(dp(20), dp(12), dp(20), dp(20)) }

        // Encabezado: logo + nombre + frase, con regalo y engranaje
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(label("←", 26f, p.accent, true).apply {
            setPadding(dp(4), dp(4), dp(16), dp(4))
            setOnClickListener { go("main") }
            pressFeedback()
        })
        val names = column()
        names.addView(label("Ventana flotante", 18f, p.text, true))
        names.addView(label("Tu referencia, siempre a la vista", 12f, p.sub))
        top.addView(names, LinearLayout.LayoutParams(0, WRAP, 1f))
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
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        Prefs.setAskedNotifPermission(this)
        AlertDialog.Builder(this)
            .setTitle("Avisos de nuevas versiones")
            .setMessage("Permite las notificaciones para que Tuning Flotante te avise cuando haya una actualización, sin tener que abrir la app. También se usan en las grabaciones (pausar y detener).")
            .setNegativeButton("Ahora no", null)
            .setPositiveButton("Continuar") { _, _ ->
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
            }.show()
    }

    private fun showNotifDeniedHelp() {
        AlertDialog.Builder(this)
            .setTitle("Notificaciones desactivadas")
            .setMessage("Sin este permiso no recibirás avisos de nuevas versiones ni los botones de las grabaciones. Puedes activarlas en los ajustes de Android.")
            .setNegativeButton("Cerrar", null)
            .setPositiveButton("Abrir ajustes") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: Exception) {}
            }.show()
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
            val micOk = hasMic()
            perm.addView(
                label(
                    if (micOk) "✓ Micrófono: permitido" else "! Micrófono: sin permiso (hace falta para grabar voz)",
                    14f, if (micOk) p.accent else p.accent2, true
                ).apply { setPadding(0, dp(8), 0, 0) }
            )
            if (!micOk) {
                perm.addView(
                    ghostButton("Permitir micrófono", p) {
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_SWITCH)
                    }.apply { pressFeedback() },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) }
                )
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
                val notifBlocked = Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (notifBlocked) {
                    up.addView(label("! Las notificaciones están bloqueadas: no recibirás avisos de nuevas versiones hasta que las permitas en los ajustes de Android.", 13f, p.accent2, true).apply { setPadding(0, dp(10), 0, 0) })
                    up.addView(ghostButton("Abrir ajustes de notificaciones", p) { showNotifDeniedHelp() }.apply { pressFeedback() },
                        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                }
                up.addView(label(
                    when {
                        Push.active(this) -> "✓ Aviso instantáneo (push) activo. La revisión periódica queda solo de respaldo."
                        Push.available() -> "Aviso instantáneo: conectando con Firebase… mientras tanto se revisa cada 25 minutos."
                        else -> "Esta compilación no incluye el aviso instantáneo (push): se revisa cada 25 minutos, y Android puede retrasarlo."
                    }, 12f, p.sub).apply { setPadding(0, dp(10), 0, 0) })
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
            about.addView(label("Compilación ${BuildConfig.VERSION_CODE}", 12f, p.sub).apply { setPadding(0, dp(2), 0, 0) })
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
    // Menú principal: las cuatro herramientas
    // ------------------------------------------------------------------

    private fun toolCard(p: Palette, emoji: String, title: String, sub: String, onClick: () -> Unit): Pair<View, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glassBg(p, dp(20).toFloat(), dp(1), strong = true)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            isClickable = true
            setOnClickListener { onClick() }
            pressFeedback()
        }
        val badge = TextView(this).apply {
            text = emoji
            textSize = 28f
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(withAlpha(p.accent, 0x55), withAlpha(p.accent2, 0x55))
            ).apply { shape = GradientDrawable.OVAL; setStroke(dp(1), withAlpha(p.accent, 0x99)) }
        }
        row.addView(badge, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(16) })
        val texts = column()
        texts.addView(label(title, 18f, p.text, true))
        val subL = label(sub, 12f, p.sub).apply { setPadding(0, dp(4), 0, 0) }
        texts.addView(subL)
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(label("›", 28f, p.accent, true))
        return Pair(row, subL)
    }

    private fun mainScreen(p: Palette): View {
        val outer = column()
        val col = column().apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(logoView(48), LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(16) })
        val names = column()
        names.addView(label("Tuning Flotante", 18f, p.text, true))
        names.addView(label("Tus herramientas", 12f, p.sub))
        top.addView(names, LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(circleBtn(p, "🎁") { go("gift") })
        col.addView(top)

        fun add(v: View) = col.addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
        val a = toolCard(p, "🖼", "Ventana flotante", "") { go("window") }
        val b = toolCard(p, "🎥", "Grabador de pantalla", "") { go("recorder") }
        val c = toolCard(p, "🎙", "Grabadora de voz", "") { go("voice") }
        val d = toolCard(p, "⚙", "Configuración", "Tema, tamaños, permisos y actualizaciones") { go("settings") }
        add(a.first); add(b.first); add(c.first); add(d.first)
        hubWindowSub = a.second; hubRecSub = b.second; hubVoiceSub = c.second

        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun link(t: String, to: String) {
            links.addView(TextView(this).apply {
                text = t; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setTextColor(p.accent); setPadding(dp(8), dp(16), dp(8), dp(16))
                background = glassBg(p, dp(16).toFloat(), dp(1))
                setOnClickListener { go(to) }; pressFeedback()
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (links.childCount > 0) marginStart = dp(8) })
        }
        link("Cómo usar", "howto")
        link("Comunidad", "gift")
        add(links)

        val sv = ScrollView(this)
        sv.addView(col)
        outer.addView(sv, LinearLayout.LayoutParams(MATCH, MATCH))
        refreshHub()
        staggerIn(col)
        return outer
    }

    private fun refreshHub() {
        hubWindowSub?.text = if (Prefs.enabled(this)) "● Activa ahora" else "Muestra tu imagen sobre cualquier app"
        hubRecSub?.text = when (RecorderState.screenPhase) {
            Phase.RECORDING -> "● Grabando  " + RecMath.formatTime(RecorderState.screenClock.elapsed())
            Phase.PAUSED -> "En pausa  " + RecMath.formatTime(RecorderState.screenClock.elapsed())
            else -> "Graba lo que pasa en tu pantalla"
        }
        hubVoiceSub?.text = when (RecorderState.voicePhase) {
            Phase.RECORDING -> "● Grabando  " + RecMath.formatTime(RecorderState.voiceClock.elapsed())
            Phase.PAUSED -> "En pausa  " + RecMath.formatTime(RecorderState.voiceClock.elapsed())
            else -> if (RecorderState.voicePending != null) "Tienes una grabación sin guardar" else "Graba tu voz con un micrófono"
        }
    }

    // ------------------------------------------------------------------
    // Reloj de la pantalla (mensajes y cambios de estado)
    // ------------------------------------------------------------------

    private val ticker = object : Runnable {
        override fun run() {
            tickUi()
            ui.postDelayed(this, 250)
        }
    }

    private fun tickUi() {
        RecorderState.takeMessage()?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
        when (screen) {
            "recorder" -> {
                if (renderedScreenPhase != RecorderState.screenPhase || renderedStarting != RecorderState.screenStarting) { render(); return }
                timerLabel?.text = RecMath.formatTime(RecorderState.screenClock.elapsed())
                pulseDot(RecorderState.screenPhase)
            }
            "voice" -> {
                if (renderedVoicePhase != RecorderState.voicePhase ||
                    renderedVoicePending != (RecorderState.voicePending != null)
                ) { render(); return }
                timerLabel?.text = RecMath.formatTime(RecorderState.voiceClock.elapsed())
                pulseDot(RecorderState.voicePhase)
            }
            "main" -> refreshHub()
        }
    }

    private fun pulseDot(phase: Phase) {
        val d = recDot ?: return
        d.alpha = if (phase == Phase.RECORDING && (System.currentTimeMillis() / 500) % 2 == 0L) 0.3f else 1f
    }

    // ------------------------------------------------------------------
    // Piezas comunes de las grabadoras
    // ------------------------------------------------------------------

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun statusDot(p: Palette, phase: Phase): View = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(when (phase) { Phase.RECORDING -> 0xFFFF3B5C.toInt(); Phase.PAUSED -> 0xFFFFB020.toInt(); else -> p.stroke })
        }
    }

    private fun controlRow(p: Palette, first: View, second: View?): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r.addView(first, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (second != null) r.addView(second, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(8) })
        return r
    }

    private fun optionBlock(p: Palette, c: LinearLayout, title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        c.addView(label(title, 14f, p.sub).apply { setPadding(0, dp(8), 0, dp(8)) })
        c.addView(optionRow(p, options, selected, onPick))
    }

    private fun smallBtn(p: Palette, text: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text; textSize = 12f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        setTextColor(color); setPadding(dp(4), dp(12), dp(4), dp(12))
        background = roundRect(0x00000000, dp(12).toFloat(), color, dp(1))
        setOnClickListener { onClick() }; pressFeedback()
    }

    private fun showMicDeniedHelp() {
        if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            AlertDialog.Builder(this)
                .setTitle("Micrófono bloqueado")
                .setMessage("Para usar el micrófono tienes que permitirlo en los ajustes de la app.")
                .setNegativeButton("Ahora no", null)
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    try {
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                        )
                    } catch (_: Exception) {}
                }.show()
        } else {
            Toast.makeText(this, "Sin el permiso del micrófono no se puede grabar la voz.", Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------
    // Grabador de pantalla
    // ------------------------------------------------------------------

    private fun recorderScreen(p: Palette): View = scrollScreen(p, "Grabador de pantalla", "main") { body ->
        val phase = RecorderState.screenPhase
        val starting = RecorderState.screenStarting
        renderedScreenPhase = phase
        renderedStarting = starting

        val st = card(p, null).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val dot = statusDot(p, phase)
        st.addView(dot, LinearLayout.LayoutParams(dp(16), dp(16)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })
        recDot = dot
        st.addView(label(
            when {
                phase == Phase.RECORDING -> "GRABANDO"
                phase == Phase.PAUSED -> "EN PAUSA"
                starting -> "EMPEZANDO…"
                else -> "LISTO PARA GRABAR"
            },
            14f, p.sub, true
        ).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
        val t = label(RecMath.formatTime(RecorderState.screenClock.elapsed()), 28f, p.text, true)
            .apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(16)) }
        st.addView(t)
        timerLabel = t
        val stop = { neonButton("■  Detener", p) { ScreenRecordService.send(this, ScreenRecordService.ACTION_STOP) }.apply { pressFeedback() } }
        when (phase) {
            Phase.IDLE -> if (starting) st.addView(
                ghostButton("Cancelar", p) { ScreenRecordService.send(this, ScreenRecordService.ACTION_STOP) }.apply { pressFeedback() },
                LinearLayout.LayoutParams(MATCH, WRAP)
            ) else st.addView(
                neonButton("●  INICIAR GRABACIÓN", p) { startScreenRecording() }.apply { pressFeedback() },
                LinearLayout.LayoutParams(MATCH, WRAP)
            )
            Phase.RECORDING -> st.addView(controlRow(p,
                ghostButton("⏸  Pausar", p) { ScreenRecordService.send(this, ScreenRecordService.ACTION_PAUSE) }.apply { pressFeedback() },
                stop()), LinearLayout.LayoutParams(MATCH, WRAP))
            Phase.PAUSED -> st.addView(controlRow(p,
                neonButton("▶  Continuar", p) { ScreenRecordService.send(this, ScreenRecordService.ACTION_RESUME) }.apply { pressFeedback() },
                ghostButton("■  Detener", p) { ScreenRecordService.send(this, ScreenRecordService.ACTION_STOP) }.apply { pressFeedback() }),
                LinearLayout.LayoutParams(MATCH, WRAP))
        }
        body.addView(st)

        val opt = card(p, "Opciones")
        if (phase != Phase.IDLE) opt.addView(label("Los cambios se aplican a la próxima grabación.", 12f, p.sub))
        optionBlock(p, opt, "Resolución", listOf("720p", "1080p", "Nativa"), Prefs.recRes(this)) { Prefs.setRecRes(this, it); render() }
        optionBlock(p, opt, "Calidad", listOf("Baja", "Media", "Alta"), Prefs.recQuality(this)) { Prefs.setRecQuality(this, it); render() }
        optionBlock(p, opt, "Cuadros por segundo", listOf("30 FPS", "60 FPS"), if (Prefs.recFps(this) == 60) 1 else 0) { Prefs.setRecFps(this, if (it == 1) 60 else 30); render() }
        optionBlock(p, opt, "Orientación del video", listOf("Automática", "Vertical", "Horizontal"), Prefs.recOrient(this)) { Prefs.setRecOrient(this, it); render() }
        opt.addView(label(
            when (Prefs.recOrient(this)) {
                0 -> "Automática: usa la orientación que tenga la pantalla cuando empieza la grabación."
                1 -> "Vertical: el video sale vertical aunque gires el teléfono."
                else -> "Horizontal: ideal para juegos. Abre el juego en horizontal durante la cuenta regresiva."
            }, 12f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(opt)

        // ---- Audio: tres modalidades ----
        val aud = card(p, "Audio")
        val audioNow = Prefs.recAudio(this)
        aud.addView(optionRow(p, listOf("Ninguno", "Multimedia", "Multimedia y micrófono"), audioNow) {
            Prefs.setRecAudio(this, it)
            if (it != 0 && !hasMic()) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_SWITCH)
            render()
        })
        aud.addView(label(
            when (audioNow) {
                0 -> "Ninguno: el video se guarda sin sonido."
                1 -> "Multimedia: solo el sonido interno del teléfono (el juego, YouTube…). No graba tu voz."
                else -> "Multimedia y micrófono: el sonido interno y tu voz, mezclados en el mismo video."
            }, 12f, p.sub).apply { setPadding(0, dp(12), 0, 0) })
        if (audioNow != 0 && Build.VERSION.SDK_INT < 29)
            aud.addView(label("El audio interno necesita Android 10 o superior. En este teléfono solo se puede grabar con el micrófono.", 12f, p.accent2).apply { setPadding(0, dp(8), 0, 0) })
        if (audioNow != 0)
            aud.addView(label("Algunas apps no permiten que se capture su sonido; en ese caso el video queda sin ese audio.", 12f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(aud)

        // ---- Pulsaciones ----
        val tc = card(p, "Pulsaciones")
        val tRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tRow.addView(label("Mostrar pulsaciones", 14f, p.text), LinearLayout.LayoutParams(0, WRAP, 1f))
        tRow.addView(Switch(this).apply {
            isChecked = Prefs.showTouches(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setShowTouches(this@MainActivity, on); render() }
        })
        tc.addView(tRow)
        val secure = checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
        if (Prefs.showTouches(this)) {
            if (secure) {
                tc.addView(label("✓ Se mostrará un círculo en cada toque, también en otras apps y juegos, y saldrá en el video.", 12f, p.accent, true).apply { setPadding(0, dp(8), 0, 0) })
            } else {
                tc.addView(label("Para verlas en otras apps hace falta un permiso especial que solo se da una vez desde la computadora o con ADB. Sin él, solo se ven cuando dibujas con el lápiz.", 12f, p.accent2).apply { setPadding(0, dp(8), 0, 0) })
                tc.addView(ghostButton("Cómo activarlo", p) { showTouchesHelp() }.apply { pressFeedback() },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            }
        } else {
            tc.addView(label("Apagado: no se muestran indicadores.", 12f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
        }
        body.addView(tc)

        if (!Settings.canDrawOverlays(this)) {
            val ov = card(p, "Círculo de control")
            ov.addView(label("Para ver el círculo flotante durante la grabación activa \"Mostrar sobre otras apps\".", 12f, p.accent2))
            ov.addView(ghostButton("Activar permiso", p) { openOverlaySettings() }.apply { pressFeedback() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            body.addView(ov)
        }

        val note = card(p, "Importante")
        note.addView(label("• Al tocar INICIAR hay una cuenta regresiva de 3 segundos para salir de la app y preparar la pantalla.", 12f, p.sub))
        note.addView(label("• El círculo flotante y su panel SÍ se ven en el video: Android no permite excluirlos de una grabación de pantalla completa. Toca 👁 en el panel para ocultarlos y recupéralos con el botón \"Controles\" de la notificación. En Android 14 o superior, si eliges \"Compartir una sola app\", el círculo no sale, pero tampoco los dibujos.", 12f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
        note.addView(label("• Lo que dibujes con el lápiz sí sale en el video.", 12f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
        note.addView(label("• Las apps con contenido protegido (algunas de video o bancos) se ven en negro: es una protección de Android.", 12f, p.sub).apply { setPadding(0, dp(8), 0, 0) })
        body.addView(note)

        body.addView(
            ghostButton("Ver mis grabaciones", p) { libraryVideo = true; go("library") }.apply { pressFeedback() },
            LinearLayout.LayoutParams(MATCH, WRAP)
        )
    }

    private fun startScreenRecording(skipStorage: Boolean = false) {
        if (RecorderState.screenPhase != Phase.IDLE) return
        if (RecorderState.screenStarting) return
        if (RecorderState.voicePhase != Phase.IDLE && Prefs.recAudio(this) == 2) {
            Toast.makeText(this, "El micrófono está en uso por la grabadora de voz. Termínala o desactiva el micrófono aquí.", Toast.LENGTH_LONG).show()
            return
        }
        if (!skipStorage && MediaOut.needsLegacyStoragePermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        if (Prefs.recAudio(this) != 0 && !hasMic()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_SCREEN)
            return
        }
        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        } catch (e: Exception) {
            Toast.makeText(this, "Este teléfono no permite grabar la pantalla desde aquí.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showTouchesHelp() {
        AlertDialog.Builder(this)
            .setTitle("Mostrar pulsaciones en otras apps")
            .setMessage(
                "Android solo deja dibujar los toques en otras apps con un permiso especial. Se da una sola vez, con ADB:\n\n" +
                    "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS\n\n" +
                    "Los pasos completos para hacerlo desde Termux están en la guía del proyecto (GUIA_TERMUX_1.8.md).\n\n" +
                    "Sin ese permiso puedes activar \"Mostrar toques\" a mano en Opciones de desarrollador."
            )
            .setNegativeButton("Cerrar", null)
            .setPositiveButton("Opciones de desarrollador") { _, _ ->
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                catch (_: Exception) { Toast.makeText(this, "Actívalas primero en Ajustes → Acerca del teléfono (toca 7 veces el número de compilación).", Toast.LENGTH_LONG).show() }
            }.show()
    }

    // ------------------------------------------------------------------
    // Grabadora de voz
    // ------------------------------------------------------------------

    /** Si la app se cerró con una grabación sin guardar, queda en la carpeta temporal: se ofrece de nuevo. */
    private fun recoverPendingVoice() {
        if (recoveredVoice) return
        recoveredVoice = true
        if (RecorderState.voicePending != null || RecorderState.voicePhase != Phase.IDLE) return
        val f = VoiceRecordService.tempDir(this).listFiles()
            ?.filter { it.isFile && it.length() > 0L }?.maxByOrNull { it.lastModified() } ?: return
        var ms = 0L
        try {
            val r = android.media.MediaMetadataRetriever()
            r.setDataSource(f.absolutePath)
            ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            r.release()
        } catch (_: Exception) {}
        RecorderState.voicePendingMs = ms
        RecorderState.voicePending = f
    }

    private fun voiceScreen(p: Palette): View = scrollScreen(p, "Grabadora de voz", "main") { body ->
        recoverPendingVoice()
        val phase = RecorderState.voicePhase
        val pending = RecorderState.voicePending
        renderedVoicePhase = phase
        renderedVoicePending = pending != null

        val c = card(p, null).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val mic = TextView(this).apply {
            text = "🎙"; textSize = 28f; gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(withAlpha(p.accent, 0x66), withAlpha(p.accent2, 0x66))
            ).apply { shape = GradientDrawable.OVAL; setStroke(dp(2), if (phase == Phase.RECORDING) 0xFFFF3B5C.toInt() else p.accent) }
        }
        c.addView(mic, LinearLayout.LayoutParams(dp(88), dp(88)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })
        recDot = mic
        c.addView(WaveformView(this, p), LinearLayout.LayoutParams(MATCH, dp(88)).apply { topMargin = dp(16) })
        val shown = if (pending != null && phase == Phase.IDLE) RecorderState.voicePendingMs else RecorderState.voiceClock.elapsed()
        val t = label(RecMath.formatTime(shown), 28f, p.text, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(4)) }
        c.addView(t)
        timerLabel = t
        c.addView(label(
            when {
                phase == Phase.RECORDING -> "GRABANDO"
                phase == Phase.PAUSED -> "EN PAUSA"
                pending != null -> "GRABACIÓN LISTA"
                else -> "LISTO PARA GRABAR"
            }, 14f, p.sub, true).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(8)) })
        c.addView(label("Entrada: " + AudioInputs.label(this), 12f, p.sub).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(16)) })

        when {
            phase == Phase.IDLE && pending == null -> c.addView(
                neonButton("●  GRABAR", p) { startVoice() }.apply { pressFeedback() }, LinearLayout.LayoutParams(MATCH, WRAP))
            phase == Phase.RECORDING -> c.addView(controlRow(p,
                ghostButton("⏸  Pausar", p) { VoiceRecordService.send(this, VoiceRecordService.ACTION_PAUSE) }.apply { pressFeedback() },
                neonButton("■  Detener", p) { VoiceRecordService.send(this, VoiceRecordService.ACTION_STOP) }.apply { pressFeedback() }),
                LinearLayout.LayoutParams(MATCH, WRAP))
            phase == Phase.PAUSED -> c.addView(controlRow(p,
                neonButton("▶  Continuar", p) { VoiceRecordService.send(this, VoiceRecordService.ACTION_RESUME) }.apply { pressFeedback() },
                ghostButton("■  Detener", p) { VoiceRecordService.send(this, VoiceRecordService.ACTION_STOP) }.apply { pressFeedback() }),
                LinearLayout.LayoutParams(MATCH, WRAP))
        }
        body.addView(c)

        if (pending != null && phase == Phase.IDLE) {
            val sv = card(p, "Guardar grabación")
            sv.addView(ghostButton("▶  Escuchar antes de guardar", p) {
                Players.playAudio(this, Uri.fromFile(pending), "Vista previa")
            }.apply { pressFeedback() }, LinearLayout.LayoutParams(MATCH, WRAP))
            sv.addView(label("Nombre del archivo", 14f, p.sub).apply { setPadding(0, dp(16), 0, dp(8)) })
            val et = EditText(this).apply {
                setText(voiceNameDraft ?: RecMath.timestampName("Grabacion", "m4a", System.currentTimeMillis()).removeSuffix(".m4a"))
                hint = "Ejemplo: Prueba_microfono_nuevo"
                setTextColor(p.text); setHintTextColor(p.sub); textSize = 14f
                setSingleLine(true)
                background = roundRect(withAlpha(p.surface2, 0xCC), dp(12).toFloat(), p.stroke, dp(1))
                setPadding(dp(16), dp(12), dp(16), dp(12))
                addTextChangedListener(object : TextWatcher {
                    override fun afterTextChanged(e: Editable?) { voiceNameDraft = e?.toString() }
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                })
            }
            sv.addView(et, LinearLayout.LayoutParams(MATCH, WRAP))
            sv.addView(label("Se guarda como .m4a", 12f, p.sub).apply { setPadding(dp(4), dp(8), 0, dp(16)) })
            sv.addView(neonButton("GUARDAR", p) { saveVoiceInApp() }.apply { pressFeedback() }, LinearLayout.LayoutParams(MATCH, WRAP))
            sv.addView(ghostButton("Elegir dónde guardar…", p) { saveVoiceElsewhere() }.apply { pressFeedback() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            sv.addView(smallBtn(p, "Descartar grabación", p.accent2) { confirmDiscardVoice() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
            body.addView(sv)
        }

        body.addView(
            ghostButton("Ver mis grabaciones de voz", p) { libraryVideo = false; go("library") }.apply { pressFeedback() },
            LinearLayout.LayoutParams(MATCH, WRAP)
        )
    }

    private fun startVoice() {
        if (RecorderState.voicePhase != Phase.IDLE) return
        if (RecorderState.screenPhase != Phase.IDLE && RecorderState.screenMic) {
            Toast.makeText(this, "El micrófono está en uso por el grabador de pantalla.", Toast.LENGTH_LONG).show()
            return
        }
        if (RecorderState.voicePending != null) {
            Toast.makeText(this, "Primero guarda o descarta la grabación anterior.", Toast.LENGTH_LONG).show()
            return
        }
        if (!hasMic()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_VOICE)
            return
        }
        voiceNameDraft = null
        startForegroundService(Intent(this, VoiceRecordService::class.java).setAction(VoiceRecordService.ACTION_START))
    }

    private fun finishVoiceSaved(f: java.io.File) {
        f.delete()
        RecorderState.voicePending = null
        RecorderState.voicePendingMs = 0L
        voiceNameDraft = null
        render()
    }

    private fun saveVoiceInApp() {
        val f = RecorderState.voicePending ?: return
        val name = RecMath.cleanName(
            voiceNameDraft ?: "", "m4a", RecMath.timestampName("Grabacion", "m4a", System.currentTimeMillis())
        )
        val where = if (MediaOut.needsLegacyStoragePermission(this)) "en la carpeta de la app" else "en Música/TuningFlotante"
        Thread {
            val r = try { Result.success(MediaOut.saveAudioFrom(this, f, name)) } catch (e: Exception) { Result.failure(e) }
            runOnUiThread {
                r.onSuccess { n ->
                    Toast.makeText(this, "Guardada: $n $where", Toast.LENGTH_LONG).show()
                    finishVoiceSaved(f)
                }.onFailure {
                    Toast.makeText(this, "No se pudo guardar (${it.message}). Tu grabación sigue aquí, intenta de nuevo.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun saveVoiceElsewhere() {
        val name = RecMath.cleanName(
            voiceNameDraft ?: "", "m4a", RecMath.timestampName("Grabacion", "m4a", System.currentTimeMillis())
        )
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("audio/mp4").putExtra(Intent.EXTRA_TITLE, name), REQ_SAF
            )
        } catch (_: Exception) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos.", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDiscardVoice() {
        AlertDialog.Builder(this)
            .setTitle("¿Descartar la grabación?")
            .setMessage("Se borrará y no se podrá recuperar.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Descartar") { _, _ ->
                RecorderState.voicePending?.let { finishVoiceSaved(it) }
            }.show()
    }

    // ------------------------------------------------------------------
    // Lista de grabaciones guardadas
    // ------------------------------------------------------------------

    private fun libraryScreen(p: Palette): View {
        val video = libraryVideo
        return scrollScreen(
            p, if (video) "Grabaciones de pantalla" else "Grabaciones de voz", if (video) "recorder" else "voice"
        ) { body ->
            val holder = column()
            holder.addView(label("Cargando…", 14f, p.sub))
            body.addView(holder)
            Thread {
                val items = MediaOut.list(this, video)
                runOnUiThread { if (screen == "library" && libraryVideo == video) fillLibrary(p, holder, items, video) }
            }.start()
        }
    }

    private fun fillLibrary(p: Palette, holder: LinearLayout, items: List<RecItem>, video: Boolean) {
        holder.removeAllViews()
        if (items.isEmpty()) {
            val c = card(p, null)
            c.addView(label("Aún no hay grabaciones guardadas aquí.", 14f, p.sub))
            holder.addView(c)
        }
        val df = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("es", "CO"))
        for (it in items) {
            val c = card(p, null)
            c.addView(label(it.name, 14f, p.text, true))
            val meta = (if (it.durationMs > 0) RecMath.formatTime(it.durationMs) + " · " else "") +
                RecMath.formatSize(it.size) + " · " + df.format(java.util.Date(it.dateMs))
            c.addView(label(meta, 12f, p.sub).apply { setPadding(0, dp(4), 0, dp(12)) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val mime = if (video) "video/mp4" else "audio/mp4"
            fun add(v: View) = row.addView(v, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (row.childCount > 0) marginStart = dp(8) })
            add(smallBtn(p, if (video) "▶ Ver" else "▶ Oír", p.accent) {
                if (video) Players.playVideo(this, it.uri) else Players.playAudio(this, it.uri, it.name)
            })
            add(smallBtn(p, "Compartir", p.accent) { Players.share(this, it.uri, mime) })
            add(smallBtn(p, "Eliminar", p.accent2) { confirmDelete(it) })
            c.addView(row)
            holder.addView(c)
        }
        if (!video) holder.addView(
            label("Aquí aparecen las grabaciones guardadas en Música/TuningFlotante. Las que guardaste en otra ubicación están en esa ubicación.", 12f, p.sub)
                .apply { setPadding(dp(4), dp(4), dp(4), 0) }
        )
        snapFonts(holder)
    }

    private fun confirmDelete(item: RecItem) {
        AlertDialog.Builder(this)
            .setTitle("¿Eliminar grabación?")
            .setMessage(item.name)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ ->
                if (MediaOut.delete(this, item.uri)) {
                    Toast.makeText(this, "Eliminada", Toast.LENGTH_SHORT).show()
                    render()
                } else {
                    Toast.makeText(this, "No se pudo eliminar. Bórrala desde tu galería o tus archivos.", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    // ------------------------------------------------------------------
    // Resultados de permisos y pantallas de Android
    // ------------------------------------------------------------------

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_STORAGE -> {
                if (!ok) Toast.makeText(this, "Sin ese permiso la grabación se guarda dentro de la app.", Toast.LENGTH_LONG).show()
                startScreenRecording(skipStorage = true)
            }
            REQ_MIC_SCREEN -> {
                if (!ok) {
                    Prefs.setRecAudio(this, 0)
                    Toast.makeText(this, "Sin permiso del micrófono se graba sin audio.", Toast.LENGTH_LONG).show()
                }
                startScreenRecording(skipStorage = true)
            }
            REQ_MIC_SWITCH -> {
                if (!ok) { Prefs.setRecAudio(this, 0); showMicDeniedHelp() }
                render()
            }
            REQ_MIC_VOICE -> if (ok) startVoice() else showMicDeniedHelp()
            11 -> if (!ok) showNotifDeniedHelp() else render()
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_CAPTURE -> {
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startForegroundService(
                        Intent(this, ScreenRecordService::class.java)
                            .setAction(ScreenRecordService.ACTION_START)
                            .putExtra(ScreenRecordService.EXTRA_CODE, resultCode)
                            .putExtra(ScreenRecordService.EXTRA_DATA, data)
                    )
                    Toast.makeText(this, "Grabando. Usa la notificación para pausar o detener.", Toast.LENGTH_LONG).show()
                    ui.postDelayed({ moveTaskToBack(true) }, 700)
                } else {
                    Toast.makeText(this, "Cancelaste el permiso. No se grabó nada.", Toast.LENGTH_LONG).show()
                }
            }
            REQ_SAF -> {
                val uri = data?.data
                val f = RecorderState.voicePending
                if (resultCode == Activity.RESULT_OK && uri != null && f != null) {
                    Thread {
                        val r = try { MediaOut.copyToUri(this, f, uri); Result.success(Unit) } catch (e: Exception) { Result.failure<Unit>(e) }
                        runOnUiThread {
                            r.onSuccess {
                                Toast.makeText(this, "Guardada en la ubicación que elegiste", Toast.LENGTH_LONG).show()
                                finishVoiceSaved(f)
                            }.onFailure {
                                Toast.makeText(this, "No se pudo guardar ahí (${it.message}). Tu grabación sigue aquí.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }.start()
                }
            }
        }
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
