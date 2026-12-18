package com.lasombrarx.tuningflotante

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("tuning_flotante", Context.MODE_PRIVATE)

    fun isDark(c: Context): Boolean = sp(c).getBoolean("dark", true)
    fun setDark(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("dark", v).apply()
    }

    /** 0 = pequeño, 1 = mediano, 2 = grande */
    fun windowSize(c: Context): Int = sp(c).getInt("win_size", 1)
    fun setWindowSize(c: Context, v: Int) {
        sp(c).edit().putInt("win_size", v).apply()
    }

    /** 0 = pequeño, 1 = mediano, 2 = grande */
    fun bubbleSize(c: Context): Int = sp(c).getInt("bubble_size", 1)
    fun setBubbleSize(c: Context, v: Int) {
        sp(c).edit().putInt("bubble_size", v).apply()
    }

    /** false = imagen completa dentro de la ventana, true = llenar la ventana */
    fun fillImage(c: Context): Boolean = sp(c).getBoolean("fill", false)
    fun setFillImage(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("fill", v).apply()
    }

    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", false)
    fun setEnabled(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("enabled", v).apply()
    }
}
