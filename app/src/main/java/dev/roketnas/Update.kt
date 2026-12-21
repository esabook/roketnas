package dev.roketnas

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates from the repository's GitHub releases: the latest release's tag against this
 * version, and the .apk attached to it. The APK is downloaded by the browser (no install
 * permission here); Android then offers to install it from the download.
 */
object Update {
    const val REPO = "esabook/roketnas"
    const val RELEASES = "https://github.com/$REPO/releases"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object Current : State
        /** A newer release: its version, and where its APK is (the release page when it has none). */
        data class Available(val version: String, val url: String) : State
        data class Failed(val why: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Asks GitHub once per process unless [force]: the About page opens often, releases are rare. */
    suspend fun check(ctx: Context, force: Boolean = false) {
        val now = _state.value
        if (!force && (now is State.Checking || now is State.Current || now is State.Available)) return
        _state.value = State.Checking
        _state.value = withContext(Dispatchers.IO) { runCatching { latest(ctx) }.getOrElse { State.Failed("Tidak tersambung ke GitHub") } }
    }

    private fun latest(ctx: Context): State {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            when (conn.responseCode) {
                404 -> return State.Current // no release yet
                200 -> Unit
                else -> return State.Failed("GitHub menjawab ${conn.responseCode}")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.getString("tag_name")
            val mine = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
            if (!newer(tag, mine)) return State.Current
            val assets = json.optJSONArray("assets")
            val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") }?.getString("browser_download_url")
            return State.Available(tag.removePrefix("v"), apk ?: json.optString("html_url", RELEASES))
        } finally {
            conn.disconnect()
        }
    }

    /** "v0.2.0" newer than "0.1.0", number by number; anything after a '-' is ignored. */
    internal fun newer(tag: String, mine: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(tag)
        val b = parts(mine)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
