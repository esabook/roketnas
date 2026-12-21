# Roketnas

[English](README.md)

Roketnas menjaga chat, telepon, dan game tetap lancar di jaringan pedalaman yang lambat. Aplikasi Android ini menjalankan VPN lokal di HP dan menentukan aplikasi yang didahulukan untuk setiap paket. Unduhan, pembaruan, dan cadangan menunggu giliran selama jaringan sibuk, sehingga pesan atau paket game tidak lagi tertahan di belakang antrean data berdetik-detik. Aplikasi ini tidak membutuhkan root maupun server, dan lalu lintasnya tidak pernah keluar dari HP melalui pihak lain.

## Unduh

APK terbaru dilampirkan pada setiap [rilis](https://github.com/esabook/roketnas/releases). Aplikasi memeriksa rilis yang lebih baru di halaman Tentang dan membuka APK-nya di browser, sehingga Android memasangnya dari unduhan.

## Hasil uji dengan dan tanpa Roketnas

Roketnas memangkas waktu tunggu paket chat atau game dari beberapa detik menjadi beberapa ratus milidetik. Setiap uji di bawah mengukur ping ke server tersibuk selama satu aplikasi bertingkat Mengalah mengunduh atau mengunggah. Unduhan tersebut tetap memakai sebagian besar kapasitas jaringan, sehingga waktu tunggu yang turun tidak mengorbankan kecepatan aplikasi di latar.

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

Detik-detik awal sebuah transfer masih menjadi titik lemah. Roketnas belum mengetahui kapasitas jaringan sebelum antrean pertama muncul, sehingga nilai p90 tetap lebih tinggi daripada median (misalnya 457 ms untuk satu unduhan di jaringan 256 kbit). Matriks lengkap, angka setiap build, dan pekerjaan yang belum selesai tercatat di [docs/PLAN.md](docs/PLAN.md) (tahap M5). Metode uji dijelaskan di [tools/README.md](tools/README.md).

## Cara kerja penjadwalan

Roketnas menjadwalkan lalu lintas menurut tingkat prioritas dan antrean yang diukurnya di jaringan. Setiap aplikasi berada di satu tingkat. Utama tidak pernah ditahan. Biasa berjalan seperti biasa sampai jaringan penuh. Mengalah menunggu setiap kali aplikasi lain membutuhkan jaringan. Blokir memutus akses internet aplikasi. Layanan sistem Android dan DNS selalu dihitung sebagai Utama. Aplikasi yang sedang tampil di layar naik satu tingkat selama dibuka, sehingga video bertingkat Mengalah tetap berjalan ketika ditonton.

Mesin Roketnas mengenali aplikasi di balik setiap koneksi sebelum koneksi itu dibuka. Android memberi tahu VPN pemilik sebuah socket melalui `getConnectionOwnerUid`. Selama ada aplikasi bertingkat Mengalah, koneksi TCP baru menunggu jawaban itu sekitar 2,5 ms, sehingga batasnya berlaku sejak paket pertama.

Mesin Roketnas mengukur antrean alih-alih menebak kecepatan. Mesin itu mengirim dua ping kecil per detik ke server yang memindahkan data terbanyak, di luar tunnel. Selisih ping terhadap nilai dasarnya saat sepi adalah panjang antrean. Sebuah estimator melaporkan keadaan jaringan sebagai diam, aktif, atau padat, beserta kapasitas dan tingkat keyakinan untuk setiap arah.

Laju target mengikuti antrean di setiap arah. Target turun 15% ketika antrean melewati ambangnya, atau turun setengah ketika antrean empat kali terlalu panjang. Setelah antrean kosong, target kembali ke 90% laju sebelumnya lalu naik 5% per detik, dan naik lebih cepat selama antrean tetap kosong. Beberapa ember token berbagi target tersebut. Utama dihitung tetapi tidak pernah ditahan. Biasa mengambil dari ember keseluruhan. Mengalah hanya mendapat sisa yang tidak dipakai Biasa.

Roketnas menahan lalu lintas tanpa membuang paket TCP. Unduhan melambat karena mesin membaca lebih sedikit dari server dan memberi koneksi itu buffer terima yang kecil, sehingga TCP di server ikut menunggu. Unggahan melambat melalui pacing kernel (`SO_MAX_PACING_RATE`) dan anggaran tulis untuk segmen-segmen awal yang tidak di-pace oleh Linux. Paket UDP yang melebihi anggaran dibuang dengan pesan ICMP, sehingga aplikasi pengirim langsung mengetahuinya.

Rancangan dan alasannya tercatat di [docs/PLAN.md](docs/PLAN.md). Riset yang mendasarinya, pesaing, dan sumber tercatat di [docs/RISET.md](docs/RISET.md).

## Membangun

Proyek ini membutuhkan Android SDK, NDK 28.2, Rust dengan [cargo-ndk](https://github.com/bbqsrc/cargo-ndk), dan target Android. Perintah `./gradlew assembleDebug` membangun APK. Perintah `cd rust && cargo test` menjalankan tes mesin.

- [rust/np-core](rust/np-core) berisi mesin (penjadwal, estimator, kebijakan, log lapangan).
- [app](app) berisi aplikasi Android (Compose, `PriorityVpnService`).
- [tools/README.md](tools/README.md) menjelaskan uji di HP, testbed emulator, uji UI, dan baseline profile.
- Inti jaringan [tunnel-core](https://github.com/esabook/tunnel-core) memiliki repositori sendiri. Kode ini berawal di [clumsy-droid](https://github.com/esabook/clumsy-droid).

## Kontak

Pertanyaan dan laporan lapangan dapat dikirim melalui Telegram di [t.me/egitsptr](https://t.me/egitsptr).

## Lisensi

Roketnas berlisensi GPL-3.0-only.
