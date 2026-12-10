# CrossDesk Mobile (UU Interaction Edition) — 总体架构与仓库组织设计

> **文档状态**：已确认基线（v1.0）  
> **目标仓库**：`/Users/rem/Documents/Git/crossdesk-mobile`  
> **上游基座**：[`kunkundi/crossdesk`](https://github.com/kunkundi/crossdesk)（`GPL-3.0-only`）  
> **交互规格基线**：`/Users/rem/Documents/Git/uu_163_apk_research/reports/27-final-replication-design.md`（网易 UU 远程 Android `4.50.1` 逆向与动态实测统一规格）

---

## 1. 项目目标与已确认的六大架构决策

本项目旨在构建一套完整的 **Android + iOS 远程桌面控制端软件**：**100% 复用 CrossDesk 官方客户端成熟的连接、信令、安全、零拷贝硬件解码与后台保活底座**，同时**彻底替换远程会话（In-Session）的界面布局与交互逻辑**，实现与网易 UU 远程一致的操控手感、横竖屏自适应工具栏、键盘/快捷键体系、文件传输体验及全套游戏虚拟按键（含宏时间线与轮盘/列表功能夹）。

| 编号 | 决策维度 | 已确认方案 | 核心工程约束 |
| :--- | :--- | :--- | :--- |
| **D1** | **仓库形态与上游同步** | 派生官方 `crossdesk` 仓库并专注移动端 | 保留 `deps/submodules/minirtc`、`libs/wire`、`libs/controller`、`apps/android`、`apps/ios`、`localization`、`scripts` 与移动端 CI；默认屏蔽 `apps/desktop` 与 `apps/cli` 重型构建，保留 `git remote upstream` 同步官方底层协议更新的能力。 |
| **D2** | **双端技术栈与共享层** | **双端原生 UI + C++17 共享 UU 会话核心 (`libs/uu_session`)** | 保留 Android 原生视图（`MediaCodec -> Surface` 零拷贝）与 iOS SwiftUI/UIKit（`VideoToolbox -> AVSampleBufferDisplayLayer` 零拷贝 + 原生 PiP）；将手势仲裁、三套坐标、键码映射、`ReleaseLedger` 防卡键账本、快捷键解析、虚拟按键/宏/功能夹状态机与 `float32` 几何公式统一沉淀至 `libs/uu_session`。 |
| **D3** | **被控端协议兼容边界** | **严格兼容官方未修改的 CrossDesk 桌面被控端** | 隐藏官方协议不支持项（鼠标侧键、远端虚拟手柄设备、自定义 Mbps 滑块、被控端系统静音、屏保壁纸库、远端同步画笔、重启/关机 RPC）及全部 UU 商业/VIP/云电脑/MuMu 私有项；「显示桌面/所有窗口/任务管理器」由客户端按目标系统合成快捷键；**在 JNI/ObjC++ 桥接官方现成 C++ `FileBrowser` 以打通「从电脑下载文件到手机」**。 |
| **D4** | **游戏虚拟按键范围** | **一次性全量 1:1 交付** | 首版完整覆盖单键（按住/按住移动/单击锁定/4 类内置功能键）、组合键（2–4 键）、8 向 WASD/方向摇杆（含左下象限动态代理）、双向/单向滚轮、**宏时间线编辑器与执行器**、**轮盘功能夹（2–6 槽）与列表功能夹（2–10 槽）**及画布编辑器、本地 JSON 方案管理。 |
| **D5** | **交互基线与增强开关** | **Legacy 生产界面为默认 1:1 基线 + 实用增强开关** | 默认严格对齐报告 27 的 Legacy 生产行为，并强制启用全局 `ReleaseLedger` 防卡键账本；在「高级选项 / 键盘设置」额外提供 3 项可选开关：① 单指长按触发右键；② 电脑键盘悬浮可拖动/缩放模式（0.75x–1.0x）；③ 修饰键双击/上滑常驻锁定。 |
| **D6** | **应用标识与视觉资产** | **指定包名与名称 + 全量重绘矢量图标与光标** | Android 使用 `applicationId`（`cn.crossdesk.mobile`），iOS 使用 `PRODUCT_BUNDLE_IDENTIFIER`（`cn.crossdesk.mobile.ios`），应用显示名统一为 `CrossDesk Mobile`；严格按 UU 色板与几何尺寸使用代码/SVG/VectorDrawable/PDF 矢量重绘全套图标与 16 种光标，不打包网易原始商标与位图。 |

---

## 2. 系统四层架构设计

```mermaid
flowchart TD
    subgraph UI_Layer["第 4 层：双端原生界面层 (Dual Native UI)"]
        direction LR
        subgraph Android_App["Android 原生端 (apps/android - Java 17 / Kotlin + Views)"]
            A_Home["官方复用层：首页 / 最近连接 / 在线状态 / 设置 / 配对 / 隐私 / 公告 / PiP & 前台服务"]
            A_Session["UU 会话层 (cn.crossdesk.uuremote.session.*)：8 层 Z-Order 容器 / 控制中心 / 键盘 / 快捷键 / VK 画布 / 宏 / 功能夹 / 文件页"]
        end
        subgraph iOS_App["iOS 原生端 (apps/ios - Swift / SwiftUI + UIKit)"]
            I_Home["官方复用层：ContentView 首页 / 最近连接 / 设置 / Keychain 配对 / 公告 / AVKit PiP"]
            I_Session["UU 会话层 (Session/*)：8 层 ZStack+UIKit 容器 / 控制中心 / 键盘 / 快捷键 / VK 画布 / 宏 / 功能夹 / 文件页"]
        end
    end

    subgraph Bridge_Layer["第 3 层：平台原生桥接层 (JNI & Objective-C++)"]
        A_JNI["Android JNI Bridge (apps/android/native/rtc_bridge.cpp + uu_jni_bridge.cpp)"]
        I_ObjC["iOS ObjC++ Bridge (apps/ios/CrossDeskMobile/Bridge/CrossDeskRTCBridge.mm + UuSessionBridge.mm)"]
    end

    subgraph Shared_UU["第 2 层：跨端共享 UU 会话交互核心 (libs/uu_session - C++17)"]
        UU_Viewport["UuViewport：三套隔离坐标 / [0.8, 6.0] 缩放 / 8dp 光标触边平移"]
        UU_Gesture["UuGestureArbiter：五布尔仲裁 / 触控与指针模式 / 5 源右键 / 双指 60° 分类与分段滚轮"]
        UU_KeyLedger["UuKeyMapper & ReleaseLedger：规范键名→Win VK / 粘滞与常驻修饰键 / 贪婪快捷键解析 / 全局逆序防卡键账本"]
        UU_VK["UuVkEngine：方案 JSON / 8 向摇杆 XOR / 按住移动与锁定 / 宏 0..99999 校验与时间线 / 轮盘与列表功能夹 float32 几何"]
        UU_Adapter["UuProtocolAdapter：输出事件流 → CrossDesk RemoteAction & 合成系统动作"]
    end

    subgraph Core_Layer["第 1 层：CrossDesk 官方协议与媒体底座 (C++17/20)"]
        Wire["libs/wire (crossdesk_wire)：RemoteAction / Cursor / DisplayResolution / VideoSettings"]
        Ctrl["libs/controller：FileBrowser (远端目录浏览与下载) / DeviceTrust (Ed25519) / DirectConnection"]
        MiniRTC["deps/submodules/minirtc：WSS 信令 / libnice ICE / SRTP / MediaCodec / VideoToolbox / dav1d / Opus"]
    end

    A_Home --> A_JNI
    A_Session --> A_JNI
    I_Home --> I_ObjC
    I_Session --> I_ObjC

    A_JNI --> Shared_UU
    I_ObjC --> Shared_UU
    A_JNI --> Core_Layer
    I_ObjC --> Core_Layer

    UU_Viewport --> UU_Gesture
    UU_Gesture --> UU_Adapter
    UU_KeyLedger --> UU_Adapter
    UU_VK --> UU_KeyLedger
    UU_Adapter --> Wire
```

---

## 3. 仓库目录结构与职责边界

在 `/Users/rem/Documents/Git/crossdesk-mobile` 下采用如下工程结构（兼顾 `upstream` 低冲突同步与移动端纯粹性）：

```text
crossdesk-mobile/
├── .github/workflows/
│   ├── build-android.yml             # 复用并适配独立包名与 uu_session C++ 单测的 Android 构建流水线
│   ├── build-ios.yml                 # 复用并适配独立 Bundle ID 与 uu_session 的 iOS 构建流水线
│   ├── sign-android.yml              # Release APK 16KB 对齐与签名流水线
│   └── release-mobile.yml            # 双端独立标签发布流水线
├── deps/
│   └── submodules/
│       └── minirtc/                  # [上游原样保留] 官方 MiniRTC 子模块（ICE/SRTP/硬件与软件编解码）
├── libs/
│   ├── wire/                         # [上游原样保留] RemoteAction 线协议序列化与光标/分辨率结构
│   ├── controller/                   # [上游原样保留 + 抽取 cursor_image_decode] DeviceTrust、DirectConnection、FileBrowser
│   └── uu_session/                   # [全新核心] C++17 跨端共享 UU 会话交互与虚拟控件引擎
│       ├── include/uu_session/
│       │   ├── uu_types.h            # 基础几何、输入事件、平台枚举、配置开关
│       │   ├── uu_viewport.h         # 三套隔离坐标变换、本地缩放与光标触边平移
│       │   ├── uu_gesture_arbiter.h  # 触控/指针/多点触控识别器与五布尔仲裁机
│       │   ├── uu_keymap_ledger.h    # 规范键名映射、组合键状态机、快捷键解析器、全局 ReleaseLedger
│       │   ├── uu_vk_model.h         # 虚拟按键方案 JSON Schema、单键/组合键/摇杆/滚轮状态机
│       │   ├── uu_macro_engine.h     # 宏编辑器 0..99999 逐字符校验器与异步时间线步进器
│       │   ├── uu_folder_engine.h    # 轮盘(2..6)/列表(2..10)槽计数守卫与 IEEE-754 float32 精确几何计算
│       │   ├── uu_protocol_adapter.h # UU 内部动作 → CrossDesk RemoteAction / 合成系统快捷键翻译器
│       │   └── uu_session_facade.h   # 面向 JNI / ObjC++ 的统一线程安全会话控制器门面
│       ├── src/                      # 对应 C++17 实现文件
│       ├── data/                     # 编译嵌入或随包分发的纯净 JSON 数据表（key_codes、默认快捷键、默认 VK 方案、悬浮键盘比例表）
│       └── tests/                    # 纯主机 C++ 回归测试套件（直接回放 uu_163_apk_research 固定测试向量）
├── apps/
│   ├── android/                      # Android 客户端（applicationId: cn.crossdesk.uuremote）
│   │   ├── native/
│   │   │   ├── xmake.lua             # 链接 minirtc + crossdesk_wire + crossdesk_file_browser + uu_session
│   │   │   ├── rtc_bridge.cpp        # 官方媒体/信令 JNI + 新增 FileBrowser 与 lock_workstation 导出
│   │   │   └── uu_jni_bridge.cpp     # uu_session C++ 状态机 JNI 绑定
│   │   └── app/src/main/java/cn/crossdesk/mobile/
│   │       ├── [官方保留] MainActivity(首页/设置/公告/配对/PiP/保活宿主)、NativeSession、SecretStore、RecentConnections 等
│   │       └── uu/                   # 全新 UU 会话 UI 包（8 层叠层、控制中心、键盘、快捷键、VK/宏/功能夹编辑器、文件传输页）
│   └── ios/                          # iOS 客户端（Bundle ID: cn.crossdesk.uuremote.ios）
│       ├── scripts/
│       │   └── build_minirtc_ios.sh  # 扩展合并 libuu_session.a 与 libcrossdesk_file_browser.a 至 libCrossDeskMiniRTC.a
│       └── CrossDeskMobile/
│           ├── Bridge/               # CrossDeskRTCBridge(.h/.mm) 扩展 FileBrowser/Lock + UuSessionBridge(.h/.mm)
│           ├── [官方保留] ContentView(首页/设置/配对/公告)、NativeMetalVideoView(AVSampleBufferDisplayLayer+PiP) 等
│           └── UuSession/            # 全新 UU 会话 SwiftUI + UIKit 模块（与 Android 1:1 对齐的 8 层会话界面与编辑器）
├── localization/                     # [上游保留 + 扩展] catalog.json 补充 UU 会话交互词条（简中/英等）
├── scripts/
│   ├── generate_mobile_cursors.py    # 扩展生成 16 种高清矢量光标资源
│   ├── generate_uu_assets.py         # [新增] 从纯净矢量定义生成 Android VectorDrawable 与 iOS Asset Catalog PDF/SVG
│   └── version.py                    # 客户端统一版本管理脚本
├── docs/
│   └── uu-mobile-design/             # 本设计方案与实施蓝图文档集
└── xmake.lua                         # 根构建清单：默认 CROSSDESK_BUILD_DESKTOP=false, CROSSDESK_BUILD_CLI=false，声明 crossdesk_wire / crossdesk_file_browser / uu_session / 单元测试目标
```

### 上游同步与裁剪策略细节
1. **桌面代码零编译依赖**：官方 Android/iOS 唯一引用的桌面端源文件是 `apps/desktop/src/gui/runtime/cursor_image_decode.cpp`（单文件 PNG 光标解码器）。我们在初始化时将其复制到 `libs/controller/src/cursor_image_decode.cpp`（或保留该单文件路径），即可彻底移除 `apps/desktop` 其余大型 Slint/Rust/SDL3 目录，仓库体积减少 80% 以上。
2. **Git Upstream 追踪**：保留 `upstream` 远端指向 `https://github.com/kunkundi/crossdesk.git`。由于我们对 `libs/wire/`、`libs/controller/` 和首页非会话代码保持极小侵入（仅在 `NativeSession` / `CrossDeskRTCBridge` 增加 `FileBrowser` 与 `lock_workstation` 暴露，在 `MainActivity` / `ContentView` 的进入会话挂载点切换到 `UuSessionRoot`），后续上游协议升级可通过 `git fetch upstream && git cherry-pick` 平滑合入。

---

## 4. 官方复用模块 vs 全新替换模块边界表

| 功能域 | Android 现状与策略 | iOS 现状与策略 | 决策 |
| :--- | :--- | :--- | :--- |
| **WSS 信令、ICE 穿透、TURN 中继、IP 直连** | `NativeSession` + `rtc_bridge.cpp` + `DirectConnection` | `CrossDeskRTCBridge.mm` + `DirectConnection` | **100% 复用** |
| **Ed25519 可信设备配对与 Keystore/Keychain 加密** | `SecretStore` + `mobile_device_trust.cpp` | Keychain + `mobile_device_trust.cpp` | **100% 复用** |
| **TLS 系统/用户 CA 信任链导出与校验** | `NativeSession.exportTrust()` + Network Security Config | Security.framework + MiniRTC OpenSSL | **100% 复用** |
| **首页设备连接、最近连接网格、在线状态订阅、640×360 预览图** | `MainActivity` (`home`) + `HomeLayout` + `RecentConnectionPresence` + `RemotePreviewStore` | `ConnectionHomeView` + `RecentConnection` + `ThumbnailFileStore` | **100% 复用** |
| **应用设置、通知公告、版本升级检查、开源许可页** | `MainActivity` + `AnnouncementInbox` + `AppUpdateChecker` + `AboutPages` | `ContentView` + `AnnouncementInboxView` + `AppUpdateChecker` + `ThirdPartyLicensesView` | **复用（补充包名、新增许可证条目与全局默认会话偏好入口）** |
| **零拷贝硬件视频解码与渲染层** | `MediaCodec` H.265/H.264/AV1 → `ANativeWindow` (`SurfaceView`) + OpenH264/dav1d 软解兜底 | `VideoToolbox` H.265/H.264/AV1 + `dav1d` → `AVSampleBufferDisplayLayer` | **100% 复用底层渲染 View，外层包裹 UU 视口缩放平移容器** |
| **48kHz Opus 音频播放与手机麦克风采集上行** | `AudioPlayer` + `MicrophoneInput` | `AVAudioEngine` + `MicrophoneInput.h` | **100% 复用音频链路，接入 UU 控制中心开关** |
| **系统画中画（PiP）与 Android 前台服务保活** | `RemotePictureInPicture` + `RemoteSessionService` (`specialUse`) | `RemotePictureInPicture` (`AVPictureInPictureController`) | **100% 复用底层机制，接入 UU 控制中心「小窗模式」与自动进入设置，并在进入 PiP 时触发 `ReleaseLedger.FlushAll()`** |
| **远端文件目录浏览与下载 (`FileBrowser`)** | 官方 C++ 已实现但 JNI 未暴露 | 官方 C++ 已实现但 ObjC++ 未暴露 | **新增 JNI / ObjC++ 桥接，驱动 UU 文件传输页「从电脑下载文件到手机」** |
| **会话内视口手势、鼠标模式、虚拟鼠标/触控板** | 旧 `RemoteMouseInput` / `VirtualMouseBar` | 旧 `RemoteTouchInputView` / `VirtualMouseBar` | **全新替换（由 `libs/uu_session` + UU 原生视图驱动）** |
| **会话悬浮球、四项导航栏、控制中心及全部子抽屉** | 旧 `SessionControls` 三列菜单 | 旧 `RemoteSessionView` 圆形悬浮球十宫格 | **全新替换（UU 横竖屏异构四项导航 + 控制中心抽屉栈）** |
| **会话键盘（输入法 / 快捷键 / 两页电脑键盘 + 悬浮增强）** | 旧 `RemoteKeyboard` / `RemoteShortcutPanel` | 旧 `RemoteSystemKeyboard` / `RemoteShortcutPanel` | **全新替换（UU 三标签面板 + 全屏快捷键编辑器 + 可选 JSON 悬浮缩放键盘）** |
| **游戏按键映射（单键 / 组合 / 摇杆 / 滚轮 / 宏 / 轮盘与列表功能夹）** | 旧 `GamePadView`（最多 12 单键，无宏/功能夹） | 旧 `GamePadView.swift`（最多 12 单键，无宏/功能夹） | **全新替换（完整 1:1 UU `VKWidget` 运行层与全套可视化编辑器）** |

---

## 5. 独立包名、并存安装与 GPL-3.0 合规规范

1. **包名与本地存储标识（用户已确认）**：
   - **Android**：`applicationId = "cn.crossdesk.mobile"`，应用显示名 `CrossDesk Mobile`，测试包 `cn.crossdesk.mobile.test`。
   - **iOS**：`PRODUCT_BUNDLE_IDENTIFIER = "cn.crossdesk.mobile.ios"`，应用显示名 `CrossDesk Mobile`（构建时支持通过 Xcode Team / `DEVELOPMENT_TEAM` 签名安装）。
2. **许可证与构建元数据合规**：
   - 严格保留 CrossDesk `GPL-3.0-only` 许可证、OpenFEC `CeCILL-C` 声明及全部 25+ 第三方开源组件归属清单（`apps/android/scripts/generate_notices.py` 与 `apps/ios/scripts/generate_third_party_licenses.py`）。
   - 在“关于”页源码溯源信息中明确标注本仓库为基于 `kunkundi/crossdesk` 的移动端衍生版本及对应上游基准 Commit。
   - 所有 UI 图标、按钮背景、光标位图均由本项目 `scripts/generate_uu_assets.py` 根据几何参数自主生成（SVG/VectorDrawable/PDF），**零拷贝网易 APK 内的原始 PNG/WebP/Lottie 文件与“UU/网易”品牌字样**。
