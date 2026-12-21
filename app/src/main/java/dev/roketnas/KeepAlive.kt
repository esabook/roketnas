package dev.roketnas

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Onboarding against phones that kill background apps (M6, RISET §4 Usable no. 5): the steps of
 * [BatteryGuide] with what is done, and noticing when the system killed Roketnas, so the steps
 * come back.
 *
 * Killed: while the tunnel runs a mark is kept, with a heartbeat each minute; a clean stop (the
 * user, another VPN, the engine's own error) clears it. If a new process finds the mark while the
 * service is not running here, nobody stopped it: the system did. Not when the phone rebooted or
 * the app was updated since the last heartbeat (both end every process).
 */
object KeepAlive {
    private const val TAG = "KeepAlive"
    private const val PREFS = "tetap_menyala"
    private const val ALIVE = "hidup"
    private const val BEAT = "detak"
    private const val KILLED_AT = "dibunuh_pada"
    private const val KILLS = "dibunuh_kali"
    private const val SEEN = "dibunuh_dilihat"
    private const val SHOWN = "panduan_selesai"
    private const val TICKED = "langkah_dicentang"
    private const val NOTIFIED = "notifikasi_pada"
    private const val CHANNEL = "watchdog"
    private const val NOTIFICATION_ID = 3
    private const val MIUI_AUTOSTART = 10008

    /** What the onboarding card shows. */
    data class State(
        /** When the system last killed it (wall ms, 0: never) and how often in all. */
        val killedAt: Long = 0,
        val kills: Int = 0,
        /** A kill the user has not looked at since. */
        val killUnseen: Boolean = false,
        /** The user went through the steps (or put them aside) once. */
        val shown: Boolean = false,
        /** Steps ticked by hand, by index in this phone's guide. */
        val ticked: Set<Int> = emptySet(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var lastBeat = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): State {
        val p = prefs(ctx)
        val killedAt = p.getLong(KILLED_AT, 0)
        _state.value = State(
            killedAt, p.getInt(KILLS, 0), killedAt > p.getLong(SEEN, 0), p.getBoolean(SHOWN, false),
            p.getStringSet(TICKED, emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet(),
        )
        return _state.value
    }

    /** The tunnel is up (and each minute while it is). */
    fun up(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastBeat < 60_000) return
        lastBeat = now
        prefs(ctx).edit().putBoolean(ALIVE, true).putLong(BEAT, now).apply()
    }

    /** Stopped on purpose: no kill to notice. */
    fun down(ctx: Context) {
        lastBeat = 0
        prefs(ctx).edit().putBoolean(ALIVE, false).apply()
    }

    /**
     * From a new process's first look (the app opened, the watchdog, the system restarting the
     * service): true if the system killed the tunnel since its last heartbeat. Recorded once.
     */
    @Synchronized
    fun noticeKill(ctx: Context, why: String): Boolean {
        val p = prefs(ctx)
        if (!p.getBoolean(ALIVE, false) || PriorityVpnService.active.value) return false
        val beat = p.getLong(BEAT, 0)
        val now = System.currentTimeMillis()
        val bootedAt = now - SystemClock.elapsedRealtime()
        val updatedAt = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime }.getOrDefault(0)
        p.edit().putBoolean(ALIVE, false).apply()
        if (beat < bootedAt || beat < updatedAt) {
            Log.i(TAG, "$why: ended by a reboot or an update, not a kill")
            return false
        }
        // The kill came between the last heartbeat and now; the heartbeat is the best guess.
        p.edit().putLong(KILLED_AT, beat).putInt(KILLS, p.getInt(KILLS, 0) + 1).apply()
        Log.w(TAG, "$why: killed by the system after ${(now - beat) / 1000} s since the last heartbeat")
        load(ctx)
        return true
    }

    /** The user saw the kill (the card was on screen). */
    fun seen(ctx: Context) {
        prefs(ctx).edit().putLong(SEEN, System.currentTimeMillis()).apply()
        load(ctx)
    }

    /** "Selesai" or "Nanti": the card goes until the next kill. */
    fun putAside(ctx: Context) {
        prefs(ctx).edit().putBoolean(SHOWN, true).putLong(SEEN, System.currentTimeMillis()).apply()
        load(ctx)
    }

    fun tick(ctx: Context, step: Int, on: Boolean) {
        val t = load(ctx).ticked.let { if (on) it + step else it - step }
        prefs(ctx).edit().putStringSet(TICKED, t.map { it.toString() }.toSet()).apply()
        load(ctx)
    }

    /**
     * Whether a step is done: read where Android tells, else as ticked. MIUI/HyperOS keeps its
     * own battery saver ("Tanpa batasan" leaves Android's exemption off, HyperOS 2026-12): ticked.
     */
    fun done(ctx: Context, guide: BatteryGuide, i: Int): Boolean? = when (guide.steps[i].kind) {
        BatteryGuide.Kind.BATTERY -> if (guide.site == "xiaomi") i in _state.value.ticked else Watchdog.batteryExempt(ctx)
        BatteryGuide.Kind.AUTOSTART -> if (guide.site == "xiaomi") miuiAutostart(ctx) ?: (i in _state.value.ticked) else i in _state.value.ticked
        else -> i in _state.value.ticked
    }

    /** Whether a step's state is read (no tick box), not taken from the user. */
    fun readable(ctx: Context, guide: BatteryGuide, i: Int): Boolean = when (guide.steps[i].kind) {
        BatteryGuide.Kind.BATTERY -> guide.site != "xiaomi"
        BatteryGuide.Kind.AUTOSTART -> guide.site == "xiaomi" && miuiAutostart(ctx) != null
        else -> false
    }

    /**
     * MIUI/HyperOS autostart is app op 10008, readable through the hidden checkOpNoThrow(int, ...)
     * (as the autostart checkers in the wild do); null where that does not work.
     */
    fun miuiAutostart(ctx: Context): Boolean? {
        // One reading serves a whole look at the steps (each step asks twice: readable, done);
        // the user changes it on another screen, so it is read again on the next look.
        val now = android.os.SystemClock.elapsedRealtime()
        autostart?.let { (at, v) -> if (now - at < 1_000) return v }
        return readAutostart(ctx).also { autostart = now to it }
    }

    @Volatile
    private var autostart: Pair<Long, Boolean?>? = null

    private fun readAutostart(ctx: Context): Boolean? = runCatching {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val m = AppOpsManager::class.java.getMethod(
            "checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
        )
        m.invoke(ops, MIUI_AUTOSTART, Process.myUid(), ctx.packageName) as Int == AppOpsManager.MODE_ALLOWED
    }.onFailure { Log.d(TAG, "autostart not readable: $it") }.getOrNull()

    /**
     * Tells about a kill the user may not see otherwise (the app is not opened): at most once a
     * day. Tapping opens the app, where the steps wait.
     */
    fun notifyKilled(ctx: Context) {
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        if (now - p.getLong(NOTIFIED, 0) < 24 * 3600_000L) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.keep_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = ctx.getString(R.string.keep_channel_desc)
            })
        val open = PendingIntent.getActivity(
            ctx, 5, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.keep_killed_title))
            .setContentText(ctx.getString(R.string.keep_killed_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
        p.edit().putLong(NOTIFIED, now).apply()
    }
}
