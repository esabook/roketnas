package dev.roketnas

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.roketnas.ui.Block
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.GroupScope
import dev.roketnas.ui.IosPage
import dev.roketnas.ui.IosSheet
import dev.roketnas.ui.LocalIos
import dev.roketnas.ui.GlassButton
import dev.roketnas.ui.IosMenu
import dev.roketnas.ui.IosMenuDivider
import dev.roketnas.ui.IosMenuItem
import dev.roketnas.ui.ToastType
import dev.roketnas.ui.TopToast
import dev.roketnas.ui.Row
import dev.roketnas.ui.group

/**
 * The profiles, the one in force and whether the rules differ from it ([Profiles.view], worked
 * out off the main thread); null for the moment before the first.
 */
@Composable
private fun profilesNow(): ProfilesView? {
    val ctx = LocalContext.current
    return remember { Profiles.view(ctx) }.collectAsStateWithLifecycle().value
}

/** The name shown for the rules in force: the profile's, or Custom. */
@Composable
private fun ProfilesView?.shownName(): String = this?.let { if (it.changed) stringResource(R.string.prof_custom) else it.selected.name }.orEmpty()

/** Icon, "Profil", the selected profile's name (or Custom when the rules differ from it), arrow. */
@Composable
internal fun GroupScope.ProfileRow(onClick: () -> Unit) {
    val c = LocalIos.current
    val v = profilesNow()
    Row(stringResource(R.string.prof_profile), Glyphs.layers, c.indigo, chevron = true, onClick = onClick, value = v.shownName())
}

/** The profile in force (or Custom) in the dial's opening; a tap opens the Profil page. */
@Composable
internal fun ProfilePicker(onManage: () -> Unit) {
    val c = LocalIos.current
    val v = profilesNow()
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.prof_choose), onClick = onManage)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                v.shownName(), Modifier.widthIn(max = 120.dp),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.label, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(2.dp))
            Icon(Glyphs.chevronRight, null, Modifier.size(12.dp), tint = c.tertiaryLabel)
        }
    }
}

/**
 * The toolbar's save button, shown while the rules are Custom: a menu to save them into the
 * profile they came from (not Default) or as a new one; from Default it goes straight to the
 * new profile sheet. With [Profiles.MAX] profiles a new one is refused with a toast.
 */
@Composable
internal fun ProfileSaveButton(shape: androidx.compose.ui.graphics.Shape = CircleShape) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val selected = profilesNow()?.selected ?: return
    var menu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // The rules as they are when saved, read then (not a state this button recomposes for).
    if (saving) SaveProfileSheet(remember { Policy.state.value }) { saving = false }
    val saveNew = {
        menu = false
        if (Profiles.full(ctx)) TopToast.show(ctx.getString(R.string.prof_full, Profiles.MAX), ToastType.WARNING)
        else saving = true
    }
    Box {
        GlassButton(
            Glyphs.save, stringResource(R.string.prof_save),
            { if (selected.id == Profiles.SARAN) saveNew() else menu = true },
            tint = Color.White, fill = c.blue, shape = shape,
        )
        IosMenu(menu, onDismiss = { menu = false }) {
            IosMenuItem(stringResource(R.string.prof_save_to, selected.name), {
                menu = false
                Profiles.replace(ctx, Policy.state.value)
                TopToast.show(ctx.getString(R.string.prof_saved_to, selected.name), ToastType.SUCCESS)
            })
            IosMenuDivider()
            IosMenuItem(stringResource(R.string.prof_save_new), saveNew)
        }
    }
}

/** Name and description of a new profile holding the rules in force. */
@Composable
private fun SaveProfileSheet(policy: PolicyState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    ProfileSheet(
        stringResource(R.string.prof_new), remember { Profiles.nextName(ctx) }, "",
        stringResource(R.string.prof_new_footer), onDismiss,
    ) { name, desc ->
        Profiles.saveNew(ctx, name, desc, policy)
        TopToast.show(ctx.getString(R.string.prof_new_saved, name.trim()), ToastType.SUCCESS)
    }
}

/**
 * A form sheet for a profile's name and description: Batal | title | Simpan, the fields captioned
 * on one card. New profile and Ubah share it.
 */
@Composable
private fun ProfileSheet(
    title: String, name0: String, desc0: String, footer: String?, onDismiss: () -> Unit, onSave: (String, String) -> Unit,
) {
    val c = LocalIos.current
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(name0) }
    var desc by remember { mutableStateOf(desc0) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    IosSheet(
        title, onDismiss, cancel = stringResource(R.string.c_cancel), done = stringResource(R.string.c_save), doneEnabled = name.isNotBlank(),
        onShown = { runCatching { focus.requestFocus() } },
        onDone = { onSave(name, desc); onDismiss() },
    ) {
        group(footer = footer, icons = false) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                Labeled(ctx.getString(R.string.prof_name)) {
                    TextRow(name, { name = it.take(32) }, ctx.getString(R.string.prof_required), single = true, padH = 0.dp, padTop = 2.dp, modifier = Modifier.focusRequester(focus))
                }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
                Labeled(ctx.getString(R.string.prof_desc)) { TextRow(desc, { desc = it.take(140) }, ctx.getString(R.string.prof_optional), single = false, padH = 0.dp, padTop = 2.dp) }
            }
        }
    }
}

/** A text field as an iOS form row: on the card itself, the placeholder grey, 44 dp high. */
@Composable
private fun TextRow(
    value: String, onChange: (String) -> Unit, hint: String, single: Boolean, modifier: Modifier = Modifier,
    padH: androidx.compose.ui.unit.Dp = 16.dp, padTop: androidx.compose.ui.unit.Dp = 11.dp,
) {
    val c = LocalIos.current
    BasicTextField(
        value, onChange,
        modifier.fillMaxWidth(),
        singleLine = single,
        textStyle = TextStyle(fontSize = 17.sp, color = c.label),
        cursorBrush = SolidColor(c.blue),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().heightIn(min = if (padTop < 11.dp) 0.dp else 44.dp).padding(start = padH, end = padH, top = padTop, bottom = 11.dp), Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, fontSize = 17.sp, color = c.tertiaryLabel)
                inner()
            }
        },
    )
}

/** Always two buttons side by side; a null one shows greyed out and does nothing. */
@Composable
private fun Buttons(left: Triple<String, Color, () -> Unit>?, right: Triple<String, Color, () -> Unit>?, leftText: String = "", rightText: String = "") {
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(left?.first ?: leftText, left?.second ?: LocalIos.current.gray, Modifier.weight(1f), enabled = left != null) { left?.third?.invoke() }
        Pill(right?.first ?: rightText, right?.second ?: LocalIos.current.gray, Modifier.weight(1f), enabled = right != null) { right?.third?.invoke() }
    }
}

@Composable
private fun Pill(
    text: String, color: Color, modifier: Modifier, enabled: Boolean = true, textColor: Color? = null,
    filled: Boolean = false, onClick: () -> Unit,
) {
    val tint = if (enabled) color else color.copy(alpha = 0.4f)
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(if (filled) tint else tint.copy(alpha = 0.13f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 9.dp),
        Alignment.Center,
    ) {
        Text(text, color = if (filled) Color.White else textColor ?: tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** A field with a small caption at its top left. */
@Composable
private fun Labeled(label: String, field: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(label, fontSize = 12.sp, lineHeight = 14.sp, color = LocalIos.current.secondaryLabel)
        field()
    }
}

/**
 * The profiles, at most [Profiles.MAX]: each a row with a radio button (a tap on it selects the
 * profile), folded; a tap on the row unfolds its description and, for the user's own, Ubah |
 * Hapus (Ubah opens the same sheet as a new profile). Rules changed since a profile was picked are Custom: a
 * row of their own, selected, saved from the toolbar.
 */
@Composable
internal fun ProfilesPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val v = profilesNow()
    val changed = v?.changed == true
    val all = v?.all.orEmpty()
    var open by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Profile?>(null) }
    var asked by remember { mutableStateOf<Profile?>(null) }
    var deleting by remember { mutableStateOf<Profile?>(null) }
    asked?.let { p ->
        Confirm(stringResource(R.string.prof_use_q, p.name), stringResource(R.string.prof_use_lost), stringResource(R.string.prof_use), { asked = null }) {
            Profiles.select(ctx, p.id)
        }
    }
    editing?.let { p ->
        ProfileSheet(stringResource(R.string.prof_edit), p.name, p.desc, null, { editing = null }) { n, d ->
            Profiles.rename(ctx, p.id, n, d)
            TopToast.show(ctx.getString(R.string.prof_saved), ToastType.SUCCESS)
        }
    }
    deleting?.let { p ->
        Confirm(
            stringResource(R.string.prof_delete_q, p.name), stringResource(R.string.prof_delete_keeps), stringResource(R.string.c_delete),
            { deleting = null }, destructive = true,
        ) {
            Profiles.delete(ctx, p.id)
            open = null
            TopToast.show(ctx.getString(R.string.prof_deleted, p.name), ToastType.INFO)
        }
    }
    IosPage(stringResource(R.string.prof_profile), back = stringResource(R.string.c_back), onBack = onBack, action = if (changed) { { ProfileSaveButton() } } else null) {
        group(
            footer = ctx.getString(R.string.prof_footer, Profiles.MAX),
            icons = false,
        ) {
            if (changed) {
                Row(
                    ctx.getString(R.string.prof_custom),
                    subtitle = ctx.getString(R.string.prof_changed_from, v?.selected?.name.orEmpty()),
                    leading = { Box(Modifier.size(32.dp), Alignment.Center) { Radio(true) } },
                )
            }
            for (p in all) {
                val on = p.id == v?.selected?.id && !changed
                val own = p.id != Profiles.SARAN
                Column(Modifier.animateContentSize()) {
                    Row(
                        p.name,
                        onClick = { open = if (open == p.id) null else p.id },
                        leading = {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.RadioButton, onClickLabel = ctx.getString(R.string.prof_use_cd, p.name)) {
                                    if (!on) { if (changed) asked = p else Profiles.select(ctx, p.id) }
                                },
                                Alignment.Center,
                            ) { Radio(on) }
                        },
                        trailing = {
                            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Glyphs.chevronRight, ctx.getString(if (open == p.id) R.string.ui_collapse else R.string.ui_expand),
                                    Modifier.size(16.dp).rotate(if (open == p.id) 90f else 0f),
                                    tint = c.tertiaryLabel,
                                )
                            }
                        },
                    )
                    if (open == p.id) {
                            Column(
                                Modifier.fillMaxWidth().padding(start = 62.dp, end = 16.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    (if (p.id == Profiles.SARAN) Profiles.saranDesc(ctx) else p.desc).ifEmpty { ctx.getString(R.string.prof_no_desc) },
                                    fontSize = 13.sp, lineHeight = 18.sp, color = c.secondaryLabel)
                                Text(
                                    ctx.getString(R.string.c_tier_first) + " ${p.rules.utama.size} · " +
                                        ctx.getString(R.string.c_tier_yield) + " ${p.rules.latar.size} · " +
                                        ctx.getString(R.string.c_tier_blocked) + " ${p.rules.blocked.size}",
                                    fontSize = 13.sp, color = c.secondaryLabel,
                                )
                                if (own) Buttons(Triple(ctx.getString(R.string.c_edit), c.blue, { editing = p }), Triple(ctx.getString(R.string.c_delete), c.red, { deleting = p }))
                            }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Confirm(
    title: String, text: String, yes: String, onDismiss: () -> Unit, destructive: Boolean = false, onYes: () -> Unit,
) = dev.roketnas.ui.IosAlert(title, text, yes, onYes, onDismiss, destructive = destructive, cancel = stringResource(R.string.c_cancel))

/** The iOS-style radio: a ring, filled blue with a white dot when on. */
@Composable
private fun Radio(on: Boolean) {
    val c = LocalIos.current
    Box(
        Modifier.size(22.dp).clip(CircleShape)
            .then(if (on) Modifier.background(c.blue) else Modifier.border(1.5.dp, c.tertiaryLabel, CircleShape)),
        Alignment.Center,
    ) { if (on) Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White)) }
}

