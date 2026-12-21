package dev.roketnas

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.roketnas.ui.Block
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

/** Help: how it works, its limits, and what to do when something is wrong. */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    IosPage("Bantuan", back = "Pengaturan", onBack = onBack) {
        section("Tentang Roketnas", HOW)
        section("Batasan", LIMITS)
        section("Bila ada masalah", FAQ)
    }
}

private fun LazyListScope.section(title: String, entries: List<Entry>) {
    group(header = title, icons = false) {
        for (e in entries) {
            Block {
                val c = LocalIos.current
                Text(e.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.label)
                Text(e.body, fontSize = 15.sp, lineHeight = 20.sp, color = c.secondaryLabel)
            }
        }
    }
}
