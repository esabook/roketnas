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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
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
import dev.roketnas.ui.IosSheet
import dev.roketnas.vpn.NpTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.np_core.LinkState
import kotlin.math.PI
import kotlin.math.sin


/**
 * What Prioritas Komunikasi does now, in icons: the apps that go first above, the Latar ones
 * (grey) below, split by a wave that moves with the link (calm when quiet, high and orange
 * when congested). The counts sit on the left; (i) explains it.
 */
@Composable
internal fun PriorityCard(link: LinkState, policy: PolicyState, lifted: Pair<String, Tier>?, openApps: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val rates by NpTunnel.rates.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val traffic by NpTunnel.apps.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    var info by remember { mutableStateOf(false) }
    // What happens now, not what is set: on top the Utama apps using the internet (and the app
    // on screen when it rose to Utama), below the apps held back this moment. How many are set
    // to each level is on Prioritas aplikasi.
    val up = lifted?.takeIf { it.second == Tier.UTAMA }?.first
    val top = remember(policy, up, rates) {
        val moving = policy.utama.filterTo(HashSet()) { it != up && (Icons.uid(ctx, it)?.let { u -> rates[u] } ?: 0L) > 0 }
        listOfNotNull(up) + byTraffic(ctx, moving, rates)
    }
    val bottom = remember(traffic, rates) {
        val pm = ctx.packageManager
        val held = traffic.filter { it.held }.mapNotNullTo(HashSet()) { pm.getPackagesForUid(it.uid)?.firstOrNull() }
        byTraffic(ctx, held, rates)
    }
    val lower = c.track.copy(alpha = 0.2f)

    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(c.cell)
            .clickable(role = Role.Button, onClickLabel = "Buka prioritas aplikasi", onClick = openApps),
    ) {
        Column {
            Half(top.size, "didahulukan", top, grey = false, raised = up, ring = c.cell)
            Wave(link)
            Box(Modifier.fillMaxWidth().background(lower)) {
                Half(bottom.size, "mengalah", bottom, grey = true, raised = null, ring = lower.compositeOver(c.cell))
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

/** Icon size in the stack, and how much of each the next one covers (avatars, as in Sheets). */
private val ICON = 40.dp
private val OVERLAP = 14.dp
private val RING = 2.5.dp

/**
 * One half: the count on the left, then the icons stacked, as many as fit (the rest a "+N");
 * a "•••" when there are none. [ring] is the half's background: each icon is cut out of the
 * one under it.
 */
@Composable
private fun Half(count: Int, label: String, pkgs: List<String>, grey: Boolean, raised: String?, ring: Color) {
    val c = LocalIos.current
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 44.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(88.dp)) {
            Text("$count", fontSize = 28.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = if (grey) c.secondaryLabel else c.label)
            Text(label, fontSize = 12.sp, lineHeight = 14.sp, color = c.secondaryLabel)
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val step = ICON - OVERLAP
            val room = ((maxWidth - ICON) / step).toInt() + 1
            val shown = if (pkgs.size <= room) pkgs.size else (room - 1).coerceAtLeast(0)
            Row(horizontalArrangement = Arrangement.spacedBy(-OVERLAP), verticalAlignment = Alignment.CenterVertically) {
                if (pkgs.isEmpty()) Bubble("•••", ring)
                for (pkg in pkgs.take(shown)) key(pkg) { AppIconTile(pkg, grey, raised = pkg == raised, ring = ring) }
                if (pkgs.size > shown) Bubble("+${pkgs.size - shown}", ring)
            }
        }
    }
}

/** A round tile with a word in it, ringed like the icons. */
@Composable
private fun Bubble(text: String, ring: Color) {
    val c = LocalIos.current
    Box(
        Modifier.size(ICON).clip(CircleShape).background(ring).padding(RING).clip(CircleShape).background(c.track),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
    }
}

/** Grey and faded toward white, without transparency (the icon under it must not show through). */
private val greyscale = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToSaturation(0f)
        timesAssign(ColorMatrix(floatArrayOf(0.55f, 0f, 0f, 0f, 115f, 0f, 0.55f, 0f, 0f, 115f, 0f, 0f, 0.55f, 0f, 115f, 0f, 0f, 0f, 1f, 0f)))
    },
)

/** An app's icon in a ringed circle (loaded once, off the main thread); the one on screen gets an arrow. */
@Composable
private fun AppIconTile(pkg: String, grey: Boolean, raised: Boolean, ring: Color) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    // Keyed by the package: a tile the list hands to another app must not keep the old icon.
    val icon by produceState(Icons.cached(pkg), pkg) { value = Icons.cached(pkg) ?: withContext(Dispatchers.IO) { Icons.load(ctx, pkg) } }
    val name = remember(pkg) { appLabel(ctx, pkg) }
    Box(Modifier.size(ICON).semantics { contentDescription = name }) {
        val i = icon
        if (i != null) {
            Box(Modifier.size(ICON).clip(CircleShape).background(ring).padding(RING).clip(CircleShape).background(Color.White)) {
                Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = if (grey) greyscale else null)
            }
        } else {
            Bubble(name.take(1).uppercase(), ring)
        }
        if (raised) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(3.dp, (-3).dp)
                    .size(17.dp)
                    .clip(CircleShape)
                    .background(ring)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(c.blue),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Glyphs.arrowUp, null, Modifier.size(10.dp), tint = Color.White)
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
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = -1L
            while (true) {
                // Infinite: UI tests pause it (InfiniteAnimationPolicy), or they never idle.
                androidx.compose.animation.core.withInfiniteAnimationFrameMillis { t ->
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
    IosSheet("Prioritas Komunikasi", onDismiss) {
        run {
            group {
                Row(
                    "Atas: didahulukan sekarang ($top)",
                    Glyphs.star,
                    c.orange,
                    subtitle = "Aplikasi Utama yang sedang memakai internet. Aplikasi yang sedang Anda buka ikut " +
                        "naik ke sini (tanda panah biru).",
                )
                Row(
                    "Garis ombak: jaringan sekarang",
                    Glyphs.chart,
                    c.blue,
                    subtitle = "Datar: sepi. Ombak biru: lancar. Ombak oranye tinggi: sibuk, aplikasi Mengalah dan " +
                        "Biasa sedang ditahan. Sekarang: " + when (link) {
                            LinkState.IDLE -> "sepi."
                            LinkState.ACTIVE -> "lancar."
                            LinkState.CONGESTED -> "sibuk."
                        },
                )
                Row(
                    "Bawah: sedang mengalah ($bottom)",
                    Glyphs.moon,
                    c.indigo,
                    subtitle = "Aplikasi yang saat ini ditahan agar yang didahulukan lancar. Jalan lagi saat " +
                        "jaringan sepi. Kosong berarti tidak ada yang perlu ditahan.",
                )
                Row(
                    "Angka di kiri",
                    Glyphs.doc,
                    c.indigo,
                    subtitle = "Jumlah aplikasi di tiap baris saat ini, bukan jumlah yang Anda tetapkan (itu ada di " +
                        "Prioritas aplikasi). Ikon yang tidak muat diringkas jadi \"+N\"; \"•••\" berarti kosong.",
                )
            }
            group { ActionRow("Atur prioritas aplikasi", onApps) }
        }
    }
}

/** Packages by what they move now, the busiest first, then by name. */
private fun byTraffic(ctx: Context, pkgs: Set<String>, rates: Map<Int, Long>): List<String> =
    pkgs.sortedWith(compareByDescending<String> { Icons.uid(ctx, it)?.let { u -> rates[u] } ?: 0L }.thenBy { appLabel(ctx, it).lowercase() })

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

    /**
     * Null for a package that is not installed, and not kept: -1 would be the unknown-uid traffic
     * in [NpTunnel.rates] (an uninstalled Utama app showed as moving), and the app may be
     * installed later.
     */
    fun uid(ctx: Context, pkg: String): Int? = uids[pkg]
        ?: runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()?.also { uids[pkg] = it }
}
