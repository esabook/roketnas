package dev.roketnas

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.roketnas.ui.ActionRow
import dev.roketnas.ui.GlassButton
import dev.roketnas.ui.JOINED_GAP
import dev.roketnas.ui.joinedShape
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.Row
import dev.roketnas.ui.group
import dev.roketnas.ui.IosSheet
import dev.roketnas.vpn.OnScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Something in the settings that needs the user, shown as a slot beside the settings button. */
internal enum class AlertKind { KILLED, KEEP_ALIVE, NOTIFICATIONS, USAGE_ACCESS, PHONE_STATE }

internal data class Alert(val kind: AlertKind, val glyph: ImageVector, val color: Color, val title: String, val body: String)

/**
 * The alerts now, the most pressing first: read again each time the screen comes back (the
 * user may have given a permission meanwhile) and when a setting they depend on changes.
 */
@Composable
internal fun rememberAlerts(): List<Alert> {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val turn = resumeTurn()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { KeepAlive.load(ctx); AppSettings.load(ctx) } }
    val keep by KeepAlive.state.collectAsStateWithLifecycle()
    val lift by AppSettings.liftOnScreen.collectAsStateWithLifecycle()
    val pauseOnCall by AppSettings.pauseOnCall.collectAsStateWithLifecycle()
    val running by PriorityVpnService.running.collectAsStateWithLifecycle()
    val guide = remember { BatteryGuide.forThisPhone() }
    return remember(turn, keep, lift, pauseOnCall, running, c) {
        buildList {
            val brand = guide.brand.substringBefore(" (")
            if (keep.killUnseen) {
                add(Alert(AlertKind.KILLED, Glyphs.power, c.red, ctx.getString(R.string.alert_killed_title),
                    listOfNotNull(
                        if (keep.kills > 1) ctx.getString(R.string.alert_killed_times, keep.kills) else ctx.getString(R.string.alert_killed),
                        if (running) ctx.getString(R.string.alert_killed_back) else null,
                        ctx.getString(R.string.alert_killed_steps),
                    ).joinToString(" ")))
            } else if (AppSettings.startedOnce(ctx)) {
                val missing = guide.steps.indices.filter { KeepAlive.readable(ctx, guide, it) && KeepAlive.done(ctx, guide, it) != true }
                if (!keep.shown || missing.isNotEmpty()) {
                    val autostart = missing.any { guide.steps[it].kind == BatteryGuide.Kind.AUTOSTART }
                    add(Alert(AlertKind.KEEP_ALIVE, Glyphs.battery, c.orange,
                        ctx.getString(if (autostart) R.string.alert_autostart_title else R.string.alert_keep_title),
                        ctx.getString(if (autostart) R.string.alert_autostart_body else R.string.alert_keep_body, brand)))
                }
            }
            if (Build.VERSION.SDK_INT >= 33 && !granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
                add(Alert(AlertKind.NOTIFICATIONS, Glyphs.bell, c.orange, ctx.getString(R.string.alert_notif_title),
                    ctx.getString(R.string.alert_notif_body)))
            }
            if (lift && !OnScreen.allowed(ctx)) {
                add(Alert(AlertKind.USAGE_ACCESS, Glyphs.eye, c.blue, ctx.getString(R.string.alert_usage_title),
                    ctx.getString(R.string.alert_usage_body)))
            }
            if (pauseOnCall && Build.VERSION.SDK_INT >= 31 && !granted(ctx, Manifest.permission.READ_PHONE_STATE)) {
                add(Alert(AlertKind.PHONE_STATE, Glyphs.pause, c.green, ctx.getString(R.string.alert_phone_title),
                    ctx.getString(R.string.alert_phone_body)))
            }
        }
    }
}

private fun granted(ctx: Context, permission: String) =
    ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/**
 * The home screen's buttons, one joined group (as on the Prioritas aplikasi page): a bell with a
 * dot when something needs the user (the dot takes the most pressing alert's colour; always a
 * bell, whatever the alert: a power or pause glyph read as a switch), then Pengaturan.
 */
@Composable
internal fun HomeButtons(alerts: List<Alert>, onAlerts: () -> Unit, onSettings: () -> Unit) {
    val c = LocalIos.current
    val ctx = LocalContext.current
    val first = alerts.firstOrNull()
    Row(horizontalArrangement = Arrangement.spacedBy(JOINED_GAP)) {
        if (first == null) {
            // Nothing needs the user: the slot offers a way to support Roketnas instead.
            GlassButton(Glyphs.heart, stringResource(R.string.l_donate_hint), { Links.open(ctx, Links.DONATE) }, tint = c.red, shape = joinedShape(0, 2))
        } else {
            Box {
                GlassButton(Glyphs.bell, stringResource(R.string.alert_needs_action_count, alerts.size), onAlerts, shape = joinedShape(0, 2))
                Box(
                    Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 10.dp).size(10.dp)
                        .clip(CircleShape).background(c.cell).padding(1.5.dp).clip(CircleShape).background(first.color),
                )
            }
        }
        GlassButton(Glyphs.gear, stringResource(R.string.c_settings), onSettings, shape = joinedShape(1, 2))
    }
}

/** All alerts in one sheet, each with what fixes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlertSheet(alerts: List<Alert>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val guide = remember { BatteryGuide.forThisPhone() }
    LaunchedEffect(alerts.isEmpty()) { if (alerts.isEmpty()) onDismiss() }
    var usageSheet by remember { mutableStateOf(false) }
    IosSheet(stringResource(R.string.alert_needs_action), onDismiss) {
        run {
            for (a in alerts) {
                group {
                    Row(a.title, a.glyph, a.color, subtitle = a.body)
                    when (a.kind) {
                        AlertKind.KILLED, AlertKind.KEEP_ALIVE -> {
                            KeepAliveRows(guide)
                            ActionRow(stringResource(if (a.kind == AlertKind.KILLED) R.string.alert_got_it else R.string.c_done), { KeepAlive.putAside(ctx) })
                        }
                        AlertKind.NOTIFICATIONS -> ActionRow(stringResource(R.string.alert_open_notif), { openNotificationSettings(ctx) })
                        AlertKind.USAGE_ACCESS -> {
                            ActionRow(stringResource(R.string.alert_allow), { usageSheet = true })
                            ActionRow(stringResource(R.string.alert_turn_off_feature), { AppSettings.setLiftOnScreen(ctx, false) }, color = c.red)
                        }
                        AlertKind.PHONE_STATE -> {
                            ActionRow(stringResource(R.string.alert_allow_app_info), { openAppDetails(ctx) })
                            ActionRow(stringResource(R.string.alert_turn_off_call_pause), { AppSettings.setPauseOnCall(ctx, false) }, color = c.red)
                        }
                    }
                }
            }
        }
    }
    // After the alert sheet, so it opens over it.
    if (usageSheet) UsageAccessSheet { usageSheet = false }
}
