package dev.roketnas.vpn

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.Process

/**
 * The app on screen, from the usage events (Usage Access): the last app resumed and not paused
 * since, and none while the screen is off. Read by the tunnel's bridge thread every turn, for the
 * automatic tier (M6, RISET §4 Usable no. 3) and the field log. Each call reads only the events
 * since the previous one. Without Usage Access the system gives no events: always none.
 * The home screen counts as none: nobody is using an app there.
 */
class OnScreen(ctx: Context) {
    companion object {
        /** Whether the user allowed Usage Access, without which the app on screen is unknown. */
        fun allowed(ctx: Context): Boolean = runCatching {
            val ops = ctx.getSystemService(AppOpsManager::class.java)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) ==
                AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    private val usage = ctx.getSystemService(UsageStatsManager::class.java)
    private val power = ctx.getSystemService(PowerManager::class.java)
    private var resumed = ""
    private var until = System.currentTimeMillis() - 60 * 60_000L
    private val home: Set<String> = runCatching {
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

    /**
     * The last app resumed as of the last [poll], home screen included: what the field log
     * records. "" if none, unknown, or the screen is off.
     */
    @Volatile
    var current = ""
        private set

    /** Reads the new events; the app in use, "" if none (screen off, home screen, unknown). */
    @Synchronized
    fun poll(): String {
        if (!runCatching { power.isInteractive }.getOrDefault(true)) {
            // Nothing is in use; the events wait for the screen to come on (≈ 1 ms a read).
            current = ""
            return ""
        }
        val now = System.currentTimeMillis()
        runCatching {
            val events = usage.queryEvents(until, now)
            val e = UsageEvents.Event()
            while (events.getNextEvent(e)) {
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> resumed = e.packageName
                    UsageEvents.Event.ACTIVITY_PAUSED -> if (e.packageName == resumed) resumed = ""
                }
            }
            until = now
        }
        current = resumed
        return if (resumed in home) "" else resumed
    }
}
