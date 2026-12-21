package dev.roketnas

/**
 * Well-known apps by what they do, and the built-in profiles made of them (M6 preset). Default:
 * talk and play in Utama, since a late packet there is a broken call or a lost round; background
 * transfers in Latar, since nobody waits for them. Everything else stays Biasa. On first start
 * Default is only applied to apps still Biasa: never over a user's choice.
 */
object TierSuggestions {
    /** Calls and chat: a late packet is a broken word. */
    val chat = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thunderdog.challegram",
        "org.thoughtcrime.securesms", "com.facebook.orca", "jp.naver.line.android", "com.skype.raider",
        "com.discord", "com.viber.voip", "com.kakao.talk", "us.zoom.videomeetings",
        "com.google.android.apps.tachyon", "com.google.android.apps.meetings", "com.microsoft.teams",
        "com.google.android.apps.messaging", "com.google.android.dialer",
    )

    /** Games played online: a late packet is a lost round. */
    val games = setOf(
        "com.mobile.legends", "com.tencent.ig", "com.pubg.krmobile", "com.pubg.imobile",
        "com.dts.freefireth", "com.dts.freefiremax", "com.activision.callofduty.shooter", "com.garena.game.codm",
        "com.garena.game.kgid", "com.levelinfinite.sgameGlobal", "com.miHoYo.GenshinImpact",
        "com.HoYoverse.hkrpgoversea", "com.supercell.clashofclans", "com.supercell.clashroyale",
        "com.supercell.brawlstars", "com.roblox.client", "com.levelinfinite.hotta.gp", "jp.konami.pesam",
        "com.kitkagames.fallbuddies", "com.mojang.minecraftpe",
    )

    /** App stores, updates and download managers: big, and nobody watches them. */
    val downloads = setOf(
        "com.android.vending", "com.android.providers.downloads", "com.xiaomi.mipicks", "com.xiaomi.market",
        "com.sec.android.app.samsungapps", "com.huawei.appmarket", "com.heytap.market", "com.oppo.market",
        "com.bbk.appstore", "com.dv.adm", "idm.internet.download.manager", "com.utorrent.client",
        "com.bittorrent.client",
    )

    /** Photo and file backup. */
    val backup = setOf(
        "com.google.android.apps.photos", "com.google.android.apps.docs", "com.google.android.apps.subscriptions.red",
        "com.dropbox.android", "com.microsoft.skydrive", "mega.privacy.android.app", "com.dubox.drive",
        "com.miui.cloudbackup", "com.miui.cloudservice", "com.samsung.android.scloud", "com.coloros.cloud",
        "com.heytap.cloud",
    )

    /**
     * Video (RISET §4 Usable no. 2): feeds fetch ahead while nobody watches, streams buffer.
     * In Default only when the app on screen rises a tier (then Biasa while watched).
     */
    val video = setOf(
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go",
        "com.google.android.youtube", "com.netflix.mediaclient", "com.vidio.android", "com.kwai.bulldog",
        "video.like",
    )

    /** Social feeds: pictures and clips, chat too (so not in Default). */
    val social = setOf(
        "com.instagram.android", "com.facebook.katana", "com.twitter.android", "com.instagram.barcelona",
    )

    /** Default's Utama and Latar (video apart: see [video]). */
    val utama = chat + games
    val latar = downloads + backup

    /** Default's tier for a package, or null to leave it Biasa. */
    fun of(pkg: String): Tier? = when (pkg) {
        in utama -> Tier.UTAMA
        in latar, in video -> Tier.LATAR
        else -> null
    }

    /**
     * A built-in profile: [utama] and [latar] packages, [name] and [desc] string resources.
     * [videoWhenLifted]: [video] joins Latar only while the app on screen rises (Default).
     */
    class Preset(
        val id: String, val name: Int, val desc: Int, val utama: Set<String>, val latar: Set<String>,
        val videoWhenLifted: Boolean = false, val descVideo: Int = desc,
    )

    /** The built-in profiles, Default first; none can be changed. */
    val presets = listOf(
        Preset(
            Profiles.SARAN, R.string.prof_default, R.string.prof_default_desc, utama, latar,
            videoWhenLifted = true, descVideo = R.string.prof_default_desc_video,
        ),
        // Playing: the game (and its voice chat) before everything; chat waits a moment, feeds yield.
        Preset("game", R.string.prof_game, R.string.prof_game_desc, games + "com.discord", downloads + backup + video + social),
        // A call or a meeting: the call before everything, games and feeds yield.
        Preset("rapat", R.string.prof_calls, R.string.prof_calls_desc, chat, downloads + backup + video + social + games),
        // Waiting for an update or a download: stores and downloads go first with calls (a call
        // still must not break); video, feeds and backup yield.
        Preset("unduh", R.string.prof_downloads, R.string.prof_downloads_desc, downloads + chat, video + social + backup),
    )
}
