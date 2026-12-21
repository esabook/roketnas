package dev.roketnas

import android.content.Context
import java.util.Locale

/**
 * Numbers and shared words in the screen's language (res/values, values-in). Plain functions
 * with a Context: the notification and the tile use them too.
 */

/** The locale the resources are in, for decimals (1.2 or 1,2). */
internal fun locale(ctx: Context): Locale = ctx.resources.configuration.locales[0]

/** "120 ms", "1.2 s" / "1,2 dtk". */
internal fun ms(ctx: Context, v: Int): String =
    if (v < 1000) "$v ms" else ctx.getString(R.string.c_seconds, "%.1f".format(locale(ctx), v / 1000.0))

/** "Just now", "5 min ago", "3 h ago", "2 d ago". */
internal fun ago(ctx: Context, at: Long, now: Long = System.currentTimeMillis()): String {
    val s = (now - at).coerceAtLeast(0) / 1000
    return when {
        s < 60 -> ctx.getString(R.string.c_just_now)
        s < 3600 -> ctx.getString(R.string.c_minutes_ago, (s / 60).toInt())
        s < 86_400 -> ctx.getString(R.string.c_hours_ago, (s / 3600).toInt())
        else -> ctx.getString(R.string.c_days_ago, (s / 86_400).toInt())
    }
}

/** A priority level's name; null = blocked. */
internal fun tierName(ctx: Context, t: Tier?): String = ctx.getString(
    when (t) {
        Tier.UTAMA -> R.string.c_tier_first
        Tier.BIASA -> R.string.c_tier_normal
        Tier.LATAR -> R.string.c_tier_yield
        null -> R.string.c_tier_blocked
    },
)

/** What a priority level does; null = blocked. */
internal fun tierMeaning(ctx: Context, t: Tier?): String = ctx.getString(
    when (t) {
        Tier.UTAMA -> R.string.c_tier_first_meaning
        Tier.BIASA -> R.string.c_tier_normal_meaning
        Tier.LATAR -> R.string.c_tier_yield_meaning
        null -> R.string.c_tier_blocked_meaning
    },
)

/** A capacity and how sure: sure once the link was seen full, else only "at least". */
internal fun capacity(ctx: Context, bytesPerSecond: ULong, confidence: UByte): String = when {
    bytesPerSecond == 0uL -> ctx.getString(R.string.c_unknown_yet)
    confidence == 0.toUByte() -> ctx.getString(R.string.c_at_least, kbit(bytesPerSecond))
    else -> ctx.getString(R.string.c_sure, kbit(bytesPerSecond), confidence.toInt())
}
