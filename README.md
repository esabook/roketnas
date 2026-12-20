# Network Priority

Aplikasi Android yang mengatur giliran trafik per aplikasi lewat VPN lokal, agar komunikasi tetap jalan di
jaringan pedalaman yang lambat (3G/HSDPA, sinyal LTE lemah). Tanpa root.

Status: perencanaan. Belum ada kode.

- [docs/PLAN.md](docs/PLAN.md): pemecahan crate dari engine Rust clumsy-droid dan tahapan MVP (M0–M6),
  beserta syarat selesai, testbed dan risiko.
- [docs/rancangan-chatgpt.md](docs/rancangan-chatgpt.md): rancangan awal dari ChatGPT, sebagai rujukan.

Inti jaringannya (`tunnel-core`) berasal dari engine Rust
[clumsy-droid](../clumsy-droid) (branch `rust-engine`).
