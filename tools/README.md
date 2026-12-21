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
- Izin tanpa ketuk dan kendali VPN lewat adb: lihat skill `.claude/skills/roketnas/SKILL.md`.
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

## Uji UI dan regresi (`uitest.py`)

`python3 tools/uitest.py [--serial S] [--only ui|bench] [--no-build] [--save]` di HP (layar tidak terkunci)
atau emulator (`-Pemu` otomatis). Data aplikasi tetap: APK dipasang `install -r` dan dijalankan dengan
`am instrument`, **jangan** `./gradlew connectedAndroidTest` (meng-uninstall aplikasi sesudahnya: profil,
prioritas, dan catatan lapangan hilang). VPN dinyalakan selama uji lalu dikembalikan seperti semula; build
debug dipasang lagi di akhir.

- **Uji UI** (`app/src/androidTest`, `UiFlowTest`): tiap halaman Pengaturan dibuka lalu Kembali, tiap lembar
  (i) ditutup dengan ✕ dan dengan Kembali. Gagal bila: MainActivity masih dirujuk 5 dtk setelah ditutup
  (`ActivityLeakRule`, heap dump di `files/ui-checks/*.hprof`), atau StrictMode VM menemukan Closeable,
  registrasi, atau Activity yang bocor (`Checks.kt`, hanya build debug). Disk/jaringan di main thread dicatat
  ke `files/ui-checks/strictmode.txt` dan dibandingkan dengan `tools/strictmode-baseline.txt`: tanda tangan
  baru = gagal.
- **Macrobenchmark** (modul `:benchmark`, build `benchmark` = rilis R8 yang profileable, bertanda tangan
  debug): startup dingin, layar utama diam (gauge dan ombak), gulir Pengaturan dan Prioritas aplikasi, buka
  tutup lembar. `frameDurationCpuMs` = kerja aplikasi per frame, `frameOverrunMs` > 0 = jank. Dibandingkan
  dengan `tools/ui-baseline.json` (HP) atau `ui-baseline-emu.json` (emulator): frame 25% + 1 ms, startup
  20% + 20 ms. Angka emulator (render perangkat lunak, ±100–170 ms/frame) hanya untuk banding relatif di
  emulator yang sama.
- `--save`: run yang lulus menjadi baseline.

Elemen yang tidak muncul di macrobenchmark: tangkapan layarnya (lewat `/data/local/tmp`) disalin ke `.temp/uitest/`.

## Ikon (`icon/`)

`python3 tools/icon/build.py [--preview DIR]`: ikon launcher (adaptif: foreground, latar, monokrom) dan ikon status bar
dari coretan `icon/launcher.svg` dan `icon/statusbar.svg`. XML di `app/src/main/res/drawable/` hasil skrip ini.
