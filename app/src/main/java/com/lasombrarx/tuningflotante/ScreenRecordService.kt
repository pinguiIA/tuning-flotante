package com.lasombrarx.tuningflotante

import android.app.Activity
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
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager

/**
 * Graba la pantalla (MediaProjection + MediaRecorder) en un servicio en primer plano,
 * con notificación fija y botones de pausar / continuar / detener.
 * No captura el audio interno (ver README): solo, si la persona lo activa, el micrófono.
 */
class ScreenRecordService : Service() {

    companion object {
        const val ACTION_START = "com.lasombrarx.tuningflotante.REC_START"
        const val ACTION_PAUSE = "com.lasombrarx.tuningflotante.REC_PAUSE"
        const val ACTION_RESUME = "com.lasombrarx.tuningflotante.REC_RESUME"
        const val ACTION_STOP = "com.lasombrarx.tuningflotante.REC_STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_OPEN = "open_screen"
        private const val CHANNEL = "screen_rec"
        private const val NOTIF_ID = 4201
        private const val DONE_ID = 4202

        fun send(c: Context, action: String) {
            c.startService(Intent(c, ScreenRecordService::class.java).setAction(action))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var projCallback: MediaProjection.Callback? = null
    private var recorder: MediaRecorder? = null
    private var vdisplay: VirtualDisplay? = null
    private var target: OutTarget? = null
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stopAndSave()
            else -> if (RecorderState.screenPhase == Phase.IDLE) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Si el sistema nos cierra con una grabación en curso, se intenta dejar el archivo íntegro.
        if (RecorderState.screenPhase != Phase.IDLE && !stopping) stopAndSave(silentStop = true)
        super.onDestroy()
    }

    // ------------------------------------------------------------------

    private fun hasMic() =
        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun goForeground(withMic: Boolean) {
        ensureChannel()
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (withMic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIF_ID, n, type)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun start(intent: Intent) {
        val wantMic = Prefs.recMic(this) && hasMic()
        try {
            goForeground(wantMic)
        } catch (e: Exception) {
            fail("No se pudo iniciar el servicio de grabación (${e.javaClass.simpleName}).")
            return
        }
        if (RecorderState.screenPhase != Phase.IDLE) return   // ya hay una grabación en curso

        val code = intent.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) {
            fail("Android no dio permiso para capturar la pantalla.")
            return
        }

        stopping = false
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(code, data)
                ?: throw IllegalStateException("Android no entregó la captura de pantalla")
            projection = proj
            val cb = object : MediaProjection.Callback() {
                override fun onStop() {
                    // El sistema (o la persona desde la barra de estado) detuvo la captura
                    handler.post {
                        if (RecorderState.screenPhase != Phase.IDLE && !stopping) stopAndSave()
                    }
                }
            }
            projCallback = cb
            proj.registerCallback(cb, handler)   // obligatorio antes de crear la pantalla virtual

            // Tamaño real de la pantalla
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dispW: Int
            val dispH: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = wm.currentWindowMetrics.bounds
                dispW = b.width(); dispH = b.height()
            } else {
                val dm = android.util.DisplayMetrics()
                @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
                dispW = dm.widthPixels; dispH = dm.heightPixels
            }
            val dpi = resources.displayMetrics.densityDpi
            val short = when (Prefs.recRes(this)) { 0 -> 720; 1 -> 1080; else -> 0 }
            val size = RecMath.videoSize(dispW, dispH, short, Prefs.recLandscape(this))
            val fps = Prefs.recFps(this)
            val bitrate = RecMath.bitrate(size[0], size[1], fps, Prefs.recQuality(this))

            val name = RecMath.timestampName("TuningFlotante", "mp4", System.currentTimeMillis())
            val t = MediaOut.create(this, name, video = true)
            target = t

            val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            recorder = mr
            if (wantMic) mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (wantMic) {
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioEncodingBitRate(128_000)
                mr.setAudioSamplingRate(44_100)
            }
            mr.setVideoSize(size[0], size[1])
            mr.setVideoFrameRate(fps)
            mr.setVideoEncodingBitRate(bitrate)
            if (t.pfd != null) mr.setOutputFile(t.pfd.fileDescriptor) else mr.setOutputFile(t.file!!.absolutePath)
            mr.setOnErrorListener { _, _, _ ->
                handler.post {
                    if (RecorderState.screenPhase != Phase.IDLE && !stopping) {
                        RecorderState.postScreenMessage("El grabador tuvo un error y se detuvo.")
                        stopAndSave()
                    }
                }
            }
            mr.prepare()

            vdisplay = proj.createVirtualDisplay(
                "TuningFlotante", size[0], size[1], dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, mr.surface, null, handler
            )
            mr.start()

            RecorderState.screenMic = wantMic
            RecorderState.screenClock.start()
            RecorderState.screenPhase = Phase.RECORDING
            notifyNow()
        } catch (e: Exception) {
            val m = e.message?.take(80) ?: e.javaClass.simpleName
            cleanup(deleteOutput = true)
            fail("No se pudo iniciar la grabación: $m")
        }
    }

    private fun pause() {
        if (RecorderState.screenPhase != Phase.RECORDING) return
        try {
            recorder?.pause()
            RecorderState.screenClock.pause()
            RecorderState.screenPhase = Phase.PAUSED
        } catch (e: Exception) {
            RecorderState.postScreenMessage("No se pudo pausar la grabación.")
        }
        notifyNow()
    }

    private fun resume() {
        if (RecorderState.screenPhase != Phase.PAUSED) return
        try {
            recorder?.resume()
            RecorderState.screenClock.resume()
            RecorderState.screenPhase = Phase.RECORDING
        } catch (e: Exception) {
            RecorderState.postScreenMessage("No se pudo continuar la grabación.")
        }
        notifyNow()
    }

    private fun stopAndSave(silentStop: Boolean = false) {
        if (stopping) return
        stopping = true
        val had = RecorderState.screenPhase != Phase.IDLE
        val t = target
        var ok = false
        try {
            if (had) { recorder?.stop(); ok = true }
        } catch (_: RuntimeException) {
            ok = false   // grabación demasiado corta o sin imagen
        }
        RecorderState.screenClock.reset()
        RecorderState.screenPhase = Phase.IDLE
        RecorderState.screenMic = false
        val big = t != null && MediaOut.sizeOf(t) > 0L
        // Se libera todo antes de cerrar el archivo
        releaseAll()
        if (t != null) {
            if (ok && big) {
                MediaOut.finish(this, t)
                RecorderState.postScreenMessage("Grabación guardada: ${t.name}")
                if (!silentStop) postDoneNotification(t.name)
            } else {
                MediaOut.discard(this, t)
                RecorderState.postScreenMessage("La grabación fue muy corta o no tuvo imagen, no se guardó.")
            }
        }
        target = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(msg: String) {
        RecorderState.postScreenMessage(msg)
        RecorderState.screenPhase = Phase.IDLE
        RecorderState.screenClock.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Libera MediaRecorder, pantalla virtual y captura (sin tocar el archivo). */
    private fun releaseAll() {
        try { recorder?.reset() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        try { vdisplay?.release() } catch (_: Exception) {}
        vdisplay = null
        projection?.let { p ->
            projCallback?.let { try { p.unregisterCallback(it) } catch (_: Exception) {} }
            try { p.stop() } catch (_: Exception) {}
        }
        projection = null
        projCallback = null
    }

    private fun cleanup(deleteOutput: Boolean) {
        releaseAll()
        val t = target
        if (deleteOutput && t != null) MediaOut.discard(this, t)
        target = null
        RecorderState.screenPhase = Phase.IDLE
        RecorderState.screenClock.reset()
    }

    // ------------------------------------------------------------------
    // Notificación
    // ------------------------------------------------------------------

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Grabador de pantalla", NotificationManager.IMPORTANCE_LOW))
    }

    private fun actionPi(action: String, req: Int): PendingIntent = PendingIntent.getService(
        this, req, Intent(this, ScreenRecordService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun openPi(): PendingIntent = PendingIntent.getActivity(
        this, 7,
        Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN, "recorder")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun action(title: String, pi: PendingIntent) =
        Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), title, pi).build()

    private fun buildNotification(): Notification {
        val phase = RecorderState.screenPhase
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi())
        when (phase) {
            Phase.RECORDING -> b.setContentTitle("● Grabando pantalla")
                .setContentText("Toca para abrir Tuning Flotante")
                .setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - RecorderState.screenClock.elapsed())
                .addAction(action("Pausar", actionPi(ACTION_PAUSE, 1)))
                .addAction(action("Detener", actionPi(ACTION_STOP, 3)))
            Phase.PAUSED -> b.setContentTitle("Grabación en pausa")
                .setContentText(RecMath.formatTime(RecorderState.screenClock.elapsed()))
                .setShowWhen(false)
                .addAction(action("Continuar", actionPi(ACTION_RESUME, 2)))
                .addAction(action("Detener", actionPi(ACTION_STOP, 3)))
            Phase.IDLE -> b.setContentTitle("Preparando grabación…")
                .setShowWhen(false)
        }
        return b.build()
    }

    private fun notifyNow() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    private fun postDoneNotification(name: String) {
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Grabación guardada")
            .setContentText(name)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 8,
                    Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN, "library_video")
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        getSystemService(NotificationManager::class.java).notify(DONE_ID, b.build())
    }
}
