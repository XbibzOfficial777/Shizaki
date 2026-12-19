<div align="center">

<img src="docs/logo.png" width="148" alt="Shizaki logo">

# Shizaki


> **Branches:** `stable` is the default branch and where releases are cut from. `dev` is where new work lands first.
**Shizuku's power. Liquid glass soul.**

Let your apps use system APIs through ADB or root — wrapped in an interface
that feels like a clear glass bubble sliding under your thumb.

[![Stars](https://img.shields.io/github/stars/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/stargazers)
[![Contributors](https://img.shields.io/github/contributors/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/graphs/contributors)
[![Release](https://img.shields.io/github/v/release/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/releases/latest)
[![Discussions](https://img.shields.io/badge/Discussions-join-D81F3E?style=for-the-badge&logo=github)](https://github.com/XbibzOfficial777/Shizaki/discussions)
[![License](https://img.shields.io/badge/license-Apache--2.0-D81F3E?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#build-it-yourself)
[![Package](https://img.shields.io/badge/package-moe.shizuku.privileged.api-26221c?style=for-the-badge)](#compatibility)

**English** · [简体中文](README.zh-CN.md) · [Bahasa Indonesia](README.id.md)

</div>

---

## Why Shizaki?

Shizuku is brilliant, but its interface never got the love its engine deserved.
Shizaki keeps everything that makes Shizuku *Shizuku* — same package name, same
API, your apps keep working — and rebuilds the experience around one idea:

> Glass should feel liquid, not heavy.

No realtime backdrop blur cooking your GPU. No stiff tab bar. Just a clear
bubble you can **drag** across the bottom navigation: it stretches with your
finger, catches a chromatic edge like real glass, and settles with a soft
spring when you let go.

## Highlights

- 🫧 **Draggable liquid-glass bubble navigation** — slide it, fling it, tap it.
  1:1 finger tracking, velocity stretch, spring settle.
- ⚡ **Performance-first glass** — layered translucent gradients, specular rims
  and cached sheens instead of per-frame blur sampling. Smooth on mid-range
  phones, kind to your battery.
- 🎨 **Crimson identity** — a fresh icon and brand color, ambient gradient orbs
  behind the glass so surfaces feel alive without costing frames.
- 🔌 **Start your way** — wireless debugging, USB debugging, or root, with
  pairing, watchdog restarts and start-on-boot options inherited from
  Shizuku-Next.
- 🧰 **Manager tools built in** — app permissions, app ops, battery and network
  controls, shell, log viewer, file browser and APK installer.
- 🏷️ **Pairs as `shizaki-team-dev`** — that's the name you'll see in your
  phone's paired-devices list.

Developed by **Xbibz Official Technology ID**.

## Compatibility

Shizaki deliberately keeps the original package name:

```
moe.shizuku.privileged.api
```

Apps built for Shizuku work with Shizaki unchanged. Minimum Android 7.0
(API 24), targeting Android 16 (API 36).

## Install

Grab the APK from [Releases](../../releases), or build it yourself below.
Pick the variant for your device — not sure? Take **universal**.

| Variant | For |
|---|---|
| `shizaki-universal.apk` | Any device, one file for everything |
| `shizaki-arm64-v8a.apk` | Most modern phones (smaller download) |
| `shizaki-armeabi-v7a.apk` | Older 32-bit ARM phones |
| `shizaki-x86_64.apk` | Emulators and ChromeOS |

> ⚠️ **Different signing key.** Shizaki is not signed with the official
> Shizuku key. Uninstall the official Shizuku (or other forks) before
> installing Shizaki, and stop any server the old app started — or reboot —
> so the two don't fight over the same socket.

## Screenshots

> Screens below are inherited from Shizuku-Next and show the layout Shizaki is
> built on; the liquid-glass redesign is best seen in motion on a real device.

<div align="center">
<img width="200" alt="Home screen" src="docs/screenshots/home.png">
<img width="200" alt="Apps screen" src="docs/screenshots/apps.png">
<img width="200" alt="Settings screen" src="docs/screenshots/settings.png">
</div>

## Build it yourself

You need JDK 21 and the Android SDK (API 36).

```bash
git clone https://github.com/XbibzOfficial777/Shizaki.git
cd Shizaki
./gradlew :manager:assembleRelease
```

Release builds run R8 minification and resource shrinking, so the APK stays
small (~7.4 MB universal). Without your own keystore it signs with the debug
key — fine for personal use, bring your own keystore for public releases.

One component is Rust: the streaming SHA-256 that verifies a downloaded
update APK (`manager/src/main/rust/shizaki-hash`). CI builds it with
`./ci/build-rust-hash.sh` before Gradle; a local build without Rust still
works and falls back to a streaming `MessageDigest` at runtime. Why Rust
is used there and nowhere else: [docs/RUST_AUDIT.md](docs/RUST_AUDIT.md).

Design notes on how the glass stays cheap live in
[docs/LIQUID_GLASS.md](docs/LIQUID_GLASS.md).

## Credits

Shizaki stands on generous shoulders:

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — the original.
- [thedjchi's Shizuku fork](https://github.com/thedjchi/Shizuku) — continued development.
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) — the direct base of this fork.

## License

[Apache License 2.0](LICENSE), same as upstream.

---

## Contributing

⭐ Star the repo if Shizaki makes your phone happier — it genuinely helps.
Questions and ideas live in [Discussions](https://github.com/XbibzOfficial777/Shizaki/discussions); code, translations and UI polish start at [CONTRIBUTING.md](CONTRIBUTING.md). Found a security issue? [Report it privately](SECURITY.md).
