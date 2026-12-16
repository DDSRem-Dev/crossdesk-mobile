# CrossDesk Mobile (Android)

[项目首页](../../README_ZH.md) · [系统架构](../../docs/ARCHITECTURE.md) · [界面与协议](../../docs/UI_AND_PROTOCOL.md) · [源码构建](#构建) · [签名与发布](#release-签名)

原生 Android 远程桌面控制端，使用 Java 原生 Views、JNI、`libs/uu_session` 跨端 C++17 会话引擎与 MiniRTC 构建，不包含 WebView。支持 **Android 8.0（API 26）及以上的 `arm64-v8a`** 手机和平板，应用标识为 `cn.crossdesk.mobile`，可与官方版本并存安装。

客户端版本号统一维护于 `apps/android/gradle.properties`（`crossdeskVersionName` / `crossdeskVersionCode`），可在仓库根目录执行 `python3 scripts/version.py show client` 查看。

---

## 核心特性

- **自适应 Liquid Glass 界面（跟随系统 / 明亮 / 暗黑）**：在 **设置 → 外观主题** 即时切换，自动同步系统状态栏/导航栏图标反色并响应系统 `uiMode` 变更（不中断活动会话）。远控画面上的悬浮 HUD 始终保持高对比度暗色磨砂玻璃。
- **连接方式与仅观看模式**：支持官方或自托管 WSS 信令（9 位设备 ID）及局域网 `IP:端口` 直连；首页卡片右上角及最近连接 `…` 菜单支持连接前一键开启「仅观看」。最近连接卡片按服务器隔离，支持在线状态订阅、分组筛选与可选本地 640×360 预览图。
- **精准输入与视口引擎（`libs/uu_session`）**：支持屏幕触控（光标随点移动）、相对触控板、原生多点触控、外接键鼠与虚拟鼠标浮层；内置 10% 画布外安全区、`0.8×–6.0×` 双指无极缩放、横竖屏自动重定位及全局 `ReleaseLedger` 防卡键账本。
- **紧凑五项主导航与控制中心**：横竖屏异构重排五项双字导航栏（`操作 / 鼠标 / 键盘 / 桌面 / 窗口`）、四边吸附悬浮球与分层控制中心（显示器/分辨率、画质/30–144 fps 帧率/编码偏好、声音/麦克风、防窥隐私屏、仅观看、画中画及实时网络遥测）。
- **三栏键盘与双向剪贴板**：系统输入法（防拼音预编辑泄漏）、横竖屏自适应可编辑快捷键网格（按远端系统自动切换 `Win/Alt` ↔ `Cmd/Opt`）、停靠与可拖动缩放悬浮电脑键盘，以及剪贴板自动同步与四功能手动面板（最大 128 KiB UTF-8）。
- **内置 490 套键鼠映射方案与可视化编辑器**：支持 10 大分类筛选、实时搜索与 16:9 布局大图预览；支持自定义单键/组合键、8 向摇杆、3D 视角、宏时间线与轮盘/列表收纳夹，并支持本地 JSON 导入导出。
- **文件传输与远端目录浏览**：支持发送照片/视频/文件、通过官方 `FileBrowser` 协议浏览远端电脑磁盘并多选下载至手机，以及后台持续传输与导出保存。
- **实体按键替代**：在 **设置 → 实体按键替代** 可按需开启 `右 Ctrl → 远端 Win` 与 `Alt+Caps Lock → 远端 Alt+Tab`（不依赖无障碍权限）；Android 16 QPR2（API 36.1+）支持前台远控窗口内系统键盘捕获。
- **可信设备鉴权与安全存储**：Ed25519 挑战响应配对（**设置 → 本机配对信息**）；设备私钥与保存的连接密码使用 Android Keystore / AES-GCM 加密保存；显式信任系统与用户 CA 证书链，绝不跳过 TLS 校验。
- **画中画与前台服务保活**：设备支持系统画中画时自动通过 PiP 展示实时画面并维持会话；无 PiP 能力或禁用权限时自动降级为 `specialUse` 前台服务常驻通知保活。

---

## MediaCodec 硬件编解码

原生媒体管线集成于 `deps/submodules/minirtc`，在 Android 上默认优先启用 MediaCodec 硬件解码并直接提交至显示 `Surface`：

- **H.265 (HEVC Main 8-bit 4:2:0)**：具备硬件解码能力时自动参与协商。
- **H.264 / AV1**：优先硬件解码，不可用时分别回退至 OpenH264 与 dav1d 软件解码。
- **音频**：48 kHz 单声道 Opus 解码与 PCM 播放，支持静音与麦克风上行。
- 当前仅面向 `arm64-v8a` 构建（不包含 Android 被控端、x86 模拟器或 32 位 ABI）。

---

## 构建

### 环境要求

在 macOS 或 Linux 主机安装：

- **JDK 17+**（可使用 Android Studio 自带 JBR）
- **Android SDK Platform 36.1**、**Build Tools 36.0.0**、**NDK `28.2.13676358` (r28c)**
- **Xmake 3.1.1+**（位于 `PATH` 或通过 `XMAKE_BIN` 指定）、**Python 3.9+**（含 `setuptools` / `wheel`）、**Git**、**CMake**

### 本地命令行构建

先在仓库根目录初始化子模块：

```sh
git submodule update --init --recursive
```

配置环境并构建 Debug APK（原生库使用优化的 Release 编译配置以确保解码性能）：

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
cd apps/android
./gradlew :app:assembleDebug
```

输出文件：`apps/android/app/build/outputs/apk/debug/app-debug.apk`（支持 16 KB ELF / APK 页对齐）。安装到设备或 arm64 模拟器：

```sh
"$ANDROID_HOME/platform-tools/adb" install -r app/build/outputs/apk/debug/app-debug.apk
```

也可直接用 Android Studio 打开 `apps/android`。构建 Release 未签名包使用 `./gradlew :app:assembleRelease`。

> 原生构建由 `scripts/build_native.py` 调度 `native/xmake.lua`，直接编译并静态链接 MiniRTC、`crossdesk_wire`、`crossdesk_file_browser` 与 `uu_session` 到 `libcrossdesk_android.so`（含 `-lz` 供 490 套预设解压）。构建产物与依赖缓存隔离在 `apps/android/.native/` 与 `apps/android/native/.xmake/`。

---

## 验证与测试

在 `apps/android` 目录可执行以下本地校验：

```sh
# 1. C++ 原生协议、帧队列与会话引擎单测
python3 test/run_native.py

# 2. APK 完整性、arm64 ABI、16 KB 对齐、离线隐私政策与许可资料校验
python3 test/verify_apk.py app/build/outputs/apk/debug/app-debug.apk

# 3. Android 设备/模拟器仪器化测试（仅卸载测试包，保留应用连接数据）
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
"$ANDROID_HOME/platform-tools/adb" install -r app/build/outputs/apk/debug/app-debug.apk
"$ANDROID_HOME/platform-tools/adb" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$ANDROID_HOME/platform-tools/adb" shell am instrument -w -r cn.crossdesk.mobile.test/androidx.test.runner.AndroidJUnitRunner
"$ANDROID_HOME/platform-tools/adb" uninstall cn.crossdesk.mobile.test
```

多台设备连接时，在 `adb` 命令中附加 `-s <设备序列号>`。仓库根目录的跨端核心单测参见 [docs/SESSION_ENGINE.md](../../docs/SESSION_ENGINE.md)。

---

## CI 工作流与 Release 签名

- [`.github/workflows/release.yml`](../../.github/workflows/release.yml)：推送 `v*` 标签后统一构建 macOS、Android、iOS 三端二进制并发布 GitHub Release（自动生成 ChangeLog 与 `SHA256SUMS.txt`）。Android 作业验证 16 KB 对齐、包名、ABI、隐私政策与构建元数据，并**始终**在独立无源码 `sign-android` 作业中完成 `zipalign -P 16` 与 `apksigner` 签名发布直接可安装的 `crossdesk-mobile-android-arm64-<version>.apk`（不再发布 `-unsigned` 标签包）：配置下方 Secrets 时使用项目持久化发布密钥库，未配置时自动通过 `keytool` 生成免费 RSA-4096 PKCS12 证书完成签名。
- [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml)：在 PR 与 `main` 推送时执行三端版本一致性检查、文档校验与 C++ 核心单元测试。

### Release 签名配置（推荐用于跨版本覆盖升级）

在仓库 **Settings → Secrets and variables → Actions** 配置以下免费自建密钥库 Secrets：

| Secret | 说明 |
| :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | PKCS12/JKS 发布密钥库文件的 Base64 内容（自动忽略空白字符） |
| `ANDROID_KEYSTORE_PASSWORD` | 密钥库密码 |
| `ANDROID_KEY_ALIAS` | 发布私钥 alias |
| `ANDROID_KEY_PASSWORD` | *（可选）* 发布私钥密码，未配置时默认与 `ANDROID_KEYSTORE_PASSWORD` 一致 |

本地生成长期发布密钥库示例（保存在仓库外并妥善备份）：

```sh
keytool -genkeypair -storetype PKCS12 -keystore /path/outside/repo/crossdesk-release.p12 \
  -alias crossdesk-release -keyalg RSA -keysize 4096 -validity 10000
```

如需持续覆盖升级，请始终使用同一发布私钥，并在每次发布时递增 `apps/android/gradle.properties` 中的 `crossdeskVersionCode`。

---

## 隐私与开源资料

- 离线隐私政策见 [PRIVACY.md](../../PRIVACY.md)，打包至 APK 并在首次联网前请求显式同意；可在 **设置 → 隐私 → 隐私与授权** 随时查阅或撤回授权。
- 应用遵循 `GPL-3.0-only`，MiniRTC 遵循 `LGPL-3.0-only`，OpenFEC 遵循 `CeCILL-C`。Gradle 构建通过 `scripts/generate_notices.py` 自动生成轻量 `ThirdPartyLicenses.json`、`THIRD_PARTY_NOTICES.txt`、`SourceMetadata.json` 及随包离线构建说明，可在应用内 **设置 → 关于** 离线查阅。
