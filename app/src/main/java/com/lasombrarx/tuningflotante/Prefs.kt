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

    /** Opacidad inicial de la imagen: 5..100 (%) */
    fun initialOpacity(c: Context): Int = sp(c).getInt("opacity0", 100).coerceIn(5, 100)
    fun setInitialOpacity(c: Context, v: Int) {
        sp(c).edit().putInt("opacity0", v.coerceIn(5, 100)).apply()
    }

    /** El círculo se pega al borde más cercano al soltarlo */
    fun snapEdges(c: Context): Boolean = sp(c).getBoolean("snap", true)
    fun setSnapEdges(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("snap", v).apply()
    }

    /** Vibración suave en los botones de la ventana */
    fun haptics(c: Context): Boolean = sp(c).getBoolean("haptics", true)
    fun setHaptics(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("haptics", v).apply()
    }

    /** Restablece los ajustes (no toca la última comprobación de actualización). */
    fun resetSettings(c: Context) {
        sp(c).edit()
            .remove("dark").remove("win_size").remove("bubble_size").remove("fill")
            .remove("opacity0").remove("snap").remove("haptics")
            .apply()
    }

    // ---- Actualizaciones ----
    /** Última versión conocida (para mostrar sus novedades en Configuración). */
    fun lastLatestName(c: Context): String = sp(c).getString("up_name", "") ?: ""
    fun lastChangelog(c: Context): String = sp(c).getString("up_log", "") ?: ""
    fun saveLatest(c: Context, name: String, changelog: String) {
        sp(c).edit().putString("up_name", name).putString("up_log", changelog).apply()
    }

    /** versionCode que la persona dejó para "más tarde" (no se vuelve a mostrar solo). */
    fun laterVersion(c: Context): Int = sp(c).getInt("up_later", 0)
    fun setLaterVersion(c: Context, code: Int) {
        sp(c).edit().putInt("up_later", code).apply()
    }
}
