# Riset: kelebihan, kekurangan, dan cara agar Network Priority efektif dan usable

Dibuat 2026-12-20. Perubahan yang dihasilkan riset ini sudah dimasukkan ke [PLAN.md](PLAN.md).
Sumber ada di akhir dokumen. Bagian yang ditandai *(belum bersumber)* berasal dari pengetahuan umum
dan perlu dibuktikan di lapangan.

## 1. Temuan yang mengubah rancangan

### 1.1 Target "3G/HSDPA" sudah tidak relevan di Indonesia
XL mematikan 3G pada Maret 2022, Indosat akhir 2022, dan Telkomsel Mei 2023 [1]. Masalah "pedalaman"
sekarang berupa **LTE dengan sinyal lemah atau sel yang padat**: sekitar 83 ribu desa masih tanpa 4G [1],
kecepatan turun saat mudik dan jam ramai [2], dan Starlink yang dipakai bersama melambat hampir dua pertiga
dalam setahun karena padat [3]. Wi-Fi bersama (RT/RW net, Starlink yang dibagi) kemungkinan besar juga jadi
skenario penting *(belum bersumber, perlu dicek ke calon pengguna)*.

→ **Profil uji diganti** dari "3G 64–512 kbit" menjadi "LTE lemah/padat" dan "Wi-Fi bersama yang padat".
Rentang angka tetap dipakai karena kondisinya serupa, tapi jangan menyebut 3G di UI.

### 1.2 Yang bisa dimenangkan: kemacetan yang dibuat HP sendiri
Aplikasi di HP tidak bisa mengatur pengguna lain di sel yang sama. Yang bisa diatur hanya **antrean milik
kita sendiri**. Di LTE, BTS (eNodeB) memberi tiap perangkat antrean sendiri, sehingga unduhan TikTok
atau update Play Store di HP kita menunda pesan WhatsApp **kita sendiri** *(belum bersumber: desain umum
antrean per-UE di LTE)*. Kasus inilah yang bisa diperbaiki.

Mekanismenya sudah terbukti: mengendalikan laju pengirim dari sisi penerima lewat receive window
menurunkan latensi TCP 25–49% di jaringan seluler sungguhan (DRWA) [4]. Vendor HP pun sudah memakai versi
statisnya [4]. Network Priority menyelesaikan koneksi TCP sendiri, jadi bisa melakukannya **per koneksi dan
per aplikasi**.

→ **Proposisi nilai yang jujur:** "Aplikasi berat tidak lagi merebut jaringanmu saat kamu butuh WA atau
game." Bukan "internet jadi lebih cepat".

### 1.3 Komunikasi butuh bandwidth kecil, jadi prioritas memang masuk akal
Telepon WhatsApp (Opus) masih bisa dimengerti di 6–12 kbps, sekitar 27 kbps di 2G, dan 48 kbps sebagai
angka perencanaan [5]. Pesan teks jauh lebih kecil. Link 256 kbit cukup untuk komunikasi, asalkan trafik
besar ditahan. Saat sinyal turun, yang lebih dulu jadi masalah adalah latensi, bukan putus total [5]. Itu
persis yang diperbaiki dengan mencegah antrean penuh.

### 1.4 Mengatur unduhan dari sisi klien lebih sulit daripada unggahan
Pengalaman SQM/CAKE di router: membentuk arah unggah berhasil dengan andal, arah unduh lebih sulit,
dan unduhan banyak koneksi (Steam, Play Store) adalah kasus terburuk [6]. Syaratnya: laju harus di bawah
kapasitas sungguhan [6]. Ada dua hal penting:
- **Arah unggah juga merusak arah unduh.** ACK unduhan tertahan di antrean unggah yang penuh (misalnya
  saat backup foto berjalan), sehingga arah unduh ikut lambat [4].
- **Membaca lebih lambat saja tidak cukup.** Kernel memperbesar buffer terima socket upstream secara
  otomatis sampai berukuran MB, jadi server tetap mengirim banyak data dan antrean di BTS tetap penuh.
  `SO_RCVBUF` mematikan autotuning dan membatasi window yang diumumkan [7].

→ **Desain M5 diubah:** batasi arah unggah dulu karena paling andal. Untuk arah unduh, kombinasikan
`SO_RCVBUF` kecil (seukuran BDP) per socket berprioritas rendah dengan budget baca. Unduhan banyak
koneksi dibatasi per **aplikasi**, bukan per koneksi.

### 1.5 UDP/QUIC tidak bisa ditahan dengan backpressure
Video (sekitar setengah trafik seluler; TikTok 20–40% trafik video) [8] banyak memakai QUIC [9]. QUIC
tidak punya window yang bisa kita atur. Satu-satunya cara: antrean dan membuang paket di `Stage`. Kontrol
kongesti QUIC akan menurunkan laju dengan sendirinya. Pada sebagian kernel, `getConnectionOwnerUid` untuk
UDP gagal kalau `CONFIG_INET_UDP_DIAG` tidak aktif [10].

→ Cek `CONFIG_INET_UDP_DIAG` di HP uji pada M2. Kalau tidak aktif, cadangannya: uid dari flow TCP ke host
yang sama, atau kelas "UDP tak dikenal" dengan kebijakan sendiri.

### 1.6 Klasifikasi isi trafik makin tidak mungkin, dan untungnya tidak perlu
ECH (SNI terenkripsi) sudah jadi standar RFC 9849, aktif default di Cloudflare, dan menjadi default di
Android 17 [11]. Nama host dari SNI akan makin jarang tersedia. Per **aplikasi** (uid) tetap bisa diketahui
dan sudah cukup untuk prioritas. Klasifikasi "chat vs media dalam satu aplikasi" dari ChatGPT dihapus
dari MVP dan diganti heuristik sederhana: flow kecil yang interaktif dibedakan dari flow besar.

## 2. Pesaing dan apa yang sudah gratis

| Alternatif | Bisa | Tidak bisa |
|---|---|---|
| Toggle data per aplikasi bawaan HyperOS, Data Saver Android [12][13] | Blokir per aplikasi (seluler/Wi-Fi), batasi data latar | Prioritas, pembatasan laju, antrean |
| Firewall VPN (NetGuard, Rethink) | Blokir per aplikasi dan per domain | Prioritas atau pembatasan laju yang berarti |
| Firewall Shizuku tanpa VPN (ShizuWall: `cmd connectivity set-chain3-enabled` + `set-package-networking-enabled`) [14] | Blokir per aplikasi tanpa memakai slot VPN | Hanya hidup/mati, tanpa pembatasan laju |
| "Game booster" | Kebanyakan placebo, tidak ada bukti perbaikan ping [15] | — |

Kesimpulannya, **ALLOW/BLOCK saja tidak bernilai** karena sudah gratis di HP. Pembedanya ada dua:
**pembatasan laju per aplikasi berdasarkan kapasitas terukur**, dan **bukti yang terlihat** bahwa cara ini
bekerja, sesuatu yang tidak dimiliki game booster.

## 3. Kelebihan dan kekurangan

**Kelebihan**
- Mekanismenya nyata dan terukur (1.2), tidak seperti game booster.
- Tanpa root. Engine sudah efisien (41–44 ms CPU/MB), jadi beban baterai rendah.
- Kebutuhan komunikasi kecil (1.3), jadi efeknya besar di link sempit.
- Inti tunnel sudah jadi dan sudah teruji di HP.

**Kekurangan dan batasan**
- Tidak membantu kalau sel sudah penuh oleh pengguna lain. Yang diatur hanya antrean milik sendiri.
- UDP/QUIC hanya bisa dikendalikan dengan membuang paket (1.5).
- Satu slot VPN: bentrok dengan VPN lain, dan tidak bisa dipakai bersama firewall VPN.
- HyperOS dan ROM lain agresif mematikan service latar [16]. Pengguna perlu panduan pengaturan,
  dan pengaturan bisa ter-reset setelah update firmware.
- Google Play hanya mengizinkan VpnService untuk kategori tertentu ("network-related tools", firewall),
  dengan formulir deklarasi, video, dan pengungkapan yang jelas [17]. Bisa lolos, tapi prosesnya panjang.
- Rancangan ChatGPT terlalu rumit untuk pengguna awam: P1–P6, profil pipeline, klasifikasi, learning.

## 4. Solusi agar efektif dan usable

### Efektif
1. **Validasi dulu sebelum membangun scheduler.** Build M1/M2 (pass-through + uid) dipakai sebagai alat
   ukur di HP calon pengguna selama beberapa hari. Yang dicatat: byte per aplikasi, RTT upstream
   (`TCP_INFO`), dan kapan RTT melonjak bersamaan dengan aplikasi apa. Kalau kemacetan yang dibuat HP
   sendiri tidak sering terjadi, proyek ini perlu berbalik arah sebelum M5.
2. **Batasi arah unggah dulu**, lalu arah unduh dengan `SO_RCVBUF` + budget baca (1.4).
3. **Batas laju per aplikasi**, bukan per koneksi, supaya unduhan banyak koneksi tetap terkendali.
4. **Aplikasi latar adalah sasaran utama.** Update, backup, dan prefetch biasanya berjalan saat aplikasi
   tidak dibuka. Aplikasi yang tidak di depan layar otomatis turun ke tier terendah.
   Deteksinya lewat `UsageStatsManager`, dengan izin khusus Usage Access.
5. **Target laju adaptif:** naik perlahan saat RTT stabil, turun cepat saat RTT naik (gaya BBR/CAKE
   autorate), dan reset saat pindah jaringan.

### Usable
1. **Satu tombol utama: "Mode Komunikasi"**, dengan tiga tier saja: **Utama**, **Biasa**, **Latar**.
   P1–P6 tetap ada di dalam sebagai bobot DRR, tapi tidak ditampilkan.
2. **Preset untuk aplikasi umum:** WA/Telegram/Signal → Utama. Game populer → Utama (khusus UDP).
   TikTok/YouTube/Play Store/Google Photos → Latar. Sisanya Biasa. Pengguna hanya mengubah pengecualian.
3. **Aplikasi yang sedang dibuka otomatis naik satu tier.** Kalau pengguna sedang menonton TikTok, video itu
   yang dia mau, jadi jangan ditahan habis.
4. **Bukti di layar:** "Ping saat sibuk" sebelum dan sesudah mode aktif, kapasitas terukur, dan aplikasi
   mana yang sedang ditahan. Ini pembeda dari game booster. Tambahan opsional: tombol "Uji 20 detik".
5. **Onboarding untuk HyperOS/MIUI:** autostart, "No restrictions" di penghemat baterai, kunci di Recents [16].
   Aplikasi mendeteksi sendiri kalau VPN mati tidak wajar dan menampilkan panduannya lagi.
6. **Tombol darurat** di notifikasi, dan kegagalan apa pun membuat internet kembali normal (fail-open).

### Distribusi
- Google Play: deklarasikan sebagai "network-related tool" dengan pengungkapan yang menonjol [17].
  Rilis juga di GitHub/F-Droid, yang cocok dengan lisensi GPL-3.0.
- **Mode Lite lewat Shizuku** (setelah MVP): blokir aplikasi Latar dengan chain-3 [14] tanpa slot VPN, untuk
  pengguna yang sudah memakai VPN lain. Tanpa pembatasan laju, jadi efeknya lebih kecil, tapi tidak bentrok.

## 4b. Teknik dari Mister Download Manager (MDM)

[MDM](https://github.com/anefzaoui/misterdownloadmanager) adalah download manager dari Rust, GPL-3.0, dan
juga ada versi Android-nya. Dicek pada 2026-12-20.

**Angka "1 detik vs 5,5 detik" tidak berlaku untuk jaringan pedalaman.** Benchmark-nya berjalan di
loopback, dengan server uji di komputer yang sama. Yang diukur adalah overhead program, terutama jeda
mulai sekitar 3 detik di IDM, bukan kecepatan internet [18].

**Teknik intinya justru berlawanan dengan Network Priority.** MDM mempercepat *satu* unduhan dengan
memecahnya ke banyak koneksi (8 secara default). Di bottleneck bersama, cara ini merebut jatah lebih besar.
Unduhan banyak koneksi seperti itulah yang harus ditahan Network Priority (§1.4). Teknik ini juga tidak bisa
diterapkan ke trafik aplikasi lain: isinya HTTPS terenkripsi, dan permintaan `Range` tidak bisa dipecah dari
luar aplikasi.

**Yang layak diambil:**

| Dari MDM | Dipakai untuk | Catatan |
|---|---|---|
| `limiter.rs`: satu token bucket dipakai bersama semua koneksi satu unduhan; limit bisa diubah saat berjalan dan langsung berlaku ke antrean tunggu; burst maksimal 1 detik budget; token boleh negatif (utang) [19] | Bucket **per aplikasi** dipakai bersama semua flow aplikasi itu, inti dari `read_budget` dan batas tulis upstream di M5 | MDM menyatakan "membatasi pembacaan socket membuat TCP memperlambat server", mekanisme yang sama dengan rencana kita. Yang diambil idenya saja (sekitar 100 baris), karena MDM memakai tokio + Mutex, sedangkan engine kita satu thread `poll`. `SO_RCVBUF` tetap ditambahkan, karena di HP antrean BTS lebih penting daripada di desktop |
| `planner.rs`: koneksi yang macet diambil alih, segmen dipecah ulang, lanjut setelah terputus [20] | Tidak langsung | Konsep "deteksi flow macet" berguna untuk statistik dan estimator: flow yang tidak menerima apa-apa sementara RTT naik adalah tanda congestion |
| Metode benchmark: server uji (`labserver`) dengan skenario gangguan (laju per koneksi, latensi 150 ms, satu koneksi merayap 128 KB/s, koneksi diputus, server membatasi koneksi), 7 kali per skenario, median + IQR, uji Mann-Whitney, CPU per fase [18] | **Testbed M4–M5** | Skenario kita dijadikan skrip yang bisa diulang (tc netem + unduhan/unggahan pengganggu + probe RTT), dijalankan 7 kali, dilaporkan median/IQR dengan uji signifikansi |
| Penjadwal antrean "unduh nanti/malam", lanjut setelah terputus | Saran ke pengguna, bukan fitur | Untuk file besar milik pengguna, arahkan ke download manager yang sudah ada (MDM Android bisa) lewat share intent. Jangan dibangun ulang |

## 4c. Strategi routing dari OmniRoute → "Mode Dua Jalur"

[OmniRoute](https://github.com/cheaper-inference/OmniRoute#routing-strategies) (MIT) adalah gateway LLM yang
memilih **target** (provider/akun) untuk setiap permintaan dengan 22 strategi, ditambah tiga lapis
ketahanan [21]. Padanannya di Network Priority bukan antrean, melainkan **memilih jalur untuk setiap
koneksi baru: Wi-Fi atau data seluler**. Rancangan ChatGPT memang meminta "jaringan keduanya".

**Secara teknis bisa tanpa root.** `ConnectivityManager.requestNetwork(TRANSPORT_CELLULAR + INTERNET)`
membuat data seluler tetap hidup saat Wi-Fi tersambung, lalu socket diikat ke `Network` itu sebelum
connect [22]. Engine membuka socket di Rust, jadi padanan native-nya `android_setsocknetwork(handle, fd)`
dari NDK (API 23), dengan handle dari `Network.getNetworkHandle()` di Kotlin *(dari dokumentasi NDK, belum
dicoba)*. Hanya koneksi **baru** yang bisa dipindah. Koneksi TCP yang sedang berjalan tetap di jalurnya,
karena alamat sumbernya ikut jalur.

**Strategi yang cocok:**

| OmniRoute | Padanan di Network Priority | Nilai |
|---|---|---|
| Circuit breaker per provider (buka setelah N gagal, *half-open probe* setelah 30–60 dtk) | **Per jalur:** Wi-Fi tersambung tapi internetnya mati (voucher RT/RW net habis, backhaul putus) terdeteksi dari SYN yang timeout dan UDP tanpa balasan. Koneksi baru dipindah ke seluler, lalu satu probe sesekali menentukan kapan kembali | **Tertinggi.** Validasi bawaan Android lambat dan hanya mengecek satu URL |
| `priority` / `fill-first` | Jalur pilihan per tier: Latar = Wi-Fi saja (hemat kuota), Utama = Wi-Fi dengan cadangan seluler | Sederhana dan mudah dijelaskan ke pengguna |
| `p2c` (ambil dua kandidat, pilih berdasarkan sukses + latensi) dan `lkgp` (pakai jalur terakhir yang berhasil) | Untuk koneksi baru tier Utama: pilih jalur dengan RTT/loss terbaik dari estimator, dan tetap di jalur itu selama masih sehat | Komunikasi otomatis lewat jalur yang lebih responsif |
| Eksplorasi 5% (`auto/smart`) | Sebagian kecil koneksi sengaja dilewatkan jalur lain, supaya estimator pasif punya data untuk kedua jalur | Tanpa ini, jalur yang tidak dipakai tidak pernah terukur |
| `cost-optimized`, `quota-weighted`, `headroom` | **Kuota data.** Wi-Fi dianggap gratis dan seluler mahal. Batas harian kuota untuk tier Biasa/Latar di seluler, diisi pengguna dan dihitung dari counter kita sendiri | Cocok dengan paket prabayar Indonesia. Kuota operator tidak bisa dibaca otomatis |
| `expiry-first` / `reset-window` | Jam "kuota malam" yang diisi pengguna: batas tier Latar dilonggarkan pada jam itu | Niche, opsional |
| Cooldown per koneksi dengan backoff eksponensial | Per tujuan: server yang terus menolak tidak dicoba ulang lewat jalur cadangan berkali-kali | Mencegah pemborosan kuota seluler |

**Tidak cocok:** `fusion`/`chaos` (kirim paralel ke banyak target). Padanannya adalah menduplikasi paket di
dua jalur. Untuk TCP tidak mungkin tanpa MPTCP di server. Untuk UDP, server akan melihat dua alamat sumber
dan banyak protokol akan bingung. Cache/context/pipeline/jev juga tidak relevan.

**Biaya dan risiko:** menjaga radio seluler tetap hidup saat ada Wi-Fi memakan baterai dan kuota. Jadi
mode ini **opt-in**, seluler hanya untuk tier Utama dan sebagai cadangan, dan `requestNetwork` dilepas saat
tidak diperlukan. Sebagian ROM mungkin menolak dua jaringan aktif sekaligus. Ini perlu dites di HyperOS.
Seberapa sering pengguna punya Wi-Fi dan data sekaligus juga perlu dicek di M2.5.

## 5. Sumber

1. Indonesia 3G shutdown dan cakupan 4G: [developingtelecoms](https://developingtelecoms.com/telecom-technology/data-centres-networks/12632-indonesia-pushes-operators-to-begin-shutting-down-3g-services.html.md), [detik](https://inet.detik.com/telecommunication/d-6178630/sinyal-3g-xl-dan-indosat-dimatikan-selamanya-di-jabodetabek), [Opensignal 2025](https://insights.opensignal.com/2025/06/indonesia-path-to-network-excellence/dt), [GSMA](https://www.gsma.com/newsroom/all-documents/indonesia-must-accelerate-targeted-digital-investment-to-move-into-apacs-leading-tier-of-digital-nations-says-gsma)
2. [GSMA/Ookla: mudik dan pengalaman seluler](https://www.gsma.com/get-involved/gsma-membership/gsma_resources/urban-exodus-during-mudik-triggered-shifts-in-indonesias-mobile-experience/), [SAMENA/Ookla 1H 2025](https://www.samenacouncil.org/samena_daily_news?news=106987)
3. [Opensignal: Starlink di Indonesia setahun kemudian](https://insights.opensignal.com/2025/10/08/starlink-in-indonesia-one-year-on/id)
4. Receive window di seluler (DRWA, ACK di arah unggah): [NCSU TR-2012-6](https://techrep.csc.ncsu.edu/2012/TR-2012-6.pdf), [NUS ICNP'13 TCP-RRE](https://www.comp.nus.edu.sg/~bleong/publications/icnp13-tcprre.pdf), [NUS ICNP'12 RSFC](https://www.comp.nus.edu.sg/~bleong/publications/icnp12-rsfc.pdf)
5. Bandwidth WhatsApp: [scienceabc](https://www.scienceabc.com/innovation/how-can-whatsapp-work-even-with-poor-internet-service.html), [onesdr](https://www.onesdr.com/how-much-data-does-whatsapp-use-with-calculator/), [muycomputer](https://www.muycomputer.com/2015/03/12/whatsapp-voice-call-2g/)
6. SQM/CAKE: [OpenWrt forum](https://forum.openwrt.org/t/sqm-only-reduces-bufferbloat-in-one-direction-wrt3200acm/33041/15), [OpenWrt SQM details](https://openwrt.org/_export/xhtml/docs/guide-user/network/traffic-shaping/sqm-details), [Netgate](https://forum.netgate.com/post/1034660), [Toke Høiland-Jørgensen](https://lore.kernel.org/all/87mu83nuu2.fsf@toke.dk/)
7. `SO_RCVBUF` dan autotuning: [Cloudflare blog](https://blog.cloudflare.com/when-the-window-is-not-fully-open-your-tcp-stack-is-doing-more-than-you-think/), [tcp(7)](https://man7.org/linux/man-pages/man7/tcp.7.html)
8. [Ericsson Mobility Report Nov 2025: video traffic](https://www.ericsson.com/4ac95f/assets/local/reports-papers/mobility-report/documents/2025/emr-november-2025-mobile-traffic-trends-article.pdf)
9. [Cellstream: QUIC adoption 2025](https://www.cellstream.com/2025/02/14/an-update-on-quic-adoption-and-traffic-levels/)
10. [Tor onionmasq MR: UDP uid lookup dan CONFIG_INET_UDP_DIAG](https://gitlab.torproject.org/tpo/core/onionmasq/-/merge_requests/82)
11. ECH: [Android developers](https://developer.android.com/privacy-and-security/encrypted-client-hello), [CDT](https://cdt.org/insights/encrypted-client-hello-closing-the-sni-metadata-gap/), [Zscaler](https://www.zscaler.com/de/blogs/product-insights/encrypted-client-hello-ech-here-stay)
12. [TechBone: blokir Wi-Fi/data seluler per aplikasi di Xiaomi](https://www.techbone.net/xiaomi/smartphone/prevent-certain-apps-using-wifi-mobile-data)
13. [Android Data Saver](https://developer.android.com/training/basics/network-ops/data-saver)
14. [ShizuWall (F-Droid)](https://f-droid.org/packages/com.arslan.shizuwall/), [GitHub](https://github.com/AhmetCanArslan/ShizuWall)
15. [Android Central forum: game booster](https://forums.androidcentral.com/threads/game-boosters-effective.788113)
16. [AdGuard: background work](https://adguard.com/kb/adguard-for-android/solving-problems/background-work/), [Proton VPN: Android killing VPN](https://protonvpn.com/support/android-killing-proton-vpn)
17. [Google Play: kebijakan VpnService](https://support.google.com/googleplay/android-developer/answer/12564964?hl=en)
18. [MDM: benchmark run5 REPORT.md](https://github.com/anefzaoui/misterdownloadmanager/blob/HEAD/docs/bench/run5/REPORT.md) dan README "The benchmark in detail"
19. [MDM: crates/engine/src/limiter.rs](https://github.com/anefzaoui/misterdownloadmanager/blob/HEAD/crates/engine/src/limiter.rs)
20. [MDM: crates/engine/src/planner.rs](https://github.com/anefzaoui/misterdownloadmanager/blob/HEAD/crates/engine/src/planner.rs)
21. [OmniRoute: routing strategies dan resilience](https://github.com/cheaper-inference/OmniRoute#routing-strategies)
22. [mojoauth: memaksa permintaan lewat seluler (requestNetwork + bindSocket)](https://mojoauth.com/blog/forcing-requests-over-cellular-android-transport-cellular-ios), [Android VpnService](https://developer.android.com/reference/android/net/VpnService)
