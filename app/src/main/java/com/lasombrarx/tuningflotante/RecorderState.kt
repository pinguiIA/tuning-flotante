package com.lasombrarx.tuningflotante

import android.os.SystemClock
import java.io.File

enum class Phase { IDLE, RECORDING, PAUSED }

/** Estado compartido entre los servicios de grabación y la pantalla. */
object RecorderState {
    // ---- Grabador de pantalla ----
    @Volatile var screenPhase: Phase = Phase.IDLE
    @Volatile var screenMic: Boolean = false
    /** Cuenta regresiva antes de empezar a capturar */
    @Volatile var screenStarting: Boolean = false
    val screenClock = Clock { SystemClock.elapsedRealtime() }
    @Volatile private var screenMsg: String? = null

    // ---- Grabadora de voz ----
    @Volatile var voicePhase: Phase = Phase.IDLE
    val voiceClock = Clock { SystemClock.elapsedRealtime() }
    val levels = LevelBuffer(48)
    /** Grabación terminada que todavía no se guardó ni se descartó. */
    @Volatile var voicePending: File? = null
    @Volatile var voicePendingMs: Long = 0L
    @Volatile private var voiceMsg: String? = null

    fun postScreenMessage(m: String) { screenMsg = m }
    fun postVoiceMessage(m: String) { voiceMsg = m }

    fun takeMessage(): String? {
        val a = screenMsg
        if (a != null) { screenMsg = null; return a }
        val b = voiceMsg
        if (b != null) { voiceMsg = null; return b }
        return null
    }
}
