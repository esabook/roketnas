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
