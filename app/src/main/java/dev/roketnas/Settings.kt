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
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.IosPage
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.Row
import dev.roketnas.ui.ToggleRow
import dev.roketnas.ui.group
import dev.roketnas.ui.groupItems
import dev.roketnas.vpn.LastSeen
import dev.roketnas.vpn.NpTunnel
import dev.roketnas.vpn.Usage
import dev.roketnas.vpn.ago
import dev.roketnas.vpn.OnScreen
import kotlinx.coroutines.Dispatchers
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
    val pauseOnCall by AppSettings.pauseOnCall.collectAsStateWithLifecycle()
    val active by PriorityVpnService.active.collectAsStateWithLifecycle()
    val watching by PriorityVpnService.callWatch.collectAsStateWithLifecycle()
    val policy by Policy.state.collectAsStateWithLifecycle()
    val keep by KeepAlive.state.collectAsStateWithLifecycle()
    val access = remember(turn) { OnScreen.allowed(ctx) }
    val exempt = remember(turn) { Watchdog.batteryExempt(ctx) }
    val guide = remember { BatteryGuide.forThisPhone() }
    val stepsDone = remember(turn, keep.ticked) { guide.steps.indices.count { KeepAlive.done(ctx, guide, it) == true } }
    val logs = remember(turn) { FieldLog.files(ctx).filter { it.name[0].isDigit() }.let { f -> f.size to f.sumOf { it.length() } } }
    var phoneDenied by remember { mutableStateOf(false) }
    val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        phoneDenied = !granted
        if (granted) AppSettings.setPauseOnCall(ctx, true)
    }

    IosPage("Pengaturan", back = "Roketnas", onBack = onBack) {
        group(
            header = "Prioritas Komunikasi",
            footer = "Aplikasi yang sedang Anda buka naik satu tingkat (Latar ke Biasa, Biasa ke Utama), jadi " +
                "video yang ditonton tidak tersendat. Jeda saat panggilan membantu panggilan Wi-Fi (VoWiFi) " +
                "yang gagal saat Roketnas aktif.",
        ) {
            ToggleRow(
                "Dahulukan aplikasi yang dibuka", lift, { AppSettings.setLiftOnScreen(ctx, it) },
                Glyphs.arrowUp, c.blue,
                subtitle = if (lift && !access) "Butuh izin Akses Penggunaan" else null, subtitleColor = c.red,
            )
            if (lift && !access) ActionRow("Beri izin Akses Penggunaan", { openUsageAccess(ctx) })
            ToggleRow(
                "Jeda saat panggilan telepon", pauseOnCall,
                { want ->
                    val needAsk = want && Build.VERSION.SDK_INT >= 31 &&
                        ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED
                    if (needAsk) askPhone.launch(Manifest.permission.READ_PHONE_STATE) else AppSettings.setPauseOnCall(ctx, want)
                },
                Glyphs.pause, c.green,
                subtitle = when {
                    phoneDenied -> "Izin status telepon ditolak"
                    pauseOnCall && active && !watching -> "Status panggilan tidak terbaca di HP ini"
                    else -> null
                },
                subtitleColor = c.red,
            )
        }
        group(
            header = "Aplikasi",
            footer = "Mode ketat memblokir juga koneksi yang aplikasinya tidak dikenali. DNS dan sistem tetap jalan.",
        ) {
            Row(
                "Prioritas aplikasi", Glyphs.star, c.orange,
                value = "${policy.utama.size} Utama · ${policy.latar.size} Latar", chevron = true,
                onClick = { open(Page.APPS) },
            )
            ToggleRow("Mode ketat", policy.strict, { Policy.setStrict(ctx, it) }, Glyphs.shield, c.red)
        }
        group(
            header = "Tetap menyala",
            footer = "Sebagian HP mematikan aplikasi di latar untuk menghemat baterai. Roketnas memeriksa tiap " +
                "15 menit dan menyala lagi bila dimatikan, asalkan diizinkan.",
        ) {
            Row(
                "Panduan ${guide.brand.substringBefore(" (")}", Glyphs.battery, c.green,
                value = "$stepsDone dari ${guide.steps.size}", chevron = true,
                onClick = { open(Page.KEEP_ALIVE) },
            )
            if (!exempt && guide.site != "xiaomi") {
                ActionRow("Kecualikan dari penghematan baterai", { askBatteryExemption(ctx) })
            }
            Row("VPN selalu aktif", Glyphs.power, c.gray, chevron = true, onClick = { openVpnSettings(ctx) })
        }
        group(
            header = "Uji lapangan",
            footer = "Selama aktif, tiap detik dicatat: lalu lintas per aplikasi, waktu tunggu koneksi (RTT), " +
                "jaringan, dan aplikasi yang sedang dibuka. Catatan hanya ada di HP ini sampai Anda membagikannya.",
        ) {
            Row(
                "Catatan", Glyphs.doc, c.orange,
                value = if (logs.first == 0) "Belum ada" else "${logs.first} hari · ${logs.second shr 10} KB",
            )
            if (logs.first > 0) {
                ActionRow("Bagikan catatan", { FieldLog.shareIntent(ctx)?.let(ctx::startActivity) }, Glyphs.share)
            }
            if (!access) ActionRow("Beri izin Akses Penggunaan", { openUsageAccess(ctx) })
        }
        group {
            Row("Rincian jaringan", Glyphs.chart, c.teal, chevron = true, onClick = { open(Page.DETAILS) })
            Row("Bantuan dan batasan", Glyphs.question, c.blue, chevron = true, onClick = { open(Page.HELP) })
            Row("Versi", value = remember { versionName(ctx) })
        }
    }
}

/** The tiers: what they mean, the suggestions in one tap, and each app's. */
@Composable
internal fun AppsPage(onBack: () -> Unit) {
    val ctx = LocalContext()
    val c = LocalIos.current
    val policy by Policy.state.collectAsStateWithLifecycle()
    val traffic by NpTunnel.apps.collectAsStateWithLifecycle()
    val rates by NpTunnel.rates.collectAsStateWithLifecycle()
    val heldUids = remember(traffic, rates) { NpTunnel.heldNow().map { it.first.uid }.toSet() }
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { Apps.load(ctx) } }
    var done by remember { mutableStateOf<Int?>(null) }
    val lastSeen by LastSeen.at.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { LastSeen.load(ctx) } }
    val view = remember { ctx.getSharedPreferences(VIEW_PREFS, Context.MODE_PRIVATE) }
    var sort by remember { mutableStateOf(AppSort.entries.getOrElse(view.getInt(SORT, 0)) { AppSort.NAME }) }
    var grouped by remember { mutableStateOf(view.getBoolean(GROUPED, false)) }
    // Edit: every row shows its four choices at once (a tap on a row opens them otherwise).
    var editing by rememberSaveable { mutableStateOf(false) }
    var meanings by rememberSaveable { mutableStateOf(false) }
    if (meanings) MeaningSheet { meanings = false }
    // Folded groups, by name (without the count), kept for the next visit.
    var folded by remember { mutableStateOf(view.getStringSet(FOLDED, emptySet())!!.toSet()) }
    val totals by Usage.totals.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Usage.load(ctx) } }
    // The order is fixed when the page opens, the sort changes or a tier moves: re-sorting on
    // each traffic update (twice a second) made the list jump and scroll heavily. What each row
    // shows still follows the traffic.
    val order = remember(apps, sort) {
        apps?.let { list -> sorted(rows(ctx, list, NpTunnel.apps.value), sort, LastSeen.at.value, Usage.totals.value).map { it.key } }
    }
    val byKey = remember(apps, traffic) { apps?.let { list -> rows(ctx, list, traffic).associateBy { it.key } } }

    IosPage(
        "Prioritas aplikasi",
        back = "Kembali",
        onBack = onBack,
        action = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(
                    Glyphs.pencil,
                    if (editing) "Selesai mengubah" else "Ubah semua",
                    { editing = !editing },
                    tint = if (editing) Color.White else c.label,
                    fill = if (editing) c.blue else c.glass,
                )
                SortMenu(sort, grouped, onSort = {
                    sort = it
                    view.edit().putInt(SORT, it.ordinal).apply()
                }, onGrouped = {
                    grouped = it
                    view.edit().putBoolean(GROUPED, it).apply()
                })
            }
        },
    ) {
        group(
            footer = "Chat, telepon, dan game jadi Utama; toko aplikasi dan unduhan jadi Latar. Pilihan yang " +
                "sudah Anda buat tidak diubah." +
                (done?.let {
                    if (it == 0) "\n\nSemua aplikasi sudah sesuai saran."
                    else "\n\n$it aplikasi diubah."
                } ?: ""),
            icons = false,
        ) {
            ActionRow("Pakai saran Roketnas", { done = Policy.applySuggestions(ctx) })
        }
        item(key = "arti") {
            Text(
                "Arti tanda dan prioritas",
                Modifier
                    .padding(start = 20.dp, top = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { meanings = true }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.blue,
            )
        }
        val keys = order
        val lines = byKey
        if (keys == null || lines == null) {
            item { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }
        } else {
            val known = keys.toSet()
            val all = keys.mapNotNull { lines[it] } + lines.values.filter { it.key !in known }
            // Two slots: what the user made Utama on top, everything else under it.
            val (utama, rest) = all.partition { it.pkg != null && it.pkg in policy.utama }
            val slots = buildList {
                if (grouped) {
                    add("Utama · Pengguna" to utama.filter { !it.system })
                    add("Utama · Sistem" to utama.filter { it.system })
                    add("Pengguna" to rest.filter { !it.system })
                    add("Sistem" to rest.filter { it.system })
                } else {
                    add("Utama" to utama)
                    add("Aplikasi" to rest)
                }
            }
            if (utama.isEmpty()) {
                group(header = "Utama", icons = false) {
                    Row("Belum ada aplikasi Utama", subtitle = "Ketuk aplikasi di bawah, lalu pilih Utama. Cocok untuk chat, telepon, dan game.")
                }
            }
            for ((header, rows) in slots) {
                if (rows.isEmpty()) continue
                val isFolded = header in folded
                groupItems(
                    rows,
                    key = { it.key },
                    header = "$header (${rows.size})",
                    headerKey = header,
                    collapsed = isFolded,
                    onHeader = {
                        folded = if (isFolded) folded - header else folded + header
                        view.edit().putStringSet(FOLDED, folded).apply()
                    },
                ) { row ->
                    AppRow(
                        row,
                        editing = editing,
                        total = totals[row.uid],
                        blocked = row.pkg?.let { it in policy.blocked },
                        tier = row.pkg?.let { Policy.tierOf(policy, it) },
                        held = row.traffic?.uid in heldUids,
                        rate = row.traffic?.let { rates[it.uid] },
                        seen = lastSeen[row.uid].takeIf { sort == AppSort.LAST },
                    ) { choice ->
                        val pkg = row.pkg ?: return@AppRow
                        if (choice == null) {
                            Policy.setBlocked(ctx, pkg, true)
                        } else {
                            if (pkg in policy.blocked) Policy.setBlocked(ctx, pkg, false)
                            Policy.setTier(ctx, pkg, choice)
                        }
                    }
                }
            }
        }
        if (Usage.since > 0) {
            item {
                Text(
                    "Pemakaian data dihitung sejak " +
                        java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.forLanguageTag("id")).format(java.util.Date(Usage.since)) + ".",
                    Modifier.padding(horizontal = 36.dp, vertical = 12.dp),
                    fontSize = 13.sp,
                    color = c.secondaryLabel,
                )
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

private const val VIEW_PREFS = "tampilan"
private const val SORT = "urut_aplikasi"
private const val GROUPED = "kelompok_sistem"
private const val FOLDED = "grup_dilipat"

/** How the app list is ordered. */
internal enum class AppSort(val label: String) { NAME("Nama"), LAST("Terakhir dipakai"), DATA("Pemakaian data") }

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

/** The sort button and its menu: one order (radio), a line, then grouping (a tick). */
@Composable
private fun SortMenu(sort: AppSort, grouped: Boolean, onSort: (AppSort) -> Unit, onGrouped: (Boolean) -> Unit) {
    val c = LocalIos.current
    var open by remember { mutableStateOf(false) }
    Box {
        GlassButton(Glyphs.sort, "Urutkan", { open = true })
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = c.cell) {
            Text(
                "Urutkan",
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                fontSize = 13.sp,
                color = c.secondaryLabel,
            )
            for (s in AppSort.entries) {
                DropdownMenuItem(
                    text = { Text(s.label, fontSize = 17.sp, color = c.label) },
                    onClick = { onSort(s); open = false },
                    leadingIcon = { RadioMark(s == sort) },
                )
            }
            HorizontalDivider(color = c.separator)
            DropdownMenuItem(
                text = { Text("Pisahkan aplikasi sistem", fontSize = 17.sp, color = c.label) },
                onClick = { onGrouped(!grouped); open = false },
                leadingIcon = { CheckMark(grouped) },
            )
        }
    }
}

@Composable
private fun RadioMark(on: Boolean) {
    val c = LocalIos.current
    Box(
        Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (on) c.blue else c.tertiaryLabel, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Box(Modifier.size(10.dp).clip(CircleShape).background(c.blue))
    }
}

@Composable
private fun CheckMark(on: Boolean) {
    val c = LocalIos.current
    Box(
        Modifier
            .size(20.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (on) c.blue else androidx.compose.ui.graphics.Color.Transparent)
            .border(2.dp, if (on) c.blue else c.tertiaryLabel, RoundedCornerShape(5.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(Glyphs.check, null, Modifier.size(14.dp), tint = androidx.compose.ui.graphics.Color.White)
    }
}

/** What each badge means and how the levels give way, as a sheet. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MeaningSheet(onDismiss: () -> Unit) {
    val c = LocalIos.current
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.groupedBackground,
    ) {
        Text(
            "Arti tanda dan prioritas",
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = c.label,
        )
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth()) {
            group(
                footer = "Saat jaringan sibuk, Latar mengalah lebih dulu, lalu Biasa. Ketuk aplikasi untuk mengubah " +
                    "prioritasnya, atau tombol pensil di atas untuk mengubah semuanya sekaligus. Sistem Android dan DNS selalu Utama.",
                icons = false,
            ) {
                Block {
                    for (t in listOf(Tier.UTAMA, Tier.BIASA, Tier.LATAR, null)) {
                        val l = look(t)
                        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                            TierDot(l, 26.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(l.name, fontSize = 17.sp, color = c.label)
                                Text(l.meaning, fontSize = 13.sp, color = c.secondaryLabel)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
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
        Tier.UTAMA -> TierLook(Glyphs.star, c.orange, "Utama", "Selalu didahulukan")
        Tier.BIASA -> TierLook(Glyphs.eye, c.gray, "Biasa", "Jalan seperti biasa")
        Tier.LATAR -> TierLook(Glyphs.moon, c.indigo, "Latar", "Mengalah saat jaringan sibuk")
        null -> TierLook(Glyphs.cross, c.red, "Blokir", "Tidak bisa memakai internet")
    }
}

/**
 * One app on one line: its icon with its tier as a badge (Utama star, Biasa eye, Latar moon,
 * Blokir cross), name, what it moved. Tapping it opens the four choices.
 */
@Composable
private fun AppRow(
    row: AppLine, editing: Boolean, total: Pair<Long, Long>?, blocked: Boolean?, tier: Tier?, held: Boolean, rate: Long?,
    seen: Long?, onChoose: (Tier?) -> Unit,
) {
    val c = LocalIos.current
    val choosable = tier != null && blocked != null
    val current = if (blocked == true) null else tier
    var menu by remember { mutableStateOf(false) }
    Column {
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (choosable && !editing) Modifier.clickable(role = Role.Button, onClickLabel = "Ubah prioritas") { menu = true } else Modifier)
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
                val t = row.traffic
                val line = when {
                    total == null -> row.detail
                    else -> "↓ ${mb(total.first.toULong())} · ↑ ${mb(total.second.toULong())}" +
                        (if (t != null && t.flowsBlocked > 0uL) " · ${t.flowsBlocked} diblokir" else "")
                } + (seen?.let { " · ${ago(it)}" } ?: "")
                Text(line, fontSize = 13.sp, color = c.secondaryLabel, maxLines = 1)
            }
            if (held) {
                Text(
                    "Mengalah" + (rate?.let { " · ${kbit(it.toULong())}" } ?: ""),
                    Modifier.clip(CircleShape).background(c.orange.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.orange,
                )
            }
        }
        if (choosable) {
            DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = c.cell) {
                for (choice in listOf(Tier.UTAMA, Tier.BIASA, Tier.LATAR, null)) {
                    val l = look(choice)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(l.name, fontSize = 17.sp, color = if (choice == null) c.red else c.label)
                                Text(l.meaning, fontSize = 13.sp, color = c.secondaryLabel)
                            }
                        },
                        onClick = { menu = false; if (choice != current) onChoose(choice) },
                        leadingIcon = { TierDot(l, 26.dp) },
                        trailingIcon = { if (choice == current) Icon(Glyphs.check, "dipilih", Modifier.size(18.dp), tint = c.blue) },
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
                        .clickable(role = Role.RadioButton, onClickLabel = l.name) { if (!on) onChoose(choice) }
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
    IosPage("Tetap menyala", back = "Pengaturan", onBack = onBack) {
        keepAliveSteps(guide)
    }
}

/**
 * The guide as a group: a step whose state the system tells shows it (✓ or Belum); the others
 * have a tick the user sets. Tapping a step opens the screen it is done in.
 */
internal fun LazyListScope.keepAliveSteps(guide: BatteryGuide, header: String? = "Langkah untuk ${guide.brand}") {
    group(
        header = header,
        footer = "Nama menu bisa sedikit berbeda menurut versi sistem.",
    ) {
        KeepAliveRows(guide)
    }
    if (guide.site.isNotEmpty()) {
        group(icons = false) {
            val ctx = LocalContext()
            ActionRow("Panduan lengkap: dontkillmyapp.com/${guide.site}", {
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
                readable && done != true -> "Belum"
                opens && done != true -> "Ketuk untuk membuka"
                else -> null
            },
            subtitleColor = if (readable && done != true) c.red else null,
            onClick = if (opens) {
                { if (step.kind == BatteryGuide.Kind.BATTERY) askBatteryExemption(ctx) else guide.open(ctx) }
            } else null,
        ) {
            if (readable) {
                if (done == true) Icon(Glyphs.check, "Sudah", Modifier.size(22.dp), tint = c.green)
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
        if (on) Icon(Glyphs.check, "Sudah", Modifier.size(16.dp), tint = androidx.compose.ui.graphics.Color.White)
    }
}

/** The numbers behind the mode. */
@Composable
internal fun DetailsPage(onBack: () -> Unit) {
    val s by NpTunnel.stats.collectAsStateWithLifecycle()
    IosPage("Rincian jaringan", back = "Pengaturan", onBack = onBack) {
        group(header = "Jaringan", icons = false) {
            Row("Keadaan", value = when (s.link) {
                LinkState.IDLE -> "Diam"
                LinkState.ACTIVE -> "Aktif"
                LinkState.CONGESTED -> "Padat (antrean ${s.queueMs} ms)"
            })
            Row("Laju unduh", value = kbit(s.rateDown))
            Row("Laju unggah", value = kbit(s.rateUp))
            Row("Kapasitas unduh", value = capacity(s.capDown, s.confDown))
            Row("Kapasitas unggah", value = capacity(s.capUp, s.confUp))
            if (s.baseRttMs > 0u) Row("RTT dasar", value = "${s.baseRttMs} ms")
            Row("Batas unduh", value = if (s.targetDown > 0uL) kbit(s.targetDown) else "Tidak membatasi")
            Row("Batas unggah", value = if (s.targetUp > 0uL) kbit(s.targetUp) else "Tidak membatasi")
        }
        group(header = "Lalu lintas", icons = false) { traffic(s) }
    }
}

@Composable
private fun GroupScope.traffic(s: Snapshot) {
    Row("Unduh", value = mb(s.bytesDown))
    Row("Unggah", value = mb(s.bytesUp))
    Row("Koneksi TCP / UDP", value = "${s.tcpOpen} / ${s.udpOpen}")
    Row("Total koneksi", value = "${s.flowsTotal}")
    Row("Paket masuk / keluar", value = "${s.packetsIn} / ${s.packetsOut}")
    val asked = s.uidKnown + s.uidUnknown
    if (asked > 0uL) {
        Row("Koneksi dikenali", value = "%.1f%%".format(s.uidKnown.toDouble() * 100 / asked.toDouble()))
        Row("Waktu mengenali", value = "${s.uidUsTotal / asked} µs, maks ${s.uidUsMax}")
    }
    if (s.flowsBlocked > 0uL) Row("Koneksi diblokir", value = "${s.flowsBlocked}")
    if (s.tunWriteErrors > 0uL) Row("Gagal tulis TUN", value = "${s.tunWriteErrors}")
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
