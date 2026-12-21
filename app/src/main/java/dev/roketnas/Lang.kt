package dev.roketnas

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * The app's language: English or Indonesian, following the system until the user picks one
 * (an Indonesian system gets Indonesian, any other English).
 *
 * Android's own mechanism applies the choice at startup only: Android 13+ keeps it as the app's
 * language (also in the system's settings), older systems get it from [wrap]. A switch inside the
 * app changes the resources in place and redraws ([generation]), without recreating the activity
 * (its black frame); Android is told when the app leaves the screen ([commit]).
 */
object Lang {
    private const val PREFS = "bahasa"
    private const val TAG = "tag"

    private val _generation = MutableStateFlow(0)
    /** Grows with each switch inside the app: the screens rebuild their text. */
    val generation: StateFlow<Int> = _generation

    /** Picked in the app and not yet handed to Android. */
    private var pending: String? = null

    /** "en" or "id": the language the screens show now. */
    fun current(ctx: Context): String =
        if (ctx.resources.configuration.locales[0].language in setOf("in", "id")) "id" else "en"

    /** Shows the app in [tag] ("en" or "id") from now on, at once. */
    fun set(activity: Activity, tag: String) {
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TAG, tag).apply()
        pending = tag
        dev.roketnas.ui.ScreenFade.over(activity) {
            apply(activity, tag)
            _generation.value++
        }
    }

    /** The activity left the screen: Android keeps the choice for the next start. */
    fun commit(activity: Activity) {
        val tag = pending ?: return
        pending = null
        if (Build.VERSION.SDK_INT >= 33) {
            // A configuration change (declared in the manifest): no new activity.
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        }
    }

    /**
     * After a configuration change (the system's language, dark mode): Android set the resources
     * back to its own language; the app's pick, if Android does not know it yet, goes on top again.
     * True if the text changed.
     */
    fun reapply(activity: Activity): Boolean {
        val tag = pending ?: if (Build.VERSION.SDK_INT < 33) saved(activity) else null
        if (tag == null || current(activity) == tag) return false
        apply(activity, tag)
        _generation.value++
        return true
    }

    /** Whether [reapply] would change the text (the system's language changed under the app's pick). */
    fun wouldChange(activity: Activity): Boolean {
        val tag = pending ?: if (Build.VERSION.SDK_INT < 33) saved(activity) else null
        return tag != null && current(activity) != tag
    }

    /** Before Android 13, at startup: [base] in the language picked here, if any. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = saved(base) ?: return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(Locale.forLanguageTag(tag)))
        return base.createConfigurationContext(config)
    }

    private fun saved(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TAG, null)

    /** The activity's resources and the application's (the notification, the names) in [tag]. */
    @Suppress("DEPRECATION") // updateConfiguration: the in-place switch; Android's way recreates
    private fun apply(activity: Activity, tag: String) {
        val locales = LocaleList(Locale.forLanguageTag(tag))
        for (r in listOf(activity.resources, activity.applicationContext.resources)) {
            val c = Configuration(r.configuration)
            c.setLocales(locales)
            r.updateConfiguration(c, r.displayMetrics)
        }
    }
}
