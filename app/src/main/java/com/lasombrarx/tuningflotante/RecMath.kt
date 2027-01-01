package com.lasombrarx.tuningflotante

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.max
import kotlin.math.abs
import kotlin.math.tanh

/** Cálculos de las grabadoras (sin dependencias de Android, se pueden probar solos). */
object RecMath {

    /** 65 s -> "01:05"; 3725 s -> "1:02:05" */
    fun formatTime(ms: Long): String {
        val s = max(0L, ms) / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }

    /** TuningFlotante_2026-12-30_18-45-20.mp4 */
    fun timestampName(prefix: String, ext: String, millis: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val f = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).apply { timeZone = tz }
        return "${prefix}_${f.format(Date(millis))}.$ext"
    }

    /**
     * Convierte lo que escribe la persona en un nombre de archivo válido.
     * Quita caracteres prohibidos, cambia espacios por guiones bajos y agrega la extensión.
     */
    fun cleanName(raw: String, ext: String, fallback: String): String {
        var n = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "")
            .replace(Regex("\\s+"), "_")
            .trim('.', '_')
        if (n.endsWith(".$ext", ignoreCase = true)) n = n.dropLast(ext.length + 1).trim('.', '_')
        if (n.isBlank()) return fallback
        if (n.length > 80) n = n.take(80)
        return "$n.$ext"
    }

    private fun even(v: Int): Int = max(2, v - (v % 2))

    /**
     * Tamaño del video. [targetShort] es el lado corto deseado (720, 1080) o 0 para nativo.
     * Nunca se agranda por encima del tamaño real de la pantalla. Ambos lados salen pares.
     * [landscape] true = horizontal (juegos), false = vertical.
     */
    fun videoSize(dispW: Int, dispH: Int, targetShort: Int, landscape: Boolean): IntArray {
        val short = min(dispW, dispH)
        val long = max(dispW, dispH)
        val scale = if (targetShort <= 0 || targetShort >= short) 1f else targetShort.toFloat() / short
        val s = even((short * scale).toInt())
        val l = even((long * scale).toInt())
        return if (landscape) intArrayOf(l, s) else intArrayOf(s, l)
    }

    /** Bits por segundo según calidad (0 baja, 1 media, 2 alta). Siempre dentro de límites razonables. */
    fun bitrate(w: Int, h: Int, fps: Int, quality: Int): Int {
        val bpp = doubleArrayOf(0.04, 0.07, 0.11)[quality.coerceIn(0, 2)]
        val v = (w.toDouble() * h * fps * bpp).toLong()
        return v.coerceIn(1_000_000L, 30_000_000L).toInt()
    }

    /** 1536 -> "1.5 KB"; 3_500_000 -> "3.3 MB" */
    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    /** Mezcla dos muestras PCM de 16 bits con ganancia y un limitador suave (evita saturación dura). */
    fun mix(a: Int, ga: Float, b: Int, gb: Float): Short {
        val x = a * ga + b * gb
        val knee = 24000f
        val ax = abs(x)
        val y = if (ax <= knee) ax else knee + (32767f - knee) * tanh((ax - knee) / (32767f - knee))
        val out = if (x < 0f) -y else y
        return out.coerceIn(-32768f, 32767f).toInt().toShort()
    }

    /** Alinea [v] hacia abajo a un múltiplo de [align] (mínimo [align]). */
    fun alignDown(v: Int, align: Int): Int {
        val a = max(1, align)
        return max(a, v - v % a)
    }

    /** Amplitud de MediaRecorder (0..32767) a nivel visual 0..1, en escala de decibeles. */
    fun levelFromAmplitude(a: Int): Float {
        if (a <= 0) return 0f
        val db = 20.0 * log10(a / 32767.0)
        return ((db + 50.0) / 50.0).coerceIn(0.0, 1.0).toFloat()
    }
}

/** Historial circular de niveles de audio para dibujar la onda. */
class LevelBuffer(private val size: Int) {
    private val data = FloatArray(size)
    private var next = 0
    private var count = 0

    @Synchronized
    fun push(v: Float) {
        data[next] = v.coerceIn(0f, 1f)
        next = (next + 1) % size
        if (count < size) count++
    }

    @Synchronized
    fun clear() {
        next = 0
        count = 0
        data.fill(0f)
    }

    /** Siempre devuelve [size] valores, del más viejo al más nuevo (rellena con 0 al principio). */
    @Synchronized
    fun snapshot(): FloatArray {
        val out = FloatArray(size)
        for (i in 0 until count) {
            val idx = (next - count + i + size * 2) % size
            out[size - count + i] = data[idx]
        }
        return out
    }
}

/** Cronómetro con pausa. [now] devuelve milisegundos de un reloj que solo avanza. */
class Clock(private val now: () -> Long) {
    private var base = 0L
    private var startedAt = -1L

    @Synchronized fun start() { base = 0L; startedAt = now() }
    @Synchronized fun pause() { if (startedAt >= 0) { base += now() - startedAt; startedAt = -1L } }
    @Synchronized fun resume() { if (startedAt < 0) startedAt = now() }
    @Synchronized fun reset() { base = 0L; startedAt = -1L }
    @Synchronized fun elapsed(): Long = base + (if (startedAt >= 0) now() - startedAt else 0L)
}
