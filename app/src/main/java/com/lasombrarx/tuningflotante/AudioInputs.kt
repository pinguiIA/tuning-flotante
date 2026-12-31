package com.lasombrarx.tuningflotante

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

/** Elige el micrófono: uno externo (USB o con cable) si está conectado; si no, el del teléfono. */
object AudioInputs {
    fun external(c: Context): AudioDeviceInfo? {
        return try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val list = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val order = intArrayOf(
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADSET
            )
            for (t in order) list.firstOrNull { it.type == t }?.let { return it }
            null
        } catch (_: Exception) { null }
    }

    fun label(c: Context): String {
        val e = external(c) ?: return "Micrófono del teléfono"
        return when (e.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Micrófono de auriculares con cable"
            else -> "Micrófono externo (USB)"
        }
    }
}
