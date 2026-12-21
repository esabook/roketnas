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
internal fun EngineButton(on: Boolean, paused: Boolean, starting: Boolean, onClick: () -> Unit) {
    val c = LocalIos.current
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

    Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
        val track = c.track.copy(alpha = 0.35f)
        Canvas(Modifier.fillMaxSize()) {
            val w = 14.dp.toPx()
            val inset = w / 2 + 2.dp.toPx()
            val arc = Size(size.width - inset * 2, size.height - inset * 2)
            val tl = Offset(inset, inset)
            // The bands, faint; then the part up to the ping, in their colours.
            var from = 0f
            for ((to, col) in BANDS) {
                drawArc(col.copy(alpha = 0.18f), START + from * SWEEP, (to - from) * SWEEP, false, tl, arc, style = Stroke(w))
                val end = needle.coerceIn(from, to)
                if (end > from) drawArc(col, START + from * SWEEP, (end - from) * SWEEP, false, tl, arc, style = Stroke(w))
                from = to
            }
            ticks(track, inset + w + 4.dp.toPx())
            // The quiet ping: a white notch across the band.
            idle?.let { mark(share(it), inset, w, c.label) }
        }
        // The button: a metal rim, a dark face, a blue ring while it runs.
        Box(
            Modifier
                .size(176.dp)
                .shadow(14.dp, CircleShape)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFFE5E5EA), Color(0xFF8E8E93), Color(0xFF3A3A3C))))
                .semantics { contentDescription = if (on) "Matikan Roketnas" else "Nyalakan Roketnas" }
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(160.dp)
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFF2C2C2E), Color(0xFF0B0B0C))))
                    .border(3.dp, glow, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(width = 22.dp, height = 5.dp).clip(CircleShape).background(light))
                    Spacer(Modifier.height(10.dp))
                    Text("ROKETNAS", fontSize = 11.sp, letterSpacing = 2.sp, color = Color(0xFF8E8E93), fontWeight = FontWeight.SemiBold)
                    Text(
                        if (on) "STOP" else "START",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = Color.White,
                    )
                }
            }
        }
        // The scale's ends, in the dial's opening.
        Row(
            Modifier.align(Alignment.BottomCenter).offset(y = (-14).dp).width(180.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0", fontSize = 11.sp, color = c.secondaryLabel)
            Text("10+ dtk", fontSize = 11.sp, color = c.secondaryLabel)
        }
    }
    // The two numbers under the dial.
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Bottom) {
        Reading("ping saat sibuk", busy?.let(::ms) ?: "—", busy?.let { colorAt(share(it)) } ?: c.label, big = true)
        Reading("saat sepi", idle?.let(::ms) ?: "—", c.secondaryLabel, big = false)
    }
}

@Composable
private fun Reading(label: String, value: String, color: Color, big: Boolean) {
    val c = LocalIos.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = if (big) 28.sp else 20.sp, fontWeight = FontWeight.Bold, color = color)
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

/** A notch across the band at [f]. */
private fun DrawScope.mark(f: Float, inset: Float, w: Float, color: Color) {
    val r = size.width / 2 - inset
    val a = Math.toRadians((START + f * SWEEP).toDouble())
    val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
    drawLine(color, center + dir * (r - w / 2 - 2.dp.toPx()), center + dir * (r + w / 2 + 2.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
}
