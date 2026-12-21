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

/** The profile in force and whether the rules differ from it, for the rows below. */
@Composable
private fun profileNow(): Triple<Profile, Boolean, PolicyState> {
    val ctx = LocalContext.current
    val policy by Policy.state.collectAsStateWithLifecycle()
    val profiles by Profiles.state.collectAsStateWithLifecycle()
    val selected = remember(profiles) { Profiles.selected(ctx) }
    val changed = remember(policy, profiles) { Profiles.changed(ctx, policy) }
    return Triple(selected, changed, policy)
}

/** Icon, "Profil", the selected profile's name (or Custom when the rules differ from it), arrow. */
@Composable
internal fun GroupScope.ProfileRow(onClick: () -> Unit) {
    val c = LocalIos.current
    val (selected, changed) = profileNow()
    Row("Profil", Glyphs.layers, c.indigo, chevron = true, onClick = onClick, value = if (changed) CUSTOM else selected.name)
}

/** The home screen's title: the profile in force (or Custom) with an arrow; a tap opens the Profil page. */
@Composable
internal fun ProfilePicker(onManage: () -> Unit) {
    val c = LocalIos.current
    val (selected, changed) = profileNow()
    androidx.compose.foundation.layout.Row(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClickLabel = "Pilih profil", onClick = onManage)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Profil", fontSize = 15.sp, color = c.secondaryLabel)
        Spacer(Modifier.width(8.dp))
        Text(if (changed) CUSTOM else selected.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.label, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        Icon(Glyphs.chevronRight, null, Modifier.size(14.dp), tint = c.tertiaryLabel)
    }
}

/** What the rules are called once they differ from every saved profile's. */
private const val CUSTOM = "Custom"

/**
 * The toolbar's save button, shown while the rules are Custom: a menu to save them into the
 * profile they came from (not Default) or as a new one; from Default it goes straight to the
 * new profile sheet. With [Profiles.MAX] profiles a new one is refused with a toast.
 */
@Composable
internal fun ProfileSaveButton(shape: androidx.compose.ui.graphics.Shape = CircleShape) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val (selected, _, policy) = profileNow()
    var menu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    if (saving) SaveProfileSheet(policy) { saving = false }
    val saveNew = {
        menu = false
        if (Profiles.full(ctx)) TopToast.show("Sudah ${Profiles.MAX} profil. Hapus satu dulu di halaman Profil.", ToastType.WARNING)
        else saving = true
    }
    Box {
        GlassButton(
            Glyphs.save, "Simpan profil",
            { if (selected.id == Profiles.SARAN) saveNew() else menu = true },
            tint = Color.White, fill = c.blue, shape = shape,
        )
        IosMenu(menu, onDismiss = { menu = false }) {
            IosMenuItem("Simpan ke \"${selected.name}\"", {
                menu = false
                Profiles.replace(ctx, policy)
                TopToast.show("Disimpan ke \"${selected.name}\"", ToastType.SUCCESS)
            })
            IosMenuDivider()
            IosMenuItem("Simpan sebagai profil baru", saveNew)
        }
    }
}

/** Name and description of a new profile holding the rules in force. */
@Composable
private fun SaveProfileSheet(policy: PolicyState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(Profiles.nextName(ctx)) }
    var desc by remember { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    IosSheet(
        "Profil baru", onDismiss, cancel = "Batal", done = "Simpan", doneEnabled = name.isNotBlank(),
        onShown = { runCatching { focus.requestFocus() } },
        onDone = {
            Profiles.saveNew(ctx, name, desc, policy)
            TopToast.show("Profil \"${name.trim()}\" disimpan dan dipakai", ToastType.SUCCESS)
            onDismiss()
        },
    ) {
        group(
            footer = "Prioritas semua aplikasi saat ini disimpan ke profil ini, lalu profil ini yang dipakai.",
            icons = false,
        ) {
            TextRow(name, { name = it.take(32) }, "Nama", single = true, modifier = Modifier.focusRequester(focus))
            TextRow(desc, { desc = it.take(140) }, "Keterangan (boleh kosong)", single = false)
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

/** A name field and a description field, then Batal | Simpan. */
@Composable
private fun GroupScope.ProfileForm(
    name0: String, desc0: String, onCancel: () -> Unit, onSave: (String, String) -> Unit, indent: androidx.compose.ui.unit.Dp = 16.dp,
) {
    val c = LocalIos.current
    var name by remember { mutableStateOf(name0) }
    var desc by remember { mutableStateOf(desc0) }
    // The same rows as the new profile sheet: on the card, hairlines between, then the buttons.
    Column(Modifier.fillMaxWidth().padding(start = indent, end = 16.dp, bottom = 14.dp)) {
        Labeled("Nama") { TextRow(name, { name = it.take(32) }, "Wajib diisi", single = true, padH = 0.dp, padTop = 2.dp) }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
        Labeled("Keterangan") { TextRow(desc, { desc = it.take(140) }, "Boleh kosong", single = false, padH = 0.dp, padTop = 2.dp) }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
        Spacer(Modifier.height(12.dp))
        // Batal plain (label on grey, not greyed out), Simpan the filled primary.
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Batal", c.gray, Modifier.weight(1f), textColor = c.label, onClick = onCancel)
            Pill("Simpan", c.blue, Modifier.weight(1f), enabled = name.isNotBlank(), filled = true) { onSave(name, desc) }
        }
    }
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
 * Hapus (Batal | Simpan while editing). Rules changed since a profile was picked are Custom: a
 * row of their own, selected, saved from the toolbar.
 */
@Composable
internal fun ProfilesPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val (selected, changed, _) = profileNow()
    val profiles by Profiles.state.collectAsStateWithLifecycle()
    val all = remember(profiles) { Profiles.all(ctx) }
    var open by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var asked by remember { mutableStateOf<Profile?>(null) }
    var deleting by remember { mutableStateOf<Profile?>(null) }
    asked?.let { p ->
        Confirm("Pakai \"${p.name}\"?", "Prioritas Custom yang belum disimpan akan hilang.", "Pakai", { asked = null }) {
            Profiles.select(ctx, p.id)
        }
    }
    deleting?.let { p ->
        Confirm("Hapus \"${p.name}\"?", "Prioritas aplikasi yang sedang berlaku tidak berubah.", "Hapus", { deleting = null }) {
            Profiles.delete(ctx, p.id)
            open = null
            TopToast.show("Profil \"${p.name}\" dihapus", ToastType.INFO)
        }
    }
    IosPage("Profil", back = "Kembali", onBack = onBack, action = if (changed) { { ProfileSaveButton() } } else null) {
        group(
            footer = "Profil menyimpan prioritas semua aplikasi (Utama, Mengalah, Blokir). Paling banyak ${Profiles.MAX} profil. " +
                "Bila prioritas diubah, profil menjadi Custom: simpan lewat tombol simpan di atas. Default tidak bisa diubah.",
            icons = false,
        ) {
            if (changed) {
                Row(
                    CUSTOM,
                    subtitle = "Diubah dari \"${selected.name}\", belum disimpan",
                    leading = { Box(Modifier.size(32.dp), Alignment.Center) { Radio(true) } },
                )
            }
            for (p in all) {
                val on = p.id == selected.id && !changed
                val own = p.id != Profiles.SARAN
                Column(Modifier.animateContentSize()) {
                    Row(
                        // While editing, the fields below carry the name: the header says what is going on.
                        if (editing == p.id) "Ubah profil" else p.name,
                        titleColor = if (editing == p.id) c.secondaryLabel else c.label,
                        onClick = { open = if (open == p.id) null else p.id; editing = null },
                        leading = {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.RadioButton, onClickLabel = "Pakai ${p.name}") {
                                    if (!on) { if (changed) asked = p else Profiles.select(ctx, p.id) }
                                },
                                Alignment.Center,
                            ) { Radio(on) }
                        },
                        trailing = {
                            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Glyphs.chevronRight, if (open == p.id) "Lipat" else "Buka",
                                    Modifier.size(16.dp).rotate(if (open == p.id) 90f else 0f),
                                    tint = c.tertiaryLabel,
                                )
                            }
                        },
                    )
                    if (open == p.id) {
                        if (editing == p.id) {
                            ProfileForm(
                                p.name, p.desc,
                                indent = 62.dp,
                                onCancel = { editing = null },
                                onSave = { n, d ->
                                    Profiles.rename(ctx, p.id, n, d)
                                    editing = null
                                    TopToast.show("Profil disimpan", ToastType.SUCCESS)
                                },
                            )
                        } else {
                            Column(
                                Modifier.fillMaxWidth().padding(start = 62.dp, end = 16.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(p.desc.ifEmpty { "Tanpa keterangan." }, fontSize = 13.sp, lineHeight = 18.sp, color = c.secondaryLabel)
                                Text(
                                    "Utama ${p.rules.utama.size} · Mengalah ${p.rules.latar.size} · Blokir ${p.rules.blocked.size}",
                                    fontSize = 13.sp, color = c.secondaryLabel,
                                )
                                if (own) Buttons(Triple("Ubah", c.blue, { editing = p.id }), Triple("Hapus", c.red, { deleting = p }))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Confirm(title: String, text: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) =
    dev.roketnas.ui.IosAlert(title, text, yes, onYes, onDismiss, destructive = yes == "Hapus")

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

