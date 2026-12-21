package dev.roketnas.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

/**
 * A stack of pages, switched at once: a slide (tried, 2026-12-22) lagged, as a page's first
 * frame can take hundreds of ms. Each page keeps its saved state (scroll, folds) while a page
 * above it is open.
 */
@Stable
class PageNav internal constructor(
    private val stackState: androidx.compose.runtime.MutableState<List<String>>,
    internal val holder: SaveableStateHolder,
) {
    val stack: List<String> get() = stackState.value

    /** Opens [page] above the current one. */
    fun push(page: String) {
        stackState.value = stack + page
    }

    /** Back to the page under; the page left starts fresh next time. */
    fun pop() {
        if (stack.size < 2) return
        holder.removeState(key(stack.size - 1))
        stackState.value = stack.dropLast(1)
    }

    internal fun key(index: Int) = "$index:${stack[index]}"
}

@Composable
fun rememberPageNav(first: String): PageNav {
    val stack = rememberSaveable { mutableStateOf(listOf(first)) }
    val holder = rememberSaveableStateHolder()
    return remember { PageNav(stack, holder) }
}

/**
 * Draws [nav]'s top page; [page] draws one page by name. The back gesture (predictive back)
 * shows where it leads as Material does in an app: the top page shrinks and moves with the
 * finger, and on release the page under appears at once. The page under is not drawn during the
 * gesture: its first frame can take hundreds of ms, what made the iOS slide lag.
 */
@Composable
fun PageStack(nav: PageNav, page: @Composable (String) -> Unit) {
    val stack = nav.stack
    val back = remember { Animatable(0f) }
    val edge = remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    PredictiveBackHandler(enabled = stack.size > 1) { progress ->
        try {
            progress.collect { e ->
                edge.intValue = e.swipeEdge
                back.snapTo(e.progress)
            }
            nav.pop()
            back.snapTo(0f)
        } catch (e: CancellationException) {
            // Cancelled gesture: this coroutine is cancelled too, so the way back must not be.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { back.animateTo(0f, tween(200)) }
            throw e
        }
    }
    val c = LocalIos.current
    val behind = c.label.copy(alpha = 0.18f).compositeOver(c.groupedBackground)
    // Only during a gesture: pages without a background of their own (home) show what is under.
    Box(Modifier.fillMaxSize().drawBehind { if (back.value > 0f) drawRect(behind) }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // Read here, in the layer: a gesture's frames redraw, they do not recompose.
                    val p = back.value
                    if (p > 0f) {
                        val s = 1f - 0.1f * p
                        scaleX = s
                        scaleY = s
                        val dir = if (edge.intValue == BackEventCompat.EDGE_LEFT) 1f else -1f
                        translationX = dir * (size.width / 20f - 8.dp.toPx()) * p
                        shape = RoundedCornerShape(32.dp * p)
                        clip = true
                    }
                },
        ) {
            nav.holder.SaveableStateProvider(nav.key(stack.size - 1)) { page(stack.last()) }
        }
    }
}
