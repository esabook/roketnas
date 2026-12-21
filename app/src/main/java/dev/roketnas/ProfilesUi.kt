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
    Row(
        "Profil", Glyphs.layers, c.indigo, chevron = true, onClick = onClick,
        value = selected.name + if (changed) " · diubah" else "",
    )
}

/**
 * When the rules differ from the selected profile: save them into it (not Saran Roketnas), as a
 * new profile, or go back to it.
 */
@Composable
internal fun GroupScope.ProfileSaveRows() {
    val ctx = LocalContext.current
    val c = LocalIos.current
    val (selected, changed, policy) = profileNow()
    var saving by remember { mutableStateOf(false) }
    if (saving) SaveProfileSheet(policy) { saving = false }
    if (!changed) return
    if (selected.id != Profiles.SARAN) ActionRow("Simpan ke \"${selected.name}\"", { Profiles.replace(ctx, policy) })
    if (Profiles.state.value.custom.size < Profiles.MAX - 1) ActionRow("Simpan sebagai profil baru", { saving = true })
    ActionRow("Kembalikan ke \"${selected.name}\"", { Profiles.select(ctx, selected.id) }, color = c.red)
}

/** Name and description of a new profile holding the rules in force. */
@Composable
private fun SaveProfileSheet(policy: PolicyState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    IosSheet("Profil baru", onDismiss) {
        group(footer = "Prioritas semua aplikasi saat ini disimpan ke profil ini, lalu profil ini yang dipakai.") {
            ProfileForm(Profiles.nextName(ctx), "", onCancel = onDismiss, onSave = { name, desc ->
                Profiles.saveNew(ctx, name, desc, policy)
                onDismiss()
            })
        }
    }
}

/** A name field, a description field, then Batal and Simpan (and Hapus, given [onDelete]). */
@Composable
private fun GroupScope.ProfileForm(
    name0: String, desc0: String, onCancel: () -> Unit, onSave: (String, String) -> Unit, onDelete: (() -> Unit)? = null,
) {
    val c = LocalIos.current
    var name by remember { mutableStateOf(name0) }
    var desc by remember { mutableStateOf(desc0) }
    Block {
        Field(name, { name = it.take(32) }, "Nama profil", single = true)
        Field(desc, { desc = it.take(140) }, "Keterangan (boleh kosong)", single = false)
        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            onDelete?.let { Pill("Hapus", c.red, Modifier.weight(1f), onClick = it) }
            Pill("Batal", c.gray, Modifier.weight(1f), onClick = onCancel)
            Pill("Simpan", c.blue, Modifier.weight(1f), enabled = name.isNotBlank()) { onSave(name, desc) }
        }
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
 * The profiles, at most [Profiles.MAX]: each a row with a radio button (a tap selects it), folded;
 * unfolded it shows its description and, for the user's own, a pencil: name, description and
 * Hapus / Batal / Simpan.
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
    asked?.let { p ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { asked = null },
            title = { Text("Pakai \"${p.name}\"?", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("Perubahan prioritas yang belum disimpan ke \"${selected.name}\" akan hilang.", fontSize = 15.sp) },
            confirmButton = { androidx.compose.material3.TextButton({ Profiles.select(ctx, p.id); asked = null }) { Text("Pakai") } },
            dismissButton = { androidx.compose.material3.TextButton({ asked = null }) { Text("Batal") } },
            containerColor = c.cell,
        )
    }
    IosPage("Profil", back = "Kembali", onBack = onBack) {
        group(
            footer = "Profil menyimpan prioritas semua aplikasi (Utama, Latar, Blokir). Paling banyak ${Profiles.MAX} profil. " +
                "Saran Roketnas tidak bisa diubah; simpan perubahannya sebagai profil baru.",
            icons = false,
        ) {
            for (p in all) {
                val on = p.id == selected.id
                Column(Modifier.animateContentSize()) {
                    Row(
                        p.name + if (on && changed) " · diubah" else "",
                        onClick = { open = if (open == p.id) null else p.id; editing = null },
                        trailing = {
                            Icon(
                                Glyphs.chevronRight, if (open == p.id) "Lipat" else "Buka",
                                Modifier.size(16.dp).rotate(if (open == p.id) 90f else 0f),
                                tint = c.tertiaryLabel,
                            )
                        },
                        leading = {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.RadioButton, onClickLabel = "Pakai ${p.name}") {
                                    if (!on) { if (changed) asked = p else Profiles.select(ctx, p.id) }
                                },
                                Alignment.Center,
                            ) { Radio(on) }
                        },
                    )
                    if (open == p.id) {
                        if (editing == p.id) {
                            ProfileForm(
                                p.name, p.desc,
                                onCancel = { editing = null },
                                onSave = { n, d -> Profiles.rename(ctx, p.id, n, d); editing = null },
                                onDelete = { Profiles.delete(ctx, p.id); editing = null; open = null },
                            )
                        } else {
                            androidx.compose.foundation.layout.Row(
                                Modifier.fillMaxWidth().padding(start = 62.dp, end = 8.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.desc.ifEmpty { "Tanpa keterangan." }, fontSize = 13.sp, lineHeight = 18.sp, color = c.secondaryLabel)
                                    Spacer(Modifier.size(4.dp))
                                    Text(
                                        "Utama ${p.rules.utama.size} · Latar ${p.rules.latar.size} · Blokir ${p.rules.blocked.size}",
                                        fontSize = 13.sp, color = c.secondaryLabel,
                                    )
                                }
                                if (p.id != Profiles.SARAN) {
                                    Box(
                                        Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Ubah atau hapus") { editing = p.id },
                                        Alignment.Center,
                                    ) { Icon(Glyphs.pencil, "Ubah atau hapus", Modifier.size(18.dp), tint = c.blue) }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (changed) group(icons = false) { ProfileSaveRows() }
    }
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

