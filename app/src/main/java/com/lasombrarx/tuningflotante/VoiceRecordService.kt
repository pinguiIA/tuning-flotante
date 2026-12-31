package com.lasombrarx.tuningflotante

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.io.File

/**
 * Graba la voz (MediaRecorder, AAC dentro de M4A) en un servicio en primer plano.
 * El audio se guarda primero en un archivo temporal; la persona decide luego cómo guardarlo.
 * Mientras graba, mide el volumen real del micrófono para dibujar la onda.
 */
class VoiceRecordService : Service() {

    companion object {
        const val ACTION_START = "com.lasombrarx.tuningflotante.VOICE_START"
        const val ACTION_PAUSE = "com.lasombrarx.tuningflotante.VOICE_PAUSE"
        const val ACTION_RESUME = "com.lasombrarx.tuningflotante.VOICE_RESUME"
        const val ACTION_STOP = "com.lasombrarx.tuningflotante.VOICE_STOP"
        private const val CHANNEL = "voice_rec"
        private const val NOTIF_ID = 4211
        private const val SAMPLE_MS = 50L

        fun send(c: Context, action: String) {
            c.startService(Intent(c, VoiceRecordService::class.java).setAction(action))
        }

        fun tempDir(c: Context): File = File(c.cacheDir, "voice").apply { mkdirs() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var tmp: File? = null
    private var stopping = false

    private val sampler = object : Runnable {
        override fun run() {
            val r = recorder
            if (r != null && RecorderState.voicePhase == Phase.RECORDING) {
                val amp = try { r.maxAmplitude } catch (_: Exception) { 0 }
                RecorderState.levels.push(RecMath.levelFromAmplitude(amp))
            }
            if (recorder != null) handler.postDelayed(this, SAMPLE_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stop()
            else -> if (RecorderState.voicePhase == Phase.IDLE) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (RecorderState.voicePhase != Phase.IDLE && !stopping) stop()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun start() {
        try {
            ensureChannel()
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NOTIF_ID, n)
        } catch (e: Exception) {
            fail("No se pudo iniciar la grabación de voz. Revisa el permiso del micrófono.")
            return
        }
        if (RecorderState.voicePhase != Phase.IDLE) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail("Falta el permiso del micrófono.")
            return
        }
        stopping = false
        val file = File(tempDir(this), "rec_${System.currentTimeMillis()}.m4a")
        tmp = file
        try {
            val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            recorder = mr
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(128_000)
            mr.setAudioSamplingRate(44_100)
            mr.setAudioChannels(1)
            mr.setOutputFile(file.absolutePath)
            if (Build.VERSION.SDK_INT >= 28) {
                AudioInputs.external(this)?.let { mr.setPreferredDevice(it) }
            }
            mr.setOnErrorListener { _, _, _ ->
                handler.post {
                    if (RecorderState.voicePhase != Phase.IDLE && !stopping) {
                        RecorderState.postVoiceMessage("La grabación tuvo un error y se detuvo.")
                        stop()
                    }
                }
            }
            mr.prepare()
            mr.start()
            RecorderState.levels.clear()
            RecorderState.voicePending = null
            RecorderState.voiceClock.start()
            RecorderState.voicePhase = Phase.RECORDING
            handler.post(sampler)
            notifyNow()
        } catch (e: Exception) {
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null
            file.delete()
            tmp = null
            val busy = "No se pudo usar el micrófono. Puede estar ocupado por otra app o por el grabador de pantalla."
            fail(busy)
        }
    }

    private fun pause() {
        if (RecorderState.voicePhase != Phase.RECORDING) return
        try {
            recorder?.pause()
            RecorderState.voiceClock.pause()
            RecorderState.voicePhase = Phase.PAUSED
        } catch (_: Exception) {
            RecorderState.postVoiceMessage("No se pudo pausar.")
        }
        notifyNow()
    }

    private fun resume() {
        if (RecorderState.voicePhase != Phase.PAUSED) return
        try {
            recorder?.resume()
            RecorderState.voiceClock.resume()
            RecorderState.voicePhase = Phase.RECORDING
        } catch (_: Exception) {
            RecorderState.postVoiceMessage("No se pudo continuar.")
        }
        notifyNow()
    }

    private fun stop() {
        if (stopping) return
        stopping = true
        val had = RecorderState.voicePhase != Phase.IDLE
        val ms = RecorderState.voiceClock.elapsed()
        var ok = false
        try {
            if (had) { recorder?.stop(); ok = true }
        } catch (_: RuntimeException) {
            ok = false
        }
        try { recorder?.reset() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        handler.removeCallbacks(sampler)
        RecorderState.voiceClock.reset()
        RecorderState.voicePhase = Phase.IDLE
        val f = tmp
        tmp = null
        if (f != null && ok && f.length() > 0L) {
            RecorderState.voicePendingMs = ms
            RecorderState.voicePending = f
        } else {
            f?.delete()
            RecorderState.postVoiceMessage("La grabación fue demasiado corta, no se guardó.")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(msg: String) {
        RecorderState.postVoiceMessage(msg)
        RecorderState.voicePhase = Phase.IDLE
        RecorderState.voiceClock.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---- Notificación ----

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Grabadora de voz", NotificationManager.IMPORTANCE_LOW))
    }

    private fun actionPi(action: String, req: Int): PendingIntent = PendingIntent.getService(
        this, 20 + req, Intent(this, VoiceRecordService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun action(title: String, pi: PendingIntent) =
        Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), title, pi).build()

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 9,
            Intent(this, MainActivity::class.java).putExtra(ScreenRecordService.EXTRA_OPEN, "voice")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
        when (RecorderState.voicePhase) {
            Phase.RECORDING -> b.setContentTitle("● Grabando voz")
                .setContentText("Toca para abrir Tuning Flotante")
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - RecorderState.voiceClock.elapsed())
                .addAction(action("Pausar", actionPi(ACTION_PAUSE, 1)))
                .addAction(action("Detener", actionPi(ACTION_STOP, 3)))
            Phase.PAUSED -> b.setContentTitle("Grabación de voz en pausa")
                .setContentText(RecMath.formatTime(RecorderState.voiceClock.elapsed()))
                .setShowWhen(false)
                .addAction(action("Continuar", actionPi(ACTION_RESUME, 2)))
                .addAction(action("Detener", actionPi(ACTION_STOP, 3)))
            Phase.IDLE -> b.setContentTitle("Preparando micrófono…").setShowWhen(false)
        }
        return b.build()
    }

    private fun notifyNow() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }
}
