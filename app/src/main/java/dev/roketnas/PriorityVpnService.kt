package dev.roketnas

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.roketnas.vpn.CallWatcher
import dev.roketnas.vpn.NpTunnel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.net.Inet6Address

/**
 * The local VPN. Every app's IPv4 and IPv6 traffic, except this app's own, goes through the
 * Rust engine ([NpTunnel]) and out over its own sockets.
 *
 * Fail-open: when anything goes wrong (the engine fails to start or stops by itself) the VPN
 * closes, so the phone falls back to its normal connection instead of losing the internet. The
 * notification always has a STOP button for the same reason.
 *
 * When the network under the tunnel changes (Wi-Fi to mobile and back), every connection is
 * reset: TCP apps get an RST and reconnect over the new network at once, instead of waiting
 * minutes for a timeout on sockets bound to a network that is gone.
 *
 * With [AppSettings.pauseOnCall] the tunnel closes while a phone call rings or goes on and comes
 * back after it; the service (and its notification) stays meanwhile.
 */
class PriorityVpnService : VpnService() {

    // Before Android 13 the notification follows the language picked in Settings (Lang).
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(Lang.wrap(newBase))

    companion object {
        private const val TAG = "PriorityVpn"
        private const val ACTION_START = "dev.roketnas.START"
        internal const val ACTION_STOP = "dev.roketnas.STOP"
        internal const val ACTION_PAUSE = "dev.roketnas.PAUSE"
        internal const val ACTION_RESUME = "dev.roketnas.RESUME"
        private const val ACTION_SETTINGS = "dev.roketnas.internal.SETTINGS"
        private const val NOTIFICATION_ID = Notice.ID

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        private val _lastError = MutableStateFlow<String?>(null)
        /** Why the tunnel last closed by itself, for the screen; null after a clean start. */
        val lastError: StateFlow<String?> = _lastError

        private val _active = MutableStateFlow(false)
        /** The service is on: the tunnel runs, or waits for a call to end. */
        val active: StateFlow<Boolean> = _active

        private val _pausedForCall = MutableStateFlow(false)
        /** The tunnel is closed for a phone call ([AppSettings.pauseOnCall]). */
        val pausedForCall: StateFlow<Boolean> = _pausedForCall

        private val _paused = MutableStateFlow(false)
        /** Paused from the notification (Jeda): the tunnel is closed until Lanjutkan. */
        val paused: StateFlow<Boolean> = _paused

        private val _callWatch = MutableStateFlow(false)
        /** Calls are being followed (the option is on and the call state can be read). */
        val callWatch: StateFlow<Boolean> = _callWatch

        /** Call after VpnService.prepare() has been granted. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, PriorityVpnService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, PriorityVpnService::class.java).setAction(ACTION_STOP))
        }

        /** Jeda (true) or Lanjutkan (false), as the notification's button. */
        fun pause(context: Context, on: Boolean) {
            context.startService(Intent(context, PriorityVpnService::class.java).setAction(if (on) ACTION_PAUSE else ACTION_RESUME))
        }

        /** The running service picks up changed [AppSettings]. */
        fun settingsChanged(context: Context) {
            context.startService(Intent(context, PriorityVpnService::class.java).setAction(ACTION_SETTINGS))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var tunnel: NpTunnel? = null
    private var network: Network? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var calls: CallWatcher? = null
    private var notice: Notice? = null
    /** What the running tunnel tells apps about metering ([AppSettings.forceMetered]). */
    private var tunnelMetered = false
    private val refresh = object : Runnable {
        override fun run() {
            if (!_active.value) return
            notice?.build(noticeState())?.let { notice?.post(it) }
            main.postDelayed(this, AppSettings.noticeEvery.value * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            // startForegroundService needs startForeground soon, even if starting fails. During
            // a call the tunnel stays closed: it comes back when the call ends.
            // null: restarted by the system (always-on VPN), bring the tunnel back.
            ACTION_START, null -> {
                // Restarted by the system after it killed us: tell, once a day.
                if (intent == null && KeepAlive.noticeKill(this, "restarted by the system")) KeepAlive.notifyKilled(this)
                _paused.value = false
                goForeground()
                _active.value = true
                if (!_pausedForCall.value && !startTunnel()) {
                    exit()
                } else {
                    AppSettings.setWantOn(this, true)
                    followCalls()
                }
            }
            ACTION_STOP -> { AppSettings.setWantOn(this, false); exit() }
            ACTION_PAUSE -> if (_active.value && !_paused.value) {
                Log.i(TAG, "paused from the notification")
                _paused.value = true
                stopTunnel()
                goForeground()
            }
            ACTION_RESUME -> if (_active.value && _paused.value) {
                Log.i(TAG, "resumed from the notification")
                _paused.value = false
                goForeground()
                if (!_pausedForCall.value && !startTunnel()) exit()
            }
            ACTION_SETTINGS -> if (_active.value) {
                followCalls()
                // Metering is fixed when the tunnel is set up: set it up again.
                if (tunnel != null && tunnelMetered != AppSettings.forceMetered.value) {
                    Log.i(TAG, "metered: ${AppSettings.forceMetered.value}, tunnel set up again")
                    if (!startTunnel()) exit()
                }
                notice?.build(noticeState(), force = true)?.let { notice?.post(it) }
                main.removeCallbacks(refresh)
                main.postDelayed(refresh, AppSettings.noticeEvery.value * 1000L)
            }
        }
        return START_NOT_STICKY
    }

    private fun startTunnel(): Boolean {
        stopTunnel()
        AppSettings.load(this)
        val metered = AppSettings.forceMetered.value
        val ipv6 = underlyingHasIpv6()
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(NpTunnel.MTU)
            .setBlocking(true)
            .addAddress("10.111.222.1", 32)
            .addRoute("0.0.0.0", 0)
            .addDisallowedApplication(packageName)
            // false: as metered as the network under it; true: metered whatever it is.
            .setMetered(metered)
        // IPv6 always comes in, so it cannot bypass the tunnel; without IPv6 under the tunnel the
        // engine drops it and answers AAAA lookups empty, which needs a DNS server over IPv4.
        val dns = underlyingDns().filter { ipv6 || it is Inet4Address }
        if (dns.isNotEmpty() || ipv6) {
            dns.forEach { builder.addDnsServer(it) }
            builder.addAddress("fd00:111:222::1", 128).addRoute("::", 0)
        }
        val fd = try {
            builder.establish()
        } catch (e: Exception) {
            Log.e(TAG, "establish failed", e)
            null
        } ?: run {
            _lastError.value = getString(R.string.svc_no_permission)
            return false
        }
        tunnel = try {
            NpTunnel(this) { main.post { died() } }.also { it.start(fd, ipv6) }
        } catch (e: Throwable) { // also the native library failing to load
            Log.e(TAG, "engine failed to start", e)
            runCatching { fd.close() }
            _lastError.value = getString(R.string.svc_start_failed, e.message ?: e.javaClass.simpleName)
            return false
        }
        Log.i(TAG, "tunnel up, network IPv6: $ipv6")
        _lastError.value = null
        tunnelMetered = metered
        _running.value = true
        KeepAlive.up(this)
        watchNetwork()
        return true
    }

    private fun died() {
        if (tunnel == null) return
        _lastError.value = getString(R.string.svc_engine_stopped)
        exit()
    }

    private fun stopTunnel() {
        unwatchNetwork()
        tunnel?.shutdown()
        tunnel = null
        _running.value = false
    }

    private fun exit() {
        KeepAlive.down(this)
        calls?.stop()
        calls = null
        _callWatch.value = false
        _pausedForCall.value = false
        _paused.value = false
        _active.value = false
        main.removeCallbacks(refresh)
        stopTunnel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Another VPN took over, or the user turned it off in the system's settings. */
    override fun onRevoke() {
        AppSettings.setWantOn(this, false)
        exit()
    }

    override fun onDestroy() {
        calls?.stop()
        main.removeCallbacks(refresh)
        _active.value = false
        _pausedForCall.value = false
        _paused.value = false
        _callWatch.value = false
        stopTunnel()
        super.onDestroy()
    }

    // ---- phone calls ----

    /** Follows calls while the option is on; turned off during a pause, the tunnel comes back. */
    private fun followCalls() {
        AppSettings.load(this)
        if (AppSettings.pauseOnCall.value) {
            if (calls == null) {
                val w = CallWatcher(this) { inCall -> main.post { onCall(inCall) } }
                _callWatch.value = w.start()
                calls = w.takeIf { _callWatch.value }
            }
        } else {
            calls?.stop()
            calls = null
            _callWatch.value = false
            if (_pausedForCall.value) onCall(false)
        }
    }

    private fun onCall(inCall: Boolean) {
        if (!_active.value) return
        if (inCall && !_pausedForCall.value) {
            Log.i(TAG, "phone call: tunnel paused")
            _pausedForCall.value = true
            stopTunnel()
            goForeground()
        } else if (!inCall && _pausedForCall.value) {
            Log.i(TAG, "call ended: tunnel back")
            _pausedForCall.value = false
            goForeground()
            if (!_paused.value && !startTunnel()) exit()
        }
    }

    // ---- notification ----

    private fun noticeState() = when {
        _pausedForCall.value -> Notice.State.CALL
        _paused.value -> Notice.State.PAUSED
        else -> Notice.State.ON
    }

    /** Shows the notification as things are now, and keeps it following the engine. */
    private fun goForeground() {
        val n = (notice ?: Notice(this) { if (_active.value) notice?.build(noticeState())?.let { notice?.post(it) } }.also { notice = it }).build(noticeState(), force = true)!!
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, AppSettings.noticeEvery.value * 1000L)
    }

    // ---- the network under the tunnel ----

    private fun cm() = getSystemService(ConnectivityManager::class.java)

    private fun underlyingDns(): List<java.net.InetAddress> = try {
        cm()?.let { cm -> underlyingNetwork(cm)?.let { cm.getLinkProperties(it) } }?.dnsServers.orEmpty()
    } catch (e: Exception) {
        Log.w(TAG, "cannot read the network's DNS servers", e)
        emptyList()
    }

    private fun underlyingHasIpv6(): Boolean = try {
        cm()?.let { cm -> underlyingNetwork(cm)?.let { cm.getLinkProperties(it) } }?.let(::hasIpv6) ?: false
    } catch (e: Exception) {
        Log.w(TAG, "cannot read the network; treating it as IPv4 only", e)
        false
    }

    private fun hasIpv6(lp: LinkProperties): Boolean =
        lp.routes.any { it.isDefaultRoute && it.destination.address is Inet6Address } &&
            lp.linkAddresses.any {
                val a = it.address
                // a global address: not link-local, site-local, loopback or unique local (fc00::/7)
                a is Inet6Address && !a.isLinkLocalAddress && !a.isSiteLocalAddress && !a.isLoopbackAddress &&
                    (a.address[0].toInt() and 0xFE) != 0xFC
            }

    /**
     * This app is outside the tunnel, so its default network is the one underneath. Android 11
     * can throw a SecurityException ("Package android does not belong to <uid>") right after the
     * app was updated: not known then, as if there were none.
     */
    private fun underlyingNetwork(cm: ConnectivityManager): Network? = runCatching {
        cm.activeNetwork?.takeUnless {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != false
        }
    }.getOrNull()

    /**
     * Follows the network under the tunnel. This app is outside it, so `activeNetwork` is that
     * network; the default-network callback is no use here, as it reports the VPN itself. Any
     * physical network coming, going or changing re-reads it, and a different one (or none)
     * means the engine's sockets sit on a network that is gone: reset them all.
     */
    private fun watchNetwork() {
        unwatchNetwork()
        val cm = cm() ?: return
        network = underlyingNetwork(cm)
        fun check() = main.post {
            val t = tunnel ?: return@post
            val now = underlyingNetwork(cm)
            if (network != null && now != network) {
                Log.i(TAG, "network changed ($network -> $now): resetting connections")
                t.cutAll()
            }
            network = now
            t.setIpv6Upstream(underlyingHasIpv6())
        }
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { check() }
            override fun onLost(n: Network) { check() }
            override fun onCapabilitiesChanged(n: Network, nc: NetworkCapabilities) { check() }
            override fun onLinkPropertiesChanged(n: Network, lp: LinkProperties) { check() }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            cm.registerNetworkCallback(request, cb)
            networkCallback = cb
        } catch (e: Exception) {
            Log.w(TAG, "cannot watch the network", e)
        }
    }

    private fun unwatchNetwork() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching { cm()?.unregisterNetworkCallback(cb) }
    }
}
