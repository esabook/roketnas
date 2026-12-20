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
import androidx.activity.compose.rememberLauncherForActivityResult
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
import dev.roketnas.vpn.BusyPing
import dev.roketnas.vpn.NpTunnel
import dev.roketnas.vpn.OnScreen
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
                    var help by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                    if (help) {
                        HelpScreen(onBack = { help = false })
                    } else {
                        Home(onStart = ::startVpn, onStop = { PriorityVpnService.stop(this) }, onHelp = { help = true })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // A kill since the last look is noticed here too, and the tunnel comes back.
        AppSettings.load(this)
        if (AppSettings.wantOn.value) Watchdog.check(this, "buka", quiet = true)
        KeepAlive.load(this)
    }

    private fun startVpn() {
        val ask = VpnService.prepare(this)
        if (ask == null) PriorityVpnService.start(this) else askVpn.launch(ask)
    }
}

@Composable
private fun Home(onStart: () -> Unit, onStop: () -> Unit, onHelp: () -> Unit) {
    val running by PriorityVpnService.running.collectAsStateWithLifecycle()
    val active by PriorityVpnService.active.collectAsStateWithLifecycle()
    val paused by PriorityVpnService.pausedForCall.collectAsStateWithLifecycle()
    val error by PriorityVpnService.lastError.collectAsStateWithLifecycle()
    val stats by NpTunnel.stats.collectAsStateWithLifecycle()
    val traffic by NpTunnel.apps.collectAsStateWithLifecycle()
    val rates by NpTunnel.rates.collectAsStateWithLifecycle()
    val heldUids = remember(traffic, rates) { NpTunnel.heldNow().map { it.first.uid }.toSet() }
    val lifted by NpTunnel.lifted.collectAsStateWithLifecycle()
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                androidx.compose.material3.TextButton(onClick = onHelp) { Text("Bantuan") }
            }
        }
        item {
            ModeCard(running, active, paused, error, stats, policy, lifted, onStart = {
                if (AppSettings.takeFirstStart(ctx)) Policy.applySuggestions(ctx)
                onStart()
            }, onStop = onStop)
        }
        item { KeepAliveCard(on = running || active) }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pengaturan", style = MaterialTheme.typography.titleMedium)
                    LiftRow()
                    CallPauseRow(active)
                    KeepAliveRow()
                }
            }
        }
        if (stats.packetsIn > 0uL || running) item { DetailsCard(stats) }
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
            item { TierCard() }
            items(rows(ctx, list, traffic), key = { it.key }) { row ->
                AppRow(
                    row,
                    blocked = row.pkg?.let { it in policy.blocked },
                    tier = row.pkg?.let { Policy.tierOf(policy, it) },
                    held = row.traffic?.uid in heldUids,
                    onTier = { Policy.setTier(ctx, row.pkg!!, it) },
                ) { Policy.setBlocked(ctx, row.pkg!!, it) }
            }
        }
    }
}

/**
 * Keeping Roketnas alive on phones that kill background services: the battery-optimisation
 * exemption (the system then also lets the [Watchdog] restart it), and always-on VPN, with which
 * the system itself restarts it.
 */
@Composable
private fun KeepAliveRow() {
    val ctx = LocalContext.current
    var exempt by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        exempt = Watchdog.batteryExempt(ctx)
        onPauseOrDispose { }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Tetap menyala", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Sebagian HP mematikan aplikasi di latar untuk menghemat baterai. Roketnas memeriksa tiap " +
                "15 menit dan menyala lagi bila dimatikan, asalkan dikecualikan dari penghematan baterai.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!exempt) {
            OutlinedButton(onClick = { askBatteryExemption(ctx) }, modifier = Modifier.fillMaxWidth()) {
                Text("Kecualikan dari penghematan baterai")
            }
        }
        OutlinedButton(onClick = { openVpnSettings(ctx) }, modifier = Modifier.fillMaxWidth()) {
            Text("Atur VPN selalu aktif")
        }
        BatteryGuideBox()
    }
}

/** The steps for this phone's maker, folded until asked for. */
@Composable
private fun BatteryGuideBox() {
    val guide = remember { BatteryGuide.forThisPhone() }
    var open by remember { mutableStateOf(false) }
    androidx.compose.material3.TextButton(onClick = { open = !open }) {
        Text(if (open) "Tutup panduan ${guide.brand}" else "Panduan untuk ${guide.brand}")
    }
    if (open) KeepAliveSteps(guide)
}

/**
 * Onboarding against phones that kill background apps (RISET §4 Usable no. 5): after the first
 * start until the user is done or puts it aside, and again each time the system killed Roketnas
 * ([KeepAlive]).
 */
@Composable
private fun KeepAliveCard(on: Boolean) {
    val ctx = LocalContext.current
    val guide = remember { BatteryGuide.forThisPhone() }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { KeepAlive.load(ctx) } }
    val st by KeepAlive.state.collectAsStateWithLifecycle()
    var started by remember { mutableStateOf(false) }
    LifecycleResumeEffect(on) {
        started = AppSettings.startedOnce(ctx)
        onPauseOrDispose { }
    }
    if (!st.killUnseen && (st.shown || !started)) return
    Card(
        Modifier.fillMaxWidth(),
        colors = if (st.killUnseen) androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ) else androidx.compose.material3.CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Agar Roketnas tetap menyala", style = MaterialTheme.typography.titleMedium)
            if (st.killUnseen) {
                val at = java.text.SimpleDateFormat("d MMM, HH.mm", java.util.Locale.forLanguageTag("id"))
                    .format(java.util.Date(st.killedAt))
                Text(
                    "Sistem HP mematikan Roketnas sekitar $at" +
                        (if (st.kills > 1) " (sudah ${st.kills} kali)" else "") +
                        (if (on) ". Roketnas sudah menyala lagi." else ".") +
                        " Langkah di bawah mencegahnya terulang.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    "HP ${guide.brand.substringBefore(" (")} bisa mematikan aplikasi di latar untuk menghemat " +
                        "baterai, dan Mode Komunikasi ikut mati. Lakukan langkah ini sekali:",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            KeepAliveSteps(guide)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { KeepAlive.putAside(ctx) }) { Text("Selesai") }
                androidx.compose.material3.TextButton(onClick = { KeepAlive.putAside(ctx) }) { Text("Nanti") }
            }
        }
    }
}

/**
 * The guide's steps with what is done: read from the system where it tells (the battery
 * exemption; autostart on Xiaomi), else a tick box. Each step opens the right screen.
 */
@Composable
private fun KeepAliveSteps(guide: BatteryGuide) {
    val ctx = LocalContext.current
    val st by KeepAlive.state.collectAsStateWithLifecycle()
    // Read again when the user comes back from the settings.
    var turn by remember { mutableStateOf(0) }
    LifecycleResumeEffect(Unit) {
        turn++
        onPauseOrDispose { }
    }
    val small = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Nama menu bisa sedikit berbeda menurut versi sistem.",
            style = small,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        guide.steps.forEachIndexed { i, step ->
            val (done, readable) = remember(turn, st.ticked) { KeepAlive.done(ctx, guide, i) to KeepAlive.readable(ctx, guide, i) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (readable) {
                    Text(
                        if (done == true) "✓" else "${i + 1}",
                        modifier = Modifier.width(48.dp).padding(start = 14.dp),
                        color = if (done == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    androidx.compose.material3.Checkbox(checked = done == true, onCheckedChange = { KeepAlive.tick(ctx, i, it) })
                }
                Column(Modifier.weight(1f)) {
                    Text(step.text, style = small)
                    if (readable && done != true) Text("Belum", style = small, color = MaterialTheme.colorScheme.error)
                }
                if (done != true && step.kind != BatteryGuide.Kind.RECENTS) {
                    androidx.compose.material3.TextButton(onClick = {
                        if (step.kind == BatteryGuide.Kind.BATTERY) askBatteryExemption(ctx) else guide.open(ctx)
                    }) { Text("Buka") }
                }
            }
        }
        if (guide.site.isNotEmpty()) {
            androidx.compose.material3.TextButton(onClick = {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(guide.url))) }
            }) { Text("Panduan lengkap: dontkillmyapp.com/${guide.site}") }
        }
    }
}

@android.annotation.SuppressLint("BatteryLife") // a VPN that the system kills stops doing its job
private fun askBatteryExemption(ctx: Context) {
    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
    runCatching { ctx.startActivity(direct) }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

private fun openVpnSettings(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
}

/**
 * "Pause during calls": off by default. Android 12+ needs READ_PHONE_STATE for the call state,
 * asked when the option is turned on.
 */
@Composable
private fun CallPauseRow(active: Boolean) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { AppSettings.load(ctx) } }
    val on by AppSettings.pauseOnCall.collectAsStateWithLifecycle()
    val watching by PriorityVpnService.callWatch.collectAsStateWithLifecycle()
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) AppSettings.setPauseOnCall(ctx, true)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Jeda saat panggilan telepon", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Matikan sementara selama ada panggilan, lalu nyalakan lagi. Untuk panggilan lewat Wi-Fi " +
                    "(VoWiFi) yang gagal saat Roketnas aktif.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                denied -> Text(
                    "Izin status telepon ditolak, jadi panggilan tidak bisa dipantau.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                on && active && !watching -> Text(
                    "Status panggilan tidak bisa dibaca di HP ini.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Switch(checked = on, onCheckedChange = { want ->
            val needAsk = want && Build.VERSION.SDK_INT >= 31 &&
                ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED
            if (needAsk) ask.launch(Manifest.permission.READ_PHONE_STATE) else AppSettings.setPauseOnCall(ctx, want)
        })
    }
}

/**
 * Mode Komunikasi: the one switch (RISET §4 Usable). The first start also applies the suggested
 * tiers, so a new user sets nothing. While on, it says in plain words what is going on.
 */
@Composable
private fun ModeCard(
    running: Boolean, active: Boolean, paused: Boolean, error: String?, stats: Snapshot, policy: PolicyState,
    lifted: Pair<String, Tier>?, onStart: () -> Unit, onStop: () -> Unit,
) {
    val on = running || active
    val ctx = LocalContext.current
    val liftedName = lifted?.let { (pkg, _) -> remember(pkg) { appLabel(ctx, pkg) } }
    Card(
        Modifier.fillMaxWidth(),
        colors = if (on) androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ) else androidx.compose.material3.CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Mode Komunikasi", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                when {
                    paused -> "Dijeda selama panggilan telepon. Menyala lagi setelah selesai."
                    running -> modeSummary(stats, policy) +
                        (lifted?.let { (_, t) -> " $liftedName sedang dibuka, jadi naik ke ${tierName(t)}." } ?: "")
                    else -> "Saat jaringan lambat, chat, telepon, dan game didahulukan; unduhan dan pembaruan " +
                        "di latar menunggu giliran."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (running && !paused) {
                PingBox()
                HeldLine()
            }
            if (on) {
                OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Matikan") }
            } else {
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("Nyalakan Mode Komunikasi", style = MaterialTheme.typography.titleMedium)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private fun appLabel(ctx: Context, pkg: String): String = runCatching {
    ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

/**
 * "Lift the app on screen": on by default, and needs Usage Access, which is asked for from here
 * (Settings; the system has no dialog for it).
 */
@Composable
private fun LiftRow() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { AppSettings.load(ctx) } }
    val on by AppSettings.liftOnScreen.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        access = OnScreen.allowed(ctx)
        onPauseOrDispose { }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Dahulukan aplikasi yang sedang dibuka", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Aplikasi di layar naik satu tier: Latar jadi Biasa, Biasa jadi Utama. Video yang sedang " +
                    "ditonton tidak ikut ditahan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (on && !access) {
                Text(
                    "Butuh izin Akses Penggunaan untuk tahu aplikasi yang sedang dibuka.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Switch(checked = on, onCheckedChange = { AppSettings.setLiftOnScreen(ctx, it) })
    }
    if (on && !access) {
        OutlinedButton(onClick = { openUsageAccess(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Beri izin") }
    }
}

/**
 * The proof (RISET §4 Usable no. 4): the ping a chat or game packet waits now while something
 * downloads, beside the quiet link's ([BusyPing]).
 */
@Composable
private fun PingBox() {
    val meter by BusyPing.meter.collectAsStateWithLifecycle()
    Text(
        when (val busy = meter.busyMs) {
            null -> "Ping saat sibuk: belum terukur (tidak ada unduhan dalam semenit terakhir)."
            else -> "Ping saat sibuk: ${ms(busy)}" + (meter.idleMs?.let { " · saat sepi ${ms(it)}" } ?: "")
        },
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
    )
}

private fun ms(v: Int) = if (v < 1000) "$v ms" else "%.1f dtk".format(java.util.Locale.forLanguageTag("id"), v / 1000.0)

/** The apps held back now and how fast they still go (RISET §4 Usable no. 4). */
@Composable
private fun HeldLine() {
    val ctx = LocalContext.current
    val apps by NpTunnel.apps.collectAsStateWithLifecycle()
    val rates by NpTunnel.rates.collectAsStateWithLifecycle()
    val held = remember(apps, rates) { NpTunnel.heldNow() }
    if (held.isEmpty()) return
    val names = held.take(3).joinToString(", ") { (a, rate) -> "${uidLabel(ctx, a.uid)} (${kbit(rate.toULong())})" }
    Text(
        "Ditahan sekarang: $names" + (if (held.size > 3) " dan ${held.size - 3} lainnya." else "."),
        style = MaterialTheme.typography.bodySmall,
    )
}

/** An app's name for a uid: its label if one package has it, else [uidName]. */
private val labels = HashMap<Int, String>()

private fun uidLabel(ctx: Context, uid: Int): String = labels.getOrPut(uid) {
    ctx.packageManager.getPackagesForUid(uid)?.singleOrNull()?.let { appLabel(ctx, it) } ?: uidName(ctx, uid)
}

/** What the mode is doing now, in a sentence or two. */
private fun modeSummary(s: Snapshot, p: PolicyState): String {
    val tiers = "${p.utama.size} aplikasi didahulukan, ${p.latar.size} di Latar."
    val link = when (s.link) {
        LinkState.IDLE -> "Jaringan sedang sepi."
        LinkState.ACTIVE -> "Jaringan lancar."
        LinkState.CONGESTED -> "Jaringan padat: aplikasi Latar dan Biasa sedang ditahan."
    }
    val limit = if (s.targetDown > 0uL) " Batas unduh sekarang ${kbit(s.targetDown)}." else ""
    return "Aktif. $tiers $link$limit"
}

/** The numbers behind the mode, folded until asked for. */
@Composable
private fun DetailsCard(stats: Snapshot) {
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Rincian", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = { open = !open }) { Text(if (open) "Tutup" else "Lihat") }
            }
            if (open) StatsTable(stats)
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
        access = OnScreen.allowed(ctx)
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

/** Utama / Biasa / Latar for one app. */
@Composable
private fun TierChips(tier: Tier, onTier: (Tier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (t in Tier.entries) {
            androidx.compose.material3.FilterChip(
                selected = t == tier,
                onClick = { if (t != tier) onTier(t) },
                label = { Text(tierName(t), style = MaterialTheme.typography.labelSmall) },
            )
        }
    }
}

private fun tierName(t: Tier) = when (t) {
    Tier.UTAMA -> "Utama"
    Tier.BIASA -> "Biasa"
    Tier.LATAR -> "Latar"
}

/** What the tiers mean, and the suggested tiers in one tap. */
@Composable
private fun TierCard() {
    val ctx = LocalContext.current
    var done by remember { mutableStateOf<Int?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Tier aplikasi", style = MaterialTheme.typography.titleMedium)
            Text(
                "Utama: tidak pernah ditahan (telepon, chat, game). Biasa: bawaan. Latar: hanya memakai sisa " +
                    "kapasitas (unduhan, pembaruan, cadangan). Saat jaringan penuh, Latar ditahan lebih dulu.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { done = Policy.applySuggestions(ctx) }, modifier = Modifier.fillMaxWidth()) {
                Text("Terapkan saran tier")
            }
            done?.let {
                Text(
                    if (it == 0) "Tidak ada yang diubah: aplikasi yang dikenal sudah diatur atau tidak terpasang."
                    else "$it aplikasi diatur. Pilihan Anda sendiri tidak diubah.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun AppRow(
    row: AppLine, blocked: Boolean?, tier: Tier?, held: Boolean, onTier: (Tier) -> Unit, onBlocked: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        row.icon?.let { Image(it, null, Modifier.size(36.dp)) } ?: Spacer(Modifier.size(36.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.label, style = MaterialTheme.typography.bodyLarge)
            Text(row.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (tier != null && blocked != true) TierChips(tier, onTier)
        }
        row.traffic?.let { t ->
            Column(horizontalAlignment = Alignment.End) {
                if (held) {
                    Text("ditahan", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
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
