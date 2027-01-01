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

    // ---- Grabadoras ----
    /** 0 = 720p, 1 = 1080p, 2 = nativa */
    fun recRes(c: Context): Int = sp(c).getInt("rec_res", 1).coerceIn(0, 2)
    fun setRecRes(c: Context, v: Int) { sp(c).edit().putInt("rec_res", v).apply() }

    /** 0 = baja, 1 = media, 2 = alta */
    fun recQuality(c: Context): Int = sp(c).getInt("rec_q", 1).coerceIn(0, 2)
    fun setRecQuality(c: Context, v: Int) { sp(c).edit().putInt("rec_q", v).apply() }

    /** 30 o 60 */
    fun recFps(c: Context): Int = if (sp(c).getInt("rec_fps", 30) >= 60) 60 else 30
    fun setRecFps(c: Context, v: Int) { sp(c).edit().putInt("rec_fps", v).apply() }

    /** 0 = automática (la que tenga la pantalla al empezar), 1 = vertical, 2 = horizontal */
    fun recOrient(c: Context): Int = sp(c).getInt("rec_orient", 0).coerceIn(0, 2)
    fun setRecOrient(c: Context, v: Int) { sp(c).edit().putInt("rec_orient", v).apply() }

    /** Audio: 0 = ninguno, 1 = multimedia (audio interno), 2 = multimedia y micrófono */
    fun recAudio(c: Context): Int = sp(c).getInt("rec_audio", 0).coerceIn(0, 2)
    fun setRecAudio(c: Context, v: Int) { sp(c).edit().putInt("rec_audio", v).apply() }

    /** Mostrar pulsaciones (toques) en la grabación */
    fun showTouches(c: Context): Boolean = sp(c).getBoolean("rec_touches", false)
    fun setShowTouches(c: Context, v: Boolean) { sp(c).edit().putBoolean("rec_touches", v).apply() }

    /** Cada cuántos minutos se programó la revisión de respaldo (para reprogramar si cambia). */
    fun jobMinutes(c: Context): Int = sp(c).getInt("job_min", 0)
    fun setJobMinutes(c: Context, v: Int) { sp(c).edit().putInt("job_min", v).apply() }

    /** El aviso push (FCM) quedó suscrito correctamente. */
    fun pushActive(c: Context): Boolean = sp(c).getBoolean("push_active", false)
    fun setPushActive(c: Context, v: Boolean) { sp(c).edit().putBoolean("push_active", v).apply() }

    /** Restablece los ajustes (no toca la última comprobación de actualización). */
    fun resetSettings(c: Context) {
        sp(c).edit()
            .remove("dark").remove("win_size").remove("bubble_size").remove("fill")
            .remove("opacity0").remove("snap").remove("haptics").remove("up_notify")
            .remove("rec_res").remove("rec_q").remove("rec_fps").remove("rec_orient").remove("rec_audio").remove("rec_touches")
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

    // ---- Avisos de actualización (notificación) ----
    fun updateNotify(c: Context): Boolean = sp(c).getBoolean("up_notify", true)
    fun setUpdateNotify(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("up_notify", v).apply()
    }

    /** versionCode del último aviso ya enviado (para no repetirlo). */
    fun notifiedVersion(c: Context): Int = sp(c).getInt("up_notified", 0)
    fun setNotifiedVersion(c: Context, code: Int) {
        sp(c).edit().putInt("up_notified", code).apply()
    }

    /** Ya se pidió una vez el permiso de notificaciones. */
    fun askedNotifPermission(c: Context): Boolean = sp(c).getBoolean("asked_notif", false)
    fun setAskedNotifPermission(c: Context) {
        sp(c).edit().putBoolean("asked_notif", true).apply()
    }
}
