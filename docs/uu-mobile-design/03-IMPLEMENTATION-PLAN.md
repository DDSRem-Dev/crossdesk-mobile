# CrossDesk Mobile (UU Interaction Edition) — 全量可施行开发与验证计划

> **交付模式**：一次性全量闭环交付（按 M0 → M7 共 8 个可独立编译、可独立验收的工程里程碑严格推进，确保每一步都建立在已通过自动化回归的基座之上）。

---

## 1. 本地构建环境诊断与前置准备

根据对当前 macOS 开发机的环境探测结果，工具链就绪状态与初始化动作如下：

| 工具 / 依赖 | 当前主机状态 | 最低版本要求 | 准备命令（M0 启动时执行） |
| :--- | :--- | :--- | :--- |
| **Xcode & iOS SDK** | 已就绪 (`/usr/bin/xcodebuild`) | Xcode 16+ / iOS 16+ Deployment Target | 确认 `xcode-select -p` 指向正式 Xcode.app |
| **CMake / Java / ADB** | 已就绪 (`/opt/homebrew/bin/cmake`, `/usr/bin/java`, `/opt/homebrew/bin/adb`) | JDK 17+（推荐 Android Studio JBR） | 校验 `java -version >= 17` |
| **Xmake（关键缺失项）** | **未安装 (`xmake not found`)** | **Xmake 3.1.1+**（编译 MiniRTC / Wire / `uu_session` 必需） | `brew install xmake ninja pkgconf` |
| **Host Python 构建包** | Python3 已就绪 | 需含 `pip`, `setuptools`, `wheel`（MiniRTC 依赖构建检查） | `python3 -m pip install --user setuptools wheel` |
| **Android SDK & NDK** | 需核对 `$ANDROID_HOME` | SDK Platform `36.1`、Build Tools `36.0.0`、NDK `28.2.13676358` | 通过 `sdkmanager` 安装对应 Platform 与 NDK r28c |

---

## 2. 八阶段实施路线图（Milestones M0 – M7）

```mermaid
flowchart LR
    M0["M0: 仓库基座与独立包名"] --> M1["M1: libs/uu_session C++17 核心与单测"]
    M1 --> M2["M2: FileBrowser 双端桥接与矢量资产生成"]
    M2 --> M3["M3: 8层会话容器、视口手势与虚拟/实体鼠标"]
    M3 --> M4["M4: 悬浮球、四项导航与控制中心全栈抽屉"]
    M4 --> M5["M5: 三标签键盘、IME 差分、悬浮键盘与快捷键编辑"]
    M5 --> M6["M6: VK 按键映射全体系 + 宏编辑器 + 轮盘/列表功能夹"]
    M6 --> M7["M7: UU 文件传输页、剪贴板防回环与双端总验收"]
```

---

### Milestone 0（M0）：仓库基座初始化、桌面裁剪与独立包名并存改造

- **核心任务**：
  1. 在 `/Users/rem/Documents/Git/crossdesk-mobile` 初始化 Git 仓库，添加 `upstream`（`https://github.com/kunkundi/crossdesk.git`），检出并初始化子模块 `deps/submodules/minirtc`。
  2. 执行移动端专注化裁剪：将 `apps/desktop/src/gui/runtime/cursor_image_decode.cpp` 迁移至 `libs/controller/src/cursor_image_decode.cpp`，更新 `xmake.lua` 与 `apps/android/native/xmake.lua` 引用路径，默认设 `CROSSDESK_BUILD_DESKTOP=false`、`CROSSDESK_BUILD_CLI=false`，移除无需维护的桌面重型目录。
  3. **独立包名与共存改造（D6）**：
     - Android：更新 `apps/android/app/build.gradle` `applicationId = "cn.crossdesk.uuremote"`、应用名称、测试 Runner 包名及通知/存储作用域。
     - iOS：更新 `apps/ios/CrossDeskMobile.xcodeproj` `PRODUCT_BUNDLE_IDENTIFIER = "cn.crossdesk.uuremote.ios"`、显示名称与 Keychain 命名空间。
- **产出物**：可独立与官方 CrossDesk 并存安装并正常连接远端的基线 Android APK 与 iOS Simulator App。
- **验收命令与完成标准（DoD）**：
  - `cd apps/android && ./gradlew :app:assembleDebug` 成功产出 16KB 对齐的 `app-debug.apk`。
  - `xcodebuild -project apps/ios/CrossDeskMobile.xcodeproj -scheme CrossDeskMobile -configuration Debug -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- build` 零错误通过。

---

### Milestone 1（M1）：`libs/uu_session` C++17 跨端共享核心引擎与离线回归单测

- **核心任务**：
  1. 从 `/Users/rem/Documents/Git/uu_163_apk_research` 转换导出纯净静态配置至 `libs/uu_session/data/`：
     - `uu_key_dictionary.json`（融合 `key_codes.json` 103 规范键名、`native-keymap.json` iOS HID Usage ID & Android KeyCode → CrossDesk `Windows VK_*` 映射表、Win/Mac 14 项默认快捷键）。
     - `default_vk_plan.json`（清理非兼容字段后的标准 PC 13 键默认方案）与 `floating_keyboards/*.json`（用于 D5 悬浮键盘的比例布局定义）。
  2. 实现 `libs/uu_session` 全部 8 个 C++17 模块：
     - `UuViewport`（三套隔离坐标、`[0.0, 1.0]` 黑边拒点、`[0.8, 6.0]` 捏合超限丢弃与 `<1.0` 回弹、`8dp` 光标触边平移、切屏尺寸同步门禁）。
     - `UuGestureArbiter`（模式切换 `CancelAll`、`<300ms` 轻点 + `[70,100)ms` 随机释放、双击首点坐标复用、触控/指针拖拽、300ms 长按拖拽 + D5 单指长按右键开关、5 源右键含前置左键释放、双指 `60°` 夹角分类、分段加速滚轮 `ceil(a)/ceil(2a)/ceil(4a)`）。
     - `UuKeyMapper` & `ReleaseLedger`（单次粘滞组合键 + D5 常驻锁定修饰键、贪婪最长名快捷键解析、外设键重映射、全局引用计数 + 逆序 LIFO 防卡键账本）。
     - `UuVkModel`、`UuMacroEngine`（`0..99999` 逐字符回滚与前导零失焦规范化、无 12 步硬上限、进度环 `max(500, T)`、中断自动释放）、`UuFolderEngine`（轮盘 `2..6` / 列表 `2..10` 的 `N/K/M` 守卫、`[空, S]` 两槽一键合法态、IEEE-754 `float32` 逐步舍入三半径 `I/J/K` 与 5 槽 `306°` 扇区表）。
     - `UuProtocolAdapter`（输出 `CrossDesk::RemoteAction` 与显示桌面/所有窗口/任务管理器合成快捷键）。
  3. 编写 `libs/uu_session/tests/` 单元测试套件，直接导入 `uu_163_apk_research/analysis/{gestures,keyboard-behavior,dynamic/folder-geometry}.json` 中的黄金样本逐条断言！
- **产出物**：`libuu_session.a` 静态库与全套主机 C++ 自动化单元测试可执行程序。
- **验收命令与完成标准（DoD）**：
  - `xmake f -m debug && xmake b uu_session_tests && xmake run uu_session_tests` **100% 用例通过**（包含：`float32` 轮盘在 `scale=1` 与 `scale=2` 下 `S140/I65/J21/K20` 与 `S274/I132/J42/K20` 精确字节一致、宏输入 `0000012`/`123456`/`999999`/空串失焦全部匹配、所有中断路径 `ReleaseLedger` 零残留按键）。

---

### Milestone 2（M2）：`FileBrowser` 双端原生桥接扩展与自绘矢量资产管线

- **核心任务**：
  1. **打通官方 `FileBrowser` 与系统锁定命令**：
     - Android：在 `apps/android/native/xmake.lua` 加入 `file_browser.cpp`（开启 C++20）与 `uu_session`；在 `rtc_bridge.cpp` / `NativeSession.java` 新增 `listRemoteDirectory(path)`、`cancelList(id)`、`downloadRemoteFiles(paths, destDir)`、`cancelTransfer(id)`、`lockWorkstation()` 及 `supportsFileBrowser` 能力透传；新增 `UuSessionBridge.java` 封装 `uu_session` JNI 调用。
     - iOS：在 `apps/ios/scripts/build_minirtc_ios.sh` 将 `crossdesk_file_browser` 与 `uu_session` 静态归档合并进 `libCrossDeskMiniRTC.a`；在 `CrossDeskRTCBridge.h/.mm` 与 `UuSessionBridge.h/.mm` 暴露对等接口。
  2. **构建自绘矢量资源生成脚本 (`scripts/generate_uu_assets.py`)**：
     - 用参数化 SVG 几何定义全部 ~45 个会话工具/键盘/功能夹矢量图标与 16 种高精度光标，自动生成 Android `res/drawable/*.xml` 与 iOS `Assets.xcassets/*.imageset`，接入 Gradle `preBuild` 与 Xcode 脚本。
- **产出物**：双端扩展后的 JNI/ObjC++ 桥接层、自动生成的全套矢量图标与光标资源。
- **验收命令与完成标准（DoD）**：
  - 运行 `python3 apps/android/test/run_native.py` 扩展协议测试通过；Android APK 与 iOS Simulator 编译通过且包内无任何第三方侵权位图。

---

### Milestone 3（M3）：8 层会话容器、视口手势、本地光标、虚拟鼠标与外设输入层（双端）

- **核心任务**：
  1. 在 Android（`cn.crossdesk.mobile.uu.*`）与 iOS（`UuSession/*`）建立 **8 层 Z-Order 会话根视图**，替换 `MainActivity` 与 `ContentView` 进入会话后的挂载入口（完整保留首页、连接鉴权、PiP 与后台服务生命周期挂钩）。
  2. 接入 L1 视频缩放平移容器 + L2 手势捕获视图 + 本地热点光标渲染层（支持远端自定义光标位图与内嵌光标自动消隐、`8dp` 触边带动画面平移）。
  3. 实现 UU 风格**屏幕虚拟鼠标 / 可拖动虚拟触控板浮层**（折叠球/展开触控板切换、独立左/中/右键按住态与滚轮条、面板拖动与指针触控分离、隐藏时自动排空已按按钮）。
  4. 接入 L8 物理鼠标（`120` 刻度物理滚轮、相对/绝对坐标去重、Android Pointer Capture / iPadOS `GCMouse` & `UIPointerInteraction`）与物理键盘捕获（含 `Right Ctrl→Win`、`Right Alt→Esc`、`Left Alt+Caps→Tab` 及热插拔设备级 `ReleaseLedger.FlushDevice`）。
- **产出物**：可流畅进行触控模式、指针模式、原生 10 点触控、虚拟鼠标及外接键鼠操控的双端会话基础层。
- **验收标准（DoD）**：
  - 验证黑边点击零误触、`[0.8, 6.0]` 缩放与 `<1.0` 回弹、双指 `60°` 滚轮/缩放无串扰、拖拽中次指轻点右键先松左键、单指长按拖拽与 D5「单指长按右键」切换生效。

---

### Milestone 4（M4）：悬浮球、横竖屏异构四项导航与控制中心全栈抽屉（双端）

- **核心任务**：
  1. 实现 `40dp` **悬浮工具球**（`>50px` 拖动阈值、`400ms` 四边弹性吸附、`2000ms` 半透明缩进怠速、`WHEN_VK / ALWAYS / NEVER` 自动隐藏策略）。
  2. 实现**横竖屏异构四项主导航栏**（横屏最右竖排 `操作/键盘/显示桌面/显示所有窗口`；竖屏底部横排 `显示所有窗口/显示桌面/键盘/操作`；支持设备级顺序记忆）。
  3. 实现**控制中心抽屉栈**（横屏右侧抽屉 / 竖屏下部可滚动面板，维护独立子页返回栈）：
     - 顶部可横滑快捷栏（退出远控、旋转屏幕、声音、仅观看、小窗模式、可选麦克风快捷入口）。
     - 输入模式卡（启用按键映射开关及当前方案快捷入口、屏幕触控/鼠标指针分段控件、虚拟鼠标开关、条件项原生多点触控）。
     - **显示子页**（30/60/120/144 帧率、流畅/高清/原画画质与偏好、多显示器选择器、远端分辨率选择器、自适应防遮挡开关）。
     - **安全子页**（隐私屏开关与异常黄条提示、远控结束自动锁屏、剪贴板自动同步开关）。
     - **外设子页**（已连接物理键鼠状态列表与按键替换设置、麦克风采集与权限流）。
     - **更多 / 高级选项 / 网络状态 / 系统快捷操作 / 3 步横屏操控指南**（在高级选项中提供 D5 三项增强开关；系统操作提供锁定桌面、Windows `Ctrl+Alt+Del`、任务管理器/强制退出面板；操控指南点击主动切换横屏展示 3 步图文引导）。
- **产出物**：完整的 UU 控制中心导航与全部会话设置交互闭环。
- **验收标准（DoD）**：
  - 横竖屏切换时导航栏与控制中心按异构拓扑精准重排（非变形缩放）；子页返回栈与 Android 系统返回手势逐级回退无误；帧率/分辨率/隐私屏请求超时或拒绝时平滑回退不假蓝。

---

### Milestone 5（M5）：三标签键盘、IME 字素簇差分、悬浮缩放键盘与全屏快捷键编辑器（双端）

- **核心任务**：
  1. 实现 L5 **三标签键盘面板**（`输入法 / 快捷键 / 电脑键盘` + 右侧 `×` 关闭）：
     - **输入法（IME）**：Android `InputConnectionWrapper` 预编辑缓冲隔离；iOS `markedTextRange` 保护 + **Unicode 字素簇（Grapheme Cluster）快照差分**（完美支持中文拼音、语音听写修改与 Emoji 单次退格）。
     - **两页电脑键盘（Legacy 默认基线）**：顶部常驻栏（`组合键模式 + Control/Shift/Option(Alt)/⌘(Win)`）+ 横竖屏差异化重排的两页键位 + 行间轻扫翻页 + 单次组合键释放逻辑。
     - **D5 增强开关落地**：① 开启「电脑键盘悬浮模式」后切换为基于 `floating_keyboards/*.json` 比例布局的可拖拽、`0.75x–1.0x` 可缩放悬浮键盘；② 开启「修饰键常驻锁定」后支持双击或上滑 `48dp` 锁定修饰键。
  2. 实现**快捷键网格与全屏深色编辑器**：
     - 横屏 9 列 / 竖屏 5 列流式网格，Win/Mac 自动切换 `Win/Alt` ↔ `Cmd/Opt` 显示别名。
     - 编辑模式（首项虚线 `＋添加`、红圆减号删除、长按拖拽排序、还原默认、完成落盘）。
     - 全屏 `#FF28282F`「按键编辑」页（横屏双字段并列+单页选键，竖屏上下堆叠+两页选键；1~4 键去重保序、别名校验、屏幕旋转保草稿、取消无损退出）。
- **产出物**：双端全功能键盘、IME 与自定义快捷键系统。
- **验收标准（DoD）**：
  - 复现 [28-real-input-validation.md](file:///Users/rem/Documents/Git/uu_163_apk_research/reports/28-real-input-validation.md) 全部真实输入链路（Win/Mac 中文输入法下 `A/S/D` 组字、`Enter` 提交、退格、`Ctrl/Cmd+A` 全选后直接按 `4/5` 替换且修饰键自动解除高亮而组合模式勾选保留）。

---

### Milestone 6（M6）：游戏按键映射全量体系（`VKWidget` + 宏时间线 + 轮盘/列表功能夹，双端）

- **核心任务**：
  1. **L3 运行态虚拟控件层**：完整渲染与驱动 8 类控件（单键普通按住/按住移动视角/单击锁定波纹、4 类内置功能键 `一键隐藏/键盘输入/右键模式/快捷放大`、组合键、8 向 WASD/方向摇杆 + 左下象限自由摇杆代理、双向/单向滚轮、带圆环进度动画的宏按键、点击展开/失焦折叠的轮盘功能夹与两列列表功能夹）。
  2. **操控方案库与管理页（浅色全屏）**：内置默认方案 + 我的方案列表、卡片三点菜单打开**大幅蓝灰预览弹窗**（删除红/复制/应用/导出分享 JSON/编辑）、新建方案与剪贴板/文件 JSON 导入、全局其他设置（透明度 `0..100`、按键缩放 `1.0..3.0`、镜头灵敏度 `0..100`、双指缩放门禁、点击震动）。
  3. **画布主编辑器**：实时视频背景、左上方案名改名、右上 `单个按键 / 组合键 / 清空 / 取消 / 保存`、蓝圈选中描边与底部属性调节条（大小 `1..20` 档、不透明度、按住模式切换、删除）、脏草稿点取消弹出白卡确认框（*"是否退出当前设置？退出将不会保留按键方案的改动。"*）。
  4. **单键选键器与虚拟组合键编辑器（深色全屏）**：主键盘 / 鼠标按键与轮盘（剔除不支持的上下侧键）/ 功能键（7 项全齐）三大分类；组合键 `2~4` 键占位编辑。
  5. **宏时间线全屏编辑器**：深灰横向步骤时间线（红减删除连带清理相邻间隔、蓝加插入默认 `300ms` 后继占位、未填占位切步吐司拦截、内联间隔编辑严格绑定 `UuMacroEngine` `0..99999` 与前导零规则、`点击/按下/松开` 行为单选、清空二次确认框）。
  6. **轮盘（2–6 槽）与列表（2–10 槽）功能夹全屏编辑器**：候选多选页（摇杆过滤、已用键禁选、上限拦截）→ `#FF28282F` 排列编辑页（`42dp` 顶栏添加/减少栏位/保存 + 选中槽 `100ms` 滑出 `42dp` 二级属性条替换/移除/补键；严格按 `UuFolderEngine` `float32` 几何渲染两列渐变分隔表格与 5 槽 `306°` 等扇区轮盘；完整支持 `[空, S]` 两槽一键合法态保存与重开）。
- **产出物**：1:1 完整落地的游戏虚拟按键、宏与轮盘/列表功能夹系统。
- **验收标准（DoD）**：
  - 逐项通过报告 19–26 的全部边界操作序列（12+ 步宏增删与间隔边界、轮盘 6 槽/列表 10 槽上下限、`[A,空,S] -> [空,S]` 删除栏位 vs 移除按键区分、运行态宏中途关闭映射零卡键、容器旋转列表夹自动折叠与百分比重定位）。

---

### Milestone 7（M7）：UU 风格文件传输页（含远端目录浏览下载）、双向剪贴板与双端总验收

- **核心任务**：
  1. **浅色全屏文件传输页**：顶栏关闭 + 主机名；三大入口卡片（「发送照片＆视频」、「发送文件」、「从电脑下载文件到手机」——进入远端目录路径栈浏览器，支持返回上级、刷新取消旧请求、多选拉取到本地）；「传输中 / 已接收 / 已发送」三任务分组列表（离开页面后台继续传输、同名文件冲突逐项或全部确认、已完成接收文件一键导出分享）。
  2. **剪贴板双向同步体验闭环**：防回环文本去重、同步成功/失败轻提示（含“不再提示”持久化）与手动编辑发送弹窗。
  3. **全链路稳定性、防卡键压力测试与打包合规校验**：
     - 遍历切后台、自动进入 PiP、从 PiP 返回、关闭 PiP、来电/锁屏、外设热插拔、切换显示器、切换仅观看、网络闪断等 10 类中断场景，验证 `ReleaseLedger` 100% 释放远端键鼠状态。
     - 执行官方包完整性与许可证脚本：`python3 apps/android/test/verify_apk.py` 与 `python3 apps/ios/scripts/verify_app_bundle.py`。
- **产出物**：可正式签名安装、与官方 CrossDesk 桌面端无缝协同的 Android Release/Debug APK 与 iOS App Bundle / IPA。

---

## 3. 风险识别与前置应对预案（对齐报告 27 第 14 节 P0/P1 边界）

| 风险点 | 根因分析 | 本方案工程应对措施 |
| :--- | :--- | :--- |
| **R1：不同手机屏幕密度/刘海下文字截断或功能夹命中框偏移（对应 `P0-01`）** | 原版逆向采样基于 MuMu `2560×1440` `density=360`，真机灵动岛/挖孔屏与系统大字号会影响 `wrap_content` | 1. 功能夹与轮盘几何严格走 `UuFolderEngine` `dp -> px` `float32` 公式而非硬编码截图 px；<br>2. 槽位文本组件实现双端一致的 `AutoResizeMaxLinesText`（最多 2 行，`10sp..16sp` 自适应缩字 + `END` 省略），按钮采用 `minWidth/minHeight` + `wrap_content`；<br>3. 所有悬浮层与底部面板强制消费系统实时 `WindowInsets.Type.systemBars() \| displayCutout()` / `safeAreaInsets`。 |
| **R2：复杂手势切换、宏挂起或切后台导致远端电脑 `Ctrl/Alt/Shift/左键` 卡死（对应 `P0-03`）** | 原版 Legacy 在宏 `Job.cancel()` 与 `Activity.onDestroy` 存在未发 `release` 的代码缺口 | 在 C++ 核心统一收口 `ReleaseLedger`，所有按键/鼠标按下必须经账本登记；模式切换、右键抢占拖拽、宏取消、进 PiP、`onStop` / `scenePhase != .active` 均强制触发 `FlushSource` / `FlushAll`，且在 CrossDesk 协议层配合 `ControlType::keyboard_state` 空快照双重兜底。 |
| **R3：iOS 系统对后台连接、手动小窗与物理快捷键的系统级限制** | iOS 无 `SYSTEM_ALERT_WINDOW` 任意悬浮窗，且系统级拦截 `Cmd+Tab / Cmd+Space` | 1. 小窗模式在 iOS 使用官方已验证的 `AVPictureInPictureController`（实时视频小窗保活）；<br>2. 被 iOS 系统拦截的 `Cmd+Tab / Cmd+Space` 可通过 UU 快捷键面板或屏幕电脑键盘一键发往远端 macOS/Windows。 |
| **R4：老版本 CrossDesk 桌面被控端缺少部分新版能力（如 `supports_file_browser` / `supports_text_input`）** | 用户连接的电脑端可能是旧版 CrossDesk | 严格遵循 `HostInfo` 动态能力门禁（对应 `P0-02`）：`supports_text_input == false` 时纯 ASCII 自动回退按键序列、中文提示走剪贴板；`supports_file_browser == false` 时保留发送/接收文件并对“从电脑下载”给出清晰的升级电脑端提示，绝不崩溃或假死。 |
