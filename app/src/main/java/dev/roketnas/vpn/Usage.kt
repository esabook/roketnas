package dev.roketnas.vpn

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Bytes each app (uid) moved through the tunnel, down and up, over every run since [since]: the
 * engine's counters start over each time the tunnel starts. Written at most once a minute, and
 * at stop.
 */
object Usage {
    private const val PREFS = "pemakaian"
    private const val SINCE = "sejak"
    private const val SAVE_EVERY_MS = 60_000L

    private val _totals = MutableStateFlow<Map<Int, Pair<Long, Long>>>(emptyMap())
    val totals: StateFlow<Map<Int, Pair<Long, Long>>> = _totals

    /** When counting started (wall clock ms; 0 until the first bytes). */
    @Volatile
    var since = 0L
        private set

    private var loaded = false
    private var dirty = false
    private var savedAt = 0L

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        since = p.getLong(SINCE, 0L)
        val stored = p.all.mapNotNull { (k, v) ->
            val parts = (v as? String)?.split(',') ?: return@mapNotNull null
            val uid = k.toIntOrNull() ?: return@mapNotNull null
            uid to (parts[0].toLong() to parts[1].toLong())
        }.toMap()
        _totals.value = stored + _totals.value
    }

    /** Bytes moved since the last call, per uid. */
    @Synchronized
    fun add(ctx: Context, moved: Map<Int, Pair<Long, Long>>, now: Long = System.currentTimeMillis()) {
        if (moved.isEmpty()) return
        if (since == 0L) since = now
        val t = _totals.value.toMutableMap()
        for ((uid, d) in moved) {
            val (down, up) = t[uid] ?: (0L to 0L)
            t[uid] = (down + d.first) to (up + d.second)
        }
        _totals.value = t
        dirty = true
        if (now - savedAt >= SAVE_EVERY_MS) save(ctx)
    }

    @Synchronized
    fun save(ctx: Context) {
        if (!dirty) return
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        e.putLong(SINCE, since)
        for ((uid, v) in _totals.value) e.putString(uid.toString(), "${v.first},${v.second}")
        e.apply()
        dirty = false
        savedAt = System.currentTimeMillis()
    }
}
