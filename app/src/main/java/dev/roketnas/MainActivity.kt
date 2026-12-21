package dev.roketnas

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.roketnas.ui.TopToastHost
import dev.roketnas.ui.GlassButton
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.RoketnasTheme
import dev.roketnas.vpn.BusyPing
import dev.roketnas.vpn.NpTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.np_core.AppTraffic
import uniffi.np_core.LinkState
import uniffi.np_core.Snapshot

/** The pages: the home screen, settings, and the pages settings push. */
internal enum class Page { HOME, SETTINGS, APPS, KEEP_ALIVE, DETAILS, HELP, ABOUT, LOGS, NOTICE, PROFILES }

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
            RoketnasTheme {
                // The way back: each page remembers the one under it.
                var stack by rememberSaveable { mutableStateOf(listOf(Page.HOME.name)) }
                // Each page on the stack keeps its own saved state (scroll, folds) while a page
                // above it is open; without this, Pengaturan started at the top again on return.
                val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                val open: (Page) -> Unit = { stack = stack + it.name }
                val back: () -> Unit = {
                    saved.removeState("${stack.size - 1}:${stack.last()}") // the page left behind starts fresh next time
                    stack = stack.dropLast(1)
                }
                Box(Modifier.fillMaxSize().background(LocalIos.current.groupedBackground)) {
                    saved.SaveableStateProvider("${stack.size - 1}:${stack.last()}") {
                    when (Page.valueOf(stack.last())) {
                        Page.HOME -> Home(onStart = ::startVpn, onStop = { PriorityVpnService.stop(this@MainActivity) }, open = open)
                        Page.SETTINGS -> SettingsPage(onBack = back, open = open)
                        Page.APPS -> AppsPage(onBack = back, open = open)
                        Page.KEEP_ALIVE -> KeepAlivePage(onBack = back)
                        Page.DETAILS -> DetailsPage(onBack = back)
                        Page.HELP -> HelpScreen(onBack = back)
                        Page.ABOUT -> AboutPage(onBack = back, open = open)
                        Page.LOGS -> LogsPage(onBack = back)
                        Page.NOTICE -> NoticePage(onBack = back)
                        Page.PROFILES -> ProfilesPage(onBack = back)
                    }
                    }
                    TopToastHost()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        NpTunnel.watched = true
        // A kill since the last look is noticed here too, and the tunnel comes back.
        AppSettings.load(this)
        if (AppSettings.wantOn.value) Watchdog.check(this, "buka", quiet = true)
        KeepAlive.load(this)
    }

    override fun onPause() {
        NpTunnel.watched = false
        super.onPause()
    }

    private fun startVpn() {
        val ask = VpnService.prepare(this)
        if (ask == null) PriorityVpnService.start(this) else askVpn.launch(ask)
    }
}

/**
 * The home screen: the name, the alerts and settings at the top; the one button (RISET §4
 * Usable) and what matters while it is on: the ping while busy, what is held back.
 */
@Composable
private fun Home(onStart: () -> Unit, onStop: () -> Unit, open: (Page) -> Unit) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val running by PriorityVpnService.running.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val active by PriorityVpnService.active.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val forCall by PriorityVpnService.pausedForCall.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val byUser by PriorityVpnService.paused.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val paused = forCall || byUser
    val error by PriorityVpnService.lastError.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val stats by NpTunnel.stats.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val lifted by NpTunnel.lifted.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Policy.load(ctx) } }
    val policy by Policy.state.collectAsStateWithLifecycle()
    val alerts = rememberAlerts()
    var sheet by remember { mutableStateOf(false) }
    val on = running || active

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon()
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.app_name),
                Modifier.weight(1f),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = c.label,
            )
            AlertSlots(alerts, onOpen = { sheet = true })
            Spacer(Modifier.width(8.dp))
            GlassButton(Glyphs.gear, "Pengaturan", { open(Page.SETTINGS) })
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(36.dp))
            PowerButton(on = on, paused = paused, starting = active && !running) {
                if (on) {
                    onStop()
                } else {
                    if (AppSettings.takeFirstStart(ctx)) Policy.applySuggestions(ctx)
                    onStart()
                }
            }
            Spacer(Modifier.height(28.dp))
            Text("Prioritas Komunikasi", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = c.label)
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    forCall -> "Dijeda selama panggilan"
                    byUser -> "Dijeda"
                    running -> "Aktif"
                    active -> "Menyalakan…"
                    else -> "Mati"
                },
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    paused -> c.orange
                    running -> c.green
                    else -> c.secondaryLabel
                },
            )
            if (byUser && !forCall) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Lanjutkan",
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { PriorityVpnService.pause(ctx, false) }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    fontSize = 17.sp,
                    color = c.blue,
                )
            }
            if (running && !paused) {
                Spacer(Modifier.height(20.dp))
                PriorityCard(stats.link, policy, lifted, openApps = { open(Page.APPS) })
            } else {
                Spacer(Modifier.height(8.dp))
                Text(
                    if (paused) {
                        "Menyala lagi setelah panggilan selesai."
                    } else {
                        "Saat jaringan lambat, chat, telepon, dan game didahulukan; unduhan dan pembaruan di " +
                            "latar menunggu giliran."
                    },
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    color = c.secondaryLabel,
                    textAlign = TextAlign.Center,
                )
            }
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, fontSize = 15.sp, color = c.red, textAlign = TextAlign.Center)
            }
            if (running && !paused) {
                Spacer(Modifier.height(12.dp))
                PingTiles(stats)
                HeldCard()
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (sheet && alerts.isNotEmpty()) AlertSheet(alerts, onDismiss = { sheet = false })
}

/** The launcher icon at the size of a title: the rocket on its night sky, rounded as iOS. */
@Composable
private fun AppIcon() {
    Box(
        Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(colorResource(R.color.ic_launcher_bg)),
        contentAlignment = Alignment.Center,
    ) {
        // The foreground is drawn for a 108 dp canvas with its art inside the middle 66 dp.
        Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.requiredSize(36.dp * 108 / 66))
    }
}

/** The one switch: a large round button, green while on. */
@Composable
private fun PowerButton(on: Boolean, paused: Boolean, starting: Boolean, onClick: () -> Unit) {
    val c = LocalIos.current
    val fill by animateColorAsState(
        when {
            paused -> c.orange
            starting -> c.blue
            on -> c.green
            else -> c.cell
        },
        label = "power",
    )
    val glyph = if (on || paused) Color.White else c.secondaryLabel
    Box(
        Modifier
            .size(188.dp)
            .shadow(if (on) 24.dp else 10.dp, CircleShape, ambientColor = fill, spotColor = fill)
            .clip(CircleShape)
            .background(fill)
            .then(if (on || paused) Modifier else Modifier.border(1.dp, c.separator, CircleShape))
            .clickable(role = Role.Button, onClickLabel = if (on) "Matikan" else "Nyalakan", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Glyphs.power, null, Modifier.size(64.dp), tint = glyph)
            Spacer(Modifier.height(6.dp))
            Text(if (on) "Matikan" else "Nyalakan", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = glyph)
        }
    }
}

/**
 * The proof (RISET §4 Usable no. 4): the ping a chat or game packet waits now while something
 * downloads, beside the quiet link's ([BusyPing]), and the download limit.
 */
@Composable
private fun PingTiles(s: Snapshot) {
    val meter by BusyPing.meter.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("Ping saat sibuk", meter.busyMs?.let(::ms) ?: "—", Modifier.weight(1f))
        Tile("Saat sepi", meter.idleMs?.let(::ms) ?: "—", Modifier.weight(1f))
    }
    if (meter.busyMs == null) {
        Text(
            "Ping saat sibuk terukur saat ada unduhan.",
            Modifier.padding(top = 8.dp),
            fontSize = 13.sp,
            color = LocalIos.current.secondaryLabel,
        )
    }
    if (s.targetDown > 0uL) {
        Spacer(Modifier.height(12.dp))
        Tile("Batas unduh sekarang", kbit(s.targetDown), Modifier.fillMaxWidth())
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    val c = LocalIos.current
    Column(modifier.clip(RoundedCornerShape(22.dp)).background(c.cell).padding(16.dp)) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
        Spacer(Modifier.height(4.dp))
        Text(value, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = c.label)
    }
}

/** The apps held back now and how fast they still go (RISET §4 Usable no. 4). */
@Composable
private fun HeldCard() {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val apps by NpTunnel.apps.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val rates by NpTunnel.rates.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val held = remember(apps, rates) { NpTunnel.heldNow() }
    if (held.isEmpty()) return
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.cell).padding(16.dp)) {
        Text("Ditahan sekarang", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
        for ((a, rate) in held.take(3)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(uidLabel(ctx, a.uid), Modifier.weight(1f), fontSize = 17.sp, color = c.label, maxLines = 1)
                Text(kbit(rate.toULong()), fontSize = 15.sp, color = c.orange, fontWeight = FontWeight.SemiBold)
            }
        }
        if (held.size > 3) {
            Text("dan ${held.size - 3} lainnya", Modifier.padding(top = 6.dp), fontSize = 13.sp, color = c.secondaryLabel)
        }
    }
}

internal fun appLabel(ctx: Context, pkg: String): String = runCatching {
    ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

internal fun ms(v: Int) = if (v < 1000) "$v ms" else "%.1f dtk".format(java.util.Locale.forLanguageTag("id"), v / 1000.0)

/** An app's name for a uid: its label if one package has it, else [uidName]. */
private val labels = HashMap<Int, String>()

private fun uidLabel(ctx: Context, uid: Int): String = labels.getOrPut(uid) {
    ctx.packageManager.getPackagesForUid(uid)?.singleOrNull()?.let { appLabel(ctx, it) } ?: uidName(ctx, uid)
}

internal fun kbit(bytesPerSecond: ULong) = "${bytesPerSecond.toLong() * 8 / 1000} kbit/s"

/** A capacity and how sure: confident once the link was seen full, else only "at least". */
internal fun capacity(bytesPerSecond: ULong, confidence: UByte) = when {
    bytesPerSecond == 0uL -> "Belum tahu"
    confidence == 0.toUByte() -> "≥ ${kbit(bytesPerSecond)}"
    else -> "${kbit(bytesPerSecond)} (yakin $confidence%)"
}

internal fun mb(bytes: ULong) = "%.1f MB".format(bytes.toDouble() / (1 shl 20))

/** One line of the app list: an installed app, or a uid that used the network without one. */
internal data class AppLine(
    val key: String, val label: String, val detail: String, val icon: ImageBitmap?, val traffic: AppTraffic?,
    val uid: Int, val system: Boolean,
) {
    /** The package, for an installed app (only those can be blocked). */
    val pkg: String? get() = key.takeUnless { it.startsWith("uid:") }
}

/**
 * The apps that used the network first, the most first, then the rest by name. Several
 * packages can share a uid; the traffic goes to the first, and the others show none.
 */
internal fun rows(ctx: Context, apps: List<AppEntry>, traffic: List<AppTraffic>): List<AppLine> {
    val byUid = apps.groupBy { it.uid }
    val used = traffic.map { t ->
        val app = byUid[t.uid]?.first()
        if (app != null) AppLine(app.packageName, app.label, detail(app), app.icon, t, app.uid, app.system)
        else AppLine("uid:${t.uid}", uidName(ctx, t.uid), if (t.uid < 0) "tidak diketahui" else "uid ${t.uid}", null, t, t.uid, true)
    }
    val seen = used.map { it.key }.toSet()
    return used + apps.filter { it.packageName !in seen }.map { AppLine(it.packageName, it.label, detail(it), it.icon, null, it.uid, it.system) }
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

internal fun tierName(t: Tier) = when (t) {
    Tier.UTAMA -> "Utama"
    Tier.BIASA -> "Biasa"
    Tier.LATAR -> "Mengalah"
}
