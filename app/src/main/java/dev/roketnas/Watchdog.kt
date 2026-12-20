package dev.roketnas

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * Brings the tunnel back after the system killed it. Some phones (Xiaomi, Samsung, Huawei, Oppo,
 * Vivo...) kill background services hard to save battery; the VPN then simply disappears.
 *
 * While the user wants Roketnas on ([AppSettings.wantOn]), an inexact alarm checks about every
 * 15 minutes, and so do boot and app updates: if the service is not running and the VPN consent
 * is still there, it is started again. Android 12+ only lets a background app start a foreground
 * service when exempted (e.g. from battery optimisation); otherwise a notification asks the user
 * to tap it. A force stop cancels the alarm: nothing comes back until the app is opened again.
 */
object Watchdog {
    private const val TAG = "Watchdog"
    const val ACTION_CHECK = "dev.roketnas.WATCHDOG"
    private const val CHANNEL = "watchdog"
    private const val NOTIFICATION_ID = 2

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            alarm(ctx),
        )
    }

    fun cancel(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java)?.cancel(alarm(ctx))
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    private fun alarm(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 3, Intent(ctx, WatchdogReceiver::class.java).setAction(ACTION_CHECK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Exempt from battery optimisation: the system keeps it alive longer and lets it restart. */
    fun batteryExempt(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true

    /** What a check found, for STATUS: "jalan", "dinyalakan", "tidak diminta", ... */
    @Volatile
    var lastCheck: String = "belum"
        private set

    /**
     * Starts the service again if it should run and does not. A kill found on the way is
     * recorded ([KeepAlive]), and told in a notification unless the app is on screen ([quiet]).
     */
    fun check(ctx: Context, why: String, quiet: Boolean = false) {
        AppSettings.load(ctx)
        if (KeepAlive.noticeKill(ctx, why) && !quiet) KeepAlive.notifyKilled(ctx)
        lastCheck = when {
            !AppSettings.wantOn.value -> { cancel(ctx); "tidak diminta" }
            PriorityVpnService.active.value -> "jalan"
            VpnService.prepare(ctx) != null -> "izin VPN hilang"
            else -> try {
                PriorityVpnService.start(ctx)
                ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
                "dinyalakan"
            } catch (e: Exception) { // ForegroundServiceStartNotAllowedException (Android 12+)
                Log.w(TAG, "cannot restart from the background", e)
                notifyStopped(ctx)
                "dilarang sistem"
            }
        }
        Log.i(TAG, "$why: $lastCheck")
        if (AppSettings.wantOn.value) schedule(ctx)
    }

    private fun notifyStopped(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Dimatikan sistem", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Saat sistem HP mematikan Roketnas dan Roketnas tidak bisa menyala sendiri."
            })
        val open = PendingIntent.getActivity(
            ctx, 4, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.app_name) + " dimatikan sistem")
            .setContentText("Ketuk untuk menyalakan lagi.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }
}

/** The watchdog's alarm, boot, and app updates. */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Watchdog.ACTION_CHECK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                Watchdog.check(ctx, intent.action!!.substringAfterLast('.'))
        }
    }
}
