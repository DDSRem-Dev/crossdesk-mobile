<div align="center">

# CrossDesk Mobile

**五端全平台增强版 CrossDesk：移动端 Glacier Mist 液态玻璃原生远程桌面、跨端共享 C++17 双轨远程终端（免 SSH P2P + SSHv2），以及与官方完全对齐的 macOS / Windows / Linux 桌面端。**

[![Platform](https://img.shields.io/badge/Platform-iOS%20%7C%20Android%20%7C%20macOS%20%7C%20Windows%20%7C%20Linux-2563EB?style=flat-square)](#支持平台)
[![Core](https://img.shields.io/badge/Core-C%2B%2B17%20%2B%20MiniRTC%20%2B%20libssh2%2Flibvterm-0D9F57?style=flat-square)](docs/SESSION_ENGINE.md)
[![UI](https://img.shields.io/badge/UI-Liquid%20Glass%20(移动)%20%7C%20Slint%20(桌面)-6D4AE8?style=flat-square)](docs/UI_AND_PROTOCOL.md)
[![License](https://img.shields.io/badge/License-GPL--3.0--only-475569?style=flat-square)](LICENSE)

[English](README.md) · **简体中文** · [日本語](README_JA.md)

</div>

---

## 项目简介

**CrossDesk Mobile** 是基于开源项目 [CrossDesk](https://github.com/kunkundi/crossdesk) 的五端全平台增强分支。项目持续同步上游 MiniRTC 音视频传输、信令、端到端加密与桌面通信协议，并在此基础上完整构建了：

- **移动端全新 Glacier Mist Liquid Glass 体验**：以跨端共享 C++17 会话引擎（`libs/uu_session`）+ 原生 iOS（SwiftUI / UIKit）与 Android（Java / 原生 Views）重塑移动远控交互。
- **五端双轨远程终端（`libs/ssh_terminal` + `libs/host_pty`）**：将 **免 SSH 持久化 P2P 终端** 与 **完整标准 SSHv2** 统一落地到 iOS、Android、macOS、Windows、Linux 五端。
- **五端完整桌面端与自建发布体系**：保留官方 Slint 桌面界面与工作台质感，补齐 Windows（`x64/x86`）、Linux（`amd64/arm64` 标准与 Xfce 虚拟桌面版）与 macOS（`arm64/x64`）全量构建、自建仓库 Ed25519 签名自动更新、原生 macOS 显示桌面与持久签名。

移动端采用独立应用标识（Android `cn.crossdesk.mobile`、iOS `cn.crossdesk.mobile.ios`），可与官方版本并存安装。

## 核心特性

### 1. 五端双轨远程终端（免 SSH P2P 持久化 + 标准 SSHv2）
- **主机直达 `>_` 与智能通道路由** — iOS、Android、桌面端每张 CrossDesk 主机卡片/列表行均提供外露 `>_` 按钮，一键打开**无头（纯终端）P2P 加密隧道**，零视频流开销即可直达宿主机 Shell。默认优先走免 SSH P2P（已连桌面时 0 ms 复用），支持单主机**「优先走 SSH」**开关、P2P 不可达时自动回退至配置的 SSH 通道，移动端还支持从纯终端无缝一键升级为完整远程桌面。
- **免 SSH 持久化 P2P 远端 PTY（`libs/host_pty`）** — 运行在 MiniRTC 加密数据通道之上（`'XT'` v1 二进制帧、256 KiB 信用窗口流控、0 ms 带外 `SIGINT`/`SIGTERM`/`SIGHUP`）。宿主机持久化 PTY 复用器（macOS/Linux `forkpty`、Windows ConPTY）在网络断开后后台保活，重连通过 256 KiB 滑动增量环 + 服务端 VT ANSI 快照零乱码还原；五端均支持查看远端持久化会话、重新接入、单个终止删除与一键清理后台未打开会话；受桌面端安全开关**「允许免 SSH 远程终端」**保护，且「仅观看」模式强制禁止。
- **标准 SSHv2 全功能引擎（`libssh2 1.11.1` + `libvterm 0.3.3`）** — 五端静态内嵌，完整支持 TrueColor、CJK 宽字符、10,000 行回滚与 OSC 52 远端剪贴板同步；支持密码、PEM 私钥（含口令）与 2FA 交互认证、严格 **TOFU SHA-256** 主机指纹固定与变更防劫持告警、独立「测试连接」、多跳 **ProxyJump** 跳板机、实时动态本地 `-L` 端口转发、完整 **SFTP** 文件管理（浏览/上传/下载/建目录/重命名/删除）、快捷命令片段，以及系统硬件加密凭据库（iOS/macOS Keychain、AndroidKeyStore AES-256-GCM、Windows CredMan+DPAPI、Linux libsecret）。
- **端侧原生终端体验** — 移动端配备 Glacier Mist **扩展键栏（Extra-Key Bar）**（`Esc`、`Tab`、粘滞/锁定 `Ctrl`/`Alt`、四向方向键、常用符号、`Shift+Enter`、括号粘贴、`^C`/`^D`、命令片段）与双指捏合缩放字号；桌面端提供与官方 `WorkbenchStyle` 明暗主题、原生标题栏及弹窗风格完全对齐的独立 `CrossDesk Terminal` 窗口（并支持终端画布暗底/浅底一键切换）。

### 2. 移动端 Glacier Mist 界面与远控体验（iOS & Android）
- **零重复三栏主页与 16:9 实时画面预览** — 底部液态玻璃三栏导航（`设备` ｜ `连接` ｜ `我的`，平板宽屏 `>= 820pt/dp` 自动切左侧毛玻璃边栏）、唯一内联 `跟随系统 / 浅色 / 深色` 外观切换、`Plus Jakarta Sans` + `JetBrains Mono` 多层级字体体系。支持**紧凑设备列表**（内嵌 `76×44` 16:9 远端桌面缩略图）与**双列 16:9 预览卡片**一键切换，配合实时搜索与 `全部 / 桌面 / 纯终端 / 在线 / ★ 收藏 / 自定义分组` 筛选胶囊。
- **精细触控、指针与横屏外设条** — 支持屏幕触控（光标随点移动）、相对触控板、原生多点触控/压感笔、外接键鼠、10% 画布外安全区、双指无极缩放（`0.8×–6.0×`）与横竖屏旋转自动重定位、全局 `ReleaseLedger` 防卡键账本，以及**横屏左侧工具栏 + 右侧外设条**（`关闭 / 仅滚轮 / 外设条` + 边缘微把手）。
- **画面偏好、音频记忆与全栈控制中心** — 紧凑五项主导航栏（`操作` / `鼠标` / `键盘` / `桌面` / `窗口`）、四边吸附悬浮球与分层控制中心，支持手动**画面偏好**（`帧率优先 / 画质优先 / 平衡`）、按设备记忆麦克风共享、防窥隐私屏、仅观看模式、原生画中画（PiP）/ 前台服务保活与实时网络遥测。
- **三栏键盘、剪贴板与 490 套内置键鼠映射** — 防预编辑泄漏的系统 IME（Unicode 字素簇差分）、按远端系统自动切换别名（`Win/Alt` ↔ `Cmd/Opt`）的快捷键网格、停靠/悬浮可拖动缩放完整电脑键盘、双向剪贴板与四功能手动面板；内置 **10 大分类共 490 套键鼠方案**（实时搜索 + 16:9 布局预览）及全套可视化编辑器（单键/组合键/8 向摇杆/3D 视角/宏时间线/轮盘与列表收纳夹，支持 JSON 导入导出）。
- **文件传输与远端目录浏览** — 支持发送图片/视频/文件、直接浏览远端电脑磁盘目录并多选下载到手机，后台队列稳定传输。

### 3. 桌面端增强、五端全量构建与自建更新体系
- **官方风格对齐与平台增强** — 桌面端完整保留官方 Slint 界面与交互体验，覆盖 **macOS（`arm64/x64`，13.0+）**、**Windows（`x64` 含 AMD AMF 硬编 & `x86`，NSIS `.exe` + 便携 `.zip`）**、**Linux（`amd64/arm64`，标准版 + Xfce 虚拟桌面 `.deb`）**；保留 macOS 原生调度中心「显示桌面」（`CoreDockSendNotification` 推开窗口）。
- **自建仓库 Ed25519 签名自动更新** — 五端内置更新统一指向本仓库 `DDSRem-Dev/crossdesk-mobile` GitHub Releases；每次发版自动生成带完整更新日志的 `version.json`，为全部 8 个桌面自动更新目标（含 Linux Xfce `.deb`）写入 Ed25519 签名信封，支持分片断点续传。
- **持久发布签名** — CI 自动产出稳定密钥签名的正式 Android APK（支持无缝覆盖升级）与持久签名的 macOS `.pkg`（更新后免重授录屏/辅助功能权限）。

## 支持平台

| 平台目标 | 系统与架构要求 | 发布产物 | 标识 / 平台文档 |
| :--- | :--- | :--- | :--- |
| **iOS / iPadOS** | iOS 16.0+（`arm64` / Apple Silicon 模拟器） | `.ipa` / `.zip` | `cn.crossdesk.mobile.ios` · [apps/ios/README.md](apps/ios/README.md) |
| **Android** | Android 8.0 / API 26+（`arm64-v8a`） | 正式签名 `.apk` | `cn.crossdesk.mobile` · [apps/android/README.md](apps/android/README.md) |
| **macOS 桌面端** | macOS 13.0+（`arm64` / `x64`） | `.pkg` | `cn.crossdesk.app` · [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) |
| **Windows 桌面端** | Windows 10/11（`x64` 含 AMF / `x86`） | NSIS `.exe` + 便携 `.zip` | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |
| **Linux 桌面端** | Ubuntu 20.04+ / Debian（`amd64` / `arm64`） | 标准 `.deb` + Xfce `.deb` | [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) |

## 快速开始

克隆仓库后先初始化子模块：

```sh
git submodule update --init --recursive
```

### 运行跨端 C++17 核心单测（会话引擎、协议、SSH 与 Host PTY）

```sh
xmake f -m release --CROSSDESK_BUILD_DESKTOP=false --CROSSDESK_BUILD_CLI=false -y
xmake b crossdesk_wire_test uu_session_test ssh_terminal_test
xmake run crossdesk_wire_test && xmake run uu_session_test && xmake run ssh_terminal_test
```

### 构建桌面端（macOS / Windows / Linux）

```sh
xmake f -m release --CROSSDESK_BUILD_DESKTOP=true -y
xmake b crossdesk
```

### 构建 Android（Debug APK）

```sh
cd apps/android
./gradlew :app:assembleDebug
```

输出产物：`apps/android/app/build/outputs/apk/debug/app-debug.apk`。

### 构建 iOS（Xcode / `xcodebuild`）

使用 Xcode 打开 `apps/ios/CrossDeskMobile.xcodeproj`，在 **Signing & Capabilities** 选择开发团队后编译 `CrossDeskMobile`；或通过命令行编译：

```sh
xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj \
  -scheme CrossDeskMobile -configuration Release \
  -destination 'generic/platform=iOS' -allowProvisioningUpdates build
```

完整工具链安装、Windows / Linux 打包脚本与发布签名流程请参阅 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 文档导航

| 文档 | 内容说明 |
| :--- | :--- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 四层系统架构、仓库目录职责、上游同步策略与开源合规 |
| [docs/SESSION_ENGINE.md](docs/SESSION_ENGINE.md) | 跨端 C++17 会话引擎（`libs/uu_session`）、坐标与安全区、手势仲裁、防卡键账本与 490 预设管线 |
| [docs/UI_AND_PROTOCOL.md](docs/UI_AND_PROTOCOL.md) | 自适应 Liquid Glass 设计系统、8 层会话叠层、IME 差分算法与 CrossDesk 协议映射全表 |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | 开发环境准备、五端编译测试命令、资源/预设生成脚本与子模块维护边界 |
| [apps/ios/README.md](apps/ios/README.md) | iOS / iPadOS 特性说明、Xcode / 模拟器 / Xcode Cloud 构建与验证 |
| [apps/android/README.md](apps/android/README.md) | Android 特性说明、Gradle / NDK 构建、MediaCodec、签名发布与 APK 校验 |
| [apps/desktop/MACOS_MAINTENANCE.md](apps/desktop/MACOS_MAINTENANCE.md) | macOS 桌面端维护边界、原生显示桌面实现与持久签名打包指南 |
| [localization/README.md](localization/README.md) | 12 种界面语言目录与离线资源生成说明 |
| [CHANGELOG.md](CHANGELOG.md) | 版本更新日志（含上游 CrossDesk 同步记录） |
| [PRIVACY.md](PRIVACY.md) | 应用内嵌离线隐私政策 |

## 开源许可与上游致谢

CrossDesk Mobile 基于 [kunkundi/crossdesk](https://github.com/kunkundi/crossdesk) 构建，遵循 **GNU General Public License v3.0 only (`GPL-3.0-only`)** 许可协议，详见 [LICENSE](LICENSE)。MiniRTC（`LGPL-3.0-only`）、OpenFEC（`CeCILL-C`）、`libvterm`（`MIT`）与 `libssh2`（`BSD-3-Clause`）等第三方开源组件保留各自许可协议，可在应用内 **设置 → 关于** 离线查阅完整声明。
