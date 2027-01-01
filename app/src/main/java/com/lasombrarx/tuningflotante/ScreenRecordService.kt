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
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.widget.Toast

/**
 * Graba la pantalla en un servicio en primer plano: video H.264 a la resolución real de la pantalla,
 * audio opcional (interno y/o micrófono), círculo flotante de control y notificación con botones.
 */
class ScreenRecordService : Service() {

    companion object {
        const val ACTION_START = "com.lasombrarx.tuningflotante.REC_START"
        const val ACTION_PAUSE = "com.lasombrarx.tuningflotante.REC_PAUSE"
        const val ACTION_RESUME = "com.lasombrarx.tuningflotante.REC_RESUME"
        const val ACTION_STOP = "com.lasombrarx.tuningflotante.REC_STOP"
        const val ACTION_CONTROLS = "com.lasombrarx.tuningflotante.REC_CONTROLS"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_OPEN = "open_screen"
        private const val CHANNEL = "screen_rec"
        private const val NOTIF_ID = 4201
        private const val DONE_ID = 4202
        private const val COUNTDOWN = 3

        fun send(c: Context, action: String) {
            c.startService(Intent(c, ScreenRecordService::class.java).setAction(action))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var projCallback: MediaProjection.Callback? = null
    private var engine: ScreenEncoder? = null
    private var target: OutTarget? = null
    private var overlay: RecOverlay? = null
    private var stopping = false
    private var countdownLeft = 0
    private var pendingCode = 0
    private var pendingData: Intent? = null
    private var videoLandscape = false
    private var warnedRotation = false
    private var prevTouches = -1
    private var displayListener: DisplayManager.DisplayListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stopAndSave()
            ACTION_CONTROLS -> { overlay?.showControls(); notifyNow() }
            else -> if (RecorderState.screenPhase == Phase.IDLE && !RecorderState.screenStarting) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (RecorderState.screenPhase != Phase.IDLE && !stopping) {
            // Cierre inesperado: se intenta dejar el archivo íntegro
            stopping = true
            val t = target
            val ok = try { engine?.stop() ?: false } catch (_: Exception) { false }
            cleanupAfterStop()
            if (t != null) { if (ok && MediaOut.sizeOf(t) > 0L) MediaOut.finish(this, t) else MediaOut.discard(this, t) }
            RecorderState.screenPhase = Phase.IDLE
            RecorderState.screenClock.reset()
        }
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
        val audioMode = Prefs.recAudio(this)
        try {
            goForeground(audioMode != 0 && hasMic())
        } catch (e: Exception) {
            fail("No se pudo iniciar el servicio de grabación (${e.javaClass.simpleName}).")
            return
        }
        if (RecorderState.screenPhase != Phase.IDLE || RecorderState.screenStarting) return

        val code = intent.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) {
            fail("Android no dio permiso para capturar la pantalla.")
            return
        }
        pendingCode = code
        pendingData = data
        stopping = false
        RecorderState.screenStarting = true
        countdownLeft = COUNTDOWN
        tickCountdown()
    }

    /** Cuenta regresiva: da tiempo de salir de la app y poner la pantalla como se quiere grabar. */
    private fun tickCountdown() {
        if (!RecorderState.screenStarting) return
        if (countdownLeft <= 0) { beginCapture(); return }
        notifyNow()
        countdownLeft--
        handler.postDelayed({ tickCountdown() }, 1000)
    }

    @Suppress("DEPRECATION")
    private fun realMetrics(): DisplayMetrics {
        val m = DisplayMetrics()
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        return m
    }

    private fun beginCapture() {
        RecorderState.screenStarting = false
        val data = pendingData
        pendingData = null
        if (data == null) { fail("No hay permiso de captura."); return }
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(pendingCode, data)
                ?: throw IllegalStateException("Android no entregó la captura de pantalla")
            projection = proj
            val cb = object : MediaProjection.Callback() {
                override fun onStop() {
                    handler.post { if (RecorderState.screenPhase != Phase.IDLE && !stopping) stopAndSave() }
                }
            }
            projCallback = cb
            proj.registerCallback(cb, handler)   // antes de crear la pantalla virtual

            // Tamaño real de la pantalla EN ESTE MOMENTO: el video sale con la misma proporción, sin bordes negros
            val m = realMetrics()
            val screenLandscape = m.widthPixels > m.heightPixels
            videoLandscape = when (Prefs.recOrient(this)) { 1 -> false; 2 -> true; else -> screenLandscape }
            val short = when (Prefs.recRes(this)) { 0 -> 720; 1 -> 1080; else -> 0 }
            val fps = Prefs.recFps(this)
            val base = RecMath.videoSize(m.widthPixels, m.heightPixels, short, videoLandscape)
            val size = ScreenEncoder.fitSize(base[0], base[1], fps)
            val bitrate = RecMath.bitrate(size[0], size[1], fps, Prefs.recQuality(this))

            // Audio
            val mode = Prefs.recAudio(this)
            val mic = hasMic()
            if (mode != 0 && !mic) RecorderState.postScreenMessage("Sin permiso del micrófono: se graba sin audio.")
            val wantInternal = mode >= 1 && mic && Build.VERSION.SDK_INT >= 29
            val wantMic = mode == 2 && mic
            if (mode >= 1 && mic && Build.VERSION.SDK_INT < 29)
                RecorderState.postScreenMessage("Tu Android no permite capturar el audio interno (hace falta Android 10 o superior).")

            val name = RecMath.timestampName("TuningFlotante", "mp4", System.currentTimeMillis())
            val t = MediaOut.create(this, name, video = true)
            target = t
            val enc = ScreenEncoder(
                this, t, proj, size[0], size[1], m.densityDpi, fps, bitrate, wantInternal, wantMic, handler
            ) { msg -> RecorderState.postScreenMessage(msg) }
            engine = enc
            enc.start()

            if (mode != 0 && mic) {
                if (!enc.hasAudio) RecorderState.postScreenMessage("No se pudo iniciar la captura de audio. Se graba solo el video.")
                else {
                    if (wantInternal && !enc.internalOk) RecorderState.postScreenMessage("No se pudo capturar el audio interno en este teléfono.")
                    if (wantMic && !enc.micOk) RecorderState.postScreenMessage("No se pudo usar el micrófono (puede estar ocupado).")
                }
            }
            RecorderState.screenMic = wantMic && enc.micOk
            RecorderState.screenClock.start()
            RecorderState.screenPhase = Phase.RECORDING
            warnedRotation = false
            registerRotationWatch()
            startOverlay()
            enableTouches()
            notifyNow()
        } catch (e: Exception) {
            val msg = e.message?.take(80) ?: e.javaClass.simpleName
            try { engine?.abort() } catch (_: Exception) {}
            engine = null
            cleanupAfterStop()
            target?.let { MediaOut.discard(this, it) }
            target = null
            fail("No se pudo iniciar la grabación: $msg")
        }
    }

    private fun startOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            RecorderState.postScreenMessage("Sin el permiso \"Mostrar sobre otras apps\" no aparece el círculo de control. Usa la notificación.")
            return
        }
        try {
            val o = RecOverlay(this, {
                if (RecorderState.screenPhase == Phase.RECORDING) pause() else resume()
            }, { stopAndSave() }, { notifyNow() })
            o.setShowTouches(Prefs.showTouches(this))
            o.show()
            overlay = o
        } catch (_: Exception) {
            overlay = null
        }
    }

    // ---- Pulsaciones del sistema (Opciones de desarrollador → Mostrar toques) ----
    private fun enableTouches() {
        if (!Prefs.showTouches(this)) return
        if (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) {
            RecorderState.postScreenMessage("Las pulsaciones en otras apps necesitan un permiso especial. Mira \"Mostrar pulsaciones\" en el grabador.")
            return
        }
        try {
            prevTouches = Settings.System.getInt(contentResolver, "show_touches", 0)
            Settings.System.putInt(contentResolver, "show_touches", 1)
        } catch (_: Exception) {
            prevTouches = -1
            RecorderState.postScreenMessage("No se pudieron activar las pulsaciones.")
        }
    }

    private fun restoreTouches() {
        if (prevTouches < 0) return
        try { Settings.System.putInt(contentResolver, "show_touches", prevTouches) } catch (_: Exception) {}
        prevTouches = -1
    }

    // ---- Aviso si se gira la pantalla durante la grabación ----
    private fun registerRotationWatch() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) {
                if (RecorderState.screenPhase == Phase.IDLE || warnedRotation) return
                val m = realMetrics()
                if ((m.widthPixels > m.heightPixels) != videoLandscape) {
                    warnedRotation = true
                    Toast.makeText(
                        this@ScreenRecordService,
                        "Giraste la pantalla: el video mantiene su orientación inicial. Para otra orientación, elígela antes de grabar.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        displayListener = l
        dm.registerDisplayListener(l, handler)
    }

    private fun pause() {
        if (RecorderState.screenPhase != Phase.RECORDING) return
        engine?.pause()
        RecorderState.screenClock.pause()
        RecorderState.screenPhase = Phase.PAUSED
        overlay?.setPaused(true)
        notifyNow()
    }

    private fun resume() {
        if (RecorderState.screenPhase != Phase.PAUSED) return
        engine?.resume()
        RecorderState.screenClock.resume()
        RecorderState.screenPhase = Phase.RECORDING
        overlay?.setPaused(false)
        notifyNow()
    }

    private fun cleanupAfterStop() {
        overlay?.destroy()
        overlay = null
        restoreTouches()
        displayListener?.let {
            try { (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(it) } catch (_: Exception) {}
        }
        displayListener = null
        projection?.let { p ->
            projCallback?.let { try { p.unregisterCallback(it) } catch (_: Exception) {} }
            try { p.stop() } catch (_: Exception) {}
        }
        projection = null
        projCallback = null
    }

    private fun stopAndSave() {
        if (stopping) return
        if (RecorderState.screenStarting) {      // se canceló durante la cuenta regresiva
            RecorderState.screenStarting = false
            handler.removeCallbacksAndMessages(null)
            pendingData = null
            RecorderState.postScreenMessage("Grabación cancelada.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (RecorderState.screenPhase == Phase.IDLE) return
        stopping = true
        RecorderState.screenClock.reset()
        RecorderState.screenPhase = Phase.IDLE
        RecorderState.screenMic = false
        val enc = engine
        val t = target
        engine = null
        // El cierre del archivo puede tardar un instante: se hace fuera del hilo principal
        Thread {
            val ok = try { enc?.stop() ?: false } catch (_: Exception) { false }
            handler.post { finishSave(ok, t) }
        }.start()
    }

    private fun finishSave(ok: Boolean, t: OutTarget?) {
        cleanupAfterStop()
        if (t != null) {
            if (ok && MediaOut.sizeOf(t) > 0L) {
                MediaOut.finish(this, t)
                RecorderState.postScreenMessage("Grabación guardada: ${t.name}")
                postDoneNotification(t.name)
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
        RecorderState.screenStarting = false
        RecorderState.screenClock.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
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
        val needControls = overlay != null && overlay?.controlsVisible == false
        if (RecorderState.screenStarting) {
            b.setContentTitle("La grabación empieza en ${countdownLeft + 1}…")
                .setContentText("Prepara la pantalla que quieres grabar")
                .setShowWhen(false)
                .addAction(action("Cancelar", actionPi(ACTION_STOP, 3)))
            return b.build()
        }
        when (phase) {
            Phase.RECORDING -> {
                b.setContentTitle("● Grabando pantalla")
                    .setContentText("Toca para abrir Tuning Flotante")
                    .setUsesChronometer(true)
                    .setWhen(System.currentTimeMillis() - RecorderState.screenClock.elapsed())
                    .addAction(action("Pausar", actionPi(ACTION_PAUSE, 1)))
                    .addAction(action("Detener", actionPi(ACTION_STOP, 3)))
            }
            Phase.PAUSED -> {
                b.setContentTitle("Grabación en pausa")
                    .setContentText(RecMath.formatTime(RecorderState.screenClock.elapsed()))
                    .setShowWhen(false)
                    .addAction(action("Continuar", actionPi(ACTION_RESUME, 2)))
                    .addAction(action("Detener", actionPi(ACTION_STOP, 3)))
            }
            Phase.IDLE -> b.setContentTitle("Preparando grabación…").setShowWhen(false)
        }
        if (needControls && phase != Phase.IDLE) b.addAction(action("Controles", actionPi(ACTION_CONTROLS, 4)))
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
