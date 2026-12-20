<div align="center">

<img src="docs/logo.svg" width="128" alt="Shizaki 标志">

# Shizaki

通过 ADB 或 root 使用系统 API，并配有现代化的管理器应用。

[![Stars](https://img.shields.io/github/stars/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/stargazers)
[![Contributors](https://img.shields.io/github/contributors/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/graphs/contributors)
[![Release](https://img.shields.io/github/v/release/XbibzOfficial777/Shizaki?style=for-the-badge&color=D81F3E)](https://github.com/XbibzOfficial777/Shizaki/releases/latest)
[![Discussions](https://img.shields.io/badge/Discussions-join-D81F3E?style=for-the-badge&logo=github)](https://github.com/XbibzOfficial777/Shizaki/discussions)
[![License](https://img.shields.io/badge/license-Apache--2.0-D81F3E?style=for-the-badge)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#install)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#build-from-source)
[![Package](https://img.shields.io/badge/package-moe.shizuku.privileged.api-26221c?style=for-the-badge)](#compatibility)

[English](README.md) · **简体中文** · [Bahasa Indonesia](README.id.md)

</div>

## 概述

Shizaki 是 Shizuku 的一个分支。它让应用以 ADB（shell）或 root 权限调用
系统 API，而每个应用本身无需 root 权限。管理器应用负责启动和监督
服务器、控制哪些应用获得授权，并提供内置工具。

Shizaki 保留了原始包名和 API，因此为 Shizuku 开发的应用无需修改即可
使用。由 **Xbibz Official Technology ID** 开发。

## 截图

| <img src="docs/promo/laboratorium.jpg" width="220" alt="实验室"> | <img src="docs/promo/temukan-modul.jpg" width="220" alt="发现模块"> | <img src="docs/promo/kelola-aplikasi.jpg" width="220" alt="管理应用"> | <img src="docs/promo/pengaturan.jpg" width="220" alt="设置"> |
| :---: | :---: | :---: | :---: |
| **实验室** | **发现模块** | **管理应用** | **设置** |


## 功能

| 领域 | 内容 |
|---|---|
| 服务器 | 通过无线调试、USB 调试或 root 启动；看门狗重启与开机启动选项 |
| 授权 | 按应用授权/撤销、带有效期的临时权限、授权历史 |
| 应用管理 | 已授权应用的 App Ops、电池与网络控制 |
| 工具 | Shell、带过滤/搜索/导出的日志查看器、文件浏览器、APK 安装器 |
| 更新 | 应用内更新器，支持 stable/beta 渠道、更新日志、自动选择 ABI、SHA-256 校验 |
| 备份 | 导出与恢复管理器设置和授权 |
| 界面 | Material 3，两种界面风格——Plain（默认）与 Liquid Glass——主题，以及 38 种翻译语言加英语 |

设备在无线调试配对列表中显示为 `Shizaki-Dev`。

## 相比原版 Shizuku 的优势

Shizaki 保留相同的包名与 API，现有 Shizuku 应用无需修改即可使用。在此
基础上，Shizaki 增加了原版管理器没有的功能：

| 领域 | Shizaki 的新增功能 |
|---|---|
| 更新 | 应用内更新器，支持 stable/beta 渠道、更新通知、应用内更新日志、自动选择 ABI、下载百分比、复用已下载且校验通过的 APK，安装后自动删除安装文件 |
| 更新完整性 | 下载的 APK 以 Rust 实现的流式 SHA-256 校验，并有 Kotlin 回退；版本比较严格，包括 `-shizaki.N` 修订号，不会降级或误触发 |
| 权限 | 按应用的临时权限（1 小时、24 小时、7 天或永久），到期自动撤销，并记录授权历史 |
| 应用管理 | 已授权应用优先显示，支持搜索与排序、App Ops、电池与网络控制 |
| 备份 | 将设置、主题、语言与授权导出到一个文件并可恢复；旧备份文件仍可读取 |
| 快捷访问 | 桌面状态小部件与快捷设置磁贴，可启动或停止服务器 |
| 诊断 | 日志查看器，支持过滤、搜索与导出，便于反馈问题 |
| 界面 | Material 3、动画启动屏，以及两种界面风格：Plain（默认，不透明的 Material 表面）或 Liquid Glass（可拖动的导航气泡，不使用实时背景模糊，在中端 GPU 上依然流畅） |
| 语言 | 印度尼西亚语、英语与中文文档，管理器界面完整本地化 |
| 下载 | universal、arm64-v8a、armeabi-v7a 与 x86_64 四种 APK，均经 R8 混淆压缩与资源收缩 |
| 文档 | 三语文档站，含完整故障排查 |

代价在签名密钥：Shizaki 由 Xbibz Official Technology ID 签名，因此安装
Shizaki 前需先卸载原版 Shizuku。用户应用无需重装。

## 安装

从 [Releases](https://github.com/XbibzOfficial777/Shizaki/releases/latest)
下载 APK。选择适合您设备的版本；不确定时选择 **universal**。应用内
更新器会自动选择正确的版本。

| 版本 | 适用 |
|---|---|
| `shizaki-universal.apk` | 所有设备 |
| `shizaki-arm64-v8a.apk` | 大多数现代手机 |
| `shizaki-armeabi-v7a.apk` | 较旧的 32 位 ARM 手机 |
| `shizaki-x86_64.apk` | 模拟器和 ChromeOS |

> **注意：** Shizaki 的签名密钥与官方 Shizuku 不同。安装 Shizaki 前请
> 先卸载官方 Shizuku（或其他分支），并停止旧应用启动的服务器，或先
> 重启设备。

## 使用

1. 安装并打开 Shizaki。
2. 按主屏幕的步骤启动服务器：无线调试配对、USB 连接或授予 root。
3. 打开支持 Shizuku 的应用并批准其授权请求。
4. 随时在“应用”标签页中管理授权。

## 兼容性

- 包名：`moe.shizuku.privileged.api`（与 Shizuku 相同）
- Android 7.0（API 24）或更高；目标 Android 16（API 36）
- 使用 Shizuku API 的应用无需修改即可工作

## 从源码构建

要求：JDK 21、Android SDK（API 36）、NDK 29（`29.0.14206865`）与 build-tools 37（`37.0.0`）。

```bash
git clone --recurse-submodules https://github.com/XbibzOfficial777/Shizaki.git
cd Shizaki
./gradlew :manager:assembleRelease
```

Release 构建使用 R8 混淆与资源压缩。没有自己的 keystore 时 APK 使用
debug 密钥签名；公开发布请使用自己的 keystore（见
`.github/workflows/release.yml`）。

一个组件使用 Rust 编写：校验更新 APK 的流式 SHA-256
（`manager/src/main/rust/shizaki-hash`）。CI 会在 Gradle 之前用
`./ci/build-rust-hash.sh` 构建它；本地无 Rust 构建仍可运行，运行时回退
到流式 `MessageDigest`。原因见 [docs/RUST_AUDIT.md](docs/RUST_AUDIT.md)。

分支：`stable` 是默认分支，发布由此切出；`dev` 是新工作先落地的分支。

## 参与贡献

欢迎提交 Issue 和 Pull Request。请先阅读
[CONTRIBUTING.md](CONTRIBUTING.md)。问题与想法请到
[Discussions](https://github.com/XbibzOfficial777/Shizaki/discussions)；
安全问题请[私下报告](SECURITY.md)。

## 致谢

- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — 原始项目
- [thedjchi/Shizuku](https://github.com/thedjchi/Shizuku) — 持续开发
- [rushiranpise/Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) — 本分支的直接基础

## 许可证

[Apache License 2.0](LICENSE)，与上游相同。
