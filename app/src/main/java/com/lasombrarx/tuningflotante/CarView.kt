package com.lasombrarx.tuningflotante

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/** Ilustración sencilla de un auto deportivo con contorno neón, dibujada con Canvas. */
class CarView(context: Context, private val p: Palette) : View(context) {

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val body = Path()
    private val glass = Path()

    override fun onDraw(canvas: Canvas) {
        // Dibujo en una cuadrícula de 200 x 80, escalada al tamaño de la vista
        val s = minOf(width / 200f, height / 80f)
        if (s <= 0f) return
        canvas.save()
        canvas.translate((width - 200f * s) / 2f, (height - 80f * s) / 2f)
        canvas.scale(s, s)

        // Suelo luminoso
        fillP.shader = LinearGradient(
            0f, 0f, 200f, 0f,
            intArrayOf(0x00000000, withAlpha(p.accent, 0x99), withAlpha(p.accent2, 0x99), 0x00000000),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(RectF(4f, 73f, 196f, 75f), 1f, 1f, fillP)

        body.reset()
        body.moveTo(6f, 58f)
        body.lineTo(9f, 47f)
        body.quadTo(38f, 41f, 68f, 35f)
        body.lineTo(92f, 17f)
        body.lineTo(134f, 17f)
        body.lineTo(160f, 35f)
        body.quadTo(186f, 38f, 194f, 48f)
        body.lineTo(196f, 58f)
        body.lineTo(172f, 60f)
        body.arcTo(RectF(137f, 47f, 163f, 73f), 0f, -180f)   // hueco rueda trasera
        body.lineTo(63f, 60f)
        body.arcTo(RectF(37f, 47f, 63f, 73f), 0f, -180f)     // hueco rueda delantera
        body.lineTo(6f, 58f)
        body.close()

        fillP.shader = LinearGradient(
            0f, 15f, 0f, 62f,
            withAlpha(p.accent, 0x55), withAlpha(p.accent2, 0x22), Shader.TileMode.CLAMP
        )
        canvas.drawPath(body, fillP)
        fillP.shader = null

        stroke.shader = LinearGradient(
            0f, 0f, 200f, 0f, p.accent, p.accent2, Shader.TileMode.CLAMP
        )
        stroke.strokeWidth = 2.6f
        canvas.drawPath(body, stroke)

        // Ventanas
        glass.reset()
        glass.moveTo(80f, 35f)
        glass.lineTo(96f, 22f)
        glass.lineTo(128f, 22f)
        glass.lineTo(148f, 35f)
        glass.close()
        fillP.color = withAlpha(p.accent, 0x33)
        canvas.drawPath(glass, fillP)
        stroke.strokeWidth = 1.6f
        canvas.drawPath(glass, stroke)
        canvas.drawLine(112f, 22f, 112f, 35f, stroke)

        // Ruedas
        stroke.shader = null
        stroke.color = p.accent2
        stroke.strokeWidth = 3f
        fillP.color = 0xFF0A0B14.toInt()
        for (cx in floatArrayOf(50f, 150f)) {
            canvas.drawCircle(cx, 60f, 11f, fillP)
            canvas.drawCircle(cx, 60f, 11f, stroke)
            stroke.color = p.accent
            stroke.strokeWidth = 1.6f
            canvas.drawCircle(cx, 60f, 4.5f, stroke)
            stroke.color = p.accent2
            stroke.strokeWidth = 3f
        }
        // Faros
        fillP.color = p.accent
        canvas.drawRoundRect(RectF(184f, 46f, 193f, 50f), 2f, 2f, fillP)
        fillP.color = p.accent2
        canvas.drawRoundRect(RectF(7f, 48f, 14f, 52f), 2f, 2f, fillP)
        canvas.restore()
    }
}
