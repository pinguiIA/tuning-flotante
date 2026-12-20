package com.lasombrarx.tuningflotante

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * Olas suaves de fondo. Ligero: 3 capas, se anima solo mientras la vista está en pantalla.
 */
class WaveView(context: Context, private val p: Palette) : View(context) {

    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var phase = 0f
    private var animator: ValueAnimator? = null

    private data class Layer(val color: Int, val amp: Float, val len: Float, val speed: Float, val base: Float)

    private val layers = listOf(
        Layer(withAlpha(p.accent, if (p.light) 0x18 else 0x26), 0.030f, 1.0f, 1f, 0.78f),
        Layer(withAlpha(p.accent2, if (p.light) 0x14 else 0x20), 0.036f, 1.4f, -1.3f, 0.84f),
        Layer(withAlpha(p.accent, if (p.light) 0x10 else 0x18), 0.026f, 0.7f, 1.7f, 0.90f)
    )

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
            duration = 9000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val step = 14f * resources.displayMetrics.density
        for (l in layers) {
            paint.color = l.color
            path.reset()
            val baseY = h * l.base
            val amp = h * l.amp
            path.moveTo(0f, h)
            var x = 0f
            while (x <= w + step) {
                val y = baseY + amp * sin((x / w) * 2 * PI.toFloat() * l.len + phase * l.speed)
                if (x == 0f) path.lineTo(0f, y) else path.lineTo(x, y)
                x += step
            }
            path.lineTo(w + step, h)
            path.close()
            canvas.drawPath(path, paint)
        }
    }
}
