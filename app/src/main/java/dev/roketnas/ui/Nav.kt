package dev.roketnas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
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

/** Draws [nav]'s top page; [page] draws one page by name. */
@Composable
fun PageStack(nav: PageNav, page: @Composable (String) -> Unit) {
    val stack = nav.stack
    BackHandler(enabled = stack.size > 1) { nav.pop() }
    nav.holder.SaveableStateProvider(nav.key(stack.size - 1)) { page(stack.last()) }
}
