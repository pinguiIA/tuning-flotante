package com.lasombrarx.tuningflotante

import kotlin.math.sqrt

/**
 * Quita el fondo liso de una imagen (por ejemplo el blanco de un logo en JPG).
 * Solo borra el color de fondo que está conectado con los bordes de la imagen: lo que queda
 * encerrado dentro del dibujo (como el blanco dentro de una gorra) se conserva.
 * Trabaja sobre un arreglo de píxeles ARGB, sin depender de Android, para poder probarlo.
 */
object BgRemover {
    private const val LOW = 48f     // hasta esta diferencia de color: fondo, queda transparente
    private const val HIGH = 200f   // entre LOW y HIGH: borde suavizado (semitransparente)

    private fun dist(p: Int, r: Int, g: Int, b: Int): Float {
        val dr = ((p shr 16) and 255) - r
        val dg = ((p shr 8) and 255) - g
        val db = (p and 255) - b
        return sqrt((dr * dr + dg * dg + db * db).toFloat())
    }

    /** Devuelve true si detectó un fondo liso y lo quitó; false si no lo hay (no cambia nada). */
    fun process(px: IntArray, w: Int, h: Int): Boolean {
        if (w < 4 || h < 4 || px.size < w * h) return false

        // El fondo se toma de las 4 esquinas: deben ser opacas y parecidas entre sí
        val corners = intArrayOf(px[0], px[w - 1], px[(h - 1) * w], px[w * h - 1])
        if (corners.any { (it ushr 24) < 250 }) return false     // ya tiene transparencia
        val br = corners.sumOf { (it shr 16) and 255 } / 4
        val bg = corners.sumOf { (it shr 8) and 255 } / 4
        val bb = corners.sumOf { it and 255 } / 4
        if (corners.any { dist(it, br, bg, bb) > 40f }) return false  // no hay un fondo liso

        val n = w * h
        val state = ByteArray(n)           // 0 sin ver, 1 fondo quitado, 2 borde por suavizar
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        var ring = IntArray(1024)
        var ringSize = 0

        fun addRing(i: Int) {
            if (ringSize == ring.size) ring = ring.copyOf(ring.size * 2)
            ring[ringSize++] = i
        }

        fun seed(i: Int) {
            if (state[i].toInt() == 0 && dist(px[i], br, bg, bb) <= LOW) {
                state[i] = 1
                queue[tail++] = i
            }
        }
        for (x in 0 until w) {
            seed(x)
            seed((h - 1) * w + x)
        }
        for (y in 0 until h) {
            seed(y * w)
            seed(y * w + w - 1)
        }

        fun visit(i: Int) {
            when (state[i].toInt()) {
                0 -> if (dist(px[i], br, bg, bb) <= LOW) {
                    state[i] = 1
                    queue[tail++] = i
                } else {
                    state[i] = 2
                    addRing(i)
                }
            }
        }

        var removed = 0
        while (head < tail) {
            val i = queue[head++]
            px[i] = 0
            removed++
            val x = i % w
            val y = i / w
            if (x > 0) visit(i - 1)
            if (x < w - 1) visit(i + 1)
            if (y > 0) visit(i - w)
            if (y < h - 1) visit(i + w)
        }
        if (removed < n / 100) {
            // Casi no había fondo: no vale la pena tocar la imagen
            return false   // quien llama descarta la copia
        }

        // Suavizar el contorno: alpha según la distancia al color de fondo, y se le resta
        // el fondo al color para que no quede un halo claro.
        for (k in 0 until ringSize) {
            val i = ring[k]
            val p = px[i]
            val d = dist(p, br, bg, bb)
            if (d >= HIGH) continue
            val a = ((d - LOW) / (HIGH - LOW)).coerceIn(0.05f, 1f)
            fun un(c: Int, b: Int): Int = ((c - b * (1f - a)) / a).toInt().coerceIn(0, 255)
            val r = un((p shr 16) and 255, br)
            val g = un((p shr 8) and 255, bg)
            val bl = un(p and 255, bb)
            px[i] = ((a * 255f).toInt() shl 24) or (r shl 16) or (g shl 8) or bl
        }
        return true
    }
}
