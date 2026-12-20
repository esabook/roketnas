# Uji di HP

CPU per MB lewat VPN (cara yang sama dengan clumsy-droid `rust/clumsy-core/README.md`):

1. `fetch` di HP: dibangun dari clumsy-droid `rust/clumsy-core/examples/fetch.rs`
   (`cargo ndk -t arm64-v8a build --release --example fetch`), lalu
   `adb push .../fetch /data/local/tmp/`. Sudah ada di HP uji (FYVSEABU958TVGHA).
2. File uji: `tools/www/200m.bin` + `200m.fnv` (tidak di-commit; buat dengan `python3 tools/mkdata.py`).
3. Server di laptop (LAN yang sama dengan HP): `cd tools/www && python3 -m http.server 8099 --bind <ip-laptop>`.
4. Nyalakan VPN Roketnas, tekan Home (layar aplikasi di depan menambah CPU), lalu
   `python3 tools/measure.py 3 label dev.roketnas <ip-laptop>:8099`.

CPU per MB naik kalau throughput turun: bandingkan dengan clumsy-droid di jaringan yang sama pada saat
yang sama (`measure.py 3 label dev.clumsydroid`), bukan dengan angka lama.

Tips:
- Layar tetap menyala selama USB tersambung: `adb shell svc power stayon usb` (kembalikan: `svc power stayon false`).
- Izin tanpa ketuk: `adb shell appops set dev.roketnas ACTIVATE_VPN allow`, `adb shell pm grant dev.roketnas android.permission.POST_NOTIFICATIONS`.
- Memasang APK baru mematikan VPN (proses diganti); nyalakan lagi dari aplikasi.

## Log lapangan (M2.5)

Selama VPN aktif, Roketnas menulis satu baris per detik berlalu lintas ke `files/lapangan/YYYY-MM-DD.csv`
(plus `peristiwa.csv`: mulai, berhenti, ganti jaringan). Aplikasi di depan butuh izin Akses Penggunaan:
`adb shell appops set dev.roketnas GET_USAGE_STATS allow` (atau tombol "Beri izin" di layar).

- Ambil dari HP uji: `adb shell run-as dev.roketnas cat files/lapangan/<file> > <folder>/<file>`.
  Dari HP pengguna: tombol "Bagikan catatan".
- Analisis (satu folder per HP): `python3 tools/lapangan.py <folder>`. Episode bertanda `*` = pembawa
  byte terbanyak bukan aplikasi di depan (kemacetan buatan HP sendiri). Opsi `--kali`, `--jeda`, `--min-kb`.
- Baseline = p10 `min_rtt` per hari dan jaringan; server di LAN (mis. `fetch` dari laptop) ikut
  menurunkannya.
