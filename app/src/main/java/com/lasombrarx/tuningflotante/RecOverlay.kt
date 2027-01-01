package com.lasombrarx.tuningflotante

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot

/** Capa de anotaciones: trazos del lápiz. Está en pantalla, así que SÍ sale en el video. */
class AnnoView(context: Context) : View(context) {
    enum class Tool { PEN, HIGHLIGHT, ERASER }

    private class Stroke(val path: Path, val paint: Paint, val xs: ArrayList<Float>, val ys: ArrayList<Float>)

    private val strokes = ArrayList<Stroke>()
    private var current: Stroke? = null
    var tool = Tool.PEN
    var color = Color.RED
    var widthPx = context.dp(5).toFloat()
    var drawing = false           // true = recibe toques (modo lápiz abierto)
    private var lastX = 0f
    private var lastY = 0f
    private val ripple = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(3).toFloat() }
    private var touchX = -1f
    private var touchY = -1f
    var showRipple = false

    private fun newPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        if (tool == Tool.HIGHLIGHT) {
            strokeWidth = widthPx * 3f
            this.color = (color and 0x00FFFFFF) or 0x77000000
        } else {
            strokeWidth = widthPx
            this.color = this@AnnoView.color
        }
    }

    fun undo() { if (strokes.isNotEmpty()) { strokes.removeAt(strokes.size - 1); invalidate() } }
    fun clearAll() { strokes.clear(); current = null; invalidate() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!drawing) return false
        val x = e.x
        val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchX = x; touchY = y
                if (tool == Tool.ERASER) {
                    eraseAt(x, y)
                } else {
                    val p = Path().apply { moveTo(x, y); lineTo(x + 0.1f, y + 0.1f) }
                    val s = Stroke(p, newPaint(), arrayListOf(x), arrayListOf(y))
                    current = s
                    strokes.add(s)
                    lastX = x; lastY = y
                }
            }
            MotionEvent.ACTION_MOVE -> {
                touchX = x; touchY = y
                if (tool == Tool.ERASER) eraseAt(x, y)
                else current?.let { s ->
                    s.path.quadTo(lastX, lastY, (x + lastX) / 2f, (y + lastY) / 2f)
                    s.xs.add(x); s.ys.add(y)
                    lastX = x; lastY = y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { current = null; touchX = -1f }
        }
        invalidate()
        return true
    }

    /** Borrador: quita los trazos que toca el dedo. */
    private fun eraseAt(x: Float, y: Float) {
        val r = maxOf(widthPx * 2f, context.dp(14).toFloat())
        val it = strokes.iterator()
        while (it.hasNext()) {
            val s = it.next()
            val near = (0 until s.xs.size).any { i -> hypot(s.xs[i] - x, s.ys[i] - y) < r + s.paint.strokeWidth / 2f }
            if (near) it.remove()
        }
    }

    override fun onDraw(canvas: Canvas) {
        for (s in strokes) canvas.drawPath(s.path, s.paint)
        if (showRipple && touchX >= 0f) {
            ripple.color = 0xCCFFFFFF.toInt()
            canvas.drawCircle(touchX, touchY, context.dp(26).toFloat(), ripple)
        }
    }
}

/**
 * Círculo flotante de control durante la grabación, con panel (pausar, detener, lápiz, ocultar).
 * IMPORTANTE: Android no ofrece una forma pública de excluir estas ventanas de la captura
 * de pantalla completa; por eso incluye "Ocultar controles" (se recuperan desde la notificación).
 */
class RecOverlay(
    private val ctx: Context,
    private val onPauseResume: () -> Unit,
    private val onStop: () -> Unit,
    private val onHidden: () -> Unit
) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val p = Pal.get(ctx)
    private val anno = AnnoView(ctx)
    private val box = LinearLayout(ctx)           // contenedor: círculo + panel
    private val panel = LinearLayout(ctx)
    private val drawTools = LinearLayout(ctx)
    private var bubble: TextView? = null
    private var pauseBtn: TextView? = null
    private var annoAdded = false
    private var boxAdded = false
    private var panelOpen = false
    private var penOpen = false
    private lateinit var boxLp: WindowManager.LayoutParams
    private lateinit var annoLp: WindowManager.LayoutParams

    private val colors = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFF3B30.toInt(), 0xFF2979FF.toInt(), 0xFF34C759.toInt(),
        0xFFFFE600.toInt(), 0xFFFF9500.toInt(), 0xFF9B4DFF.toInt(), 0xFFFF5FB7.toInt()
    )
    private val swatches = ArrayList<View>()

    private fun screen(): DisplayMetrics {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        return m
    }

    private fun type() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    fun setShowTouches(v: Boolean) { anno.showRipple = v }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        // Capa de anotaciones (a pantalla completa; deja pasar los toques mientras no se dibuja)
        annoLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        if (!annoAdded) { wm.addView(anno, annoLp); annoAdded = true }

        buildBox()
        val s = screen()
        boxLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = s.widthPixels - ctx.dp(70); y = s.heightPixels / 3 }
        if (!boxAdded) { wm.addView(box, boxLp); boxAdded = true }
    }

    private fun smallText(t: String, size: Float = 18f): TextView = TextView(ctx).apply {
        text = t
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(p.text)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
    }

    private fun tbtn(t: String, onClick: () -> Unit): TextView = smallText(t).apply {
        minWidth = ctx.dp(44)
        background = roundRect(withAlpha(p.surface2, 0xDD), ctx.dp(12).toFloat())
        setOnClickListener { onClick() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBox() {
        box.removeAllViews(); panel.removeAllViews(); drawTools.removeAllViews(); swatches.clear()
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.TOP

        // ---- Círculo ----
        val b = TextView(ctx).apply {
            text = "●"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            alpha = 0.9f
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(p.accent, p.accent2)
            ).apply { shape = GradientDrawable.OVAL; setStroke(ctx.dp(2), 0xAAFFFFFF.toInt()) }
        }
        bubble = b
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        b.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = boxLp.x; startY = boxLp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) > ctx.dp(6) || abs(dy) > ctx.dp(6)) moved = true
                    if (moved) { boxLp.x = (startX + dx).toInt(); boxLp.y = (startY + dy).toInt(); clamp(); update() }
                }
                MotionEvent.ACTION_UP -> if (!moved) togglePanel()
            }
            true
        }

        // ---- Panel ----
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
        panel.background = roundRect(withAlpha(p.surface, 0xF0), ctx.dp(18).toFloat(), p.accent, ctx.dp(1))
        panel.visibility = View.GONE

        val row1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val pb = tbtn("⏸") { onPauseResume() }
        pauseBtn = pb
        row1.addView(pb)
        row1.addView(tbtn("■") { onStop() }, lp(4))
        row1.addView(tbtn("✏") { togglePen() }, lp(4))
        row1.addView(tbtn("👁") { hideControls() }, lp(4))
        row1.addView(tbtn("✕") { closePanel() }, lp(4))
        panel.addView(row1)

        // ---- Herramientas del lápiz ----
        drawTools.orientation = LinearLayout.VERTICAL
        drawTools.visibility = View.GONE
        val row2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val toolBtns = ArrayList<TextView>()
        fun toolBtn(label: String, t: AnnoView.Tool) {
            val tv = tbtn(label) {
                anno.tool = t
                toolBtns.forEachIndexed { i, v -> v.background = toolBg(i == AnnoView.Tool.values().indexOf(t)) }
            }
            toolBtns.add(tv)
            row2.addView(tv, lp(if (row2.childCount == 0) 0 else 4))
        }
        toolBtn("✎", AnnoView.Tool.PEN)
        toolBtn("▮", AnnoView.Tool.HIGHLIGHT)
        toolBtn("⌫", AnnoView.Tool.ERASER)
        toolBtns.forEachIndexed { i, v -> v.background = toolBg(i == AnnoView.Tool.values().indexOf(anno.tool)) }
        row2.addView(tbtn("↶") { anno.undo() }, lp(4))
        row2.addView(tbtn("🗑") { anno.clearAll() }, lp(4))
        drawTools.addView(row2, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(8) })

        val colorRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        colors.forEachIndexed { i, c ->
            val sw = View(ctx)
            sw.setOnClickListener { anno.color = c; refreshSwatches() }
            swatches.add(sw)
            colorRow.addView(sw, LinearLayout.LayoutParams(ctx.dp(26), ctx.dp(26)).apply { marginEnd = if (i < colors.size - 1) ctx.dp(4) else 0 })
        }
        refreshSwatches()
        drawTools.addView(colorRow, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(8) })

        val sb = SeekBar(ctx).apply {
            max = 20
            progress = 3
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) { anno.widthPx = ctx.dp(2 + v).toFloat() }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        drawTools.addView(TextView(ctx).apply { text = "Grosor"; textSize = 12f; setTextColor(p.sub) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(8) })
        drawTools.addView(sb, LinearLayout.LayoutParams(ctx.dp(260), -2))
        panel.addView(drawTools)

        // El panel se coloca del lado donde haya espacio
        box.addView(b, LinearLayout.LayoutParams(ctx.dp(52), ctx.dp(52)))
        box.addView(panel, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dp(8) })
    }

    private fun lp(startMarginDp: Int) = LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dp(startMarginDp) }

    private fun toolBg(on: Boolean) =
        if (on) gradientRect(p.accent, p.accent2, ctx.dp(12).toFloat()) else roundRect(withAlpha(p.surface2, 0xDD), ctx.dp(12).toFloat())

    private fun refreshSwatches() {
        swatches.forEachIndexed { i, v ->
            val col = colors[i]
            val sel = col == anno.color
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(col)
                setStroke(ctx.dp(if (sel) 3 else 1), if (sel) p.accent else 0xFF8A93B8.toInt())
            }
        }
    }

    private fun togglePanel() { if (panelOpen) closePanel() else openPanel() }

    private fun openPanel() {
        panelOpen = true
        panel.visibility = View.VISIBLE
        // Si el círculo está a la derecha, el panel se abre hacia la izquierda
        val s = screen()
        val onRight = boxLp.x > s.widthPixels / 2
        box.removeAllViews()
        if (onRight) { box.addView(panel, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dp(8) }); box.addView(bubble, LinearLayout.LayoutParams(ctx.dp(52), ctx.dp(52))) }
        else { box.addView(bubble, LinearLayout.LayoutParams(ctx.dp(52), ctx.dp(52))); box.addView(panel, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dp(8) }) }
        box.post { clamp(); update() }
    }

    private fun closePanel() {
        panelOpen = false
        panel.visibility = View.GONE
        setPen(false)
        box.post { clamp(); update() }
    }

    private fun togglePen() = setPen(!penOpen)

    private fun setPen(on: Boolean) {
        penOpen = on
        drawTools.visibility = if (on) View.VISIBLE else View.GONE
        anno.drawing = on
        val f = annoLp.flags
        annoLp.flags = if (on) f and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (annoAdded) try { wm.updateViewLayout(anno, annoLp) } catch (_: Exception) {}
        box.post { clamp(); update() }
    }

    /** Quita el círculo y el panel (los dibujos se quedan). Se recuperan desde la notificación. */
    fun hideControls() {
        setPen(false)
        if (boxAdded) { try { wm.removeView(box) } catch (_: Exception) {}; boxAdded = false }
        onHidden()
    }

    fun showControls() {
        if (!boxAdded) {
            try { wm.addView(box, boxLp); boxAdded = true } catch (_: Exception) {}
        }
    }

    val controlsVisible: Boolean get() = boxAdded

    fun setPaused(paused: Boolean) {
        pauseBtn?.text = if (paused) "▶" else "⏸"
    }

    private fun clamp() {
        val s = screen()
        box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = box.measuredWidth
        val h = box.measuredHeight
        boxLp.x = boxLp.x.coerceIn(0, maxOf(0, s.widthPixels - w))
        boxLp.y = boxLp.y.coerceIn(0, maxOf(0, s.heightPixels - h))
    }

    private fun update() { if (boxAdded) try { wm.updateViewLayout(box, boxLp) } catch (_: Exception) {} }

    fun destroy() {
        if (boxAdded) { try { wm.removeView(box) } catch (_: Exception) {}; boxAdded = false }
        if (annoAdded) { try { wm.removeView(anno) } catch (_: Exception) {}; annoAdded = false }
    }
}
