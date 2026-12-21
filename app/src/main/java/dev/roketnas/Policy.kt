package dev.roketnas

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Which apps may use the network (M3) and in which tier (M5), kept by package name (uids are
 * looked up when the policy is applied). Blocked apps get their connections refused at once;
 * strict also refuses flows whose app is unknown. DNS and the system always pass and are
 * always Utama (np-core `policy.rs`). Apps in neither tier set are Biasa.
 */
data class PolicyState(
    val blocked: Set<String> = emptySet(),
    val strict: Boolean = false,
    val utama: Set<String> = emptySet(),
    val latar: Set<String> = emptySet(),
)

enum class Tier { UTAMA, BIASA, LATAR }

object Policy {
    private const val PREFS = "kebijakan"
    private const val BLOCKED = "diblokir"
    private const val STRICT = "ketat"
    private const val UTAMA = "utama"
    private const val LATAR = "latar"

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
            fun set(key: String) = p.getStringSet(key, emptySet())!!.toSet()
            _state.value = PolicyState(set(BLOCKED), p.getBoolean(STRICT, false), set(UTAMA), set(LATAR))
            loaded = true
        }
        return _state.value
    }

    fun setBlocked(ctx: Context, pkg: String, blocked: Boolean) = update(ctx) {
        it.copy(blocked = if (blocked) it.blocked + pkg else it.blocked - pkg)
    }

    /** A profile's rules in force at once ([Profiles.select]); strict mode is not part of them. */
    fun setRules(ctx: Context, r: Rules) = update(ctx) { it.copy(utama = r.utama, latar = r.latar, blocked = r.blocked) }

    fun setStrict(ctx: Context, strict: Boolean) = update(ctx) { it.copy(strict = strict) }

    fun setTier(ctx: Context, pkg: String, tier: Tier) = update(ctx) {
        it.copy(
            utama = if (tier == Tier.UTAMA) it.utama + pkg else it.utama - pkg,
            latar = if (tier == Tier.LATAR) it.latar + pkg else it.latar - pkg,
        )
    }

    /**
     * The suggested tiers ([TierSuggestions]) for installed apps still Biasa; how many changed.
     * A user's own choice is never overwritten. Video apps go to Latar only when the automatic
     * tier works ([AppSettings.liftOnScreen] and Usage Access): watched, they rise to Biasa.
     */
    fun applySuggestions(ctx: Context): Int {
        var changed = 0
        val video = if (AppSettings.liftWorks(ctx)) TierSuggestions.video else emptySet()
        update(ctx) { s ->
            val installed = (TierSuggestions.utama + TierSuggestions.latar + video).filter { pkg ->
                tierOf(s, pkg) == Tier.BIASA && runCatching { ctx.packageManager.getPackageUid(pkg, 0) }.isSuccess
            }
            val utama = installed.filter { TierSuggestions.of(it) == Tier.UTAMA }
            val latar = installed.filter { TierSuggestions.of(it) == Tier.LATAR }
            changed = utama.size + latar.size
            s.copy(utama = s.utama + utama, latar = s.latar + latar)
        }
        return changed
    }

    /**
     * The tier an app on screen rises to (M6, RISET §4 Usable no. 3): Latar to Biasa, Biasa to
     * Utama; null if it does not rise (already Utama, or blocked, which a tier cannot lift).
     */
    fun liftOf(s: PolicyState, pkg: String): Tier? = when {
        pkg in s.blocked -> null
        else -> when (tierOf(s, pkg)) {
            Tier.LATAR -> Tier.BIASA
            Tier.BIASA -> Tier.UTAMA
            Tier.UTAMA -> null
        }
    }

    /** The policy as the engine gets it while [pkg] is on screen: that app one tier up. Not saved. */
    fun lifted(s: PolicyState, pkg: String?): PolicyState = when (pkg?.let { liftOf(s, it) }) {
        Tier.BIASA -> s.copy(latar = s.latar - pkg!!)
        Tier.UTAMA -> s.copy(utama = s.utama + pkg!!)
        else -> s
    }

    fun tierOf(s: PolicyState, pkg: String) = when (pkg) {
        in s.utama -> Tier.UTAMA
        in s.latar -> Tier.LATAR
        else -> Tier.BIASA
    }

    private fun update(ctx: Context, change: (PolicyState) -> PolicyState) {
        synchronized(this) {
            val s = change(load(ctx))
            _state.value = s
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putStringSet(BLOCKED, s.blocked).putBoolean(STRICT, s.strict)
                .putStringSet(UTAMA, s.utama).putStringSet(LATAR, s.latar).apply()
        }
        onChange?.invoke()
    }

    /** The packages' uids; packages no longer installed are left out. */
    fun uids(ctx: Context, pkgs: Set<String>): List<Int> = pkgs.mapNotNull { pkg ->
        runCatching { ctx.packageManager.getPackageUid(pkg, 0) }.getOrNull()
    }.distinct()
}
