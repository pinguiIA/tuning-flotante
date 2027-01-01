package com.lasombrarx.tuningflotante

import android.content.Context

/**
 * Puente con Firebase Cloud Messaging (FCM).
 * El código de Firebase vive en app/src/fcm y solo se compila si existe app/google-services.json.
 * Sin ese archivo, [init] no hace nada y la app sigue avisando con la revisión periódica de respaldo.
 */
object Push {
    const val TOPIC = "tf-updates"
    const val NOTIF_TAG = "tf_update"
    const val EXTRA_KEY = "tf_update"

    /** Intenta iniciar FCM (suscripción al tema). Es seguro llamarlo aunque Firebase no esté incluido. */
    fun init(c: Context) {
        try {
            Class.forName("com.lasombrarx.tuningflotante.FcmInit")
                .getMethod("init", Context::class.java)
                .invoke(null, c.applicationContext)
        } catch (_: Throwable) {
            Prefs.setPushActive(c, false)
        }
    }

    /** true si esta compilación incluye Firebase. */
    fun available(): Boolean = try {
        Class.forName("com.lasombrarx.tuningflotante.FcmInit"); true
    } catch (_: Throwable) { false }

    fun active(c: Context): Boolean = Prefs.pushActive(c)

    fun setActive(c: Context, v: Boolean) {
        val before = Prefs.pushActive(c)
        Prefs.setPushActive(c, v)
        if (before != v) UpdateNotifier.schedule(c)   // cambia el intervalo de respaldo
    }

    /**
     * Mensaje recibido con la app abierta (o mensaje de datos): se valida y se muestra una sola vez.
     * La descarga real siempre se verifica después contra version.json + SHA-256 + firma.
     */
    fun handleMessage(c: Context, versionCode: Int?, versionName: String?, publishedAt: String?) {
        if (versionCode == null || versionName.isNullOrBlank()) return
        if (versionCode <= BuildConfig.VERSION_CODE) return        // no hay nada nuevo
        UpdateNotifier.show(c, versionCode, versionName, publishedAt)
    }
}
