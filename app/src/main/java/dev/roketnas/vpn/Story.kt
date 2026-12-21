package dev.roketnas.vpn

import android.content.Context
import dev.roketnas.Pkgs
import dev.roketnas.Policy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uniffi.np_core.AppTraffic

/**
 * What Roketnas did, told from what really happened on this phone: the last time apps were held
 * back for a while, how much they still moved, which First app was in use meanwhile, and the
 * ping while busy. A test the user does not have to run (Help has one they can run).
 *
 * An episode starts when an app is held back, and ends [QUIET_MS] after the last one was. It is
 * kept only if the held apps moved at least [MIN_BYTES] over at least [MIN_MS]: a few held
 * kilobytes are no story. Bridge thread; the last story is saved across starts.
 */
object Story {
    private const val PREFS = "cerita"
    private const val QUIET_MS = 30_000L
    private const val MIN_MS = 20_000L
    private const val MIN_BYTES = 5L * 1000 * 1000

    /**
     * One episode: [yielded] the app that moved most while held (package), [others] how many more
     * were held, [bytes] what all of them moved, [first] the First app used most meanwhile (if
     * any), [pingMs] the median ping while busy, [at] when it ended (wall clock).
     */
    data class Told(
        val yielded: String,
        val others: Int,
        val bytes: Long,
        val first: String?,
        val pingMs: Int,
        val at: Long,
    )

    private val _last = MutableStateFlow<Told?>(null)
    val last: StateFlow<Told?> = _last

    private var start = 0L
    private var lastHeld = 0L
    private val heldBytes = HashMap<Int, Long>()
    private val firstBytes = HashMap<Int, Long>()
    private val pings = ArrayList<Int>()
    private var loaded = false

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val yielded = p.getString("yielded", null) ?: return
        _last.value = Told(
            yielded, p.getInt("others", 0), p.getLong("bytes", 0), p.getString("first", null),
            p.getInt("ping", 0), p.getLong("at", 0),
        )
    }

    /**
     * Each time the per-app counters are read: [moved] bytes per uid since the last read, [busyPing]
     * the engine's ping while busy now (ms, < 0: none).
     */
    @Synchronized
    internal fun follow(ctx: Context, apps: List<AppTraffic>, moved: Map<Int, Pair<Long, Long>>, busyPing: Long, now: Long) {
        load(ctx)
        val held = apps.filter { it.held }.map { it.uid }.toSet()
        if (held.isNotEmpty()) {
            if (start == 0L) start = now
            lastHeld = now
        }
        if (start == 0L) return
        val policy = Policy.state.value
        for ((uid, b) in moved) {
            val n = b.first + b.second
            when {
                uid in held -> heldBytes[uid] = (heldBytes[uid] ?: 0) + n
                // A First app the user used meanwhile: their chat, call or game.
                uid >= 10_000 && Pkgs.packages(ctx, uid).any { it in policy.utama } -> firstBytes[uid] = (firstBytes[uid] ?: 0) + n
            }
        }
        if (busyPing >= 0) pings += busyPing.toInt()
        if (now - lastHeld >= QUIET_MS) end(ctx, now)
    }

    /** The tunnel stopped: an episode in progress ends here. */
    @Synchronized
    internal fun stopped(ctx: Context) {
        if (start != 0L) end(ctx, System.currentTimeMillis())
    }

    private fun end(ctx: Context, now: Long) {
        val total = heldBytes.values.sum()
        val top = heldBytes.maxByOrNull { it.value }?.key
        val yielded = top?.let { Pkgs.packages(ctx, it).firstOrNull() }
        if (yielded != null && total >= MIN_BYTES && lastHeld - start >= MIN_MS && pings.isNotEmpty()) {
            val first = firstBytes.maxByOrNull { it.value }?.key?.let { Pkgs.packages(ctx, it).firstOrNull() }
            // Others count if they moved something worth naming.
            val others = heldBytes.count { (uid, n) -> uid != top && n >= 100_000 }
            val told = Told(yielded, others, total, first, pings.sorted()[pings.size / 2], now)
            _last.value = told
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("yielded", told.yielded).putInt("others", told.others).putLong("bytes", told.bytes)
                .putString("first", told.first).putInt("ping", told.pingMs).putLong("at", told.at).apply()
        }
        start = 0L
        heldBytes.clear()
        firstBytes.clear()
        pings.clear()
    }
}
