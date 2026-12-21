package com.lasombrarx.tuningflotante

import kotlin.math.max
import kotlin.math.min

/** Cálculos del zoom y del movimiento de la imagen (sin dependencias de Android, se pueden probar solos). */
object ZoomMath {
    const val MIN = 1f
    const val MAX = 5f
    /** El deslizador va de 0 a STEPS; cada paso es 1/100 de zoom. */
    const val STEPS = 400

    fun scaleFor(progress: Int): Float = (MIN + progress.coerceIn(0, STEPS) / 100f).coerceIn(MIN, MAX)

    fun isZoomed(scale: Float): Boolean = scale > MIN + 0.001f

    /** Tamaño con que se dibuja la imagen dentro de una vista (antes de aplicar el zoom). */
    fun displayedSize(bw: Int, bh: Int, vw: Int, vh: Int, fill: Boolean): FloatArray {
        if (bw <= 0 || bh <= 0 || vw <= 0 || vh <= 0) return floatArrayOf(0f, 0f)
        val sx = vw.toFloat() / bw
        val sy = vh.toFloat() / bh
        val f = if (fill) max(sx, sy) else min(sx, sy)
        return floatArrayOf(bw * f, bh * f)
    }

    /**
     * Desplazamiento máximo (en píxeles) hacia cada lado desde el centro.
     * Si la imagen ampliada no cubre la vista en ese eje, no hay movimiento en ese eje.
     * Así la imagen nunca se aleja del todo de la ventana.
     */
    fun maxPan(dispW: Float, dispH: Float, vw: Int, vh: Int, scale: Float): FloatArray =
        floatArrayOf(
            max(0f, (dispW * scale - vw) / 2f),
            max(0f, (dispH * scale - vh) / 2f)
        )

    fun clamp(t: Float, limit: Float): Float = t.coerceIn(-limit, limit)
}
