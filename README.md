# Roketnas

(Nama kerja sebelumnya: Network Priority; repo dan dokumen lama masih memakai nama itu.)

Aplikasi Android yang mengatur giliran trafik per aplikasi lewat VPN lokal, agar komunikasi tetap jalan di
jaringan pedalaman yang lambat (sinyal LTE lemah, sel atau Wi-Fi bersama yang padat). Tanpa root.

Status: M1 (kerangka aplikasi, lalu lintas lewat tanpa diatur). Lisensi GPL-3.0-only.

## Membangun

Butuh Android SDK + NDK 28.2, Rust (cargo), [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) dan target
`aarch64-linux-android armv7-linux-androideabi x86_64-linux-android`. Lalu `./gradlew assembleDebug`.

- `rust/np-core`: engine Network Priority (UniFFI) di atas `tunnel-core` milik clumsy-droid, dipin
  lewat tag git `tunnel-core-v0.1.0`. Tes: `cd rust && cargo test`.
- `app/`: aplikasi Android (Compose, `PriorityVpnService`).

- [docs/PLAN.md](docs/PLAN.md): pemecahan crate dari engine Rust clumsy-droid dan tahapan MVP (M0–M6),
  beserta syarat selesai, testbed dan risiko.
- [docs/RISET.md](docs/RISET.md): riset kelebihan, kekurangan, pesaing, dan solusi agar efektif dan usable.
- [docs/rancangan-chatgpt.md](docs/rancangan-chatgpt.md): rancangan awal dari ChatGPT, sebagai rujukan.

Inti jaringannya (`tunnel-core`) berasal dari engine Rust
[clumsy-droid](../clumsy-droid) (branch `rust-engine`). Untuk sementara dependensinya menunjuk clone lokal
(`file:///work/DEV/Repos/clumsy-droid`) karena tag itu belum di-push; ganti ke URL remote setelah di-push.
