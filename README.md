<div align="center">

<img src="docs/logo.svg" width="128" alt="Shizaki logo">

# Shizaki

Use system APIs through ADB or root, with a modern manager app.

[![Stars](https://img.shields.io/github/stars/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/stargazers)
[![Contributors](https://img.shields.io/github/contributors/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/graphs/contributors)
[![Release](https://img.shields.io/github/v/release/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/releases/latest)
[![Discussions](https://img.shields.io/badge/Discussions-join-D81F3E?style=for-the-badge&logo=github)](https://github.com/XbibzOfficial777/Shizaki/discussions)
[![License](https://img.shields.io/badge/license-Apache--2.0-D81F3E?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#build-from-source)
[![Package](https://img.shields.io/badge/package-moe.shizuku.privileged.api-26221c?style=for-the-badge)](#compatibility)

**English** · [简体中文](README.zh-CN.md) · [Bahasa Indonesia](README.id.md)

</div>

## Overview

Shizaki is a fork of Shizuku. It lets apps call system APIs with ADB (shell)
or root privileges, without each app needing root access of its own. The
manager app starts and supervises the server, controls which apps are
authorized, and provides built-in tools.

Shizaki keeps the original package name and API, so apps built for Shizuku
work with Shizaki unchanged. It is developed by
**Xbibz Official Technology ID**.

## Screenshots

| <img src="docs/promo/laboratorium.jpg" width="220" alt="Laboratory"> | <img src="docs/promo/temukan-modul.jpg" width="220" alt="Discover modules"> | <img src="docs/promo/kelola-aplikasi.jpg" width="220" alt="Manage apps"> | <img src="docs/promo/pengaturan.jpg" width="220" alt="Settings"> |
| :---: | :---: | :---: | :---: |
| **Laboratory** | **Discover modules** | **Manage apps** | **Settings** |


## Features

| Area | What you get |
|---|---|
| Server | Start via wireless debugging, USB debugging, or root; watchdog restart and start-on-boot options |
| Authorization | Per-app grant/revoke, temporary permissions with expiry, authorization history |
| App management | App ops, battery and network controls for authorized apps |
| Tools | Shell, log viewer with filter/search/export, file browser, APK installer |
| Updates | In-app updater with stable/beta channels, changelog, automatic ABI selection, SHA-256 verification |
| Backup | Export and restore manager settings and authorizations |
| Interface | Material 3 with two interface styles — Plain (default) and Liquid Glass — themes, and 38 translated locales plus English |

The device pairs as `Shizaki-Dev` in the wireless-debugging paired
devices list.

## Advantages over the original Shizuku

Shizaki keeps the same package name and API, so existing Shizuku apps work
unchanged. On top of that base it adds the parts the original manager does
not ship:

| Area | Shizaki addition |
|---|---|
| Updates | In-app updater with stable/beta channels, update notifications, in-app changelog, automatic ABI selection, download progress, reuse of an already-downloaded verified APK, and automatic installer cleanup after install |
| Update integrity | Downloaded APKs are verified with a streaming SHA-256 implemented in Rust, with a Kotlin fallback; version comparison is strict, including the `-shizaki.N` revision, so there are no downgrades or false triggers |
| Permissions | Temporary per-app permissions (1 hour, 24 hours, 7 days, or permanent) that revoke themselves on expiry, plus authorization history |
| App management | Authorized apps first, search and sorting, app ops, battery and network controls |
| Backup | Export and restore settings, theme, language, and authorizations in one file; older backup files stay readable |
| Quick access | Home-screen status widget and Quick Settings tile to start or stop the server |
| Diagnostics | Log viewer with filter, search, and export for bug reports |
| Interface | Material 3, animated splash screen, and two interface styles: Plain (default, opaque Material surfaces) or Liquid Glass (a draggable navigation bubble built without realtime backdrop blur, so it stays smooth on mid-range GPUs) |
| Languages | Indonesian, English, and Chinese documentation, and a fully localized manager interface |
| Downloads | Universal, arm64-v8a, armeabi-v7a, and x86_64 APK variants, R8-minified and resource-shrunk |
| Documentation | A trilingual documentation site with complete troubleshooting |

The trade-off is the signing key: Shizaki is signed by Xbibz Official
Technology ID, so the original Shizuku must be uninstalled before installing
Shizaki. User apps do not need to be reinstalled.

## Install

Download the APK from [Releases](https://github.com/XbibzOfficial777/Shizaki/releases/latest).
Pick the variant for your device; if unsure, take **universal**. The in-app
updater selects the correct variant automatically.

| Variant | For |
|---|---|
| `shizaki-universal.apk` | Any device |
| `shizaki-arm64-v8a.apk` | Most modern phones |
| `shizaki-armeabi-v7a.apk` | Older 32-bit ARM phones |
| `shizaki-x86_64.apk` | Emulators and ChromeOS |

> **Note:** Shizaki is signed with a different key than the official
> Shizuku. Uninstall the official Shizuku (or other forks) before installing
> Shizaki, and stop any server the old app started — or reboot — first.

## Usage

1. Install Shizaki and open it.
2. Start the server: pair over wireless debugging, connect via USB, or grant
   root, following the steps on the home screen.
3. Open an app that supports Shizuku and approve its authorization request.
4. Manage authorizations any time from the Apps tab.

## Compatibility

- Package name: `moe.shizuku.privileged.api` (unchanged from Shizuku)
- Android 7.0 (API 24) or newer; targets Android 16 (API 36)
- Apps using the Shizuku API work without changes

## Build from source

Requirements: JDK 21, the Android SDK (API 36), NDK 29 (`29.0.14206865`), and build-tools 37 (`37.0.0`).

```bash
git clone --recurse-submodules https://github.com/XbibzOfficial777/Shizaki.git
cd Shizaki
./gradlew :manager:assembleRelease
```

Release builds use R8 minification and resource shrinking. Without your own
keystore the APK is signed with the debug key; provide your own keystore for
public releases (see `.github/workflows/release.yml`).

One component is written in Rust: the streaming SHA-256 used to verify
downloaded update APKs (`manager/src/main/rust/shizaki-hash`). CI builds it
with `./ci/build-rust-hash.sh` before Gradle; a local build without Rust
still works and falls back to a streaming `MessageDigest` at runtime. See
[docs/RUST_AUDIT.md](docs/RUST_AUDIT.md) for the reasoning.

Branches: `stable` is the default branch and where releases are cut from;
`dev` is where new work lands first.

## Contributing

Issues and pull requests are welcome. Please read
[CONTRIBUTING.md](CONTRIBUTING.md) first. Questions and ideas belong in
[Discussions](https://github.com/XbibzOfficial777/Shizaki/discussions);
security issues should be [reported privately](SECURITY.md).

## Credits

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — the original project
- [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku) — continued development
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) — the direct base of this fork

## License

[Apache License 2.0](LICENSE), same as upstream.
