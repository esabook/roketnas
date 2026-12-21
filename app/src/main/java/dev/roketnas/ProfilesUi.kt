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
import dev.roketnas.ui.ActionRow
import dev.roketnas.ui.Block
import dev.roketnas.ui.Glyphs
import dev.roketnas.ui.GroupScope
import dev.roketnas.ui.IosPage
import dev.roketnas.ui.IosSheet
import dev.roketnas.ui.LocalIos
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

/** Icon, "Profil", the selected profile's name (with "diubah" when the rules differ), arrow. */
@Composable
internal fun GroupScope.ProfileRow(onClick: () -> Unit) {
    val c = LocalIos.current
    val (selected, changed) = profileNow()
    Row("Profil", Glyphs.layers, c.indigo, chevron = true, onClick = onClick) { ProfileName(selected.name, changed, c.secondaryLabel) }
}

/** A profile's name, with the pencil-line when the rules in force differ from it. */
@Composable
private fun ProfileName(name: String, changed: Boolean, color: Color) {
    val c = LocalIos.current
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontSize = 15.sp, color = color, maxLines = 1)
        if (changed) {
            Spacer(Modifier.width(6.dp))
            Icon(Glyphs.pencilLine, "diubah, belum disimpan", Modifier.size(16.dp), tint = c.orange)
        }
    }
}

/**
 * When the rules differ from the selected profile: save them into it (not Saran Roketnas) or as
 * a new profile. Going back, editing and deleting are on the Profil page.
 */
@Composable
internal fun GroupScope.ProfileSaveRows() {
    val ctx = LocalContext.current
    val (selected, changed, policy) = profileNow()
    var saving by remember { mutableStateOf(false) }
    if (saving) SaveProfileSheet(policy) { saving = false }
    if (!changed) return
    if (selected.id != Profiles.SARAN) {
        ActionRow("Simpan ke \"${selected.name}\"", {
            Profiles.replace(ctx, policy)
            TopToast.show("Disimpan ke \"${selected.name}\"", ToastType.SUCCESS)
        })
    }
    ActionRow("Simpan sebagai profil baru", {
        if (Profiles.full(ctx)) TopToast.show("Sudah ${Profiles.MAX} profil. Hapus satu dulu di halaman Profil.", ToastType.WARNING)
        else saving = true
    })
}

/** Name and description of a new profile holding the rules in force. */
@Composable
private fun SaveProfileSheet(policy: PolicyState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    IosSheet("Profil baru", onDismiss) {
        group(footer = "Prioritas semua aplikasi saat ini disimpan ke profil ini, lalu profil ini yang dipakai.") {
            ProfileForm(Profiles.nextName(ctx), "", onCancel = onDismiss, onSave = { name, desc ->
                Profiles.saveNew(ctx, name, desc, policy)
                TopToast.show("Profil \"${name.trim()}\" disimpan dan dipakai", ToastType.SUCCESS)
                onDismiss()
            })
        }
    }
}

/** A name field and a description field, then Batal | Simpan. */
@Composable
private fun GroupScope.ProfileForm(
    name0: String, desc0: String, onCancel: () -> Unit, onSave: (String, String) -> Unit, indent: androidx.compose.ui.unit.Dp = 16.dp,
) {
    val c = LocalIos.current
    var name by remember { mutableStateOf(name0) }
    var desc by remember { mutableStateOf(desc0) }
    Column(
        Modifier.fillMaxWidth().padding(start = indent, end = 16.dp, top = if (indent > 16.dp) 0.dp else 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Field(name, { name = it.take(32) }, "Nama profil", single = true)
        Field(desc, { desc = it.take(140) }, "Keterangan (boleh kosong)", single = false)
        Buttons(
            Triple("Batal", c.gray, onCancel),
            Triple("Simpan", c.blue, { onSave(name, desc) }).takeIf { name.isNotBlank() },
            rightText = "Simpan",
        )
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
private fun Field(value: String, onChange: (String) -> Unit, hint: String, single: Boolean) {
    val c = LocalIos.current
    BasicTextField(
        value, onChange,
        Modifier.fillMaxWidth(),
        singleLine = single,
        textStyle = TextStyle(fontSize = 15.sp, color = c.label),
        cursorBrush = SolidColor(c.blue),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.groupedBackground)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (value.isEmpty()) Text(hint, fontSize = 15.sp, color = c.tertiaryLabel)
                inner()
            }
        },
    )
}

@Composable
private fun Pill(text: String, color: Color, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = if (enabled) color else color.copy(alpha = 0.4f)
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.13f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 9.dp),
        Alignment.Center,
    ) { Text(text, color = tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

/**
 * The profiles, at most [Profiles.MAX]: each a row with a radio button (a tap on it selects the
 * profile), folded; a tap on the row unfolds its description and two buttons, Ubah | Hapus (or
 * Atur ulang when its rules were changed and not saved). Ubah turns them into the name and
 * description fields with Batal | Simpan. Saran Roketnas cannot be changed or deleted.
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
        Confirm("Pakai \"${p.name}\"?", "Perubahan prioritas yang belum disimpan ke \"${selected.name}\" akan hilang.", "Pakai", { asked = null }) {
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
    IosPage("Profil", back = "Kembali", onBack = onBack) {
        group(
            footer = "Profil menyimpan prioritas semua aplikasi (Utama, Mengalah, Blokir). Paling banyak ${Profiles.MAX} profil. " +
                "Saran Roketnas tidak bisa diubah; simpan perubahannya sebagai profil baru.",
            icons = false,
        ) {
            for (p in all) {
                val on = p.id == selected.id
                val own = p.id != Profiles.SARAN
                Column(Modifier.animateContentSize()) {
                    Row(
                        p.name,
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
                                if (on && changed) {
                                    Icon(Glyphs.pencilLine, "diubah, belum disimpan", Modifier.size(16.dp), tint = c.orange)
                                    Spacer(Modifier.width(10.dp))
                                }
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
                                val reset = on && changed
                                Buttons(
                                    Triple("Ubah", c.blue, { editing = p.id }).takeIf { own },
                                    when {
                                        reset -> Triple("Atur ulang", c.orange, {
                                            Profiles.select(ctx, p.id)
                                            TopToast.show("Prioritas kembali ke \"${p.name}\"", ToastType.INFO)
                                        })
                                        own -> Triple("Hapus", c.red, { deleting = p })
                                        else -> null
                                    },
                                    leftText = "Ubah", rightText = "Hapus",
                                )
                            }
                        }
                    }
                }
            }
        }
        if (changed) group(icons = false) { ProfileSaveRows() }
    }
}

@Composable
private fun Confirm(title: String, text: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) {
    val c = LocalIos.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = { Text(text, fontSize = 15.sp) },
        confirmButton = { androidx.compose.material3.TextButton({ onYes(); onDismiss() }) { Text(yes) } },
        dismissButton = { androidx.compose.material3.TextButton(onDismiss) { Text("Batal") } },
        containerColor = c.cell,
    )
}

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

