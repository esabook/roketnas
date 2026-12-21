package dev.roketnas

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.roketnas.ui.ActionRow
import dev.roketnas.ui.GlassButton
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.Row
import dev.roketnas.ui.group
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

/** Up to two alert slots: a tinted glass button each. */
@Composable
internal fun AlertSlots(alerts: List<Alert>, onOpen: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (a in alerts.take(2)) {
            GlassButton(a.glyph, a.title, onOpen, tint = a.color, fill = a.color.copy(alpha = 0.16f))
        }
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.groupedBackground,
    ) {
        Text(
            "Perlu tindakan",
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = c.label,
        )
        LazyColumn(Modifier.fillMaxWidth().background(c.groupedBackground)) {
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
            item { androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = 32.dp)) }
        }
    }
}
