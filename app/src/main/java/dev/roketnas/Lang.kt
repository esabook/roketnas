package dev.roketnas

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * The app's language: English or Indonesian, following the system until the user picks one
 * (an Indonesian system gets Indonesian, any other English). Android 13+ keeps the choice
 * itself (per-app language, also in the system's settings); before that it is kept here and
 * applied to each activity and service ([wrap]).
 */
object Lang {
    private const val PREFS = "bahasa"
    private const val TAG = "tag"

    /** "en" or "id": the language the screens show now. */
    fun current(ctx: Context): String =
        if (ctx.resources.configuration.locales[0].language in setOf("in", "id")) "id" else "en"

    /** Shows the app in [tag] ("en" or "id") from now on. */
    fun set(activity: Activity, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            // The system restarts the activities in the new language.
            activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TAG, tag).commit()
            activity.recreate()
        }
    }

    /** Before Android 13: [base] in the language picked here, if any. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TAG, null) ?: return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(Locale.forLanguageTag(tag)))
        return base.createConfigurationContext(config)
    }
}
