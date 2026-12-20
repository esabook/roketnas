# Rancangan awal dari ChatGPT (rujukan)

Diambil dari percakapan ChatGPT yang dibagikan pada 2026-12-19, urut sesuai percakapan. Ini bahan mentah: keputusan teknis yang berlaku ada di [PLAN.md](PLAN.md).

---

## Pertanyaan: Apakah mungkin membuat aplikasi maksimalkan jaringan di pedalaman? Prioritas aplikasi terdaftar seperti game toolbox; uji coba WhatsApp, Facebook, PUBG, Mobile Legends, TikTok, Chrome.

**Sangat mungkin. Bahkan ini bisa dikembangkan menjadi aplikasi khusus untuk daerah pedalaman yang memiliki sinyal lemah, internet lambat, dan bandwidth terbatas.**

Saya membayangkan konsepnya seperti **Game Turbo / Game Toolbox**, tetapi fungsinya lebih luas: mengatur prioritas jaringan berdasarkan aplikasi yang sedang digunakan.

Nama sementara: **SIGNAL PRIORITY – Network Manager**.

## 1. Konsep aplikasi


Aplikasi memberikan prioritas kepada aplikasi tertentu agar koneksi yang tersedia tidak dihabiskan aplikasi lain.

Contohnya:

- WhatsApp tetap bisa menerima pesan meskipun TikTok sedang berjalan.
- PUBG mendapatkan prioritas ketika dimainkan.
- Facebook tidak menghabiskan bandwidth saat tidak digunakan.
- Chrome tidak melakukan unduhan besar ketika WhatsApp sedang digunakan.

## 2. Daftar aplikasi untuk uji coba

Berikut rancangan prioritas awal:



**WhatsApp**

Prioritas tertinggi

Pesan, panggilan suara, notifikasi.

(P1)

---



**Facebook**

Feed dan media dibatasi saat komunikasi berlangsung.

(P3)

---



**PUBG Mobile**

Prioritas tinggi saat mode gaming aktif.

(P2)

---



**Mobile Legends**

Prioritas tinggi saat mode gaming aktif.

(P2)

---



**TikTok**

Batasi aktivitas latar belakang dan preload video.

(P4)

---



**Chrome**

Browsing normal, unduhan dibatasi ketika diperlukan.

(P3)

P1 sampai P4 adalah rancangan prioritas awal, bukan jaminan bahwa Android akan memberikan urutan QoS tersebut.

## 3. Fitur utama yang perlu dibuat

| Fitur | Fungsi |
|--------|--------|
| App Priority | Mengatur urutan prioritas aplikasi |
| Smart Bandwidth | Mengurangi penggunaan bandwidth aplikasi latar belakang |
| Communication Mode | Mengutamakan komunikasi |
| Gaming Mode | Mengutamakan trafik game |
| Background Control | Mengendalikan trafik latar belakang |
| Network Monitor | Memantau ping, jitter, packet loss dan kecepatan |
| Auto Signal Profile | Menyesuaikan profil berdasarkan kondisi jaringan |

## 4. Bagaimana cara kerjanya?

Ada beberapa tingkat implementasi Android.

**Metode A — Tanpa root**

(Paling cocok untuk MVP)

- Menggunakan Android VPNService lokal.
- Mengidentifikasi trafik berdasarkan aplikasi.
- Mengatur pembatasan atau pemblokiran trafik tertentu.
- Mengendalikan trafik latar belakang sebatas kemampuan Android.

Kekurangan: tidak bisa memaksa operator seluler memberikan prioritas paket data atau menjamin QoS aplikasi lain.

---

**Metode B — Integrasi sistem**

(Lebih kuat)

- Memanfaatkan fitur sistem Android.
- Memerlukan hak istimewa sistem atau dukungan vendor.
- Dapat mengatur kebijakan jaringan lebih dalam.

---

**Metode C — Root**

(Eksperimental)

- Pengaturan firewall dan traffic shaping lebih luas.
- Bisa menggunakan kebijakan jaringan tingkat kernel.
- Risiko keamanan dan kompatibilitas lebih tinggi.

**Catatan penting:** Tidak ada aplikasi yang bisa menciptakan bandwidth tambahan atau memperbaiki sinyal radio yang memang tidak tersedia. Tujuannya adalah menggunakan bandwidth yang ada secara lebih cerdas.

## 5. Rancangan mode komunikasi

Ini justru fitur yang menurut saya paling penting untuk daerah pedalaman.

**COMMUNICATION PRIORITY** (Mode utama)

# ON

Profil pengaturan jaringan

---

WhatsApp pesan (Utama)

WhatsApp panggilan suara (Utama)

WhatsApp video (Adaptif)

Facebook (Terbatas)

TikTok (Terbatas)

PUBG / Mobile Legends (Normal)

Chrome (Normal)

---

Ilustrasi rancangan antarmuka, bukan pengaturan jaringan yang sedang aktif.

## 6. Rencana pengujian

Saya menyarankan pengujian pada enam aplikasi tadi dengan kondisi jaringan yang sama:

1. Tanpa aplikasi optimizer.
2. Dengan aplikasi optimizer.
3. WhatsApp berjalan bersamaan dengan TikTok.
4. WhatsApp berjalan bersamaan dengan Facebook.
5. WhatsApp berjalan bersamaan dengan PUBG.
6. WhatsApp berjalan bersamaan dengan Mobile Legends.

Parameter yang diukur:

- Waktu pesan WhatsApp sampai.
- Kualitas panggilan suara.
- Ping game.
- Jitter.
- Packet loss.
- Penggunaan data setiap aplikasi.

Dengan begitu kita bisa membuktikan apakah aplikasi benar-benar membantu atau hanya memberikan tampilan seolah-olah jaringan lebih cepat.

---

## 7. Saya ingin menentukan arah pengembangan

Ada satu keputusan penting sebelum membuat spesifikasi untuk programmer.

**1. Bagaimana sistem prioritas bekerja?**

Otomatis: WhatsApp didahulukan ketika komunikasi berlangsung, game ketika bermain.

Selalu prioritaskan komunikasi, aplikasi lain menyesuaikan.

Pengguna memilih prioritas secara manual.

---

**2. Jaringan yang menjadi sasaran?**

Internet seluler 4G/5G

Wi-Fi

Keduanya

---

**3. Seberapa agresif pembatasannya?**

Hanya membatasi aktivitas latar belakang.

Mengurangi trafik aplikasi lain ketika jaringan sesak.

Memblokir aplikasi yang tidak diprioritaskan sementara.

[Kirim pilihan]

Saya ingin mengembangkan ini bukan sekadar aplikasi pengukur kecepatan internet, melainkan **pengelola alokasi bandwidth untuk smartphone Android di daerah dengan koneksi internet terbatas**.


---

## Pertanyaan: Mode manual, jaringan keduanya (Wi-Fi dan seluler), pembatasan strict. Spesifikasi teknis dan MVP Android.

# NETWORK PRIORITY

**Spesifikasi teknis dan MVP Android – versi 1.0**

Berdasarkan pilihan yang sudah ditetapkan, kita akan membangun aplikasi pengelola jaringan Android dengan tiga karakter utama:

- **Mode manual:** pengguna menentukan sendiri aplikasi yang diprioritaskan.
- **Jaringan keduanya:** mendukung Wi-Fi dan data seluler.
- **Pembatasan strict:** aplikasi yang tidak diprioritaskan dapat diblokir sementara ketika mode prioritas aktif.

Tujuan utamanya bukan memperbesar kekuatan sinyal, melainkan memastikan bandwidth yang terbatas digunakan oleh aplikasi yang benar-benar penting.

(Rancangan MVP ditetapkan)

## 1. Konsep operasional


Aplikasi memiliki satu tombol utama:

**START NETWORK PRIORITY**

Ketika diaktifkan:

1. Aplikasi membaca daftar aplikasi yang terpasang.
2. Pengguna memilih aplikasi prioritas.
3. Aplikasi yang tidak masuk daftar prioritas dibatasi atau diblokir sesuai kebijakan.
4. Pengguna bisa mengganti prioritas kapan saja.
5. Tombol STOP mengembalikan kebijakan jaringan normal.

Contoh penggunaan:

| Aplikasi | Kebijakan |
|--------|--------|
| WhatsApp | Diizinkan |
| Facebook | Diblokir |
| PUBG Mobile | Diizinkan |
| Mobile Legends | Diblokir |
| TikTok | Diblokir |
| Chrome | Diblokir |

Jika pengguna ingin bermain PUBG, cukup mengubah daftar izin tanpa harus mematikan seluruh sistem.

## 2. Arsitektur teknis Android

Saya merekomendasikan pengembangan menggunakan **Kotlin native Android**, bukan aplikasi web atau sekadar dashboard.

**NETWORK PRIORITY UI**

Dashboard, pemilihan aplikasi, profil dan kontrol

**PRIORITY ENGINE**

Daftar izin, aturan prioritas dan kebijakan strict

**VPN SERVICE / TRAFFIC FILTER**

Pemrosesan trafik berdasarkan aplikasi

**Wi-Fi**

Filter trafik

**Data seluler**

Filter trafik

Komponen teknis:

| Komponen | Teknologi |
|--------|--------|
| Bahasa | Kotlin |
| Tampilan | Jetpack Compose |
| Network engine | Android VpnService |
| Database | Room |
| Pengelolaan aplikasi | PackageManager |
| Background service | Foreground Service |
| Pengukuran jaringan | Android Connectivity APIs |
| Penyimpanan konfigurasi | DataStore |

**Hal teknis yang harus diperhatikan:** VPNService dapat menangkap trafik aplikasi, tetapi tidak otomatis memberikan hak untuk memblokir aplikasi lain. Implementasi strict harus mempunyai mekanisme identifikasi UID dan pemfilteran paket yang benar. Pada Android modern, API `getConnectionOwnerUid()` dapat membantu mengidentifikasi pemilik koneksi TCP/UDP, tetapi perlu pengujian kompatibilitas dan penanganan koneksi yang tidak teridentifikasi.

Karena itu saya tidak akan menjanjikan pemblokiran 100% sebelum pengujian pada perangkat sebenarnya.

## 3. Mekanisme strict: keputusan penting

Ada satu jebakan teknis yang perlu dihindari.

Android menyediakan:

- `addAllowedApplication()`
- `addDisallowedApplication()`

Namun aplikasi yang dikecualikan dari VPN **tetap bisa menggunakan internet secara langsung**. Jadi fitur tersebut bukan firewall pemblokir internet. 

Untuk strict mode, rancangan yang benar adalah:

1. Semua trafik diarahkan melalui VPN lokal.
2. Mesin filter mengidentifikasi aplikasi pemilik koneksi berdasarkan UID.
3. UID dicocokkan dengan daftar izin.
4. Trafik aplikasi yang tidak diizinkan dijatuhkan (drop).
5. Trafik aplikasi yang diizinkan diteruskan.

Android menyediakan `getConnectionOwnerUid()` mulai API 29 untuk membantu identifikasi koneksi TCP dan UDP. Ada kondisi ketika UID tidak bisa ditemukan, sehingga harus ada penanganan khusus. 

**Aturan keselamatan:** aplikasi sistem penting, DNS, layanan telepon, dan komponen yang dibutuhkan untuk menjaga VPN tetap berjalan tidak boleh diblokir sembarangan. Harus ada tombol darurat untuk menghentikan filter.

Untuk MVP, strict mode harus diuji bertahap. Jangan langsung menjanjikan semua protokol dan semua aplikasi terblokir sempurna.

## 4. Rancangan layar aplikasi

**NETWORK PRIORITY** (MVP UI)

NETWORK PROTECTION

# STOPPED

[START PRIORITY]

Network Wi-Fi / Cellular

Policy STRICT

Allowed apps 2 / 6

**Daftar aplikasi**

Ilustrasi rancangan layar. Status dan daftar ini bukan firewall aktif.

Menu utama yang akan disediakan:

- Dashboard
- App Priority
- Network Monitor
- Connection Log
- Settings
- Emergency Stop

## 5. Spesifikasi fitur MVP

| Fitur | Target versi 1 |
|--------|--------|
| Deteksi aplikasi terpasang | Wajib |
| Pilih aplikasi prioritas | Wajib |
| Allow / Block manual | Wajib |
| VPN lokal | Wajib |
| Wi-Fi dan seluler | Wajib |
| Strict filtering | Wajib, bertahap |
| Log trafik per aplikasi | Wajib |
| Pengukuran ping | Wajib |
| Statistik pemakaian data | Wajib |
| Pengaturan bandwidth per aplikasi | Versi berikutnya |
| Auto switching prioritas | Versi berikutnya |

## 6. Skenario pengujian MVP

Pengujian harus menggunakan jaringan Wi-Fi dan seluler secara terpisah.

| Pengujian | Hasil yang diharapkan |
|--------|--------|
| WhatsApp ALLOW | Pesan tetap berjalan |
| TikTok BLOCK | Tidak bisa mengakses internet |
| PUBG ALLOW | Game tetap terhubung |
| Facebook BLOCK | Feed tidak dapat dimuat |
| Chrome ALLOW | Browsing berjalan |
| Ganti Wi-Fi ke seluler | Filter tetap aktif |
| Ganti daftar prioritas | Aturan diperbarui |
| VPN terputus | Muncul peringatan dan status proteksi |

Pengukuran dilakukan sebelum dan sesudah menggunakan aplikasi.

Target pengujian:

- Packet loss.
- Latensi dan jitter.
- Keberhasilan koneksi.
- Konsumsi data.
- Konsumsi baterai.
- Keberhasilan pemblokiran.

## 7. Struktur proyek untuk programmer



```text
NetworkPriority/
│
├── app/
│   ├── ui/
│   │   ├── Dashboard
│   │   ├── AppSelection
│   │   ├── NetworkMonitor
│   │   └── Settings
│   │
│   ├── engine/
│   │   ├── PriorityManager
│   │   ├── TrafficFilter
│   │   ├── UidResolver
│   │   └── PacketProcessor
│   │
│   ├── vpn/
│   │   ├── PriorityVpnService
│   │   ├── TunInterface
│   │   └── NetworkController
│   │
│   ├── database/
│   │   ├── AppRepository
│   │   └── PriorityDatabase
│   │
│   └── monitor/
│       ├── PingMonitor
│       ├── TrafficLogger
│       └── ConnectionMonitor
│
└── AndroidManifest.xml
```



## 8. Batasan yang harus diketahui

Ada empat hal penting:

1. Android umumnya hanya mengizinkan satu VPN aktif per profil pengguna. Artinya Network Priority tidak bisa bersamaan menggunakan aplikasi VPN seperti 1.1.1.1 WARP.
2. Strict filtering berbeda dengan bandwidth prioritization. Pemblokiran aplikasi lain mengurangi persaingan trafik, tetapi belum menjamin WhatsApp memperoleh bandwidth tertentu.
3. Beberapa aplikasi menggunakan koneksi bersama, layanan sistem, atau protokol yang memerlukan penanganan khusus.
4. HyperOS bisa membatasi aktivitas background service. Pengujian harus mencakup kondisi layar mati dan penghematan baterai.

Referensi teknis: .

## 9. Tahapan pengembangan

1. **Tahap 1 – App Manager**
   
   Membaca aplikasi terpasang, memilih aplikasi, dan menyimpan daftar prioritas.
2. **Tahap 2 – VPN Engine**
   
   Membuat VPN lokal, menangkap trafik, dan mengidentifikasi UID.
3. **Tahap 3 – Strict Firewall**
   
   Mengizinkan atau menjatuhkan trafik berdasarkan daftar prioritas.
4. **Tahap 4 – Network Monitor**
   
   Statistik ping, jitter, packet loss dan pemakaian data.
5. **Tahap 5 – Field Testing**
   
   Pengujian Wi-Fi, 4G, sinyal lemah, perpindahan jaringan dan baterai.

---

## 10. Satu keputusan terakhir sebelum kode dibuat

Saya ingin memastikan arah aplikasi ini tidak salah sejak awal.

**Apakah aplikasi harus benar-benar memutus internet aplikasi yang tidak dipilih, atau cukup membatasi aplikasi tersebut agar tidak menghabiskan bandwidth?**

**A. BLOKIR TOTAL**

Aplikasi yang tidak dipilih sama sekali tidak boleh menggunakan internet selama mode aktif.

**B. PEMBATASAN BANDWIDTH**

Aplikasi lain tetap bisa digunakan, tetapi trafiknya dibatasi agar komunikasi lebih lancar.

**C. HYBRID**

Aplikasi tertentu diblokir total, aplikasi lainnya dibatasi kecepatannya.

[Tetapkan kebijakan MVP]

**Rekomendasi saya: C (Hybrid).** Ini memberikan kontrol paling fleksibel untuk kondisi internet pedalaman. Namun mesin pembatas kecepatan membutuhkan traffic shaping tambahan, bukan sekadar firewall.

Target perangkat uji pertama bisa menggunakan POCO X7 dengan HyperOS 3 yang pernah Anda sebutkan.


---

## Pertanyaan: Jaringan 3G atau bahkan HSDPA.

Justru itu target utama aplikasi **NETWORK PRIORITY**: jaringan yang sangat terbatas, termasuk 3G, HSDPA/HSPA, bahkan EDGE jika masih tersedia.

Kita perlu mengubah strategi optimasinya. Bukan sekadar memblokir aplikasi, tetapi menghemat setiap byte data dan mengurangi persaingan koneksi.

## 1. Target kondisi jaringan

| Jaringan | Kondisi | Strategi |
|--------|--------|--------|
| EDGE (2G) | Sangat lambat | Komunikasi teks |
| 3G | Terbatas | Prioritas komunikasi |
| HSDPA | Lambat–menengah | Komunikasi dan browsing ringan |
| HSPA+ | Menengah | Komunikasi dan game |
| 4G | Lebih baik | Semua aplikasi sesuai prioritas |
| Wi-Fi lemah | Bervariasi | Filter berdasarkan kondisi |

## 2. Fitur khusus jaringan pedalaman

## Rural Network Mode

(Fitur utama baru)

**WhatsApp** (Prioritas utama)

**Facebook** (Hemat data)

**PUBG / Mobile Legends** (Sesuai pilihan)

**TikTok** (Blokir video otomatis)

**Chrome** (Mode hemat)

---

**Fitur penghematan**

- Blokir trafik aplikasi yang tidak dipilih.
- Kurangi koneksi latar belakang.
- Hindari unduhan otomatis.
- Prioritaskan koneksi kecil dan interaktif.
- Pantau packet loss dan kestabilan koneksi.

## 3. Hal penting: prioritas paket jaringan

Ada perbedaan antara dua jenis optimasi:

- **Bandwidth management:** mengurangi penggunaan data aplikasi lain.
- **Latency management:** mengurangi antrean paket agar komunikasi lebih responsif.

Untuk jaringan 3G/HSDPA, keduanya penting. Bahkan ketika kecepatan internet masih tersedia, antrean paket dan packet loss bisa membuat WhatsApp atau game terasa macet.

## 4. Saya ingin menetapkan sasaran optimasi

**1. Prioritas utama ketika sinyal sangat lemah**

WhatsApp pesan dan panggilan

Semua komunikasi (WhatsApp dan aplikasi lain)

Tetap mengikuti pilihan manual pengguna

---

**2. Perlakuan video TikTok dan Facebook**

Blokir total ketika Rural Mode aktif

Tetap bisa digunakan dengan pembatasan

Ikuti pilihan manual

---

**3. Bagaimana dengan game?**

Manual, pengguna memilih game prioritas

Game otomatis dikalahkan komunikasi

Mode game eksklusif, komunikasi tetap diizinkan

[Tetapkan konfigurasi]

**Satu prinsip desain:** aplikasi harus membuat internet yang sedikit tetap berguna, bukan sekadar menunjukkan angka kecepatan yang lebih tinggi.


---

## Pertanyaan: Kebijakan optimasi 3G/HSDPA: prioritas, video, game manual. Spesifikasi mesin optimasi.

# NETWORK PRIORITY – Spesifikasi Mesin Optimasi v1.1

(Kebijakan dikunci) (Target 3G / HSDPA / HSPA+)

Kita tetapkan bahwa aplikasi tidak boleh mengambil keputusan sepihak mengenai aplikasi mana yang penting.

**Semua prioritas berada di tangan pengguna.**

Artinya:

- WhatsApp tidak otomatis selalu menang.
- TikTok tidak otomatis diblokir.
- Facebook tidak otomatis dibatasi.
- PUBG dan Mobile Legends tidak otomatis dimatikan.
- Pengguna mengatur sendiri ALLOW, BLOCK, dan prioritas.

Mesin optimasi hanya menjalankan kebijakan yang ditentukan pengguna.

## 1. Arsitektur mesin optimasi

**NETWORK PRIORITY CONTROLLER**

Pengaturan manual pengguna

**App Policy**

ALLOW / BLOCK

**Priority Queue**

P1 – P6

**Video Policy**

Manual

**Gaming Policy**

Manual

**TRAFFIC ENGINE**

Filter · Queue · Rate Control · Logging

**NETWORK OUTPUT**

3G · HSDPA · HSPA+ · 4G · Wi-Fi

## 2. Empat mesin utama

### A. Application Policy Engine

Mengelola aplikasi berdasarkan UID Android.

Setiap aplikasi memiliki tiga pengaturan:

| Pengaturan | Fungsi |
|--------|--------|
| ALLOW | Boleh mengakses internet |
| BLOCK | Tidak boleh mengakses internet |
| PRIORITY | Urutan pelayanan trafik |

Prioritas tidak boleh disamakan dengan izin akses. Aplikasi berprioritas rendah yang berstatus ALLOW tetap bisa digunakan.

### B. Traffic Queue Engine

Membagi trafik ke beberapa antrean.

| Queue | Kegunaan |
|--------|--------|
| Q1 | Paket interaktif dan komunikasi |
| Q2 | Game |
| Q3 | Browsing |
| Q4 | Media dan unduhan |

Urutan Q1–Q4 merupakan konfigurasi awal, bukan keputusan otomatis bahwa WhatsApp selalu menjadi Q1.

Mesin ini menggunakan scheduler seperti Weighted Fair Queuing (WFQ) atau Deficit Round Robin (DRR), agar trafik tidak menumpuk pada satu aplikasi.

### C. Bandwidth Control Engine

Fungsi:

- Mengatur batas kecepatan per aplikasi.
- Membatasi trafik unduhan.
- Mengatur kapasitas setiap antrean.
- Mencegah aplikasi besar memenuhi seluruh kapasitas koneksi.

Penting: pembatasan harus menggunakan estimasi bandwidth aktual, bukan angka kecepatan maksimum jaringan 3G.

### D. Network Quality Monitor

Memantau:

- Ping.
- Jitter.
- Packet loss.
- Throughput.
- Perubahan jenis jaringan.
- Koneksi Wi-Fi dan seluler.

Mesin ini hanya memberikan informasi dan rekomendasi. Tidak mengubah pilihan manual pengguna.

## 3. Mesin optimasi khusus 3G/HSDPA

Ini bagian terpenting dari proyek.

Jaringan pedalaman memiliki karakteristik:

- Bandwidth tidak stabil.
- Latensi relatif tinggi.
- Packet loss bisa meningkat.
- Kecepatan upload sering lebih terbatas daripada download.
- Koneksi bisa berubah antara HSPA, HSPA+ dan 3G.

Karena itu mesin harus memiliki fitur berikut.

| Fitur | Cara kerja |
|--------|--------|
| Adaptive Rate Control | Menyesuaikan batas trafik dengan kapasitas terukur |
| Queue Management | Menghindari antrean paket terlalu panjang |
| Burst Control | Mengendalikan lonjakan unduhan |
| Packet Scheduling | Membagi kesempatan pengiriman paket |
| Idle Detection | Mendeteksi aplikasi yang tidak aktif |
| Connection Recovery | Memulihkan forwarding ketika koneksi berubah |

**Teknologi yang saya rekomendasikan:**

- Linux traffic control (konsep HTB dan FQ-CoDel) sebagai referensi algoritma.
- DRR untuk pembagian trafik antaraplikasi.
- Kotlin untuk pengelolaan kebijakan.
- Native C/C++ untuk pemrosesan paket jika dibutuhkan.

Perlu dicatat, Android `VpnService` tidak otomatis memberikan akses ke Linux `tc` pada interface modem. Karena itu implementasi awal menggunakan scheduler di dalam mesin forwarding VPN sendiri.

## 4. Contoh pembagian bandwidth

Misalnya kapasitas aktual jaringan hanya 256 Kbps.

**Simulasi kapasitas jaringan**

# 256 Kbps

Angka ilustrasi untuk pengujian, bukan kecepatan jaringan yang dijamin.

Komunikasi

**35%**

Game

**25%**

Browsing

**20%**

Media

**10%**

Cadangan

**10%**

Namun pembagian statis seperti ini bukan pilihan terbaik. Ketika komunikasi tidak digunakan, kapasitasnya sebaiknya dapat dipinjam aplikasi lain.

Saya merekomendasikan **Dynamic Weighted Fair Queueing**: setiap aplikasi mendapatkan bobot berdasarkan pengaturan pengguna, tetapi kapasitas yang sedang tidak digunakan dapat dimanfaatkan aplikasi lain.

## 5. Perlakuan setiap aplikasi

| Aplikasi | Kontrol yang disediakan |
|--------|--------|
| WhatsApp | Pesan, panggilan, media |
| Facebook | Feed, gambar, video |
| PUBG | Trafik game |
| Mobile Legends | Trafik game |
| TikTok | Video dan aktivitas latar belakang |
| Chrome | Browsing dan unduhan |

Ada batas teknis penting: VPN lokal umumnya mengklasifikasikan trafik per aplikasi, bukan selalu per fitur di dalam aplikasi.

Contohnya, membedakan pesan WhatsApp dari video WhatsApp memerlukan klasifikasi trafik tambahan. Karena banyak aplikasi menggunakan HTTPS terenkripsi, tidak semua jenis konten dapat dikenali secara andal.

Untuk MVP, kontrol utama dilakukan per aplikasi. Kontrol per jenis konten menjadi eksperimen lanjutan.

## 6. Pengamanan dan kompatibilitas Android

Untuk perangkat seperti POCO X7 / HyperOS 3, kita harus memperhatikan:

- VPN lokal hanya boleh aktif setelah persetujuan pengguna.
- Jika jaringan berpindah dari Wi-Fi ke seluler, forwarding harus tetap berjalan.
- Jika VPN mati, pengguna harus bisa segera mengembalikan internet normal.
- DNS harus tetap berfungsi.
- IPv4 dan IPv6 harus ditangani.
- Hindari pemrosesan paket berat yang menghabiskan baterai.

Android menyediakan `ConnectivityManager.NetworkCallback` untuk mendeteksi perubahan jaringan dan `NetworkCapabilities` untuk memperoleh estimasi bandwidth serta jenis transport. 

Satu koreksi teknis penting untuk programmer: statistik UID dari `TrafficStats` pada Android modern dibatasi untuk UID aplikasi pemanggil. Jangan menjadikan API tersebut satu-satunya sumber statistik aplikasi lain. 

## 7. Urutan pengerjaan MVP

| Tahap | Hasil |
|--------|--------|
| 1 | Aplikasi terpasang terdeteksi |
| 2 | Pengaturan ALLOW/BLOCK |
| 3 | Prioritas manual P1–P6 |
| 4 | VPN lokal dan packet forwarding |
| 5 | Firewall berdasarkan UID |
| 6 | Scheduler dan bandwidth shaping |
| 7 | Monitor jaringan |
| 8 | Pengujian 3G/HSDPA |

Dokumentasi dasar:  dan .

## 8. Parameter pengujian pertama

Berikut rancangan pengujian yang bisa digunakan programmer:

**Rural Network Test Profile**

Bandwidth simulasi **64–512 Kbps**

Latency simulasi **150–600 ms**

Packet loss **0–10%**

Jenis koneksi **3G / HSDPA**

Rentang pengujian buatan, bukan klaim karakteristik semua jaringan 3G.

Target kelulusan:

- Aplikasi yang diblokir tidak dapat mengakses jaringan melalui VPN.
- Aplikasi yang diizinkan tetap dapat terhubung.
- Tidak terjadi kebocoran trafik yang tidak diinginkan.
- Tidak terjadi putus koneksi saat Wi-Fi berganti ke seluler.
- Pengaturan dapat diubah tanpa memulai ulang ponsel.

---

## 9. Keputusan desain yang saya sarankan untuk dikunci

Saya menyarankan satu prinsip tambahan: **pengguna bisa membuat beberapa profil prioritas.**

Contoh:

**PROFIL JARINGAN** (Manual)

**Profil 1 – Komunikasi**

WhatsApp, Chrome

**Profil 2 – Gaming**

PUBG, Mobile Legends, WhatsApp

**Profil 3 – Hemat Internet**

Hanya aplikasi pilihan pengguna

Dengan cara ini, pengguna tidak perlu mengatur ulang enam aplikasi setiap kali berganti kebutuhan.

**Arah akhirnya:** Network Priority harus menjadi traffic manager Android yang benar-benar bekerja pada kondisi jaringan buruk, bukan aplikasi pengubah DNS atau sekadar pengukur ping.

Tahap berikutnya adalah membuat starter project Kotlin, kemudian membangun mesin forwarding dan firewall sebagai inti produk.


---

## Pertanyaan: Harus punya pipeline profile: berdasarkan jaringan saat ini, speed test pasif dari TX/RX, urutan aplikasi, tipe data (media vs chat/JSON).

Setuju. Ini akan mengubah Network Priority dari sekadar firewall aplikasi menjadi **Adaptive Network Traffic Manager**.

Saya akan menetapkan empat sumber keputusan yang bekerja bersama:

1. **Network Pipeline Profile** — menyesuaikan mesin berdasarkan jaringan yang sedang digunakan.
2. **Passive Speed Estimator** — mengukur kapasitas aktual dari TX/RX ketika komunikasi berlangsung, tanpa harus terus-menerus menjalankan speed test.
3. **Application Priority** — menentukan urutan pelayanan trafik berdasarkan pilihan pengguna.
4. **Traffic Type Detection** — membedakan chat, JSON/API, media, unduhan dan trafik game jika dapat diidentifikasi.

Ada satu prinsip penting: mesin tidak boleh menganggap setiap perubahan kecepatan sebagai perubahan kapasitas jaringan. TX/RX yang kecil bisa berarti aplikasi sedang idle, bukan jaringan sedang lambat.

# 1. Arsitektur Adaptive Pipeline

**NETWORK INPUT**

Wi-Fi · EDGE · 3G · HSDPA · HSPA+ · LTE

**Network Detector**

Jenis jaringan dan perubahan koneksi

**Passive Speed**

TX/RX, RTT, loss

**App Priority**

Urutan manual

**Traffic Classifier**

Chat, API, media, game

**PIPELINE PROFILE ENGINE**

Memilih konfigurasi forwarding, queue dan shaping

**TRAFFIC SCHEDULER**

Per aplikasi × per tipe trafik × per kondisi jaringan

# 2. Pipeline Profile berdasarkan jaringan saat ini

Profile tidak hanya berdasarkan nama jaringan, tetapi juga kondisi aktual.

| Kondisi | Pipeline |
|--------|--------|
| EDGE / 2G | Ultra Low Bandwidth |
| 3G | Low Bandwidth |
| HSDPA | Adaptive Low Latency |
| HSPA+ | Balanced Traffic |
| LTE / 4G | High Throughput |
| Wi-Fi lemah | Adaptive Wi-Fi |
| Wi-Fi stabil | Normal Throughput |

Contoh aturan:

- HSDPA dengan RTT tinggi: kurangi antrean dan prioritaskan paket interaktif.
- HSDPA dengan throughput rendah: batasi trafik media.
- Wi-Fi stabil: izinkan throughput lebih besar.
- Berpindah dari HSDPA ke 4G: ganti pipeline tanpa menghapus prioritas pengguna.

**Penting:** teknologi radio adalah petunjuk awal, bukan satu-satunya penentu. HSDPA yang padat bisa lebih buruk daripada Wi-Fi lambat yang stabil.

# 3. Passive Speed Estimator – tanpa speed test aktif

Ini salah satu fitur terpenting.

Aplikasi tidak perlu terus-menerus mengunduh file untuk mengetahui kecepatan. Mesin mengamati trafik yang memang sedang digunakan.

### Data yang dikumpulkan

| Parameter | Sumber |
|--------|--------|
| TX bytes/sec | Trafik keluar |
| RX bytes/sec | Trafik masuk |
| RTT | Pengukuran waktu respons |
| Jitter | Variasi RTT |
| Packet loss | Pengamatan kegagalan dan respons |
| Active connections | Koneksi yang sedang berjalan |
| Queue delay | Waktu tunggu paket dalam mesin |

Perhitungan dasar:

\[
TX=\frac{\Delta TX_{bytes}\times8}{\Delta t}
\]

\[
RX=\frac{\Delta RX_{bytes}\times8}{\Delta t}
\]

Hasilnya adalah bitrate aktual dalam bit per detik.

### Logika estimator

Mesin harus membedakan tiga kondisi:

- **Idle:** tidak ada komunikasi. Kapasitas tidak diketahui.
- **Active:** komunikasi berlangsung. Kapasitas dan throughput mulai diamati.
- **Congested:** throughput tidak bertambah, sementara RTT atau antrean meningkat.

Jangan menggunakan TX/RX saja sebagai ukuran maksimum bandwidth. TX/RX hanya menunjukkan pemakaian aktual.

Saya menyarankan estimator menggunakan:

- EWMA untuk kecepatan rata-rata.
- Percentile untuk RTT.
- Sliding window untuk perubahan kondisi.
- Confidence score untuk menentukan apakah hasil pengukuran cukup dapat dipercaya.

Contoh:

**PASSIVE NETWORK MONITOR**

RX aktual

# 42.8

Kbps

TX aktual

# 8.4

Kbps

RTT

# 185

ms

---

Network state (ACTIVE)

Estimated capacity **Belum tervalidasi**

Measurement confidence **Sedang**

Contoh tampilan dengan angka simulasi, bukan hasil pengukuran perangkat.

Untuk memperkirakan kapasitas tersedia, mesin perlu mengamati respons jaringan terhadap perubahan beban. Salah satu pendekatan adalah memantau RTT ketika trafik bertambah dan berkurang, kemudian mengestimasi kapasitas tanpa membuat speed test khusus.

# 4. Application Priority Engine

Prioritas aplikasi harus tetap manual.

Contoh:

| Urutan | Aplikasi | Status |
|--------|--------|--------|
| 1 | WhatsApp | Allow |
| 2 | Chrome | Allow |
| 3 | Mobile Legends | Allow |
| 4 | PUBG | Allow |
| 5 | Facebook | Block |
| 6 | TikTok | Block |

Jika beberapa aplikasi aktif bersamaan, scheduler melayani berdasarkan urutan tersebut.

Namun, saya menyarankan menggunakan *weighted scheduling*, bukan strict priority tanpa batas. Kalau tidak, aplikasi urutan keenam bisa tidak mendapatkan kesempatan sama sekali.

Rancangan:

- P1: bobot tertinggi.
- P2: bobot tinggi.
- P3–P4: bobot menengah.
- P5–P6: bobot lebih rendah.
- BLOCK: seluruh trafik aplikasi ditolak.

Bobot tetap dapat diubah pengguna.

# 5. Traffic Type Detection – chat, JSON, media

Ini fitur yang menarik, tetapi perlu dirancang dengan jujur terhadap batasan enkripsi.

**Traffic Classification**

**CHAT / SIGNALING**

Pesan kecil, kontrol, koneksi interaktif

(Class A)

---

**JSON / API**

Request dan response aplikasi

(Class B)

---

**MEDIA**

Foto, video, audio dan streaming

(Class C)

---

**DOWNLOAD / BULK**

Unduhan dan transfer data besar

(Class D)

---

**GAME / REALTIME**

Update posisi, kontrol dan sinkronisasi

(Class E)

### Bagaimana mendeteksinya?

Ada beberapa lapisan:

1. **Application UID:** mengetahui aplikasi pemilik trafik.
2. **Endpoint:** IP tujuan, port, dan informasi protokol.
3. **Packet metadata:** ukuran paket, arah dan pola waktu.
4. **Protocol identification:** mengenali protokol yang tidak terenkripsi atau metadata yang masih tersedia.
5. **Flow behavior:** memperkirakan pola komunikasi berdasarkan karakteristik aliran paket.

Batasan yang wajib dipahami:

- HTTPS mengenkripsi isi JSON.
- TLS mengenkripsi HTTP request dan response.
- QUIC/HTTP3 juga mengenkripsi sebagian besar informasi aplikasi.
- Ukuran paket kecil tidak otomatis berarti chat.
- Paket besar tidak otomatis berarti video.

Jadi, kita dapat membuat *probabilistic classifier*, tetapi tidak boleh mengklaim bisa membaca semua isi komunikasi.

**Keputusan desain:** jika klasifikasi tidak yakin, masukkan ke kategori UNKNOWN dan gunakan kebijakan prioritas aplikasi, bukan menebak bahwa trafik tersebut adalah media atau chat.

# 6. Penggabungan empat mesin keputusan

Inilah bagian inti: semua mesin tidak boleh bekerja sendiri-sendiri.

Urutan keputusan:

1. Periksa apakah aplikasi berstatus ALLOW atau BLOCK.
2. Jika BLOCK, hentikan trafik.
3. Jika ALLOW, periksa urutan prioritas aplikasi.
4. Identifikasi jenis trafik jika memungkinkan.
5. Periksa kondisi jaringan saat ini.
6. Tentukan queue, bobot dan batas kecepatan.
7. Kirim paket melalui scheduler.

Contoh kebijakan:

| Aplikasi | Jenis data | Tindakan |
|--------|--------|--------|
| WhatsApp | Chat | Prioritas tinggi |
| WhatsApp | Media | Prioritas lebih rendah |
| Chrome | JSON/API | Mengikuti prioritas Chrome |
| Chrome | Download | Pembatasan sesuai profil |
| TikTok | Video | Mengikuti kebijakan TikTok |
| PUBG | Game | Mengikuti prioritas PUBG |

Pengguna tetap memiliki kendali akhir. Pengaturan jenis trafik bisa dioverride secara manual.

# 7. Spesifikasi algoritma untuk programmer

Berikut pseudocode mesin utamanya:



```kotlin
fun processPacket(flow: Flow): Decision {

    val app = uidResolver.resolve(flow)

    if (app == null) {
        return unknownFlowPolicy()
    }

    val policy = appPolicy.get(app.uid)

    if (policy.access == BLOCK) {
        return DROP
    }

    val trafficType = classifier.classify(
        app.uid,
        flow.metadata
    )

    val network = networkMonitor.currentProfile()

    val queue = scheduler.selectQueue(
        app.priority,
        trafficType,
        network
    )

    val rate = rateController.calculate(
        queue,
        network.capacityEstimate
    )

    return FORWARD(queue, rate)
}
```



Catatan: ini kerangka algoritma, bukan kode produksi. Implementasi harus menangani koneksi TCP, UDP, DNS, IPv4, IPv6, fragmentasi, MTU, retransmission, serta kegagalan identifikasi UID.

## 8. Struktur modul baru



```text
NetworkPriority/
│
├── network/
│   ├── NetworkDetector.kt
│   ├── NetworkProfile.kt
│   └── ConnectivityMonitor.kt
│
├── estimator/
│   ├── PassiveSpeedEstimator.kt
│   ├── ThroughputMonitor.kt
│   ├── RttEstimator.kt
│   ├── JitterEstimator.kt
│   └── ConfidenceCalculator.kt
│
├── priority/
│   ├── ApplicationPriority.kt
│   ├── PriorityPolicy.kt
│   └── PriorityScheduler.kt
│
├── classifier/
│   ├── TrafficClassifier.kt
│   ├── ProtocolDetector.kt
│   ├── FlowAnalyzer.kt
│   └── UnknownTrafficHandler.kt
│
├── pipeline/
│   ├── PipelineManager.kt
│   ├── PipelineSelector.kt
│   ├── AdaptiveQueue.kt
│   └── RateController.kt
│
└── vpn/
    ├── PriorityVpnService.kt
    ├── PacketForwarder.kt
    └── FirewallEngine.kt
```



# 9. Target pengujian yang harus lulus

| Pengujian | Kriteria |
|--------|--------|
| Berpindah 3G ke HSDPA | Pipeline berubah |
| Bandwidth turun | Rate controller menyesuaikan |
| Tidak ada trafik | Estimator menyatakan idle |
| WhatsApp dan TikTok aktif | Prioritas sesuai aturan |
| Chat dan media terdeteksi | Klasifikasi sesuai confidence |
| Trafik tidak dikenal | Tidak salah klasifikasi |
| Wi-Fi ke seluler | Tidak kehilangan konfigurasi |
| VPN terhenti | Emergency recovery bekerja |

---

# 10. Satu fitur tambahan yang sangat saya rekomendasikan

**Pipeline Profile Learning.**

Aplikasi menyimpan karakteristik jaringan yang pernah digunakan.

Misalnya:

- Profil HSDPA lokasi A.
- Profil 3G lokasi B.
- Profil Wi-Fi lokasi C.

Setiap profil menyimpan hasil pengamatan throughput, RTT, jitter, packet loss dan keberhasilan koneksi. Data ini digunakan sebagai baseline, bukan dianggap sebagai kapasitas jaringan permanen.

Dengan demikian, ketika pengguna kembali ke jaringan yang pernah dikenali, mesin bisa memulai dengan konfigurasi yang lebih sesuai.

## Keputusan desain final

(NETWORK PRIORITY v1.2)

- Pipeline berdasarkan jaringan aktual.
- Passive TX/RX speed estimator.
- Prioritas aplikasi manual.
- Klasifikasi chat, JSON/API, media, game dan bulk.
- Confidence-based traffic classification.
- Adaptive weighted scheduler.
- Learning berdasarkan karakteristik jaringan.
- Wi-Fi dan seluler.
- Strict firewall dengan emergency recovery.

**Saran saya:** jangan langsung membuat semua fitur sekaligus. Bangun terlebih dahulu tiga fondasi yang harus benar: VPN forwarding, passive estimator, dan application priority scheduler. Setelah ketiganya stabil, baru masukkan classifier dan pipeline learning.

Itulah fondasi yang akan membedakan Network Priority dari aplikasi Game Booster biasa.

