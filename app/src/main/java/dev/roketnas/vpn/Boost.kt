package dev.roketnas.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.roketnas.AppSettings
import dev.roketnas.MainActivity
import dev.roketnas.Pkgs
import dev.roketnas.Policy
import dev.roketnas.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * An app held back for a while ([HELD_MS]) while it still moves something ([MIN_BYTES]): the
 * user may be waiting for it (a system update going through the Download Manager, which is never
 * on screen to be lifted). A notification asks whether it goes first; if so it is Utama until it
 * goes quiet ([QUIET_MS]) or the tunnel stops. Never saved: the profile stays as it was.
 *
 * Asked once per app per run of the tunnel; "Don't ask again" is saved per package (Settings can
 * clear it). Bridge thread ([follow], [stopped]); the notification's buttons on the main thread.
 */
object Boost {
    private const val HELD_MS = 10_000L
    /** Two held reads further apart than this are two episodes (reads are ≤ 2 s apart while held). */
    private const val GAP_MS = 3_000L
    /** Held but moving less than this over [HELD_MS] (≈ 100 kbit/s) is a keep-alive, not a wait. */
    private const val MIN_BYTES = 128L * 1024
    /** A boosted app is quiet below this rate (bytes/s); after [QUIET_MS] of it, its boost ends. */
    private const val QUIET_RATE = 4L * 1024
    private const val QUIET_MS = 30_000L

    private const val PREFS = "dahulukan"
    private const val NEVER = "jangan_tanya"
    private const val CHANNEL = "tanya"
    private const val TAG = "dahulukan"

    internal const val ACTION_BOOST = "dev.roketnas.boost.GO"
    internal const val ACTION_NEVER = "dev.roketnas.boost.NEVER"
    internal const val ACTION_UNDO = "dev.roketnas.boost.UNDO"

    private val _uids = MutableStateFlow<Set<Int>>(emptySet())
    /** Uids that go first for now (the tunnel adds them to Utama). */
    val uids: StateFlow<Set<Int>> = _uids

    private val _never = MutableStateFlow<Set<String>>(emptySet())
    /** Packages the user said not to ask about again. */
    val never: StateFlow<Set<String>> = _never

    /** Called when [uids] changes (the running tunnel gives the engine its policy again). */
    @Volatile
    var onChange: (() -> Unit)? = null

    private class Held(val since: Long, var last: Long, var bytes: Long)

    private val held = HashMap<Int, Held>()
    private val asked = HashSet<Int>()
    /** Each uid with a question showing: the last time it was held (the question goes [QUIET_MS] after). */
    private val askedHeld = HashMap<Int, Long>()
    /** Each boosted uid: the last time it moved at [QUIET_RATE] or more. */
    private val busy = HashMap<Int, Long>()
    private var lastAt = 0L
    private var loaded = false

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        _never.value = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(NEVER, emptySet())!!.toSet()
    }

    /**
     * Each time the per-app counters are read: [moved] bytes per uid (down, up) since the last read.
     * [onChange] is called outside this object's lock: it takes the engine's.
     */
    internal fun follow(ctx: Context, apps: List<uniffi.np_core.AppTraffic>, moved: Map<Int, Pair<Long, Long>>, now: Long) {
        if (synchronized(this) { followLocked(ctx, apps, moved, now) }) onChange?.invoke()
    }

    /** Whether a boost ended. */
    private fun followLocked(ctx: Context, apps: List<uniffi.np_core.AppTraffic>, moved: Map<Int, Pair<Long, Long>>, now: Long): Boolean {
        load(ctx)
        var ended = false
        val dt = if (lastAt > 0) now - lastAt else 0L
        lastAt = now

        // Boosted apps that went quiet go back to their own tier.
        if (dt > 0) {
            for (uid in _uids.value) {
                val n = moved[uid]?.let { it.first + it.second } ?: 0L
                if (n * 1000 >= QUIET_RATE * dt) busy[uid] = now
                if (now - (busy[uid] ?: now) >= QUIET_MS) ended = endLocked(ctx, uid) || ended
            }
        }

        // Apps only; the shell too in debug builds, for the emulator test (tools/bench.py's load).
        val heldNow = apps.filter { it.held && (it.uid >= 10_000 || (debuggable(ctx) && it.uid == 2000)) }
            .map { it.uid }.toSet()
        for (uid in heldNow) {
            val n = moved[uid]?.let { it.first + it.second } ?: 0L
            val h = held[uid]?.takeIf { now - it.last <= GAP_MS } ?: Held(now, now, 0L).also { held[uid] = it }
            h.last = now
            h.bytes += n
        }
        for (uid in heldNow) if (uid in askedHeld) askedHeld[uid] = now
        held.keys.removeAll { now - held.getValue(it).last > GAP_MS }
        // The question goes once the app has stopped waiting for a while: held comes and goes
        // between reads, and a question gone a moment after it came is never seen.
        for (uid in askedHeld.filterValues { now - it >= QUIET_MS }.keys) {
            askedHeld.remove(uid)
            if (uid !in _uids.value) cancel(ctx, uid)
        }
        if (!AppSettings.askBoost.value) return ended
        for ((uid, h) in held) {
            if (now - h.since < HELD_MS || h.bytes < MIN_BYTES || uid in asked || uid in _uids.value) continue
            val pkg = pkgOf(ctx, uid) ?: continue
            if (Pkgs.packages(ctx, uid).any { it in _never.value }) continue
            asked += uid
            askedHeld[uid] = now
            ask(ctx, uid, pkg)
        }
        return ended
    }

    /** The tunnel stopped: every boost and question ends with it. */
    @Synchronized
    internal fun stopped(ctx: Context) {
        val all = _uids.value + asked + held.keys
        _uids.value = emptySet()
        held.clear()
        asked.clear()
        askedHeld.clear()
        busy.clear()
        lastAt = 0L
        for (uid in all) cancel(ctx, uid)
    }

    /** Goes first now (the notification's button); nothing without a running tunnel to follow it. */
    fun boost(ctx: Context, uid: Int) {
        val changed = synchronized(this) {
            if (onChange == null || uid in _uids.value) return@synchronized false
            askedHeld.remove(uid)
            _uids.value = _uids.value + uid
            busy[uid] = System.currentTimeMillis()
            held.remove(uid)
            pkgOf(ctx, uid)?.let { show(ctx, uid, it, boosted = true) }
            true
        }
        if (changed) onChange?.invoke()
    }

    /** Back to its own tier (Undo). */
    fun end(ctx: Context, uid: Int) {
        if (synchronized(this) { endLocked(ctx, uid) }) onChange?.invoke()
    }

    /** Whether it was boosted. */
    private fun endLocked(ctx: Context, uid: Int): Boolean {
        busy.remove(uid)
        cancel(ctx, uid)
        if (uid !in _uids.value) return false
        _uids.value = _uids.value - uid
        return true
    }

    /** Never asks about this uid's packages again. */
    @Synchronized
    fun neverAsk(ctx: Context, uid: Int) {
        load(ctx)
        askedHeld.remove(uid)
        _never.value = _never.value + Pkgs.packages(ctx, uid)
        save(ctx)
        cancel(ctx, uid)
    }

    /** Asks again about every app (Settings). */
    @Synchronized
    fun askAgain(ctx: Context) {
        load(ctx)
        _never.value = emptySet()
        save(ctx)
    }

    private fun debuggable(ctx: Context) =
        ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun save(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(NEVER, _never.value).apply()

    /**
     * The package to name: of a uid shared by several (the Download Manager shares one with Media
     * Storage), the one with a tier of its own, Latar first.
     */
    private fun pkgOf(ctx: Context, uid: Int): String? = Pkgs.nameOf(ctx, uid, Policy.state.value)

    private fun ask(ctx: Context, uid: Int, pkg: String) = show(ctx, uid, pkg, boosted = false)

    private fun show(ctx: Context, uid: Int, pkg: String, boosted: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, ctx.getString(R.string.boost_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = ctx.getString(R.string.boost_channel_desc)
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                })
        }
        val name = Pkgs.label(ctx, pkg)
        val open = PendingIntent.getActivity(ctx, 1,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
        if (boosted) {
            b.setContentTitle(ctx.getString(R.string.boost_on_title, name))
                .setContentText(ctx.getString(R.string.boost_on_text))
                .setOngoing(true)
                .addAction(action(ctx, ACTION_UNDO, uid, 2, R.string.boost_undo))
        } else {
            val text = ctx.getString(R.string.boost_ask_text, (HELD_MS / 1000).toInt())
            b.setContentTitle(ctx.getString(R.string.boost_ask_title, name))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .addAction(action(ctx, ACTION_BOOST, uid, 0, R.string.boost_go))
                .addAction(action(ctx, ACTION_NEVER, uid, 1, R.string.boost_never))
        }
        runCatching { nm.notify(TAG, uid, b.build()) }
    }

    private fun action(ctx: Context, act: String, uid: Int, code: Int, label: Int): Notification.Action {
        val pi = PendingIntent.getBroadcast(ctx, uid * 4 + code,
            Intent(ctx, BoostReceiver::class.java).setAction(act).putExtra("uid", uid), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(ctx, R.drawable.ic_stat), ctx.getString(label), pi).build()
    }

    private fun cancel(ctx: Context, uid: Int) {
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(TAG, uid) }
    }
}

/** The boost notification's buttons. Not exported: only its own PendingIntents reach it. */
class BoostReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val uid = intent.getIntExtra("uid", -1).takeIf { it >= 0 } ?: return
        when (intent.action) {
            Boost.ACTION_BOOST -> Boost.boost(ctx, uid)
            Boost.ACTION_NEVER -> Boost.neverAsk(ctx, uid)
            Boost.ACTION_UNDO -> Boost.end(ctx, uid)
        }
    }
}
