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
- **Berikutnya: M3** (pemilik memilih mengerjakannya tanpa menunggu hasil lapangan). M3 butuh verdict
  tertunda di tunnel-core (tahan SYN sampai uid diketahui).
- Belum ada yang di-push; repo ini belum punya remote. Push hanya kalau pemilik meminta.

## Susunan

- `rust/np-core`: engine (UniFFI `NpEngine`). `stage.rs` = `PassThrough: Stage` (tempat penjadwal M5),
  `hooks.rs` = `CountingHooks: FlowHooks` (uid per flow lewat thread `np-uid`, statistik per aplikasi;
  tempat kebijakan M3: `on_open` dapat `Flow` dengan `app` dan `remote`, mengembalikan `Verdict`),
  `engine.rs` = antarmuka Kotlin + tes host.
- `tunnel-core` diambil lewat `git = "file:///work/DEV/Repos/clumsy-droid", tag = "tunnel-core-v0.1.0"`
  (`rust/Cargo.toml`). Mengubah tunnel-core: kerjakan di clumsy-droid branch `rust-engine`, beri tag
  baru, naikkan tag di sini. Untuk sementara boleh `[patch]` ke path lokal.
- `app/`: `PriorityVpnService` (semua aplikasi kecuali diri sendiri; fail-open: engine mati → VPN
  ditutup; reset semua koneksi saat jaringan fisik berganti; tombol Matikan di notifikasi),
  `vpn/NpTunnel.kt` (jembatan ke engine, snapshot + `apps()` tiap 500 ms, `UidResolver` =
  `getConnectionOwnerUid` yang tidak boleh melempar exception, log `NpTunnel` tiap 10 dtk berisi % uid),
  `MainActivity` (Compose; daftar aplikasi diurutkan menurut pemakaian), `Apps.kt` (daftar aplikasi
  launcher, tanpa QUERY_ALL_PACKAGES).

## Perintah

- Tes Rust: `cd rust && cargo test` (CPU host: `cargo test --release -- --ignored --nocapture cpu_per_mb`,
  sekitar 1,6–1,7 ms/MB). `cargo clippy --all-targets` harus bersih.
- APK: `./gradlew assembleDebug` (engine Rust tetap dibangun release; butuh cargo-ndk dan NDK 28.2).
  Pasang: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
- HP uji: Xiaomi Android 16 (`FYVSEABU958TVGHA`), PIN-lock. Emulator lokal x86 32-bit tidak bisa dipakai.

## Pelajaran

- Default-network callback melaporkan VPN milik aplikasi sendiri; pantau jaringan `NOT_VPN` dan baca
  `activeNetwork` (aplikasi ini di luar tunnel).
- Pakai `collectAsStateWithLifecycle`, bukan `collectAsState`: yang terakhir tetap jalan di latar dan
  memakan CPU per MB.
- CPU per MB bergantung throughput; bandingkan dengan clumsy-droid di jaringan dan waktu yang sama.
- `getConnectionOwnerUid` lewat callback UniFFI/JNA mahal (≈ 1 ms overhead JNA di atas binder): jangan
  panggil callback Kotlin per flow dari engine thread.
- Commit diakhiri baris `Co-Authored-By` sesuai instruksi sesi.
