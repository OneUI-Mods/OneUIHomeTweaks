# One UI Home Tweaks

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · Bahasa Indonesia · [Türkçe](README.tr.md) · [Español](README.es.md)

Modul Vector / LSPosed untuk menyesuaikan Samsung One UI Home. Atur warna label layar beranda dan laci aplikasi, Aplikasi Terbaru (Recents), integrasi wallpaper hidup, tema panel volume, serta dimensi Panel Cepat.

Dapatkan APK rilis bertanda tangan terbaru dari [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) atau [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).

Memerlukan perangkat Samsung Galaxy 64-bit (`arm64-v8a`) dengan Android 15 (API 35) atau lebih baru. Pada Android 15 dan 16 yang kompatibel, tersedia animasi buka kunci beranda, notifikasi halaman wallpaper hidup, dan tanggal di sebelah kiri jam (Android 16 juga mendukung animasi wallpaper saat buka kunci); fitur lainnya ditujukan untuk Android 17 ke atas.

Untuk nama aplikasi beranda dan Finder di bagian bawah, modul menganalisis kecerahan latar tepat di sekitar tiap label dan memilih teks hitam atau putih secara terpisah pada halaman yang sama tanpa mengubah bilah status. Mulai versi 0.21.52, efek kaca dipindahkan ke [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools). Di Android 17+, tersedia pula **Prioritaskan 120 Hz saat disentuh**, animasi lebih ringan, pembersihan cache saat diam, dan penahanan Beranda/Terbaru di memori (lihat [catatan rilis 0.21.235](releases/0.21.235.md)).

## Navigasi pengaturan

Antarmuka Material 3 mengelompokkan seluruh fitur ke dalam 4 tab:

| Tab | Pengaturan |
|---|---|
| Beranda | **Warna label dan wallpaper**, **Animasi dan perilaku** (kembali ke folder, lewati blur saat kembali, buka kunci), **Terbaru** (tampilan langsung & fokus), **DIY Home** (perataan, simpan, diagnostik), **Memori dan cache** (batas tangkapan layar terbaru 2–20, default 5) |
| Tampilan | **Tata letak Panel Cepat**, pintasan ke Galaxy Glass Tools, **System UI** (panel volume, posisi tanggal, 120 Hz), pratinjau langsung di **Wallpaper dan gaya** |
| Status | Status tiap proses target dan akses root |
| Setelan | Tema, **Material You**, bahasa, muat ulang/perbarui target, atur ulang perlindungan crash, lisensi dan bantuan |

## Bahasa yang didukung

Antarmuka aplikasi mendukung **10 bahasa**:

- English (`en`), 日本語 (`ja`), 한국어 (`ko`), 简体中文 (`zh-CN`), 繁體中文 (`zh-TW`), Русский (`ru`), Português (Brasil) (`pt-BR`), Bahasa Indonesia (`id`), Türkçe (`tr`), dan Español (`es`).

Secara default mengikuti bahasa perangkat. Anda dapat mengubah bahasa khusus aplikasi melalui pemilih internal **Setelan → Bahasa** atau lewat **Setelan → Aplikasi → One UI Home Tweaks → Bahasa** di Android 13+.

## Fitur utama

| Fitur | Pengaturan & perilaku |
|---|---|
| Label beranda, Finder & laci aplikasi | Otomatis per lokasi / otomatis warna wallpaper / hitam / putih / bawaan One UI; laci mendukung bawaan, hitam, atau putih |
| Jaga ikon sekitar & lewati blur saat kembali | Memperbaiki ikon yang tersembunyi keliru di Home Up (aktif default); menonaktifkan blur ikon/widget sambil mempertahankan blur wallpaper (nonaktif default) |
| Aplikasi terakhir tetap hidup & fokus di Terbaru | Tampilan langsung eksperimental aplikasi terakhir pada gestur Android 17; kontrol notifikasi kehilangan fokus (opsi tekan memerlukan retensi fokus MultiStar, tanpa menambahkan game satu per satu) |
| Sembunyikan Lingkari untuk Mencari & bilah gestur | Hanya menyembunyikan tugas pencarian khusus (aktif default) dan bilah gestur di Terbaru tanpa memengaruhi navigasi 3 tombol |
| Perataan & perlindungan DIY Home | Meratakan aplikasi dan folder ke kisi sambil menjaga widget/stiker bebas, menyimpan tata letak, mencegah tumpang tindih widget, serta perlindungan rotasi dan log diagnostik |
| Kembali ke folder & wallpaper hidup | Pilih kembali ke folder saat usap ke atas; notifikasi halaman (termasuk Home Up freestyle), pratinjau langsung, dan kunci potret untuk MultiplePictureWallpaper |
| Panel Cepat, panel volume & tanggal | Latar bersama bergaya Android 16 dan ukuran bilah/tombol 25–200%, tema panel volume (termasuk Sound Assistant), serta tanggal di sebelah kiri jam |

## Persyaratan dan pemasangan

- Samsung Galaxy `arm64-v8a` dengan Android 15 (`minSdk 35`) atau lebih baru (`targetSdk 37`; fitur penuh di Android 17 / One UI 9+).
- Lingkungan Xposed dengan dukungan libxposed API 102 (seperti Vector; legacy API 82 tidak didukung).
- Akses root yang ada diperlukan untuk memuat ulang proses atau mengatur ulang perlindungan crash. Saat bermigrasi dari One UI Live Colors, lihat [panduan migrasi (Jepang)](package-migration.md).

1. Pasang APK bertanda tangan dari [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) atau [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).
2. Aktifkan modul di Vector dan pilih hanya target yang diperlukan:
   - **One UI Home** (`com.sec.android.app.launcher`): animasi buka kunci, lewati blur, 120 Hz (Beranda), warna label, notifikasi halaman, DIY Home, Terbaru langsung & sembunyikan bilah
   - **System UI** (`com.android.systemui`): Panel Cepat, panel volume, tanggal kiri jam, 120 Hz (panel notifikasi)
   - **Wallpaper dan gaya** (`com.samsung.android.app.dressroom`): pratinjau wallpaper hidup
   - **MultiplePictureWallpaper** (`jp.kamesan.android.multiple_picture_wallpaper_2`): kunci potret & perbaikan rotasi (opsional)
   - **Sistem Android** (`system`): fokus di Terbaru, penahanan memori Beranda/Terbaru, batas tangkapan layar (lihat [desain & batasan (Jepang)](recents-focus.md))
3. Muat ulang target lewat **Setelan → Mulai ulang atau perbarui target** lalu periksa tab **Status**.

Build rilis hanya mencakup `arm64-v8a`, memakai R8, memisahkan profil DexKit per fitur, dan membatasi sumber daya ke 10 bahasa lewat `localeFilters`. Skala animasi, audio per aplikasi, dan optimasi daftar Aplikasi ditangani oleh [Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools).

## Pemecahan masalah dan lisensi

Jika terjadi crash berulang saat mulai, `CrashGuard` dan `SystemServerCrashGuard` otomatis menjeda hook target terkait (mengabaikan ANR latar belakang) dan diatur ulang otomatis saat pembaruan atau lewat **Setelan → Perlindungan crash → Atur ulang perlindungan crash**. Laporkan masalah ke [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues).

Kode asli berlisensi [MIT License](../LICENSE); lisensi pihak ketiga tersedia di [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) dan menu **Setelan → Lisensi**.

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
