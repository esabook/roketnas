package dev.roketnas

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

/** Where Roketnas points outside itself: the source, releases, contact and donations. */
internal object Links {
    const val SOURCE = "https://github.com/${Update.REPO}"
    const val ENGINE = "https://github.com/esabook/tunnel-core"
    const val DONATE = "http://lynk.id/digitrait/s/99kmjgq32k0o"
    private const val TELEGRAM = "https://t.me/egitsptr"

    /** The test results in the README of the screen's language. */
    fun results(ctx: Context) =
        if (Lang.current(ctx) == "id") "$SOURCE/blob/main/README.id.md#hasil-uji-dengan-dan-tanpa-roketnas"
        else "$SOURCE/blob/main/README.md#results-with-and-without-roketnas"

    /** Google's own guide to "Allow restricted settings", in the screen's language. */
    fun restrictedSettings(ctx: Context) =
        "https://support.google.com/android/answer/12623953?hl=" + if (Lang.current(ctx) == "id") "id" else "en"

    /** A Telegram chat with a greeting already typed. */
    fun telegram(ctx: Context): String =
        "$TELEGRAM?text=" + URLEncoder.encode(ctx.getString(R.string.l_telegram_hello), "UTF-8").replace("+", "%20")

    /** Opens [url] in the browser (or the app that handles it); nothing when none can. */
    fun open(ctx: Context, url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** The share sheet with the releases page, to pass Roketnas on. */
    fun shareReleases(ctx: Context) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.l_share_text, Update.RELEASES))
        runCatching { ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
