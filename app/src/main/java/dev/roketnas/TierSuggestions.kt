package dev.roketnas

/**
 * Tiers suggested for well-known apps (M6 preset): talk and play in Utama, since a late packet
 * there is a broken call or a lost round; background transfers in Latar, since nobody waits for
 * them. Everything else stays Biasa. Only applied to apps still Biasa: never over a user's choice.
 */
object TierSuggestions {
    val utama = setOf(
        // calls and chat
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
        "com.facebook.orca", "jp.naver.line.android", "com.skype.raider", "com.discord",
        "us.zoom.videomeetings", "com.google.android.apps.tachyon", "com.google.android.apps.meetings",
        "com.microsoft.teams", "com.google.android.apps.messaging", "com.google.android.dialer",
        // games played online
        "com.mobile.legends", "com.tencent.ig", "com.dts.freefireth", "com.dts.freefiremax",
        "com.activision.callofduty.shooter", "com.miHoYo.GenshinImpact", "com.supercell.clashofclans",
        "com.supercell.clashroyale", "com.roblox.client", "com.levelinfinite.hotta.gp",
    )

    val latar = setOf(
        // app updates and downloads
        "com.android.vending", "com.android.providers.downloads",
        // photo and file backup
        "com.google.android.apps.photos", "com.google.android.apps.docs", "com.dropbox.android",
        "com.microsoft.skydrive", "com.miui.cloudbackup", "com.miui.cloudservice",
        "com.samsung.android.scloud", "com.coloros.cloud", "com.heytap.cloud",
    )

    /**
     * Video feeds (RISET §4 Usable no. 2): Latar for what they fetch while nobody watches,
     * suggested only when the app on screen rises a tier (then Biasa while watched).
     */
    val video = setOf(
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go",
        "com.google.android.youtube",
    )

    /** The suggested tier for a package, or null to leave it Biasa. */
    fun of(pkg: String): Tier? = when (pkg) {
        in utama -> Tier.UTAMA
        in latar, in video -> Tier.LATAR
        else -> null
    }
}
