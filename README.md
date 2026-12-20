# Network Priority

Aplikasi Android yang mengatur giliran trafik per aplikasi lewat VPN lokal, agar komunikasi tetap jalan di
jaringan pedalaman yang lambat (sinyal LTE lemah, sel atau Wi-Fi bersama yang padat). Tanpa root.

Status: perencanaan. Belum ada kode.

- [docs/PLAN.md](docs/PLAN.md): pemecahan crate dari engine Rust clumsy-droid dan tahapan MVP (M0–M6),
  beserta syarat selesai, testbed dan risiko.
- [docs/RISET.md](docs/RISET.md): riset kelebihan, kekurangan, pesaing, dan solusi agar efektif dan usable.
- [docs/rancangan-chatgpt.md](docs/rancangan-chatgpt.md): rancangan awal dari ChatGPT, sebagai rujukan.

Inti jaringannya (`tunnel-core`) berasal dari engine Rust
[clumsy-droid](../clumsy-droid) (branch `rust-engine`).
