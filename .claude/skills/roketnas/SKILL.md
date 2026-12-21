---
name: roketnas
description: Mengatur dan memeriksa Roketnas di HP lewat adb - nyalakan/matikan VPN, blokir/buka blokir aplikasi, mode ketat, status, log lapangan. Pakai saat pengguna minta memblokir aplikasi, menguji kebijakan, atau melihat statistik Roketnas di HP.
---

# Roketnas lewat adb

Semua perintah memakai HP yang tersambung adb (`adb devices`). Paket: `dev.roketnas`.
Kebijakan berlaku langsung, juga untuk koneksi yang sedang terbuka (di-reset), tanpa restart VPN.

## Persiapan sekali per HP

```sh
adb shell appops set dev.roketnas ACTIVATE_VPN allow          # izin VPN tanpa dialog
adb shell appops set dev.roketnas GET_USAGE_STATS allow       # aplikasi di depan (log lapangan)
adb shell pm grant dev.roketnas android.permission.POST_NOTIFICATIONS
adb shell appops set dev.roketnas 10008 allow                 # HyperOS/MIUI: izinkan mulai otomatis
```

HyperOS mengembalikan izin mulai otomatis ke `ignore` setiap kali APK dipasang ulang, jadi jalankan
lagi baris terakhir sesudah `adb install`. Tanpa izin mulai otomatis, HyperOS/MIUI tidak menjalankan aplikasi yang sedang mati untuk broadcast
(logcat: `BroadcastQueueInjector ... not permitted to auto start`). Saat itu `am broadcast` berakhir
`result=0` tanpa `data=`.

## Kebijakan

Selalu sertakan `--include-stopped-packages -p dev.roketnas`. Jawabannya JSON di `data=`, dan `result=1`
berarti gagal (lihat `error`).

```sh
R="--include-stopped-packages -p dev.roketnas"
adb shell am broadcast $R -a dev.roketnas.STATUS
adb shell am broadcast $R -a dev.roketnas.BLOCK   --es pkg com.android.chrome
adb shell am broadcast $R -a dev.roketnas.UNBLOCK --es pkg com.android.chrome
adb shell am broadcast $R -a dev.roketnas.STRICT  --ez on true    # blokir juga uid tak dikenal
```

Catatan zsh: `$R` tidak dipecah jadi beberapa kata. Tulis opsinya langsung, atau pakai fungsi shell.

- `blocked`: nama paket yang diblokir. `com.android.shell` (uid 2000) bisa diblokir, untuk uji dengan
  `/data/local/tmp/fetch` atau `udpprobe`.
- DNS (port 53) dan uid 0, 1000, 1051 tidak pernah diblokir. Ping (ICMP) tidak ikut kebijakan.
- Yang diblokir: TCP mendapat RST, UDP mendapat ICMP port unreachable (ECONNREFUSED).
- Nama paket dari uid: `adb shell pm list packages -U | grep uid:<uid>`.

## Menyalakan dan mematikan VPN

```sh
adb shell am broadcast --include-stopped-packages -p dev.roketnas -a dev.roketnas.START
adb shell am broadcast --include-stopped-packages -p dev.roketnas -a dev.roketnas.STOP
adb shell ip route get 8.8.8.8      # "dev tun0" = VPN aktif
```

- Bisa dijalankan dengan layar terkunci dan aplikasi mati. START butuh izin VPN (`ACTIVATE_VPN`, lihat
  Persiapan); tanpa izin itu jawabannya `result=1`, `error: izin VPN belum diberikan`.
- `running` di jawaban START/STOP adalah keadaan sebelum perintah. Cek lagi dengan STATUS 2–3 dtk
  kemudian.
- Memasang APK baru mematikan VPN, jadi kirim START lagi sesudahnya.

## Memeriksa

- `adb logcat -d -s NpTunnel | tail -1`: tiap 10 dtk berisi % uid dikenali, `blocked N`, dan
  `uid:flowsf/KB` per aplikasi (aplikasi yang diblokir harus 0K).
- Tier penjadwal (M5): `adb shell am broadcast -p dev.roketnas -a dev.roketnas.TIER --es pkg <paket> --es tier utama|biasa|latar`.
  Utama tidak pernah ditahan, Latar mengalah ke Biasa. Sistem dan DNS selalu Utama. Uji dengan uid shell:
  paketnya `com.android.shell`.
- Jeda saat panggilan (M6): `adb shell am broadcast -p dev.roketnas -a dev.roketnas.CALLPAUSE --ez on true|false`.
- Jeda / lanjutkan seperti tombol di notifikasi: `-a dev.roketnas.PAUSE` / `-a dev.roketnas.RESUME` (STATUS `paused`; saat dijeda VPN ditutup).
  STATUS: `pause_on_call`, `call_watch` (status panggilan terbaca), `paused_for_call`. Di emulator:
  `adb emu gsm call <no>`, `gsm accept <no>`, `gsm cancel <no>`.
- Tier otomatis (M6): aplikasi di layar naik satu tier (Latar→Biasa, Biasa→Utama), turun 2 dtk setelah
  ditinggal, layar mati, atau ke Home. `adb shell am broadcast -p dev.roketnas -a dev.roketnas.LIFT --ez on true|false`
  (bawaan nyala). Butuh Akses Penggunaan: `adb shell appops set dev.roketnas GET_USAGE_STATS allow`.
  STATUS: `lift_on_screen`, `usage_access`, `lifted` + `lifted_to` (hanya saat ada yang naik; berlaku ≤ 0,5 dtk
  setelah perintah). `utama`/`latar` di STATUS adalah pilihan tersimpan, tanpa kenaikan. Log `NpTunnel`
  `policy: ... lifted <paket> to <TIER>` tiap kali berganti.
- QUIC aplikasi Latar dialihkan ke TCP (bawaan nyala): UDP 443 aplikasi Latar ditolak dengan ICMP unreachable
  sehingga aplikasinya memakai TCP. `adb shell am broadcast -p dev.roketnas -a dev.roketnas.QUIC --ez tcp true|false`.
  STATUS: `tcp_for_latar`, `quic_to_tcp` (jumlah flow yang dialihkan), `udp_dropped_kb` / `udp_dropped_up_kb`
  (UDP unduh/unggah yang dibuang karena di atas jatah).
- Dahulukan sementara: aplikasi yang ditahan ≥ 10 dtk (dan bergerak ≥ 128 KB) memunculkan notifikasi "Dahulukan?";
  jika ya, uid-nya Utama sampai 30 dtk sepi atau tunnel berhenti (profil tidak berubah). Uji tanpa menunggu:
  `adb shell am broadcast -p dev.roketnas -a dev.roketnas.BOOST|UNBOOST --es pkg <paket>`. STATUS: `boosted`,
  `ask_boost`; log `policy: ... boosted [uid]`. Build debug juga menanyakan shell (uid 2000, uji emulator).
- Ping saat sibuk (M6): STATUS `busy_ping_ms` (median ping probe detik terakhir; -1 = tidak ada unduhan Biasa/Latar),
  `meter_busy_ms`/`meter_idle_ms` (median semenit terakhir dan ping saat sepi, seperti di layar).
- Ditahan (M6): STATUS `held` = `["paket:laju kbit", ...]`, aplikasi yang anggaran baca/tulisnya benar-benar habis dalam 2 dtk
  terakhir dan masih bergerak ≥ 1 kbit/s. Kosong bila penjadwal tidak membatasi (`target_*_kbit` 0).
- Tetap menyala (M6): STATUS `kills`/`killed_at` (dibunuh sistem, dicatat saat proses baru menemukan penanda
  tunnel hidup), `kill_unseen` (kartu tampil), `keepalive_shown`, `autostart` (appop 10008 Xiaomi; null = tidak
  terbaca). Tiru pembunuhan: tunggu > 1 mnt setelah START (detak), `adb shell am force-stop dev.roketnas`,
  set appop 10008 lagi, buka aplikasi. Log `KeepAlive`.
- Watchdog (M6): `adb shell am broadcast -p dev.roketnas -a dev.roketnas.WATCHDOG` memeriksa sekarang dan
  menyalakan lagi bila perlu. STATUS: `want_on` (pengguna ingin menyala), `watchdog` (hasil pemeriksaan
  terakhir: jalan, dinyalakan, tidak diminta, izin VPN hilang, dilarang sistem), `battery_exempt`.
  STOP lewat adb membuat `want_on` false.
- STATUS juga berisi penjadwal: `target_down_kbit`/`target_up_kbit` (0 = tidak membatasi), `probe_queue_ms`
  (-1 = tidak sedang mem-probe), `probe_rtt_ms`, `probe_base_ms`, `udp_dropped_kb`, dan daftar `utama`/`latar`.
- STATUS juga berisi estimator (M4): `link` (idle/active/congested), `rate_*_kbit`, `cap_*_kbit` dengan
  `conf_*` (0 = hanya batas bawah), `queue_ms`, `base_rtt_ms`.
- `adb logcat -d -s NpPolicy`: tiap perubahan kebijakan lewat adb.
- Log lapangan: `adb shell run-as dev.roketnas ls files/lapangan`, analisis dengan
  `python3 tools/lapangan.py <folder>` (lihat `tools/README.md`).
