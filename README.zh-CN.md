<div align="center">

<img src="docs/logo.png" width="148" alt="Shizaki 标志">

# Shizaki


> **分支：** `stable` 是默认分支，正式版从这里发布；`dev` 是新功能先合并的分支。
**Shizuku 的力量，液态玻璃的灵魂。**

让你的应用通过 ADB 或 root 调用系统 API——外壳则像一颗透明玻璃泡，
在你的拇指下滑来滑去。

[![Stars](https://img.shields.io/github/stars/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/stargazers)
[![Contributors](https://img.shields.io/github/contributors/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/graphs/contributors)
[![Release](https://img.shields.io/github/v/release/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/releases/latest)
[![Discussions](https://img.shields.io/badge/Discussions-join-D81F3E?style=for-the-badge&logo=github)](https://github.com/XbibzOfficial777/Shizaki/discussions)
[![License](https://img.shields.io/badge/license-Apache--2.0-D81F3E?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#安装)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#自己编译)
[![Package](https://img.shields.io/badge/package-moe.shizuku.privileged.api-26221c?style=for-the-badge)](#兼容性)

[English](README.md) · **简体中文** · [Bahasa Indonesia](README.id.md)

</div>

---

## 为什么是 Shizaki？

Shizuku 的引擎很出色，但它的界面一直没有得到同样的用心。
Shizaki 保留了让 Shizuku 成为 Shizuku 的一切——相同的包名、相同的 API，
你的应用照常工作——只围绕一个想法重做体验：

> 玻璃应该像液体一样流动，而不是沉重的负担。

没有实时背景模糊去烤你的 GPU，没有僵硬的标签栏。只有一颗可以**拖动**的
透明气泡在底部导航上滑动：它随手指拉伸，边缘泛起真实玻璃般的色散，
松手时以柔和的弹簧动画落定。

## 亮点

- 🫧 **可拖动的液态玻璃气泡导航**——滑、甩、点都可以。1:1 跟手、
  速度拉伸、弹簧落定。
- ⚡ **性能优先的玻璃质感**——分层半透明渐变、高光边缘与缓存光泽，
  代替逐帧模糊采样。中端手机也流畅，对电池友好。
- 🎨 **绯红视觉识别**——全新图标与品牌色，玻璃后有静态环境光晕，
  画面有生命力却不吃帧率。
- 🔌 **多种启动方式**——无线调试、USB 调试或 root，继承 Shizuku-Next
  的配对、看门狗重启与开机自启。
- 🧰 **内置管理工具**——应用权限、AppOps、电池与网络控制、Shell、
  日志查看、文件浏览与 APK 安装。
- 🏷️ **配对名为 `shizaki-team-dev`**——这就是你在手机已配对设备
  列表里看到的名字。

由 **Xbibz Official Technology ID** 开发。

## 兼容性

Shizaki 特意保留原始包名：

```
moe.shizuku.privileged.api
```

为 Shizuku 开发的应用无需修改即可在 Shizaki 上工作。
最低 Android 7.0（API 24），目标 Android 16（API 36）。

## 安装

从 [Releases](../../releases) 下载 APK，或按下方说明自己编译。
按设备选择版本——不确定就选 **universal**。

| 版本 | 适用 |
|---|---|
| `shizaki-universal.apk` | 任何设备，一个文件全搞定 |
| `shizaki-arm64-v8a.apk` | 大多数现代手机（下载更小） |
| `shizaki-armeabi-v7a.apk` | 较旧的 32 位 ARM 手机 |
| `shizaki-x86_64.apk` | 模拟器和 ChromeOS |

> ⚠️ **签名不同。** Shizaki 并非使用官方 Shizuku 密钥签名。
> 安装前请先卸载官方 Shizuku（或其他分支），并停止旧应用启动的
> 服务端——或重启手机——避免两者争抢同一套接字。

## 截图

> 下方截图继承自 Shizuku-Next，展示 Shizaki 所基于的布局；
> 液态玻璃的重新设计最好在真机上看动态效果。

<div align="center">
<img width="200" alt="主页" src="docs/screenshots/home.png">
<img width="200" alt="应用页" src="docs/screenshots/apps.png">
<img width="200" alt="设置页" src="docs/screenshots/settings.png">
</div>

## 自己编译

需要 JDK 21 与 Android SDK（API 36）。

```bash
git clone https://github.com/XbibzOfficial777/Shizaki.git
cd Shizaki
./gradlew :manager:assembleRelease
```

Release 构建启用 R8 混淆与资源压缩，APK 保持小巧（通用版约 7.4 MB）。
没有自己的 keystore 时会用 debug 密钥签名——个人使用没问题，
公开发布请使用自己的 keystore。

只有一个组件用 Rust：校验下载的更新 APK 的流式 SHA-256
（`manager/src/main/rust/shizaki-hash`）。CI 会在 Gradle 之前用
`./ci/build-rust-hash.sh` 构建它；本地没有 Rust 也能构建，运行时会
回退到流式 `MessageDigest`。为什么只在这里用 Rust：
[docs/RUST_AUDIT.md](docs/RUST_AUDIT.md)。

玻璃效果如何做到低开销，见 [docs/LIQUID_GLASS.md](docs/LIQUID_GLASS.md)。

## 致谢

Shizaki 站在巨人的肩膀上：

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku)——原版。
- [thedjchi 的 Shizuku 分支](https://github.com/thedjchi/Shizuku)——持续开发。
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next)——本分支的直接基础。

## 许可证

与上游相同，[Apache License 2.0](LICENSE)。

---

## 参与贡献

⭐ Star the repo if Shizaki makes your phone happier — it genuinely helps.
Questions and ideas live in [Discussions](https://github.com/XbibzOfficial777/Shizaki/discussions); code, translations and UI polish start at [CONTRIBUTING.md](CONTRIBUTING.md). Found a security issue? [Report it privately](SECURITY.md).
