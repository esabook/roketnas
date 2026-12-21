package dev.roketnas

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The rules a profile holds: which apps are Utama, Latar and blocked. Sets, so two lists with
 * the same apps are equal whatever their order: a change undone (Biasa to Latar and back) is
 * no change.
 */
data class Rules(val utama: Set<String> = emptySet(), val latar: Set<String> = emptySet(), val blocked: Set<String> = emptySet()) {
    /** Only the apps still installed: an app removed since does not make a profile differ. */
    fun installed(ctx: Context): Rules {
        val ok = { pkg: String -> Pkgs.installed(ctx, pkg) }
        return Rules(utama.filter(ok).toSet(), latar.filter(ok).toSet(), blocked.filter(ok).toSet())
    }

    companion object {
        fun of(s: PolicyState) = Rules(s.utama, s.latar, s.blocked)
    }
}

data class Profile(val id: String, val name: String, val desc: String, val rules: Rules)

/** The profiles as the screens show them: all (Default first), the selected one, whether the rules differ from it. */
data class ProfilesView(val all: List<Profile>, val selected: Profile, val changed: Boolean)

data class ProfilesState(val custom: List<Profile> = emptyList(), val selected: String = Profiles.SARAN)

/**
 * Named sets of [Rules]. "Default" (Saran Roketnas) is always there and selected at first: it is not kept
 * but worked out from [TierSuggestions] for the apps installed, and cannot be changed. The
 * user's own profiles are kept in prefs, at most [MAX] profiles in all.
 */
object Profiles {
    const val SARAN = "saran"
    const val MAX = 7
    private const val PREFS = "profil"
    private const val LIST = "daftar"
    private const val SELECTED = "dipilih"

    private val _state = MutableStateFlow(ProfilesState())
    val state: StateFlow<ProfilesState> = _state
    private var loaded = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile
    private var view: StateFlow<ProfilesView?>? = null

    /**
     * [ProfilesView], worked out off the main thread whenever the rules, the profiles or the
     * installed apps change (comparing rules asks the package manager about every app in them);
     * null until the first is ready. One for the process: every row showing the profile shares it.
     */
    fun view(ctx: Context): StateFlow<ProfilesView?> = view ?: synchronized(this) {
        view ?: run {
            val app = ctx.applicationContext
            combine(Policy.state, _state, Pkgs.generation) { policy, _, _ ->
                val all = all(app)
                val sel = all.firstOrNull { it.id == load(app).selected } ?: all.first()
                ProfilesView(all, sel, Rules.of(policy).installed(app) != sel.rules.installed(app))
            }.distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)
        }.also { view = it }
    }

    @Synchronized
    fun load(ctx: Context): ProfilesState {
        if (!loaded) {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val list = runCatching {
                val a = JSONArray(p.getString(LIST, "[]"))
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    fun set(k: String) = o.optJSONArray(k)?.let { s -> (0 until s.length()).map { s.getString(it) }.toSet() } ?: emptySet()
                    Profile(o.getString("id"), o.getString("nama"), o.optString("ket"), Rules(set("utama"), set("latar"), set("blokir")))
                }
            }.getOrDefault(emptyList())
            val sel = p.getString(SELECTED, SARAN)!!.takeIf { id -> id == SARAN || list.any { it.id == id } } ?: SARAN
            _state.value = ProfilesState(list, sel)
            loaded = true
        }
        return _state.value
    }

    fun saran(ctx: Context): Profile {
        val video = if (AppSettings.liftWorks(ctx)) TierSuggestions.video else emptySet()
        val rules = Rules(TierSuggestions.utama, TierSuggestions.latar + video).installed(ctx)
        return Profile(SARAN, ctx.getString(R.string.prof_default), saranDesc(ctx, video.isNotEmpty()), rules)
    }

    /**
     * What Default does, in [ctx]'s language. The view keeps the application context's text, which
     * can lag a language switch, so the page asks again with the activity's context.
     */
    fun saranDesc(ctx: Context, video: Boolean = AppSettings.liftWorks(ctx)): String =
        ctx.getString(if (video) R.string.prof_default_desc_video else R.string.prof_default_desc)

    /** All profiles, Default first. */
    fun all(ctx: Context): List<Profile> = listOf(saran(ctx)) + load(ctx).custom

    fun selected(ctx: Context): Profile = all(ctx).let { l -> l.firstOrNull { it.id == load(ctx).selected } ?: l.first() }

    /** Whether the rules in force differ from the selected profile's (apps no longer installed aside). */
    fun changed(ctx: Context, policy: PolicyState): Boolean =
        Rules.of(policy).installed(ctx) != selected(ctx).rules.installed(ctx)

    /** Selects [id] and puts its rules in force. */
    fun select(ctx: Context, id: String) {
        val p = all(ctx).firstOrNull { it.id == id } ?: return
        Policy.setRules(ctx, p.rules)
        save(ctx) { it.copy(selected = id) }
    }

    /** No room for another profile. */
    fun full(ctx: Context) = load(ctx).custom.size >= MAX - 1

    /** The rules in force as a new profile, selected; null when there are [MAX] already. */
    fun saveNew(ctx: Context, name: String, desc: String, policy: PolicyState): String? {
        if (full(ctx)) return null
        val id = "p" + System.currentTimeMillis()
        save(ctx) { it.copy(custom = it.custom + Profile(id, name.trim(), desc.trim(), Rules.of(policy)), selected = id) }
        return id
    }

    /** The rules in force into the selected profile (not Default). */
    fun replace(ctx: Context, policy: PolicyState) = save(ctx) { s ->
        s.copy(custom = s.custom.map { if (it.id == s.selected) it.copy(rules = Rules.of(policy)) else it })
    }

    fun rename(ctx: Context, id: String, name: String, desc: String) = save(ctx) { s ->
        s.copy(custom = s.custom.map { if (it.id == id) it.copy(name = name.trim(), desc = desc.trim()) else it })
    }

    /** Deletes a profile; if it was selected, Default is (the rules in force stay). */
    fun delete(ctx: Context, id: String) = save(ctx) { s ->
        s.copy(custom = s.custom.filter { it.id != id }, selected = if (s.selected == id) SARAN else s.selected)
    }

    /** A free name: "Profile 2", "Profile 3"... */
    fun nextName(ctx: Context): String {
        val names = all(ctx).map { it.name }.toSet()
        return (2..99).map { ctx.getString(R.string.prof_numbered, it) }.first { it !in names }
    }

    private fun save(ctx: Context, change: (ProfilesState) -> ProfilesState) {
        synchronized(this) {
            val s = change(load(ctx))
            _state.value = s
            val a = JSONArray()
            for (p in s.custom) {
                a.put(
                    JSONObject().put("id", p.id).put("nama", p.name).put("ket", p.desc)
                        .put("utama", JSONArray(p.rules.utama.sorted())).put("latar", JSONArray(p.rules.latar.sorted()))
                        .put("blokir", JSONArray(p.rules.blocked.sorted())),
                )
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(LIST, a.toString()).putString(SELECTED, s.selected).apply()
        }
    }
}
