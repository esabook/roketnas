package dev.roketnas.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** iOS's push: fast out, a long soft landing. */
private val PUSH = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)
private const val PUSH_MS = 380
private const val POP_MS = 260

/** How far the page under moves left while the one above covers it (iOS: about a third). */
private const val UNDER_SHIFT = 0.3f

/**
 * A stack of pages as iOS (and Telegram) moves them: a new page slides in from the right over
 * the one under it, which moves a third to the left and dims; back slides it out again, and the
 * back gesture (predictive back) drags it with the finger. One [Animatable] says how far the top
 * page is from its place (0 in place, 1 off the right edge); every frame of a move is drawn from
 * it in the draw phase, so a move recomposes nothing.
 */
@Stable
class PageNav internal constructor(
    private val stackState: androidx.compose.runtime.MutableState<List<String>>,
    internal val holder: SaveableStateHolder,
    private val scope: CoroutineScope,
) {
    val stack: List<String> get() = stackState.value
    internal val offset = Animatable(0f)
    /** A move is running: taps on links wait for it. */
    internal var moving by mutableStateOf(false)

    /** Opens [page] above the current one. */
    fun push(page: String) {
        if (moving) return
        moving = true
        scope.launch {
            offset.snapTo(1f)
            stackState.value = stack + page
            settled()
            offset.animateTo(0f, tween(PUSH_MS, easing = PUSH))
            moving = false
        }
    }

    /** Back to the page under, sliding the top one out. */
    fun pop() {
        if (moving || stack.size < 2) return
        moving = true
        scope.launch {
            settled() // the page under is composed again first
            offset.animateTo(1f, tween(POP_MS, easing = PUSH))
            drop()
        }
    }

    /**
     * Waits until the page just put on screen has been composed and drawn: its first frame can
     * take hundreds of ms, and a move started before it would have run its course by then.
     */
    private suspend fun settled() {
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
    }

    /** The top page leaves for good: its saved state (scroll, folds) goes with it. */
    internal suspend fun drop() {
        holder.removeState(key(stack.size - 1))
        stackState.value = stack.dropLast(1)
        offset.snapTo(0f)
        moving = false
    }

    internal fun key(index: Int) = "$index:${stack[index]}"
}

@Composable
fun rememberPageNav(first: String): PageNav {
    val stack = rememberSaveable { mutableStateOf(listOf(first)) }
    val holder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    return remember { PageNav(stack, holder, scope) }
}

/**
 * Draws [nav]'s top page, and the one under it while a page moves. [page] draws one page by name.
 * Each keeps its saved state while covered (a page under is not composed between moves).
 */
@Composable
fun PageStack(nav: PageNav, page: @Composable (String) -> Unit) {
    val stack = nav.stack
    val bg = LocalIos.current.groupedBackground
    val top = stack.size - 1
    // Composed only while the top page is away from its place (twice per move, not per frame).
    val showUnder by remember { derivedStateOf { nav.offset.value > 0f || nav.moving } }

    PredictiveBackHandler(enabled = stack.size > 1) { progress ->
        nav.moving = true
        try {
            progress.collect { e -> nav.offset.snapTo(e.progress) }
            nav.offset.animateTo(1f, tween(POP_MS, easing = PUSH))
            nav.drop()
        } catch (e: CancellationException) {
            nav.offset.animateTo(0f, tween(POP_MS, easing = PUSH))
            nav.moving = false
            throw e
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (top > 0 && showUnder) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = -UNDER_SHIFT * size.width * (1f - nav.offset.value) }
                    .drawWithContent {
                        drawContent()
                        drawRect(Color.Black.copy(alpha = 0.12f * (1f - nav.offset.value)))
                    }
                    .background(bg),
            ) { nav.holder.SaveableStateProvider(nav.key(top - 1)) { page(stack[top - 1]) } }
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = size.width * nav.offset.value
                    // A soft edge on the left while it moves, as iOS draws.
                    shadowElevation = if (nav.offset.value > 0f) 16f else 0f
                }
                .background(bg),
        ) { nav.holder.SaveableStateProvider(nav.key(top)) { page(stack[top]) } }
    }
}
