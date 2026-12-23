# Roketnas

[English](README.md)

Roketnas menjaga chat, telepon, dan game tetap lancar di jaringan pedalaman yang lambat. Aplikasi Android ini menjalankan VPN lokal di HP dan menentukan aplikasi yang didahulukan untuk setiap paket. Unduhan, pembaruan, dan cadangan menunggu giliran selama jaringan sibuk, sehingga pesan atau paket game tidak lagi tertahan di belakang antrean data berdetik-detik. Aplikasi ini tidak membutuhkan root maupun server, dan lalu lintasnya tidak pernah keluar dari HP melalui pihak lain.

## Tangkapan layar

<p align="center">
  <img src="docs/assets/screen-id-home.webp" width="49%" alt="Layar utama: tombol START/STOP di dalam meteran yang menunjukkan ping 58 ms saat sibuk, satu aplikasi didahulukan dan tiga mengalah">
  <img src="docs/assets/screen-id-apps.webp" width="49%" alt="Prioritas aplikasi: setiap aplikasi dengan prioritas dan pemakaian datanya, salah satunya sedang mengalah">
  <img src="docs/assets/screen-id-profile.webp" width="49%" alt="Profil: Default, Main game, Telepon dan rapat, Unduhan dulu">
  <img src="docs/assets/screen-id-settings.webp" width="49%" alt="Pengaturan: prioritaskan aplikasi yang sedang dipakai, tanya bila aplikasi lama menunggu, jeda saat telepon">
</p>

## Unduh

APK terbaru dilampirkan pada setiap [rilis](https://github.com/esabook/roketnas/releases). Ketuk Periksa pembaruan di halaman Tentang untuk mencari rilis yang lebih baru. Aplikasi menghubungi GitHub hanya saat itu, lalu membuka APK-nya di browser, sehingga Android memasangnya dari unduhan.

## Hasil uji dengan dan tanpa Roketnas

Roketnas memangkas waktu tunggu paket chat atau game dari beberapa detik menjadi beberapa ratus milidetik. Setiap uji mengukur ping ke server tersibuk selama satu aplikasi bertingkat Mengalah mengunduh atau mengunggah. Unduhan tersebut tetap memakai sebagian besar kapasitas jaringan, sehingga waktu tunggu yang turun tidak mengorbankan kecepatan aplikasi di latar.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/results-id-dark.svg">
  <img src="docs/assets/results-id-light.svg" width="100%" alt="Diagram batang median ping saat aplikasi lain sibuk. HP di 256 kbit: unduh 7,9 detik tanpa Roketnas dan 302 ms dengan Roketnas, unggah 14 detik dan 374 ms. Emulator di 256 kbit, 3G, LTE lemah, dan EDGE: 135 sampai 4.243 ms tanpa, 34 sampai 249 ms dengan. Unduhan yang terus berjalan menaikkan ping menjadi 24 detik setelah 74 detik tanpa Roketnas dan tetap 220 sampai 330 ms dengan Roketnas.">
</picture>

<details>
<summary>Angkanya dalam tabel, dengan p90, maksimum, dan kondisi uji</summary>

**HP** (Xiaomi, Android 16, Wi-Fi dibatasi 256 kbit unduh dan 128 kbit unggah dengan jeda 100 ms oleh [tools/shape.sh](tools/shape.sh))

| Beban | Ping tanpa Roketnas | Ping dengan Roketnas | Kecepatan yang tetap didapat |
|---|---|---|---|
| Unduh | median 7,9 detik, maksimum 14 detik | median 302 ms, p90 550 ms | 186 sampai 227 dari 256 kbit |
| Unggah | median 14 detik | median 374 ms, p90 643 ms | 100 sampai 112 dari 128 kbit |
| Unduhan terus berjalan | 1,3 detik setelah 3 detik, 6,5 detik setelah 21 detik, 24 detik setelah 74 detik | tetap 220 sampai 330 ms | |

**Emulator, jaringan 256 kbit** (5 kali tanpa dan 5 kali dengan, uji Mann-Whitney p ≤ 0,03, [tools/bench.py](tools/bench.py))

| Beban | Median ping tanpa | Median ping dengan | Kecepatan yang tetap didapat |
|---|---|---|---|
| Satu unduhan | 2.118 ms | 98 ms | 88% |
| Satu unggahan | 4.243 ms | 221 ms | 98% |
| Unduhan lewat 4 koneksi | 2.116 ms | 210 ms | 81% |

**Emulator, profil jaringan lain** (median ping, [tools/emu-bts.sh](tools/emu-bts.sh))

| Jaringan | Beban | Tanpa | Dengan |
|---|---|---|---|
| 3G | Unduh | 540 ms | 76 ms |
| 3G | Unggah | 1.412 ms | 60 ms |
| 3G | 4 koneksi | 2.164 ms | 107 ms |
| LTE lemah | Unduh | 135 ms | 48 ms |
| LTE lemah | Unggah | 540 ms | 34 ms |
| LTE lemah | 4 koneksi | 537 ms | 88 ms |
| EDGE | Unggah | 3.939 ms | 249 ms |

</details>

Detik-detik awal sebuah transfer masih menjadi titik lemah. Roketnas belum mengetahui kapasitas jaringan sebelum antrean pertama muncul, sehingga nilai p90 tetap lebih tinggi daripada median (misalnya 457 ms untuk satu unduhan di jaringan 256 kbit). Matriks lengkap, angka setiap build, dan pekerjaan yang belum selesai tercatat di [docs/PLAN.md](docs/PLAN.md) (tahap M5). Metode uji dijelaskan di [tools/README.md](tools/README.md).

## Cara kerja penjadwalan

Roketnas memberi setiap aplikasi tingkat prioritas, mengukur antrean di jaringan, lalu menahan hanya aplikasi yang mengalah. Rinciannya ada di [docs/SCHEDULING.id.md](docs/SCHEDULING.id.md).

## Membangun

Proyek ini membutuhkan Android SDK, NDK 28.2, Rust dengan [cargo-ndk](https://github.com/bbqsrc/cargo-ndk), dan target Android. Perintah `./gradlew assembleDebug` membangun APK. Perintah `cd rust && cargo test` menjalankan tes mesin.

- [rust/np-core](rust/np-core) berisi mesin (penjadwal, estimator, kebijakan, log lapangan).
- [app](app) berisi aplikasi Android (Compose, `PriorityVpnService`).
- [tools/README.md](tools/README.md) menjelaskan uji di HP, testbed emulator, uji UI, dan baseline profile.
- Inti jaringan [tunnel-core](https://github.com/esabook/tunnel-core) memiliki repositori sendiri. Kode ini berawal di [clumsy-droid](https://github.com/esabook/clumsy-droid).

## Kontak

Sudah mencoba Roketnas? Ceritakan hasilnya di HP Anda di [diskusi ini](https://github.com/esabook/roketnas/discussions/1).

Pertanyaan dan laporan lapangan dapat dikirim melalui Telegram di [t.me/egitsptr](https://t.me/egitsptr).

## Lisensi

Roketnas berlisensi GPL-3.0-only.
