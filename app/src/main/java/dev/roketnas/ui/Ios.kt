package dev.roketnas.ui

import androidx.compose.ui.res.stringResource
import dev.roketnas.R
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight

import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.layout.onSizeChanged

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The system colours of iOS 26 (light and dark), which the settings follow. */
@Immutable
data class IosColors(
    val groupedBackground: Color,
    val cell: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val separator: Color,
    val glass: Color,
    val glassEdge: Color,
    val blue: Color,
    val green: Color,
    val orange: Color,
    val red: Color,
    val purple: Color,
    val gray: Color,
    val indigo: Color,
    val teal: Color,
    val track: Color,
)

private val Light = IosColors(
    groupedBackground = Color(0xFFF2F2F7),
    cell = Color.White,
    label = Color.Black,
    secondaryLabel = Color(0x993C3C43),
    tertiaryLabel = Color(0x4D3C3C43),
    separator = Color(0x4A3C3C43),
    glass = Color(0xB8FFFFFF),
    glassEdge = Color(0x1F000000),
    blue = Color(0xFF007AFF),
    green = Color(0xFF34C759),
    orange = Color(0xFFFF9500),
    red = Color(0xFFFF3B30),
    purple = Color(0xFFAF52DE),
    gray = Color(0xFF8E8E93),
    indigo = Color(0xFF5856D6),
    teal = Color(0xFF30B0C7),
    track = Color(0x29787880),
)

val Dark = IosColors(
    groupedBackground = Color.Black,
    cell = Color(0xFF1C1C1E),
    label = Color.White,
    secondaryLabel = Color(0x99EBEBF5),
    tertiaryLabel = Color(0x4DEBEBF5),
    separator = Color(0xA6545458),
    glass = Color(0xB82C2C2E),
    glassEdge = Color(0x26FFFFFF),
    blue = Color(0xFF0A84FF),
    green = Color(0xFF30D158),
    orange = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A),
    purple = Color(0xFFBF5AF2),
    gray = Color(0xFF8E8E93),
    indigo = Color(0xFF5E5CE6),
    teal = Color(0xFF40C8E0),
    track = Color(0x5C787880),
)

val LocalIos = staticCompositionLocalOf { Light }


/** The app's theme: iOS system colours, and Material's components coloured to match. */
@Composable
fun RoketnasTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Dark mode changes without a new activity (manifest configChanges); the activity passes
    // [dark] once the old screen is copied for ScreenFade.
    val c = if (dark) Dark else Light
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.blue, onPrimary = Color.White, background = c.groupedBackground, surface = c.groupedBackground,
            surfaceContainerLow = c.cell, surfaceContainer = c.cell, surfaceContainerHigh = c.cell,
            onSurface = c.label, onSurfaceVariant = c.secondaryLabel, error = c.red, outline = c.separator,
        )
    } else {
        lightColorScheme(
            primary = c.blue, onPrimary = Color.White, background = c.groupedBackground, surface = c.groupedBackground,
            surfaceContainerLow = c.cell, surfaceContainer = c.cell, surfaceContainerHigh = c.cell,
            onSurface = c.label, onSurfaceVariant = c.secondaryLabel, error = c.red, outline = c.separator,
        )
    }
    CompositionLocalProvider(LocalIos provides c) { MaterialTheme(colorScheme = scheme, content = content) }
}

/** A round "Liquid Glass" button, as iOS 26 floats in its bars. */
@Composable
fun GlassButton(
    glyph: ImageVector, label: String, onClick: () -> Unit, tint: Color = LocalIos.current.label,
    modifier: Modifier = Modifier, fill: Color = LocalIos.current.glass,
    shape: androidx.compose.ui.graphics.Shape = CircleShape,
) {
    val c = LocalIos.current
    Box(
        modifier
            .size(44.dp)
            .shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.15f), spotColor = Color.Black.copy(alpha = 0.15f))
            .clip(shape)
            .background(fill)
            .border(0.5.dp, c.glassEdge, shape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyph, label, Modifier.size(22.dp), tint = tint)
    }
}

/**
 * The shape of one button in a joined group of [count]: the group's outer ends fully round, the
 * sides where buttons meet nearly square (a connected button group).
 */
fun joinedShape(index: Int, count: Int): androidx.compose.ui.graphics.Shape {
    val outer = 22.dp
    val inner = 6.dp
    val start = if (index == 0) outer else inner
    val end = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end)
}

/** Space between the buttons of a joined group. */
val JOINED_GAP = 2.dp

/**
 * A pull-down menu: a rounded card of compact rows (36 dp), an icon on the leading side, the
 * choice on the trailing side (a radio for one of several, a box for each on/off), hairlines
 * between rows and a wide gap between sections.
 */
@Composable
fun IosMenu(
    expanded: Boolean, onDismiss: () -> Unit, width: androidx.compose.ui.unit.Dp = 250.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalIos.current
    androidx.compose.material3.DropdownMenu(
        expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(width),
        shape = RoundedCornerShape(14.dp),
        containerColor = c.cell,
        tonalElevation = 0.dp,
        // A wide shadow is cut off by the popup window's edge.
        shadowElevation = 4.dp,
    ) { content() }
}

/** What a menu row chooses: one of several ([Radio]) or on/off by itself ([Check]). */
sealed interface MenuChoice {
    val on: Boolean
    data class Radio(override val on: Boolean) : MenuChoice
    data class Check(override val on: Boolean) : MenuChoice
}

/** One menu row: [leading] icon, title (and [subtitle]), then [choice] at the end. */
@Composable
fun IosMenuItem(
    title: String, onClick: () -> Unit, subtitle: String? = null, choice: MenuChoice? = null,
    destructive: Boolean = false, leading: (@Composable () -> Unit)? = null,
) {
    val c = LocalIos.current
    val role = when (choice) {
        is MenuChoice.Radio -> Role.RadioButton
        is MenuChoice.Check -> Role.Checkbox
        null -> Role.Button
    }
    androidx.compose.foundation.layout.Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .then(
                if (choice != null) Modifier.selectable(choice.on, role = role, onClick = onClick)
                else Modifier.clickable(role = role, onClick = onClick),
            )
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let {
            it()
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, lineHeight = 19.sp, color = if (destructive) c.red else c.label)
            subtitle?.let { Text(it, fontSize = 12.sp, lineHeight = 15.sp, color = c.secondaryLabel) }
        }
        when (choice) {
            is MenuChoice.Radio -> { Spacer(Modifier.width(10.dp)); MenuRadio(choice.on) }
            is MenuChoice.Check -> { Spacer(Modifier.width(10.dp)); MenuCheck(choice.on) }
            null -> Unit
        }
    }
}

/** A round radio: a ring, filled with a dot when chosen. */
@Composable
private fun MenuRadio(on: Boolean) {
    val c = LocalIos.current
    Box(
        Modifier.size(20.dp).clip(CircleShape)
            .border(if (on) 6.dp else 1.5.dp, if (on) c.blue else c.tertiaryLabel, CircleShape),
    )
}

/** A rounded square box: empty, or blue with a tick. */
@Composable
private fun MenuCheck(on: Boolean) {
    val c = LocalIos.current
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier.size(20.dp).clip(shape)
            .then(if (on) Modifier.background(c.blue) else Modifier.border(1.5.dp, c.tertiaryLabel, shape)),
        Alignment.Center,
    ) {
        if (on) Icon(Glyphs.check, null, Modifier.size(14.dp), tint = Color.White)
    }
}

/** A hairline between rows, or ([section]) the wide grey gap iOS puts between groups of rows. */
@Composable
fun IosMenuDivider(section: Boolean = false) {
    val c = LocalIos.current
    if (section) Box(Modifier.fillMaxWidth().height(6.dp).background(c.groupedBackground))
    else Box(Modifier.padding(start = 14.dp).fillMaxWidth().height(0.5.dp).background(c.separator))
}

/** A small grey title over a section of a menu. */
@Composable
fun IosMenuHeader(text: String) {
    Text(
        text,
        Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 4.dp),
        fontSize = 12.sp,
        color = LocalIos.current.secondaryLabel,
    )
}

/** How far the content scrolls before the bar's blur and tint are fully in. */
private val FADE = 32.dp

/**
 * A pushed page in the manner of iOS 26 Settings: a glass back button and the title in the bar
 * (no large title: its move into the bar jumped), the content on the grouped background. The bar
 * takes the background and a hairline once the content scrolls under it.
 */
@Composable
fun IosPage(
    title: String, back: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null,
    showTitle: Boolean = true, content: LazyListScope.() -> Unit,
) {
    // Back (button or gesture) is the page stack's (ui/Nav.kt), which animates it.
    val c = LocalIos.current
    val list = rememberLazyListState()
    // How far the bar's material has come in, 0 to 1 over the first [FADE] scrolled: read in
    // the draw phase only, so scrolling redraws the bar and recomposes nothing.
    val fade = { px: Float -> if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / px).coerceIn(0f, 1f) }
    // The page is recorded once a frame; the bar draws it again blurred under itself (iOS's
    // material). RenderEffect needs Android 12: before it the bar is a plain fill.
    val page = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val frosted = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val blur = android.os.Build.VERSION.SDK_INT >= 31
    Box(Modifier.fillMaxSize().background(c.groupedBackground)) {
        LazyColumn(
            Modifier.fillMaxSize().then(
                if (blur) Modifier.drawWithContent {
                    page.record { this@drawWithContent.drawContent() }
                    drawLayer(page)
                } else Modifier,
            ),
            state = list,
            contentPadding = PaddingValues(bottom = 40.dp),
        ) {
            // Only the top inset: with the bottom one (the keyboard's included) the page dropped
            // by the keyboard's height whenever a field took focus.
            item { Spacer(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).height(52.dp)) }
            content()
        }
        // The bar: the content scrolls under it.
        Box(
            Modifier
                .fillMaxWidth()
                .drawWithContent {
                    val f = fade(FADE.toPx())
                    if (f > 0f) {
                        if (blur) {
                            // The blurred page fades in over the sharp one, then the tint.
                            frosted.renderEffect = androidx.compose.ui.graphics.BlurEffect(
                                30.dp.toPx(), 30.dp.toPx(), androidx.compose.ui.graphics.TileMode.Decal,
                            )
                            frosted.alpha = f
                            // Only the strip under the bar, and a blur's reach below it (Decal fades
                            // the layer's edge): the whole page blurred each frame cost the GPU on scroll.
                            val strip = (size.height + 60.dp.toPx()).toInt().coerceAtMost(page.size.height)
                            frosted.record(size = androidx.compose.ui.unit.IntSize(page.size.width, strip)) { drawLayer(page) }
                            clipRect { drawLayer(frosted) }
                            drawRect(c.groupedBackground.copy(alpha = 0.8f * f))
                        } else {
                            drawRect(c.groupedBackground.copy(alpha = f))
                        }
                    }
                    drawContent()
                    if (f > 0f) drawRect(c.separator.copy(alpha = c.separator.alpha * f), Offset(0f, size.height - 0.5.dp.toPx()), Size(size.width, 0.5.dp.toPx()))
                }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .height(60.dp),
        ) {
            GlassButton(Glyphs.chevronLeft, back, onBack, modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp))
            // The title stays centred and keeps clear of the wider side (the action may hold
            // several buttons).
            var actionWidth by remember { androidx.compose.runtime.mutableIntStateOf(0) }
            action?.let {
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 16.dp)
                        .onSizeChanged { s -> actionWidth = s.width },
                ) { it() }
            }
            if (showTitle) {
                // Centred on the screen while it fits; past a wide action, centred between the back
                // button and the action.
                val end = maxOf(72.dp, with(LocalDensity.current) { actionWidth.toDp() } + 24.dp)
                Text(
                    title,
                    Modifier.align(Alignment.Center).fillMaxWidth().padding(start = 72.dp, end = end),
                    textAlign = TextAlign.Center,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.label,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * A section: an optional header, rows on one rounded card with hairlines between them (inset
 * past the icons when [icons]), an optional footer.
 */
fun LazyListScope.group(
    header: String? = null, footer: String? = null, icons: Boolean = true, info: String? = null,
    rows: @Composable GroupScope.() -> Unit,
) {
    item {
        val c = LocalIos.current
        var explain by remember { androidx.compose.runtime.mutableStateOf(false) }
        Column(Modifier.padding(top = if (header == null) 16.dp else 20.dp)) {
            header?.let {
                androidx.compose.foundation.layout.Row(
                    Modifier.padding(start = 36.dp, end = 24.dp, bottom = if (info != null) 2.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(it, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
                    // What used to be a paragraph under the group: one tap away.
                    if (info != null) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.ui_more_info_about, it)) { explain = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Glyphs.info, stringResource(R.string.ui_more_info_about, it), Modifier.size(18.dp), tint = c.secondaryLabel)
                        }
                    }
                }
            }
            if (explain && info != null) InfoSheet(header ?: "", info) { explain = false }
            val tops = remember { IntArray(32) }
            var count by remember { mutableIntStateOf(0) }
            val inset = if (icons) 54.dp else 16.dp
            Layout(
                content = { GroupScope.rows() },
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(c.cell)
                    .drawWithContent {
                        drawContent()
                        val x = inset.toPx()
                        for (i in 1 until count.coerceAtMost(tops.size)) {
                            drawRect(c.separator, Offset(x, tops[i].toFloat()), Size(size.width - x, 0.5.dp.toPx()))
                        }
                    },
            ) { measurables, constraints ->
                val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
                layout(constraints.maxWidth, placeables.sumOf { it.height }) {
                    var y = 0
                    placeables.forEachIndexed { i, p ->
                        if (i < tops.size) tops[i] = y
                        p.place(0, y)
                        y += p.height
                    }
                    if (count != placeables.size) count = placeables.size
                }
            }
            footer?.let {
                Text(
                    it,
                    Modifier.padding(start = 36.dp, end = 36.dp, top = 8.dp),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = c.secondaryLabel,
                )
            }
        }
    }
}

/** What may go in a [group]: rows and blocks. */
object GroupScope

/** The coloured rounded square that leads a row, with a white glyph. */
@Composable
fun IconTile(glyph: ImageVector, color: Color) {
    Box(
        Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyph, null, Modifier.size(16.dp), tint = Color.White)
    }
}

/**
 * The one row shape: icon, title (and a line under it), then what trails: a value, a toggle,
 * a chevron. [onClick] makes the whole row a button.
 */
@Composable
fun GroupScope.Row(
    title: String,
    glyph: ImageVector? = null,
    tile: Color = LocalIos.current.gray,
    subtitle: String? = null,
    subtitleColor: Color? = null,
    titleColor: Color? = null,
    value: String? = null,
    chevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalIos.current
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.let {
                it()
                Spacer(Modifier.width(14.dp))
            }
            glyph?.let {
                IconTile(it, tile)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, lineHeight = 20.sp, color = titleColor ?: c.label)
                subtitle?.let {
                    Text(it, fontSize = 13.sp, lineHeight = 17.sp, color = subtitleColor ?: c.secondaryLabel)
                }
            }
            value?.let {
                Spacer(Modifier.width(8.dp))
                Text(it, fontSize = 15.sp, color = c.secondaryLabel, textAlign = TextAlign.End)
            }
            trailing?.let {
                Spacer(Modifier.width(8.dp))
                it()
            }
            if (chevron) {
                Spacer(Modifier.width(6.dp))
                Icon(Glyphs.chevronRight, null, Modifier.size(16.dp), tint = c.tertiaryLabel)
            }
        }
    }
}

/** A row with an iOS toggle; the whole row toggles it. */
@Composable
fun GroupScope.ToggleRow(
    title: String, checked: Boolean, onChange: (Boolean) -> Unit, glyph: ImageVector? = null,
    tile: Color = LocalIos.current.gray, subtitle: String? = null, subtitleColor: Color? = null,
) {
    Row(title, glyph, tile, subtitle, subtitleColor, onClick = { onChange(!checked) }) {
        IosSwitch(checked, onChange)
    }
}

/**
 * A row that does something, drawn as a button: a tinted pill with its title centred. Blue text
 * alone (the iOS action row) read as a heading, not as something to tap.
 */
@Composable
fun GroupScope.ActionRow(title: String, onClick: () -> Unit, glyph: ImageVector? = null, tile: Color = LocalIos.current.blue, color: Color? = null) {
    val tint = color ?: tile
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        androidx.compose.foundation.layout.Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(tint.copy(alpha = 0.13f))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            glyph?.let {
                Icon(it, null, Modifier.size(18.dp), tint = tint)
                Spacer(Modifier.width(8.dp))
            }
            Text(title, color = tint, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }
}

/** The iOS switch: 51 × 31, green when on. */
@Composable
fun IosSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalIos.current
    val track by animateColorAsState(if (checked) c.green else c.track, label = "track")
    val x by animateDpAsState(if (checked) 20.dp else 2.dp, label = "thumb")
    Box(
        Modifier
            .size(width = 47.dp, height = 28.dp)
            .clip(CircleShape)
            .background(track)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
            ) { onChange(!checked) },
    ) {
        Box(
            Modifier
                .offset(x = x, y = 2.dp)
                .size(24.dp)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** The sheets open now, bottom to top; drawn by [SheetLayers] over the page, in the activity's window. */
class SheetHost {
    internal val sheets = androidx.compose.runtime.mutableStateListOf<SheetEntry>()
}

internal class SheetEntry {
    var card: (@Composable () -> Unit)? by mutableStateOf(null)
    var title by mutableStateOf("")
    var onDismiss: () -> Unit by mutableStateOf({})
    var onShown: () -> Unit by mutableStateOf({})
}

val LocalSheetHost = androidx.compose.runtime.staticCompositionLocalOf<SheetHost?> { null }

/**
 * Every [IosSheet] under it can open; their layers go where [SheetLayers] is placed (over the
 * pages, under the toasts).
 */
@Composable
fun ProvideSheetHost(content: @Composable () -> Unit) {
    val host = remember { SheetHost() }
    CompositionLocalProvider(LocalSheetHost provides host, content = content)
}

/** The open sheets, each over a dimmed page. */
@Composable
fun SheetLayers() {
    val host = LocalSheetHost.current ?: return
    for (e in host.sheets) androidx.compose.runtime.key(e) { SheetLayer(e) }
}

/**
 * One sheet: it rises from below over a dimming page, and goes with a tap outside, Back, or a
 * pull down (on its bar, or on its list once that is at the top). Drawn in the activity's window:
 * ModalBottomSheet made a window per opening, and that window's first frame took ~50 ms (a
 * visible hitch each time a sheet opened).
 */
@Composable
private fun SheetLayer(e: SheetEntry) {
    val density = LocalDensity.current
    val shown = remember { androidx.compose.animation.core.Animatable(0f) }
    val pull = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var height by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        shown.animateTo(1f, androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
        e.onShown()
    }
    val far = with(density) { 120.dp.toPx() }
    // The back gesture pulls the card down with the finger (predictive back); released, it goes.
    androidx.activity.compose.PredictiveBackHandler { progress ->
        try {
            progress.collect { b -> pull.snapTo(b.progress * far) }
            e.onDismiss()
        } catch (x: kotlinx.coroutines.CancellationException) {
            // Cancelled gesture: this coroutine is cancelled too, so the way back must not be.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { pull.animateTo(0f) }
            throw x
        }
    }
    fun settle(velocity: Float) {
        scope.launch {
            if (pull.value > far || (velocity > 1500f && pull.value > 0f)) e.onDismiss()
            else pull.animateTo(0f)
        }
    }
    // A pull down past the list's top moves the card; scrolling back up takes the pull first.
    val nested = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
                if (available.y < 0 && pull.value > 0f) {
                    val used = maxOf(available.y, -pull.value)
                    scope.launch { pull.snapTo(pull.value + used) }
                    return Offset(0f, used)
                }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
                if (available.y > 0 && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) {
                    scope.launch { pull.snapTo(pull.value + available.y) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }
            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                if (pull.value > 0f) { settle(available.y); return available }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            // Read in the draw phase: the fade redraws, it does not recompose.
            .drawBehind { drawRect(Color.Black.copy(alpha = 0.32f * shown.value)) }
            .pointerInput(Unit) { detectTapGestures { e.onDismiss() } },
    ) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 40.dp)
                .onSizeChanged { height = it.height }
                .graphicsLayer {
                    translationY = (1f - shown.value) * (height + 48.dp.toPx()) + pull.value
                }
                .semantics { paneTitle = e.title; isTraversalGroup = true }
                // Taps on the card stay on it.
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(
                    androidx.compose.foundation.gestures.rememberDraggableState { d -> scope.launch { pull.snapTo(maxOf(0f, pull.value + d)) } },
                    androidx.compose.foundation.gestures.Orientation.Vertical,
                    onDragStopped = { v -> settle(v) },
                )
                .nestedScroll(nested),
        ) { e.card?.invoke() }
    }
}

/**
 * The one bottom sheet: a title over grouped rows, on the grouped background, a card floating
 * 16 dp from the screen's edges. Every sheet goes through here so they all look the same. Keep
 * its open flag in a plain `remember` (not saveable): leaving the page then drops the sheet, it
 * does not come back on return. Needs [ProvideSheetHost] and [SheetLayers] above it.
 */
@Composable
fun IosSheet(
    title: String, onDismiss: () -> Unit, cancel: String? = null, done: String? = null, doneEnabled: Boolean = true,
    onDone: () -> Unit = {}, onShown: () -> Unit = {}, content: LazyListScope.() -> Unit,
) {
    val host = LocalSheetHost.current ?: error("IosSheet needs ProvideSheetHost")
    val c = LocalIos.current
    val entry = remember { SheetEntry() }
    // Written before the host reads them (the entry is new to it, or read after this page).
    entry.title = title
    entry.onDismiss = onDismiss
    entry.onShown = onShown
    entry.card = {
      val form = cancel != null || done != null
      Column(
          Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).fillMaxWidth()
              .clip(RoundedCornerShape(28.dp)).background(c.groupedBackground),
      ) {
        Spacer(Modifier.height(8.dp))
        // The bar: Batal on the left, the title, the action (bold) or the close button on the right.
        Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp)) {
            cancel?.let {
                Text(
                    it,
                    Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onDismiss).padding(horizontal = 10.dp, vertical = 8.dp),
                    fontSize = 17.sp, color = c.blue,
                )
            }
            Text(
                title,
                // Clear of Batal | Simpan in a form sheet, of the 30 dp close button otherwise.
                Modifier.align(Alignment.Center).padding(horizontal = if (form) 80.dp else 46.dp),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.label,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            done?.let {
                Text(
                    it,
                    Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = doneEnabled, role = Role.Button, onClick = onDone).padding(horizontal = 10.dp, vertical = 8.dp),
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = if (doneEnabled) c.blue else c.tertiaryLabel,
                )
            }
            if (!form) {
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(30.dp).clip(CircleShape)
                        .background(c.secondaryLabel.copy(alpha = 0.14f))
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.c_close), onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Icon(Glyphs.cross, stringResource(R.string.c_close), Modifier.size(12.dp), tint = c.secondaryLabel) }
            }
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            content()
            item { Spacer(Modifier.height(20.dp)) }
        }
      }
    }
    androidx.compose.runtime.DisposableEffect(entry) {
        host.sheets.add(entry)
        onDispose { host.sheets.remove(entry) }
    }
}

/**
 * The iOS alert: a 270 dp card, title and message centred, the buttons side by side under a
 * hairline (Batal on the left, the action on the right, bold; red when [destructive]). Not the
 * Material dialog: its left-aligned title and text buttons looked out of place here.
 */
@Composable
fun IosAlert(
    title: String, message: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
    destructive: Boolean = false, cancel: String = stringResource(R.string.c_cancel),
) {
    val c = LocalIos.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(270.dp).clip(RoundedCornerShape(14.dp)).background(c.cell),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 19.dp, bottom = 17.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.label, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(message, fontSize = 13.sp, lineHeight = 17.sp, color = c.label, textAlign = TextAlign.Center)
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().height(44.dp)) {
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Text(cancel, fontSize = 17.sp, color = c.blue) }
                Box(Modifier.width(0.5.dp).fillMaxHeight().background(c.separator))
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button) { onConfirm(); onDismiss() },
                    contentAlignment = Alignment.Center,
                ) { Text(confirm, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (destructive) c.red else c.blue) }
            }
        }
    }
}

/** A title and a paragraph in a bottom sheet: what a group's (i) opens. */
@Composable
fun InfoSheet(title: String, text: String, onDismiss: () -> Unit) {
    val c = LocalIos.current
    IosSheet(title, onDismiss) {
        // As a group's footer: the same size and grey as the paragraphs under the settings.
        item { Text(text, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = c.secondaryLabel) }
    }
}

/** A dense key and value on one line (lists of numbers). */
@Composable
fun GroupScope.CompactRow(title: String, value: String) {
    val c = LocalIos.current
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().heightIn(min = 34.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontSize = 15.sp, color = c.label)
        Spacer(Modifier.width(8.dp))
        Text(value, fontSize = 15.sp, color = c.secondaryLabel, textAlign = TextAlign.End)
    }
}

/** Free content inside a group, padded as a row's. */
@Composable
fun GroupScope.Block(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/**
 * A long group whose rows are lazy items (an app list): the card's corners on the first and
 * last, hairlines between.
 */
fun <T> LazyListScope.groupItems(
    items: List<T>, key: (T) -> Any, header: String? = null, footer: String? = null, inset: Dp = 62.dp,
    headerKey: String? = header, collapsed: Boolean = false, onHeader: (() -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    header?.let { h ->
        item(key = "header:$headerKey") {
            val c = LocalIos.current
            androidx.compose.foundation.layout.Row(
                Modifier
                    .fillMaxWidth()
                    // The tap area is the header line itself (a rounded band), not the gap above it.
                    .padding(start = 20.dp, end = 20.dp, top = if (onHeader != null) 12.dp else 24.dp, bottom = if (onHeader != null) 2.dp else 0.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .then(if (onHeader != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(if (collapsed) R.string.ui_expand else R.string.ui_collapse), onClick = onHeader) else Modifier)
                    .padding(start = 16.dp, end = 16.dp, top = if (onHeader != null) 8.dp else 0.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(h, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.secondaryLabel)
                if (onHeader != null) {
                    Icon(
                        Glyphs.chevronRight,
                        null,
                        Modifier.size(14.dp).rotate(if (collapsed) 0f else 90f),
                        tint = c.secondaryLabel,
                    )
                }
            }
        }
    }
    if (collapsed) return
    itemsIndexed(items, key = { _, it -> key(it) }) { i, it ->
        val c = LocalIos.current
        val top = if (i == 0) 26.dp else 0.dp
        val bottom = if (i == items.lastIndex) 26.dp else 0.dp
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
                .background(c.cell),
        ) {
            if (i > 0) Box(Modifier.padding(start = inset).fillMaxWidth().height(0.5.dp).background(c.separator))
            row(it)
        }
    }
    footer?.let { f ->
        item(key = "footer:$f") {
            Text(
                f,
                Modifier.padding(start = 36.dp, end = 36.dp, top = 8.dp),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = LocalIos.current.secondaryLabel,
            )
        }
    }
}

/** The iOS segmented control: a grey capsule, the chosen segment a raised white pill. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, colors: List<Color>? = null) {
    val c = LocalIos.current
    Row(
        modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(c.track)
            .padding(2.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .then(if (on) Modifier.shadow(2.dp, CircleShape).clip(CircleShape).background(if (c.cell == Color.White) Color.White else Color(0xFF636366)) else Modifier)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton) { if (!on) onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) (colors?.getOrNull(i) ?: c.label) else c.label,
                    maxLines = 1,
                )
            }
        }
    }
}
