package dev.roketnas.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import uniffi.np_core.Snapshot

/**
 * "Ping saat sibuk" (M6, RISET §4 Usable no. 4): the proof on screen. While bulk traffic moves
 * the engine pings the server that moves the most, and a ping waits behind everything queued
 * on the way: the delay a chat message or a game packet gets now. Shown as the median over the
 * last minute, beside the ping on a quiet link.
 *
 * There is no comparison without Roketnas on the phone: without it the queue builds slowly
 * (256 kbit testbed: 1,3 s after 3 s, 6,5 s after 21 s, 24 s after 74 s), longer than anyone
 * would let a test run. Those numbers are in Help instead.
 */
object BusyPing {
    private const val WINDOW_MS = 60_000L

    /** The last minute's ping while busy (ms; null: nothing busy), and the quiet link's. */
    data class Meter(val busyMs: Int?, val idleMs: Int?)

    private val _meter = MutableStateFlow(Meter(null, null))
    val meter: StateFlow<Meter> = _meter

    private val samples = ArrayDeque<Pair<Long, Int>>()
    private var lastSample = 0L
    private var tunnel: NpTunnel? = null

    /** The bridge thread, each turn while running. */
    @Synchronized
    internal fun follow(t: NpTunnel, s: Snapshot) {
        tunnel = t
        val now = System.currentTimeMillis()
        if (now - lastSample < 1000) return
        lastSample = now
        if (s.busyPingMs >= 0) samples.addLast(now to s.busyPingMs.toInt())
        while (samples.isNotEmpty() && samples.first().first < now - WINDOW_MS) samples.removeFirst()
        val idle = (if (s.probeBaseMs > 0uL) s.probeBaseMs.toInt() else s.baseRttMs.toInt()).takeIf { it > 0 }
        _meter.value = Meter(samples.map { it.second }.sorted().getOrNull(samples.size / 2), idle)
    }

    /** The tunnel stopped: the meter starts over. */
    @Synchronized
    internal fun stopped(t: NpTunnel) {
        if (tunnel !== t) return
        tunnel = null
        samples.clear()
        _meter.value = Meter(null, null)
    }
}
