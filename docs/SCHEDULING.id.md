# Cara kerja penjadwalan

[English](SCHEDULING.md)

Roketnas menjadwalkan lalu lintas menurut tingkat prioritas dan antrean yang diukurnya di jaringan. Setiap aplikasi berada di satu tingkat. Utama tidak pernah ditahan. Biasa berjalan seperti biasa sampai jaringan penuh. Mengalah menunggu setiap kali aplikasi lain membutuhkan jaringan. Blokir memutus akses internet aplikasi. Layanan sistem Android dan DNS selalu dihitung sebagai Utama. Aplikasi yang sedang tampil di layar naik satu tingkat selama dibuka, sehingga video bertingkat Mengalah tetap berjalan ketika ditonton.

Mesin Roketnas mengenali aplikasi di balik setiap koneksi sebelum koneksi itu dibuka. Android memberi tahu VPN pemilik sebuah socket melalui `getConnectionOwnerUid`. Selama ada aplikasi bertingkat Mengalah, koneksi TCP baru menunggu jawaban itu sekitar 2,5 ms, sehingga batasnya berlaku sejak paket pertama.

Mesin Roketnas mengukur antrean alih-alih menebak kecepatan. Mesin itu mengirim dua ping kecil per detik ke server yang memindahkan data terbanyak, di luar tunnel. Selisih ping terhadap nilai dasarnya saat sepi adalah panjang antrean. Sebuah estimator melaporkan keadaan jaringan sebagai diam, aktif, atau padat, beserta kapasitas dan tingkat keyakinan untuk setiap arah.

Laju target mengikuti antrean di setiap arah. Target turun 15% ketika antrean melewati ambangnya, atau turun setengah ketika antrean empat kali terlalu panjang. Setelah antrean kosong, target kembali ke 90% laju sebelumnya lalu naik 5% per detik, dan naik lebih cepat selama antrean tetap kosong. Target yang melampaui dua kali laju saat pemotongan tanpa antrean naik dua kali lipat per detik, lalu dilepas pada empat kali laju itu, karena berarti jaringan lebih cepat daripada perkiraan. Beberapa ember token berbagi target tersebut. Utama dihitung tetapi tidak pernah ditahan. Biasa mengambil dari ember keseluruhan. Mengalah hanya mendapat sisa yang tidak dipakai Biasa.

Roketnas menahan lalu lintas tanpa membuang paket TCP. Unduhan melambat karena mesin membaca lebih sedikit dari server dan memberi koneksi itu buffer terima yang kecil, sehingga TCP di server ikut menunggu. Unggahan melambat melalui pacing kernel (`SO_MAX_PACING_RATE`) dan anggaran tulis untuk segmen-segmen awal yang tidak di-pace oleh Linux. Paket UDP yang melebihi anggaran dibuang tanpa pemberitahuan. QUIC milik aplikasi bertingkat Mengalah ditolak dengan pesan ICMP, sehingga aplikasinya langsung beralih ke TCP.

Rancangan dan alasannya tercatat di [docs/PLAN.md](PLAN.md). Riset yang mendasarinya, pesaing, dan sumber tercatat di [docs/RISET.md](RISET.md).
