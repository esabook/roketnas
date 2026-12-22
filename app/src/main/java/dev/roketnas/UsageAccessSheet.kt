package dev.roketnas

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.roketnas.ui.ActionRow
import dev.roketnas.ui.GroupScope
import dev.roketnas.ui.IosSheet
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.Row
import dev.roketnas.ui.group
import dev.roketnas.vpn.OnScreen

/**
 * How to give Usage Access, step by step. Roketnas is installed from an APK, so newer Androids
 * may refuse the switch ("Restricted setting") until the user allows restricted settings in App
 * info; whether that is so can't be read by an app, so from Android 13 (the first with it) the
 * steps are always shown. Closes itself once the access is given.
 */
@Composable
internal fun UsageAccessSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val turn = resumeTurn()
    val allowed = remember(turn) { OnScreen.allowed(ctx) }
    LaunchedEffect(allowed) { if (allowed) onDismiss() }
    IosSheet(stringResource(R.string.usage_title), onDismiss) {
        group(footer = ctx.getString(R.string.usage_why)) {
            Step(1, stringResource(R.string.usage_step_open))
            Step(2, stringResource(R.string.usage_step_allow))
            ActionRow(stringResource(R.string.usage_open), { openUsageAccess(ctx) })
        }
        if (Build.VERSION.SDK_INT >= 33) {
            group(header = ctx.getString(R.string.usage_restricted_header), footer = ctx.getString(R.string.usage_restricted_note)) {
                Step(1, stringResource(R.string.usage_restricted_try))
                Step(2, stringResource(R.string.usage_restricted_info))
                Step(3, stringResource(R.string.usage_restricted_menu))
                Step(4, stringResource(R.string.usage_restricted_back))
                ActionRow(stringResource(R.string.usage_open_info), { openAppDetails(ctx) })
                ActionRow(stringResource(R.string.usage_google_guide), { Links.open(ctx, Links.restrictedSettings(ctx)) })
            }
        }
    }
}

/** A numbered step. */
@Composable
private fun GroupScope.Step(n: Int, text: String) {
    val c = LocalIos.current
    Row(text, leading = {
        Box(Modifier.size(24.dp).clip(CircleShape).background(c.blue.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = c.blue)
        }
    })
}
