package com.lasombrarx.tuningflotante

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

data class Palette(
    val bg: Int,
    val surface: Int,
    val surface2: Int,
    val accent: Int,
    val accent2: Int,
    val text: Int,
    val sub: Int,
    val stroke: Int,
    val light: Boolean
) {
    /** Color del texto sobre el degradado neón. */
    val onAccent: Int get() = if (light) 0xFFFFFFFF.toInt() else 0xFF05060D.toInt()
}

object Pal {
    private val darkP = Palette(
        bg = 0xFF0A0B14.toInt(),
        surface = 0xFF141629.toInt(),
        surface2 = 0xFF1D2040.toInt(),
        accent = 0xFF00E5FF.toInt(),
        accent2 = 0xFFFF2BD6.toInt(),
        text = 0xFFEAF0FF.toInt(),
        sub = 0xFF9AA3C7.toInt(),
        stroke = 0xFF2B3066.toInt(),
        light = false
    )
    private val lightP = Palette(
        bg = 0xFFF3F5FB.toInt(),
        surface = 0xFFFFFFFF.toInt(),
        surface2 = 0xFFE6EAF7.toInt(),
        accent = 0xFF0077FF.toInt(),
        accent2 = 0xFFC400A8.toInt(),
        text = 0xFF101426.toInt(),
        sub = 0xFF5A6285.toInt(),
        stroke = 0xFFC9D0EA.toInt(),
        light = true
    )

    fun get(c: Context): Palette = if (Prefs.isDark(c)) darkP else lightP
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun roundRect(fill: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(fill)
        if (strokePx > 0) setStroke(strokePx, strokeColor)
    }

fun gradientRect(c1: Int, c2: Int, radiusPx: Float): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
    }

fun Context.label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.neonButton(text: String, p: Palette, onClick: () -> Unit): TextView =
    TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(p.onAccent)
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(14), dp(20), dp(14))
        background = gradientRect(p.accent, p.accent2, dp(16).toFloat())
        isClickable = true
        setOnClickListener { onClick() }
    }

fun Context.ghostButton(text: String, p: Palette, onClick: () -> Unit): TextView =
    TextView(this).apply {
        this.text = text
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(p.accent)
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(14), dp(20), dp(14))
        background = roundRect(0x00000000, dp(16).toFloat(), p.accent, dp(2))
        isClickable = true
        setOnClickListener { onClick() }
    }

// ---------------------------------------------------------------------------
// Estilo "premium": vidrio, animaciones suaves
// ---------------------------------------------------------------------------

fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

/** Tarjeta tipo vidrio: translúcida, con un destello suave y borde fino. */
fun glassBg(p: Palette, radiusPx: Float, strokePx: Int, strong: Boolean = false): GradientDrawable {
    val top = if (p.light) 0xE6FFFFFF.toInt() else 0xCC232850.toInt()
    val bottom = if (p.light) 0xCCF2F5FF.toInt() else 0xB3141629.toInt()
    return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(top, bottom)).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setStroke(strokePx, withAlpha(p.accent, if (strong) 0xAA else 0x55))
    }
}

/** Se encoge un poco al tocar: respuesta visual inmediata. */
@android.annotation.SuppressLint("ClickableViewAccessibility")
fun android.view.View.pressFeedback() {
    setOnTouchListener { v, e ->
        when (e.action) {
            android.view.MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }
        false
    }
}

/** Los hijos aparecen uno tras otro (sube y se desvanece hacia adentro). */
fun staggerIn(group: android.view.ViewGroup, startDelay: Long = 0L) {
    for (i in 0 until group.childCount) {
        val c = group.getChildAt(i)
        c.alpha = 0f
        c.translationY = 28f * group.resources.displayMetrics.density / 2f
        c.animate().alpha(1f).translationY(0f)
            .setStartDelay(startDelay + i * 70L)
            .setDuration(360)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }
}
