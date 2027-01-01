package com.lasombrarx.tuningflotante

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Este archivo solo se compila si existe app/google-services.json (ver app/build.gradle.kts).
 * Suscribe el teléfono al tema "tf-updates": el servidor (GitHub Actions) manda un solo mensaje
 * por versión nueva y lo reciben todos los teléfonos suscritos, sin guardar tokens individuales.
 */
object FcmInit {
    @JvmStatic
    fun init(c: Context) {
        UpdateNotifier.ensureChannel(c)
        subscribe(c)
    }

    fun subscribe(c: Context) {
        val app = c.applicationContext
        FirebaseMessaging.getInstance().subscribeToTopic(Push.TOPIC)
            .addOnCompleteListener { t -> Push.setActive(app, t.isSuccessful) }
    }
}

class TfMessagingService : FirebaseMessagingService() {

    /** Token nuevo o renovado: se vuelve a suscribir al tema (FCM lo conserva por dispositivo). */
    override fun onNewToken(token: String) {
        FcmInit.subscribe(applicationContext)
    }

    /**
     * Solo se ejecuta con la app en primer plano (o mensajes de datos).
     * En segundo plano el sistema muestra la notificación por su cuenta.
     */
    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        if (d[Push.EXTRA_KEY] != "1") return
        Push.handleMessage(
            applicationContext,
            d["versionCode"]?.toIntOrNull(),
            d["versionName"],
            d["publishedAt"]
        )
    }
}
