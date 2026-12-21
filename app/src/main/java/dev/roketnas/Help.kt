package dev.roketnas

import androidx.compose.foundation.lazy.LazyListScope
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
private data class Entry(val title: String, val body: String)

private val HOW = listOf(
    Entry(
        "Cara kerja",
        "Roketnas memasang VPN lokal: lalu lintas semua aplikasi lewat Roketnas di HP ini lalu langsung ke " +
            "internet. Tidak ada server Roketnas; data Anda tidak dikirim ke mana pun. Saat jaringan penuh, " +
            "aplikasi Latar ditahan lebih dulu, lalu Biasa, supaya aplikasi Utama (telepon, chat, game) tetap lancar.",
    ),
    Entry(
        "Prioritas aplikasi",
        "Utama (bintang): selalu didahulukan. Biasa (mata): jalan seperti biasa, bawaan semua aplikasi. Latar " +
            "(bulan): mengalah saat jaringan sibuk, cocok untuk unduhan, pembaruan, dan cadangan foto. Blokir " +
            "(silang): tidak bisa memakai internet. Sistem Android dan DNS selalu Utama.",
    ),
    Entry(
        "Aplikasi yang sedang dibuka",
        "Aplikasi di layar naik satu tingkat selama dibuka: Latar jadi Biasa, Biasa jadi Utama. Jadi TikTok atau " +
            "YouTube boleh di Latar: saat ditonton videonya tetap jalan, saat ditinggal tidak merebut jaringan. " +
            "Turun lagi 2 detik setelah ditinggal atau layar mati. Butuh izin Akses Penggunaan; bisa dimatikan " +
            "di Pengaturan.",
    ),
    Entry(
        "Ping saat sibuk",
        "Waktu tunggu paket chat atau game ketika ada unduhan di latar, diukur dengan ping kecil ke server " +
            "unduhan itu (bukan uji kecepatan). Sebagai gambaran, di jaringan 256 kbit yang kami uji, tanpa Roketnas " +
            "ping naik terus selama unduhan berjalan: 1,3 detik setelah 3 detik, 6,5 detik setelah 20 detik, " +
            "lebih dari 20 detik setelah satu menit. Dengan Roketnas ping tetap sekitar 0,2–0,3 detik.",
    ),
)

private val LIMITS = listOf(
    Entry(
        "Hanya satu VPN",
        "Android hanya menjalankan satu VPN. Menyalakan VPN lain mematikan Roketnas, dan sebaliknya.",
    ),
    Entry(
        "Aplikasi ganda dan profil kerja",
        "Aplikasi ganda (dual apps), Ruang Kedua (Second Space), Secure Folder, dan profil kerja tidak diatur " +
            "Roketnas: aplikasi di sana tercatat sebagai pengguna lain.",
    ),
    Entry(
        "Aplikasi sistem yang berbagi identitas",
        "Sebagian aplikasi bawaan HP memakai satu identitas (uid) bersama, jadi hanya bisa diatur bersama-sama.",
    ),
    Entry(
        "Hotspot dan tethering",
        "Lalu lintas HP atau laptop lain yang menumpang hotspot HP ini tidak lewat Roketnas, jadi tidak diatur.",
    ),
    Entry(
        "Panggilan lewat Wi-Fi",
        "Panggilan Wi-Fi (VoWiFi) dan sebagian panggilan IP memakai IPsec dan bisa gagal lewat VPN. " +
            "Nyalakan \"Jeda saat panggilan telepon\": Roketnas mati sebentar selama panggilan.",
    ),
    Entry(
        "VPN selalu aktif dengan blokir",
        "Bila di Pengaturan Android \"Blokir koneksi tanpa VPN\" dinyalakan, internet putus selama Roketnas " +
            "mati atau dijeda (juga saat panggilan).",
    ),
    Entry(
        "Dimatikan sistem",
        "Sebagian HP mematikan aplikasi di latar. Roketnas memeriksa tiap 15 menit dan menyala lagi, tetapi " +
            "\"Paksa berhenti\" atau pembersih memori bisa menghentikannya sampai aplikasi dibuka lagi. " +
            "Ikuti panduan \"Tetap menyala\" untuk merek HP Anda.",
    ),
    Entry(
        "Yang dilewatkan",
        "Hanya TCP, UDP, dan ping yang lewat. Koneksi masuk (HP sebagai server) tidak didukung.",
    ),
    Entry(
        "Batas jaringan tetap ada",
        "Roketnas tidak menambah kecepatan: ia membagi kapasitas yang ada. Bila sinyal sangat lemah atau " +
            "jaringan BTS sendiri padat, semua aplikasi tetap lambat.",
    ),
    Entry(
        "Unduhan Latar lebih lambat",
        "Memang begitu: aplikasi Latar menunggu selama aplikasi lain butuh jaringan. Pindahkan ke Biasa " +
            "bila unduhannya sedang Anda tunggu.",
    ),
)

private val FAQ = listOf(
    Entry(
        "Internet tidak jalan?",
        "Tekan Matikan (di aplikasi atau di notifikasi). Internet kembali seperti tanpa Roketnas. Bila Roketnas " +
            "berhenti karena masalah, ia mematikan VPN sendiri supaya internet tetap jalan.",
    ),
    Entry(
        "Aplikasi tertentu tidak bisa tersambung?",
        "Periksa apakah aplikasi itu diblokir, atau Mode ketat menyala (aplikasi yang tidak dikenali ikut diblokir).",
    ),
    Entry(
        "Boros baterai?",
        "Roketnas memproses setiap paket, jadi memakai sedikit CPU sebanding dengan banyaknya data. Saat jaringan " +
            "diam, Roketnas ikut diam.",
    ),
)

/** Help: how it works, its limits, and what to do when something is wrong. Every answer starts
 * folded: the questions fit on a screen, and a tap opens one. */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(listOf<String>()) }
    val toggle = { t: String -> open = if (t in open) open - t else open + t }
    IosPage("Bantuan", back = "Pengaturan", onBack = onBack) {
        section("Tentang Roketnas", HOW, open, toggle)
        section("Batasan", LIMITS, open, toggle)
        section("Bila ada masalah", FAQ, open, toggle)
    }
}

private fun LazyListScope.section(title: String, entries: List<Entry>, open: List<String>, toggle: (String) -> Unit) {
    group(header = title, icons = false) {
        for (e in entries) {
            val c = LocalIos.current
            val shown = e.title in open
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier
                    .fillMaxWidth()
                    .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = if (shown) "Tutup" else "Buka") { toggle(e.title) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(e.title, androidx.compose.ui.Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.label)
                    androidx.compose.material3.Icon(
                        dev.roketnas.ui.Glyphs.chevronRight, null,
                        androidx.compose.ui.Modifier.size(14.dp).rotate(if (shown) 90f else 0f),
                        tint = c.tertiaryLabel,
                    )
                }
                if (shown) {
                    Text(e.body, androidx.compose.ui.Modifier.padding(top = 6.dp), fontSize = 15.sp, lineHeight = 20.sp, color = c.secondaryLabel)
                }
            }
        }
    }
}
