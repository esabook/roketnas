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
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.runtime.key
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
import dev.roketnas.vpn.Story
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import uniffi.np_core.AppTraffic
import uniffi.np_core.LinkState
import uniffi.np_core.Snapshot

/** The pages: the home screen, settings, and the pages settings push. */
internal enum class Page { HOME, SETTINGS, APPS, KEEP_ALIVE, DETAILS, HELP, ABOUT, LOGS, NOTICE, PROFILES }

class MainActivity : ComponentActivity() {

    // Before Android 13 the language picked in Settings is applied here at startup (Lang).
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(Lang.wrap(newBase))

    // Language and dark mode change without a new activity (manifest configChanges): Compose
    // follows the configuration, the bars' icons are set again, and the app's own language pick
    // stays on top of the system's.
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
        val night = isNight(newConfig)
        if (night != dark.value || Lang.wouldChange(this)) {
            dev.roketnas.ui.ScreenFade.over(this) {
                dark.value = night
                Lang.reapply(this)
            }
        } else Lang.reapply(this)
    }

    /** The theme the screen shows: changed only once the old screen is copied (ScreenFade). */
    private val dark = androidx.compose.runtime.mutableStateOf(false)

    private fun isNight(c: android.content.res.Configuration) =
        c.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    private val askVpn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (VpnService.prepare(this) == null) PriorityVpnService.start(this)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        dark.value = isNight(resources.configuration)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // The notification carries the emergency stop.
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            RoketnasTheme(dark.value) { dev.roketnas.ui.ProvideSheetHost {
                // The way back: each page remembers the one under it, and keeps its saved state
                // (scroll, folds) while a page above it is open. Pages slide as on iOS (ui/Nav.kt).
                val nav = dev.roketnas.ui.rememberPageNav(Page.HOME.name)
                val open: (Page) -> Unit = { nav.push(it.name) }
                val back: () -> Unit = { nav.pop() }
                // A language switch inside the app rebuilds the pages' text in place (Lang); their
                // saved state (scroll) stays.
                val language by Lang.generation.collectAsStateWithLifecycle()
                Box(Modifier.fillMaxSize().background(LocalIos.current.groupedBackground)) {
                    androidx.compose.runtime.key(language) {
                    dev.roketnas.ui.PageStack(nav) { name ->
                    when (Page.valueOf(name)) {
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
                    }
                    dev.roketnas.ui.SheetLayers()
                    TopToastHost()
                    dev.roketnas.ui.ScreenFade.Layer()
                }
            } }
        }
    }

    override fun onStart() {
        super.onStart()
        // Back from elsewhere: apps may have been installed, removed or updated meanwhile.
        Pkgs.forget()
    }

    override fun onResume() {
        super.onResume()
        NpTunnel.watched = true
        // A kill since the last look is noticed here too, and the tunnel comes back. Off the main
        // thread: prefs files (the first read of a new process is from disk) and binder calls,
        // in the way of the first frame. The screen follows their flows when they land.
        val app = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            AppSettings.load(app)
            if (AppSettings.wantOn.value) Watchdog.check(app, "buka", quiet = true)
            KeepAlive.load(app)
            Story.load(app)
        }
    }

    override fun onStop() {
        super.onStop()
        // A language picked in the app becomes Android's for the next start (Lang).
        Lang.commit(this)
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
    // The engine's numbers (every half second) are read by the parts that show them, not here:
    // the home screen as a whole recomposes only when the tunnel starts, stops or pauses.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Policy.load(ctx) } }
    val on = running || active

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        HomeHeader(open)
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(28.dp))
            EngineButton(
                on = on, paused = paused, starting = active && !running,
                onClick = {
                    if (on) {
                        onStop()
                    } else {
                        if (AppSettings.takeFirstStart(ctx)) Policy.applySuggestions(ctx)
                        onStart()
                    }
                },
                opening = { ProfilePicker(onManage = { open(Page.PROFILES) }) },
            )
            Spacer(Modifier.height(16.dp))
            if (forCall) {
                // Paused for a call: it comes back by itself, nothing to press.
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.home_paused_call), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.orange)
            } else if (byUser) {
                // Paused by the user: one button brings it back, blinking with the button's lamp.
                Spacer(Modifier.height(8.dp))
                val blink = rememberBlink(true)
                val orange = c.orange
                Text(
                    stringResource(R.string.home_resume),
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(50))
                        .drawBehind { drawRect(orange.copy(alpha = blinkAlpha(blink.floatValue, 0.45f))) }
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { PriorityVpnService.pause(ctx, false) }
                        .padding(vertical = 14.dp),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
            }
            if (running && !paused) {
                Spacer(Modifier.height(20.dp))
                PriorityCard(openApps = { open(Page.APPS) })
            } else if (!byUser || forCall) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(if (forCall) R.string.home_back_after_call else R.string.home_intro),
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
                DownLimit()
                HeldCard()
                StoryCard()
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The name, then the alerts' bell and settings. */
@Composable
private fun HomeHeader(open: (Page) -> Unit) {
    val c = LocalIos.current
    val alerts = rememberAlerts()
    var sheet by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The mark at the text's height: icon and name read as one.
        AppIcon()
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.app_name),
            Modifier.weight(1f),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = c.label,
        )
        HomeButtons(alerts, onAlerts = { sheet = true }, onSettings = { open(Page.SETTINGS) })
    }
    if (sheet && alerts.isNotEmpty()) AlertSheet(alerts, onDismiss = { sheet = false })
}

/** The scheduler's download limit now, once it has one; recomposes only when the shown number changes. */
@Composable
private fun DownLimit() {
    val limit by remember {
        NpTunnel.stats.map { s -> s.targetDown.takeIf { it > 0uL }?.let(::kbit) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(null, minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    limit?.let {
        Spacer(Modifier.height(12.dp))
        Tile(stringResource(R.string.home_down_limit), it, Modifier.fillMaxWidth())
    }
}

/** The launcher icon at the size of a title: the rocket on its night sky, rounded as iOS. */
@Composable
private fun AppIcon() {
    Box(
        Modifier.size(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        // The foreground is drawn for a 108 dp canvas, the rocket about 58 dp of it (tools/icon/build.py).
        Image(painterResource(R.drawable.ic_launcher_fg), null, Modifier.requiredSize(36.dp * 108 / 58))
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
    val ctx = LocalContext.current.applicationContext
    val c = LocalIos.current
    // Names and speeds worked out off the main thread; the card recomposes only when what it shows changes.
    val held by remember {
        combine(NpTunnel.apps, NpTunnel.rates) { _, _ ->
            NpTunnel.heldNow().map { (a, rate) -> HeldLine(a.uid, uidLabel(ctx, a.uid), kbit(rate.toULong())) }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(emptyList(), minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    if (held.isEmpty()) return
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.cell).padding(16.dp)) {
        Text(stringResource(R.string.home_held_now), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
        for (line in held.take(3)) key(line.uid) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(line.name, Modifier.weight(1f), fontSize = 17.sp, color = c.label, maxLines = 1)
                Text(line.rate, fontSize = 15.sp, color = c.orange, fontWeight = FontWeight.SemiBold)
            }
        }
        if (held.size > 3) {
            Text(stringResource(R.string.home_and_more, held.size - 3), Modifier.padding(top = 6.dp), fontSize = 13.sp, color = c.secondaryLabel)
        }
    }
}

private data class HeldLine(val uid: Int, val name: String, val rate: String)

/**
 * The last time Roketnas held apps back for a while, in one sentence ([Story]): what yielded, how
 * much it still moved, which First app kept going and the ping meanwhile. Shown for a day.
 */
@Composable
private fun StoryCard() {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val told by Story.last.collectAsStateWithLifecycle()
    val t = told ?: return
    val now = remember(t) { System.currentTimeMillis() }
    if (now - t.at > 86_400_000L) return
    val text = remember(t) {
        val yielded = appLabel(ctx, t.yielded).let { if (t.others > 0) ctx.getString(R.string.home_story_more, it, t.others) else it }
        val size = "%.0f MB".format(locale(ctx), t.bytes / 1_000_000.0)
        val ping = ms(ctx, t.pingMs)
        t.first?.let { ctx.getString(R.string.home_story_first, yielded, size, appLabel(ctx, it), ping) }
            ?: ctx.getString(R.string.home_story, yielded, size, ping)
    }
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.cell).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_story_title), Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
            Text(remember(t) { ago(ctx, t.at) }, fontSize = 13.sp, color = c.tertiaryLabel)
        }
        Text(text, Modifier.padding(top = 6.dp), fontSize = 15.sp, color = c.label)
    }
}

internal fun appLabel(ctx: Context, pkg: String): String = Pkgs.label(ctx, pkg)


/** An app's name for a uid: its label if one package has it, else [uidName]. */
private fun uidLabel(ctx: Context, uid: Int): String =
    Pkgs.packages(ctx, uid).singleOrNull()?.let { appLabel(ctx, it) } ?: uidName(ctx, uid)

internal fun kbit(bytesPerSecond: ULong) = "${bytesPerSecond.toLong() * 8 / 1000} kbit/s"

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
        if (app != null) AppLine(app.packageName, app.label, detail(ctx, app), app.icon, t, app.uid, app.system)
        else AppLine("uid:${t.uid}", uidName(ctx, t.uid), if (t.uid < 0) ctx.getString(R.string.home_unknown) else ctx.getString(R.string.home_app_id, t.uid), null, t, t.uid, true)
    }
    val seen = used.map { it.key }.toSet()
    return used + apps.filter { it.packageName !in seen }.map { AppLine(it.packageName, it.label, detail(ctx, it), it.icon, null, it.uid, it.system) }
}

private fun detail(ctx: Context, app: AppEntry) =
    if (app.system) ctx.getString(R.string.home_system_app, app.packageName) else app.packageName

/** A uid with no launchable app: a system service, or an app this one cannot see. */
private fun uidName(ctx: Context, uid: Int): String = when (uid) {
    -1 -> ctx.getString(R.string.home_unknown_app)
    0 -> ctx.getString(R.string.home_system_root)
    1000 -> ctx.getString(R.string.home_android)
    1051 -> ctx.getString(R.string.home_dns)
    1073 -> ctx.getString(R.string.home_network_stack)
    2000 -> ctx.getString(R.string.home_shell)
    else -> Pkgs.nameForUid(ctx, uid) ?: ctx.getString(R.string.home_other_app)
}

