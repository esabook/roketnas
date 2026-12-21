package dev.roketnas.vpn

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * When each app (uid) last opened a connection through the tunnel, wall clock ms. Kept across
 * runs: the engine's counters start over each time. Written at most once a minute, and at stop.
 */
object LastSeen {
    private const val PREFS = "terakhir_terhubung"
    private const val SAVE_EVERY_MS = 60_000L

    private val _at = MutableStateFlow<Map<Int, Long>>(emptyMap())
    val at: StateFlow<Map<Int, Long>> = _at

    private var loaded = false
    private var dirty = false
    private var savedAt = 0L

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val all = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
        _at.value = all.mapNotNull { (k, v) -> k.toIntOrNull()?.let { uid -> (v as? Long)?.let { uid to it } } }.toMap() + _at.value
    }

    /** These apps opened a connection just now. */
    @Synchronized
    fun saw(ctx: Context, uids: Collection<Int>, now: Long = System.currentTimeMillis()) {
        if (uids.isEmpty()) return
        _at.value = _at.value + uids.associateWith { now }
        dirty = true
        if (now - savedAt >= SAVE_EVERY_MS) save(ctx)
    }

    @Synchronized
    fun save(ctx: Context) {
        if (!dirty) return
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        for ((uid, t) in _at.value) e.putLong(uid.toString(), t)
        e.apply()
        dirty = false
        savedAt = System.currentTimeMillis()
    }
}

/** "baru saja", "5 mnt lalu", "3 jam lalu", "2 hari lalu". */
fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
    val s = (now - at).coerceAtLeast(0) / 1000
    return when {
        s < 60 -> "baru saja"
        s < 3600 -> "${s / 60} mnt lalu"
        s < 86_400 -> "${s / 3600} jam lalu"
        else -> "${s / 86_400} hari lalu"
    }
}
