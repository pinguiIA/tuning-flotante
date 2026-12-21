package com.lasombrarx.tuningflotante

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** Íconos dibujados con Canvas: no dependen de emojis ni de archivos. */
enum class IconKind { MOVE, LINK, GALLERY, FIT, FILL, LOCK_CLOSED, LOCK_OPEN, MINIMIZE, CLOSE, CLEAN }

class IconView(context: Context, kind: IconKind, private var color: Int) : View(context) {

    var kind: IconKind = kind
        set(v) {
            field = v
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun setIconColor(c: Int) {
        color = c
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        val u = s * 0.54f                  // tamaño del dibujo
        val l = (width - u) / 2f
        val t = (height - u) / 2f
        val r = l + u
        val b = t + u
        val cx = width / 2f
        val cy = height / 2f
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(2f, u * 0.11f)

        when (kind) {
            IconKind.MOVE -> {
                canvas.drawLine(cx, t, cx, b, paint)
                canvas.drawLine(l, cy, r, cy, paint)
                val a = u * 0.16f
                arrow(canvas, cx, t, 0f, 1f, a)
                arrow(canvas, cx, b, 0f, -1f, a)
                arrow(canvas, l, cy, 1f, 0f, a)
                arrow(canvas, r, cy, -1f, 0f, a)
            }
            IconKind.LINK -> {
                val w = u * 0.56f
                val h = u * 0.30f
                canvas.save()
                canvas.rotate(-45f, cx, cy)
                canvas.drawRoundRect(RectF(cx - w, cy - h * 0.5f - h * 0.55f, cx + w * 0.15f, cy + h * 0.5f - h * 0.55f), h / 2, h / 2, paint)
                canvas.drawRoundRect(RectF(cx - w * 0.15f, cy - h * 0.5f + h * 0.55f, cx + w, cy + h * 0.5f + h * 0.55f), h / 2, h / 2, paint)
                canvas.restore()
            }
            IconKind.GALLERY -> {
                canvas.drawRoundRect(RectF(l, t + u * 0.06f, r, b - u * 0.06f), u * 0.12f, u * 0.12f, paint)
                val p = Path().apply {
                    moveTo(l + u * 0.08f, b - u * 0.2f)
                    lineTo(l + u * 0.38f, cy)
                    lineTo(l + u * 0.58f, cy + u * 0.18f)
                    lineTo(l + u * 0.74f, cy - u * 0.02f)
                    lineTo(r - u * 0.06f, b - u * 0.24f)
                }
                canvas.drawPath(p, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(l + u * 0.28f, t + u * 0.3f, u * 0.07f, paint)
            }
            IconKind.FIT -> {
                // cuadrado hueco con otro más pequeño: imagen completa
                canvas.drawRoundRect(RectF(l, t, r, b), u * 0.1f, u * 0.1f, paint)
                canvas.drawRect(RectF(cx - u * 0.2f, cy - u * 0.2f, cx + u * 0.2f, cy + u * 0.2f), paint)
            }
            IconKind.FILL -> {
                // cuadrado lleno: la imagen llena la ventana
                canvas.drawRoundRect(RectF(l, t, r, b), u * 0.1f, u * 0.1f, paint)
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(RectF(l + u * 0.2f, t + u * 0.2f, r - u * 0.2f, b - u * 0.2f), u * 0.05f, u * 0.05f, paint)
            }
            IconKind.LOCK_CLOSED, IconKind.LOCK_OPEN -> {
                val bodyTop = cy - u * 0.02f
                val bodyL = l + u * 0.08f
                val bodyR = r - u * 0.08f
                val sh = RectF(bodyL + u * 0.14f, t, bodyR - u * 0.14f, bodyTop + u * 0.34f)
                if (kind == IconKind.LOCK_CLOSED) {
                    canvas.drawArc(sh, 180f, 180f, false, paint)
                    canvas.drawLine(sh.left, sh.centerY() - u * 0.02f, sh.left, bodyTop, paint)
                    canvas.drawLine(sh.right, sh.centerY() - u * 0.02f, sh.right, bodyTop, paint)
                } else {
                    // arco levantado y abierto hacia la derecha
                    val up = u * 0.12f
                    sh.offset(0f, -up * 0.2f)
                    canvas.drawArc(sh, 180f, 180f, false, paint)
                    canvas.drawLine(sh.left, sh.centerY(), sh.left, bodyTop, paint)
                    canvas.drawLine(sh.right, sh.centerY(), sh.right, sh.centerY() + up, paint)
                }
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(RectF(bodyL, bodyTop, bodyR, b), u * 0.12f, u * 0.12f, paint)
                // ojo de la cerradura
                paint.color = 0xFF0A0B14.toInt()
                canvas.drawCircle(cx, bodyTop + (b - bodyTop) * 0.45f, u * 0.07f, paint)
            }
            IconKind.CLEAN -> {
                // cuatro esquinas: "solo la imagen, sin marco"
                val a = u * 0.30f
                canvas.drawLine(l, t, l + a, t, paint); canvas.drawLine(l, t, l, t + a, paint)
                canvas.drawLine(r, t, r - a, t, paint); canvas.drawLine(r, t, r, t + a, paint)
                canvas.drawLine(l, b, l + a, b, paint); canvas.drawLine(l, b, l, b - a, paint)
                canvas.drawLine(r, b, r - a, b, paint); canvas.drawLine(r, b, r, b - a, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, u * 0.09f, paint)
            }
            IconKind.MINIMIZE -> canvas.drawLine(l, cy + u * 0.2f, r, cy + u * 0.2f, paint)
            IconKind.CLOSE -> {
                canvas.drawLine(l + u * 0.1f, t + u * 0.1f, r - u * 0.1f, b - u * 0.1f, paint)
                canvas.drawLine(r - u * 0.1f, t + u * 0.1f, l + u * 0.1f, b - u * 0.1f, paint)
            }
        }
    }

    private fun arrow(c: Canvas, x: Float, y: Float, dx: Float, dy: Float, a: Float) {
        // punta de flecha apuntando hacia (-dx,-dy) desde (x,y)
        val px = -dy
        val py = dx
        c.drawLine(x, y, x + dx * a + px * a, y + dy * a + py * a, paint)
        c.drawLine(x, y, x + dx * a - px * a, y + dy * a - py * a, paint)
    }
}
