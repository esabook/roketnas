package dev.roketnas

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log
import dev.roketnas.vpn.Boost
import dev.roketnas.vpn.BusyPing
import dev.roketnas.vpn.NpTunnel
import dev.roketnas.vpn.OnScreen

/**
 * The policy over adb, for phone tests and AI tools (`.claude/skills/roketnas`); applied at once
 * to a running tunnel. Guarded by DUMP: the adb shell holds it, apps cannot, so no other app
 * can change the policy. Every action answers with the state as JSON in the result data, which
 * `am broadcast` prints.
 *
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.BLOCK --es pkg com.android.chrome
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.UNBLOCK --es pkg com.android.chrome
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.STRICT --ez on true
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.TIER --es pkg com.android.chrome --es tier latar
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.CALLPAUSE --ez on true
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.LIFT --ez on true
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.QUIC --ez tcp true   (Latar without QUIC)
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.BOOST --es pkg com.android.chrome   (Utama for now)
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.UNBOOST --es pkg com.android.chrome
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.WATCHDOG
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.STATUS
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.START
 *     adb shell am broadcast -p dev.roketnas -a dev.roketnas.STOP
 *
 * START needs the VPN consent already given (the app's dialog once, or appops ACTIVATE_VPN).
 * LIFT (the app on screen rises one tier) needs Usage Access: appops GET_USAGE_STATS allow.
 */
class PolicyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pkg = intent.getStringExtra("pkg")
        var error: String? = null
        when (intent.action) {
            "dev.roketnas.BLOCK", "dev.roketnas.UNBLOCK" -> when {
                pkg.isNullOrBlank() -> error = "pkg kosong"
                runCatching { ctx.packageManager.getPackageUid(pkg, 0) }.isFailure -> error = "paket tidak ditemukan: $pkg"
                else -> Policy.setBlocked(ctx, pkg, intent.action == "dev.roketnas.BLOCK")
            }
            "dev.roketnas.STRICT" -> Policy.setStrict(ctx, intent.getBooleanExtra("on", false))
            "dev.roketnas.TIER" -> {
                val tier = Tier.entries.find { it.name.equals(intent.getStringExtra("tier"), ignoreCase = true) }
                when {
                    pkg.isNullOrBlank() -> error = "pkg kosong"
                    runCatching { ctx.packageManager.getPackageUid(pkg, 0) }.isFailure -> error = "paket tidak ditemukan: $pkg"
                    tier == null -> error = "tier harus utama, biasa, atau latar"
                    else -> Policy.setTier(ctx, pkg, tier)
                }
            }
            "dev.roketnas.CALLPAUSE" -> AppSettings.setPauseOnCall(ctx, intent.getBooleanExtra("on", false))
            "dev.roketnas.LIFT" -> AppSettings.setLiftOnScreen(ctx, intent.getBooleanExtra("on", true))
            "dev.roketnas.QUIC" -> AppSettings.setTcpForLatar(ctx, intent.getBooleanExtra("tcp", true))
            "dev.roketnas.BOOST", "dev.roketnas.UNBOOST" -> {
                val uid = pkg?.let { runCatching { ctx.packageManager.getPackageUid(it, 0) }.getOrNull() }
                when {
                    uid == null -> error = "paket tidak ditemukan: $pkg"
                    intent.action == "dev.roketnas.BOOST" && !PriorityVpnService.running.value -> error = "Roketnas tidak menyala"
                    intent.action == "dev.roketnas.BOOST" -> Boost.boost(ctx, uid)
                    else -> Boost.end(ctx, uid)
                }
            }
            "dev.roketnas.WATCHDOG" -> Watchdog.check(ctx, "adb")
            "dev.roketnas.STATUS" -> {}
            "dev.roketnas.START" -> error = when {
                VpnService.prepare(ctx) != null -> "izin VPN belum diberikan"
                else -> runCatching { PriorityVpnService.start(ctx) }.exceptionOrNull()?.let { "gagal mulai: ${it.message}" }
            }
            // active, not running: paused (from the notification or for a call) the tunnel is down
            // but the service is on and must stop too.
            "dev.roketnas.STOP" -> if (PriorityVpnService.active.value) {
                error = runCatching { PriorityVpnService.stop(ctx) }.exceptionOrNull()?.let { "gagal berhenti: ${it.message}" }
            } else {
                // Not running but still wanted (killed): stays off, the watchdog does not bring it back.
                AppSettings.setWantOn(ctx, false)
            }
            "dev.roketnas.PAUSE", "dev.roketnas.RESUME" -> if (PriorityVpnService.active.value) {
                error = runCatching { PriorityVpnService.pause(ctx, intent.action == "dev.roketnas.PAUSE") }
                    .exceptionOrNull()?.let { "gagal: ${it.message}" }
            } else error = "Roketnas tidak menyala"
            else -> error = "aksi tidak dikenal: ${intent.action}"
        }
        val p = Policy.load(ctx)
        AppSettings.load(ctx)
        val s = NpTunnel.stats.value
        val json = buildString {
            append("{\"blocked\":[").append(p.blocked.sorted().joinToString(",") { "\"$it\"" }).append("]")
            append(",\"strict\":").append(p.strict)
            append(",\"utama\":[").append(p.utama.sorted().joinToString(",") { "\"$it\"" }).append("]")
            append(",\"latar\":[").append(p.latar.sorted().joinToString(",") { "\"$it\"" }).append("]")
            append(",\"running\":").append(PriorityVpnService.running.value)
            append(",\"want_on\":").append(AppSettings.wantOn.value)
            append(",\"watchdog\":\"").append(Watchdog.lastCheck).append("\"")
            append(",\"battery_exempt\":").append(Watchdog.batteryExempt(ctx))
            val k = KeepAlive.load(ctx)
            append(",\"kills\":").append(k.kills).append(",\"killed_at\":").append(k.killedAt)
            append(",\"kill_unseen\":").append(k.killUnseen).append(",\"keepalive_shown\":").append(k.shown)
            append(",\"autostart\":").append(KeepAlive.miuiAutostart(ctx)?.toString() ?: "null")
            append(",\"pause_on_call\":").append(AppSettings.pauseOnCall.value)
            append(",\"call_watch\":").append(PriorityVpnService.callWatch.value)
            append(",\"paused\":").append(PriorityVpnService.paused.value)
            append(",\"paused_for_call\":").append(PriorityVpnService.pausedForCall.value)
            append(",\"lift_on_screen\":").append(AppSettings.liftOnScreen.value)
            append(",\"tcp_for_latar\":").append(AppSettings.tcpForLatar.value)
            append(",\"usage_access\":").append(OnScreen.allowed(ctx))
            NpTunnel.lifted.value?.let { (app, tier) ->
                append(",\"lifted\":\"").append(app).append("\",\"lifted_to\":\"").append(tier.name.lowercase()).append("\"")
            }
            append(",\"ask_boost\":").append(AppSettings.askBoost.value)
            append(",\"boosted\":[").append(Boost.uids.value.joinToString(",") { uid ->
                "\"" + (Pkgs.packages(ctx, uid).firstOrNull() ?: "uid$uid") + "\""
            }).append("]")
            val m = BusyPing.meter.value
            append(",\"busy_ping_ms\":").append(s.busyPingMs)
            append(",\"meter_busy_ms\":").append(m.busyMs ?: -1).append(",\"meter_idle_ms\":").append(m.idleMs ?: -1)
            append(",\"held\":[").append(NpTunnel.heldNow().joinToString(",") { (a, rate) ->
                val name = Pkgs.nameOf(ctx, a.uid, p) ?: "uid${a.uid}"
                "\"$name:${rate * 8 / 1000}kbit\""
            }).append("]")
            append(",\"flows_blocked\":").append(s.flowsBlocked)
            append(",\"link\":\"").append(s.link.name.lowercase()).append("\"")
            append(",\"rate_down_kbit\":").append(s.rateDown.toLong() * 8 / 1000)
            append(",\"rate_up_kbit\":").append(s.rateUp.toLong() * 8 / 1000)
            append(",\"cap_down_kbit\":").append(s.capDown.toLong() * 8 / 1000)
            append(",\"conf_down\":").append(s.confDown)
            append(",\"cap_up_kbit\":").append(s.capUp.toLong() * 8 / 1000)
            append(",\"conf_up\":").append(s.confUp)
            append(",\"queue_ms\":").append(s.queueMs)
            append(",\"base_rtt_ms\":").append(s.baseRttMs)
            append(",\"target_down_kbit\":").append(s.targetDown.toLong() * 8 / 1000)
            append(",\"target_up_kbit\":").append(s.targetUp.toLong() * 8 / 1000)
            append(",\"udp_dropped_kb\":").append(s.udpDropped.toLong() / 1000)
            append(",\"udp_dropped_up_kb\":").append(s.udpDroppedUp.toLong() / 1000)
            append(",\"quic_to_tcp\":").append(s.quicToTcp.toLong())
            append(",\"probe_queue_ms\":").append(s.probeQueueMs)
            append(",\"probe_rtt_ms\":").append(s.probeRttMs).append(",\"probe_base_ms\":").append(s.probeBaseMs)
            if (error != null) append(",\"error\":\"").append(error.replace("\"", "'")).append("\"")
            append("}")
        }
        resultCode = if (error == null) 0 else 1
        resultData = json
        Log.i("NpPolicy", "${intent.action} ${pkg.orEmpty()}: $json")
    }
}
