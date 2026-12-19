# Contributing to Shizaki

Shizaki is a maintained Shizuku fork by Xbibz Official Technology ID. Contributions are welcome: bug reports, translations, documentation, and code.

## Ways to help

- **Report bugs** with the [bug template](.github/ISSUE_TEMPLATE/bug_report.yml) — device, Android version, Shizaki version and steps to reproduce make fixes 10× faster.
- **Suggest features** in [Discussions](https://github.com/XbibzOfficial777/Shizaki/discussions) or the feature template.
- **Translate** — strings live in the usual `values-*/` resource folders.
- **UI/UX polish** — glass should feel liquid, not heavy. Performance is a feature here: no realtime backdrop blur in scrolling lists, no per-frame allocations, animations on `graphicsLayer` where possible.
- **Code** — look for [`good first issue`](https://github.com/XbibzOfficial777/Shizaki/labels/good%20first%20issue) and [`help wanted`](https://github.com/XbibzOfficial777/Shizaki/labels/help%20wanted).

## Build it

You need **JDK 21** and the **Android SDK (API 36)**.

```bash
git clone --recurse-submodules https://github.com/XbibzOfficial777/Shizaki.git
cd Shizaki
./gradlew :manager:assembleDebug
```

The debug APK lands in `manager/build/outputs/apk/debug/`. Release builds use R8 + resource shrinking:

```bash
./gradlew :manager:assembleRelease
```

Without a `signing.properties`, the release build falls back to the debug key — fine for testing, not for publishing.

## Code style

- Kotlin + Jetpack Compose, Material 3. Follow the style of the file you're touching.
- Keep the package name `moe.shizuku.privileged.api` untouched — compatibility depends on it.
- UI changes: think mid-range phones first (the maintainer tests on a Redmi Note 13). If an effect costs frames, it needs a cheaper fallback.
- Small, focused commits with clear messages (`feat:`, `fix:`, `perf:`, `docs:`…).

## Pull request flow

1. Fork the repository and branch from `dev` (for example `feat/bubble-haptics` or `fix/pairing-crash`). The `stable` branch is the default branch and tracks releases; pull requests target `dev`.
2. Make the change, build `:manager:assembleDebug`, test on a real device if you can.
3. Open the PR with the template filled in — screenshots or a short screen recording for UI changes are gold.
4. CI builds a debug APK automatically; keep it green.
5. A maintainer reviews; small fixes merge fast.

## Ground rules

Be kind — see our [Code of Conduct](CODE_OF_CONDUCT.md). Security issues go through [private reporting](SECURITY.md), never public issues.

Shizaki stands on [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku), [thedjchi's fork](https://github.com/thedjchi/Shizuku) and [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next). Credit where it's due, always.
