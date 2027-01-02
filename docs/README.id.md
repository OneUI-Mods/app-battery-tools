# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | **Bahasa Indonesia** | [Türkçe](README.tr.md) | [Español](README.es.md)

Instalasi memerlukan perangkat `arm64-v8a` yang menjalankan Android 15 (API 35) atau lebih baru.

Modul Vector / Xposed untuk mengurangi konsumsi baterai dan memori yang tidak perlu pada aplikasi terpilih. App Battery Tools `v0.9.28` mendukung Android 15 hingga 17 (targetSdk 37), libxposed API 102, serta lokalisasi penuh dalam 10 bahasa.

Anda dapat memasang atau memperbarui rilis stabil melalui [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) atau [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest).

## Mulai otomatis setelah perangkat menyala

Mulai otomatis setelah perangkat menyala dapat diaktifkan atau dinonaktifkan di pengaturan. Nilai bawaannya aktif bila belum ada pilihan yang tersimpan; pilihan nonaktif yang sudah disimpan tetap dipertahankan. Mulai otomatis hanya memulihkan perilaku yang telah dikonfigurasi dan tidak menimpa sakelar utama, izin, maupun pembatasan saat layar terkunci. Sakelarnya tersedia di tab **Tentang**. Meski dinonaktifkan, persiapan sesuai permintaan tetap tersedia saat aplikasi yang didukung dibuka. Persiapan data pengaturan menunggu kunci layar dibuka pertama kali dan tidak menambahkan layanan residen atau polling berkala.

## Pembukaan kunci pertama setelah boot

Inisialisasi hook yang memerlukan pengaturan atau hasil analisis tersimpan akan menunggu pembukaan kunci pengguna pertama setelah perangkat menyala. Penguncian layar biasa berikutnya tidak mengulangi inisialisasi. Perilaku penghematan daya dan keamanan layar mati yang ada tetap dipertahankan. Pengiriman status buka kunci bersifat berbasis peristiwa (event-driven), tanpa polling atau layanan residen baru.

## Fitur yang didukung (43 aplikasi dan komponen)

| Aplikasi atau komponen | Perilaku yang dapat dialihkan secara terpisah |
| --- | --- |
| Penyesuaian layar Samsung | Memungkinkan thread tunggu khusus masuk ke status diam (idle) setelah kamera digunakan tanpa bergantung pada garbage collection (GC) |
| Hubungkan ke Windows (Link to Windows) | Berbagi basis data beacon, melepaskan klien yang tertinggal setelah handoff gagal, membebaskan thread Nano dan soket UDP yang masih terbuka setelah terputus, membersihkan kandidat tak terpakai, memblokir tugas diagnostik, menyimpan cache status mode Dua Ponsel dan pemeriksaan fitur Samsung MDX, serta membatasi pemindaian penuh penyimpanan eksternal |
| Keikyu App (京急アプリ) | Menghentikan dua alarm berkala SDK pemasaran yang memeriksa perubahan izin dan menjadwalkan ulang alarm |
| Home Assistant | Mengubah pembaruan lokasi latar belakang menjadi setiap 5 menit (minimal 1 menit) dengan perpindahan minimal 50 m. Pengelompokan (batching) dapat menunda pembaruan hingga 15 menit. Peristiwa zona, mode akurasi tinggi, dan permintaan satu kali tetap mengikuti pengaturan aslinya |
| Govee Home | Menghentikan pencarian BLE saat tidak terhubung ke Wi-Fi dan melanjutkannya saat tersambung kembali |
| Sesame (セサミ) | Menjeda pemindaian BLE saat aplikasi tidak terlihat atau layar mati, serta secara terpisah saat Wi-Fi terputus. Pemblokiran permanen juga berlaku saat aplikasi terlihat (nonaktif secara default). Membersihkan cache GPU dan glif 1,5 detik setelah semua jendela disembunyikan. Memperkecil ruang kosong setinggi 500 px dan 400 px di halaman web setelan perangkat menjadi 16 px (aktif secara default) |
| Earpiece EQ | Menggunakan kembali hasil perhitungan untuk ID perangkat keluaran yang sama dan ekspresi reguler validasi |
| ECOVACS HOME | Melepaskan multicast lock khusus setelah pengontrol Matter berhenti dan mengambilnya kembali saat digunakan lagi |
| Weathernews | Menghentikan pengatur waktu berkala lama saat WxBeacon2 dimatikan atau intervalnya diubah |
| SmartThings | Mengembalikan lock khusus saat awal pencarian mDNS terganggu sebelum proses pembersihan mengambil alih |
| Tapo | Mengembalikan referensi lock yang diambil oleh panggilan pencarian Matter ketika inisialisasi gagal secara sinkron |
| Simeji | Menonaktifkan pendaftaran monitor ANR 500 md milik SDK diagnostik, serta membebaskan GPU, glif, buffer offscreen, cache gambar yang tidak terpakai, dan native heap bebas setelah papan ketik disembunyikan (termasuk transisi IME berbasis Insets) |
| Multiple Picture Wallpaper | Membebaskan cache GPU dan native heap bebas setelah semua mesin wallpaper tersembunyi selama 4 detik, serta memangkas memori scratch GPU yang dapat dibersihkan dan native heap bebas setelah 5 detik diam saat terlihat tanpa mengganggu tekstur wallpaper aktif |
| Dynamic Island (mtisland) | Memuat ikon aplikasi hanya saat digambar, membatasi cache memori gambar hingga 16 MB, dan melepaskan buffer scratch GPU saat diam |
| Galaxy Store | Menghentikan video banner beranda dan melepaskan dekodernya saat toko disembunyikan; melanjutkan lewat jalur pemutaran normal toko saat ditampilkan kembali |
| LANDrop | Melepaskan lock pencarian setelah memastikan mesin Flutter pemiliknya telah berhenti |
| Continuity Service | Melanjutkan sisa permintaan penghentian BLE meskipun sebagian permintaan memicu pengecualian |
| Digi Police | Menahan start layanan penentuan lokasi yang tidak perlu saat notifikasi area dimatikan, serta melepaskan receiver layanan saat berhenti |
| LINE | Memblokir unggahan log, laporan penggunaan, serta sinkronisasi berkala uji coba gratis dan rekomendasi. Alarm panggilan dan pesan, pencadangan obrolan, pengindeksan pencarian, serta pemeriksaan kunci enkripsi tidak terpengaruh |
| Otora Monitor | Menggunakan kembali daftar sesi media hingga 60 detik saat layar mati, 15 detik saat diam, atau 2 detik saat memutar; perubahan sesi langsung membatalkan cache |
| MicroG (Morphe) | Saat layar menyala, menjadwalkan heartbeat minimal 15 menit ke depan dan percobaan ulang minimal 5 menit ke depan. Saat layar mati, menaikkan batas minimal tersebut menjadi 30 dan 15 menit serta menahan bangunnya perangkat. Penyambungan ulang dan notifikasi dapat tertunda |
| Folder Aman (MicroG) / SystemUI | Menghentikan paksa hanya MicroG (Morphe) di Folder Aman 4 detik setelah semua jendela folder disembunyikan atau 2,5 detik setelah layar mati. MicroG tetap berjalan selama jendela terlihat dalam mode layar terbagi atau pop-up. MicroG di profil utama (pengguna 0) tidak terpengaruh. Notifikasi mungkin tidak masuk hingga aplikasi yang kompatibel dibuka kembali. |
| DevCheck / SystemUI | Saat DevCheck pengguna 0 tidak terlihat dan prosesnya masuk ke cache, SystemUI menghentikan paksa aplikasi setelah 15 detik jika layar menyala atau 3 detik jika layar mati. Proses bantuan Shizuku juga berhenti. Aplikasi tetap berjalan selama monitor mengambang atau layanan masih aktif. |
| Threads dan Instagram | Menunda unggahan diagnostik minimal 6 jam dan memblokir tugas pelaporan. Pada Instagram, juga memblokir pra-muat Reels dan pemeriksaan push berkala tertentu, serta membatasi penjadwalan ulang tugas pengambilan latar belakang yang sama menjadi paling banyak sekali setiap 2 jam |
| Samsung Health | Mencegah alarm laporan dan sinkronisasi tertentu membangunkan perangkat serta menundanya minimal 4 jam saat layar mati. Memblokir pemrosesan log, saran hidrasi, laporan beranda, serta pembaruan lencana makanan dan air. Penghitungan langkah dan tugas sinkronisasi data kesehatan tetap aktif |
| ChatGPT | Menahan permintaan lokasi baru saat semua aktivitas ditutup dan membatasi pelaporan. Layanan sesi jarak jauh tetap berjalan |
| Speedtest | Membatalkan laporan latar belakang dan tugas analitik yang terjadwal, mencegah penjadwalan baru, dan menunda alarm terkait minimal 6 jam |
| Reddit | Mengurangi bangunnya perangkat akibat alarm latar belakang serta memblokir analitik, sinkronisasi eksperimen, dan pembaruan rekomendasi tertentu |
| X (Twitter) | Mengurangi bangunnya perangkat di latar belakang serta memblokir laporan penggunaan, pemeriksaan aplikasi terpasang, dan pembersihan analitik. Membatasi penjadwalan ulang tugas yang sama menjadi maksimal sekali setiap 30 menit saat tersembunyi atau layar mati |
| YouTube dan YouTube (Morphe) | Memblokir unggahan diagnostik, pemindaian perangkat pemutar di latar belakang, dan pengunduhan saran pencarian. Pendaftaran notifikasi, video luring, dan sinkronisasi pengaturan tidak terpengaruh |
| Pembersihan GPU & native heap latar belakang (Sesame, LINE, Threads, Instagram, Samsung Health, ChatGPT, Speedtest, Reddit, X (Twitter), YouTube, YouTube (Morphe), Google, Samsung Capture, Pengaturan, MacroDroid, Samsung Email, ECOVACS HOME, SmartThings, Tapo, Home Assistant, Govee Home, Weathernews, Keikyu App) | Membebaskan tekstur GPU yang belum dilepas, cache glif, konteks rendering tersembunyi, dan native heap Scudo bebas 1,5 detik setelah semua jendela meninggalkan layar (Google juga menangani jendela overlay tersembunyi) |
| OneDrive, UgreenConnect, Telegram, Nature Remo, GitHub, Google Photos, Muse | Ketujuh aplikasi menggunakan API Android untuk membersihkan cache GPU dan glif 1,5 detik setelah semua jendela tersembunyi. Muse (`com.facebook.aura`) tetap menerima notifikasi FCM. |

DevCheck menggunakan Pairip. Di Vector, aktifkan `com.android.systemui` dan biarkan `flar2.devcheck` di luar cakupan modul. Opsi ini aktif secara default dan merespons perubahan tingkat kepentingan UID serta status layar. Sebelum menghentikan paksa DevCheck, SystemUI memeriksa kembali pengaturan, UID, tingkat kepentingan, dan tugas yang terlihat. Shizuku atau Sui kemudian menghentikan proses bantuan `flar2.devcheck:shzk`.

Agar tidak berbenturan dengan proteksi startup Govee, persiapan baru dimulai setelah aplikasi selesai dinyalakan. Pencarian yang sudah berjalan sebelumnya akan terdampak mulai dari pendaftaran berikutnya.

Mengaktifkan pembatasan Wi-Fi pada Govee atau Sesame dapat menghalangi penemuan perangkat BLE, pembukaan kunci otomatis, dan fungsi serupa saat hanya menggunakan data seluler. Koneksi Bluetooth yang sudah ada tidak diputus. Pencarian yang dibatalkan oleh aplikasi tidak akan dimulai ulang saat Wi-Fi tersambung kembali.

Pada perangkat Samsung yang didukung, Hubungkan ke Windows (Link to Windows) menggunakan kembali setiap hasil pemeriksaan fitur Samsung MDX hingga 10 menit dalam proses yang sama. Opsi ini aktif secara bawaan dan mengurangi permintaan berulang saat startup maupun penyegaran. Perubahan ketersediaan fitur dapat memakan waktu hingga 10 menit untuk terlihat. Permintaan dengan parameter tambahan dan perintah yang membuka layar pembaruan selalu dijalankan seperti biasa.

Hubungkan ke Windows juga dapat menyimpan status mode Dua Ponsel selama 60 detik dan membatasi pemindaian penuh penyimpanan eksternal menjadi maksimal sekali setiap 30 menit per proses. Pemindaian berkas tunggal, subfolder, atau beberapa jalur selalu berjalan normal. Koneksi aktif, sinkronisasi notifikasi, dan interval transfer berkas tidak diubah.

Interval pemrosesan audio dan pemeriksaan keaktifan Earpiece EQ tidak diubah. Lock ECOVACS hanya dilepaskan setelah pengontrolnya dipastikan berhenti; menutup layar tidak serta-merta memutus koneksi Matter.

Koreksi Weathernews berlaku mulai dari perubahan pengaturan sensor setelah hook dimuat dan tidak memulihkan timer yang referensinya sudah hilang. SDK diagnostik Simeji yang terdampak tidak lagi membuat laporan ANR baru; pengetikan, konversi, tema, serta penanganan crash bawaan Android tidak berubah.

Pembersihan GPU dan native heap latar belakang hanya berjalan bila seluruh jendela aplikasi target tersembunyi. Audio latar belakang, Picture-in-Picture (PiP), notifikasi, dan status aplikasi tetap utuh. Jeda 1,5 detik memungkinkan pembersihan selesai sebelum pembeku latar belakang (freezer) Samsung menangguhkan proses.

Ke-13 aplikasi dari LINE hingga YouTube (Morphe) memakai API kerangka kerja standar Android sehingga tidak memerlukan analisis kode aplikasi. Jika tersedia, pembersihan GPU memiliki sakelar terpisah.

Saat pemblokiran tugas diaktifkan, modul juga membatalkan tugas tertunda yang cocok (termasuk tugas WorkManager) saat aplikasi dimulai. Mematikan sakelar tidak dapat memulihkan tugas yang sudah dibatalkan. Jika pembaruan atau sinkronisasi tertunda, nonaktifkan opsi terkait lalu mulai ulang aplikasinya.

**Untuk pengguna yang memperbarui dari v0.9.18 atau lebih lama** — Kami menghapus dukungan KWGT dan Raincord untuk mencegah crash saat mulai akibat Pairip / LSPatch. Jika salah satu aplikasi tersebut masih terpilih di Vector, hapus centangnya dari cakupan (scope) App Battery Tools.

LANDrop hanya melepaskan sumber daya setelah memastikan mesin yang dimiliki layar tersebut telah berhenti, tidak pernah saat transfer atau pencarian latar belakang. Koreksi Continuity Service memungkinkan permintaan penghentian asli berjalan hingga tuntas.

Tidak ada jaminan persentase penghematan baterai atau memori yang seragam. Lihat [catatan implementasi dan validasi 0.5.0 (Bahasa Jepang)](testing-0.5.0.md) untuk catatan pengujian historis.

## Detektor proses zombi dan penghenti tugas

Tab **Zombi** memindai sesuai permintaan untuk menemukan layanan pembantu Shizuku/root duplikat yang usang, layanan pembantu yatim piatu (orphan) yang aplikasi induknya telah keluar, serta proses defunct (zombi) OS, lalu memungkinkan Anda menghentikannya satu per satu atau sekaligus.

- Hanya berjalan saat Anda membuka atau menyegarkan tab, tanpa polling latar belakang.
- Daemon inti sistem seperti `system_server`, Shizuku, Sui, dan Vector selalu dilindungi agar tidak terhenti secara tidak sengaja.
- Memerlukan akses root (`su`) yang diberikan melalui KernelSU atau pengelola root yang kompatibel.

## Pengaturan Digi Police

Modul ini mencegah layanan penentuan lokasi berjalan ketika **Terima notifikasi area (エリア通知を受信する)** dalam keadaan mati. Saat layanan notifikasi area berakhir, penerima lokasi yang didaftarkan oleh layanan tersebut juga dilepaskan. Ketika pengaturan aktif, interval permintaan, akurasi, peta, dan pemblokiran panggilan mempertahankan perilaku aslinya.

## Pengaturan

1. Pasang rilis stabil. Aktifkan modul di Vector dan aktifkan cakupan (scope) untuk aplikasi yang ingin Anda gunakan.
2. Buka tab **Status** di App Battery Tools dan pastikan analisis telah selesai.
3. Mulai ulang aplikasi target. Tidak perlu memulai ulang OS.

Tab **Aplikasi** memuat sakelar utama dan sakelar per aplikasi. Anda dapat mengaktifkan atau menonaktifkan masing-masing dari tujuh opsi Hubungkan ke Windows secara terpisah, begitu juga pemantauan ANR dan pembersihan memori Simeji serta opsi Dynamic Island. Mulai ulang aplikasi terkait untuk menerapkan perubahan. Jika modul sudah dimuat di SystemUI, pengaturan MicroG di Folder Aman dan DevCheck langsung berlaku.

### Perlindungan crash (CrashGuard)

Jika aplikasi target berulang kali mengalami crash sesaat setelah dibuka, CrashGuard (`AppCrashGuard`) secara otomatis memblokir pendaftaran hook pada proses yang terdampak. Tab **Status** menampilkan daftar aplikasi yang hook-nya diblokir.

Setelah penyebabnya teratasi, ketuk **Reset CrashGuard & cache analisis** di tab **Status** untuk menghapus status perlindungan dan cache pencarian hook modul bagi seluruh aplikasi target serta memulai ulang pencarian. Setiap aplikasi target tetap menyimpan cache pemanggil (caller cache) miliknya sendiri. Tunggu hingga analisis selesai, lalu mulai ulang aplikasi yang sebelumnya diblokir.

Saat versi modul, versi aplikasi target, atau build OS berubah, CrashGuard secara otomatis mereset status perlindungan terkait pada peluncuran berikutnya.

### Tampilan, bahasa, dan lisensi

Layar pengaturan menggunakan Material 3. Pada perangkat yang didukung, aktifkan **Material You** di tab **Tentang** agar warna menyesuaikan wallpaper melalui Dynamic Color, atau matikan untuk memakai tema biru bawaan. Perubahan langsung berlaku. Perangkat lain menggunakan tema biru bawaan.

Antarmuka aplikasi mendukung **10 bahasa** — Bahasa Indonesia, Inggris, Jepang, Korea, Mandarin Sederhana, Mandarin Tradisional, Rusia, Portugis (Brasil), Turki, dan Spanyol — serta mendukung pengaturan bahasa per aplikasi Android 13+ (`locales_config.xml`).

Buka **Lisensi sumber terbuka** di tab **Tentang** untuk melihat aplikasi ini sendiri beserta pustaka sumber terbukanya dalam satu daftar layar penuh. Anda dapat mencari berdasarkan nama, lisensi, ID, atau versi lalu membuka entri mana saja untuk menyalin teks lisensinya.

## Operasi latar belakang

Aplikasi modul ini sendiri tidak memiliki layanan residen, pengatur waktu berkala, alarm, maupun tugas terjadwal. Hook berjalan di dalam aplikasi target. Thread penemuan awal dan pengumpulan metadata Binder berhenti satu detik setelah diam, sementara pemindaian proses zombi hanya berjalan sesuai permintaan. Android mungkin mempertahankan proses dalam cache, tetapi modul tidak melakukan pemantauan berkala.

Hasil pencarian hook DexKit untuk setiap aplikasi target, termasuk yang tidak memiliki kecocokan, hanya disimpan dalam data pribadi modul. Pencarian dilakukan pada penggunaan pertama dan diulang setelah pembaruan modul, aplikasi target, atau OS, perubahan aturan pencarian, atau reset manual. Jika pencarian terputus, modul mencoba paling banyak tiga kali secara total.

Untuk aplikasi yang memerlukan analisis pemanggil, modul memeriksa metode mana yang memanggil metode yang di-hook agar optimasi kompiler tidak melewati hook. Hasilnya disimpan di cache kode aplikasi target dan dipindai di thread terpisah hanya bila hasil tersebut tidak dapat digunakan kembali. Callback hook biasa tidak pernah memindai berkas DEX.

## Kompatibilitas dan batasan

Untuk memperkecil ukuran APK, build rilis memakai penyusutan kode dan sumber daya R8, hanya mendukung ABI `arm64-v8a`, dan hanya mengemas 10 lokal bahasa yang didukung (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

Jalur Digi Police telah diverifikasi terhadap versi 3.7.0. DexKit memvalidasi tipe, makna, dan keunikan kecocokan layanan Java serta pendaftaran/pembersihan lokasi. Karena pengaturan diimplementasikan dengan Dart, pemeriksaan status mati hanya diaktifkan untuk versi AOT terverifikasi. Jika model pengaturan berubah, penahanan start dilewati dan layar status menjelaskannya. Pengaturan usang tidak digunakan untuk menahan notifikasi penting.

Manfaat yang diperoleh bergantung pada seberapa lama penentuan lokasi yang tidak perlu sebelumnya berjalan. Persentase pengurangan yang seragam tidak dijamin.

Kode sumber tersedia di [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools).

Informasi pengembang: [Pengembangan (Bahasa Jepang)](development.md), [Rilis (Bahasa Jepang)](releasing.md), dan [indeks investigasi](investigation/README.en.md).

[Build environment / Lingkungan build](build-environment.md)

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
