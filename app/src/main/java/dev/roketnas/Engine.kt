package dev.roketnas

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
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

/** The scale's numbered marks (ms) and their labels. */
private val MAJOR = listOf(0 to "0", 100 to "100", 300 to "300", 1000 to "1s", 3000 to "3s", 10_000 to "10s")

/** The short marks between them. */
private val MINOR = listOf(25, 50, 75, 150, 200, 500, 700, 1500, 2000, 5000, 7000)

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
    val ctx = androidx.compose.ui.platform.LocalContext.current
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
    // States read only while drawing: their animations redraw, they do not recompose.
    val needle = animateFloatAsState(busy?.let(::share) ?: 0f, tween(600), label = "ping")
    val light = animateColorAsState(
        when {
            paused -> c.orange
            starting -> c.blue
            on -> c.green
            else -> Color(0xFF48484A)
        },
        label = "light",
    )
    val glow = animateColorAsState(if (on && !paused) Color(0xFF0A84FF) else Color.Transparent, label = "glow")
    val blink = rememberBlink(paused)

    // The dial round the button: a face under the band, the scale's marks and numbers on it.
    val dark = c === dev.roketnas.ui.Dark
    val measurer = rememberTextMeasurer()
    val labels = remember(measurer, c.secondaryLabel) {
        val style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
        MAJOR.map { (ms, text) -> share(ms) to measurer.measure(text, style) }
    }
    val live = on && !paused
    Box(Modifier.size(256.dp), contentAlignment = Alignment.Center) {
        // What does not move (face, faint bands, scale, numbers) is drawn into a cache once per
        // size and colours; each frame of the needle only replays it under the lit band.
        DialFace(c.cell, c.separator, c.secondaryLabel, dark, labels)
        Canvas(Modifier.fillMaxSize()) {
            val w = 14.dp.toPx()
            val inset = w / 2 + 1.dp.toPx()
            val arc = Size(size.width - inset * 2, size.height - inset * 2)
            val tl = Offset(inset, inset)
            val f = needle.value
            // The bands lit up to the ping, a hair apart as a dial's segments.
            var from = 0f
            for ((to, col) in BANDS) {
                val a0 = START + from * SWEEP + if (from > 0f) BAND_GAP / 2 else 0f
                val a1 = START + to * SWEEP - if (to < 1f) BAND_GAP / 2 else 0f
                val end = START + f.coerceIn(from, to) * SWEEP
                if (end > a0) drawArc(col, a0, minOf(end, a1) - a0, false, tl, arc, style = Stroke(w))
                from = to
            }
            // The quiet ping: a notch across the band.
            idle?.let { mark(share(it), inset, w, c.label) }
            // The needle: from under the button's rim to the band, as a car's.
            if (live) needle(f, 80.dp.toPx(), size.width / 2 - inset + w / 2, c.label)
        }
        val onLabel = stringResource(R.string.home_turn_on)
        val offLabel = stringResource(R.string.home_turn_off)
        // The button: a metal rim, a dark face, a blue ring while it runs.
        Box(
            Modifier
                .size(156.dp)
                .shadow(14.dp, CircleShape)
                .clip(CircleShape)
                .background(RIM)
                .semantics { contentDescription = if (on) offLabel else onLabel }
                .clickable(role = Role.Button, onClick = press),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(142.dp)
                    .clip(CircleShape)
                    .background(FACE)
                    .drawBehind {
                        val g = glow.value
                        if (g.alpha > 0f) drawCircle(g, size.minDimension / 2 - 1.5.dp.toPx(), style = Stroke(3.dp.toPx()))
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(width = 22.dp, height = 5.dp).clip(CircleShape).drawBehind { drawRect(light.value.copy(alpha = light.value.alpha * blinkAlpha(blink.floatValue, 0.15f))) })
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
        // The caller's content in the opening.
        Box(Modifier.align(Alignment.BottomCenter).offset(y = (-6).dp)) { opening() }
    }
    // The two numbers under the dial.
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.Bottom) {
        Reading(stringResource(R.string.home_ping_busy), busy?.let { ms(ctx, it) } ?: "—", busy?.let { colorAt(share(it)) } ?: c.label)
        Reading(stringResource(R.string.home_ping_quiet), idle?.let { ms(ctx, it) } ?: "—", c.label)
    }
}

/**
 * 1 → 0 → 1 every [BLINK_MS] while [on] (paused), else 1. Taken from the frame clock, so every
 * caller in a frame (the lamp, the Resume button) blinks in step. An infinite-animation frame:
 * UI tests pause it instead of never going idle.
 */
@Composable
internal fun rememberBlink(on: Boolean): androidx.compose.runtime.MutableFloatState {
    val v = androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    androidx.compose.runtime.LaunchedEffect(on) {
        v.floatValue = 1f
        if (!on) return@LaunchedEffect
        while (true) {
            androidx.compose.animation.core.withInfiniteAnimationFrameMillis { t ->
                v.floatValue = (0.5 + 0.5 * kotlin.math.cos(2 * Math.PI * (t % BLINK_MS) / BLINK_MS)).toFloat()
            }
        }
    }
    return v
}

/** A blink phase as an alpha from [low] (dark) to 1 (lit). */
internal fun blinkAlpha(phase: Float, low: Float) = low + (1f - low) * phase

private const val BLINK_MS = 1200L

/** The button's metal rim and its dark face. */
private val RIM = Brush.linearGradient(listOf(Color(0xFFE5E5EA), Color(0xFF8E8E93), Color(0xFF3A3A3C)))
private val FACE = Brush.radialGradient(listOf(Color(0xFF2C2C2E), Color(0xFF0B0B0C)))

/** The bands' gap (degrees). */
private const val BAND_GAP = 1.2f

/**
 * The dial's still parts: a face under the band (no gap of page between the band and the
 * button), the bands faint, the scale's marks and numbers. Built into a cache once per size and
 * colours ([drawWithCache]); the gauge's frames only replay it.
 */
@Composable
private fun DialFace(cell: Color, separator: Color, secondary: Color, dark: Boolean, labels: List<Pair<Float, TextLayoutResult>>) {
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val w = 14.dp.toPx()
            val inset = w / 2 + 1.dp.toPx()
            val arc = Size(size.width - inset * 2, size.height - inset * 2)
            val tl = Offset(inset, inset)
            val face = Brush.radialGradient(listOf(cell, if (dark) Color(0xFF111113) else Color(0xFFE9E9EE)), size.center, size.width / 2)
            val faint = if (dark) 0.3f else 0.22f
            val track = secondary.copy(alpha = 0.5f)
            val band = Stroke(w)
            val rim = Stroke(1.dp.toPx())
            val scale = inset + w / 2 + 3.dp.toPx()
            onDrawBehind {
                drawCircle(face)
                drawCircle(separator, size.width / 2 - 0.5.dp.toPx(), style = rim)
                var from = 0f
                for ((to, col) in BANDS) {
                    val a0 = START + from * SWEEP + if (from > 0f) BAND_GAP / 2 else 0f
                    val a1 = START + to * SWEEP - if (to < 1f) BAND_GAP / 2 else 0f
                    drawArc(col.copy(alpha = faint), a0, a1 - a0, false, tl, arc, style = band)
                    from = to
                }
                ticks(track, scale)
                numbers(labels, size.width / 2 - scale - 17.dp.toPx())
            }
        },
    )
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

/** The scale inside the band: long marks at [MAJOR], short ones at [MINOR]. */
private fun DrawScope.ticks(color: Color, inset: Float) {
    val r = size.width / 2 - inset
    fun mark(ms: Int, len: Float, width: Float, col: Color) {
        val a = Math.toRadians((START + share(ms) * SWEEP).toDouble())
        val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
        drawLine(col, center + dir * r, center + dir * (r - len), width, StrokeCap.Round)
    }
    MINOR.forEach { mark(it, 4.dp.toPx(), 1.dp.toPx(), color.copy(alpha = color.alpha * 0.6f)) }
    MAJOR.forEach { mark(it.first, 8.dp.toPx(), 2.dp.toPx(), color) }
}

/** The numbers upright, centred at radius [r] by their marks. */
private fun DrawScope.numbers(labels: List<Pair<Float, TextLayoutResult>>, r: Float) {
    for ((f, t) in labels) {
        val a = Math.toRadians((START + f * SWEEP).toDouble())
        val at = center + Offset(cos(a).toFloat(), sin(a).toFloat()) * r
        drawText(t, topLeft = at - Offset(t.size.width / 2f, t.size.height / 2f))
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
