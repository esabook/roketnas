package dev.networkpriority.vpn

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uniffi.np_core.NpEngine
import uniffi.np_core.Snapshot
import uniffi.np_core.SocketProtector

/**
 * The tunnel, run by the Rust engine (rust/np-core on tunnel-core): one native thread owns the
 * TUN fd and carries TCP, UDP and ping over its own sockets. This class never sees a packet: a
 * bridge thread brings back a [Snapshot] every [POLL_MS] and notices when the loop has ended by
 * itself, so the service can close the VPN instead of leaving the phone without internet.
 */
class NpTunnel(private val vpn: VpnService, private val onDied: () -> Unit) {
    companion object {
        private const val TAG = "NpTunnel"
        const val MTU = 1500
        private const val POLL_MS = 500L

        private val _stats = MutableStateFlow(Snapshot(false, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u))
        /** The running tunnel's numbers, for the screen; they stay at the last values after a stop. */
        val stats: StateFlow<Snapshot> = _stats
    }

    private val engine = NpEngine()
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

    /** Hands the TUN over to the engine (it closes it when it stops) and starts. */
    fun start(tun: ParcelFileDescriptor, ipv6Upstream: Boolean) {
        engine.setIpv6Upstream(ipv6Upstream)
        try {
            engine.start(tun.detachFd(), protector)
        } catch (e: Throwable) {
            synchronized(lock) { closed = true }
            engine.close()
            throw e
        }
        running = true
        bridge.start()
    }

    fun setIpv6Upstream(has: Boolean) = withEngine { it.setIpv6Upstream(has) }

    /** Resets every open connection, so apps reconnect over the new network at once. */
    fun cutAll() = withEngine { it.cutAll() }

    /** Stops the engine (which closes the TUN), keeps its last numbers and frees it. */
    fun shutdown() {
        running = false
        bridge.interrupt()
        try { bridge.join(1000) } catch (_: InterruptedException) { }
        synchronized(lock) {
            if (closed) return
            engine.stop()
            _stats.value = engine.snapshot()
            closed = true
        }
        engine.close()
    }

    private fun bridgeLoop() {
        while (running) {
            try {
                Thread.sleep(POLL_MS)
                var died = false
                withEngine {
                    _stats.value = it.snapshot()
                    died = !it.isRunning()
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
