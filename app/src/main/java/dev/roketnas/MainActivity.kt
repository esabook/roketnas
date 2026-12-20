package dev.roketnas

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.roketnas.field.FieldLog
import dev.roketnas.vpn.NpTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.np_core.AppTraffic
import uniffi.np_core.LinkState
import uniffi.np_core.Snapshot

class MainActivity : ComponentActivity() {

    private val askVpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (VpnService.prepare(this) == null) PriorityVpnService.start(this)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // The notification carries the emergency stop.
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            val ctx = LocalContext.current
            val dark = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize()) {
                    Home(onStart = ::startVpn, onStop = { PriorityVpnService.stop(this) })
                }
            }
        }
    }

    private fun startVpn() {
        val ask = VpnService.prepare(this)
        if (ask == null) PriorityVpnService.start(this) else askVpn.launch(ask)
    }
}

@Composable
private fun Home(onStart: () -> Unit, onStop: () -> Unit) {
    val running by PriorityVpnService.running.collectAsStateWithLifecycle()
    val error by PriorityVpnService.lastError.collectAsStateWithLifecycle()
    val stats by NpTunnel.stats.collectAsStateWithLifecycle()
    val traffic by NpTunnel.apps.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Policy.load(ctx) } }
    val policy by Policy.state.collectAsStateWithLifecycle()
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { Apps.load(ctx) } }

    LazyColumn(
        Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.size(4.dp))
            Text(
                "Tahap uji: lalu lintas dihitung dan dicatat per aplikasi, dan aplikasi bisa diblokir. Prioritas menyusul.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (running) "Aktif" else "Mati", style = MaterialTheme.typography.titleMedium)
                    if (running) {
                        OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Matikan") }
                    } else {
                        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Nyalakan") }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (stats.packetsIn > 0uL || running) StatsTable(stats)
                }
            }
        }
        item { FieldCard(running) }
        item {
            Text("Aplikasi", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Mode ketat", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Blokir juga koneksi yang aplikasinya tidak dikenali. DNS dan sistem tetap jalan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = policy.strict, onCheckedChange = { Policy.setStrict(ctx, it) })
            }
        }
        val list = apps
        if (list == null) {
            item { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() } }
        } else {
            items(rows(ctx, list, traffic), key = { it.key }) { row ->
                AppRow(row, blocked = row.pkg?.let { it in policy.blocked }) { Policy.setBlocked(ctx, row.pkg!!, it) }
            }
        }
    }
}

/** The field test (M2.5): Usage Access, and sharing the logs. */
@Composable
private fun FieldCard(running: Boolean) {
    val ctx = LocalContext.current
    var access by remember { mutableStateOf(true) }
    var logs by remember { mutableStateOf(0 to 0L) }
    LifecycleResumeEffect(running) {
        access = FieldLog.hasUsageAccess(ctx)
        logs = FieldLog.files(ctx).filter { it.name[0].isDigit() }.let { f -> f.size to f.sumOf { it.length() } }
        onPauseOrDispose { }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Uji lapangan", style = MaterialTheme.typography.titleMedium)
            Text(
                "Selama aktif, tiap detik dicatat: lalu lintas per aplikasi, waktu tunggu koneksi (RTT), jaringan, " +
                    "dan aplikasi yang sedang dibuka. Catatan hanya ada di HP ini sampai Anda membagikannya.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!access) {
                Text(
                    "Izin Akses Penggunaan belum diberikan, jadi aplikasi yang sedang dibuka tidak tercatat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(onClick = { openUsageAccess(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Beri izin") }
            }
            StatRow("Catatan", if (logs.first == 0) "belum ada" else "${logs.first} hari · ${logs.second shr 10} KB")
            if (logs.first > 0) {
                OutlinedButton(
                    onClick = { FieldLog.shareIntent(ctx)?.let(ctx::startActivity) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Bagikan catatan") }
            }
        }
    }
}

private fun openUsageAccess(ctx: Context) {
    val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
    runCatching { ctx.startActivity(direct) }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
    }
}

@Composable
private fun StatsTable(s: Snapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        StatRow("Unduh", mb(s.bytesDown))
        StatRow("Unggah", mb(s.bytesUp))
        StatRow("Koneksi TCP / UDP", "${s.tcpOpen} / ${s.udpOpen}")
        StatRow("Total koneksi", "${s.flowsTotal}")
        StatRow("Paket masuk / keluar", "${s.packetsIn} / ${s.packetsOut}")
        val asked = s.uidKnown + s.uidUnknown
        if (asked > 0uL) {
            StatRow("Koneksi dikenali", "%.1f%%".format(s.uidKnown.toDouble() * 100 / asked.toDouble()) +
                if (s.uidUnknownUdp > 0uL) " (UDP tak dikenal ${s.uidUnknownUdp})" else "")
            StatRow("Waktu mengenali (rata-rata / maks)", "${s.uidUsTotal / asked} / ${s.uidUsMax} µs")
        }
        StatRow("Jaringan", when (s.link) {
            LinkState.IDLE -> "diam"
            LinkState.ACTIVE -> "aktif"
            LinkState.CONGESTED -> "padat (antrean ${s.queueMs} ms)"
        })
        StatRow("Laju unduh / unggah", "${kbit(s.rateDown)} / ${kbit(s.rateUp)}")
        StatRow("Kapasitas unduh", capacity(s.capDown, s.confDown))
        StatRow("Kapasitas unggah", capacity(s.capUp, s.confUp))
        if (s.baseRttMs > 0u) StatRow("RTT dasar", "${s.baseRttMs} ms")
        if (s.flowsBlocked > 0uL) StatRow("Koneksi diblokir", "${s.flowsBlocked}")
        if (s.tunWriteErrors > 0uL) StatRow("Gagal tulis TUN", "${s.tunWriteErrors}")
    }
}

@Composable
private fun StatRow(name: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

private fun kbit(bytesPerSecond: ULong) = "${bytesPerSecond.toLong() * 8 / 1000} kbit/s"

/** A capacity and how sure: confident once the link was seen full, else only "at least". */
private fun capacity(bytesPerSecond: ULong, confidence: UByte) = when {
    bytesPerSecond == 0uL -> "belum tahu"
    confidence == 0.toUByte() -> "≥ ${kbit(bytesPerSecond)}"
    else -> "${kbit(bytesPerSecond)} (yakin $confidence%)"
}

private fun mb(bytes: ULong) = "%.1f MB".format(bytes.toDouble() / (1 shl 20))

/** One line of the app list: an installed app, or a uid that used the network without one. */
private data class AppLine(val key: String, val label: String, val detail: String, val icon: ImageBitmap?, val traffic: AppTraffic?) {
    /** The package, for an installed app (only those can be blocked). */
    val pkg: String? get() = key.takeUnless { it.startsWith("uid:") }
}

/**
 * The apps that used the network first, the most first, then the rest by name. Several
 * packages can share a uid; the traffic goes to the first, and the others show none.
 */
private fun rows(ctx: Context, apps: List<AppEntry>, traffic: List<AppTraffic>): List<AppLine> {
    val byUid = apps.groupBy { it.uid }
    val used = traffic.map { t ->
        val app = byUid[t.uid]?.first()
        if (app != null) AppLine(app.packageName, app.label, detail(app), app.icon, t)
        else AppLine("uid:${t.uid}", uidName(ctx, t.uid), if (t.uid < 0) "tidak diketahui" else "uid ${t.uid}", null, t)
    }
    val seen = used.map { it.key }.toSet()
    return used + apps.filter { it.packageName !in seen }.map { AppLine(it.packageName, it.label, detail(it), it.icon, null) }
}

private fun detail(app: AppEntry) = app.packageName + if (app.system) " · sistem" else ""

/** A uid with no launchable app: a system service, or an app this one cannot see. */
private fun uidName(ctx: Context, uid: Int): String = when (uid) {
    -1 -> "Tidak dikenali"
    0 -> "Sistem (root)"
    1000 -> "Sistem Android"
    1051 -> "DNS sistem"
    1073 -> "Network stack"
    2000 -> "Shell (adb)"
    else -> runCatching { ctx.packageManager.getNameForUid(uid) }.getOrNull() ?: "Aplikasi lain"
}

@Composable
private fun AppRow(row: AppLine, blocked: Boolean?, onBlocked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        row.icon?.let { Image(it, null, Modifier.size(36.dp)) } ?: Spacer(Modifier.size(36.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.label, style = MaterialTheme.typography.bodyLarge)
            Text(row.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        row.traffic?.let { t ->
            Column(horizontalAlignment = Alignment.End) {
                Text("↓ ${mb(t.bytesDown)}", style = MaterialTheme.typography.bodySmall)
                Text("↑ ${mb(t.bytesUp)} · ${t.flowsTotal} kon.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (t.flowsBlocked > 0uL) {
                    Text("${t.flowsBlocked} diblokir", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (blocked != null) {
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Switch(checked = blocked, onCheckedChange = onBlocked)
                Text(if (blocked) "Diblokir" else "Boleh", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
