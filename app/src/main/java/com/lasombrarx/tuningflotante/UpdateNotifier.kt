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

/** Avisos de actualización: revisa cada ~12 h en segundo plano y notifica si hay versión nueva. */
object UpdateNotifier {
    const val EXTRA_OPEN_UPDATE = "open_update"
    private const val JOB_ID = 4101
    private const val NOTIF_ID = 2
    private const val CHANNEL = "updates"

    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (!Prefs.updateNotify(ctx) || Updater.installedFromPlay(ctx)) {
            js.cancel(JOB_ID)
            return
        }
        if (js.getPendingJob(JOB_ID) != null) return   // ya programado
        val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, UpdateJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setPeriodic(12L * 60 * 60 * 1000)
            .build()
        try {
            js.schedule(job)
        } catch (_: Exception) {
        }
    }

    fun cancel(ctx: Context) {
        (ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(JOB_ID)
    }

    fun clearNotification(ctx: Context) {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
    }

    /** Muestra la notificación (una sola vez por versión). */
    fun notifyUpdate(ctx: Context, info: UpdateInfo) {
        if (Prefs.notifiedVersion(ctx) == info.versionCode) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Actualizaciones", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            ctx, 1,
            Intent(ctx, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setContentTitle("¡Nueva actualización disponible!")
            .setContentText("Tuning Flotante ${info.versionName} ya está lista. Toca para actualizar.")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(NOTIF_ID, n)
            Prefs.setNotifiedVersion(ctx, info.versionCode)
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
