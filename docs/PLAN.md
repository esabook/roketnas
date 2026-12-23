# Roketnas: rencana pemecahan crate dan MVP

Status: M0–M4 selesai, M5 dan M6 sebagian, rilis pertama v0.1.0 (2026-12-21). Dibuat 2026-12-20, direvisi setelah [RISET.md](RISET.md) pada hari yang sama.
Rujukan: [rancangan-chatgpt.md](rancangan-chatgpt.md) (spesifikasi mentah) dan engine Rust clumsy-droid
(`rust/clumsy-core` di branch `rust-engine`).

## 0. Ringkasan

Roketnas adalah VPN lokal di Android yang mengatur giliran trafik per aplikasi agar komunikasi
(WhatsApp, dsb.) tetap jalan di jaringan pedalaman yang lambat: LTE dengan sinyal lemah atau sel padat, dan
Wi-Fi bersama yang padat. 3G sudah dimatikan di Indonesia sejak 2022–2023. Aplikasi ini tidak membuat
bandwidth baru.
Yang dilakukannya: **menahan trafik berat sedikit di bawah kapasitas link**, sehingga antrean pindah dari
BTS/modem (yang tidak bisa kita atur) ke scheduler kita (yang bisa kita atur).

Yang bisa dimenangkan adalah **kemacetan yang dibuat HP sendiri**: unduhan, update, dan backup di HP kita
yang menunda WhatsApp kita sendiri. Kepadatan dari pengguna lain di sel yang sama tidak bisa diatasi.
Pembedanya dari fitur bawaan HP (blokir per aplikasi sudah gratis) dan dari game booster (placebo) adalah
**pembatasan laju berdasarkan kapasitas terukur** dan **bukti yang terlihat di layar**. Lihat RISET.md §1–2.

Dasar teknisnya diambil dari engine Rust clumsy-droid, yang sudah punya bagian tersulit: TUN, terminasi
TCP/UDP/ping, flow control dua arah, satu thread tanpa lock, dan CPU 41–44 ms/MB di HP. Bagian inti itu
dipisah jadi crate bersama. Roketnas menambahkan identitas aplikasi, kebijakan, estimator dan
scheduler di atasnya.

## 1. Pemecahan crate

### 1.1 Kondisi sekarang (`clumsy-droid`, branch `rust-engine`)

Satu crate `clumsy-core` (cdylib + UniFFI 0.33, GPL-3.0-only):

| Modul | Isi | Milik siapa setelah dipecah |
|---|---|---|
| `packet.rs` | parsing IPv4/IPv6/TCP/UDP | tunnel-core |
| `net.rs` | `Stack`: terminasi TCP/UDP/ping, socket upstream, flow control | tunnel-core |
| `hosts.rs` | alamat → nama host dari DNS dan TLS SNI | tunnel-core |
| `engine.rs` (loop) | `poll(2)` atas TUN + eventfd + socket, kanal kontrol, `Network` | tunnel-core (dibuat generik) |
| `engine.rs` (facade) | `Engine`, `Snapshot`, `Counts`, `SocketProtector` UniFFI | clumsy-core |
| `pipeline.rs` | fungsi clumsy (lag, drop, throttle, bandwidth, …) sebagai state machine | clumsy-core |
| `filter.rs`, `config.rs`, `random.rs` | bahasa filter, konfigurasi, RNG | clumsy-core |

### 1.2 Sesudah dipecah

```
clumsy-droid/rust/                  (workspace Cargo)
├── tunnel-core/    lib biasa, tanpa UniFFI, tanpa logika clumsy
│     packet, net::Stack, hosts, Loop<S: Stage, H: FlowHooks>
└── clumsy-core/    cdylib + UniFFI: facade Engine, Pipeline sebagai Stage, filter, config

Roketnas/rust/
└── np-core/        cdylib + UniFFI: facade NpEngine, policy, uid, estimator, scheduler
                    depends on tunnel-core (git tag; [patch] ke path lokal saat dev)
```

Alasan tunnel-core tinggal di repo clumsy-droid dulu: kodenya lahir dan dites di sana (termasuk
pengukuran di HP). Kalau API-nya sudah stabil setelah MVP, crate ini bisa dipindah ke repo sendiri.

### 1.3 Dua titik sambung di tunnel-core

Pemisahan ini berhasil kalau clumsy-droid dan Roketnas bisa dibangun di atas loop yang sama
**tanpa clumsy-droid berubah perilaku**. Cukup dua trait:

**a. `Stage`: per paket, per arah.** Bentuknya persis antarmuka `Pipeline` sekarang, jadi untuk clumsy
cukup dibungkus:

```rust
pub trait Stage: Send + 'static {
    fn submit(&mut self, now: u64, dir: Direction, pkt: Vec<u8>, meta: &PacketMeta);
    fn poll(&mut self, now: u64, dir: Direction, sink: &mut dyn FnMut(Vec<u8>));
    fn next_deadline(&self) -> Option<u64>;
}
```

`PacketMeta` berisi info yang sudah dihitung loop: protokol, port, `FlowId`, host (kalau diketahui), dan
uid (kalau diketahui). Clumsy memakai dua `Pipeline` di sini. Roketnas memakai antrean DRR untuk
UDP dan uplink.

**b. `FlowHooks`: per koneksi, di dalam `Stack`.** Implementasi default tidak melakukan apa-apa, jadi
clumsy tetap seperti sekarang.

```rust
pub trait FlowHooks: Send + 'static {
    /// SYN atau datagram UDP pertama. Dipanggil sebelum socket upstream dibuka.
    fn on_open(&mut self, flow: &FlowInfo) -> Verdict { Verdict::Allow }
    /// Berapa byte boleh dibaca dari socket upstream flow ini sekarang (arah unduh).
    fn read_budget(&mut self, flow: FlowId, now: u64) -> usize { usize::MAX }
    /// Byte yang benar-benar lewat, untuk statistik dan estimator.
    fn on_bytes(&mut self, flow: FlowId, dir: Direction, n: usize, now: u64) {}
    fn on_close(&mut self, flow: FlowId) {}
}
pub enum Verdict { Allow, Reject /* RST / ICMP unreachable */, Drop }
```

`read_budget` adalah kunci prioritas arah unduh. `Tcp::wants_read()` di `net.rs` sudah mengatur kapan
socket upstream dibaca (berdasarkan window aplikasi). Budget ini cukup ditambahkan sebagai satu syarat
lagi. Kalau kita tidak membaca, kernel berhenti memberi ACK window, server melambat dengan sendirinya,
dan antrean di BTS tidak penuh. Tanpa root, inilah satu-satunya cara yang benar-benar memprioritaskan
arah unduh.

### 1.4 Langkah pemecahan (di clumsy-droid, branch `rust-engine`)

1. Ubah `rust/` jadi workspace. Pindahkan `packet`, `net`, `hosts` ke `tunnel-core` apa adanya.
2. Pisahkan `engine.rs` jadi `Loop<S, H>` (tunnel-core) dan facade UniFFI (clumsy-core). `Network`
   tetap ada untuk reflector di tes.
3. Tambahkan `Stage` + `FlowHooks` dengan implementasi default. Clumsy memakai `PipelinePair: Stage`.
4. Gradle clumsy-droid tetap membangun satu `.so` (`clumsy-core`). tunnel-core ikut di-link statis.
5. Beri tag `tunnel-core-v0.1.0`.

**Syarat selesai (M0):** `cargo test --workspace` hijau, clumsy-droid di HP tetap 41–44 ms CPU/MB, ukuran
`.so` kurang lebih sama, dan alur unduh setengah tertutup (`fetch … half`) lolos.

### 1.5 Lisensi

`clumsy-core` berlisensi GPL-3.0-only, jadi tunnel-core ikut GPL-3.0. Kalau Roketnas
didistribusikan dengan tunnel-core, aplikasinya harus GPL-3.0 juga. Lisensi lain hanya mungkin kalau
seluruh kode tunnel (termasuk asal-usul `ConnectionHandler.kt` yang di-port ke `net.rs`) milik sendiri
dan boleh dilisensikan ulang. **Diputuskan (2026-12-20): GPL-3.0-only.**

## 2. Arsitektur np-core

```
Kotlin (Compose UI, VpnService, PackageManager, NetworkCallback)
   │  UniFFI: config (kebijakan, prioritas, profil), snapshot/stats, UidResolver, SocketProtector
   ▼
np-core
   ├── policy     uid → ALLOW/BLOCK, tier (bobot DRR), kebijakan untuk uid tak dikenal
   ├── uid        cache FlowKey → uid, lewat UidResolver (Kotlin: getConnectionOwnerUid)
   ├── estimator  laju aktual, RTT upstream (TCP_INFO), status idle/active/congested, confidence
   ├── scheduler  token bucket total + DRR antar-prioritas → read_budget (TCP unduh), Stage (UDP, uplink)
   └── classify   (setelah MVP) chat/API/media/bulk/game dari ukuran, pola, host
   ▼
tunnel-core::Loop  (TUN, Stack, hosts)
```

Keputusan desain:

- **Semua aplikasi lewat VPN** (kecuali Roketnas sendiri). `addDisallowedApplication` tidak dipakai
  untuk BLOCK, karena aplikasi yang dikecualikan justru langsung ke internet.
- **Identitas aplikasi:** `ConnectivityManager.getConnectionOwnerUid(proto, local, remote)` (API 29+,
  hanya untuk VpnService yang aktif). Dipanggil sekali per flow baru, lalu disimpan per flow. Di HP uji
  biayanya 2–2,5 ms (binder + JNA), jadi sejak M2 dipanggil di thread resolver `np-uid`, bukan di engine
  thread. M2 tidak menahan flow; M3 perlu menahan SYN sampai uid diketahui. Stack memang sudah menunggu
  connect upstream sebelum mengirim SYN-ACK, jadi pola ini cocok.
- **BLOCK = Reject** (RST untuk TCP, ICMP unreachable untuk UDP), bukan diam-diam dibuang, supaya aplikasi
  cepat menyerah dan tidak terus mencoba ulang lewat jaringan yang sudah sempit.
- **Selalu lolos:** DNS ke resolver VPN, uid sistem penting (0, 1000), Roketnas sendiri. Uid tak
  dikenal (−1) default ALLOW (fail-open). Strict penuh menjadi opsi.
- **Target laju = kapasitas terukur × 0,85–0,9**, adaptif: naik perlahan saat RTT stabil, turun cepat saat
  RTT naik. Kalau laju di atas kapasitas, antrean kembali ke BTS dan prioritas tidak berarti apa-apa.
- **Arah unggah dibatasi dulu.** Cara ini paling andal, dan antrean unggah yang penuh juga menahan ACK
  unduhan. Caranya: laju tulis ke socket upstream dan `SO_SNDBUF` kecil.
- **Arah unduh = `SO_RCVBUF` kecil + `read_budget`.** Membaca lebih lambat saja tidak cukup, karena kernel
  memperbesar buffer terima otomatis sampai berukuran MB. `SO_RCVBUF` mematikan autotuning dan membatasi
  window yang diumumkan ke server. Ukurannya ≈ BDP dari laju jatah × RTT, diatur ulang saat jatah berubah.
- **Batas per aplikasi, bukan per koneksi**, supaya unduhan banyak koneksi (Play Store, Chrome) tetap terkendali.
  Bentuknya satu token bucket per aplikasi, dipakai bersama semua flow-nya: limit bisa diubah saat berjalan,
  burst ≤ 1 dtk, token boleh negatif. Polanya dari `limiter.rs` MDM (RISET.md §4b), dibuat ulang untuk loop satu thread.
- **Tiga tier untuk pengguna: Utama / Biasa / Latar.** Di dalamnya tetap DRR berbobot, tapi P1–P6 tidak
  ditampilkan. Preset untuk aplikasi umum. Aplikasi yang tidak di depan layar turun ke Latar, dan aplikasi
  yang sedang dibuka naik satu tier (`UsageStatsManager`, izin Usage Access).
- **Game/realtime (UDP kecil, tier Utama) tidak diantre**, hanya dihitung dalam budget.
- **UDP/QUIC berprioritas rendah:** antrean dengan batas delay, lalu buang paket. QUIC akan melambat sendiri.
- **Tombol darurat:** notifikasi dengan aksi "Matikan filter". Kalau engine crash, VPN ditutup sehingga
  internet normal kembali.

## 3. MVP: tahapan dan syarat selesai

Setiap tahap bisa diuji sendiri. Tes Rust memakai jam virtual (pola `pipeline.rs`), tanpa sleep.

| Tahap | Hasil | Syarat selesai |
|---|---|---|
| **M0** | Pemecahan crate di clumsy-droid (bagian 1.4). **2026-12-20: selesai** (clumsy-droid `rust-engine` f199259, belum di-push): 47 tes lulus, binding Kotlin identik, CPU loop di host sama (1,7–1,9 ms/MB), `.so` arm64 +7,8 KB. HP: 39,8–43,4 ms CPU/MB (sebelumnya 41–44), body 200 MB utuh per hash. Tag `tunnel-core-v0.1.0`. **M0 selesai** | Lihat 1.4 |
| **M1** | Kerangka aplikasi: Compose + VpnService + np-core *pass-through* (tanpa kebijakan); daftar aplikasi terpasang; notifikasi darurat; Gradle cargo-ndk + UniFFI meniru clumsy-droid. **2026-12-20: selesai kecuali 3 aplikasi** (589805f). HP (Android 16, Wi-Fi): 29–37 ms CPU/MB pada 5,7–8 MB/s, body 200 MB utuh; clumsy-droid di jaringan yang sama saat itu 56–58 ms/MB pada ~4 MB/s. Chrome, Facebook, WhatsApp jalan. Wi-Fi mati → hidup pulih tanpa restart. Pindah Wi-Fi → 4G dan 4G → Wi-Fi: ping tiap detik 40/40 tanpa hilang, reset koneksi terpicu sekali tiap perpindahan, TCP baru dan WhatsApp langsung jalan, 200 MB sesudahnya utuh. **Belum:** PUBG, MLBB, TikTok (tidak terpasang di HP uji) | Semua aplikasi uji (WA, FB, PUBG, MLBB, TikTok, Chrome) jalan normal lewat VPN; pindah Wi-Fi ↔ seluler tidak memutus; CPU ≤ 60 ms/MB |
| **M2** | `UidResolver` + statistik byte per aplikasi (pengganti `TrafficStats` yang dibatasi). **2026-12-20: selesai.** HP (Android 16, Wi-Fi), Firefox + WhatsApp + Facebook + PUBG + latar: 435/437 flow dikenali (99,5%); 2 yang gagal UDP tanpa byte. `CONFIG_INET_UDP_DIAG=y` di HP uji, DNS sistem dikenali sebagai uid 1051. Biaya resolve: binder saja p50 0,65 ms, p90 1,6 ms, maks 4 ms; ditambah callback JNA rata-rata 2–2,5 ms, maks 20 ms. Di atas 1 ms, jadi resolve dipindah ke thread `np-uid`: flow jalan langsung, byte sebelum jawaban ditampung lalu diberikan ke aplikasinya. CPU HP 33–42 ms/MB pada 6,2–7,7 MB/s, host 1,6 ms/MB (sama dengan M1). **Untuk M3:** BLOCK perlu menahan SYN sampai uid diketahui, jadi tunnel-core butuh verdict tertunda (mis. `Verdict::Hold` + keputusan menyusul) | ≥ 95% flow dari aplikasi uji teridentifikasi; biaya resolve terukur dan dicatat; `CONFIG_INET_UDP_DIAG` di HP uji dicek (tanpa itu, uid UDP gagal) |
| **M2.5** | **Validasi lapangan.** Build M2 + log RTT upstream (`TCP_INFO`) dipasang di 3–5 HP pengguna di daerah sasaran selama ≥ 3 hari. Yang dicatat: kapan RTT melonjak, bersamaan dengan aplikasi apa, di depan atau di latar. **2026-12-20: build pencatat selesai, belum dipasang di HP pengguna** (keputusan terbuka no. 5). tunnel-core 0.2.0 memberi hooks socket upstream (`on_connected`; fd terbuka sampai `on_close` selesai). np-core (`field.rs`) mengambil `TCP_INFO` per flow TCP paling sering 1×/dtk, hanya kalau flow itu baru menulis (srtt unduhan murni basi). Per detik: byte, 3 aplikasi teratas, RTT p50/maks + aplikasi korbannya, min_rtt. Kotlin (`field/FieldLog.kt`) menambah aplikasi di depan (UsageStats, izin Akses Penggunaan), jaringan, seluler siaga saat Wi-Fi (keputusan no. 6), sinyal, layar; CSV harian di `files/lapangan/`, tombol "Bagikan catatan". Analisis: `tools/lapangan.py`. Uji HP (Wi-Fi): unduhan 200 MB latar (uid shell, 7,4 MB/s) + Chrome di depan → RTT p50 Chrome 12–28 ms naik ke 150–320 ms (maks 2 dtk), satu episode 47 dtk, 29× baseline, ditandai buatan HP sendiri | Ada bukti kemacetan yang dibuat HP sendiri cukup sering terjadi (misalnya RTT > 2× baseline saat ada aplikasi Latar aktif, beberapa kali sehari). **Kalau tidak, berhenti dan tinjau ulang sebelum M3–M5** |
| **M3** | ALLOW/BLOCK + mode strict + pengecualian sistem/DNS. **2026-12-20: selesai.** tunnel-core 0.3.1: `Verdict::Hold` (SYN/datagram ditahan tanpa socket) dan `FlowHooks::take_verdicts` (keputusan menyusul, juga me-reset flow yang terbuka); UDP yang ditolak mendapat ICMP port unreachable. np-core `policy.rs`: flow ditahan hanya kalau kebijakan aktif; thread `np-uid` membangunkan loop. Selalu lolos: port 53, uid 0/1000/1051. Kotlin: sakelar Blokir per aplikasi, Mode ketat, `PolicyReceiver` (adb, dijaga izin DUMP; juga START/STOP/STATUS), skill `.claude/skills/roketnas`. HP: TCP diblokir ditolak (fetch: ECONNREFUSED, seluruh perintah 126 ms), UDP ECONNREFUSED 9 ms, blokir di tengah unduhan → ECONNRESET ±150 ms setelah perintah, Chrome diblokir 80 flow 0 byte, buka blokir langsung jalan tanpa restart VPN; throughput dengan kebijakan aktif sama (5,4–5,8 vs 4,8–5,7 MB/s). **Catatan:** Chrome yang diblokir menampilkan halaman kosong dan terus mencoba, bukan halaman error. Ping (ICMP) tidak ikut kebijakan (tidak ada uid untuk ICMP) | Aplikasi BLOCK gagal cepat (< 1 dtk), tidak ada kebocoran (cek per uid di statistik), DNS tetap jalan, perubahan berlaku tanpa restart VPN |
| *Catatan M5* | Uji ping di Wi-Fi saat unduhan 9 MB/s: tanpa VPN rata-rata 36 ms (maks 75), dengan VPN 45 ms (maks 145). Tunnel menambah antrean kecil, kemungkinan dari `READ_BUDGET` 256 KB per putaran (≈ 28 ms pada 9 MB/s). `srtt` TCP di log lapangan lebih tinggi daripada ping karena ikut menghitung waktu server dan ACK tertunda | |
| **M4** | Estimator pasif: laju per arah (EWMA, jendela 1 dtk), RTT upstream dari `getsockopt(TCP_INFO)` (`tcpi_rtt`, `tcpi_min_rtt`), status idle/active/congested, confidence | Di testbed 256 kbit: estimasi kapasitas dalam ±15% setelah 10 dtk trafik; idle terdeteksi; tidak ada speed test aktif **Selesai 2026-12-20.** `np-core/estimator.rs`: antrean = RTT − RTT terendah (unggah: `tcpi_rtt`; unduh: `tcpi_rcv_rtt` − RTT jabat tangan, karena unduhan mengisi antrean sejak awal); kapasitas = median laju detik padat dan sibuk dalam jendela 30 dtk (tanpa detik padat: hanya batas bawah, keyakinan 0); unggah dihitung dari `tcpi_bytes_acked` yang dibaca sekali per detik untuk semua flow yang mengunggah (dibaca per tulis, detik saat buffer kirim penuh jadi kosong). Detik digerakkan `take_verdicts`, jadi detik tanpa trafik tetap dihitung; reset saat ganti jaringan. HP, Wi-Fi + `tools/shape.sh` (netem 100 ms, antrean 1000 paket): unduh 256 kbit → 243 kbit sejak dtk 6, yakin 87% di dtk 10, 100% di dtk 12 (laju nyata ±245); unggah 128 kbit → 125 kbit, yakin 100% di dtk 15; idle ±4 dtk setelah trafik berhenti. CPU host 2,2–2,4 ms/MB (M3 2,1–2,3 di mesin dan hari yang sama). **Batas:** unduh dan unggah bersamaan di link yang sama-sama penuh: ACK unduhan antre di belakang unggahan, unduh jatuh ke 20–130 kbit dan estimasi tetap batas bawah (yakin 0), unggah sempat 325 kbit karena lonjakan. Itu justru kasus yang harus diatur M5 (prioritas ACK / batasi unggah latar). |
| **M5** | Scheduler: token bucket total dari estimator; arah unggah dulu (laju tulis + `SO_SNDBUF`), lalu arah unduh (`SO_RCVBUF` + `read_budget`); DRR per aplikasi dengan bobot tier; antrean UDP sebagai `Stage` dengan batas delay | Lihat bagian 4: komunikasi tetap responsif saat ada unduhan atau unggahan besar, termasuk unduhan banyak koneksi **2026-12-20: mekanisme jalan, uji lengkap belum.** tunnel-core 0.4.0: `write_budget` (unggah ditahan di buffer tunnel, jendela ke aplikasi menutup) dan `read_budget` untuk UDP (di atas anggaran dibuang). np-core: tier Utama/Biasa/Latar di kebijakan (sistem dan DNS selalu Utama); `scheduler.rs` per arah: target dari antrean (sebelum potongan pertama dari estimator, sesudahnya dari `probe.rs`), potong ×0,85 (×0,5 kalau antrean > 4× ambang), kembali ke 90% laju sebelum potongan setelah antrean kering, lalu naik 5%/dtk, +5 poin tiap detik antrean tetap kosong (maks 25%/dtk); tak ada potongan baru selama antrean menyusut, dan tidak sebelum antrean saat potongan lewat + 1 dtk (min 2,5 dtk); ambang = maks(100 ms, 3 paket pada target); ember token total + ember Latar (Latar dapat sisa yang tidak dipakai Biasa, dengan ruang 2× laju Biasa; 10% target bila Biasa sempat tertahan), Biasa boleh berutang satu ember dari ember total (kalau tidak, Biasa yang meminta tepat setelah Latar menghabiskan ember dianggap tertahan dan Latar terpotong ke 10% berulang kali: link menganggur); Utama tidak pernah ditahan tapi dihitung. Penyimpangan dari rencana: ember per tier, belum DRR per aplikasi. Pelajaran: (1) `tcpi_rcv_rtt` flow yang ditahan mengukur laju baca kita, bukan link: perlu probe ICMP (2×/dtk, socket di luar tunnel, ke server dengan byte bulk terbanyak per detik; RTT dari cap waktu kernel `SIOCGSTAMP`; dasar = min dengan RTT jabat tangan; sampel terkecil per detik, karena di 256 kbit satu paket = 47 ms); (2) server aplikasi lain bisa di jalur lain (di testbed: tidak lewat netem); (3) `SO_RCVBUF` kecil untuk unduhan yang ditahan (bagian target per flow bulk aktif × (RTT jabat tangan + 100 ms), min 4 KB), `SO_SNDBUF` 64 KB lalu bagian laju per flow × (RTT + 100 ms) untuk Biasa/Latar: buffer kirim kernel yang membesar sampai MB terus mengisi antrean apa pun anggaran tulisnya; (4) jendela yang diumumkan di SYN tidak bisa ditarik: tunnel-core `v0.5.0` `FlowHooks::before_connect` memasang buffer kecil sebelum `connect()` selama arah itu sedang dibatasi; (5) `TCP_INFO` kernel lama (< 4.6 tanpa `min_rtt`, < 4.1 tanpa `bytes_acked`) dibaca sebagian: min RTT dari `tcpi_rtt` terkecil, byte ter-ACK = ditulis − `SIOCOUTQ`. HP, Wi-Fi + `tools/shape.sh` 256/128 kbit 100 ms, shell = Latar, ping ke laptop: unduh: tanpa VPN median 7,9 dtk (maks 14 dtk), dengan M5 302 ms (idle 332, p90 550, maks 1,7 dtk di detik awal sebelum potongan pertama), laju 186–227 kbit (≥ 80%); unggah: sebelum batas `SO_SNDBUF` median 14 dtk, sesudahnya 374 ms (idle 386, p90 643), laju 100–112 kbit dari 128. Emulator (`tools/emu-bts.sh up 256`: namespace "BTS" di emulator ber-root, HTB + bfifo 5 dtk, RTT dasar ±1 ms; `-netspeed` tidak berlaku di emulator 37 dan slirp memutus TCP sehingga pembatasan di host tak terlihat), ping ke 10.0.2.2, uji dari uid shell, 5 vs 5 ulangan, Mann-Whitney p ≤ 0,03: unduh 2.118 → 98 ms median (p90 1,2 dtk), laju 224 kbit (88%); unggah 4.243 → 221 ms (p90 2,4 dtk), 125 kbit (98%); 4 koneksi 2.116 → 210 ms (p90 3,2 dtk), 207 kbit (81%; sebelum perbaikan ember 134 kbit = 52%). p90 tinggi = ledakan awal sebelum target ada (tiap ulangan START ulang engine: kasus terburuk; selama VPN menyala target diingat per jaringan). Ledakan awal (2026-12-20): unduhan Latar yang mulai sebelum ada target mendapat `SO_RCVBUF` 16 KB (dibagi flow bulk) pada baca pertama setelah aplikasinya dikenal, digandakan tiap detik antrean < 2/5 ambang sampai 512 KB lalu dilepas; Biasa mendapat buffer kernel begitu aplikasinya dikenali (halaman web tidak melambat). `tools/bench.py` (A/B emulator, cek jalur BTS tiap ulangan). Satu unduhan Latar, dengan Roketnas, lama (5×) → baru (3×): 256 kbit p90 1.633 → 153 ms, maks 2.227 → 189 ms, laju 205 → 247 kbit (96%); EDGE p90 1.845 → 215 ms, laju 102 → 194 kbit (97%); median 41 → 96 ms (median lama rendah karena link sering menganggur). Matriks lama (tanpa → dengan, median/p90): 4 koneksi 256 4.224 → 750/3.647 ms, EDGE unggah 3.939 → 2.552 ms (buruk), 3G unduh 540 → 76/537, 3G unggah 1.412 → 60/639, 3G 4 koneksi 2.164 → 107/1.419, LTE-lemah unduh 135 → 48, unggah 540 → 34, 4 koneksi 537 → 88/310. Review independen: `SO_RCVBUF` di `before_connect` (sejak `v0.5.0`) mengunci skala jendela ke 0 dan clamp jendela seumur flow (dibuktikan di host: wscale 7 → 0), dan `SO_RCVBUF` apa pun mematikan autotuning: kini hanya `SO_SNDBUF` sebelum connect, `SO_RCVBUF` hanya untuk flow yang aplikasinya dikenal (Latar tanpa target, atau non-Utama dengan target). **Ukur ulang 2026-12-21** (build dengan perbaikan itu, "dengan" 3×, median/p90, laju): 256 unduh 99/759 ms 244 kbit (ledakan awal **mundur** dari p90 153: `SO_RCVBUF` 16 KB kini dipasang di baca pertama, setelah jendela awal terkirim), 4 koneksi 190/3.083 ms 197 kbit; EDGE unduh 105/1.043 ms 191 kbit, 4 koneksi 838/4.263 ms 140 kbit; 3G unduh 20/127 ms 945 kbit, 4 koneksi 70/544 ms 930 kbit; LTE-lemah unduh 61/85 ms 3,9 Mbit, 4 koneksi 57/154 ms 3,9 Mbit. Unggah tanpa pacing: 256 400/2.576 ms 130 kbit, EDGE 2.511/4.374 ms 92 kbit, 3G 73/777 ms 381 kbit, LTE-lemah 30/237 ms 970 kbit. **Tier sebelum `connect()` (2026-12-21):** selama ada aplikasi Latar, flow TCP menunggu uid-nya (`Verdict::Hold`, ±2,5 ms di HP) sehingga `before_connect` tahu tiernya. Flow Latar: pacing unggah dipasang sejak paket pertama, dan kecuali kapasitas unduh sudah pasti ≥ 2 Mbit/s, `SO_RCVBUF` kecil (ramp 16 KB, atau bagian target) dipasang sebelum `connect()`: jendela SYN kecil, skala jendela 0 (maks. 64 KB per RTT, cukup untuk Latar di link lambat); window clamp dinaikkan bersama buffer (`TCP_WINDOW_CLAMP`). Biasa/Utama tidak tersentuh. Antrean unggah sebelum potongan pertama juga dari RTT socket unggah sendiri (srtt − minrtt), karena median estimator tertinggal jauh (sampel basi flow lain): emulator EDGE, socket 2,6 dtk vs estimator 266 ms. Emulator (3×, dengan, p90): 256 unduh 759 → 457 ms (246 kbit), unggah 2.043 → 1.297 ms (129 kbit), 4 koneksi 3.083 → 1.096 ms (254 kbit); EDGE unduh 1.043 → 447 ms (190 kbit), unggah 2.949 → 2.296 ms (102 kbit; 1 dari 3 ulangan 1,0 dtk). Pace dengan target kini juga ≤ laju ter-ACK × 1,1 (tapi ≥ target × 0,9): target yang melampaui link (EDGE: 109 kbit di 100, pace 136) tidak lagi mendorong ¼ lebih ke antrean. Emulator unggah p90: EDGE 2.296 → 1.412 ms (maks 3,1 → 1,9 dtk, 99 kbit), 256 1.297 → 863 ms (128 kbit), 3G 179 → 142 ms (324 kbit). Ramp yang turun ke laju terukur dicoba dan tidak membantu (EDGE p90 2,55 dtk), dibuang. Lalu (2026-12-21): lane unggah menghitung byte ter-ACK sebagai bulk (byte yang ditulis berhenti saat buffer kirim penuh, jadi potongan tidak terjadi), antrean socket unggah dipakai walau probe tidak punya angka, dan pace turun ke laju lolos × 0,85 selama antrean unggah tidak tenang. Emulator unggah p90: EDGE 1.412 → 571 ms (median 769 → 249, 99 kbit), 256 863 → 338 ms (128 kbit), 3G 142 → 146 ms (318 kbit); unduh tidak berubah (EDGE 449, 256 462). Lalu (2026-12-21, sore): (1) Linux tidak mem-pace 10 segmen data pertama (`tcp_update_skb_after_send`: `data_segs_out >= 10`), jadi jendela awal 14,6 KB keluar sekaligus walau `SO_MAX_PACING_RATE` 8 KB/dtk terpasang (`ss`: 10 segmen dalam 140 ms = antrean 1,2 dtk di EDGE): flow yang di-pace kini mendapat `write_budget` sebesar pace × waktu sejak `connect()` (+2 segmen) sampai 10 segmen pertama lewat; (2) ramp unggah: naik ×1,5 hanya selama laju lolos ≥ 92% ramp; laju 50–92% ramp **dan** antrean socket unggah ≥ 40 ms = link yang menahan: ramp turun ke laju lolos × 0,95 (× 0,85 bila antrean tidak tenang) dan sejak itu naik ×1,2. Tanpa syarat antrean, 3G unggah tertahan di 49% laju (buffer kirim kecil juga membuat laju di bawah ramp). Emulator unggah (3×, p90/maks, laju): EDGE 571 → 421/648 ms 97 kbit (ukur ulang sebelum perubahan hari itu 773/1.288), 3G 146 → 132/339 ms 313 kbit, 256 338 → 278/451 ms 113 kbit (laju turun dari 128). Varian yang dicoba (EDGE, 256, 3G p90 + laju): ×1,25 tanpa syarat antrean: EDGE 553, 256 486; ambang 85%: EDGE 734; naik ×1,1 setelah ditahan: 256 79% laju; ×1,2 tanpa syarat antrean: 3G 49% laju. **Pacing unggah (2026-12-21):** `SO_MAX_PACING_RATE` (TCP mem-pace sendiri sejak Linux 4.13; konstanta 47, tidak ada di crate libc untuk Android). Dengan target: flow Biasa/Latar di-pace pada target × 1,25 (tepat di target: anggaran tulis tak pernah habis, penjadwal tak pernah "menahan", target tak pernah naik: 256 macet di 74%). Sebelum target: satu ramp per jaringan untuk semua unggahan Latar, mulai 8 KB/dtk, ×1,5 tiap detik antrean tenang **dan** laju ≥ 4/5 ramp (ramp per flow rapuh: flow lain memegang statusnya; ×2 tanpa syarat laju melampaui EDGE sebelum antrean terlihat), dilepas di 1 MB/dtk. Hasil (3×): EDGE 926/2.949 ms 102 kbit (dari 2.511/4.374), 256 366/2.043 ms 128 kbit, 3G 2/179 ms 313 kbit (82%; tanpa pacing 381). Sisa EDGE/256 (jejak per 0,5 dtk): (1) tulisan pertama terjadi sebelum aplikasinya dikenal (flow = Biasa, tanpa pace): jendela awal 14,6 KB = antrean 0,85 dtk dalam 0,5 dtk pertama; (2) potongan pertama terlambat (probe melihat 1 dtk di detik ±6, potongan di detik ±10 pada 2,9 dtk). Testbed: "1,5× profil" ternyata salah ukur `bench.py` (byte BTS dibaca setelah beban dihentikan: antrean 5 dtk dan buffer kirim ikut terhitung); kini dibaca saat ping selesai, unggah terbaca 1,0×. `bench.py` juga mematikan VPN setelah tiap ulangan (Roketnas tetap mengirim sampai 1 MB yang sudah diterima tunnel, keputusan no. 7: lebih dari 1 mnt di EDGE) lalu menunggu BTS sepi. netd bisa mengosongkan tabel 1077. **QUIC/UDP (2026-12-21):** tunnel-core `v0.6.0`: datagram dari aplikasi juga meminta `write_budget` (di atas jatah dibuang, `on_dropped` dengan arah), jadi unggah UDP Biasa/Latar ikut ember token seperti unduhnya. QUIC (UDP 443) aplikasi Latar ditolak dengan ICMP unreachable (`Rules::quic_to_tcp`, pengaturan "Mengalah lewat TCP", bawaan nyala, adb `QUIC`) sehingga aplikasinya langsung memakai TCP yang bisa ditahan dengan jendela dan pacing; dihitung `quic_to_tcp`, bukan "diblokir". Flow UDP 443 menunggu uid-nya selama ada aplikasi Latar. Aplikasi di layar (naik ke Biasa) tetap memakai QUIC. Emulator: `nc -u` dari shell Latar ke :443 langsung "Connection refused", port lain lewat, sakelar mati = lewat. Chrome 83 di emulator tidak memakai QUIC sama sekali: uji dengan Chrome/YouTube/TikTok baru di HP belum. **Skala jendela (2026-12-22):** HP Wi-Fi, unduhan Latar di tunnel yang baru menyala (kapasitas belum terukur = dianggap lambat) tertahan ±32 Mbit/s: `SO_RCVBUF` kecil sebelum `connect()` mengunci skala jendela 0. Kini `TCP_WINDOW_CLAMP` 4 MB dipasang sebelum buffer itu (skala dipilih dari min(clamp, rmem_max) saat SYN; kernel menurunkan clamp ke buffer setelah jabat tangan, `set_rcvbuf` menaikkan keduanya). Emulator: wscale terima 6, 19 MB/dtk; p90 256 464 ms, EDGE A/B 3+3 bergantian HEAD ±590 vs baru ±593 ms. Tanpa buffer kecil saat kapasitas belum terukur (dicoba lebih dulu): 256 p90 767 ms, dibuang. **2026-12-23, batas palsu:** HP di Wi-Fi: target 9,5 Mbit unduh/173 kbit unggah dengan antrean ping 0–2 ms, YouTube di layar (Biasa) ditahan. Batas pertama kini tidak dipasang bila ping membantah antreannya atau laju < ¼ puncak terakhir (kecuali 3 dtk berturut-turut); target ≥ 2× laju saat dipotong tanpa antrean naik 2×/dtk dan dilepas di 4×; target yang 5 menit tidak menahan dilepas. Simulasi 95 kbit → 20 Mbit: 28 → ≤ 10 dtk. A/B bergantian (lama → baru, median/p90 ms): 256 unduh 70/141 → 76/140 (n 5), unggah 95/304 → 100/324 (4), EDGE unduh 103/180 → 60/176 (4), 3G 4 koneksi 40/289 → 73/314 (4). Ping hilang tidak lagi dihitung antrean 3 dtk bila ping sesudahnya dijawab; A/B 256 (n 4): unduh 80/299 → 62/159, unggah 99/304 → 101/298. HP: YouTube ±1 menit tanpa batas, pemakaian lama belum. **Belum:** matriks lengkap build baru (4 koneksi, unggah, profil lain), unggah EDGE, 4 koneksi median ≤ idle + 150 ms, profil edge/3g/lte-lemah, WhatsApp < 2 dtk (manual), TikTok + PUBG, QUIC sungguhan di HP (aplikasi yang tidak mundur ke TCP?), antrean UDP dengan batas delay (masih policer), CPU per MB di HP. |
| **M6** | UI yang usable: satu tombol "Mode Komunikasi", tiga tier + preset, naik/turun tier otomatis berdasarkan aplikasi di depan layar, meter "ping saat sibuk" (sebelum/sesudah: angka uji di Bantuan), onboarding baterai HyperOS/MIUI; jenis jaringan dari `NetworkCallback` | Pengguna baru bisa mengaktifkan mode tanpa mengatur apa pun; ganti tier berlaku < 1 dtk; pindah jaringan memicu reset estimator; VPN yang dimatikan sistem terdeteksi dan panduannya muncul lagi. **Sebagian** (2026-12-20, diuji di emulator API 30): kartu "Mode Komunikasi" paling atas (satu tombol; nyala pertama menerapkan saran tier sekali, `AppSettings.takeFirstStart`; saat aktif meringkas tier, keadaan jaringan, dan batas unduh dalam kalimat biasa; statistik pindah ke kartu "Rincian" yang terlipat, pengaturan ke kartu "Pengaturan"); chip tier per aplikasi + "Terapkan saran tier" (`TierSuggestions.kt`: komunikasi/game Utama, unduhan/cadangan Latar, tidak menimpa pilihan pengguna); berlaku ke engine seketika. "Jeda saat panggilan telepon" (bawaan mati; `CallWatcher.kt`: `PhoneStateListener` < Android 12, `TelephonyCallback` + `READ_PHONE_STATE` ≥ 12; VPN ditutup selama berdering/tersambung, layanan tetap hidup; diuji dengan `adb emu gsm call`). Watchdog (`Watchdog.kt`: niat pengguna `wantOn` disimpan, alarm ±15 mnt + boot + pembaruan; menyala lagi bila dibunuh, notifikasi bila Android 12+ melarang; diuji dengan `kill -9`). Tetap menyala: pengecualian baterai, VPN selalu aktif, panduan per merek (`BatteryGuide.kt`, halaman merek dicoba lalu Info aplikasi). Halaman Bantuan dan batasan (`Help.kt`). adb: `CALLPAUSE`, `WATCHDOG`, STATUS `want_on`/`watchdog`/`battery_exempt`/`pause_on_call`/`call_watch`/`paused_for_call`. Tier otomatis (`vpn/OnScreen.kt`, `Policy.lifted`): aplikasi di layar naik satu tier (Latar→Biasa, Biasa→Utama; diblokir tetap diblokir), hanya di kebijakan yang dikirim ke engine, pilihan tersimpan tidak berubah; dibaca dari usage events tiap putaran bridge (500 ms), Home dan layar mati = tidak ada; turun 2 dtk setelah ditinggal; bawaan nyala, butuh Akses Penggunaan (`AppSettings.liftOnScreen`, baris di Pengaturan, kalimat di kartu Mode Komunikasi). Emulator: naik ±0,1 dtk setelah aktivitas tampil (maks. satu putaran), flow terbuka ikut pindah tier (`hooks.rs` menilai ulang saat generasi kebijakan berganti); baca event ±1,2 ms (±0,2% satu core saat layar nyala), dilewati saat layar mati. HP (Xiaomi Android 16, 2026-12-20): Chrome/WhatsApp Biasa→Utama, YouTube Latar→Biasa 0,04–0,38 dtk setelah aktivitas tampil; Home dan layar mati turun 1,6–1,8 dtk kemudian; baca event ±0,7 ms (±0,13% satu core); izin Akses Penggunaan tidak dicabut HyperOS saat `adb install -r`. Belum diuji dengan trafik nyata di link lambat. TikTok/YouTube masuk saran Latar hanya bila tier otomatis bekerja (`TierSuggestions.video`). adb `LIFT`, STATUS `lift_on_screen`/`usage_access`/`lifted`/`lifted_to`. Aplikasi di luar layar **tidak** diturunkan ke Latar (RISET §4 Efektif no. 4): WhatsApp di latar tetap menerima pesan di Utama; tunggu data lapangan. Meter "ping saat sibuk" (`vpn/BusyPing.kt`; np-core `Prober::ping_ms` = median RTT probe per detik, probe hilang = dasar + 3 dtk; Snapshot `busy_ping_ms`): median semenit terakhir di samping ping saat sepi (dasar probe), di kartu Mode Komunikasi; STATUS `busy_ping_ms`/`meter_busy_ms`/`meter_idle_ms`. HP, `tools/shape.sh` 256/128 kbit 100 ms, `fetch` uid shell Latar: dengan Roketnas 220–330 ms (sepi ±250 ms); **tanpa VPN** 0,4 → 1,3 dtk (3 dtk) → 2,3 (9) → 3,9 (14) → 6,5 (21) → 10,2 (32) → 15,8 (49) → 24,2 (74) → tidak dijawab. Uji A/B di HP ("Uji 20 detik": 10 dtk dengan, 10 dtk tanpa lewat saklar engine) dicoba lalu **dibuang** (2026-12-20): dari unduhan yang sedang ditahan, 10 dtk tanpa batas hanya memberi 302 vs 282 ms, karena TCP harus naik dulu dan antrean menumpuk ±0,3 dtk/dtk; fase yang cukup panjang terlalu lama dan merusak internet pengguna. Angka tanpa Roketnas di Bantuan. Onboarding "Agar Roketnas tetap menyala" (`KeepAlive.kt`, kartu di bawah Mode Komunikasi): muncul setelah nyala pertama sampai Selesai/Nanti, dan lagi tiap kali sistem membunuh Roketnas. Langkah `BatteryGuide` bertipe (mulai otomatis/baterai/Recents/lain): Mulai otomatis Xiaomi dibaca (appop 10008 lewat `checkOpNoThrow` tersembunyi), pengecualian baterai Android dibaca kecuali di Xiaomi (HyperOS: "Tanpa batasan" tidak menyalakan `isIgnoringBatteryOptimizations`; permintaan pengecualian dibelokkan ke halaman penghemat baterai MIUI), sisanya dicentang. Deteksi pembunuhan: penanda + detak tiap menit selama tunnel hidup, dihapus saat berhenti bersih; proses baru (aplikasi dibuka, watchdog, service dimulai ulang sistem) yang menemukan penanda = dibunuh, kecuali reboot atau pembaruan setelah detak terakhir; notifikasi maks. sekali sehari; membuka aplikasi juga menyalakan lagi. HP (HyperOS): `am force-stop` → dibuka → tercatat, VPN menyala lagi, kartu muncul (juga setelah Selesai); STOP pengguna dan `install -r` tidak tercatat. STATUS `kills`/`killed_at`/`kill_unseen`/`keepalive_shown`/`autostart`. Aplikasi yang sedang ditahan: np-core `AppCounters::held_at` (flow Biasa/Latar meminta budget saat arahnya dibatasi), `AppTraffic::held` = dalam 2 dtk terakhir; Kotlin menghitung laju per aplikasi dari selisih byte (`NpTunnel.rates`) dan hanya menampilkan yang ≥ 1 kbit/s (`heldNow`; tanpa itu aplikasi yang hanya menerima keep-alive ikut terdaftar dengan 0 kbit/s): baris "Ditahan sekarang: …" di kartu Mode Komunikasi dan label "ditahan" di daftar aplikasi; STATUS `held`. HP 256 kbit, unduhan Latar: "Shell (242 kbit/s)" mengikuti batas unduh; di Wi-Fi LAN 38 Mbit kosong (tidak ada batas). UI ulang (2026-12-21, diuji di HP terang/gelap): layar utama = tombol ENGINE START STOP (`Engine.kt`, getar) di dalam gauge ping saat sibuk 270° (0–10s+, skala log, jarum, tanda ping saat sepi), profil di celah bawah gauge; Pengaturan bergaya iOS 26 (`ui/Ios.kt`); Profil (`Profiles.kt`, `ProfilesUi.kt`: Default dari saran tier, profil pengguna maks. 7, "Custom" bila prioritas beda dari profil, simpan dari toolbar halaman Profil); lembar `IosSheet` melayang 16 dp tanpa pegangan, dialog `IosAlert`, toast `TopToast`; tingkat Latar tampil "Mengalah"; notifikasi custom (`Notice.kt`). Gauge berlatar dengan garis skala dan angka; Hemat data: "Anggap jaringan berkuota" (`setMetered`), status dan tautan Penghemat Data (aplikasi tidak bisa menyalakannya); ubin Quick Settings (`QuickTile.kt`), diuji di HP. **Belum:** uji pembunuhan sungguhan oleh HyperOS (layar mati lama, pembersih memori), uji di HP (Android 12+, merek-merek), halaman merek yang benar-benar terbuka. |

**M7 (setelah MVP, opt-in): Mode Dua Jalur** (RISET.md §4c, strategi gaya OmniRoute). Kotlin menjaga data seluler tetap
hidup (`requestNetwork`) dan memberi `net_handle` tiap jalur ke np-core. `SocketProtector` diperluas jadi
`protect(fd, path)`, yang di Rust memanggil `android_setsocknetwork`. `FlowHooks::on_open` mengembalikan
`Allow { path }`. Urutan pengerjaan: (a) circuit breaker per jalur, untuk Wi-Fi tanpa internet → seluler,
dengan half-open probe; (b) jalur pilihan per tier; (c) p2c + lkgp + eksplorasi 5% untuk tier Utama;
(d) anggaran kuota seluler. Syarat selesai: saat voucher Wi-Fi habis, koneksi WA baru jalan lewat seluler
dalam < 5 dtk dan kembali ke Wi-Fi setelah pulih; tanpa mode ini aktif, radio seluler tidak ditahan hidup.

**Setelah MVP:** pembelajaran profil per jaringan/lokasi, uji IPv6 di jaringan sungguhan, profil manual
(Komunikasi / Gaming / Hemat), dan **mode Lite lewat Shizuku** (blokir aplikasi Latar dengan chain-3 tanpa slot
VPN, untuk pengguna yang sudah memakai VPN lain). Klasifikasi isi dalam satu aplikasi (chat vs media)
**dihapus**: ECH menyembunyikan SNI dan per aplikasi sudah cukup. Penggantinya cukup heuristik flow kecil
interaktif vs flow besar.

Tidak dikerjakan: membaca isi HTTPS, mengklaim bisa memperkuat sinyal, root/`tc`.

## 4. Testbed dan cara mengukur

**Catatan:** clumsy-droid tidak bisa dipakai sebagai hotspot untuk menguji. VPN Android tidak
memproses trafik klien tethering, dan satu HP hanya bisa punya satu VPN aktif. Gunakan laptop Linux
sebagai router Wi-Fi:

```sh
# hotspot di wlan0, internet lewat eth0 (atau USB tethering)
nmcli dev wifi hotspot ifname wlan0 ssid np-test password <pw>

# Unduh (internet → HP) keluar dari wlan0 ke HP: dibentuk di egress wlan0.
sudo tc qdisc replace dev wlan0 root netem rate 256kbit delay 300ms 50ms loss 2% limit 1000
# Unggah (HP → internet) dibentuk lewat ifb pada ingress wlan0:
sudo modprobe ifb && sudo ip link set ifb0 up
sudo tc qdisc replace dev wlan0 handle ffff: ingress
sudo tc filter replace dev wlan0 parent ffff: matchall action mirred egress redirect dev ifb0
sudo tc qdisc replace dev ifb0 root netem rate 128kbit delay 300ms 50ms loss 2% limit 1000
```

`limit 1000` sengaja besar. BTS sungguhan juga punya antrean panjang (bufferbloat), dan masalah itulah
yang mau dikalahkan. Profil uji "LTE lemah/padat" dan "Wi-Fi bersama padat": 64–512 kbit, 150–600 ms,
loss 0–10%. Uji juga skenario **unggahan** (backup foto) dan **unduhan banyak koneksi** (update Play Store).

**Skenario utama (syarat M5):**
1. Tanpa Roketnas: `adb shell ping` jalan terus, lalu mulai unduhan besar di Chrome. Catat RTT
   ping. Diperkirakan naik beberapa detik.
2. Dengan Roketnas: uid shell (2000) diberi tier Utama dan Chrome tier Latar. Ulangi.
3. **Lulus kalau** RTT ping saat ada unduhan ≤ RTT idle + 150 ms, unduhan sendirian tetap memakai ≥ 80%
   kapasitas, dan pesan WhatsApp terkirim < 2 dtk saat Chrome mengunduh. Yang terakhir diuji manual,
   dengan stopwatch, 10 kali.
4. Ulangi untuk TikTok (video) + PUBG (game). Lulus kalau ping game tidak naik lebih dari 100 ms.

**Metode statistik** (diambil dari benchmark MDM): setiap skenario dijadikan skrip yang bisa diulang
(netem + pengganggu + probe RTT), dijalankan 7 kali, dilaporkan median dan IQR, lalu dibandingkan
dengan/tanpa Roketnas memakai uji Mann-Whitney. Satu kali uji manual tidak cukup.

**CPU:** metode yang sama dengan clumsy-droid (`rust/clumsy-core/README.md`): CPU per MB untuk unduhan LAN
200 MB, `/proc` per tid. Batas: ≤ 60 ms/MB (engine clumsy sekarang 41–44 ms/MB, ditambah lookup kebijakan
dan scheduler).

## 5. Risiko

| Risiko | Mitigasi |
|---|---|
| `getConnectionOwnerUid` lambat atau sering gagal di HyperOS/vendor lain | Ukur di M2; resolver thread; fallback kebijakan uid tak dikenal |
| HyperOS/MIUI mematikan service latar | Foreground service, panduan pengecualian baterai, tes layar mati 30 menit |
| Estimator salah membaca kapasitas (link LTE lemah berubah cepat) | Probe naik perlahan (seperti BBR: naikkan target 5%/dtk saat tidak congested), reset saat pindah jaringan |
| QUIC/UDP (YouTube, TikTok, Chrome) tidak bisa ditahan dengan backpressure | Antrean + buang paket di `Stage`. QUIC punya kontrol kongesti sendiri dan akan melambat |
| Satu VPN per HP: bentrok dengan WARP/VPN kantor | Beri tahu di onboarding; tidak bisa diakali |
| Pengguna menganggap internet "jadi lebih cepat" | Copy UI jujur: "mengatur giliran", tampilkan kapasitas terukur |
| Masalah yang dikejar ternyata jarang terjadi di lapangan | Gerbang M2.5 sebelum membangun scheduler |
| Kebijakan Google Play untuk VpnService | Deklarasi sebagai "network-related tool", pengungkapan yang menonjol, video; rilis juga di GitHub/F-Droid |
| uid UDP gagal (`CONFIG_INET_UDP_DIAG` tidak aktif) | Pinjam uid dari flow TCP ke host yang sama; kelas "UDP tak dikenal" |

## 6. Keputusan yang masih terbuka

1. ~~Lisensi~~: GPL-3.0-only (diputuskan 2026-12-20).
2. ~~Nama~~: **Roketnas**, paket `dev.roketnas` (diputuskan 2026-12-20; sebelumnya `dev.networkpriority`). Belum dicek bentrok di Play Store atau merek.
3. `minSdk` 29 (wajib untuk `getConnectionOwnerUid`); dipakai sejak M1.
4. ~~tunnel-core pindah ke repo sendiri~~: pindah 2026-12-21 ke https://github.com/esabook/tunnel-core (riwayat ikut, `git subtree split`), mandiri sejak `v0.6.0`. clumsy-droid masih memakai salinannya sendiri.
5. Siapa 3–5 pengguna lapangan untuk M2.5, dan di daerah mana?
6. M7 (dua jalur): seberapa sering pengguna punya Wi-Fi dan data sekaligus? Ukur di M2.5 sebelum memutuskan.
7. Opsi **"Paksa buang lalu-lintas aplikasi yang ditutup paksa"** (M6, pengaturan, **bawaan mati**).
   Bawaan mengikuti janji TCP: setelah aplikasi menutup koneksi dengan FIN, data unggahan yang masih
   ditahan di tunnel (maks. 1 MB per koneksi) tetap dikirim sampai habis, memakai jatah tier-nya.
   Kalau opsi menyala, data itu dibuang dan koneksi ke server di-RST saat pemiliknya ditutup paksa.
   Hanya berlaku untuk Biasa/Latar. Unduhan tidak perlu opsi ini: aplikasi yang mati membalas RST dan
   flow langsung dibuang. Soal deteksi: Android tidak memberi daftar proses aplikasi lain, dan kernel
   mengirim FIN yang sama untuk tutup biasa dan force-stop. Calon sinyal: (a) semua flow satu uid
   tertutup dalam ±100 ms (pola kill); (b) siaran `ACTION_PACKAGE_RESTARTED` (force-stop dari
   Pengaturan); (c) `UsageStatsManager` (butuh izin khusus, hindari). Ukur dulu (a) dan (b) di HP.
8. `minSdk` di bawah 29 (HP murah di pedalaman sering Android lama)? Sudah siap: `procnet.rs` mengenali
   aplikasi lewat `/proc/net` (Android < 10, diuji di host dan di emulator sebagai shell; ±1–2 ms per
   pencarian), `TCP_INFO` kernel lama. Sisa bila diturunkan: `setMetered` (API 29), `getSignalStrength`
   dan `unsafeCheckOpNoThrow` di `FieldLog.kt`, lalu uji di HP Android 9 atau lebih tua. Usul: 24
   (Android 7, ada VPN selalu aktif); 22 seperti NetGuard butuh lebih banyak jalur lama.

## 7. Ide (belum dijadwalkan)

### 7.1 QoS yang bisa disetel (seperti MikroTik), dengan profil bawaan

Usul pemilik (2026-12-21): power user bisa memilih algoritma dan parameter sendiri, lalu membagikan
setelannya. Bawaan tetap aturan/profil bawaan. Kendala utama: antrean yang penuh ada di BTS, bukan di HP.
Roketnas hanya bisa mengatur laju baca dan tulis per socket: anggaran baca/tulis, `SO_RCVBUF` (jendela),
`SO_SNDBUF`, `SO_MAX_PACING_RATE`, dan antrean UDP di tunnel. Unggahan bisa diatur tepat (kita
pengirimnya). Unduhan hanya tidak langsung (jendela TCP); ledakan awal sebelum jendela mengecil tidak
bisa dicegah. Jadi tiap konsep MikroTik/Linux dinilai dari tuas yang benar-benar ada:

| Konsep | Cocok? | Bentuk di Roketnas |
|---|---|---|
| **HTB** (kelas rate/ceil bertingkat) | Ya | Sudah ada dalam bentuk ember total + ember per tier. Yang bisa dibuka: rate/ceil per tier atau per aplikasi, batas total manual per arah (seperti `max-limit`), menggantikan atau membatasi target adaptif. |
| **PCQ** (bagi rata per pengguna/aliran dalam satu kelas) | Ya | DRR per aplikasi (masih "belum" di M5): satu kelas dibagi rata per uid atau per flow. Pilihan `classifier`: per aplikasi / per koneksi / per server. |
| **FIFO** (pfifo/bfifo) | Sebatas "tanpa penjadwal" | Buffer per flow sudah FIFO. Sebagai pilihan artinya mematikan pengaturan, berguna untuk uji A/B saja. |
| **fq_codel** | Hanya untuk UDP | CoDel membuang paket menurut lama antre, jadi butuh antrean yang kita pegang. Untuk TCP kita memegang byte di socket, bukan paket, sehingga membuang tidak berarti apa-apa. Untuk UDP (QUIC, game, panggilan) tunnel memang memegang antrean: antrean per flow + buang menurut lama antre cocok, dan menutup celah "unggah UDP tidak dibatasi". |
| **CAKE** | Sebagai gaya, bukan modul | Bagian terbaiknya sudah kita tiru: pembentuk sedikit di bawah laju link (target adaptif, mirip `autorate`), tin prioritas (= tier), adil per host (= PCQ di atas). ACK filtering tidak bisa: ACK unduhan dibuat kernel di socket hulu, bukan oleh kita. |
| **mangle** (klasifikasi + tanda) | Sebagian | Aturan cocokkan → kelas: aplikasi (uid), protokol, port, server/IP, mungkin nama domain dari DNS/SNI. Menandai DSCP tidak berguna (BTS mengabaikannya). |
| **Shaping per arah** | Ya, beda presisi | Unggah: pacing kernel + anggaran tulis (tepat). Unduh: jendela + anggaran baca (kasar, ledakan awal). Parameter dibuka per arah, dengan catatan presisi itu di UI. |

Bentuk yang diusulkan:
- **Profil** = JSON kecil berversi: algoritma per arah (adaptif / batas tetap / tanpa), parameter penjadwal
  (ambang antrean, potongan, laju naik, bagian Latar, ruang Biasa, buffer/pace awal), kelas HTB, pembagi
  PCQ, aturan mangle. Ekspor/impor sebagai teks, berkas, atau QR, dengan nama dan catatan pembuat.
- **Bawaan**: profil bawaan per jenis jaringan (EDGE, 3G, LTE lemah, Wi-Fi), dipilih otomatis. Profil
  buatan pengguna ditandai jelas, dan ada tombol "kembali ke bawaan".
- **Batas aman**: tiap parameter punya rentang. Profil yang ditolak validasi tidak dipasang. Kalau ping
  saat sibuk memburuk jauh dibanding bawaan (meter M6), tawarkan kembali ke bawaan.
- **Batas tetap** paling bernilai untuk power user: laju link yang sudah dikenal dipasang sejak awal, jadi
  tidak ada fase belajar (ledakan awal sebelum target, yang masih jadi kelemahan utama).
- Aturan bebas tanpa batas ala queue tree **tidak** disarankan: memberi kesan kendali atas antrean BTS
  yang tidak kita punya, dan satu salah setel membuat link menganggur atau ping tetap detikan.

Waktunya: setelah M5 tuntas (DRR per aplikasi dan antrean UDP adalah prasyarat PCQ dan fq_codel-UDP).
