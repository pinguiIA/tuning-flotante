package com.lasombrarx.tuningflotante

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/** Avisos de actualización: revisa cada ~25 min en segundo plano y notifica si hay versión nueva. */
object UpdateNotifier {
    const val EXTRA_OPEN_UPDATE = "open_update"
    private const val JOB_ID = 4104           // revisión periódica (cada 25 min)
    private val OLD_JOB_IDS = intArrayOf(4101, 4102, 4103)   // versiones anteriores
    private const val NOTIF_ID = 2
    private const val CHANNEL = "updates"

    /** Con aviso push activo la revisión es solo un respaldo (cada 6 h); sin push, cada 25 min. */
    private fun intervalMinutes(ctx: Context): Int = if (Push.active(ctx)) 360 else 25

    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        OLD_JOB_IDS.forEach { js.cancel(it) }
        if (!Prefs.updateNotify(ctx) || Updater.installedFromPlay(ctx)) {
            js.cancel(JOB_ID)
            return
        }
        val minutes = intervalMinutes(ctx)
        if (js.getPendingJob(JOB_ID) != null && Prefs.jobMinutes(ctx) == minutes) return   // ya programado igual
        js.cancel(JOB_ID)
        val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, UpdateJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(minutes * 60L * 1000)
            .build()
        try {
            js.schedule(job)
            Prefs.setJobMinutes(ctx, minutes)
        } catch (_: Exception) {
        }
    }

    fun cancel(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        js.cancel(JOB_ID)
        OLD_JOB_IDS.forEach { js.cancel(it) }
    }

    fun clearNotification(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(Push.NOTIF_TAG, 0)
        nm.cancel(NOTIF_ID)
    }

    /** El canal debe existir antes de que llegue cualquier aviso (también los de Firebase). */
    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Actualizaciones", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    /** Aviso desde la revisión de respaldo (una sola vez por versión). */
    fun notifyUpdate(ctx: Context, info: UpdateInfo) {
        show(ctx, info.versionCode, info.versionName, null)
    }

    /**
     * Muestra el aviso. Usa siempre la misma etiqueta que los avisos de Firebase,
     * así nunca se duplican y se reemplazan entre sí. Una sola vez por versión.
     */
    fun show(ctx: Context, versionCode: Int, versionName: String, publishedAt: String?) {
        if (Prefs.notifiedVersion(ctx) == versionCode) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            if (Build.VERSION.SDK_INT >= 23 && nm.activeNotifications.any { it.tag == Push.NOTIF_TAG }) {
                Prefs.setNotifiedVersion(ctx, versionCode)   // ya hay uno visible (por ejemplo el de Firebase)
                return
            }
        } catch (_: Exception) {}
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 1,
            Intent(ctx, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val body = "Ya está disponible una nueva actualización. Entra para conocer las mejoras y actualizar tu aplicación."
        val detail = "Versión $versionName (compilación $versionCode)" + (if (!publishedAt.isNullOrBlank()) " · publicada el $publishedAt" else "")
        val n = Notification.Builder(ctx, CHANNEL)
            .setContentTitle("Nueva actualización de Tuning Flotante")
            .setContentText(body)
            .setSubText(detail)
            .setStyle(Notification.BigTextStyle().bigText("$body\n$detail"))
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(Push.NOTIF_TAG, 0, n)
            Prefs.setNotifiedVersion(ctx, versionCode)
        } catch (_: Exception) {
        }
    }
}

class UpdateJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (!Prefs.updateNotify(this) || Updater.installedFromPlay(this)) return false
        Updater.check(this) { r ->
            if (r is CheckResult.Available) {
                Prefs.saveLatest(this, r.info.versionName, r.info.changelog)
                UpdateNotifier.notifyUpdate(this, r.info)
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true
}
