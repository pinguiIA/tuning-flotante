package com.lasombrarx.tuningflotante

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.InputType
import android.animation.ValueAnimator
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ProgressBar
import java.io.IOException
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Servicio que dibuja encima de cualquier app:
 *  - un círculo flotante (minimizado)
 *  - la ventana flotante con la imagen
 */
class OverlayService : Service() {

    companion object {
        const val ACTION_START = "com.lasombrarx.tuningflotante.START"
        const val ACTION_IMAGE_URI = "com.lasombrarx.tuningflotante.IMAGE_URI"
        const val ACTION_PICK_CANCELED = "com.lasombrarx.tuningflotante.PICK_CANCELED"
        private const val CHANNEL = "overlay"
        private const val NOTIF_ID = 1
        private const val MAX_BYTES = 40 * 1024 * 1024
        private const val OPACITY_MIN = 5       // %
        private const val OPACITY_MAX = 100     // %
    }

    /** Error de carga con un mensaje claro para la persona. */
    private class LoadError(msg: String) : Exception(msg)

    private lateinit var wm: WindowManager
    private lateinit var pal: Palette
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var destroyed = false
    private var loadToken = 0

    // Ventana
    private var windowView: LinearLayout? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var windowAttached = false
    private var contentView: FrameLayout? = null
    private var imageView: ImageView? = null
    private var hintView: TextView? = null
    private var loadingView: ProgressBar? = null
    private var inputRow: LinearLayout? = null
    private var inputField: EditText? = null
    private var resizeHandle: TextView? = null
    private var lockIcon: IconView? = null
    private var cleanMode = false
    private var cleanBitmap: Bitmap? = null     // imagen sin fondo (se calcula una vez)
    private var cleanTried = false
    private var barView: LinearLayout? = null
    private var bottomView: LinearLayout? = null
    private var cleanBtn: IconView? = null
    private var exitCleanBtn: IconView? = null
    private var savedW = 0
    private var savedH = 0
    private var savedX = 0
    private var savedY = 0
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var zoomSeek: SeekBar? = null
    private var zoomLabel: TextView? = null
    private var opacityLabel: TextView? = null
    private var opacitySeek: SeekBar? = null
    private var locked = false
    private var fill = false
    private var currentBitmap: Bitmap? = null

    // Círculo
    private var bubbleView: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleAttached = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        pal = Pal.get(this)
        fill = Prefs.fillImage(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startFg()
        when (intent?.action) {
            ACTION_IMAGE_URI -> {
                val uri = intent.data
                showWindow()
                if (uri != null) loadFromUri(uri)
            }
            ACTION_PICK_CANCELED -> showWindow()
            else -> {
                Prefs.setEnabled(this, true)
                if (!windowAttached && !bubbleAttached) showBubble()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Al girar la pantalla todo debe seguir dentro de los límites.
        main.post { clampAll() }
    }

    override fun onDestroy() {
        destroyed = true
        loadToken++
        main.removeCallbacksAndMessages(null)
        removeWindow()
        removeBubble()
        Prefs.setEnabled(this, false)
        io.shutdownNow()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // Notificación (servicio en primer plano)
    // ------------------------------------------------------------------

    private fun createChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Ventana flotante", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun startFg() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Tuning Flotante activo")
            .setContentText("Toca para abrir la app")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    // ------------------------------------------------------------------
    // Pantalla y límites
    // ------------------------------------------------------------------

    private fun screenW(): Int = resources.displayMetrics.widthPixels
    private fun screenH(): Int = resources.displayMetrics.heightPixels

    /** Mantiene la ventana y el círculo dentro de la pantalla (p. ej. tras girar). */
    private fun clampAll() {
        if (destroyed) return
        val sw = screenW()
        val sh = screenH()
        windowParams?.let { p ->
            if (windowAttached) {
                p.width = p.width.coerceAtMost(sw)
                p.height = p.height.coerceAtMost(sh)
                val v = windowView
                val w = if (v != null && v.width > 0) minOf(v.width, p.width) else p.width
                val h = if (v != null && v.height > 0) minOf(v.height, p.height) else p.height
                p.x = p.x.coerceIn(0, maxOf(0, sw - w))
                p.y = p.y.coerceIn(0, maxOf(0, sh - h))
                try {
                    wm.updateViewLayout(windowView, p)
                } catch (_: Exception) {
                }
            }
        }
        bubbleParams?.let { p ->
            if (bubbleAttached) {
                p.x = p.x.coerceIn(0, maxOf(0, sw - p.width))
                p.y = p.y.coerceIn(0, maxOf(0, sh - p.height))
                try {
                    wm.updateViewLayout(bubbleView, p)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun haptic(v: View) {
        if (Prefs.haptics(this)) {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    // ------------------------------------------------------------------
    // Parámetros de ventana
    // ------------------------------------------------------------------

    private fun makeParams(w: Int, h: Int, focusable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (!focusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        return WindowManager.LayoutParams(
            w, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
    }

    private fun setWindowFocusable(f: Boolean) {
        val p = windowParams ?: return
        p.flags = if (f) {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (windowAttached) {
            try {
                wm.updateViewLayout(windowView, p)
            } catch (_: Exception) {
            }
        }
    }

    // ------------------------------------------------------------------
    // Mostrar / ocultar
    // ------------------------------------------------------------------

    private fun showWindow() {
        if (destroyed) return
        if (windowView == null) buildWindow()
        removeBubble()
        if (!windowAttached) {
            try {
                wm.addView(windowView, windowParams)
                windowAttached = true
            } catch (_: Exception) {
                toast("No se pudo mostrar la ventana. Revisa el permiso de superposición.")
            }
        }
    }

    private fun showBubble() {
        if (destroyed) return
        removeWindow()
        if (bubbleView == null) buildBubble()
        if (!bubbleAttached) {
            try {
                wm.addView(bubbleView, bubbleParams)
                bubbleAttached = true
            } catch (_: Exception) {
                toast("No se pudo mostrar el círculo. Revisa el permiso de superposición.")
            }
        }
        clampAll()
    }

    private fun removeWindow() {
        if (windowAttached) {
            hideInput()
            try {
                wm.removeView(windowView)
            } catch (_: Exception) {
            }
            windowAttached = false
        }
    }

    private fun removeBubble() {
        if (bubbleAttached) {
            try {
                wm.removeView(bubbleView)
            } catch (_: Exception) {
            }
            bubbleAttached = false
        }
    }

    // ------------------------------------------------------------------
    // Círculo flotante
    // ------------------------------------------------------------------

    private fun buildBubble() {
        val p = pal
        val level = Prefs.bubbleSize(this).coerceIn(0, 2)
        val size = dp(intArrayOf(46, 58, 72)[level])
        val tv = TextView(this).apply {
            text = "TF"
            gravity = Gravity.CENTER
            textSize = floatArrayOf(14f, 17f, 21f)[level]
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.onAccent)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColors(intArrayOf(p.accent, p.accent2))
                setStroke(dp(2), 0xCCFFFFFF.toInt())
            }
            elevation = dp(6).toFloat()
        }
        val params = makeParams(size, size, false).apply {
            x = screenW() - size - dp(8)
            y = screenH() / 3
        }
        attachDrag(tv, params, tv, { true }, { haptic(tv); showWindow() }) { snapBubble() }
        bubbleView = tv
        bubbleParams = params
    }

    /** Pega el círculo al borde izquierdo o derecho (si está activado en Ajustes). */
    private fun snapBubble() {
        if (!Prefs.snapEdges(this)) return
        val p = bubbleParams ?: return
        val v = bubbleView ?: return
        if (!bubbleAttached) return
        val margin = dp(6)
        val target = if (p.x + p.width / 2 < screenW() / 2) margin else screenW() - p.width - margin
        ValueAnimator.ofInt(p.x, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                if (!bubbleAttached || destroyed) return@addUpdateListener
                p.x = it.animatedValue as Int
                try {
                    wm.updateViewLayout(v, p)
                } catch (_: Exception) {
                }
            }
            start()
        }
    }

    // ------------------------------------------------------------------
    // Ventana flotante
    // ------------------------------------------------------------------

    private fun buildWindow() {
        val p = pal
        val sizes = arrayOf(intArrayOf(220, 290), intArrayOf(290, 370), intArrayOf(350, 450))
        val sz = sizes[Prefs.windowSize(this).coerceIn(0, 2)]
        val w = minOf(dp(sz[0]), screenW())
        val h = minOf(dp(sz[1]), screenH())

        // El fondo del contenedor es solo el borde: el centro queda transparente
        // para que, con poca opacidad, se vea lo que hay debajo (el juego).
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(0x00000000, dp(16).toFloat(), p.accent, dp(2))
            setPadding(dp(2), dp(2), dp(2), dp(2))
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }

        // ---- Barra de botones ----
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.surface2)
        }

        fun barBtn(kind: IconKind, color: Int = p.text, onClick: ((IconView) -> Unit)?): IconView =
            IconView(this, kind, color).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                if (onClick != null) {
                    isClickable = true
                    setOnClickListener { v ->
                        haptic(v)
                        pop(v)
                        onClick(v as IconView)
                    }
                }
            }

        val moveBtn = barBtn(IconKind.MOVE, p.sub, null)
        val linkBtn = barBtn(IconKind.LINK) { toggleInput() }
        val galBtn = barBtn(IconKind.GALLERY) { pickImage() }
        val cleanB = barBtn(IconKind.CLEAN) { enterClean() }
        cleanB.alpha = if (currentBitmap == null) 0.35f else 1f
        val lockBtn = barBtn(if (locked) IconKind.LOCK_CLOSED else IconKind.LOCK_OPEN) { toggleLock() }
        val minBtn = barBtn(IconKind.MINIMIZE) { showBubble() }
        val closeBtn = barBtn(IconKind.CLOSE, p.accent2) { stopSelf() }

        bar.addView(moveBtn)
        bar.addView(linkBtn)
        bar.addView(galBtn)
        bar.addView(cleanB)
        bar.addView(lockBtn)
        bar.addView(minBtn)
        bar.addView(closeBtn)

        // ---- Contenido ----
        // Sin imagen: fondo oscuro con el mensaje. Con imagen: transparente.
        val content = FrameLayout(this)
        val img = ImageView(this).apply {
            scaleType = if (fill) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            currentBitmap?.let { setImageBitmap(it) }
        }
        content.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))

        val hint = TextView(this).apply {
            text = "Pega un enlace\no elige una imagen de la galería"
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(p.sub)
            visibility = if (currentBitmap == null) View.VISIBLE else View.GONE
        }
        content.addView(hint, FrameLayout.LayoutParams(MATCH, MATCH))

        val loading = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(p.accent)
            visibility = View.GONE
        }
        content.addView(loading, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))

        // Botón pequeño y discreto para salir del modo "solo imagen"
        val exitClean = IconView(this, IconKind.CLEAN, 0xFFFFFFFF.toInt()).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x99000000.toInt())
            }
            alpha = 0.5f
            visibility = View.GONE
            isClickable = true
            setOnClickListener { haptic(it); exitClean() }
        }
        content.addView(exitClean, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(4), dp(4), 0)
        })

        // Fila para pegar el enlace
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.surface2)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        val field = EditText(this).apply {
            this.hint = "Enlace de la imagen (https://…)"
            textSize = 13f
            setTextColor(p.text)
            setHintTextColor(p.sub)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            background = roundRect(p.surface, dp(8).toFloat(), p.stroke, dp(1))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    submitLink()
                    true
                } else {
                    false
                }
            }
        }

        fun miniBtn(t: String, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = t
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(p.onAccent)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = gradientRect(p.accent, p.accent2, dp(8).toFloat())
                setOnClickListener { haptic(it); onClick() }
            }

        row.addView(field, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(miniBtn("Pegar") { pasteFromClipboard() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(6) })
        row.addView(miniBtn("OK") { submitLink() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(6) })
        content.addView(row, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        // ---- Filas inferiores: zoom y opacidad (mismo estilo) + esquina ----
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.surface2)
        }
        fun sliderRow(name: String, valueText: String): Triple<LinearLayout, SeekBar, TextView> {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }
            r.addView(label(name, 11f, p.sub).apply { minWidth = dp(54) })
            val sb = SeekBar(this).apply {
                progressTintList = ColorStateList.valueOf(p.accent)
                thumbTintList = ColorStateList.valueOf(p.accent2)
            }
            val v = label(valueText, 12f, p.accent, true).apply {
                gravity = Gravity.CENTER
                minWidth = dp(42)
                setPadding(dp(4), 0, dp(4), 0)
            }
            r.addView(sb, LinearLayout.LayoutParams(0, dp(30), 1f))
            r.addView(v, LinearLayout.LayoutParams(WRAP, dp(30)))
            return Triple(r, sb, v)
        }
        fun animateTo(sb: SeekBar, target: Int, onEnd: (() -> Unit)? = null) {
            ValueAnimator.ofInt(sb.progress, target).apply {
                duration = 250
                addUpdateListener { a -> sb.progress = a.animatedValue as Int }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        onEnd?.invoke()
                    }
                })
                start()
            }
        }

        // Zoom: 1x (tamaño original) hasta 5x
        val (zRow, zSeek, zText) = sliderRow("Zoom", "1.0x")
        zSeek.max = ZoomMath.STEPS
        zSeek.progress = 0
        zSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                setZoom(ZoomMath.scaleFor(v))
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        zRow.addView(View(this), LinearLayout.LayoutParams(dp(40), dp(30)))   // alinea con la esquina
        zText.setOnClickListener { haptic(it); animateTo(zSeek, 0) }          // tocar = volver a 1x

        // Opacidad: 5% a 100% (solo afecta a la imagen)
        val initial = Prefs.initialOpacity(this)
        val (oRow, seek, pct) = sliderRow("Opacidad", "$initial%")
        seek.max = OPACITY_MAX - OPACITY_MIN
        seek.progress = initial - OPACITY_MIN
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                val percent = OPACITY_MIN + v
                // Solo la imagen cambia: la barra y los botones siguen visibles.
                img.alpha = percent / 100f
                pct.text = "$percent%"
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                // Se recuerda la última opacidad elegida para la próxima vez
                Prefs.setInitialOpacity(this@OverlayService, OPACITY_MIN + (s?.progress ?: 0))
            }
        })
        img.alpha = initial / 100f
        pct.setOnClickListener {
            haptic(it)
            animateTo(seek, seek.max) {
                Prefs.setInitialOpacity(this@OverlayService, OPACITY_MAX)
            }
        }
        val handle = TextView(this).apply {
            text = "◢"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(p.accent)
        }
        oRow.addView(handle, LinearLayout.LayoutParams(dp(40), dp(30)))
        bottom.addView(zRow, LinearLayout.LayoutParams(MATCH, dp(30)))
        bottom.addView(oRow, LinearLayout.LayoutParams(MATCH, dp(30)))

        root.addView(bar, LinearLayout.LayoutParams(MATCH, dp(38)))
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(bottom, LinearLayout.LayoutParams(MATCH, dp(60)))

        // Mover la imagen con el dedo cuando está ampliada (la ventana no cambia de tamaño ni de sitio).
        // Sin zoom, este listener no toma el toque y la ventana se arrastra como siempre.
        img.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var px0 = 0f
            var py0 = 0f
            var panning = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!ZoomMath.isZoomed(zoom)) return false
                        panning = true
                        sx = e.rawX
                        sy = e.rawY
                        px0 = panX
                        py0 = panY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!panning) return false
                        panX = px0 + (e.rawX - sx)
                        panY = py0 + (e.rawY - sy)
                        applyZoomPan()
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val was = panning
                        panning = false
                        return was
                    }
                }
                return false
            }
        })
        // Si la ventana cambia de tamaño, el movimiento se vuelve a ajustar a los límites
        img.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyZoomPan() }

        val params = makeParams(w, h, false).apply {
            x = dp(24).coerceAtMost(maxOf(0, screenW() - w))
            y = dp(120).coerceAtMost(maxOf(0, screenH() - h))
        }

        attachDrag(content, params, root, { !locked }, null, null)
        attachDrag(moveBtn, params, root, { !locked }, null, null)
        attachResize(handle, params, root)

        windowView = root
        windowParams = params
        contentView = content
        imageView = img
        hintView = hint
        loadingView = loading
        inputRow = row
        inputField = field
        resizeHandle = handle
        lockIcon = lockBtn
        opacityLabel = pct
        opacitySeek = seek
        zoomSeek = zSeek
        zoomLabel = zText
        barView = bar
        bottomView = bottom
        cleanBtn = cleanB
        exitCleanBtn = exitClean

        applyBackground()
        applyLockState(animate = false)
    }

    /** Fondo oscuro solo cuando no hay imagen; con imagen es transparente. */
    private fun applyBackground() {
        val p = pal
        contentView?.setBackgroundColor(
            if (currentBitmap == null) (if (p.light) 0xFFE9EDF8.toInt() else 0xFF0E1020.toInt()) else 0x00000000
        )
    }

    /** Un solo lugar que sincroniza icono, movimiento y cambio de tamaño. */
    private fun applyLockState(animate: Boolean) {
        lockIcon?.kind = if (locked) IconKind.LOCK_CLOSED else IconKind.LOCK_OPEN
        lockIcon?.setIconColor(if (locked) pal.accent else pal.text)
        resizeHandle?.apply {
            isEnabled = !locked
            if (animate) animate().alpha(if (locked) 0.25f else 1f).setDuration(180).start()
            else alpha = if (locked) 0.25f else 1f
        }
        if (animate) lockIcon?.let { pop(it) }
    }

    private fun toggleLock() {
        locked = !locked
        applyLockState(animate = true)
        toast(if (locked) "Ventana bloqueada" else "Ventana desbloqueada")
    }

    /**
     * Modo "solo imagen": se oculta la barra, el borde y los controles, y la ventana se ajusta
     * al tamaño de la imagen (así no tapa toques del juego en espacios vacíos).
     * Sin imagen cargada no hace nada.
     */
    private fun enterClean() {
        val bmp = currentBitmap
        val root = windowView
        val p = windowParams
        val c = contentView
        if (bmp == null) {
            toast("Primero sube una imagen para usar este modo")
            return
        }
        if (cleanMode || root == null || p == null || c == null || !windowAttached) return
        hideInput()
        // La primera vez se quita el fondo liso de la imagen (en segundo plano) y luego se entra al modo
        if (!cleanTried) {
            prepareCutout(bmp) { enterClean() }
            return
        }
        savedW = p.width
        savedH = p.height
        savedX = p.x
        savedY = p.y
        val cw = c.width
        val ch = c.height
        val disp = ZoomMath.displayedSize(bmp.width, bmp.height, cw, ch, false)
        val nw = maxOf(dp(48), disp[0].toInt()).coerceAtMost(screenW())
        val nh = maxOf(dp(48), disp[1].toInt()).coerceAtMost(screenH())
        val ox = root.paddingLeft + (cw - nw) / 2
        val oy = root.paddingTop + (barView?.height ?: 0) + (ch - nh) / 2

        barView?.visibility = View.GONE
        bottomView?.visibility = View.GONE
        root.setPadding(0, 0, 0, 0)
        root.background = roundRect(0x00000000, 0f)
        root.clipToOutline = false
        imageView?.scaleType = ImageView.ScaleType.FIT_CENTER
        imageView?.setImageBitmap(cleanBitmap ?: bmp)
        p.width = nw
        p.height = nh
        p.x = (p.x + ox).coerceIn(0, maxOf(0, screenW() - nw))
        p.y = (p.y + oy).coerceIn(0, maxOf(0, screenH() - nh))
        exitCleanBtn?.visibility = View.VISIBLE
        cleanMode = true
        try {
            wm.updateViewLayout(root, p)
        } catch (_: Exception) {
        }
        toast("Modo solo imagen. Toca el botón de la esquina para volver")
    }

    /** Quita el fondo liso en segundo plano. Si no hay fondo liso, se usa la imagen tal cual. */
    private fun prepareCutout(src: Bitmap, then: () -> Unit) {
        setLoading(true)
        try {
            io.execute {
                var result: Bitmap? = null
                try {
                    val w = src.width
                    val h = src.height
                    val px = IntArray(w * h)
                    src.getPixels(px, 0, w, 0, 0, w, h)
                    if (BgRemover.process(px, w, h)) {
                        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        out.setPixels(px, 0, w, 0, 0, w, h)
                        result = out
                    }
                } catch (_: Throwable) {
                    result = null    // sin memoria u otro problema: se muestra la imagen original
                }
                val r = result
                main.post {
                    if (destroyed || src !== currentBitmap) return@post   // la imagen cambió mientras tanto
                    setLoading(false)
                    cleanTried = true
                    cleanBitmap = r
                    if (r == null) toast("No se detectó un fondo liso: se muestra la imagen tal cual")
                    then()
                }
            }
        } catch (_: Exception) {
            setLoading(false)
        }
    }

    private fun exitClean() {
        val root = windowView
        val p = windowParams
        if (!cleanMode || root == null || p == null) return
        cleanMode = false
        barView?.visibility = View.VISIBLE
        bottomView?.visibility = View.VISIBLE
        root.setPadding(dp(2), dp(2), dp(2), dp(2))
        root.background = roundRect(0x00000000, dp(16).toFloat(), pal.accent, dp(2))
        root.clipToOutline = true
        imageView?.scaleType =
            if (fill) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        exitCleanBtn?.visibility = View.GONE
        currentBitmap?.let { imageView?.setImageBitmap(it) }   // vuelve la imagen original
        p.width = savedW
        p.height = savedH
        p.x = p.x.coerceIn(0, maxOf(0, screenW() - savedW))
        p.y = p.y.coerceIn(0, maxOf(0, screenH() - savedH))
        try {
            wm.updateViewLayout(root, p)
        } catch (_: Exception) {
        }
        applyZoomPan()
    }

    /** Cambia el zoom de la imagen (solo la imagen, nunca la ventana). */
    private fun setZoom(scale: Float) {
        zoom = scale
        zoomLabel?.text = String.format(java.util.Locale.US, "%.1fx", scale)
        // Al volver a 1x la imagen regresa sola al centro y ya no se puede mover
        if (!ZoomMath.isZoomed(scale)) {
            panX = 0f
            panY = 0f
        }
        applyZoomPan()
    }

    /** Aplica zoom y desplazamiento, sin salirse de los límites. */
    private fun applyZoomPan() {
        val img = imageView ?: return
        val bmp = currentBitmap
        if (!ZoomMath.isZoomed(zoom) || bmp == null) {
            panX = 0f
            panY = 0f
        } else {
            val disp = ZoomMath.displayedSize(bmp.width, bmp.height, img.width, img.height, fill)
            val lim = ZoomMath.maxPan(disp[0], disp[1], img.width, img.height, zoom)
            panX = ZoomMath.clamp(panX, lim[0])
            panY = ZoomMath.clamp(panY, lim[1])
        }
        img.pivotX = img.width / 2f
        img.pivotY = img.height / 2f
        img.scaleX = zoom
        img.scaleY = zoom
        img.translationX = panX
        img.translationY = panY
    }

    /** Vuelve a 1x y al centro (p. ej. al cargar otra imagen). */
    private fun resetZoom() {
        zoomSeek?.progress = 0
        setZoom(1f)
    }

    private fun pop(v: View) {
        v.animate().cancel()
        v.scaleX = 1f
        v.scaleY = 1f
        v.animate().scaleX(0.75f).scaleY(0.75f).setDuration(70).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(160)
                .setInterpolator(OvershootInterpolator(3f)).start()
        }.start()
    }

    // ------------------------------------------------------------------
    // Arrastrar y redimensionar
    // ------------------------------------------------------------------

    private fun attachDrag(
        handle: View,
        params: WindowManager.LayoutParams,
        target: View,
        canDrag: () -> Boolean,
        onTap: (() -> Unit)?,
        onDrop: (() -> Unit)?
    ) {
        val slop = dp(6)
        handle.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var ox = 0
            var oy = 0
            var moved = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX
                        sy = e.rawY
                        ox = params.x
                        oy = params.y
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - sx).toInt()
                        val dy = (e.rawY - sy).toInt()
                        if (!moved && (abs(dx) > slop || abs(dy) > slop)) moved = true
                        if (moved && canDrag()) {
                            val w = if (target.width > 0) target.width else params.width
                            val h = if (target.height > 0) target.height else params.height
                            params.x = (ox + dx).coerceIn(0, maxOf(0, screenW() - w))
                            params.y = (oy + dy).coerceIn(0, maxOf(0, screenH() - h))
                            try {
                                wm.updateViewLayout(target, params)
                            } catch (_: Exception) {
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) onTap?.invoke() else if (canDrag()) onDrop?.invoke()
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })
    }

    private fun attachResize(handle: View, params: WindowManager.LayoutParams, target: View) {
        val minW = dp(220)
        val minH = dp(230)
        handle.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var w0 = 0
            var h0 = 0
            var active = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        // Bloqueada: no se puede cambiar el tamaño
                        if (locked) return true
                        active = true
                        sx = e.rawX
                        sy = e.rawY
                        w0 = params.width
                        h0 = params.height
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (locked || !active) return true
                        // El tamaño máximo es lo que queda de pantalla desde la esquina de la ventana
                        val maxW = maxOf(minW.coerceAtMost(screenW()), screenW() - params.x)
                        val maxH = maxOf(minH.coerceAtMost(screenH()), screenH() - params.y)
                        params.width = (w0 + (e.rawX - sx).toInt())
                            .coerceIn(minW.coerceAtMost(maxW), maxW)
                        params.height = (h0 + (e.rawY - sy).toInt())
                            .coerceIn(minH.coerceAtMost(maxH), maxH)
                        try {
                            wm.updateViewLayout(target, params)
                        } catch (_: Exception) {
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        active = false
                        return true
                    }
                }
                return false
            }
        })
    }

    // ------------------------------------------------------------------
    // Entrada de enlace
    // ------------------------------------------------------------------

    private fun toggleInput() {
        if (inputRow?.visibility == View.VISIBLE) hideInput() else showInput()
    }

    private fun showInput() {
        inputRow?.visibility = View.VISIBLE
        setWindowFocusable(true)
        val f = inputField ?: return
        f.requestFocus()
        main.postDelayed({
            if (destroyed) return@postDelayed
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(f, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    private fun hideInput() {
        if (inputRow?.visibility != View.VISIBLE) return
        inputRow?.visibility = View.GONE
        val f = inputField
        if (f != null) {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(f.windowToken, 0)
        }
        setWindowFocusable(false)
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val t = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(this)?.toString()
        } else {
            null
        }
        if (t.isNullOrBlank()) {
            toast("El portapapeles está vacío")
        } else {
            inputField?.setText(t.trim())
            inputField?.setSelection(inputField?.text?.length ?: 0)
        }
    }

    private fun submitLink() {
        val url = inputField?.text?.toString()?.trim().orEmpty()
        hideInput()
        if (url.isEmpty()) {
            toast("Escribe o pega un enlace primero")
            return
        }
        loadFromUrl(url)
    }

    private fun pickImage() {
        hideInput()
        removeWindow()
        try {
            startActivity(
                Intent(this, PickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            showWindow()
            toast("No se pudo abrir la galería. Abre la app e inténtalo de nuevo.")
        }
    }

    // ------------------------------------------------------------------
    // Carga de imágenes (en segundo plano, sin bloquear la pantalla)
    // ------------------------------------------------------------------

    private fun setLoading(on: Boolean) {
        loadingView?.visibility = if (on) View.VISIBLE else View.GONE
        if (on) hintView?.visibility = View.GONE
        else if (currentBitmap == null) hintView?.visibility = View.VISIBLE
    }

    private fun loadFromUrl(raw: String) {
        val url = raw.trim()
        if (!(url.startsWith("http://", true) || url.startsWith("https://", true))) {
            toast("El enlace debe empezar con http:// o https://")
            return
        }
        try {
            URL(url)
        } catch (_: MalformedURLException) {
            toast("El enlace no es válido")
            return
        }
        startLoad { downloadBitmap(url) }
    }

    private fun loadFromUri(uri: Uri) {
        startLoad {
            val stream = contentResolver.openInputStream(uri)
                ?: throw LoadError("No se pudo abrir esa imagen")
            val bytes = stream.use { readCapped(it) }
            decodeSampled(bytes) ?: throw LoadError("Ese archivo no es una imagen válida")
        }
    }

    /** Ejecuta la carga en el hilo de fondo y reporta el resultado en el hilo principal. */
    private fun startLoad(job: () -> Bitmap) {
        val token = ++loadToken
        setLoading(true)
        try {
            io.execute {
                var bmp: Bitmap? = null
                var error: String? = null
                try {
                    bmp = job()
                } catch (e: LoadError) {
                    error = e.message
                } catch (e: OutOfMemoryError) {
                    error = "La imagen es demasiado grande para este teléfono"
                } catch (e: UnknownHostException) {
                    error = "Sin conexión a internet o el sitio no existe"
                } catch (e: SocketTimeoutException) {
                    error = "El servidor tardó demasiado en responder"
                } catch (e: IOException) {
                    error = "Error de conexión al descargar la imagen"
                } catch (e: Exception) {
                    error = "No se pudo cargar la imagen"
                }
                val result = bmp
                val msg = error
                main.post {
                    if (destroyed || token != loadToken) return@post
                    setLoading(false)
                    if (result != null) {
                        setBitmap(result)
                    } else {
                        toast(msg ?: "No se pudo cargar la imagen")
                    }
                }
            }
        } catch (_: Exception) {
            setLoading(false)
        }
    }

    private fun downloadBitmap(raw: String): Bitmap {
        val conn = URL(raw).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) TuningFlotante")
            val code = conn.responseCode
            if (code !in 200..299) {
                throw LoadError("El servidor respondió con error ($code)")
            }
            val len = conn.contentLengthLong
            if (len > MAX_BYTES) throw LoadError("La imagen es demasiado grande (máximo 40 MB)")
            val bytes = conn.inputStream.use { readCapped(it) }
            return decodeSampled(bytes) ?: run {
                val type = conn.contentType.orEmpty()
                if (type.isNotEmpty() && !type.startsWith("image/", true)) {
                    throw LoadError("El enlace no es una imagen directa")
                }
                throw LoadError("El enlace no tiene una imagen válida")
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Lee como máximo MAX_BYTES para no llenar la memoria. */
    private fun readCapped(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_BYTES) throw LoadError("La imagen es demasiado grande (máximo 40 MB)")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun setBitmap(bmp: Bitmap) {
        currentBitmap = bmp
        imageView?.setImageBitmap(bmp)
        hintView?.visibility = View.GONE
        cleanBitmap = null
        cleanTried = false
        applyBackground()
        resetZoom()
        cleanBtn?.animate()?.alpha(1f)?.setDuration(200)?.start()
    }

    private fun decodeSampled(bytes: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var s = 1
        while (o.outWidth / s > 2048 || o.outHeight / s > 2048) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2) ?: return null

        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val deg = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (deg == 0f) return bmp
        return try {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
        } catch (_: Exception) {
            bmp
        }
    }

    private fun toast(msg: String) {
        main.post {
            if (!destroyed) Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
