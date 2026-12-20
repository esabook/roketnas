package dev.roketnas

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Which apps may use the network (M3), kept by package name (uids are looked up when the policy
 * is applied). Blocked apps get their connections refused at once; strict also refuses flows
 * whose app is unknown. DNS and the system always pass (np-core `policy.rs`).
 */
data class PolicyState(val blocked: Set<String> = emptySet(), val strict: Boolean = false)

object Policy {
    private const val PREFS = "kebijakan"
    private const val BLOCKED = "diblokir"
    private const val STRICT = "ketat"

    private val _state = MutableStateFlow(PolicyState())
    val state: StateFlow<PolicyState> = _state
    private var loaded = false

    /** Called whenever the policy changes (the running tunnel applies it at once). */
    @Volatile
    var onChange: (() -> Unit)? = null

    @Synchronized
    fun load(ctx: Context): PolicyState {
        if (!loaded) {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            _state.value = PolicyState(p.getStringSet(BLOCKED, emptySet())!!.toSet(), p.getBoolean(STRICT, false))
            loaded = true
        }
        return _state.value
    }

    fun setBlocked(ctx: Context, pkg: String, blocked: Boolean) = update(ctx) {
        it.copy(blocked = if (blocked) it.blocked + pkg else it.blocked - pkg)
    }

    fun setStrict(ctx: Context, strict: Boolean) = update(ctx) { it.copy(strict = strict) }

    private fun update(ctx: Context, change: (PolicyState) -> PolicyState) {
        synchronized(this) {
            val s = change(load(ctx))
            _state.value = s
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putStringSet(BLOCKED, s.blocked).putBoolean(STRICT, s.strict).apply()
        }
        onChange?.invoke()
    }

    /** The blocked apps' uids; packages no longer installed are left out. */
    fun blockedUids(ctx: Context): List<Int> = load(ctx).blocked.mapNotNull { pkg ->
        runCatching { ctx.packageManager.getPackageUid(pkg, 0) }.getOrNull()
    }.distinct()
}
