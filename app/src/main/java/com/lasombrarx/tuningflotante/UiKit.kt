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
