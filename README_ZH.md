<div align="center">

# CrossDesk Mobile

**原生 iOS / Android 远程桌面客户端：自适应 Liquid Glass 明暗界面、跨端共享 C++17 交互引擎，附带 macOS 桌面端配套维护。**

[![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android%20%7C%20macOS-2563EB?style=flat-square)](#支持平台)
[![Engine](https://img.shields.io/badge/Core-C%2B%2B17%20%2B%20MiniRTC-0D9F57?style=flat-square)](docs/SESSION_ENGINE.md)
[![UI](https://img.shields.io/badge/UI-Liquid%20Glass%20(明亮%20%2F%20暗黑)-6D4AE8?style=flat-square)](docs/UI_AND_PROTOCOL.md)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-475569?style=flat-square)](LICENSE)

[English](README.md) · **简体中文** · [日本語](README_JA.md)

</div>

---

## 项目简介

**CrossDesk Mobile** 是基于开源项目 [CrossDesk](https://github.com/kunkundi/crossdesk) 的移动端增强分支。项目完整复用官方原生 MiniRTC 音视频传输、信令、端到端加密与桌面协议底座，同时以跨端共享 C++17 会话引擎（`libs/uu_session`）与双端原生界面（iOS SwiftUI/UIKit、Android 原生 Views）重构远控交互体验。

客户端与官方标准 CrossDesk 桌面被控端（Windows、macOS、Linux）完全兼容，并使用独立应用标识（Android `cn.crossdesk.mobile`、iOS `cn.crossdesk.mobile.ios`），可与官方版本并存安装。

## 核心特性

- **自适应 Liquid Glass 界面（跟随系统 / 明亮 / 暗黑）** — 设置页一键即时切换外观主题；进入远控会话后，画面上的悬浮 HUD 始终保持高对比度暗色磨砂玻璃，保证视频上层信息清晰可读。
- **精细触控、指针与外设输入** — 支持屏幕触控（光标随点移动）、相对触控板指针、原生多点触控/压感笔与外接键鼠；内置 10% 画布外安全区、双指无极缩放（`0.8×–6.0×`）与横竖屏旋转自动重定位，并通过全局 `ReleaseLedger` 账本在切后台、画中画或异常中断时彻底防止卡键。
- **紧凑五项主导航与全栈控制中心** — 横竖屏异构重排五项双字导航栏（`操作` / `鼠标` / `键盘` / `桌面` / `窗口`）、四边吸附悬浮球与分层控制中心抽屉，覆盖显示器/分辨率、画质/高帧率、声音/麦克风、防窥隐私屏、仅观看、小窗模式与实时网络遥测。
- **三栏键盘与双向剪贴板** — 系统输入法（防拼音预编辑泄漏 + Unicode 字素簇差分）、按远端系统自动切换别名（`Win/Alt` ↔ `Cmd/Opt`）的可编辑快捷键网格、停靠/悬浮可拖动缩放的完整电脑键盘（全四向箭头、OEM 标点与修饰键锁定），以及剪贴板自动同步与四功能手动面板。
- **内置 490 套键鼠映射方案与全套可视化编辑器** — 内置 10 大分类共 490 套键鼠方案，支持实时名称/简称搜索与 16:9 布局大图预览；支持自定义单键/组合键、8 向摇杆、3D 视角控制、宏时间线编辑器与轮盘/列表收纳夹，并支持本地 JSON 导入导出。
- **文件传输与远端电脑目录浏览** — 支持手机发图/发视频/发文件、直接浏览远端电脑磁盘目录并多选下载到手机，后台传输不中断且支持导出保存。
- **安全与连接连续性** — 支持 Ed25519 可信设备配对、硬件级密钥存储（Keychain / Android Keystore）、连接前「仅观看」开关、隐私屏保护及系统原生画中画（PiP）/ 前台服务保活。
- **macOS 桌面端配套维护** — 同步上游 macOS 桌面端并保留两项独立增强：原生调度中心「显示桌面」（`CoreDockSendNotification` 推开窗口）与本地 Apple Development 证书签名方案（避免更新丢失系统权限）。

## 支持平台

| 平台目标 | 系统与架构要求 | 应用标识 | 平台文档 |
| :--- | :--- | :--- | :--- |
| **iOS / iPadOS** | iOS 16.0+（`arm64` 真机 / Apple Silicon 模拟器） | `cn.crossdesk.mobile.ios` | [apps/ios/README.md](apps/ios/README.md) |
| **Android** | Android 8.0 / API 26+（`arm64-v8a`） | `cn.crossdesk.mobile` | [apps/android/README.md](apps/android/README.md) |
| **macOS 桌面端** | macOS 14.0+（`arm64` / `x64`） | `cn.crossdesk.app` | [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) |
| **兼容被控端** | 运行 CrossDesk 桌面端的 Windows / macOS / Linux | — | [协议与能力兼容矩阵](docs/UI_AND_PROTOCOL.md) |

## 快速开始

克隆仓库后先初始化子模块：

```sh
git submodule update --init --recursive
```

### 运行跨端 C++17 核心单测

```sh
xmake f -m debug -y
xmake b uu_session_test && xmake run uu_session_test
```

### 构建 Android（Debug APK）

```sh
cd apps/android
./gradlew :app:assembleDebug
```

输出产物：`apps/android/app/build/outputs/apk/debug/app-debug.apk`。

### 构建 iOS（Xcode / `xcodebuild`）

使用 Xcode 打开 `apps/ios/CrossDeskMobile.xcodeproj`，在 **Signing & Capabilities** 选择个人或团队签名后编译 `CrossDeskMobile`；或通过命令行编译：

```sh
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Debug \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build
```

完整工具链安装、模拟器编译、Release 签名与 macOS 桌面端打包请参阅 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 文档导航

| 文档 | 内容说明 |
| :--- | :--- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 四层系统架构、仓库目录职责、上游同步策略与开源合规 |
| [docs/SESSION_ENGINE.md](docs/SESSION_ENGINE.md) | 跨端 C++17 会话引擎（`libs/uu_session`）、坐标与安全区、手势仲裁、防卡键账本与 490 预设构建管线 |
| [docs/UI_AND_PROTOCOL.md](docs/UI_AND_PROTOCOL.md) | 自适应 Liquid Glass 设计系统、8 层会话叠层、IME 差分算法与 CrossDesk 协议映射全表 |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | 开发环境准备、各端编译测试命令、资源/预设生成脚本与子模块维护边界 |
| [apps/ios/README.md](apps/ios/README.md) | iOS / iPadOS 特性说明、Xcode / 模拟器 / Xcode Cloud 构建与验证 |
| [apps/android/README.md](apps/android/README.md) | Android 特性说明、Gradle / NDK 构建、MediaCodec、签名发布与 APK 校验 |
| [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) | macOS 桌面端维护边界、原生显示桌面实现与本地签名打包指南 |
| [localization/README.md](localization/README.md) | 12 种界面语言目录与离线资源生成说明 |
| [CHANGELOG.md](CHANGELOG.md) | 版本更新日志（含上游 CrossDesk 同步记录） |
| [PRIVACY.md](PRIVACY.md) | 应用内嵌离线隐私政策 |

## 开源许可与上游致谢

CrossDesk Mobile 基于 [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk) 构建，遵循 **GNU General Public License v3.0 only (`GPL-3.0-only`)** 许可协议，详见 [LICENSE](LICENSE)。MiniRTC（`LGPL-3.0-only`）、OpenFEC（`CeCILL-C`）等第三方开源组件保留各自许可协议，可在应用内 **设置 → 关于** 离线查阅完整声明。
