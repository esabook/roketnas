package dev.roketnas.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Line glyphs in the manner of SF Symbols, on a 24-unit grid, drawn in black and tinted where
 * they are used. Drawn here rather than taken from an icon library: a dozen are needed.
 */
object Glyphs {
    private fun line(name: String, vararg paths: String, width: Float = 2f) = ImageVector.Builder(
        name, 24.dp, 24.dp, 24f, 24f,
    ).apply {
        for (p in paths) {
            addPath(
                addPathNodes(p),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    val chevronLeft = line("chevronLeft", "M14.5 5L7.5 12L14.5 19", width = 2.4f)
    val chevronRight = line("chevronRight", "M9.5 5.5L16 12L9.5 18.5", width = 2.2f)
    val power = line("power", "M12 3V11.5", "M6.34 7.34A8 8 0 1 0 17.66 7.34")
    val battery = line("battery", "M5 7H16A2 2 0 0 1 18 9V15A2 2 0 0 1 16 17H5A2 2 0 0 1 3 15V9A2 2 0 0 1 5 7Z", "M21 10.5V13.5", "M7 10.5V13.5", "M10.5 10.5V13.5")
    val eye = line("eye", "M2.5 12C5.5 6.5 18.5 6.5 21.5 12C18.5 17.5 5.5 17.5 2.5 12Z", "M9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0")
    val bell = line("bell", "M6 16.5V11A6 6 0 0 1 18 11V16.5L19.5 18H4.5Z", "M10 21H14")
    val pause = line("pause", "M9 6V18", "M15 6V18", width = 2.6f)
    val arrowUp = line("arrowUp", "M12 19V5", "M6 11L12 5L18 11")
    val shield = line("shield", "M12 3L19 6V11C19 16 15.5 19.5 12 21C8.5 19.5 5 16 5 11V6Z")
    val layers = line("layers", "M12 4L21 9L12 14L3 9Z", "M3 13.5L12 18.5L21 13.5")
    val chart = line("chart", "M5 20V13", "M12 20V5", "M19 20V9", width = 2.6f)
    val doc = line("doc", "M6 3H14L18 7V21H6Z", "M9 12H15", "M9 16H15")
    val info = line("info", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", "M12 11V16.5", "M12 7.5V7.6")
    val sort = line("sort", "M4 7H20", "M7 12H17", "M10 17H14")
    val star = line("star", "M12 3.8L14.5 9L20.2 9.7L16 13.6L17.1 19.3L12 16.5L6.9 19.3L8 13.6L3.8 9.7L9.5 9Z", width = 2.4f)
    val moon = line("moon", "M19.5 14.5A8 8 0 1 1 9.5 4.5A6.3 6.3 0 0 0 19.5 14.5Z", width = 2.4f)
    val cross = line("cross", "M6.5 6.5L17.5 17.5", "M17.5 6.5L6.5 17.5", width = 2.8f)
    val trash = line("trash", "M4 7H20", "M9.5 7V4.5H14.5V7", "M6 7L7 20H17L18 7", "M10 11V16", "M14 11V16")
    /** Lucide save. */
    val save = line(
        "save", "M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
        "M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7", "M7 3v4a1 1 0 0 0 1 1h7",
    )
    /** Changed and not saved (Lucide pencil-line). */
    val pencilLine = line(
        "pencilLine", "M13 21h8", "m15 5 4 4",
        "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z",
    )
    val pencil = line("pencil", "M4.5 19.5L5.3 15.6L15.8 5.1A1.8 1.8 0 0 1 18.4 5.1L18.9 5.6A1.8 1.8 0 0 1 18.9 8.2L8.4 18.7Z", "M13.8 7.1L16.9 10.2")
    val question = line("question", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", "M9.5 9.5A2.5 2.5 0 1 1 13 11.8C12.3 12.2 12 12.7 12 13.5", "M12 17V17.1")
    val share = line("share", "M12 3V14", "M8 7L12 3L16 7", "M6 11V20H18V11")
    val heart = line("heart", "M12 20C12 20 3.5 14.8 3.5 9.2A4.2 4.2 0 0 1 12 7.2A4.2 4.2 0 0 1 20.5 9.2C20.5 14.8 12 20 12 20Z")
    val download = line("download", "M12 4V15", "M7 10L12 15L17 10", "M5 20H19")
    /** A paper plane: messages (Telegram). */
    val send = line("send", "M21 3L10 14", "M21 3L14.5 21L10 14L3 9.5Z")
    val code = line("code", "M8.5 7L3.5 12L8.5 17", "M15.5 7L20.5 12L15.5 17")
    val check = line("check", "M5 12.5L10 17.5L19 7", width = 2.6f)
    /** Data up and down: metering. */
    val data = line("data", "M8 19V5", "M4.5 8.5L8 5L11.5 8.5", "M16 5V19", "M12.5 15.5L16 19L19.5 15.5")
    /** Android's Data Saver: a ring with a plus. */
    val saver = line("saver", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", "M12 8V16", "M8 12H16")
    /** A tile of Quick Settings: a rounded square with a switch. */
    val tile = line("tile", "M4 7A3 3 0 0 1 7 4H17A3 3 0 0 1 20 7V17A3 3 0 0 1 17 20H7A3 3 0 0 1 4 17Z", "M8 12H16")
    val exclaim = line("exclaim", "M12 5V13.5", "M12 18V18.1", width = 2.6f)

    /** A gear: eight teeth around a ring. */
    val gear: ImageVector = ImageVector.Builder("gear", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
            val teeth = 8
            val (outer, inner) = 10.5f to 8f
            for (i in 0 until teeth * 4) {
                // Each tooth: up the flank, across the top, down the flank, along the root.
                val a = (i / 4.0 + when (i % 4) { 0 -> -0.17; 1 -> -0.11; 2 -> 0.11; else -> 0.17 }) * 2 * PI / teeth
                val r = if (i % 4 == 1 || i % 4 == 2) outer else inner
                val (x, y) = (12 + r * cos(a)).toFloat() to (12 + r * sin(a)).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
            // The hole.
            moveTo(15.2f, 12f)
            arcTo(3.2f, 3.2f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 8.8f, y1 = 12f)
            arcTo(3.2f, 3.2f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 15.2f, y1 = 12f)
            close()
        }
    }.build()
}
