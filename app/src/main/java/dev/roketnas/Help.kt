package dev.roketnas

import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.rotate
import dev.roketnas.ui.IosPage
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.group

/** One question or limit: a title and its answer. */
private data class Entry(@StringRes val title: Int, @StringRes val body: Int)

private val HOW = listOf(
    Entry(R.string.help_how_t, R.string.help_how_b),
    Entry(R.string.help_try_t, R.string.help_try_b),
    Entry(R.string.help_prio_t, R.string.help_prio_b),
    Entry(R.string.help_open_t, R.string.help_open_b),
    Entry(R.string.help_ping_t, R.string.help_ping_b),
)

private val LIMITS = listOf(
    Entry(R.string.help_vpn_t, R.string.help_vpn_b),
    Entry(R.string.help_profiles_t, R.string.help_profiles_b),
    Entry(R.string.help_shared_t, R.string.help_shared_b),
    Entry(R.string.help_hotspot_t, R.string.help_hotspot_b),
    Entry(R.string.help_wifi_call_t, R.string.help_wifi_call_b),
    Entry(R.string.help_always_on_t, R.string.help_always_on_b),
    Entry(R.string.help_killed_t, R.string.help_killed_b),
    Entry(R.string.help_passed_t, R.string.help_passed_b),
    Entry(R.string.help_network_t, R.string.help_network_b),
    Entry(R.string.help_yield_slow_t, R.string.help_yield_slow_b),
)

private val FAQ = listOf(
    Entry(R.string.help_no_net_t, R.string.help_no_net_b),
    Entry(R.string.help_app_fails_t, R.string.help_app_fails_b),
    Entry(R.string.help_battery_t, R.string.help_battery_b),
)

/** Help: how it works, its limits, and what to do when something is wrong. Every answer starts
 * folded: the questions fit on a screen, and a tap opens one. */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(listOf<Int>()) }
    val toggle = { t: Int -> open = if (t in open) open - t else open + t }
    val about = stringResource(R.string.help_about)
    val limits = stringResource(R.string.help_limits)
    val trouble = stringResource(R.string.help_trouble)
    IosPage(stringResource(R.string.help_title), back = stringResource(R.string.c_settings), onBack = onBack) {
        section(about, HOW, open, toggle)
        section(limits, LIMITS, open, toggle)
        section(trouble, FAQ, open, toggle)
    }
}

private fun LazyListScope.section(title: String, entries: List<Entry>, open: List<Int>, toggle: (Int) -> Unit) {
    group(header = title, icons = false) {
        for (e in entries) {
            val c = LocalIos.current
            val shown = e.title in open
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier
                    .fillMaxWidth()
                    .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = stringResource(if (shown) R.string.c_close else R.string.help_expand)) { toggle(e.title) }
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            ) {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(e.title), androidx.compose.ui.Modifier.weight(1f), fontSize = 15.sp, color = c.label)
                    androidx.compose.material3.Icon(
                        dev.roketnas.ui.Glyphs.chevronRight, null,
                        androidx.compose.ui.Modifier.size(14.dp).rotate(if (shown) 90f else 0f),
                        tint = c.tertiaryLabel,
                    )
                }
                if (shown) {
                    Text(stringResource(e.body), androidx.compose.ui.Modifier.padding(top = 6.dp), fontSize = 14.sp, lineHeight = 19.sp, color = c.secondaryLabel)
                }
            }
        }
    }
}
