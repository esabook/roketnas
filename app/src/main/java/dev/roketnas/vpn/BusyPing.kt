package dev.roketnas.vpn

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uniffi.np_core.Snapshot

/**
 * "Ping saat sibuk" (M6, RISET §4 Usable no. 4): the proof on screen. While bulk traffic moves
 * the engine pings the server that moves the most, and a ping waits behind everything queued
 * on the way: the delay a chat message or a game packet gets now. Two numbers:
 *
 * - the meter: the median of that ping over the last minute, beside the ping on a quiet link;
 * - "Uji 20 detik": the user's own download measured 10 s with Roketnas, then 10 s with nothing
 *   held back ([NpTunnel.setUnlimited]), so the difference is what Roketnas does, on this link,
 *   now. No traffic of our own: without a download in the background there is nothing to show.
 */
object BusyPing {
    private const val TAG = "BusyPing"
    private const val WINDOW_MS = 60_000L
    const val PHASE_S = 10
    /** The first seconds of a phase still have the other phase's queue in them. */
    private const val SETTLE_S = 2
    private const val MIN_SAMPLES = 4

    /** The last minute's ping while busy (ms; null: nothing busy), and the quiet link's. */
    data class Meter(val busyMs: Int?, val idleMs: Int?)

    sealed interface Test {
        data object Idle : Test
        /** [limited]: the first phase, with Roketnas; [left] seconds of this phase. */
        data class Running(val limited: Boolean, val left: Int) : Test
        data class Done(val withMs: Int, val withoutMs: Int) : Test
        /** Too few pings in a phase: nothing moved in the background. */
        data object NoTraffic : Test
        data object Stopped : Test
    }

    private val _meter = MutableStateFlow(Meter(null, null))
    val meter: StateFlow<Meter> = _meter
    private val _test = MutableStateFlow<Test>(Test.Idle)
    val test: StateFlow<Test> = _test

    private val samples = ArrayDeque<Pair<Long, Int>>()
    private var lastSample = 0L

    @Volatile
    private var tunnel: NpTunnel? = null

    /** The bridge thread, each turn while running. */
    @Synchronized
    internal fun follow(t: NpTunnel, s: Snapshot) {
        tunnel = t
        val now = System.currentTimeMillis()
        if (now - lastSample < 1000) return
        lastSample = now
        // The comparison's unlimited seconds are not what Roketnas gives.
        if (s.busyPingMs >= 0 && !s.unlimited) samples.addLast(now to s.busyPingMs.toInt())
        while (samples.isNotEmpty() && samples.first().first < now - WINDOW_MS) samples.removeFirst()
        val idle = (if (s.probeBaseMs > 0uL) s.probeBaseMs.toInt() else s.baseRttMs.toInt()).takeIf { it > 0 }
        _meter.value = Meter(median(samples.map { it.second }), idle)
    }

    /** The tunnel stopped: the meter starts over, a test running ends. */
    @Synchronized
    internal fun stopped(t: NpTunnel) {
        if (tunnel !== t) return
        tunnel = null
        samples.clear()
        _meter.value = Meter(null, null)
    }

    /** Starts "Uji 20 detik"; false if the tunnel is not running or a test already is. */
    fun start(): Boolean {
        val t = tunnel ?: return false
        synchronized(this) {
            if (_test.value is Test.Running) return false
            _test.value = Test.Running(true, PHASE_S)
        }
        Thread({ run(t) }, "np-busy-test").apply { isDaemon = true }.start()
        return true
    }

    private fun run(t: NpTunnel) {
        var result: Test = Test.Stopped
        try {
            t.event("uji_mulai")
            val with = phase(t, limited = true) ?: return
            t.setUnlimited(true)
            val without = phase(t, limited = false) ?: return
            result = if (with.size < MIN_SAMPLES || without.size < MIN_SAMPLES) Test.NoTraffic
            else Test.Done(median(with)!!, median(without)!!)
        } finally {
            t.setUnlimited(false)
            t.event("uji_selesai", result.toString())
            Log.i(TAG, "test: $result")
            _test.value = result
        }
    }

    /** A phase's pings after it settled, one a second; null if the tunnel went away. */
    private fun phase(t: NpTunnel, limited: Boolean): List<Int>? {
        val got = ArrayList<Int>()
        for (s in 0 until PHASE_S) {
            _test.value = Test.Running(limited, PHASE_S - s)
            try {
                Thread.sleep(1000)
            } catch (_: InterruptedException) {
                return null
            }
            if (tunnel !== t) return null
            val ping = NpTunnel.stats.value.busyPingMs
            if (s >= SETTLE_S && ping >= 0) got.add(ping.toInt())
        }
        return got
    }

    private fun median(v: List<Int>): Int? = if (v.isEmpty()) null else v.sorted()[v.size / 2]
}
