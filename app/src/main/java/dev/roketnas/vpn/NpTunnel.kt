package dev.roketnas.vpn

import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import dev.roketnas.AppSettings
import dev.roketnas.KeepAlive
import dev.roketnas.Pkgs
import dev.roketnas.Policy
import dev.roketnas.PolicyState
import dev.roketnas.Tier
import dev.roketnas.field.FieldLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uniffi.np_core.AppTraffic
import uniffi.np_core.NpEngine
import uniffi.np_core.Second
import uniffi.np_core.Snapshot
import uniffi.np_core.SocketProtector
import uniffi.np_core.UidResolver
import uniffi.np_core.idleSnapshot
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * The tunnel, run by the Rust engine (rust/np-core on tunnel-core): one native thread owns the
 * TUN fd and carries TCP, UDP and ping over its own sockets. This class never sees a packet: a
 * bridge thread brings back a [Snapshot] every [POLL_MS] and notices when the loop has ended by
 * itself, so the service can close the VPN instead of leaving the phone without internet. It
 * also hands the engine's seconds to the field log ([FieldLog], M2.5), and each turn lifts the app
 * on screen one tier ([OnScreen], [Policy.lifted]; M6).
 */
class NpTunnel(private val vpn: VpnService, private val onDied: () -> Unit) {
    companion object {
        private const val TAG = "NpTunnel"
        const val MTU = 1500
        private const val POLL_MS = 500L
        // With no Roketnas screen in front the per-app list (JNA, a few hundred objects) is
        // taken only as often as the notification shows it; the snapshot (STATUS, field log,
        // busy ping) still every turn.

        /** A Roketnas screen is resumed (MainActivity sets it): the indicators want fresh numbers. */
        @Volatile
        var watched = false
        /** How often the bridge writes the uid numbers to logcat (tag NpTunnel), for phone tests. */
        private const val LOG_EVERY_MS = 10_000L
        /**
         * How long an app keeps its lift after nothing is on screen: the moment between one app's
         * pause and the next one's resume, or a dialog of the system on top.
         */
        private const val KEEP_LIFT_MS = 2_000L

        private val _stats = MutableStateFlow(idleSnapshot())
        /** The running tunnel's numbers, for the screen; they stay at the last values after a stop. */
        val stats: StateFlow<Snapshot> = _stats

        private val _apps = MutableStateFlow<List<AppTraffic>>(emptyList())
        /** Traffic per app (uid; -1 = not identified), the most first; kept after a stop. */
        val apps: StateFlow<List<AppTraffic>> = _apps

        private val _rates = MutableStateFlow<Map<Int, Long>>(emptyMap())
        /** Bytes/s per uid, both ways, smoothed over about a second; empty after a stop. */
        val rates: StateFlow<Map<Int, Long>> = _rates

        /**
         * Apps held back now that still move at least 1 kbit/s, the fastest first: an app the
         * scheduler only met for a keep-alive while it limited is not what the user waits for.
         */
        fun heldNow(): List<Pair<AppTraffic, Long>> = _apps.value.filter { it.held }
            .map { it to (_rates.value[it.uid] ?: 0) }
            .filter { it.second * 8 >= 1000 }
            .sortedByDescending { it.second }

        private val _firstUids = MutableStateFlow<Set<Int>>(emptySet())
        /**
         * The uids the engine has as Utama now: set so, the app on screen lifted to Utama, or
         * boosted for now ([Boost]). What the screens show as going first; empty after a stop.
         */
        val firstUids: StateFlow<Set<Int>> = _firstUids

        private val _raisedUids = MutableStateFlow<Set<Int>>(emptySet())
        /** Of [firstUids], the ones Utama only for now (lifted on screen, boosted): shown with an arrow. */
        val raisedUids: StateFlow<Set<Int>> = _raisedUids

        private val _lifted = MutableStateFlow<Pair<String, Tier>?>(null)
        /** The app on screen and the tier it rose to, while it rises; null after a stop. */
        val lifted: StateFlow<Pair<String, Tier>?> = _lifted
    }

    private val engine = NpEngine()
    private val onScreen = OnScreen(vpn)
    private val field = FieldLog(vpn, onScreen)

    /** The app counted as on screen (kept [KEEP_LIFT_MS] after it leaves), "" if none. Bridge thread. */
    @Volatile
    private var shown = ""
    private var shownUntil = 0L

    /** Flows opened as of the last [followScreen]: more since then = look at the screen now. */
    private var flowsSeen = 0uL

    /** The policy the engine has now, lift included; under [lock]. */
    private var sent: PolicyState? = null
    private var sentTcp: Boolean? = null
    private var sentBoost: Set<Int>? = null
    private val bridge = Thread(::bridgeLoop, "np-bridge").apply { isDaemon = true }

    @Volatile
    private var running = false

    /** Set under [lock] before the engine is freed; calls from other threads check it. */
    private var closed = false
    private val lock = Any()

    private inline fun withEngine(block: (NpEngine) -> Unit) = synchronized(lock) {
        if (!closed) block(engine)
    }

    private val protector = object : SocketProtector {
        override fun protect(fd: Int): Boolean = vpn.protect(fd)
    }

    /**
     * Called by the engine thread for every new flow. Only an active VpnService may ask, and an
     * exception here would abort the engine: anything that goes wrong is "unknown" (-1).
     */
    private val resolver = object : UidResolver, UidBridge.Target {
        private val cm = vpn.getSystemService(ConnectivityManager::class.java)

        override fun ownerUid(proto: UByte, localIp: ByteArray, localPort: UShort, remoteIp: ByteArray, remotePort: UShort): Int =
            ownerUid(proto.toInt(), localIp, localPort.toInt(), remoteIp, remotePort.toInt())

        override fun ownerUid(proto: Int, localIp: ByteArray, localPort: Int, remoteIp: ByteArray, remotePort: Int): Int =
            try {
                cm.getConnectionOwnerUid(
                    proto,
                    InetSocketAddress(InetAddress.getByAddress(localIp), localPort),
                    InetSocketAddress(InetAddress.getByAddress(remoteIp), remotePort),
                )
            } catch (_: Throwable) {
                -1
            }
    }

    /**
     * Gives the engine the policy as it is now (blocked apps, strict, tiers with the app on screen
     * lifted); at once while running, and only if it changed.
     */
    fun applyPolicy() = withEngine {
        val saved = Policy.load(vpn)
        val pkg = shown.takeIf { it.isNotEmpty() && it != vpn.packageName && AppSettings.liftOnScreen.value }
        val p = Policy.lifted(saved, pkg)
        _lifted.value = pkg?.let { Policy.liftOf(saved, it) }?.let { pkg to it }
        val tcp = AppSettings.tcpForLatar.value
        // Apps going first for now (asked in a notification): Utama wins over Latar in the engine.
        val boost = Boost.uids.value
        if (p == sent && tcp == sentTcp && boost == sentBoost) return@withEngine
        sent = p
        sentTcp = tcp
        sentBoost = boost
        val uids = Policy.uids(vpn, p.blocked)
        val utama = (Policy.uids(vpn, p.utama) + boost).distinct()
        val liftedUid = _lifted.value?.takeIf { (_, t) -> t == Tier.UTAMA }?.let { (k, _) -> Pkgs.uid(vpn, k) }
        _firstUids.value = utama.toSet()
        _raisedUids.value = boost + listOfNotNull(liftedUid)
        val latar = Policy.uids(vpn, p.latar)
        it.setPolicy(uids, p.strict, utama, latar, tcp)
        Log.i(TAG, "policy: ${uids.size} apps blocked, strict ${p.strict}, utama $utama, latar $latar, tcp for latar $tcp, " +
            "lifted ${_lifted.value?.let { (k, t) -> "$k to $t" } ?: "none"}, boosted $boost")
    }

    /** Follows the app on screen; the engine's tiers change when the lifted app does. Bridge thread. */
    private fun followScreen() {
        val now = System.currentTimeMillis()
        val flows = _stats.value.flowsTotal
        val pkg = onScreen.poll(now = flows != flowsSeen)
        flowsSeen = flows
        when {
            pkg.isNotEmpty() -> { shown = pkg; shownUntil = now + KEEP_LIFT_MS }
            now >= shownUntil -> shown = ""
        }
        applyPolicy()
    }

    /** Hands the TUN over to the engine (it closes it when it stops) and starts. */
    fun start(tun: ParcelFileDescriptor, ipv6Upstream: Boolean) {
        LastSeen.load(vpn)
        Usage.load(vpn)
        engine.setIpv6Upstream(ipv6Upstream)
        // Before Android 10 there is no getConnectionOwnerUid: the engine reads /proc/net.
        engine.setProcNet(Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
        AppSettings.load(vpn)
        shown = onScreen.poll(now = true)
        shownUntil = System.currentTimeMillis() + KEEP_LIFT_MS
        applyPolicy()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) UidBridge.install(resolver)
        try {
            engine.start(tun.detachFd(), protector, resolver)
        } catch (e: Throwable) {
            synchronized(lock) { closed = true }
            engine.close()
            throw e
        }
        running = true
        Policy.onChange = ::applyPolicy
        Boost.onChange = ::applyPolicy
        field.event("mulai", if (ipv6Upstream) "ipv6" else "")
        bridge.start()
    }

    fun setIpv6Upstream(has: Boolean) = withEngine { it.setIpv6Upstream(has) }

    /** Resets every open connection, so apps reconnect over the new network at once. */
    fun cutAll() = withEngine {
        it.cutAll()
        field.event("ganti_jaringan")
    }

    /** Stops the engine (which closes the TUN), keeps its last numbers and frees it. */
    fun shutdown() {
        running = false
        Policy.onChange = null
        Boost.onChange = null
        bridge.interrupt()
        try { bridge.join(1000) } catch (_: InterruptedException) { }
        // After the bridge's last turn, which would hand this tunnel back to it.
        BusyPing.stopped(this)
        Story.stopped(vpn)
        Boost.stopped(vpn)
        synchronized(lock) {
            if (closed) return
            engine.stop()
            _stats.value = engine.snapshot()
            _apps.value = engine.apps()
            followRates(_apps.value) // the last half second counts too
            field.write(engine.takeSeconds())
            field.event("berhenti", "detik_hilang=${engine.secondsDropped()}")
            field.close()
            closed = true
            logUids(_stats.value)
        }
        _lifted.value = null
        _firstUids.value = emptySet()
        _raisedUids.value = emptySet()
        _rates.value = emptyMap()
        LastSeen.save(vpn)
        Usage.save(vpn)
        engine.close()
    }

    private fun logUids(s: Snapshot) {
        val asked = s.uidKnown + s.uidUnknown
        if (asked == 0uL) return
        Log.i(TAG, "uid: ${s.uidKnown}/$asked flows known (${s.uidKnown.toDouble() * 100 / asked.toDouble()}%), " +
            "unknown UDP ${s.uidUnknownUdp}, avg ${s.uidUsTotal / asked} us, max ${s.uidUsMax} us, blocked ${s.flowsBlocked}; " +
            "link ${s.link} down ${s.rateDown * 8u / 1000u}/${s.capDown * 8u / 1000u}kbit (${s.confDown}%) " +
            "up ${s.rateUp * 8u / 1000u}/${s.capUp * 8u / 1000u}kbit (${s.confUp}%) queue ${s.queueMs}ms base ${s.baseRttMs}ms; " +
            "apps " + _apps.value.joinToString { "${it.uid}:${it.flowsTotal}f/${(it.bytesDown + it.bytesUp) shr 10}K" })
    }

    private var lastBytes = emptyMap<Int, ULong>()
    private var lastAt = 0L
    private var lastFlows = emptyMap<Int, ULong>()
    private var lastDown = emptyMap<Int, ULong>()
    private var lastUp = emptyMap<Int, ULong>()

    /** Each app's rate from its bytes since the last turn (bridge thread). */
    private fun followRates(apps: List<AppTraffic>) {
        val now = System.currentTimeMillis()
        val bytes = apps.associate { it.uid to it.bytesDown + it.bytesUp }
        val flows = apps.associate { it.uid to it.flowsTotal }
        LastSeen.saw(vpn, flows.filter { (uid, n) -> uid >= 0 && n > (lastFlows[uid] ?: 0uL) }.keys, now)
        lastFlows = flows
        // This run's counters started at 0: what moved since the last turn adds to the totals.
        val moved = apps.mapNotNull { a ->
            val d = a.bytesDown - minOf(a.bytesDown, lastDown[a.uid] ?: 0uL)
            val u = a.bytesUp - minOf(a.bytesUp, lastUp[a.uid] ?: 0uL)
            if (d == 0uL && u == 0uL) null else a.uid to (d.toLong() to u.toLong())
        }.toMap()
        Usage.add(vpn, moved, now)
        Story.follow(vpn, apps, moved, _stats.value.busyPingMs.toLong(), now)
        if (running) Boost.follow(vpn, apps, moved, now)
        lastDown = apps.associate { it.uid to it.bytesDown }
        lastUp = apps.associate { it.uid to it.bytesUp }
        val dt = now - lastAt
        if (lastAt > 0 && dt > 0) {
            val old = _rates.value
            _rates.value = bytes.mapValues { (uid, b) ->
                val before = lastBytes[uid] ?: b
                val now = (if (b >= before) b - before else 0uL).toLong() * 1000 / dt
                (now + (old[uid] ?: now)) / 2
            }
        }
        lastBytes = bytes
        lastAt = now
    }

    private fun bridgeLoop() {
        var lastLog = 0L
        var turn = 0L
        while (running) {
            try {
                Thread.sleep(POLL_MS)
                followScreen()
                var died = false
                var seconds = emptyList<Second>()
                turn++
                // Unwatched, the per-app list follows as often as the notification shows it, but
                // every 2 s while the scheduler holds apps back (Boost times how long they wait).
                val s0 = _stats.value
                val every = if (s0.targetDown > 0uL || s0.targetUp > 0uL) 4L else dev.roketnas.AppSettings.noticeEvery.value * 2L
                val apps = watched || turn % every.coerceAtLeast(1L) == 0L
                withEngine {
                    _stats.value = it.snapshot()
                    if (apps) _apps.value = it.apps()
                    seconds = it.takeSeconds()
                    died = !it.isRunning()
                }
                field.write(seconds)
                if (apps) followRates(_apps.value)
                BusyPing.follow(this, _stats.value)
                KeepAlive.up(vpn)
                val now = System.currentTimeMillis()
                if (now - lastLog >= LOG_EVERY_MS) {
                    lastLog = now
                    logUids(_stats.value)
                }
                if (died && running) {
                    Log.e(TAG, "the engine stopped by itself")
                    running = false
                    onDied()
                }
            } catch (_: InterruptedException) {
                return
            } catch (e: Exception) {
                Log.e(TAG, "bridge turn failed", e)
            }
        }
    }
}
