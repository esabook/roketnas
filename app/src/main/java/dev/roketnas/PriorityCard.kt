package dev.roketnas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.roketnas.ui.ActionRow
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.Row
import dev.roketnas.ui.group
import dev.roketnas.vpn.NpTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.np_core.LinkState
import kotlin.math.PI
import kotlin.math.sin

/** Icons shown per half; the rest are a "+N". */
private const val MAX_ICONS = 5

/**
 * What Prioritas Komunikasi does now, in icons: the apps that go first above, the Latar ones
 * (grey) below, split by a wave that moves with the link (calm when quiet, high and orange
 * when congested). The counts sit on the left; (i) explains it.
 */
@Composable
internal fun PriorityCard(link: LinkState, policy: PolicyState, lifted: Pair<String, Tier>?, openApps: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val rates by NpTunnel.rates.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf(false) }
    // The app on screen goes first when it was lifted to Utama; one lifted out of Latar is no
    // longer waiting.
    val up = lifted?.takeIf { it.second == Tier.UTAMA }?.first
    val top = remember(policy, up, rates) {
        val busy = byTraffic(ctx, policy.utama - setOfNotNull(up), rates)
        listOfNotNull(up) + busy
    }
    val bottom = remember(policy, lifted, rates) { byTraffic(ctx, policy.latar - setOfNotNull(lifted?.first), rates) }
    val lower = c.track.copy(alpha = 0.2f)

    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(c.cell)
            .clickable(role = Role.Button, onClickLabel = "Buka tier aplikasi", onClick = openApps),
    ) {
        Column {
            Half(top.size, "didahulukan", top, grey = false, raised = up)
            Wave(link)
            Box(Modifier.fillMaxWidth().background(lower)) {
                Half(bottom.size, "di Latar", bottom, grey = true, raised = null)
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(36.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Penjelasan", onClick = { info = true }),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Glyphs.info, "Penjelasan kotak ini", Modifier.size(20.dp), tint = c.secondaryLabel)
        }
    }
    if (info) InfoSheet(link, top.size, bottom.size, onApps = { info = false; openApps() }, onDismiss = { info = false })
}

/** One half: the count on the left, then the icons; a "•••" tile when there are none. */
@Composable
private fun Half(count: Int, label: String, pkgs: List<String>, grey: Boolean, raised: String?) {
    val c = LocalIos.current
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 44.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(96.dp)) {
            Text("$count", fontSize = 28.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = if (grey) c.secondaryLabel else c.label)
            Text(label, fontSize = 12.sp, lineHeight = 14.sp, color = c.secondaryLabel)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pkgs.isEmpty()) Placeholder("•••")
            for (pkg in pkgs.take(MAX_ICONS)) key(pkg) { AppIconTile(pkg, grey, raised = pkg == raised) }
            if (pkgs.size > MAX_ICONS) Placeholder("+${pkgs.size - MAX_ICONS}")
        }
    }
}

@Composable
private fun Placeholder(text: String) {
    val c = LocalIos.current
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(c.track), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
    }
}

private val greyscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** An app's icon (loaded once, off the main thread); the one on screen gets an arrow. */
@Composable
private fun AppIconTile(pkg: String, grey: Boolean, raised: Boolean) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    // Keyed by the package: a tile the list hands to another app must not keep the old icon.
    val icon by produceState(Icons.cached(pkg), pkg) { value = Icons.cached(pkg) ?: withContext(Dispatchers.IO) { Icons.load(ctx, pkg) } }
    val name = remember(pkg) { appLabel(ctx, pkg) }
    Box(Modifier.size(36.dp).semantics { contentDescription = name }) {
        val i = icon
        if (i != null) {
            Image(i, null, Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)), colorFilter = if (grey) greyscale else null, alpha = if (grey) 0.55f else 1f)
        } else {
            Placeholder(name.take(1).uppercase())
        }
        if (raised) {
            Box(
                Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(16.dp).clip(CircleShape).background(c.blue),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Glyphs.arrowUp, null, Modifier.size(11.dp), tint = androidx.compose.ui.graphics.Color.White)
            }
        }
    }
}

/**
 * The line between the halves: a sine wave whose height, speed and colour follow the link.
 * Moves only while the screen is started.
 */
@Composable
private fun Wave(link: LinkState) {
    val c = LocalIos.current
    val (ampDp, speed, tint) = when (link) {
        LinkState.IDLE -> Triple(1.5f, 0.6f, c.tertiaryLabel)
        LinkState.ACTIVE -> Triple(3f, 1.4f, c.blue)
        LinkState.CONGESTED -> Triple(5f, 3.2f, c.orange)
    }
    val amp by animateFloatAsState(ampDp, label = "amp")
    val color by animateColorAsState(tint, label = "wave")
    val pace by rememberUpdatedState(speed)
    var phase by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last = -1L
            while (true) {
                withFrameMillis { t ->
                    if (last >= 0) phase = (phase + (t - last) / 1000f * pace * 2f * PI.toFloat()) % (2f * PI.toFloat())
                    last = t
                }
            }
        }
    }
    val lower = c.track.copy(alpha = 0.2f)
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val mid = size.height / 2
        val a = amp.dp.toPx()
        val wavelength = 56.dp.toPx()
        val line = Path()
        var x = 0f
        while (x <= size.width + 4f) {
            val y = mid + a * sin(2f * PI.toFloat() * x / wavelength - phase)
            if (x == 0f) line.moveTo(x, y) else line.lineTo(x, y)
            x += 4f
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(size.width + 4f, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(fill, lower)
        drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** The sheet behind (i): what each half, the counts and the wave mean. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InfoSheet(link: LinkState, top: Int, bottom: Int, onApps: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalIos.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.groupedBackground,
    ) {
        Text(
            "Prioritas Komunikasi",
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = c.label,
        )
        LazyColumn(Modifier.fillMaxWidth()) {
            group {
                Row(
                    "Atas: didahulukan ($top)",
                    Glyphs.arrowUp,
                    c.green,
                    subtitle = "Aplikasi Utama: chat, telepon, game. Paketnya jalan duluan saat jaringan padat. " +
                        "Aplikasi yang sedang dibuka di layar ikut naik (tanda panah biru).",
                )
                Row(
                    "Bawah: di Latar ($bottom)",
                    Glyphs.layers,
                    c.gray,
                    subtitle = "Unduhan, pembaruan, cadangan. Menunggu giliran saat jaringan padat, lalu jalan " +
                        "lagi saat sepi. Aplikasi lain (Biasa) tidak ditampilkan.",
                )
                Row(
                    "Garis ombak: jaringan sekarang",
                    Glyphs.chart,
                    c.blue,
                    subtitle = "Tenang: sepi. Berombak biru: lancar. Ombak oranye tinggi: padat, aplikasi Latar dan " +
                        "Biasa sedang ditahan. Sekarang: " + when (link) {
                            LinkState.IDLE -> "sepi."
                            LinkState.ACTIVE -> "lancar."
                            LinkState.CONGESTED -> "padat."
                        },
                )
                Row(
                    "Angka di kiri",
                    Glyphs.doc,
                    c.indigo,
                    subtitle = "Jumlah aplikasi di tiap kelompok. Paling banyak $MAX_ICONS ikon tampil; sisanya \"+N\". " +
                        "\"•••\" berarti kelompok itu masih kosong.",
                )
            }
            group { ActionRow("Atur aplikasi", onApps) }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

/** Packages by what they move now, the busiest first, then by name. */
private fun byTraffic(ctx: Context, pkgs: Set<String>, rates: Map<Int, Long>): List<String> =
    pkgs.sortedWith(compareByDescending<String> { rates[Icons.uid(ctx, it)] ?: 0L }.thenBy { appLabel(ctx, it).lowercase() })

/** App icons and uids by package, loaded once per process. */
private object Icons {
    private const val PX = 96
    private val icons = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()
    private val uids = HashMap<String, Int>()

    fun cached(pkg: String): ImageBitmap? = icons[pkg]

    /** The launcher's icon when there is one: an app's own icon can differ (YouTube's drew a speck). */
    fun load(ctx: Context, pkg: String): ImageBitmap? = icons[pkg] ?: runCatching {
        val pm = ctx.packageManager
        val d = pm.getLaunchIntentForPackage(pkg)?.let { runCatching { pm.getActivityIcon(it) }.getOrNull() }
            ?: pm.getApplicationIcon(pkg)
        val b = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, PX, PX)
        d.draw(AndroidCanvas(b))
        b.asImageBitmap()
    }.getOrNull()?.also { icons[pkg] = it }

    fun uid(ctx: Context, pkg: String): Int = uids.getOrPut(pkg) {
        runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).uid }.getOrDefault(-1)
    }
}
