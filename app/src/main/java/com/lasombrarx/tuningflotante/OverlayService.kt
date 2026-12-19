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
import android.view.Gravity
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
    }

    private lateinit var wm: WindowManager
    private lateinit var pal: Palette
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    // Ventana
    private var windowView: LinearLayout? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var windowAttached = false
    private var imageView: ImageView? = null
    private var hintView: TextView? = null
    private var inputRow: LinearLayout? = null
    private var inputField: EditText? = null
    private var resizeHandle: TextView? = null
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
                if (uri != null) loadFromUri(uri) else showWindow()
            }
            ACTION_PICK_CANCELED -> showWindow()
            else -> {
                Prefs.setEnabled(this, true)
                if (!windowAttached && !bubbleAttached) showBubble()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        removeWindow()
        removeBubble()
        Prefs.setEnabled(this, false)
        io.shutdown()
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
        if (windowAttached) wm.updateViewLayout(windowView, p)
    }

    // ------------------------------------------------------------------
    // Mostrar / ocultar
    // ------------------------------------------------------------------

    private fun showWindow() {
        if (windowView == null) buildWindow()
        removeBubble()
        if (!windowAttached) {
            wm.addView(windowView, windowParams)
            windowAttached = true
        }
    }

    private fun showBubble() {
        removeWindow()
        if (bubbleView == null) buildBubble()
        if (!bubbleAttached) {
            wm.addView(bubbleView, bubbleParams)
            bubbleAttached = true
        }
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
        val dm = resources.displayMetrics
        val params = makeParams(size, size, false).apply {
            x = dm.widthPixels - size - dp(8)
            y = dm.heightPixels / 3
        }
        attachDrag(tv, params, tv, { true }) { showWindow() }
        bubbleView = tv
        bubbleParams = params
    }

    // ------------------------------------------------------------------
    // Ventana flotante
    // ------------------------------------------------------------------

    private fun buildWindow() {
        val p = pal
        val dm = resources.displayMetrics
        val sizes = arrayOf(intArrayOf(220, 290), intArrayOf(290, 370), intArrayOf(350, 450))
        val sz = sizes[Prefs.windowSize(this).coerceIn(0, 2)]
        val w = minOf(dp(sz[0]), dm.widthPixels)
        val h = minOf(dp(sz[1]), dm.heightPixels)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(p.surface, dp(16).toFloat(), p.accent, dp(2))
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

        fun barBtn(t: String, onClick: ((TextView) -> Unit)?): TextView =
            TextView(this).apply {
                text = t
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(p.text)
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
                if (onClick != null) setOnClickListener { v -> onClick(v as TextView) }
            }

        val moveBtn = barBtn("✥", null)
        val linkBtn = barBtn("🔗") { toggleInput() }
        val galBtn = barBtn("🖼") { pickImage() }
        val fitBtn = barBtn(if (fill) "▣" else "▢") { b ->
            fill = !fill
            b.text = if (fill) "▣" else "▢"
            imageView?.scaleType =
                if (fill) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            toast(if (fill) "Imagen: llenar la ventana" else "Imagen: completa")
        }
        val lockBtn = barBtn(if (locked) "🔒" else "🔓") { b ->
            locked = !locked
            b.text = if (locked) "🔒" else "🔓"
            resizeHandle?.visibility = if (locked) View.INVISIBLE else View.VISIBLE
            toast(if (locked) "Ventana bloqueada" else "Ventana desbloqueada")
        }
        val minBtn = barBtn("—") { showBubble() }
        val closeBtn = barBtn("✕") { stopSelf() }
        closeBtn.setTextColor(p.accent2)

        bar.addView(moveBtn)
        bar.addView(linkBtn)
        bar.addView(galBtn)
        bar.addView(fitBtn)
        bar.addView(lockBtn)
        bar.addView(minBtn)
        bar.addView(closeBtn)

        // ---- Contenido ----
        val content = FrameLayout(this).apply {
            setBackgroundColor(if (p.light) 0xFFE9EDF8.toInt() else 0xFF0E1020.toInt())
        }
        val img = ImageView(this).apply {
            scaleType = if (fill) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            currentBitmap?.let { setImageBitmap(it) }
        }
        content.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))

        val hint = TextView(this).apply {
            text = "Pega un enlace 🔗\no elige una imagen 🖼"
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(p.sub)
            visibility = if (currentBitmap == null) View.VISIBLE else View.GONE
        }
        content.addView(hint, FrameLayout.LayoutParams(MATCH, MATCH))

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
                setOnClickListener { onClick() }
            }

        row.addView(field, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(miniBtn("Pegar") { pasteFromClipboard() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(6) })
        row.addView(miniBtn("OK") { submitLink() },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(6) })
        content.addView(row, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        // ---- Fila inferior: opacidad + esquina ----
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.surface2)
            setPadding(dp(10), 0, 0, 0)
        }
        bottom.addView(label("☼", 14f, p.sub))
        val seek = SeekBar(this).apply {
            max = 80
            progress = 80
            progressTintList = ColorStateList.valueOf(p.accent)
            thumbTintList = ColorStateList.valueOf(p.accent2)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    img.alpha = (20 + v) / 100f
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        bottom.addView(seek, LinearLayout.LayoutParams(0, dp(34), 1f))
        val handle = TextView(this).apply {
            text = "◢"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(p.accent)
            visibility = if (locked) View.INVISIBLE else View.VISIBLE
        }
        bottom.addView(handle, LinearLayout.LayoutParams(dp(40), dp(34)))

        root.addView(bar, LinearLayout.LayoutParams(MATCH, dp(36)))
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(bottom, LinearLayout.LayoutParams(MATCH, dp(34)))

        val params = makeParams(w, h, false).apply {
            x = dp(24)
            y = dp(120)
        }

        attachDrag(content, params, root, { !locked }, null)
        attachDrag(moveBtn, params, root, { !locked }, null)
        attachResize(handle, params, root)

        windowView = root
        windowParams = params
        imageView = img
        hintView = hint
        inputRow = row
        inputField = field
        resizeHandle = handle
    }

    // ------------------------------------------------------------------
    // Arrastrar y redimensionar
    // ------------------------------------------------------------------

    private fun attachDrag(
        handle: View,
        params: WindowManager.LayoutParams,
        target: View,
        canDrag: () -> Boolean,
        onTap: (() -> Unit)?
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
                            val dm = resources.displayMetrics
                            params.x = (ox + dx).coerceIn(0, maxOf(0, dm.widthPixels - target.width))
                            params.y = (oy + dy).coerceIn(0, maxOf(0, dm.heightPixels - target.height))
                            try {
                                wm.updateViewLayout(target, params)
                            } catch (_: Exception) {
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) onTap?.invoke()
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun attachResize(handle: View, params: WindowManager.LayoutParams, target: View) {
        val minW = dp(220)
        val minH = dp(200)
        handle.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var w0 = 0
            var h0 = 0

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX
                        sy = e.rawY
                        w0 = params.width
                        h0 = params.height
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dm = resources.displayMetrics
                        params.width = (w0 + (e.rawX - sx).toInt()).coerceIn(minW, dm.widthPixels)
                        params.height = (h0 + (e.rawY - sy).toInt()).coerceIn(minH, dm.heightPixels)
                        try {
                            wm.updateViewLayout(target, params)
                        } catch (_: Exception) {
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> return true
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
        if (url.isEmpty()) return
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
    // Carga de imágenes
    // ------------------------------------------------------------------

    private fun loadFromUrl(raw: String) {
        if (!(raw.startsWith("http://") || raw.startsWith("https://"))) {
            toast("El enlace debe empezar con http:// o https://")
            return
        }
        toast("Cargando imagen…")
        io.execute {
            var bmp: Bitmap? = null
            try {
                val conn = URL(raw).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) TuningFlotante")
                if (conn.contentLength in 1..MAX_BYTES || conn.contentLength <= 0) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    if (bytes.size <= MAX_BYTES) bmp = decodeSampled(bytes)
                }
                conn.disconnect()
            } catch (_: Exception) {
            }
            val result = bmp
            main.post {
                if (result != null) {
                    setBitmap(result)
                } else {
                    toast("No se pudo cargar. El enlace debe ser directo a una imagen.")
                }
                showWindow()
            }
        }
    }

    private fun loadFromUri(uri: Uri) {
        io.execute {
            var bmp: Bitmap? = null
            try {
                contentResolver.openInputStream(uri)?.use { s ->
                    val bytes = s.readBytes()
                    if (bytes.size <= MAX_BYTES) bmp = decodeSampled(bytes)
                }
            } catch (_: Exception) {
            }
            val result = bmp
            main.post {
                if (result != null) {
                    setBitmap(result)
                } else {
                    toast("No se pudo abrir esa imagen")
                }
                showWindow()
            }
        }
    }

    private fun setBitmap(bmp: Bitmap) {
        currentBitmap = bmp
        imageView?.setImageBitmap(bmp)
        hintView?.visibility = View.GONE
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
        main.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }
}
