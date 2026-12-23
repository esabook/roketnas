package dev.roketnas

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.roketnas.ui.Segmented
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.roketnas.field.FieldLog
import dev.roketnas.ui.ActionRow
import dev.roketnas.ui.Block
import dev.roketnas.ui.GroupScope
import dev.roketnas.ui.GlassButton
import androidx.compose.ui.res.stringResource
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.IosPage
import dev.roketnas.ui.IosSheet
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.Row
import dev.roketnas.ui.CompactRow
import dev.roketnas.ui.JOINED_GAP
import dev.roketnas.ui.joinedShape
import dev.roketnas.ui.IosMenuHeader
import dev.roketnas.ui.IosMenuDivider
import dev.roketnas.ui.IosMenuItem
import dev.roketnas.ui.IosMenu
import dev.roketnas.ui.MenuChoice
import dev.roketnas.ui.ToggleRow
import dev.roketnas.ui.group
import dev.roketnas.ui.groupItems
import dev.roketnas.vpn.LastSeen
import dev.roketnas.vpn.NpTunnel
import dev.roketnas.vpn.Usage
import dev.roketnas.vpn.OnScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import uniffi.np_core.AppTraffic
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.withContext
import uniffi.np_core.LinkState
import uniffi.np_core.Snapshot

/** Counts up each time the screen comes back, so what the system tells is read again. */
@Composable
internal fun resumeTurn(): Int {
    var turn by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        turn++
        onPauseOrDispose { }
    }
    return turn
}

/** Settings, in the manner of iOS 26 Settings: grouped rows, a page per topic. */
@Composable
internal fun SettingsPage(onBack: () -> Unit, open: (Page) -> Unit) {
    val ctx = LocalContext()
    val c = LocalIos.current
    val turn = resumeTurn()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { AppSettings.load(ctx); KeepAlive.load(ctx) } }
    val lift by AppSettings.liftOnScreen.collectAsStateWithLifecycle()
    val askBoost by AppSettings.askBoost.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { dev.roketnas.vpn.Boost.load(ctx) } }
    val never by dev.roketnas.vpn.Boost.never.collectAsStateWithLifecycle()
    val metered by AppSettings.forceMetered.collectAsStateWithLifecycle()
    val tcpForLatar by AppSettings.tcpForLatar.collectAsStateWithLifecycle()
    // Data Saver as it applies to Roketnas: off, on and Roketnas exempt, or on.
    val saver = remember(turn) {
        runCatching { ctx.getSystemService(android.net.ConnectivityManager::class.java)?.restrictBackgroundStatus }.getOrNull()
    }
    var tileAdded by remember { mutableStateOf(false) }
    val pauseOnCall by AppSettings.pauseOnCall.collectAsStateWithLifecycle()
    val active by PriorityVpnService.active.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val watching by PriorityVpnService.callWatch.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val policy by Policy.state.collectAsStateWithLifecycle()
    val keep by KeepAlive.state.collectAsStateWithLifecycle()
    val access = remember(turn) { OnScreen.allowed(ctx) }
    var usageSheet by remember { mutableStateOf(false) }
    if (usageSheet) UsageAccessSheet { usageSheet = false }
    val exempt = remember(turn) { Watchdog.batteryExempt(ctx) }
    val guide = remember { BatteryGuide.forThisPhone() }
    val stepsDone = remember(turn, keep.ticked) { guide.steps.indices.count { KeepAlive.done(ctx, guide, it) == true } }
    // Off the main thread: listing and sizing files is disk work (StrictMode, tools/uitest.py).
    val logs by produceState(0 to 0L, turn) {
        value = withContext(Dispatchers.IO) { FieldLog.files(ctx).filter { it.name[0].isDigit() }.let { f -> f.size to f.sumOf { it.length() } } }
    }
    var phoneDenied by remember { mutableStateOf(false) }
    val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        phoneDenied = !granted
        if (granted) AppSettings.setPauseOnCall(ctx, true)
    }

    IosPage(stringResource(R.string.c_settings), back = "Roketnas", onBack = onBack, action = { LanguageSwitch() }) {
        group(
            header = ctx.getString(R.string.s_comm_header),
            info = ctx.getString(R.string.s_comm_info),
        ) {
            ToggleRow(
                stringResource(R.string.s_lift), lift, { AppSettings.setLiftOnScreen(ctx, it) },
                Glyphs.arrowUp, c.blue,
                subtitle = stringResource(if (lift && !access) R.string.s_needs_usage else R.string.s_lift_sub),
                subtitleColor = if (lift && !access) c.red else null,
            )
            if (lift && !access) ActionRow(stringResource(R.string.s_grant_usage), { usageSheet = true })
            ToggleRow(stringResource(R.string.s_ask_boost), askBoost, { AppSettings.setAskBoost(ctx, it) }, Glyphs.bell, c.orange)
            if (askBoost && never.isNotEmpty()) {
                // Counted by app name: the Download Manager is several packages sharing one uid.
                val apps = remember(never) { never.map { Pkgs.label(ctx, it) }.toSet().size }
                ActionRow(stringResource(R.string.s_ask_again, apps), { dev.roketnas.vpn.Boost.askAgain(ctx) })
            }
            ToggleRow(
                stringResource(R.string.s_pause_on_call), pauseOnCall,
                { want ->
                    val needAsk = want && Build.VERSION.SDK_INT >= 31 &&
                        ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED
                    if (needAsk) askPhone.launch(Manifest.permission.READ_PHONE_STATE) else AppSettings.setPauseOnCall(ctx, want)
                },
                Glyphs.pause, c.green,
                subtitle = when {
                    phoneDenied -> stringResource(R.string.s_phone_denied)
                    pauseOnCall && active && !watching -> stringResource(R.string.s_call_unreadable)
                    else -> null
                },
                subtitleColor = c.red,
            )
        }
        group(
            header = ctx.getString(R.string.s_apps_header),
            // In the rows' order: profile, app priority, strict mode.
            info = ctx.getString(R.string.s_apps_info),
        ) {
            ProfileRow { open(Page.PROFILES) }
            Row(
                stringResource(R.string.s_app_priority), Glyphs.star, c.orange, chevron = true,
                onClick = { open(Page.APPS) },
            ) {
                // How many are Utama and Latar, as the badges with a count.
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    TierDot(look(Tier.UTAMA), 18.dp)
                    Text(" ${policy.utama.size}", fontSize = 17.sp, color = c.secondaryLabel)
                    Spacer(Modifier.width(10.dp))
                    TierDot(look(Tier.LATAR), 18.dp)
                    Text(" ${policy.latar.size}", fontSize = 17.sp, color = c.secondaryLabel)
                }
            }
            ToggleRow(stringResource(R.string.s_strict), policy.strict, { Policy.setStrict(ctx, it) }, Glyphs.shield, c.red)
            ToggleRow(
                stringResource(R.string.s_tcp_for_latar), tcpForLatar, { AppSettings.setTcpForLatar(ctx, it) },
                Glyphs.moon, c.indigo, subtitle = stringResource(R.string.s_tcp_for_latar_sub),
            )
        }
        group(
            header = ctx.getString(R.string.s_data_header),
            // In the rows' order: treat as metered, Data Saver.
            info = ctx.getString(R.string.s_data_info),
        ) {
            ToggleRow(stringResource(R.string.s_metered), metered, { AppSettings.setForceMetered(ctx, it) }, Glyphs.data, c.indigo)
            val restricted = saver == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
            Row(
                stringResource(R.string.s_data_saver), Glyphs.saver, c.green,
                value = when (saver) {
                    null -> null
                    android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED -> stringResource(R.string.s_off)
                    else -> stringResource(R.string.s_on)
                },
                subtitle = if (restricted) stringResource(R.string.s_saver_limits_us) else null, subtitleColor = c.red,
                chevron = true, onClick = { openDataSaver(ctx) },
            )
            if (restricted) ActionRow(stringResource(R.string.s_exempt_roketnas), { openDataExemption(ctx) })
        }
        group(header = ctx.getString(R.string.s_display_header)) {
            Row(stringResource(R.string.s_notifications), Glyphs.bell, c.red, chevron = true, onClick = { open(Page.NOTICE) })
            if (Build.VERSION.SDK_INT >= 33) {
                Row(
                    stringResource(R.string.s_qs_tile), Glyphs.tile, c.blue,
                    value = if (tileAdded) stringResource(R.string.s_added) else null, chevron = !tileAdded,
                    onClick = { QuickTile.requestAdd(ctx) { tileAdded = it } },
                )
            }
        }
        group(
            header = ctx.getString(R.string.s_keep_header),
            info = ctx.getString(R.string.s_keep_info),
        ) {
            Row(
                stringResource(R.string.s_setup_steps), Glyphs.battery, c.green,
                value = stringResource(R.string.s_steps_done, stepsDone, guide.steps.size), chevron = true,
                onClick = { open(Page.KEEP_ALIVE) },
            )
            if (!exempt && guide.site != "xiaomi") {
                ActionRow(stringResource(R.string.s_battery_exempt), { askBatteryExemption(ctx) })
            }
            Row(stringResource(R.string.s_always_on_vpn), Glyphs.power, c.gray, chevron = true, onClick = { openVpnSettings(ctx) })
        }
        group(header = ctx.getString(R.string.s_field_header)) {
            Row(
                stringResource(R.string.s_logs), Glyphs.doc, c.orange,
                value = if (logs.first == 0) stringResource(R.string.s_none_yet) else ctx.resources.getQuantityString(R.plurals.s_days, logs.first, logs.first), chevron = true,
                onClick = { open(Page.LOGS) },
            )
        }
        group {
            Row(stringResource(R.string.s_details), Glyphs.chart, c.teal, chevron = true, onClick = { open(Page.DETAILS) })
            Row(stringResource(R.string.s_help_limits), Glyphs.question, c.blue, chevron = true, onClick = { open(Page.HELP) })
            Row(stringResource(R.string.s_about_roketnas), Glyphs.info, c.gray, chevron = true, onClick = { open(Page.ABOUT) })
        }
        item {
            Text(
                "Roketnas ${remember { versionName(ctx) }}",
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 32.dp),
                fontSize = 13.sp,
                color = c.tertiaryLabel,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** EN | ID in the toolbar: the app's language, whatever the system's. */
@Composable
private fun LanguageSwitch() {
    val ctx = LocalContext()
    val activity = ctx as? android.app.Activity ?: return
    val now = Lang.current(ctx)
    Segmented(
        listOf("EN", "ID"), if (now == "id") 1 else 0,
        { Lang.set(activity, if (it == 1) "id" else "en") },
        Modifier.width(96.dp).semantics { contentDescription = ctx.getString(R.string.c_language) },
    )
}

/**
 * The field log (Uji lapangan): what is recorded, each day's file (a tap shares that day), and
 * share or delete all from the bar.
 */
@Composable
internal fun LogsPage(onBack: () -> Unit) {
    val ctx = LocalContext()
    val c = LocalIos.current
    val turn = resumeTurn()
    var cleared by remember { mutableStateOf(0) }
    var askClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Each day's file and its size, read off the main thread.
    val files by produceState(emptyList<Pair<java.io.File, Long>>(), turn, cleared) {
        value = withContext(Dispatchers.IO) {
            FieldLog.files(ctx).filter { it.name[0].isDigit() }.sortedByDescending { it.name }.map { it to it.length() }
        }
    }
    /** Shares [only] (all if null): the intent is built off the main thread (it reads the files). */
    val share: (List<java.io.File>?) -> Unit = { only ->
        scope.launch { withContext(Dispatchers.IO) { FieldLog.shareIntent(ctx, only) }?.let(ctx::startActivity) }
    }
    val access = remember(turn) { OnScreen.allowed(ctx) }
    var usageSheet by remember { mutableStateOf(false) }
    if (usageSheet) UsageAccessSheet { usageSheet = false }
    IosPage(
        stringResource(R.string.s_logs),
        back = stringResource(R.string.c_settings),
        onBack = onBack,
        action = {
            if (files.isNotEmpty()) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(JOINED_GAP)) {
                    GlassButton(Glyphs.share, stringResource(R.string.s_share_all_logs), { share(null) }, shape = joinedShape(0, 2))
                    GlassButton(Glyphs.trash, stringResource(R.string.s_delete_all_logs), { askClear = true }, tint = c.red, shape = joinedShape(1, 2))
                }
            }
        },
    ) {
        group(
            header = ctx.getString(R.string.s_field_header),
            info = ctx.getString(R.string.s_logs_info),
            icons = false,
        ) {
            CompactRow(
                stringResource(R.string.s_days_logged),
                if (files.isEmpty()) stringResource(R.string.s_none_yet) else ctx.resources.getQuantityString(R.plurals.s_days, files.size, files.size),
            )
            CompactRow(stringResource(R.string.s_size), "${files.sumOf { it.second } shr 10} KB")
        }
        if (!access) {
            group(info = null) {
                ActionRow(stringResource(R.string.s_grant_usage), { usageSheet = true })
            }
        }
        if (files.isNotEmpty()) {
            group(header = ctx.getString(R.string.s_by_day), icons = false) {
                for ((f, size) in files) {
                    Row(
                        f.name.removeSuffix(".csv"),
                        value = "${size shr 10} KB",
                        trailing = { Icon(Glyphs.share, stringResource(R.string.c_share), Modifier.size(18.dp), tint = c.blue) },
                        onClick = { share(listOf(f)) },
                    )
                }
            }
        }
    }
    if (askClear) {
        dev.roketnas.ui.IosAlert(
            stringResource(R.string.s_delete_logs_title),
            stringResource(R.string.s_delete_logs_body),
            stringResource(R.string.c_delete), { scope.launch { withContext(Dispatchers.IO) { FieldLog.clear(ctx) }; cleared++ } }, { askClear = false },
            destructive = true, cancel = stringResource(R.string.c_cancel),
        )
    }
}

/** What the status notification shows, and how often it follows the engine. */
@Composable
internal fun NoticePage(onBack: () -> Unit) {
    val ctx = LocalContext()
    val c = LocalIos.current
    LaunchedEffect(Unit) { AppSettings.load(ctx) }
    val ping by AppSettings.noticePing.collectAsStateWithLifecycle()
    val icons by AppSettings.noticeIcons.collectAsStateWithLifecycle()
    val every by AppSettings.noticeEvery.collectAsStateWithLifecycle()
    IosPage(stringResource(R.string.s_notifications), back = stringResource(R.string.c_settings), onBack = onBack) {
        group(
            header = ctx.getString(R.string.s_notice_header),
            info = ctx.getString(R.string.s_notice_info),
        ) {
            ToggleRow(stringResource(R.string.s_show_ping), ping, { AppSettings.setNotice(ctx, ping = it) }, Glyphs.chart, c.teal)
            ToggleRow(stringResource(R.string.s_show_icons), icons, { AppSettings.setNotice(ctx, icons = it) }, Glyphs.star, c.orange)
        }
        group(
            header = ctx.getString(R.string.s_update_every),
            info = ctx.getString(R.string.s_update_info),
            icons = false,
        ) {
            Block {
                val choices = AppSettings.NOTICE_EVERY_CHOICES
                dev.roketnas.ui.Segmented(
                    choices.map { ctx.getString(R.string.c_seconds, it.toString()) }, choices.indexOf(every).coerceAtLeast(0),
                    { AppSettings.setNotice(ctx, every = choices[it]) },
                    Modifier.fillMaxWidth(),
                )
            }
        }
        group {
            Row(stringResource(R.string.s_system_settings), Glyphs.gear, c.gray, chevron = true, onClick = {
                runCatching {
                    ctx.startActivity(
                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, Notice.CHANNEL),
                    )
                }
            })
        }
    }
}

/** A small round-ish icon button inside a row (30 dp, tinted pale). */
@Composable
private fun SmallIconButton(
    glyph: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color,
    shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(width = 40.dp, height = 34.dp)
            .clip(shape)
            .background(tint.copy(alpha = 0.12f))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyph, label, Modifier.size(18.dp), tint = tint)
    }
}

/** The app, its version, what it does and what it is built on (as clumsy-droid's About). */
@Composable
internal fun AboutPage(onBack: () -> Unit, open: (Page) -> Unit) {
    val ctx = LocalContext()
    val c = LocalIos.current
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
            ?.let { ctx.getString(R.string.ab_version, it.versionName, androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it)) } ?: ""
    }
    IosPage(
        stringResource(R.string.c_about), back = stringResource(R.string.c_settings), onBack = onBack, showTitle = false,
        action = { GlassButton(Glyphs.share, stringResource(R.string.l_share_app), { Links.shareReleases(ctx) }) },
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(80.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF16233A)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(androidx.compose.ui.res.painterResource(R.drawable.ic_launcher_fg), null, Modifier.size(120.dp))
                }
                Spacer(Modifier.height(12.dp))
                Text("Roketnas", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = c.label)
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.ab_tagline),
                    Modifier.padding(horizontal = 40.dp),
                    fontSize = 15.sp,
                    color = c.secondaryLabel,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(version, fontSize = 13.sp, color = c.tertiaryLabel)
            }
        }
        group(header = ctx.getString(R.string.ab_updates)) { UpdateRow() }
        group(header = ctx.getString(R.string.ab_how), info = ctx.getString(R.string.ab_how_info)) {
            Row(stringResource(R.string.ab_help), Glyphs.question, c.blue, subtitle = stringResource(R.string.ab_help_sub), chevron = true, onClick = { open(Page.HELP) })
            Row(stringResource(R.string.ab_results), Glyphs.chart, c.indigo, subtitle = stringResource(R.string.ab_results_sub), chevron = true,
                onClick = { Links.open(ctx, Links.results(ctx)) })
        }
        group(header = ctx.getString(R.string.c_about)) {
            Row(stringResource(R.string.ab_privacy), Glyphs.shield, c.green, subtitle = stringResource(R.string.ab_privacy_sub))
            Row(stringResource(R.string.ab_source), Glyphs.code, c.gray, subtitle = stringResource(R.string.ab_source_sub), chevron = true,
                onClick = { Links.open(ctx, Links.SOURCE) })
            Row(stringResource(R.string.ab_engine), Glyphs.layers, c.teal, subtitle = stringResource(R.string.ab_engine_sub), chevron = true,
                onClick = { Links.open(ctx, Links.ENGINE) })
        }
        group(header = ctx.getString(R.string.ab_support)) {
            Row(stringResource(R.string.ab_contact), Glyphs.send, c.blue, subtitle = stringResource(R.string.ab_contact_sub), chevron = true,
                onClick = { Links.open(ctx, Links.telegram(ctx)) })
            Row(stringResource(R.string.c_donate), Glyphs.heart, c.red, subtitle = stringResource(R.string.ab_donate_sub), chevron = true,
                onClick = { Links.open(ctx, Links.DONATE) })
        }
        item {
            Text(
                stringResource(R.string.ab_footer),
                Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 32.dp),
                fontSize = 13.sp,
                color = c.tertiaryLabel,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/**
 * The update row: checked against GitHub's latest release only when tapped (F-Droid counts a
 * check nobody asked for as tracking). A newer one is downloaded by the browser (the .apk), and
 * Android installs it from there.
 */
@Composable
private fun GroupScope.UpdateRow() {
    val ctx = LocalContext()
    val c = LocalIos.current
    val scope = rememberCoroutineScope()
    val state by Update.state.collectAsStateWithLifecycle()
    val ask = { scope.launch { Update.check(ctx) }; Unit }
    val check = stringResource(R.string.ab_update_check)
    when (val s = state) {
        is Update.State.Available -> Row(
            stringResource(R.string.ab_update_get, s.version), Glyphs.download, c.green, titleColor = c.blue,
            subtitle = stringResource(R.string.ab_update_get_sub), chevron = true, onClick = { Links.open(ctx, s.url) },
        )
        Update.State.Current -> Row(check, Glyphs.download, c.green, subtitle = stringResource(R.string.ab_update_current), onClick = ask)
        is Update.State.Failed -> Row(check, Glyphs.download, c.green, subtitle = stringResource(R.string.ab_update_failed), onClick = ask)
        Update.State.Idle -> Row(check, Glyphs.download, c.green, subtitle = stringResource(R.string.ab_update_idle), onClick = ask)
        Update.State.Checking -> Row(check, Glyphs.download, c.green, value = stringResource(R.string.ab_update_checking))
    }
}

/** The tiers: what they mean, the suggestions in one tap, and each app's. */
@Composable
internal fun AppsPage(onBack: () -> Unit, open: (Page) -> Unit) {
    val ctx = LocalContext()
    val c = LocalIos.current
    val policy by Policy.state.collectAsStateWithLifecycle()
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    // The view's prefs: their file is read off the main thread, with the apps, before the order.
    var prefs by remember { mutableStateOf<android.content.SharedPreferences?>(null) }
    var sort by remember { mutableStateOf(AppSort.NAME) }
    var grouped by remember { mutableStateOf(false) }
    var byTier by remember { mutableStateOf(false) }
    // Folded groups, by name (without the count), kept for the next visit.
    var folded by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(Unit) {
        val (v, list) = withContext(Dispatchers.IO) {
            ctx.getSharedPreferences(VIEW_PREFS, Context.MODE_PRIVATE).also { it.all } to Apps.load(ctx)
        }
        sort = AppSort.entries.getOrElse(v.getInt(SORT, 0)) { AppSort.NAME }
        grouped = v.getBoolean(GROUPED, false)
        byTier = v.getBoolean(BY_TIER, false)
        folded = v.getStringSet(FOLDED, emptySet())!!.toSet()
        prefs = v
        apps = list
    }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { LastSeen.load(ctx) } }
    // One callback for every row (a new lambda per row recomposed all of them on each traffic update).
    val choose: (String?, Tier?) -> Unit = remember {
        { pkg, choice ->
            if (pkg != null) {
                if (choice == null) {
                    Policy.setBlocked(ctx, pkg, true)
                } else {
                    if (pkg in Policy.state.value.blocked) Policy.setBlocked(ctx, pkg, false)
                    Policy.setTier(ctx, pkg, choice)
                }
            }
        }
    }
    // Edit: every row shows its four choices at once (a tap on a row opens them otherwise).
    var editing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Usage.load(ctx) } }
    // The list as it shows, worked out off the main thread from the engine's half-second numbers:
    // the page recomposes only when something shown changes (a row's text, a group), and a row
    // only when its own line does. The order is fixed when the page opens or the sort changes:
    // re-sorting on each traffic update made the list jump. What each row says still follows.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val shown by produceState<AppsView?>(null, apps, sort, grouped, byTier) {
        val list = apps ?: return@produceState
        val order = withContext(Dispatchers.Default) {
            sorted(rows(ctx, list, NpTunnel.apps.value), sort, LastSeen.at.value, Usage.totals.value).map { it.key }
        }
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            combine(Policy.state, NpTunnel.apps, NpTunnel.rates, Usage.totals, LastSeen.at) { policy, traffic, rates, totals, seen ->
                appsView(ctx, list, order, policy, traffic, rates, totals, seen.takeIf { sort == AppSort.LAST }, grouped, byTier)
            }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { value = it }
        }
    }

    IosPage(
        stringResource(R.string.s_app_priority),
        back = stringResource(R.string.c_back),
        onBack = onBack,
        action = {
            // One joined group: edit, sort. Saving a Custom set is on the Profil page.
            val n = 2
            val k = 0
            Row(horizontalArrangement = Arrangement.spacedBy(JOINED_GAP)) {
                GlassButton(
                    Glyphs.pencil,
                    stringResource(if (editing) R.string.s_finish_editing else R.string.s_edit_all),
                    { editing = !editing },
                    tint = if (editing) Color.White else c.label,
                    fill = if (editing) c.blue else c.glass,
                    shape = joinedShape(k, n),
                )
                SortMenu(sort, grouped, byTier, joinedShape(k + 1, n), onSort = {
                    sort = it
                    prefs?.edit()?.putInt(SORT, it.ordinal)?.apply()
                }, onGrouped = {
                    grouped = it
                    prefs?.edit()?.putBoolean(GROUPED, it)?.apply()
                }, onByTier = {
                    byTier = it
                    prefs?.edit()?.putBoolean(BY_TIER, it)?.apply()
                })
            }
        },
    ) {
        group(
            footer = ctx.getString(R.string.s_apps_footer),
        ) {
            ProfileRow { open(Page.PROFILES) }
        }
        val view = shown
        if (view == null) {
            item { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
        } else {
            if (view.noUtama) {
                group(header = ctx.getString(R.string.c_tier_first), icons = false) {
                    Row(stringResource(R.string.s_no_first), subtitle = stringResource(R.string.s_no_first_hint))
                }
            }
            for ((id, header, rows) in view.slots) {
                if (rows.isEmpty()) continue
                val isFolded = id in folded
                groupItems(
                    rows,
                    key = { it.key },
                    header = "$header (${rows.size})",
                    headerKey = id,
                    collapsed = isFolded,
                    onHeader = {
                        folded = if (isFolded) folded - id else folded + id
                        prefs?.edit()?.putStringSet(FOLDED, folded)?.apply()
                    },
                ) { row -> AppRow(row, editing = editing, onChoose = choose) }
            }
        }
        if (Usage.since > 0) {
            item {
                Text(
                    ctx.getString(
                        R.string.s_usage_since,
                        java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, locale(ctx)).format(java.util.Date(Usage.since)),
                    ),
                    Modifier.padding(horizontal = 36.dp, vertical = 12.dp),
                    fontSize = 13.sp,
                    color = c.secondaryLabel,
                )
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

/** One app's line as the list shows it: everything [AppRow] needs, worked out already. */
private data class AppView(
    val key: String, val pkg: String?, val label: String, val icon: androidx.compose.ui.graphics.ImageBitmap?,
    val line: String, val blocked: Boolean?, val tier: Tier?, val held: String?,
)

/** One group of the list: [id] stays the same in every language (the folded set in prefs keeps it). */
private data class Slot(val id: String, val title: String, val rows: List<AppView>)

/** The list: whether Utama is empty, then each group's name and its apps. */
private data class AppsView(val noUtama: Boolean, val slots: List<Slot>)

private fun appsView(
    ctx: Context, apps: List<AppEntry>, order: List<String>, policy: PolicyState, traffic: List<AppTraffic>,
    rates: Map<Int, Long>, totals: Map<Int, Pair<Long, Long>>, seen: Map<Int, Long>?, grouped: Boolean, byTier: Boolean,
): AppsView {
    val lines = rows(ctx, apps, traffic).associateBy { it.key }
    val known = order.toHashSet()
    val all = order.mapNotNull { lines[it] } + lines.values.filter { it.key !in known }
    val now = System.currentTimeMillis()
    fun view(row: AppLine): AppView {
        val total = totals[row.uid]
        val t = row.traffic
        val line = when {
            total == null -> row.detail
            else -> "↓ ${mb(total.first.toULong())} · ↑ ${mb(total.second.toULong())}" +
                (if (t != null && t.flowsBlocked > 0uL) " · " + ctx.getString(R.string.s_blocked_count, t.flowsBlocked.toString()) else "")
        } + (seen?.get(row.uid)?.let { " · ${ago(ctx, it, now)}" } ?: "")
        val rate = t?.let { rates[it.uid] }
        // Held back now and still moving at least 1 kbit/s (as NpTunnel.heldNow).
        val held = if (t != null && t.held && (rate ?: 0L) * 8 >= 1000) ctx.getString(R.string.c_yielding) + " · " + kbit(rate!!.toULong()) else null
        val pkg = row.pkg
        return AppView(
            row.key, pkg, row.label, row.icon, line,
            blocked = pkg?.let { it in policy.blocked }, tier = pkg?.let { Policy.tierOf(policy, it) }, held = held,
        )
    }
    // Two slots: what the user made Utama on top, everything else under it; or one slot per
    // priority. Each split into user and system apps when asked.
    val (utama, rest) = all.partition { it.pkg != null && it.pkg in policy.utama }
    // Each part as its id (the Indonesian names it always had, kept for the folded set) and title.
    val parts: List<Triple<String, String, List<AppLine>>> = if (byTier) {
        val byLevel = all.groupBy { row ->
            val pkg = row.pkg
            when {
                pkg == null -> Tier.BIASA
                pkg in policy.blocked -> null
                else -> Policy.tierOf(policy, pkg)
            }
        }
        listOf(Tier.UTAMA to "Utama", Tier.BIASA to "Biasa", Tier.LATAR to "Mengalah", null to "Blokir")
            .map { (t, id) -> Triple(id, tierName(ctx, t), byLevel[t].orEmpty()) }
    } else {
        listOf(
            Triple("Utama", tierName(ctx, Tier.UTAMA), utama),
            if (grouped) Triple("", "", rest) else Triple("Aplikasi", ctx.getString(R.string.s_apps_header), rest),
        )
    }
    fun join(a: String, b: String) = listOf(a, b).filter { it.isNotEmpty() }.joinToString(" · ")
    val user = ctx.getString(R.string.s_user)
    val system = ctx.getString(R.string.s_system)
    val slots = buildList {
        for ((id, name, rows) in parts) {
            if (grouped) {
                add(Slot(join(id, "Pengguna"), join(name, user), rows.filter { !it.system }.map(::view)))
                add(Slot(join(id, "Sistem"), join(name, system), rows.filter { it.system }.map(::view)))
            } else {
                add(Slot(id, name, rows.map(::view)))
            }
        }
    }
    return AppsView(utama.isEmpty(), slots)
}

private const val VIEW_PREFS = "tampilan"
private const val SORT = "urut_aplikasi"
private const val GROUPED = "kelompok_sistem"
private const val BY_TIER = "kelompok_prioritas"
private const val FOLDED = "grup_dilipat"

/** How the app list is ordered. */
internal enum class AppSort(@androidx.annotation.StringRes val label: Int) {
    NAME(R.string.s_sort_name), LAST(R.string.s_sort_last), DATA(R.string.s_sort_data),
}

/** By name; by the last connection (never seen last); or by all the bytes counted ([Usage]). */
private fun sorted(rows: List<AppLine>, sort: AppSort, seen: Map<Int, Long>, totals: Map<Int, Pair<Long, Long>>): List<AppLine> {
    val byName = compareBy<AppLine> { it.label.lowercase() }
    return when (sort) {
        AppSort.NAME -> rows.sortedWith(byName)
        AppSort.LAST -> rows.sortedWith(compareByDescending<AppLine> { seen[it.uid] ?: 0L }.then(byName))
        AppSort.DATA -> rows.sortedWith(
            compareByDescending<AppLine> { totals[it.uid]?.let { t -> t.first + t.second } ?: 0L }.then(byName),
        )
    }
}

/** The sort button and its menu: one order (radios), then the groupings (boxes, each on or off). */
@Composable
private fun SortMenu(
    sort: AppSort, grouped: Boolean, byTier: Boolean, shape: androidx.compose.ui.graphics.Shape,
    onSort: (AppSort) -> Unit, onGrouped: (Boolean) -> Unit, onByTier: (Boolean) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        GlassButton(Glyphs.sort, stringResource(R.string.s_sort), { open = true }, shape = shape)
        IosMenu(open, onDismiss = { open = false }) {
            IosMenuHeader(stringResource(R.string.s_sort))
            AppSort.entries.forEachIndexed { i, s ->
                if (i > 0) IosMenuDivider()
                IosMenuItem(stringResource(s.label), { onSort(s); open = false }, choice = MenuChoice.Radio(s == sort))
            }
            IosMenuDivider(section = true)
            IosMenuHeader(stringResource(R.string.s_group))
            IosMenuItem(stringResource(R.string.s_by_priority), { onByTier(!byTier) }, choice = MenuChoice.Check(byTier))
            IosMenuDivider()
            IosMenuItem(stringResource(R.string.s_split_system), { onGrouped(!grouped) }, choice = MenuChoice.Check(grouped))
        }
    }
}

/** A tier, or blocked (null): its glyph, colour, name and what it means, the same everywhere. */
private data class TierLook(
    val glyph: androidx.compose.ui.graphics.vector.ImageVector, val color: Color, val name: String, val meaning: String,
)

/** The tier's glyph, white on its colour in a circle: the badge, the menu, the key and the picker. */
@Composable
private fun TierDot(l: TierLook, size: androidx.compose.ui.unit.Dp, on: Boolean = true) {
    val c = LocalIos.current
    Box(Modifier.size(size).clip(CircleShape).background(if (on) l.color else c.track.copy(alpha = 0.45f)), Alignment.Center) {
        Icon(l.glyph, null, Modifier.size(size * 0.58f), tint = if (on) Color.White else c.tertiaryLabel)
    }
}

@Composable
private fun look(tier: Tier?): TierLook {
    val c = LocalIos.current
    return when (tier) {
        Tier.UTAMA -> TierLook(Glyphs.star, c.orange, stringResource(R.string.c_tier_first), stringResource(R.string.c_tier_first_meaning))
        Tier.BIASA -> TierLook(Glyphs.eye, c.gray, stringResource(R.string.c_tier_normal), stringResource(R.string.c_tier_normal_meaning))
        Tier.LATAR -> TierLook(Glyphs.moon, c.indigo, stringResource(R.string.c_tier_yield), stringResource(R.string.c_tier_yield_meaning))
        null -> TierLook(Glyphs.cross, c.red, stringResource(R.string.c_tier_blocked), stringResource(R.string.c_tier_blocked_meaning))
    }
}

/**
 * One app on one line: its icon with its tier as a badge (Utama star, Biasa eye, Latar moon,
 * Blokir cross), name, what it moved. Tapping it opens the four choices.
 */
@Composable
private fun AppRow(row: AppView, editing: Boolean, onChoose: (String?, Tier?) -> Unit) {
    val c = LocalIos.current
    val blocked = row.blocked
    val tier = row.tier
    val choosable = tier != null && blocked != null
    val current = if (blocked == true) null else tier
    var menu by remember { mutableStateOf(false) }
    Column {
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (choosable && !editing) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.s_change_priority)) { menu = true } else Modifier)
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp)) {
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))) {
                    row.icon?.let { Image(it, null, Modifier.size(32.dp)) }
                        ?: Box(Modifier.size(32.dp).background(c.gray), Alignment.Center) {
                            Icon(Glyphs.gear, null, Modifier.size(18.dp), tint = Color.White)
                        }
                }
                if (choosable) {
                    val l = look(current)
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(c.cell)
                            .padding(1.5.dp)
                            .clip(CircleShape)
                            .background(l.color),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(l.glyph, l.name, Modifier.size(11.dp), tint = Color.White)
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(row.label, fontSize = 17.sp, color = c.label, maxLines = 1)
                Text(row.line, fontSize = 13.sp, color = c.secondaryLabel, maxLines = 1)
            }
            row.held?.let { held ->
                Text(
                    held,
                    Modifier.clip(CircleShape).background(c.orange.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.orange,
                )
            }
        }
        if (choosable) {
            IosMenu(menu, onDismiss = { menu = false }, width = 280.dp) {
                IosMenuHeader(stringResource(R.string.s_priority_of, row.label))
                for (choice in listOf(Tier.UTAMA, Tier.BIASA, Tier.LATAR, null)) {
                    val l = look(choice)
                    when (choice) {
                        Tier.UTAMA -> Unit
                        null -> IosMenuDivider(section = true) // the one that cuts the app off stands apart
                        else -> IosMenuDivider()
                    }
                    IosMenuItem(
                        l.name,
                        { menu = false; if (choice != current) onChoose(row.pkg, choice) },
                        subtitle = l.meaning,
                        choice = MenuChoice.Radio(choice == current),
                        destructive = choice == null,
                        leading = { TierDot(l, 24.dp) },
                    )
                }
            }
        }
    }
    if (choosable && editing) {
        // The same four dots as the badge and the menu, each named under it: the chosen one in
        // its colour, the others pale.
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(start = 58.dp, end = 8.dp, bottom = 8.dp)) {
            for (choice in listOf(Tier.UTAMA, Tier.BIASA, Tier.LATAR, null)) {
                val l = look(choice)
                val on = choice == current
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.RadioButton, onClickLabel = l.name) { if (!on) onChoose(row.pkg, choice) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TierDot(l, 30.dp, on)
                    Text(
                        l.name, fontSize = 12.sp, maxLines = 1,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) (if (choice == Tier.BIASA) c.label else l.color) else c.secondaryLabel,
                    )
                }
            }
        }
    }
    }
}

/** The steps for this phone's maker, each with what is done. */
@Composable
internal fun KeepAlivePage(onBack: () -> Unit) {
    val guide = remember { BatteryGuide.forThisPhone() }
    val ctx = LocalContext()
    IosPage(stringResource(R.string.s_keep_header), back = stringResource(R.string.c_settings), onBack = onBack) {
        keepAliveSteps(ctx, guide, ctx.getString(R.string.s_steps_for, guide.brand))
    }
}

/**
 * The guide as a group: a step whose state the system tells shows it (✓ or not yet); the others
 * have a tick the user sets. Tapping a step opens the screen it is done in.
 */
internal fun LazyListScope.keepAliveSteps(ctx: Context, guide: BatteryGuide, header: String?) {
    group(
        header = header,
        footer = ctx.getString(R.string.s_menu_names_vary),
    ) {
        KeepAliveRows(guide)
    }
    if (guide.site.isNotEmpty()) {
        group(icons = false) {
            ActionRow(stringResource(R.string.s_full_guide, guide.site), {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(guide.url))) }
            })
        }
    }
}

@Composable
internal fun GroupScope.KeepAliveRows(guide: BatteryGuide) {
    val ctx = LocalContext()
    val c = LocalIos.current
    val st by KeepAlive.state.collectAsStateWithLifecycle()
    val turn = resumeTurn()
    guide.steps.forEachIndexed { i, step ->
        val (done, readable) = remember(turn, st.ticked) { KeepAlive.done(ctx, guide, i) to KeepAlive.readable(ctx, guide, i) }
        val opens = step.kind != BatteryGuide.Kind.RECENTS
        Row(
            step.text,
            subtitle = when {
                readable && done != true -> stringResource(R.string.s_not_yet)
                opens && done != true -> stringResource(R.string.s_tap_to_open)
                else -> null
            },
            subtitleColor = if (readable && done != true) c.red else null,
            onClick = if (opens) {
                { if (step.kind == BatteryGuide.Kind.BATTERY) askBatteryExemption(ctx) else guide.open(ctx) }
            } else null,
        ) {
            if (readable) {
                if (done == true) Icon(Glyphs.check, stringResource(R.string.s_done_mark), Modifier.size(22.dp), tint = c.green)
            } else {
                Tick(done == true) { KeepAlive.tick(ctx, i, it) }
            }
        }
    }
}

/** The round tick of iOS lists. */
@Composable
private fun Tick(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalIos.current
    Box(
        Modifier
            .size(26.dp)
            .clip(CircleShape)
            .then(if (on) Modifier.background(c.green) else Modifier.border(1.5.dp, c.tertiaryLabel, CircleShape))
            .clickable(role = Role.Checkbox) { onChange(!on) },
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(Glyphs.check, stringResource(R.string.s_done_mark), Modifier.size(16.dp), tint = androidx.compose.ui.graphics.Color.White)
    }
}

/** The numbers behind the mode. */
@Composable
internal fun DetailsPage(onBack: () -> Unit) {
    val ctx = LocalContext()
    val s by NpTunnel.stats.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val sections = details(ctx, s)
    IosPage(
        stringResource(R.string.s_details),
        back = stringResource(R.string.c_settings),
        onBack = onBack,
        action = {
            GlassButton(Glyphs.share, stringResource(R.string.s_share_details), {
                val text = ctx.getString(R.string.s_details_share_title) + "\n" + sections.joinToString("\n") { (h, rows) ->
                    "\n$h\n" + rows.joinToString("\n") { (k, v) -> "$k: $v" }
                }
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, text)
                ctx.startActivity(android.content.Intent.createChooser(send, ctx.getString(R.string.s_share_details)))
            })
        },
    ) {
        for ((header, rows) in sections) {
            group(header = header, icons = false) {
                for ((k, v) in rows) CompactRow(k, v)
            }
        }
    }
}

/** What Network details shows, as headed lists of key and value (also its shared text). */
private fun details(ctx: Context, s: Snapshot): List<Pair<String, List<Pair<String, String>>>> {
    fun str(id: Int, vararg args: Any) = ctx.getString(id, *args)
    val noLimit = str(R.string.s_no_limit)
    val net = buildList {
        add(str(R.string.s_state) to when (s.link) {
            LinkState.IDLE -> str(R.string.s_idle)
            LinkState.ACTIVE -> str(R.string.s_active)
            LinkState.CONGESTED -> str(R.string.s_congested, s.queueMs.toString())
        })
        add(str(R.string.s_rate_down) to kbit(s.rateDown))
        add(str(R.string.s_rate_up) to kbit(s.rateUp))
        add(str(R.string.s_cap_down) to capacity(ctx, s.capDown, s.confDown))
        add(str(R.string.s_cap_up) to capacity(ctx, s.capUp, s.confUp))
        if (s.baseRttMs > 0u) add(str(R.string.s_base_rtt) to "${s.baseRttMs} ms")
        add(str(R.string.s_limit_down) to if (s.targetDown > 0uL) kbit(s.targetDown) else noLimit)
        add(str(R.string.s_limit_up) to if (s.targetUp > 0uL) kbit(s.targetUp) else noLimit)
    }
    val traffic = buildList {
        add(str(R.string.s_downloaded) to mb(s.bytesDown))
        add(str(R.string.s_uploaded) to mb(s.bytesUp))
        add(str(R.string.s_tcp_udp) to "${s.tcpOpen} / ${s.udpOpen}")
        add(str(R.string.s_total_conn) to "${s.flowsTotal}")
        add(str(R.string.s_packets) to "${s.packetsIn} / ${s.packetsOut}")
        val asked = s.uidKnown + s.uidUnknown
        if (asked > 0uL) {
            add(str(R.string.s_identified) to "%.1f%%".format(locale(ctx), s.uidKnown.toDouble() * 100 / asked.toDouble()))
            add(str(R.string.s_identify_time) to str(R.string.s_identify_value, (s.uidUsTotal / asked).toString(), s.uidUsMax.toString()))
        }
        if (s.flowsBlocked > 0uL) add(str(R.string.s_conn_blocked) to "${s.flowsBlocked}")
        if (s.quicToTcp > 0uL) add(str(R.string.s_quic_to_tcp) to "${s.quicToTcp}")
        if (s.udpDropped + s.udpDroppedUp > 0uL) add(str(R.string.s_udp_dropped) to "↓ ${mb(s.udpDropped)} · ↑ ${mb(s.udpDroppedUp)}")
        if (s.tunWriteErrors > 0uL) add(str(R.string.s_tun_errors) to "${s.tunWriteErrors}")
    }
    return listOf(str(R.string.s_network) to net, str(R.string.s_traffic) to traffic)
}

@Composable
private fun LocalContext(): Context = androidx.compose.ui.platform.LocalContext.current

private fun versionName(ctx: Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
}.getOrNull() ?: "?"

@android.annotation.SuppressLint("BatteryLife") // a VPN that the system kills stops doing its job
internal fun askBatteryExemption(ctx: Context) {
    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
    runCatching { ctx.startActivity(direct) }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

internal fun openVpnSettings(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
}

/** Android's Data Saver page (public on HyperOS too); else the network settings. */
internal fun openDataSaver(ctx: Context) {
    runCatching { ctx.startActivity(Intent("android.settings.DATA_SAVER_SETTINGS")) }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
    }
}

/** Roketnas's own data page, with its "unrestricted data" switch for Data Saver. */
internal fun openDataExemption(ctx: Context) {
    val direct = Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, Uri.parse("package:" + ctx.packageName))
    runCatching { ctx.startActivity(direct) }.onFailure { openAppDetails(ctx) }
}

internal fun openUsageAccess(ctx: Context) {
    val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
    runCatching { ctx.startActivity(direct) }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
    }
}

internal fun openNotificationSettings(ctx: Context) {
    val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
    runCatching { ctx.startActivity(i) }.onFailure { openAppDetails(ctx) }
}

internal fun openAppDetails(ctx: Context) {
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
    }
}
