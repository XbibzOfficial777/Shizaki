<div align="center">

<img src="docs/logo.png" width="148" alt="Logo Shizaki">

# Shizaki


> **Branch:** `stable` adalah branch default dan tempat release dibuat. `dev` tempat fitur baru masuk lebih dulu.
**Kekuatan Shizuku. Jiwa liquid glass.**

Biarkan aplikasi lu memakai API sistem lewat ADB atau root — dibungkus
antarmuka yang terasa seperti gelembung kaca jernih meluncur di bawah jempol.

[![Stars](https://img.shields.io/github/stars/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/stargazers)
[![Contributors](https://img.shields.io/github/contributors/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/graphs/contributors)
[![Release](https://img.shields.io/github/v/release/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/releases/latest)
[![Discussions](https://img.shields.io/badge/Discussions-join-D81F3E?style=for-the-badge&logo=github)](https://github.com/XbibzOfficial777/Shizaki/discussions)
[![License](https://img.shields.io/badge/license-Apache--2.0-D81F3E?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#instalasi)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#build-sendiri)
[![Package](https://img.shields.io/badge/package-moe.shizuku.privileged.api-26221c?style=for-the-badge)](#kompatibilitas)

[English](README.md) · [简体中文](README.zh-CN.md) · **Bahasa Indonesia**

</div>

---

## Kenapa Shizaki?

Shizuku itu brilian, tapi antarmukanya nggak pernah dapat perhatian sebesar
mesinnya. Shizaki mempertahankan semua yang membuat Shizuku jadi *Shizuku* —
nama package sama, API sama, aplikasi lu tetap jalan — lalu membangun ulang
pengalamannya dari satu ide:

> Kaca harus terasa cair, bukan berat.

Nggak ada blur backdrop realtime yang memanggang GPU. Nggak ada tab bar kaku.
Cuma gelembung jernih yang bisa lu **geser** di navigasi bawah: dia melar
mengikuti jari, tepinya menangkap chromatic edge seperti kaca asli, dan
mendarat dengan spring lembut saat dilepas.

## Unggulan

- 🫧 **Navigasi gelembung liquid glass yang bisa digeser** — slide, fling,
  atau tap. Nempel jari 1:1, melar mengikuti kecepatan, settle pakai spring.
- ⚡ **Glass yang mengutamakan performa** — gradien translusen berlapis, rim
  specular, dan sheen yang di-cache, bukan sampling blur tiap frame. Smooth
  di HP kelas menengah, ramah baterai.
- 🎨 **Identitas crimson** — ikon dan warna brand baru, ambient orbs statis
  di belakang kaca biar permukaan terasa hidup tanpa mengorbankan frame.
- 🔌 **Mulai sesuka lu** — wireless debugging, USB debugging, atau root,
  lengkap dengan pairing, watchdog restart, dan start-on-boot warisan
  Shizuku-Next.
- 🧰 **Tools manager bawaan** — izin aplikasi, app ops, kontrol baterai dan
  jaringan, shell, log viewer, file browser, dan installer APK.
- 🏷️ **Pairing sebagai `shizaki-team-dev`** — nama itu yang muncul di daftar
  paired devices HP lu.

Dikembangkan oleh **Xbibz Official Technology ID**.

## Kompatibilitas

Shizaki sengaja mempertahankan nama package aslinya:

```
moe.shizuku.privileged.api
```

Aplikasi yang dibuat untuk Shizuku jalan di Shizaki tanpa perubahan.
Minimum Android 7.0 (API 24), target Android 16 (API 36).

## Instalasi

Ambil APK dari [Releases](../../releases), atau build sendiri di bawah.
Pilih varian sesuai perangkat lu — ragu? Ambil **universal**.

| Varian | Buat |
|---|---|
| `shizaki-universal.apk` | Perangkat apa pun, satu file buat semua |
| `shizaki-arm64-v8a.apk` | Kebanyakan HP modern (download lebih kecil) |
| `shizaki-armeabi-v7a.apk` | HP ARM 32-bit lama |
| `shizaki-x86_64.apk` | Emulator dan ChromeOS |

> ⚠️ **Kunci signing berbeda.** Shizaki tidak ditandatangani kunci resmi
> Shizuku. Uninstall Shizuku resmi (atau fork lain) sebelum memasang Shizaki,
> dan hentikan server yang dijalankan aplikasi lama — atau reboot — biar
> keduanya nggak rebutan socket yang sama.

## Screenshot

> Layar di bawah warisan Shizuku-Next dan menunjukkan layout dasar Shizaki;
> redesign liquid glass paling enak dilihat bergerak di perangkat asli.

<div align="center">
<img width="200" alt="Layar utama" src="docs/screenshots/home.png">
<img width="200" alt="Layar aplikasi" src="docs/screenshots/apps.png">
<img width="200" alt="Layar pengaturan" src="docs/screenshots/settings.png">
</div>

## Build sendiri

Butuh JDK 21 dan Android SDK (API 36).

```bash
git clone https://github.com/XbibzOfficial777/Shizaki.git
cd Shizaki
./gradlew :manager:assembleRelease
```

Build release menjalankan minifikasi R8 dan shrink resources, jadi APK tetap
kecil (~7,4 MB universal). Tanpa keystore sendiri, signing memakai debug key —
cukup untuk pemakaian pribadi, pakai keystore sendiri untuk rilis publik.

Satu komponen memakai Rust: SHA-256 streaming yang memverifikasi APK
update yang diunduh (`manager/src/main/rust/shizaki-hash`). CI
membangunnya dengan `./ci/build-rust-hash.sh` sebelum Gradle; build lokal
tanpa Rust tetap jalan dan fallback ke `MessageDigest` streaming saat
runtime. Kenapa Rust dipakai di situ dan tidak di tempat lain:
[docs/RUST_AUDIT.md](docs/RUST_AUDIT.md).

Catatan desain soal bagaimana kacanya tetap murah ada di
[docs/LIQUID_GLASS.md](docs/LIQUID_GLASS.md).

## Kredit

Shizaki berdiri di bahu para pendahulunya:

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — yang orisinal.
- [Fork Shizuku oleh thedjchi](https://github.com/thedjchi/Shizuku) — pengembangan lanjutan.
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) — basis langsung fork ini.

## Lisensi

[Apache License 2.0](LICENSE), sama seperti upstream.

---

## Berkontribusi

⭐ Star the repo if Shizaki makes your phone happier — it genuinely helps.
Questions and ideas live in [Discussions](https://github.com/XbibzOfficial777/Shizaki/discussions); code, translations and UI polish start at [CONTRIBUTING.md](CONTRIBUTING.md). Found a security issue? [Report it privately](SECURITY.md).
