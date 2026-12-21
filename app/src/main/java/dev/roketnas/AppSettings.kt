package dev.roketnas

import android.content.Context
import dev.roketnas.vpn.OnScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App settings that are not about apps (those are in [Policy]). */
object AppSettings {
    private const val PREFS = "pengaturan"
    private const val PAUSE_ON_CALL = "jeda_saat_panggilan"
    private const val WANT_ON = "ingin_menyala"
    private const val SUGGESTED = "saran_diterapkan"
    private const val LIFT_ON_SCREEN = "naikkan_yang_dibuka"
    private const val ASK_BOOST = "tanya_dahulukan"
    private const val NOTICE_PING = "notif_ping"
    private const val NOTICE_ICONS = "notif_ikon"
    private const val NOTICE_EVERY = "notif_tiap_detik"
    private const val CARD_ACTIVE = "kotak_hanya_aktif"
    private const val FORCE_METERED = "anggap_berkuota"
    private const val TCP_FOR_LATAR = "latar_tanpa_quic"

    /** The choices for [noticeEvery] (seconds). */
    val NOTICE_EVERY_CHOICES = listOf(2, 5, 10, 30)

    private val _noticePing = MutableStateFlow(true)
    /** The notification's title carries the busy ping. */
    val noticePing: StateFlow<Boolean> = _noticePing
    private val _noticeIcons = MutableStateFlow(true)
    /** The notification shows the stacked app icons. */
    val noticeIcons: StateFlow<Boolean> = _noticeIcons
    private val _noticeEvery = MutableStateFlow(5)
    /** How often the notification follows the engine (s). */
    val noticeEvery: StateFlow<Int> = _noticeEvery
    private val _cardActive = MutableStateFlow(false)
    /**
     * The home screen's priority box counts (and shows) only the apps moving something now,
     * instead of every app in the tier.
     */
    val cardActive: StateFlow<Boolean> = _cardActive

    private val _forceMetered = MutableStateFlow(false)
    /**
     * The tunnel tells apps every network is metered, Wi-Fi too (off by default: then it is as
     * metered as the network under it). Apps and the system then hold back updates, backups
     * and high-quality video, and Android's Data Saver applies on Wi-Fi as well.
     */
    val forceMetered: StateFlow<Boolean> = _forceMetered

    private val _tcpForLatar = MutableStateFlow(true)
    /**
     * Yield (Latar) apps get no QUIC, so they use TCP, which the scheduler holds back well (on by
     * default). Over QUIC the engine can only drop their datagrams.
     */
    val tcpForLatar: StateFlow<Boolean> = _tcpForLatar

    private val _pauseOnCall = MutableStateFlow(false)
    /**
     * Close the tunnel while a phone call rings or goes on (off by default): calls over Wi-Fi
     * that use IPsec can fail through a VPN.
     */
    val pauseOnCall: StateFlow<Boolean> = _pauseOnCall
    private val _wantOn = MutableStateFlow(false)
    /**
     * The user turned Roketnas on and not off again: the [Watchdog] brings it back if the system
     * killed it. Cleared by the user's stop and when another VPN takes over.
     */
    val wantOn: StateFlow<Boolean> = _wantOn
    private val _liftOnScreen = MutableStateFlow(true)
    /**
     * The app on screen rises one tier (on by default; RISET §4 Usable no. 3): the video being
     * watched is what the user wants now. Needs Usage Access ([OnScreen.allowed]).
     */
    val liftOnScreen: StateFlow<Boolean> = _liftOnScreen
    private val _askBoost = MutableStateFlow(true)
    /** Ask, in a notification, whether an app held back for a while goes first for now ([Boost]). */
    val askBoost: StateFlow<Boolean> = _askBoost
    private var loaded = false

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _pauseOnCall.value = p.getBoolean(PAUSE_ON_CALL, false)
        _wantOn.value = p.getBoolean(WANT_ON, false)
        _liftOnScreen.value = p.getBoolean(LIFT_ON_SCREEN, true)
        _askBoost.value = p.getBoolean(ASK_BOOST, true)
        _noticePing.value = p.getBoolean(NOTICE_PING, true)
        _noticeIcons.value = p.getBoolean(NOTICE_ICONS, true)
        _noticeEvery.value = p.getInt(NOTICE_EVERY, 5).takeIf { it in NOTICE_EVERY_CHOICES } ?: 5
        _cardActive.value = p.getBoolean(CARD_ACTIVE, false)
        _forceMetered.value = p.getBoolean(FORCE_METERED, false)
        _tcpForLatar.value = p.getBoolean(TCP_FOR_LATAR, true)
        startedOnce = p.getBoolean(SUGGESTED, false)
        loaded = true
    }

    /** Saved, and handed to a running service at once. */
    fun setPauseOnCall(ctx: Context, on: Boolean) {
        load(ctx)
        _pauseOnCall.value = on
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PAUSE_ON_CALL, on).apply()
        if (PriorityVpnService.active.value) PriorityVpnService.settingsChanged(ctx)
    }

    /** Saved; the running engine takes it on its next turn (≤ 0,5 s). */
    fun setTcpForLatar(ctx: Context, on: Boolean) {
        load(ctx)
        _tcpForLatar.value = on
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(TCP_FOR_LATAR, on).apply()
    }

    /** Saved; a running tunnel is set up again with it (its connections reset). */
    fun setForceMetered(ctx: Context, on: Boolean) {
        load(ctx)
        _forceMetered.value = on
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(FORCE_METERED, on).apply()
        if (PriorityVpnService.active.value) PriorityVpnService.settingsChanged(ctx)
    }

    /** Read by the running tunnel on its next turn (≤ 0,5 s). */
    fun setLiftOnScreen(ctx: Context, on: Boolean) {
        load(ctx)
        _liftOnScreen.value = on
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(LIFT_ON_SCREEN, on).apply()
    }

    /** Read by the running tunnel at its next per-app read. */
    fun setAskBoost(ctx: Context, on: Boolean) {
        load(ctx)
        _askBoost.value = on
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ASK_BOOST, on).apply()
    }

    /** Notification settings: saved, and the running service shows the change at once. */
    fun setNotice(ctx: Context, ping: Boolean? = null, icons: Boolean? = null, every: Int? = null) {
        load(ctx)
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        ping?.let { _noticePing.value = it; e.putBoolean(NOTICE_PING, it) }
        icons?.let { _noticeIcons.value = it; e.putBoolean(NOTICE_ICONS, it) }
        every?.takeIf { it in NOTICE_EVERY_CHOICES }?.let { _noticeEvery.value = it; e.putInt(NOTICE_EVERY, it) }
        e.apply()
        if (PriorityVpnService.active.value) PriorityVpnService.settingsChanged(ctx)
    }

    fun setCardActive(ctx: Context, on: Boolean) {
        load(ctx)
        _cardActive.value = on
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(CARD_ACTIVE, on).apply()
    }

    /** Whether the app on screen can rise now: the option on, and Usage Access given. */
    fun liftWorks(ctx: Context): Boolean {
        load(ctx)
        return _liftOnScreen.value && OnScreen.allowed(ctx)
    }

    /**
     * The first time Prioritas Komunikasi is turned on, the suggested tiers are applied ([Policy.applySuggestions]):
     * a new user gets them without setting anything. Once only, so a user's later changes stay.
     */
    fun takeFirstStart(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getBoolean(SUGGESTED, false)) return false
        p.edit().putBoolean(SUGGESTED, true).apply()
        startedOnce = true
        return true
    }

    /** Prioritas Komunikasi was turned on at least once (the keep-alive steps are shown from then). */
    fun startedOnce(ctx: Context): Boolean {
        load(ctx)
        return startedOnce
    }

    @Volatile
    private var startedOnce = false

    fun setWantOn(ctx: Context, on: Boolean) {
        load(ctx)
        if (_wantOn.value == on) return
        _wantOn.value = on
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(WANT_ON, on).commit()
        if (on) Watchdog.schedule(ctx) else Watchdog.cancel(ctx)
    }
}
