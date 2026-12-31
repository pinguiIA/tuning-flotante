package com.lasombrarx.tuningflotante

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/** Onda de audio: cada barra es el volumen REAL medido en el micrófono (no es una animación falsa). */
class WaveformView(context: Context, private val p: Palette) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            if (running) postDelayed(this, 33)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        post(tick)
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, p.accent, p.accent2, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val data = RecorderState.levels.snapshot()
        val n = data.size
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val slot = w / n
        val bar = slot * 0.58f
        val minH = context.dp(3).toFloat()
        val cy = h / 2f
        for (i in 0 until n) {
            val bh = minH + data[i] * (h - minH)
            val x = i * slot + (slot - bar) / 2f
            rect.set(x, cy - bh / 2f, x + bar, cy + bh / 2f)
            canvas.drawRoundRect(rect, bar / 2f, bar / 2f, paint)
        }
    }
}
