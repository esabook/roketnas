package dev.roketnas

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.roketnas.ui.LocalIos
import dev.roketnas.vpn.BusyPing
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/** The gauge's sweep: 270°, open at the bottom, as a car's dial. */
private const val START = 135f
private const val SWEEP = 270f

/** Ping (ms) to a share of the dial: log-like, so 100 ms and 10 s both read (0, 100 ms, 1 s, 10 s+). */
private fun share(ms: Int): Float {
    if (ms <= 0) return 0f
    val v = ms.coerceAtMost(10_000).toFloat()
    // 0–100 ms on the first quarter, then 100 ms → 10 s on a log scale over the rest.
    return if (v <= 100f) v / 100f * 0.25f else 0.25f + 0.75f * (ln(v / 100f) / ln(100f))
}

/** Where the colours change: up to 300 ms good, up to 1 s sluggish, past it bad. */
private val BANDS = listOf(share(300) to Color(0xFF34C759), share(1000) to Color(0xFFFFCC00), 1f to Color(0xFFFF3B30))

private fun colorAt(f: Float) = BANDS.first { f <= it.first }.second

/**
 * The one switch, as a car's start/stop button: a dark round button with a light that says
 * whether it runs (green), waits (orange, paused) or starts (blue). Round it, the ping while
 * busy on a dial from 0 to 10 s and more, with a mark where the quiet ping sits. Under it the
 * two numbers.
 */
@Composable
internal fun EngineButton(on: Boolean, paused: Boolean, starting: Boolean, onClick: () -> Unit, opening: @Composable () -> Unit = {}) {
    val c = LocalIos.current
    val view = androidx.compose.ui.platform.LocalView.current
    val press = {
        // A firm click, as a car's button.
        view.performHapticFeedback(
            if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM
            else android.view.HapticFeedbackConstants.VIRTUAL_KEY,
        )
        onClick()
    }
    val meter by BusyPing.meter.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.RESUMED)
    val busy = meter.busyMs.takeIf { on && !paused }
    val idle = meter.idleMs.takeIf { on && !paused }
    val needle by animateFloatAsState(busy?.let(::share) ?: 0f, tween(600), label = "ping")
    val light by animateColorAsState(
        when {
            paused -> c.orange
            starting -> c.blue
            on -> c.green
            else -> Color(0xFF48484A)
        },
        label = "light",
    )
    val glow by animateColorAsState(if (on && !paused) Color(0xFF0A84FF) else Color.Transparent, label = "glow")

    // The dial hugs the button: its band starts a tick's length past the rim.
    Box(Modifier.size(236.dp), contentAlignment = Alignment.Center) {
        val track = c.secondaryLabel.copy(alpha = 0.5f)
        val faint = if (androidx.compose.foundation.isSystemInDarkTheme()) 0.3f else 0.22f
        Canvas(Modifier.fillMaxSize()) {
            val w = 14.dp.toPx()
            val inset = w / 2 + 1.dp.toPx()
            val arc = Size(size.width - inset * 2, size.height - inset * 2)
            val tl = Offset(inset, inset)
            // The bands, each its colour (faint past the ping), a hair apart as a dial's segments.
            val gap = 1.2f
            var from = 0f
            for ((to, col) in BANDS) {
                val a0 = START + from * SWEEP + if (from > 0f) gap / 2 else 0f
                val a1 = START + to * SWEEP - if (to < 1f) gap / 2 else 0f
                drawArc(col.copy(alpha = faint), a0, a1 - a0, false, tl, arc, style = Stroke(w))
                val end = START + needle.coerceIn(from, to) * SWEEP
                if (end > a0) drawArc(col, a0, minOf(end, a1) - a0, false, tl, arc, style = Stroke(w))
                from = to
            }
            ticks(track, inset + w / 2 + 3.dp.toPx())
            // The quiet ping: a notch across the band.
            idle?.let { mark(share(it), inset, w, c.label) }
            // The needle: from under the button's rim to the band, as a car's.
            if (on && !paused) needle(needle, 80.dp.toPx(), size.width / 2 - inset + w / 2, c.label)
        }
        // The button: a metal rim, a dark face, a blue ring while it runs.
        Box(
            Modifier
                .size(156.dp)
                .shadow(14.dp, CircleShape)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFFE5E5EA), Color(0xFF8E8E93), Color(0xFF3A3A3C))))
                .semantics { contentDescription = if (on) "Matikan Roketnas" else "Nyalakan Roketnas" }
                .clickable(role = Role.Button, onClick = press),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(142.dp)
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFF2C2C2E), Color(0xFF0B0B0C))))
                    .border(3.dp, glow, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(width = 22.dp, height = 5.dp).clip(CircleShape).background(light))
                    Spacer(Modifier.height(10.dp))
                    // As a car's: ENGINE over START STOP, the press's action lit.
                    Text("ENGINE", fontSize = 11.sp, letterSpacing = 2.sp, color = Color(0xFF8E8E93), fontWeight = FontWeight.SemiBold)
                    Text("START", fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                        color = if (on) Color(0xFF636366) else Color.White)
                    Text("STOP", fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, lineHeight = 22.sp,
                        color = if (on) Color.White else Color(0xFF636366))
                }
            }
        }
        // The scale's ends under the band's ends, and the caller's content in the opening.
        Row(
            Modifier.align(Alignment.BottomCenter).width(176.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0", fontSize = 11.sp, color = c.secondaryLabel)
            Text("10s+", fontSize = 11.sp, color = c.secondaryLabel)
        }
        Box(Modifier.align(Alignment.BottomCenter)) { opening() }
    }
    // The two numbers under the dial.
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Bottom) {
        Reading("ping saat sibuk", busy?.let(::ms) ?: "—", busy?.let { colorAt(share(it)) } ?: c.label)
        Reading("ping saat sepi", idle?.let(::ms) ?: "—", c.label)
    }
}

@Composable
private fun Reading(label: String, value: String, color: Color) {
    val c = LocalIos.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // Monospace: the digits do not jump as the ping changes.
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        Text(label, fontSize = 13.sp, color = c.secondaryLabel)
    }
}

/** Short ticks inside the dial at 0, 100 ms, 300 ms, 1 s, 3 s and 10 s. */
private fun DrawScope.ticks(color: Color, inset: Float) {
    val r = size.width / 2 - inset
    for (ms in listOf(0, 100, 300, 1000, 3000, 10_000)) {
        val a = Math.toRadians((START + share(ms) * SWEEP).toDouble())
        val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
        drawLine(color, center + dir * r, center + dir * (r - 6.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
    }
}

/** A tapered needle at [f] from radius [r0] to [r1]. */
private fun DrawScope.needle(f: Float, r0: Float, r1: Float, color: Color) {
    val a = Math.toRadians((START + f * SWEEP).toDouble())
    val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
    val side = Offset(-dir.y, dir.x)
    val base = center + dir * r0
    val tip = center + dir * r1
    val half = 4.dp.toPx()
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(base.x + side.x * half, base.y + side.y * half)
        lineTo(tip.x + side.x * 0.8f, tip.y + side.y * 0.8f)
        lineTo(tip.x - side.x * 0.8f, tip.y - side.y * 0.8f)
        lineTo(base.x - side.x * half, base.y - side.y * half)
        close()
    }
    drawPath(path, color)
}

/** A notch across the band at [f]. */
private fun DrawScope.mark(f: Float, inset: Float, w: Float, color: Color) {
    val r = size.width / 2 - inset
    val a = Math.toRadians((START + f * SWEEP).toDouble())
    val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
    drawLine(color, center + dir * (r - w / 2 - 2.dp.toPx()), center + dir * (r + w / 2 + 2.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
}
