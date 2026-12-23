package dev.roketnas.vpn

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock

/**
 * The app on screen, from the usage events (Usage Access): the last app resumed and not paused
 * since, and none while the screen is off. Asked by the tunnel's bridge thread every turn, for the
 * automatic tier (M6, RISET §4 Usable no. 3) and the field log. Each read takes only the events
 * since the previous one, and [OVERLAP_MS] before it again; between reads the last answer stands
 * ([poll]). Without Usage Access the system gives no events: always none.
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

        /**
         * The longest the events wait when nothing asks for them sooner. Every read makes
         * system_server look up the default launcher too (ShortcutService, one log line each).
         */
        private const val READ_EVERY_MS = 3_000L

        /**
         * The system files an event a moment after its time stamp: one filed after the read that
         * covered its time would never be seen, and the app on screen not lifted. Reading events
         * twice changes nothing: the last one resumed still wins.
         */
        private const val OVERLAP_MS = 5_000L
    }

    private val usage = ctx.getSystemService(UsageStatsManager::class.java)
    private val power = ctx.getSystemService(PowerManager::class.java)
    private var resumed = ""
    private var resumedClass: String? = null
    private var until = System.currentTimeMillis() - 60 * 60_000L
    /** When the events were last read (elapsedRealtime); 0 = read at the next [poll]. */
    private var readAt = 0L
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

    /**
     * The app in use, "" if none (screen off, home screen, unknown). Reads the new events when
     * [now] (a flow has just opened: perhaps an app just came to the front), when the screen has
     * just come on, when the last read found a change (one app paused, the next not resumed yet),
     * or [READ_EVERY_MS] after the last read.
     */
    @Synchronized
    fun poll(now: Boolean): String {
        if (!runCatching { power.isInteractive }.getOrDefault(true)) {
            // Nothing is in use; the events wait for the screen to come on (≈ 1 ms a read).
            current = ""
            readAt = 0L
            return ""
        }
        val at = SystemClock.elapsedRealtime()
        if (now || readAt == 0L || at - readAt >= READ_EVERY_MS) {
            readAt = if (read()) 0L else at
        }
        current = resumed
        return if (resumed in home) "" else resumed
    }

    /** Whether the app on screen changed. */
    private fun read(): Boolean {
        val now = System.currentTimeMillis()
        val before = resumed
        runCatching {
            val events = usage.queryEvents(until - OVERLAP_MS, now)
            val e = UsageEvents.Event()
            while (events.getNextEvent(e)) {
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> { resumed = e.packageName; resumedClass = e.className }
                    // Not when another activity of the same app is already in front.
                    UsageEvents.Event.ACTIVITY_PAUSED ->
                        if (e.packageName == resumed && e.className == resumedClass) resumed = ""
                }
            }
            until = now
        }
        return resumed != before
    }
}
