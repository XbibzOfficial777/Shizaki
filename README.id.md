<div align="center">

<img src="docs/logo.svg" width="128" alt="Logo Shizaki">

# Shizaki

Gunakan API sistem melalui ADB atau root, dengan aplikasi manager modern.

[![Stars](https://img.shields.io/github/stars/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/stargazers)
[![Contributors](https://img.shields.io/github/contributors/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/graphs/contributors)
[![Release](https://img.shields.io/github/v/release/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/releases/latest)
[![Discussions](https://img.shields.io/badge/Discussions-join-D81F3E?style=for-the-badge&logo=github)](https://github.com/XbibzOfficial777/Shizaki/discussions)
[![License](https://img.shields.io/badge/license-Apache--2.0-D81F3E?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#build-from-source)
[![Package](https://img.shields.io/badge/package-moe.shizuku.privileged.api-26221c?style=for-the-badge)](#compatibility)

[English](README.md) · [简体中文](README.zh-CN.md) · **Bahasa Indonesia**

</div>

## Ringkasan

Shizaki adalah fork dari Shizuku. Aplikasi dapat memanggil API sistem
dengan hak ADB (shell) atau root, tanpa setiap aplikasi memerlukan akses
root sendiri. Aplikasi manager menjalankan dan mengawasi server, mengatur
aplikasi mana yang diotorisasi, dan menyediakan alat bawaan.

Shizaki mempertahankan nama paket dan API asli, jadi aplikasi yang dibuat
untuk Shizuku tetap bekerja tanpa perubahan. Dikembangkan oleh
**Xbibz Official Technology ID**.

## Tangkapan layar

| <img src="docs/promo/laboratorium.jpg" width="220" alt="Laboratorium"> | <img src="docs/promo/temukan-modul.jpg" width="220" alt="Temukan modul"> | <img src="docs/promo/kelola-aplikasi.jpg" width="220" alt="Kelola aplikasi"> | <img src="docs/promo/pengaturan.jpg" width="220" alt="Pengaturan"> |
| :---: | :---: | :---: | :---: |
| **Laboratorium** | **Temukan modul** | **Kelola aplikasi** | **Pengaturan** |


## Fitur

| Area | Isi |
|---|---|
| Server | Mulai lewat wireless debugging, USB debugging, atau root; watchdog dan opsi mulai saat boot |
| Otorisasi | Izin per aplikasi, izin sementara dengan masa berlaku, riwayat otorisasi |
| Manajemen aplikasi | App ops, kontrol baterai dan jaringan untuk aplikasi terotorisasi |
| Alat | Shell, penampil log dengan filter/cari/ekspor, browser berkas, installer APK |
| Pembaruan | Updater dalam aplikasi dengan channel stable/beta, changelog, pemilihan ABI otomatis, verifikasi SHA-256 |
| Cadangan | Ekspor dan pulihkan pengaturan serta otorisasi manager |
| Antarmuka | Material 3 dengan dua gaya antarmuka — Biasa (default) dan Liquid Glass — tema, dan 38 bahasa terjemahan plus Inggris |

Perangkat terhubung dengan nama `Shizaki-Dev` di daftar perangkat
wireless debugging.

## Keunggulan dibanding Shizuku asli

Shizaki mempertahankan nama paket dan API yang sama, jadi aplikasi Shizuku
yang sudah ada tetap bekerja tanpa perubahan. Di atas fondasi itu, Shizaki
menambahkan hal-hal yang tidak ada di manager aslinya:

| Area | Tambahan di Shizaki |
|---|---|
| Pembaruan | Updater dalam aplikasi dengan channel stable/beta, notifikasi update, changelog di dalam aplikasi, pemilihan ABI otomatis, persentase unduhan, APK terunduh yang terverifikasi dipakai ulang, dan file installer dihapus otomatis setelah terpasang |
| Integritas update | APK yang diunduh diverifikasi SHA-256 streaming yang ditulis dalam Rust, dengan fallback Kotlin; perbandingan versi ketat termasuk revisi `-shizaki.N`, jadi tidak ada downgrade atau trigger palsu |
| Izin | Izin sementara per aplikasi (1 jam, 24 jam, 7 hari, atau permanen) yang dicabut otomatis saat kedaluwarsa, plus riwayat otorisasi |
| Manajemen aplikasi | Aplikasi terotorisasi di urutan atas, pencarian dan pengurutan, app ops, kontrol baterai dan jaringan |
| Cadangan | Ekspor dan pulihkan pengaturan, tema, bahasa, dan otorisasi dalam satu file; file backup lama tetap terbaca |
| Akses cepat | Widget status di home screen dan Quick Settings tile untuk memulai atau menghentikan server |
| Diagnostik | Penampil log dengan filter, pencarian, dan ekspor untuk laporan bug |
| Antarmuka | Material 3, splash screen beranimasi, dan dua gaya antarmuka: Biasa (default, permukaan Material opak) atau Liquid Glass (gelembung navigasi yang bisa digeser tanpa blur backdrop realtime, jadi tetap halus di GPU kelas menengah) |
| Bahasa | Dokumentasi Indonesia, English, dan Mandarin, serta antarmuka manager yang terlokalisasi penuh |
| Unduhan | Varian APK universal, arm64-v8a, armeabi-v7a, dan x86_64, dengan R8 minify dan shrink resources |
| Dokumentasi | Situs dokumentasi tiga bahasa dengan troubleshooting lengkap |

Konsekuensinya ada di kunci tanda tangan: Shizaki ditandatangani Xbibz
Official Technology ID, jadi Shizuku asli harus di-uninstall sebelum memasang
Shizaki. Aplikasi pengguna tidak perlu diinstal ulang.

## Instalasi

Unduh APK dari [Releases](https://github.com/XbibzOfficial777/Shizaki/releases/latest).
Pilih varian untuk perangkat Anda; jika ragu, ambil **universal**. Updater
dalam aplikasi memilih varian yang benar secara otomatis.

| Varian | Untuk |
|---|---|
| `shizaki-universal.apk` | Semua perangkat |
| `shizaki-arm64-v8a.apk` | Kebanyakan ponsel modern |
| `shizaki-armeabi-v7a.apk` | Ponsel ARM 32-bit lama |
| `shizaki-x86_64.apk` | Emulator dan ChromeOS |

> **Catatan:** Shizaki ditandatangani dengan kunci berbeda dari Shizuku
> resmi. Copot Shizuku resmi (atau fork lain) sebelum memasang Shizaki, dan
> hentikan server yang dijalankan aplikasi lama — atau mulai ulang — terlebih
> dahulu.

## Penggunaan

1. Pasang Shizaki dan buka aplikasinya.
2. Jalankan server: hubungkan lewat wireless debugging, USB, atau beri akses
   root, mengikuti langkah di layar utama.
3. Buka aplikasi yang mendukung Shizuku dan setujui permintaan otorisasinya.
4. Kelola otorisasi kapan pun dari tab Aplikasi.

## Kompatibilitas

- Nama paket: `moe.shizuku.privileged.api` (tidak berubah dari Shizuku)
- Android 7.0 (API 24) atau lebih baru; target Android 16 (API 36)
- Aplikasi yang memakai API Shizuku bekerja tanpa perubahan

## Build dari sumber

Kebutuhan: JDK 21, Android SDK (API 36), NDK 29 (`29.0.14206865`), dan build-tools 37 (`37.0.0`).

```bash
git clone --recurse-submodules https://github.com/XbibzOfficial777/Shizaki.git
cd Shizaki
./gradlew :manager:assembleRelease
```

Build release memakai minifikasi R8 dan penyusutan resource. Tanpa keystore
sendiri, APK ditandatangani kunci debug; gunakan keystore sendiri untuk
rilis publik (lihat `.github/workflows/release.yml`).

Satu komponen ditulis dalam Rust: SHA-256 streaming untuk memverifikasi APK
pembaruan (`manager/src/main/rust/shizaki-hash`). CI membangunnya dengan
`./ci/build-rust-hash.sh` sebelum Gradle; build lokal tanpa Rust tetap
berjalan dan memakai `MessageDigest` streaming saat runtime. Alasannya ada
di [docs/RUST_AUDIT.md](docs/RUST_AUDIT.md).

Branch: `stable` adalah branch default dan sumber rilis; `dev` tempat
pekerjaan baru masuk lebih dulu.

## Berkontribusi

Issue dan pull request diterima. Baca [CONTRIBUTING.md](CONTRIBUTING.md)
terlebih dahulu. Pertanyaan dan ide di
[Discussions](https://github.com/XbibzOfficial777/Shizaki/discussions);
masalah keamanan [laporkan secara privat](SECURITY.md).

## Kredit

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — proyek asli
- [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku) — pengembangan lanjutan
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) — basis langsung fork ini

## Lisensi

[Apache License 2.0](LICENSE), sama seperti upstream.
