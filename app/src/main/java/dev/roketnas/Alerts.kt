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
import androidx.compose.runtime.remember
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
                add(Alert(AlertKind.KILLED, Glyphs.power, c.red, "Roketnas dimatikan sistem",
                    "Sistem HP mematikan Roketnas" + (if (keep.kills > 1) " (sudah ${keep.kills} kali)" else "") +
                        (if (running) ", lalu Roketnas menyala lagi" else "") +
                        ". Langkah di bawah mencegahnya terulang."))
            } else if (AppSettings.startedOnce(ctx)) {
                val missing = guide.steps.indices.filter { KeepAlive.readable(ctx, guide, it) && KeepAlive.done(ctx, guide, it) != true }
                if (!keep.shown || missing.isNotEmpty()) {
                    val autostart = missing.any { guide.steps[it].kind == BatteryGuide.Kind.AUTOSTART }
                    add(Alert(AlertKind.KEEP_ALIVE, Glyphs.battery, c.orange,
                        if (autostart) "Izin mulai otomatis belum ada" else "Agar Roketnas tetap menyala",
                        if (autostart) "Tanpa izin ini HP $brand bisa mematikan Roketnas dan tidak menyalakannya lagi."
                        else "HP $brand bisa mematikan aplikasi di latar untuk menghemat baterai, dan Prioritas Komunikasi " +
                            "ikut mati. Lakukan langkah ini sekali."))
                }
            }
            if (Build.VERSION.SDK_INT >= 33 && !granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
                add(Alert(AlertKind.NOTIFICATIONS, Glyphs.bell, c.orange, "Notifikasi dimatikan",
                    "Notifikasi Roketnas berisi tombol Matikan darurat bila internet bermasalah."))
            }
            if (lift && !OnScreen.allowed(ctx)) {
                add(Alert(AlertKind.USAGE_ACCESS, Glyphs.eye, c.blue, "Izin Akses Penggunaan",
                    "\"Dahulukan aplikasi yang dibuka\" butuh izin ini untuk tahu aplikasi yang sedang dibuka."))
            }
            if (pauseOnCall && Build.VERSION.SDK_INT >= 31 && !granted(ctx, Manifest.permission.READ_PHONE_STATE)) {
                add(Alert(AlertKind.PHONE_STATE, Glyphs.pause, c.green, "Izin status telepon",
                    "\"Jeda saat panggilan telepon\" butuh izin ini untuk tahu kapan ada panggilan."))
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
                GlassButton(Glyphs.bell, "Perlu tindakan: ${alerts.size}", onAlerts, shape = joinedShape(0, 2))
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
    IosSheet("Perlu tindakan", onDismiss) {
        run {
            for (a in alerts) {
                group {
                    Row(a.title, a.glyph, a.color, subtitle = a.body)
                    when (a.kind) {
                        AlertKind.KILLED, AlertKind.KEEP_ALIVE -> {
                            KeepAliveRows(guide)
                            ActionRow(if (a.kind == AlertKind.KILLED) "Mengerti" else "Selesai", { KeepAlive.putAside(ctx) })
                        }
                        AlertKind.NOTIFICATIONS -> ActionRow("Buka pengaturan notifikasi", { openNotificationSettings(ctx) })
                        AlertKind.USAGE_ACCESS -> {
                            ActionRow("Beri izin", { openUsageAccess(ctx) })
                            ActionRow("Matikan fitur ini", { AppSettings.setLiftOnScreen(ctx, false) }, color = c.red)
                        }
                        AlertKind.PHONE_STATE -> {
                            ActionRow("Beri izin di info aplikasi", { openAppDetails(ctx) })
                            ActionRow("Matikan jeda saat panggilan", { AppSettings.setPauseOnCall(ctx, false) }, color = c.red)
                        }
                    }
                }
            }
        }
    }
}
