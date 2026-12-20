package dev.roketnas

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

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
        "Tier aplikasi",
        "Utama: tidak pernah ditahan. Biasa: bawaan semua aplikasi. Latar: memakai sisa kapasitas saja, " +
            "cocok untuk unduhan, pembaruan, dan cadangan foto. DNS dan sistem Android selalu Utama.",
    ),
    Entry(
        "Aplikasi yang sedang dibuka",
        "Aplikasi di layar naik satu tier selama dibuka: Latar jadi Biasa, Biasa jadi Utama. Jadi TikTok atau " +
            "YouTube boleh di Latar: saat ditonton videonya tetap jalan, saat ditinggal tidak merebut jaringan. " +
            "Turun lagi 2 detik setelah ditinggal atau layar mati. Butuh izin Akses Penggunaan; bisa dimatikan " +
            "di Pengaturan.",
    ),
    Entry(
        "Ping saat sibuk",
        "Waktu tunggu paket chat atau game ketika ada unduhan di latar. \"Uji 20 detik\" mengukurnya 10 detik " +
            "dengan Roketnas lalu 10 detik tanpa Roketnas, memakai unduhan yang sedang berjalan; Roketnas tidak " +
            "mengunduh apa pun sendiri. Tanpa unduhan di latar tidak ada yang bisa dibandingkan.",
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

/** Help: how it works, its limits, and what to do when something is wrong. */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    LazyColumn(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            TextButton(onClick = onBack) { Text("‹ Kembali") }
            Text("Bantuan dan batasan", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
        section("Tentang Roketnas", HOW)
        section("Batasan", LIMITS)
        section("Bila ada masalah", FAQ)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(title: String, entries: List<Entry>) {
    item { Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp)) }
    items(entries, key = { title + it.title }) { e ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(e.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(e.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
