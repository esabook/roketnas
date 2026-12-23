# Roketnas

Aplikasi Android yang mengatur giliran trafik per aplikasi lewat VPN lokal, untuk jaringan pedalaman yang
lambat. Nama aplikasi dan repo **Roketnas** (`/work/DEV/Repos/Roketnas`), paket `dev.roketnas`,
GPL-3.0-only, minSdk 29. Nama kerja lama "Network Priority" hanya tersisa di nama crate `np-core` dan di
`docs/rancangan-chatgpt.md` (rujukan mentah, tidak diubah).

Pemilik repo menulis dalam bahasa Indonesia: jawab dalam bahasa Indonesia. Teks UI juga bahasa Indonesia.

## Dokumen

- `docs/PLAN.md`: arsitektur, keputusan, tahapan M0–M7 dengan syarat selesai dan status. **Baca dulu.**
- `docs/RISET.md`: riset pros/cons, pesaing, sumber.
- `tools/README.md`: cara uji di HP (CPU per MB, layar tetap menyala, izin lewat adb).

## Status (2026-12-20)

- M0 selesai: `tunnel-core` dipisah dari engine Rust clumsy-droid (`/work/DEV/Repos/clumsy-droid`, branch
  `rust-engine`, tag lokal `tunnel-core-v0.1.0`).
- M1 selesai kecuali MLBB dan TikTok (tidak terpasang di HP uji): HP 29–37 ms CPU/MB, Chrome, Facebook,
  WhatsApp, PUBG (ping 20 ms) jalan, Wi-Fi ↔ 4G tanpa ping hilang.
- M2 selesai: 99,5% flow dikenali di HP, resolve 2–2,5 ms (binder + JNA) sehingga dijalankan di thread
  `np-uid`; CPU HP 33–42 ms/MB. Rincian di baris M2 PLAN §3.
- M2.5: build pencatat lapangan selesai (tunnel-core `tunnel-core-v0.2.0`: `FlowHooks::on_connected`;
  np-core `field.rs`; Kotlin `field/FieldLog.kt`; analisis `tools/lapangan.py`). Belum dipasang di HP
  pengguna (keputusan terbuka no. 5).
- M3 selesai (tunnel-core `tunnel-core-v0.3.1`: `Verdict::Hold`, `take_verdicts`, ICMP unreachable untuk
  UDP; np-core `policy.rs`; Kotlin `Policy.kt`, `PolicyReceiver.kt`). Rincian di baris M3 PLAN §3.
- Kendali lewat adb (juga build rilis, dijaga izin DUMP): skill `.claude/skills/roketnas`
  (START/STOP/STATUS/BLOCK/UNBLOCK/STRICT).
- M4 selesai: `np-core/estimator.rs` (status diam/aktif/padat, kapasitas + keyakinan per arah, antrean),
  tampil di UI, STATUS adb, log `NpTunnel`, dan kolom CSV lapangan. Testbed: `sudo tools/shape.sh wlo1
  <ip-hp> 256kbit 128kbit 100ms` (pengguna menjalankan, butuh sudo), `off` untuk mencabut. Rincian PLAN §3.
- M5 sebagian (tunnel-core `tunnel-core-v0.5.0`: `before_connect`; np-core `scheduler.rs`, `probe.rs`,
  tier di `policy.rs`; adb `TIER`): HP 256/128 kbit: ping saat unduh/unggah Latar 8–14 dtk → ±300–370 ms;
  emulator (5 vs 5, p ≤ 0,03): unduh 2,1 dtk → 98 ms (88% laju), unggah 4,2 dtk → 221 ms (98%), 4 koneksi
  2,1 dtk → 210 ms (81%). Sisa (p90 ledakan awal, profil lain, QUIC) di baris M5 PLAN §3.
- Android lama siap tapi belum dipakai: `procnet.rs` (`/proc/net`, `NpEngine::set_proc_net` otomatis
  < Android 10), `TCP_INFO` kernel < 4.6. `minSdk` masih 29 (keputusan terbuka no. 8).
- M6 sebagian: kartu Mode Komunikasi (satu tombol, saran tier saat nyala pertama), chip tier, tier otomatis, jeda saat panggilan, watchdog, panduan baterai per merek, halaman
  Bantuan; adb `CALLPAUSE`, `WATCHDOG`. Diuji di emulator saja. Rincian baris M6 PLAN §3.
- M6 tier otomatis: aplikasi di layar naik satu tier (`vpn/OnScreen.kt`, `Policy.lifted`, adb `LIFT`),
  butuh Akses Penggunaan. Diuji di emulator.
- M6 meter "ping saat sibuk" (`vpn/BusyPing.kt`, Snapshot `busy_ping_ms`), diuji di HP 256 kbit. Uji A/B
  "tanpa Roketnas" di HP dibuang (antrean tanpa Roketnas menumpuk ±0,3 dtk/dtk, terlalu lama untuk uji);
  angkanya di Bantuan.
- M6 onboarding "Agar Roketnas tetap menyala" (`KeepAlive.kt`): langkah per merek bercentang, deteksi
  dibunuh sistem (kartu + notifikasi muncul lagi). Diuji di HP dengan `am force-stop`.
- M6 aplikasi yang sedang ditahan (np-core `AppTraffic::held`, Kotlin `NpTunnel.heldNow`, STATUS `held`),
  diuji di HP 256 kbit.
- M6 UI baru (2026-12-20): layar utama hanya tombol daya + indikator (ping saat sibuk, batas unduh, yang
  ditahan); kanan atas ≤ 2 slot peringatan dinamis (`Alerts.kt`: dimatikan sistem, mulai otomatis/tetap
  menyala, notifikasi, Akses Penggunaan, izin telepon; ketuk = lembar "Perlu tindakan") + tombol Pengaturan.
  Pengaturan bergaya iOS 26 (`Settings.kt`, komponen di `ui/Ios.kt`, glyph di `ui/Glyphs.kt`): grup inset,
  toggle iOS, segmen Utama|Biasa|Latar|Blokir per aplikasi. Diuji di HP (terang dan gelap).
- M5 ledakan awal: unduhan Latar sebelum ada target mulai dengan jendela 16 KB yang tumbuh selama antrean
  rendah. Emulator 256 kbit: p90 1,6 dtk → 153 ms. Uji A/B: `tools/bench.py` (rincian PLAN M5).
- M5/M6 (2026-12-21): matriks bench diukur ulang (angka di PLAN M5). Unggah di-pace kernel
  (`SO_MAX_PACING_RATE`: target × 1,25; sebelum target satu ramp Latar 8 KB/dtk × 1,5): EDGE unggah
  median 2,5 → 0,9 dtk. Label "ditahan" kini hanya bila anggaran flow habis. "1,5×" testbed = salah ukur
  `bench.py`, sudah diperbaiki. Ide QoS yang bisa disetel (HTB/PCQ/fq_codel...) di PLAN §7.1.
- M5 (2026-12-21, lanjutan): selama ada aplikasi Latar, flow TCP menunggu uid sebelum `connect()`; flow Latar
  dapat pacing dan `SO_RCVBUF` kecil sejak SYN. Emulator p90: 256 unduh 759 → 457 ms, unggah 2.043 → 1.297,
  4 koneksi 3.083 → 1.096; EDGE unduh 1.043 → 447, unggah 2.949 → 2.296 (rincian PLAN M5).
- M6 (2026-12-21): "Mode Komunikasi" → "Prioritas Komunikasi". Kalimat ringkasan di layar utama diganti kotak
  ikon bulat bertumpuk ala avatar Sheets (`PriorityCard.kt`, sebanyak yang muat, sisanya "+N"): atas = ikon Utama (aplikasi di layar yang naik ke Utama diberi panah), bawah = ikon
  Latar abu-abu, dipisah garis ombak beranimasi menurut keadaan jaringan (sepi/lancar/padat), angka di kiri,
  (i) = lembar penjelas; ketuk kotak = Tier aplikasi. Tier aplikasi: tombol urutkan (Nama / Terakhir terhubung /
  Data, centang kelompok pengguna/sistem; disimpan di prefs `tampilan`), dua slot (Utama di atas, Lainnya di
  bawah); tier = badge di ikon (Utama bintang, Biasa mata, Latar bulan, Blokir silang), ketuk baris = menu
  pilihan, ✎ di toolbar = semua baris menampilkan pilihan; grup bisa dilipat; urutan dibekukan saat halaman
  dibuka (urut ulang tiap 500 ms membuat scroll berat); data per aplikasi = total antar-jalan (`vpn/Usage.kt`).
  Teks UI tanpa kata "tier": halaman "Prioritas aplikasi", tiap tingkat selalu dengan ikon dan artinya
  (Utama "Selalu didahulukan", Biasa "Jalan seperti biasa", Latar "Mengalah saat jaringan sibuk", Blokir
  "Tidak bisa memakai internet"); yang ditahan tampil "Mengalah". "Terakhir terhubung" = `vpn/LastSeen.kt` (per uid, waktu dinding, disimpan antar-jalan). Diuji di HP.
- M5 (2026-12-21): pace unggah dengan target ≤ laju ter-ACK × 1,1 (≥ target × 0,9). Emulator unggah p90: EDGE
  2.296 → 1.412 ms, 256 1.297 → 863, 3G 179 → 142.
- M5 (2026-12-21, lanjutan): bulk unggah dari byte ter-ACK, antrean socket unggah tanpa probe, pace × 0,85 saat
  antrean unggah naik. Emulator unggah p90: EDGE 1.412 → 571 ms, 256 863 → 338, 3G 142 → 146.
- M6 (2026-12-21): notifikasi custom (`Notice.kt`, RemoteViews + DecoratedCustomViewStyle): ringkas = status, ping, 4 ikon bertumpuk (yang mengantri, kalau tidak ada yang Utama); dibuka = baris Didahulukan dan Mengantri; tombol Jeda/Lanjutkan dan Matikan; diperbarui tiap 2/5/10/30 dtk (halaman Pengaturan → Notifikasi: ping, ikon, interval) hanya bila isinya berubah; baris bawah = Mengantri, atau Latar bila tak ada yang ditahan. Opsi "Hitung yang aktif saja" untuk kotak layar utama. adb `PAUSE`/`RESUME`. Lint NewApi bersih untuk minSdk 29. Diuji di HP. Halaman Catatan, paragraf Pengaturan pindah ke (i), APK hanya arm (`-Pemu` untuk x86_64).
- M5 (2026-12-21, sore): jendela awal flow yang di-pace ditahan `write_budget` (Linux tidak mem-pace 10 segmen
  pertama); ramp unggah turun ke laju lolos bila link menahan (laju < 92% ramp dan antrean socket ≥ 40 ms).
  Emulator unggah p90: EDGE 571 → 421 ms, 3G 146 → 132, 256 338 → 278 (laju 256 128 → 113 kbit).
- M6 (2026-12-21, malam): Profil (`Profiles.kt`, `ProfilesUi.kt`): "Saran Roketnas" (dari `TierSuggestions`, tidak
  bisa diubah, bawaan) + profil pengguna, maks 7; beda dari profil = "diubah" (banding set aplikasi terpasang);
  simpan ke profil / profil baru / kembalikan. Semua lembar lewat `IosSheet`; blur bar bertahap 32 dp. Diuji di HP.
- M6 (2026-12-21, malam): tingkat "Latar" tampil "Mengalah" (kode tetap `Tier.LATAR`); kotak layar utama dan
  notifikasi menampilkan keadaan sekarang (Utama yang memakai internet / yang ditahan), opsi "Hitung yang aktif
  saja" dibuang; profil: dua tombol (Ubah|Hapus atau Atur ulang, mode ubah Batal|Simpan), ikon pensil-garis =
  diubah; `ui/TopToast.kt` (dari clumsy-droid).
- M6 profil (lanjutan): "Saran Roketnas" tampil "Default" (tanpa tombol); prioritas yang beda dari profil = "Custom"
  (baris sendiri di halaman Profil), disimpan lewat tombol simpan di toolbar halaman Profil saja (menu: ke profil
  asal / profil baru). Penjelasan tingkat jadi footer di bawah baris Profil (lembar "Arti tanda" dibuang).
- M6 layar utama (2026-12-21): tombol daya + ubin ping digabung jadi tombol ENGINE START STOP (`Engine.kt`, getar
  CONFIRM) dalam gauge ping saat sibuk 270° (0–10s+, skala log, jarum, tanda = ping saat sepi) yang mepet ke tombol;
  profil ("Custom ›") di celah bawah gauge, ketuk = halaman Profil (tanpa popup); ping sibuk/sepi sama besar,
  monospace; ikon merek tanpa latar. Teks Aktif/Mati dibuang (lampu: hijau nyala, oranye jeda, biru menyalakan).
- M6 lembar dan dialog (2026-12-21): `IosSheet` = kartu melayang 16 dp dari tepi (sudut 28 dp), tanpa pegangan;
  bilah judul + tombol ✕, atau Batal | judul | Simpan untuk lembar isian; paragraf lembar (i) 13 sp abu-abu, urut
  mengikuti barisnya. `IosAlert` (270 dp ala iOS) menggantikan AlertDialog Material. Profil baru dan Ubah profil satu
  lembar (`ProfileSheet`: Nama/Keterangan bercaption, fokus setelah lembar naik penuh). `IosPage` hanya memberi
  inset atas (dulu halaman turun setinggi keyboard). Diuji di HP (terang dan gelap).
- M6 gauge (2026-12-21): dial 256 dp dengan latar (tidak ada celah halaman antara pita dan tombol), garis skala panjang
  di 0/100/300 ms/1/3/10 dtk dan pendek di antaranya, angka di dalam skala; baris "0 / 10s+" dibuang. Diuji di HP (terang).
- M6 Hemat data (2026-12-21): "Anggap jaringan berkuota" (`AppSettings.forceMetered` → `setMetered(true)`, tunnel dibangun
  ulang saat diubah; HP Wi-Fi: VPN tanpa `NOT_METERED`); baris Penghemat Data (status dari `restrictBackgroundStatus`,
  buka `android.settings.DATA_SAVER_SETTINGS`, "Kecualikan Roketnas" bila ikut dibatasi). Penghemat Data tidak bisa
  dinyalakan aplikasi (butuh `MANAGE_NETWORK_POLICY`; adb: `cmd netpolicy set restrict-background`). Ubin Quick Settings
  (`QuickTile.kt`, toggle; Android 13+ tombol tambah di Tampilan). HyperOS: ketuk ubin memberi izin FGS 15 dtk
  (`tile onclick`); ubin bulat tanpa subjudul; `cmd statusbar click-tile` hanya jalan saat panel terbuka.
- Uji UI dan regresi (2026-12-21): `tools/uitest.py` (uji alur UI + StrictMode + kebocoran Activity, macrobenchmark
  modul `:benchmark`, baseline di `tools/`: `ui-baseline.json` HP, `ui-baseline-emu.json` emulator). Rincian `tools/README.md`. StrictMode hanya di build debug (`Checks.kt`).
- M6 (2026-12-21, malam): peringatan di layar utama = satu lonceng berbintik, satu grup dengan Pengaturan (warna bintik = peringatan terpenting; dulu
  ikon per peringatan, tombol daya terkesan sakelar). Menu ringkas (`IosMenuItem`: ikon di kiri, radio/kotak centang di
  kanan, `MenuChoice.Radio|Check`); Prioritas aplikasi: "Kelompokkan menurut prioritas" (Utama/Biasa/Mengalah/Blokir, prefs
  `kelompok_prioritas`) di samping pisahkan aplikasi sistem. Diuji di HP.
- Ikon (2026-12-21): dari coretan pemilik (`tools/icon/launcher.svg`, `statusbar.svg`); `tools/icon/build.py` menulis
  `ic_launcher_fg/bg/mono.xml` dan `ic_stat.xml` (gradasi, kilau dan rim light badan, kulit nanas, jendela kaca, bayangan;
  latar langit malam). Ubah ikon: edit `build.py`, jalankan, jangan sunting XML-nya. Diuji di HP.
- Lembar tanpa window sendiri (2026-12-21): `IosSheet` digambar `SheetLayers` di window activity (ModalBottomSheet membuat
  window tiap buka, frame pertamanya ±53 ms); `adjustResize` agar lembar isian duduk di atas keyboard. Blur bilah halaman
  hanya strip di bawah bilah; ikon aplikasi di-upload ke GPU saat dimuat. HP: lembar (i) frame telat P99 31,7 → 7,2 ms,
  daftar aplikasi 5,9 → 3,5 ms.
- Perenderan ulang (2026-12-21, malam): layar utama tidak lagi recompose tiap snapshot 500 ms (yang membaca angka engine
  hanya komponen kecilnya; isi kotak prioritas, yang ditahan, dan daftar Prioritas aplikasi dihitung di `Dispatchers.Default`
  lalu `distinctUntilChanged`, baris hanya menerima teks jadi `AppView`). Ombak diam saat jaringan sepi (tanpa frame).
  Gauge: wajah dial di `drawWithCache`, per frame hanya pita menyala dan jarum. `Pkgs.kt` = cache PackageManager (label,
  uid, paket per uid, terpasang) yang dibuang tiap `MainActivity.onStart`; daftar aplikasi dan ikonnya juga di-cache
  (`Apps.load`). Profil: `Profiles.view` (satu StateFlow di latar; dulu `installed()` = binder per paket di main thread
  tiap komponen). Log lapangan: ditulis di thread `field-log` dengan file hari itu tetap terbuka, kolom jaringan dibaca
  tiap 5 dtk (dulu buka-baca header-tutup dan ±6 binder per detik di `np-bridge`); thread ditutup saat tunnel berhenti.
  `onResume` (prefs, Watchdog) di IO. Baseline Profile + `profileinstaller` (`tools/baseline-profile.sh`).
- Bahasa (2026-12-21): semua teks UI di resource, Inggris dulu (`values/strings_*.xml`, gaya UX writing Material 3 dan
  Grafana) lalu Indonesia (`values-in/`, EYD, "Anda"); bawaan ikut sistem, non-Indonesia = Inggris. Tombol EN | ID di
  Pengaturan (`Lang.kt`: Android 13+ `LocaleManager`, di bawahnya prefs `bahasa` + `attachBaseContext`). Glosarium bersama
  `strings_common.xml` (`c_*`), format angka dan waktu di `Words.kt` (`ms`, `ago`, `capacity`, `tierName`). Nilai STATUS adb,
  kolom CSV, nama grup terlipat di prefs tetap Indonesia. Tentang: tombol bagikan (rilis), Donasi, Kontak Telegram dengan
  salam terisi (`Links.kt`); slot lonceng di layar utama = Donasi bila tidak ada peringatan. `tools/uitest.py` menjalankan uji
  dalam bahasa Inggris (`cmd locale set-app-locales`) lalu mengembalikan pilihan pengguna; UiFlowTest memakai `R.string`.
- Rilis (2026-12-21): v0.1.0 di GitHub Releases (`roketnas-0.1.0.apk`, ditandatangani `roketnas4321.jks` alias `key0` di root
  repo, tidak di-commit; `keystore.properties` membacanya). Rilis berikutnya: naikkan `versionCode`/`versionName`,
  `./gradlew assembleRelease`, `gh release create v<versi> <apk>`; aplikasi membaca `releases/latest` dan file `.apk`-nya.
  Build `benchmark` = R8 seperti rilis tapi bertanda debug: pakai untuk menguji rilis di HP tanpa uninstall.
- QUIC/UDP (2026-12-21): tunnel-core `v0.6.0` (repo sendiri) membatasi unggah UDP lewat `write_budget`; QUIC aplikasi Mengalah
  ditolak (ICMP) agar memakai TCP (`Rules::quic_to_tcp`, pengaturan "Mengalah lewat TCP", adb `QUIC`, STATUS `quic_to_tcp`,
  `udp_dropped_up_kb`). Diuji di emulator dengan `nc`; uji Chrome/YouTube sungguhan di HP belum.
- Bukti tanpa uji (2026-12-22): `vpn/Story.kt` mencatat kejadian "ada yang ditahan" (selesai 30 dtk tanpa yang ditahan; disimpan
  bila ≥ 5 MB dan ≥ 20 dtk): aplikasi yang mengalah, MB, aplikasi Utama yang dipakai, median ping saat sibuk; kartu "Yang dilakukan
  Roketnas" di layar utama (24 jam, prefs `cerita`). Bantuan: "Coba sendiri" (Play Store + WhatsApp/game, nyala vs mati). Speedtest
  saja tidak menunjukkan apa pun (satu aplikasi, tidak ada yang ditahan). Diuji di emulator 3G (shell Latar).
- Transisi (2026-12-22): ganti bahasa di dalam aplikasi tanpa membuat ulang Activity (`Lang.set`: resource diperbarui di
  tempat, `Lang.generation` → `key()`; `LocaleManager` hanya diberi tahu di `onStop`, berlaku saat mulai berikutnya); manifest
  `configChanges="locale|layoutDirection|uiMode"`. Ganti bahasa/tema = potret layar lama (`ui/ScreenFade.kt`, `PixelCopy`) yang
  memudar di atas tampilan baru (animasi warna per frame tidak terlihat: frame pertama ±700 ms). Halaman berganti tanpa
  animasi (`ui/Nav.kt`): geser ala iOS dicoba dan terasa lag (frame pertama halaman baru ratusan ms), dibuang. v0.2.0. Gestur kembali
  (2026-12-22) = `PredictiveBackHandler` gaya Material: hanya halaman atas mengecil/bergeser mengikuti jari (halaman bawah
  tidak digambar selama gestur), dilepas = ganti seketika; lembar turun mengikuti gestur. Jangan pakai `BackHandler` biasa:
  pratinjau kembali jadi mati.
- Dahulukan sementara (2026-12-22): `vpn/Boost.kt`: aplikasi yang ditahan ≥ 10 dtk dan masih bergerak (≥ 128 KB) → notifikasi
  "Dahulukan?" (kanal `tanya`, Dahulukan | Jangan tanya lagi); Utama sampai 30 dtk sepi atau tunnel berhenti, tidak disimpan
  di profil. Pengaturan: "Tanya bila aplikasi lama menunggu" + "Tanya lagi aplikasi yang dilewati"; adb `BOOST`/`UNBOOST`.
  Diuji di emulator 3G (shell Latar). Engine: `TCP_WINDOW_CLAMP` 4 MB dipasang sebelum `SO_RCVBUF` kecil di `before_connect`,
  jadi skala jendela tidak terkunci 0 (HP Wi-Fi: unduhan HyperOS Latar di tunnel baru tertahan ±32 Mbit = 64 KB/RTT). Emulator:
  wscale terima 6, 19 MB/dtk; p90 256 kbit 464 ms, EDGE ±593 ms (A/B HEAD ±590: setara). Melonggarkan syarat (tanpa buffer kecil
  saat kapasitas belum terukur) dicoba: p90 256 457 → 767 ms, dibuang.
- Layar utama dan notifikasi mengikuti engine, bukan profil (2026-12-22): `NpTunnel.firstUids` (Utama yang dikirim ke engine:
  profil + aplikasi di layar + didahulukan) dan `raisedUids` (yang naik sementara, ikon berpanah); nama/ikon uid bersama lewat
  `Pkgs.nameOf` (paket yang punya tingkat). Jeda manual = satu tombol "Lanjutkan"; jeda telepon = teks saja. Saat jeda lampu tombol ENGINE dan tombol Lanjutkan berkedip serempak (`rememberBlink`, jam frame, 1,2 dtk). Diuji di HP.
- Profil bawaan (2026-12-22): `TierSuggestions` = kelompok aplikasi (chat, games, downloads, backup, video, social) dan
  `presets`: Default (chat+game Utama; toko/unduhan/cadangan Latar; video Latar bila tier otomatis jalan), Main game (game +
  Discord Utama; sisanya yang berat Latar, chat Biasa), Telepon dan rapat (chat Utama; game dan yang berat Latar), Unduhan dulu
  (toko/unduhan + chat Utama; video, sosial, cadangan Latar). Semua bawaan tidak bisa diubah (`Profiles.builtIn`); profil
  pengguna maks 6 (`Profiles.MAX`), tidak termasuk bawaan. Diuji di HP.
- Panduan Akses Penggunaan (2026-12-22): "Prioritaskan aplikasi terbuka" → "Prioritaskan aplikasi yang sedang dipakai" (EN
  "Prioritize the app you're using"). Tombol izinnya (Pengaturan, Catatan lapangan, lonceng) membuka lembar `UsageAccessSheet.kt`:
  langkah bernomor, lalu (Android 13+) langkah "Izinkan setelan terbatas" karena aplikasi dipasang dari APK, dan tautan panduan
  Google (`Links.restrictedSettings`); tertutup sendiri begitu izin diberikan. Diuji di HP. Status blokirnya terbaca lewat adb
  (`appops get dev.roketnas`: `ACCESS_RESTRICTED_SETTINGS`); di HyperOS menu ⋮ tidak lagi menampilkannya setelah diizinkan.
  Rilis v0.2.0 di-amend dengan `versionCode` 3 (nama versi tetap, jadi pemeriksa pembaruan tidak memberi tahu pemakai 0.2.0).
- Batas palsu (2026-12-23): aplikasi di layar lelet acak karena satu lonjakan antrean yang bukan antrean link memasang batas
  yang tidak pernah dilepas. Kini batas pertama harus lolos ping (`Prober::queue_at_most_ms`) dan puncak laju; batas yang terlampaui
  2× tanpa antrean naik 2×/dtk lalu dilepas di 4× (`scheduler.rs` `OUTGROWN`, `RELEASE`, `STALE_SECS`). `OnScreen`: event dibaca saat ada
  flow baru atau tiap 3 dtk (dulu 500 ms), tumpang tindih 5 dtk untuk event yang terlambat dicatat. Emulator setara.
  Ping yang hilang dulu dihitung antrean 3 dtk (HP: `probe_queue_ms` 3000 pada 3 kbit): kini ping yang didahului jawaban ping sesudahnya
  dianggap hilang, dan ping hilang saja tidak memasang batas pertama. Log `NpEngine` (`logcat.rs`): satu baris saat batas dipasang/dilepas
  beserta alasannya. HP: YouTube ±1 menit tanpa batas; pemakaian lama belum.
- Uid lewat JNI (2026-12-23): `uid_jni.rs` + `vpn/UidBridge.kt` (crate `jni`, hanya Android), cadangan UniFFI/JNA. HP, 60 flow per jalur
  bergantian: median 1,11 → 0,55 ms. HP pemilik memakai build **rilis**: `benchmark` (kunci debug) tidak bisa dipasang di atasnya.
- Rilis v0.2.1 (2026-12-23, di-amend dengan `versionCode` 5): batas palsu, uid lewat JNI, event layar tiap 3 dtk; pembaruan hanya diperiksa saat diketuk (dulu saat Tentang dibuka).
- **Berikutnya:** (0) batas palsu: pemakaian lama di HP (`adb logcat -d -s NpEngine`), (1) laju unggah 256 kembali ke ±125 kbit tanpa menaikkan p90, (2) uji pembunuhan sungguhan di HP
  (dilewati), (3) uji pacing dan `TCP_WINDOW_CLAMP` di HP (kernel HyperOS).
- Remote `origin` = https://github.com/esabook/roketnas (publik, sejak 2026-12-21). Push hanya kalau pemilik meminta.

## Susunan

- `rust/np-core`: engine (UniFFI `NpEngine`). `stage.rs` = `PassThrough: Stage` (tempat penjadwal M5),
  `hooks.rs` = `CountingHooks: FlowHooks` (uid per flow lewat thread `np-uid`, statistik per aplikasi;
  kebijakan M3 lewat `policy.rs`; `field.rs` = log lapangan per detik),
  `engine.rs` = antarmuka Kotlin + tes host.
- `tunnel-core` punya repo sendiri sejak 2026-12-21: `/work/DEV/Repos/tunnel-core`, https://github.com/esabook/tunnel-core
  (publik, riwayat dari clumsy-droid lewat `git subtree split`; tag `v0.1.0`–`v0.5.0` = tag lama `tunnel-core-v*`, tapi
  Cargo.toml-nya masih memakai workspace sehingga tidak bisa dipakai sebagai dependensi; mulai `v0.6.0` mandiri).
  Diambil lewat `git = "https://github.com/esabook/tunnel-core", tag = "v0.6.0"` (`rust/Cargo.toml`). Mengubah
  tunnel-core: kerjakan di repo itu (`cargo test`, `cargo clippy --all-targets`), beri tag
  baru, push branch dan tagnya, lalu naikkan tag di sini. Untuk sementara boleh `[patch]` ke path lokal.
- `app/`: `PriorityVpnService` (semua aplikasi kecuali diri sendiri; fail-open: engine mati → VPN
  ditutup; reset semua koneksi saat jaringan fisik berganti; tombol Matikan di notifikasi),
  `vpn/NpTunnel.kt` (jembatan ke engine, snapshot + `apps()` tiap 500 ms, `UidResolver` =
  `getConnectionOwnerUid` yang tidak boleh melempar exception, log `NpTunnel` tiap 10 dtk berisi % uid),
  `MainActivity` (Compose; layar utama dan navigasi halaman), `Settings.kt` (Pengaturan, Tier aplikasi
  yang diurutkan menurut pemakaian, Tetap menyala, Rincian), `Alerts.kt`, `ui/`, `Apps.kt` (daftar aplikasi
  launcher, tanpa QUERY_ALL_PACKAGES).

## Perintah

- Tes Rust: `cd rust && cargo test` (CPU host: `cargo test --release -- --ignored --nocapture cpu_per_mb`,
  sekitar 1,6–1,7 ms/MB). `cargo clippy --all-targets` harus bersih.
- APK: `./gradlew assembleDebug` (engine Rust tetap dibangun release; butuh cargo-ndk dan NDK 28.2).
  Pasang: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
- HP uji: Xiaomi Android 16 (`FYVSEABU958TVGHA`), PIN-lock.
- Emulator uji: AVD `Proxy_API30_x64` (google_apis x86_64, API 30), `-port 5560`, `adb root`. Boot (latar):
  APK emulator: `./gradlew assembleDebug -Pemu` (x86_64; APK biasa hanya arm). `/work/DEV/SDK/AndroidLinux/emulator/emulator -avd Proxy_API30_x64 -no-window -no-audio -no-boot-anim
  -no-snapshot -port 5560`, lalu `adb -s emulator-5560 root`. Alat uji x86_64 di `/data/local/tmp/fetch`
  (HTTP ke `python3 -m http.server 8099` di `tools/www`, host = 10.0.2.2). Link lambat:
  `tools/emu-bts.sh up 256|edge|3g|lte-lemah` (`rate`, `stats`, `down`). Panggilan: `adb emu gsm call|accept|cancel <no>`.

## Pelajaran

- Default-network callback melaporkan VPN milik aplikasi sendiri; pantau jaringan `NOT_VPN` dan baca
  `activeNetwork` (aplikasi ini di luar tunnel).
- Pakai `collectAsStateWithLifecycle`, bukan `collectAsState`: yang terakhir tetap jalan di latar dan
  memakan CPU per MB.
- CPU per MB bergantung throughput; bandingkan dengan clumsy-droid di jaringan dan waktu yang sama.
- `getConnectionOwnerUid` lewat callback UniFFI/JNA mahal (≈ 1 ms overhead JNA di atas binder): jangan
  panggil callback Kotlin per flow dari engine thread.
- HyperOS/MIUI tidak menjalankan aplikasi yang mati untuk broadcast tanpa izin mulai otomatis:
  `adb shell appops set dev.roketnas 10008 allow`, dan `am broadcast --include-stopped-packages`.
- Tap UI tepat setelah `am start` sering meleset; pakai broadcast START/STOP.
- HyperOS mengembalikan appop 10008 ke `ignore` tiap `adb install -r`: set lagi sebelum broadcast START.
- Byte unggah yang benar-benar keluar = `tcpi_bytes_acked`, bukan byte yang ditulis ke socket (buffer
  kirim menampung megabyte); baca per detik, bukan per tulis.
- Flow yang ditahan: `tcpi_rcv_rtt` tidak lagi mengukur link. Antrean diukur probe ICMP ke server bulk
  terbanyak (bukan sembarang server: di testbed server lain tidak lewat netem).
- Setelah `adb install -r`, HyperOS bisa mengembalikan appop 10008 ke `ignore` beberapa detik kemudian:
  set lagi tepat sebelum START, dan cek `running:true` di jawabannya.
- Commit diakhiri baris `Co-Authored-By` sesuai instruksi sesi.
- HyperOS: "Tanpa batasan" di penghemat baterai bukan pengecualian baterai Android
  (`isIgnoringBatteryOptimizations` tetap false); `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` membuka halaman
  penghemat baterai MIUI. Mulai otomatis terbaca lewat `checkOpNoThrow(10008, ...)` (reflection).
- HyperOS mengirim `BOOT_COMPLETED` ke aplikasi yang di-force-stop saat dijalankan lagi, tanpa reboot:
  bandingkan dengan `elapsedRealtime`, jangan percaya aksinya.
- Emulator: `-netspeed` tidak berlaku (emulator 37) dan slirp memutus TCP, jadi pembatas di host tidak
  terlihat oleh guest. Kernel guest tanpa netem/ifb: pakai namespace BTS di dalam emulator. netd kadang
  membangun ulang tabel `wlan0` dan rute BTS hilang: cek `ip route get 10.0.2.2` (harus `vd0` atau `tun0`).
- Android 11 bisa melempar `SecurityException` dari `getNetworkCapabilities` tepat setelah `adb install -r`:
  bungkus panggilan ConnectivityManager di service dengan `runCatching`.
- Dengan `adb root`, `adb shell` = uid 0 (selalu Utama): jalankan alat uji dengan `su 2000`.
- Emulator: netd juga bisa mengosongkan tabel 1077 (BTS → internet): semua ping hilang. `bench.py` memeriksa
  jalur tiap ulangan; pasang lagi dengan `tools/emu-bts.sh up <profil>`.
- `SO_RCVBUF` sebelum `connect()` mengunci skala jendela TCP ke 0 seumur flow (maks 64 KB per RTT), kecuali
  `TCP_WINDOW_CLAMP` besar dipasang lebih dulu (kernel memilih skala dari min(clamp, rmem_max)), dan
  `SO_RCVBUF` kapan pun mematikan autotuning kernel. Sentuh hanya flow yang aplikasinya sudah dikenal dan
  memang perlu ditahan.
- Median antrean estimator tertinggal saat satu flow unggah memenuhi link (sampel basi flow lain): untuk unggahan
  pakai srtt − minrtt socket unggahnya sendiri.
- Ping `bench`/jejak dicatat saat balasan tiba: bandingkan dengan backlog BTS ±RTT sebelumnya.
- Uji penjadwal di simulasi tidak menangkap semuanya (ramp, ledakan awal): lacak STATUS per 2 dtk di
  emulator. Laju jauh di bawah target dengan antrean 0 = link menganggur: cari pembatas di sisi kita.
- Linux tidak mem-pace 10 segmen data pertama socket (`SO_MAX_PACING_RATE` baru berlaku sesudahnya): jendela
  awal harus ditahan sendiri (`write_budget`).
- Jangan `./gradlew connectedAndroidTest` di HP: sesudah uji aplikasi di-uninstall (prefs, profil, catatan
  lapangan hilang). Pakai `tools/uitest.py` (`install -r` + `am instrument`).
- HyperOS: dengan VPN mati, Activity uji instrumentasi tertahan di belakang launcher ("Failed to inject touch
  input"); appop 10021 tidak menolong. Dengan VPN menyala (FGS) lulus. Uji UI dijalankan dengan VPN menyala.
- Loop animasi Compose `while (true) withFrameMillis` membuat uji Compose tidak pernah idle: pakai
  `withInfiniteAnimationFrameMillis` (dijeda oleh test rule).
- Ukur kinerja di HP yang dingin (baterai ≤ 36 °C): HP 39–43 °C membuat startup 508 → ±600 ms dan frame telat naik
  tanpa perubahan kode (A/B dengan build lama). Bandingkan A/B bergantian, bukan dengan baseline yang diambil di suhu lain.
- Aplikasi memulihkan halaman terakhir (saved state) saat dibuka lagi: benchmark membuka task baru (`CLEAR_TASK`).
- Baca angka engine (StateFlow 500 ms) sedalam mungkin di pohon Compose, atau `map {}.distinctUntilChanged()` dulu:
  `collectAsState` di layar = seluruh layar recompose dua kali per detik. State animasi dibaca di blok draw saja.
- Baseline profile dari build R8 tidak berguna (nama kelas teracak): pakai build `profile` (tanpa R8). Dengan
  `includeInStartupProfile = true` keluarannya hanya `*-startup-prof.txt` (aturan yang sama; ada juga salinan bercap waktu).
- LeakCanary di APK uji (bukan di aplikasi) gagal: resource-nya tidak ada di context aplikasi. Kebocoran Activity
  diperiksa sendiri (`ActivityLeakRule`).
- Macrobenchmark membunuh proses `dev.roketnas` sebelum tiap uji, VPN ikut mati; watchdog menyalakannya saat aplikasi
  dibuka, tapi tidak selalu sempat: benchmark mengirim START lewat shell bila kotak layar utama belum ada.
- StrictMode di HyperOS: `NotificationManager.notify` membaca file sekali (`miui.enterprise`); pelanggaran di dalam kode
  vendor tidak dihitung `Checks` (tetap di logcat).
- Teks UI baru: tulis di `values/strings_<area>.xml` (Inggris) dan `values-in/` (Indonesia) dengan kunci sama; jangan tulis
  literal di Kotlin. Selector benchmark memakai teks Inggris.
- Lane unggah: byte yang ditulis ke socket berhenti saat buffer kirim penuh, jadi "bulk" per detik bisa 0
  walau unggahan jalan: hitung juga byte ter-ACK (`Lane::carried`). Antrean socket unggah (srtt − minrtt)
  jangan dibuang saat probe ping tidak punya angka.
