package dev.roketnas.field

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.FileProvider
import dev.roketnas.vpn.OnScreen
import uniffi.np_core.LinkState
import uniffi.np_core.Second
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The field log for M2.5 (docs/PLAN.md): one CSV row per second with traffic, from the engine's
 * [Second]s, plus what only Android knows at that moment: the app on screen, the network under
 * the tunnel, signal and screen. One file per day in `files/lapangan/`, and `peristiwa.csv` for
 * the tunnel starting and stopping (so the analysis knows which hours were covered).
 *
 * The app on screen is [OnScreen.current], which the bridge thread reads before each [write].
 *
 * Called from the tunnel's bridge thread and the service's main thread; the files are written on
 * one thread of its own ([io]), so neither waits for the disk. Nothing here may throw into them.
 */
class FieldLog(private val ctx: Context, private val onScreen: OnScreen) {
    companion object {
        private const val TAG = "FieldLog"
        private const val DIR = "lapangan"
        private const val EVENTS = "peristiwa.csv"
        private const val KEEP_DAYS = 30
        /** How long the network and signal columns keep one reading (they change slowly). */
        private const val NET_EVERY_MS = 5_000L
        const val HEADER = "waktu,unix_ms,jaringan,seluler_siaga,wifi_dbm,sel_level,layar,depan," +
            "unduh_B,unggah_B,app1,app1_B,app2,app2_B,app3,app3_B," +
            "rtt_n,rtt_p50_ms,rtt_maks_ms,rtt_maks_app,rtt_maks_min_ms,min_rtt_ms," +
            "status,kap_unduh_kbit,kap_unggah_kbit,yakin_unduh,yakin_unggah,antrean_ms"
        private const val EVENTS_HEADER = "waktu,unix_ms,peristiwa,keterangan"

        fun dir(ctx: Context) = File(ctx.filesDir, DIR)

        fun files(ctx: Context): List<File> =
            dir(ctx).listFiles { f -> f.name.endsWith(".csv") }?.sortedBy { it.name }.orEmpty()

        /** Deletes every log file (the day's file starts again at the next second). */
        fun clear(ctx: Context) {
            files(ctx).forEach { it.delete() }
        }

        /** Every log file, to send through any app (WhatsApp, e-mail, Drive); null if none. */
        fun shareIntent(ctx: Context, only: List<File>? = null): Intent? {
            val files = (only ?: files(ctx)).filter { it.length() > 0 }
            if (files.isEmpty()) return null
            val uris = files.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) }
            val send = Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType("text/csv")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                .putExtra(Intent.EXTRA_SUBJECT, ctx.getString(dev.roketnas.R.string.log_subject))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newUri(ctx.contentResolver, files[0].name, uris[0]).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            return Intent.createChooser(send, ctx.getString(dev.roketnas.R.string.log_share))
        }
    }

    private val dir = dir(ctx)
    private val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val power = ctx.getSystemService(PowerManager::class.java)
    private val names = HashMap<Int, String>()

    /** Files are touched here when the service's main thread asks (StrictMode: no disk there), in order. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "field-log").apply { isDaemon = true } }

    init {
        io.execute { synchronized(this) { safely { dir.mkdirs() }; prune() } }
    }

    /** The tunnel starting or stopping, at the time of the call; written off the caller's thread. */
    fun event(what: String, detail: String = "") {
        val at = System.currentTimeMillis()
        post {
            val f = File(dir, EVENTS)
            val head = !f.exists()
            f.appendText((if (head) EVENTS_HEADER + "\n" else "") + row(at, what, csv(detail)) + "\n")
        }
    }

    /** Appends the engine's seconds, each with the state of the phone now (a second or so later). */
    fun write(seconds: List<Second>) {
        if (seconds.isEmpty()) return
        post { append(seconds) }
    }

    /** After the last [write] and [event]: the day's file is closed and the thread ends. */
    fun close() {
        post { out?.close(); out = null; outDay = "" }
        io.shutdown()
    }

    /** On [io], in order; after [close] nothing more is written (and nothing thrown). */
    private fun post(block: () -> Unit) {
        try {
            io.execute { synchronized(this) { safely(block) } }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    /** The day's file, kept open between seconds (not opened, checked and closed each second). */
    private var out: java.io.Writer? = null
    private var outDay = ""
    private val buf = StringBuilder(512)

    private fun append(seconds: List<Second>) {
        val state = phone()
        for (s in seconds) {
            val d = day.format(Date(s.atMs.toLong()))
            val w = writerFor(d) ?: continue
            buf.setLength(0)
            line(s, state, buf)
            w.write(buf.append('\n').toString())
        }
        // Each batch reaches the file: a kill loses at most the second being written.
        out?.flush()
    }

    private fun writerFor(d: String): java.io.Writer? {
        if (d == outDay) return out
        safely { out?.close() }
        out = null
        outDay = d
        dir.mkdirs()
        val f = File(dir, "$d.csv")
        if (f.exists() && f.length() > 0 && f.bufferedReader().use { it.readLine() } != HEADER) {
            // Written by an older version with other columns: keep it aside.
            f.renameTo(File(dir, "$d.${System.currentTimeMillis()}.csv"))
        }
        val head = !f.exists() || f.length() == 0L
        return java.io.FileWriter(f, true).buffered(8192).also {
            if (head) it.write(HEADER + "\n")
            out = it
        }
    }

    private class Phone(val net: String, val cellStandby: Boolean, val wifiDbm: String, val cellLevel: String,
                        val screen: Boolean, val foreground: String)

    /** The network and signal, asked of the system at most every [NET_EVERY_MS] (several binder calls). */
    private var net: Triple<String, Boolean, Pair<String, String>>? = null
    private var netAt = 0L

    private fun phone(): Phone {
        val now = android.os.SystemClock.elapsedRealtime()
        val n = net?.takeIf { now - netAt < NET_EVERY_MS } ?: network().also { net = it; netAt = now }
        val screen = runCatching { power.isInteractive }.getOrDefault(true)
        return Phone(n.first, n.second, n.third.first, n.third.second, screen, onScreen.current)
    }

    private fun network(): Triple<String, Boolean, Pair<String, String>> {
        var net = "tidak_ada"
        var wifiDbm = ""
        var standby = false
        runCatching {
            // This app is outside the tunnel: its active network is the one underneath.
            val active = cm.activeNetwork
            cm.getNetworkCapabilities(active)?.let { nc ->
                net = when {
                    nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "seluler"
                    nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                    nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                    else -> "lain"
                }
                if (net == "wifi" && nc.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) {
                    wifiDbm = nc.signalStrength.toString()
                }
            }
            @Suppress("DEPRECATION")
            standby = net == "wifi" && cm.allNetworks.any { n ->
                n != active && cm.getNetworkCapabilities(n)?.let {
                    it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                } == true
            }
        }
        val cellLevel = runCatching {
            ctx.getSystemService(TelephonyManager::class.java).signalStrength?.level?.toString()
        }.getOrNull().orEmpty()
        return Triple(net, standby, wifiDbm to cellLevel)
    }

    private fun line(s: Second, p: Phone, b: StringBuilder) {
        b.append(time.format(Date(s.atMs.toLong()))).append(',').append(s.atMs.toLong())
        fun col(v: Any) { b.append(',').append(v) }
        col(p.net); col(if (p.cellStandby) "1" else "0"); col(p.wifiDbm); col(p.cellLevel); col(if (p.screen) "1" else "0")
        col(p.foreground); col(s.bytesDown); col(s.bytesUp)
        for (i in 0 until 3) {
            val t = s.top.getOrNull(i)
            if (t == null) { col(""); col("") } else { col(name(t.uid)); col(t.bytesDown + t.bytesUp) }
        }
        if (s.rttSamples == 0u) {
            repeat(6) { col("") }
        } else {
            col(s.rttSamples); ms(s.rttP50Us, b); ms(s.rttMaxUs, b); col(name(s.rttMaxUid)); ms(s.rttMaxMinUs, b); ms(s.minRttUs, b)
        }
        col(when (s.link) { LinkState.IDLE -> "diam"; LinkState.ACTIVE -> "aktif"; LinkState.CONGESTED -> "padat" })
        col(kbit(s.capDown)); col(kbit(s.capUp)); col(s.confDown); col(s.confUp); col(s.queueMs)
    }

    private fun row(at: Long, vararg cols: String) = (listOf(time.format(Date(at)), at.toString()) + cols).joinToString(",")

    private fun kbit(bytesPerSecond: ULong) = (bytesPerSecond.toLong() * 8 / 1000).toString()

    /** ",12.3" (ms with one decimal, from µs), or "," when 0; without String.format. */
    private fun ms(us: UInt, b: StringBuilder) {
        b.append(',')
        if (us == 0u) return
        val tenths = (us.toLong() + 50) / 100
        b.append(tenths / 10).append('.').append(tenths % 10)
    }

    /** A package name for a uid (the analysis needs names, uids differ per phone). */
    private fun name(uid: Int): String = names.getOrPut(uid) {
        when (uid) {
            -1 -> "?"
            -2 -> "?baru"
            0 -> "root"
            1000 -> "android"
            1051 -> "dns"
            else -> runCatching { ctx.packageManager.getPackagesForUid(uid)?.minOrNull() }.getOrNull()
                ?: runCatching { ctx.packageManager.getNameForUid(uid) }.getOrNull()
                ?: "uid$uid"
        }.let(::csv)
    }

    private fun csv(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Drops days older than [KEEP_DAYS]. */
    private fun prune() = safely {
        val oldest = day.format(Date(System.currentTimeMillis() - KEEP_DAYS * 24 * 3600_000L))
        dir.listFiles { f -> f.name.matches(Regex("""\d{4}-\d{2}-\d{2}\.csv""")) && f.name < "$oldest.csv" }
            ?.forEach { it.delete() }
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            Log.w(TAG, "field log failed", e)
        }
    }
}
