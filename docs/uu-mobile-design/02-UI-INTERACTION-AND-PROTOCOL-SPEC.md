# 双端会话界面布局、交互规范与 CrossDesk 协议映射全表

> **适用范围**：Android (`apps/android`) 与 iOS (`apps/ios`) 进入远控连接后的全套会话内界面、横竖屏重排规则、平台专属输入适配（IME / 外设 / PiP）、CrossDesk 官方协议映射裁剪表与自绘矢量视觉设计 Token。

---

## 1. 会话根容器 8 层 Z-Order 叠层架构

进入远控会话后，Android（`UuSessionRootLayout : FrameLayout`）与 iOS（`UuRemoteSessionView : View + UIKit Overlay Hosting`）严格采用 **8 层独立全屏叠层**。**铁律：远端画面捏合缩放/平移仅作用于第 1 层视频渲染视图与第 2 层光标热点换算，第 3–8 层本地 UI 控件永远保持 1:1 屏幕物理尺寸，绝不随视频一起缩放！**

| Z 层（底→顶） | 层名称 | Android 组件实现 | iOS 组件实现 | 触摸命中与穿透规则 |
| :---: | :--- | :--- | :--- | :--- |
| **L1** | **远端视频与等待层** | `RemoteSurfaceContainer`（包裹官方 `SurfaceView` / `ANativeWindow` + 首帧加载态） | `RemoteVideoContainer`（包裹官方 `SampleBufferVideoView` + 首帧加载态） | 不消费触摸事件，仅按 `UuViewport` 输出的 `(frameLeft, frameTop, frameWidth, frameHeight)` 定位渲染。 |
| **L2** | **手势捕获、本地光标与虚拟鼠标层** | `UuGestureLayerView` + `UuCursorOverlayView` + `UuVirtualMousePanel` | `UuTouchCaptureUIView` + `UuCursorOverlay` + `UuVirtualMousePanel` | 光标层 `clickable=false / allowsHitTesting(false)`；虚拟鼠标折叠球/触控板仅自身矩形命中，面板拖动柄移本地 UI，触控区驱远端指针。 |
| **L3** | **游戏按键映射运行层 (`mode_vk`)** | `UuVkRuntimeLayout`（承载 8 类运行态 `VKWidget` + 左下象限动态摇杆代理） | `UuVkRuntimeOverlay`（承载 8 类运行态控件 + 左下象限动态摇杆代理） | 仅在启用按键映射时可见；控件命中区域外（空白画面）透传给 L2 处理游戏视角滑动或原生触控。 |
| **L4** | **非阻塞轻提示与横幅层** | `UuSessionBannerHost`（隐私屏异常警告横幅、剪贴板同步提示、网络波动/状态吐司） | `UuSessionBannerOverlay` | 仅告警横幅的关闭按钮可点（阻断穿透防误触桌面），其余区域完全透传。 |
| **L5** | **屏幕键盘与快捷键底栏/悬浮层** | `UuKeyboardPanelLayout`（顶栏三标签：`输入法 / 快捷键 / 电脑键盘` + 关闭 `×`；支持底部固定或 D5 悬浮缩放容器） | `UuKeyboardContainerView`（锚定 `UIKeyboardLayoutGuide` 的三标签栏 + 电脑键盘/快捷键面板 + D5 悬浮容器） | 面板矩形内拦截触摸并阻止穿透到远端桌面；面板上方空白处正常操作远端画面并触发光标键盘避让。 |
| **L6** | **悬浮球、四项主导航与控制中心抽屉栈** | `UuFloatingBallView` (`40dp`) + `UuPrimaryNavBar` + `UuControlCenterDrawerHost` | `UuFloatingBall` (`40pt`) + `UuPrimaryNavBar` + `UuControlCenterDrawerStack` | 抽屉展开时，抽屉外暗色遮罩层点击收起抽屉与导航（不穿透点击远端桌面）；收起后仅 `40dp` 悬浮球接收点击/拖拽。 |
| **L7** | **全屏模态与可视化编辑器层** | `UuModalHostLayout`（快捷键新增页、VK 方案库与大图预览弹窗、VK 画布编辑器、单键/组合键选键器、宏编辑器、功能夹编辑器、文件传输与远端目录浏览页、3 步横屏操控指南） | `UuFullScreenModalHost`（同左全套全屏深色/浅色子页面） | 激活时全屏拦截输入，且暂停 L2/L3 向远端发送实时操作（编辑画布内点键仅改本地草稿，绝不误发远端按键！）。 |
| **L8** | **硬件外设与系统返回拦截层** | 根视图 `dispatchKeyEvent` / `onGenericMotionEvent` / `OnBackPressedCallback` + `requestPointerCapture` | `UIKey` `pressesBegan/Ended` + `GCController` / `GCMouse` + `UIPointerInteraction` | 系统返回手势优先逐层关闭 L7 → L6 子页 → L6 控制中心 → L5 键盘；无展开面板时保持会话不断开。 |

---

## 2. 横竖屏双态异构重排规范（非机械旋转）

严格遵循 [27-final-replication-design.md §1.1 & §2.1](file:///Users/rem/Documents/Git/uu_163_apk_research/reports/27-final-replication-design.md#L39-L72)，横屏与竖屏采用专门设计的自适应拓扑，严禁仅做等比缩放：

| 页面 / 模块 | 横屏布局（Landscape） | 竖屏布局（Portrait） | 方向切换与安全区规则 |
| :--- | :--- | :--- | :--- |
| **悬浮球 (`40×40dp`)** | 初始停靠右缘偏上；拖动位移 `>50px` 触发移动，松手 `400ms` 吸附最近四边，静止 `2000ms` 半透明缩进怠速 | 同左，四边范围自动避让顶部刘海/灵动岛与底部横条 `safe_insets` | 屏幕旋转后按贴边比例重新吸附到新安全边界内。 |
| **四项主导航栏 (`#B3000000`)** | **最右侧竖向导航条**，从上到下依次为：<br>1. `操作`<br>2. `键盘`<br>3. `显示桌面`<br>4. `显示所有窗口` | **最底部全宽横向导航条**，从左到右依次为：<br>1. `显示所有窗口`<br>2. `显示桌面`<br>3. `键盘`<br>4. `操作` | 支持按设备记忆排序；点击 `键盘` 自动收起控制中心并打开键盘面板；点击 `显示桌面/所有窗口` 立即触发对应平台合成快捷键。 |
| **控制中心抽屉** | **右侧暗色毛玻璃/半透明抽屉**（紧贴右侧竖导航条左侧，宽约 `360dp`，内部纵向滚动，顶部快捷栏可横向滑动） | **下部全宽暗色半透明面板**（位于底部横导航条正上方，最高占屏约 `46%`，内容纵向滚动，严禁压缩卡片字号硬塞一屏） | 维护独立子页返回栈（`控制中心根页 -> 显示/安全/外设/更多/系统操作/高级 -> 选择器子页`），子页左上角返回回上一层抽屉。 |
| **两页电脑键盘（默认固定态）** | **宽屏紧凑两页**：顶部常驻栏（`组合键模式 + Ctrl/Shift/Alt(Opt)/Win(⌘)`）；第 1 页为数字行 + QWERTY + 退格/回车/空格（无独立符号行）；第 2 页为符号行 + F1–F12 + 编辑导航簇 + 方向键 | **双页分区重排**：顶部常驻栏不变；第 1 页含**独立符号行 + 数字行 + 字母行**；第 2 页采用 **6 列网格**（首行 `Esc/Tab/~/PrtScr/ScrLK/Pause`，下方 F1–F12 与编辑导航键及方向键，不重复第 1 页符号） | 底部双短线页码指示器；支持在键行间隙左右轻扫翻页。开启 **D5 悬浮键盘开关**后，切换为 `remote_keyboard_*.json` 比例渲染的圆角悬浮窗（支持顶栏拖拽移动与右下角 `0.75x–1.0x` 缩放）。 |
| **快捷键列表与编辑网格** | **9 列**流式等宽键帽网格（上行组合键文本，下行别名文本，保留双行层级） | **5 列**流式等宽键帽网格 | 编辑态首格变为虚线 `＋添加`，已有项右上角显示红底白横杠减号，支持长按拖拽排序、顶部「还原默认」与蓝色「完成」。 |
| **新增/编辑快捷键页 (`#28282F`)** | 「快捷键」与「快捷键名称」两输入框**左右并列**；底部本地选键键盘 **1 页**完整铺开 | 两输入框**上下排列**；底部本地选键键盘分 **2 页** | 正常屏幕旋转**保留当前未提交草稿**（优化原版强制旋转丢稿体验）；点顶栏「取消」直接放弃草稿返回列表。 |
| **文件传输主页与远端目录页** | 浅色宽屏双栏/居中卡片布局（顶栏关闭 + 主机名；三大操作入口横排；下方传输中/已接收/已发送三分组） | 浅色全屏单列标准流式布局 | 选文件期间临时抑制自动进入 PiP，离开文件页不中断后台正在传输的文件任务。 |
| **按键映射画布 / 宏 / 功能夹编辑器 & 3 步操控指南** | **全屏横屏工作区**（画布以实时远端视频为背景，宏与功能夹为 `#FF28282F` 深色全屏工作台） | **主动锁定/切换至横屏**（在竖屏下开启按键映射或点击「操控指南」时，自动请求 `SENSOR_LANDSCAPE`，关闭映射或退出指南后恢复用户原方向偏好） | 严格对齐报告 27 第 2.1 节，不凭空捏造无设计依据的竖屏宏/功能夹编辑页。 |

---

## 3. CrossDesk 官方协议映射、合成与裁剪全表（D3 核心规范）

在不修改任何一行 CrossDesk 官方桌面被控端代码的前提下，将 UU 全部会话操作精确映射如下：

### 3.1 原生协议直通与客户端合成能力表

| UU 界面入口与功能 | CrossDesk 协议实现方式 (`libs/wire` / `libs/controller`) | 平台差异与状态门禁规则 |
| :--- | :--- | :--- |
| **四项导航 → 显示桌面** | **客户端合成快捷键序列**（走 `ReleaseLedger` 事务）：<br>• Windows / Linux：`Win(0x5B) + D(0x44)`<br>• macOS：`F11(0x7A)`（或提供设置切换 `Cmd+F3`） | `viewOnly` 时禁用置灰；发出后不画虚假“已显示桌面”高亮态，以远端画面实际变化为准。 |
| **四项导航 → 显示所有窗口** | **客户端合成快捷键序列**：<br>• Windows：`Win(0x5B) + Tab(0x09)`<br>• macOS：`Ctrl(0x11) + Up(0x26)` (Mission Control)<br>• Linux：`Super(0x5B)` | `viewOnly` 时禁用置灰。 |
| **控制中心顶栏 → 退出远控** | 触发 `ReleaseLedger.FlushAll()` → 停止音频/麦克风 → 关闭会话返回首页 | 可配置是否弹出二次确认框（默认点击顶栏「退出远控」直接干净断开，物理返回键收起面板不断开）。 |
| **控制中心顶栏 → 旋转屏幕** | 本地方向切换：Android `setRequestedOrientation` (`SENSOR_LANDSCAPE` ↔ `SENSOR_PORTRAIT`)；iOS `UIWindowScene.requestGeometryUpdate(.iOS(interfaceOrientations:))` | 仅旋转手机本地布局与视口，不改远端显示器方向；iPad / Android 平板分屏模式跟随系统窗口。 |
| **控制中心顶栏 → 声音** | `NativeSession.control(audio_capture=2, 0/1)` + 本地 `AudioPlayer` / `AVAudioEngine` 静音开关 | 蓝色高亮表示手机端开启远端声音播放；明确文案为本机播放开关。 |
| **控制中心顶栏 → 仅观看** | 切换 `viewOnly`：开启瞬间执行 `ReleaseLedger.FlushAll()`、关闭麦克风、收起键盘、卸载点击/滚轮/VK 识别器（仅保留本地缩放平移） | 不仅是菜单置灰，底层输入仲裁层同步锁死新输入。 |
| **控制中心顶栏 / 更多 → 小窗模式** | • **Android**：顶栏/更多页支持「立即进入小窗」（调用 `enterPictureInPictureMode`）及「切后台自动进入小窗」开关（无系统 PiP 能力设备自动降级为官方前台常驻通知保活）<br>• **iOS**：展示「切换应用时自动进入画中画」开关（遵循 iOS `AVPictureInPictureController` 规范） | 进入小窗瞬间强制执行 `ReleaseLedger.FlushAll()`，隐藏本地光标、悬浮球与虚拟控件。 |
| **输入区 → 屏幕触控 / 鼠标指针 / 虚拟鼠标 / 原生多点触控** | • 触控/指针/虚拟鼠标 → `UuGestureArbiter` → `ControlType::mouse`（绝对 `(u,v)` / 相对 `(dx,dy)` / `wheel_delta`）<br>• 原生多点触控（仅 `HostInfo::supports_native_touch` 为真时显示开关） → `ControlType::touch_frame`（最多 10 指 + `supports_native_pen` 压感笔） | 开启「原生多点触控」与「启用按键映射」互斥；被控端不支持原生触控时自动隐藏该开关。 |
| **显示页 → 帧率 / 画质 / 画面偏好** | `ControlType::video_settings` (`VideoSettingsMessage`)：<br>• **帧率**：`30 / 60`（当 `supports_high_frame_rate` 为真时解锁 `120 / 144`，无任何 VIP 角标！）<br>• **画质档位**：`流畅(Low=0) / 高清(Medium=1) / 原画(High=2)`<br>• **编码偏好**：`帧率优先(0) / 画质优先(1) / 均衡(2)` | 采用 `request_id` 乐观切换 + 5 秒超时/被控端拒绝自动平滑回滚，不伪造未生效状态。 |
| **显示页 → 显示器切换 & 分辨率切换** | • 多显示器列表（来自 `HostInfo::display_list`）→ `ControlType::display_id`<br>• 远端分辨率列表（来自 `HostInfo::display_resolutions`）→ `ControlType::display_resolution` | 选中新分辨率后等待对端确认与新视频关键帧到达再更新坐标 `frame` 与勾选态，并按服务器+设备 ID 本地记忆偏好。 |
| **显示页 → 自适应防遮挡** | 本地 `UuViewport` 键盘避让开关（默认开启）：呼出键盘时自动上移画面使最近点击点位于键盘顶边之上，收起键盘复位 | 纯客户端视口能力，全平台 100% 可用。 |
| **安全页 → 防窥（隐私屏）** | `ControlType::privacy_command` (`enable / disable`, `block_local_input=true`) + 监听 `privacy_status`（5 秒心跳陈旧检测、15 秒超时告警及底部异常黄条提示） | 仅在 `HostInfo::supports_privacy_screen` 为真时可用；确认成功后才显示开启态。 |
| **安全页 → 远控结束锁屏** | 读取 `HostInfo::lock_on_disconnect` 并在断开前发送 `ControlType::disconnect_lock_request`（10 秒确认超时机制） | 当 `other_controllers_connected` 为真或对端不支持时自动说明原因并禁用。 |
| **安全页 → 剪贴板同步** | 复用 CrossDesk `clipboard` 可靠数据流（上限 `128 KiB` UTF-8）：<br>• 支持「自动双向同步文本」开关（带哈希去重防回环，不自动代发 `Ctrl+V`，同步成功弹带“不再提示”轻吐司）+「手动预览/编辑发送面板」 | 进入 `viewOnly` 或后台时暂停自动上行；退出会话不清空用户手机系统剪贴板。 |
| **外设页 → 物理键盘 / 物理鼠标 / 麦克风** | • 实时枚举本机已连接 HID 键鼠设备列表（Android `InputManager.getInputDeviceIds()` / iOS `GCKeyboard.coalesced` & `GCMouse.mice()`）<br>• 物理键盘映射开关：`右 Ctrl → Win`、`右 Alt → Esc`、`左 Alt + Caps → Tab`<br>• **麦克风**：检查 `HostInfo::supports_microphone` + 系统录音权限后调用 `nMicrophone` / `setMicrophoneRequest`，支持「在控制中心顶部快捷栏显示麦克风图标」开关 | 权限拒绝或远端声卡忙碌（`MicrophoneState::busy`）时回退关闭态并吐司提示真实原因。 |
| **系统快捷操作页** | 按 `HostInfo::platform` 动态呈现真实可执行动作：<br>• **锁定桌面**：优先发 `ServiceCommandFlag::lock_workstation`，无服务时回退 `Win+L`（Win）或 `Ctrl+Cmd+Q`（Mac）<br>• **安全选项 (`Ctrl+Alt+Del`)**（仅 Windows）：发 `ServiceCommandFlag::send_sas`（需 `service_status.available`）<br>• **任务管理器 / 强制退出面板**：Windows 发 `Ctrl+Shift+Esc`，macOS 发 `Cmd+Opt+Esc` | 危险/系统动作点击后执行并收起抽屉，不混入无效按钮。 |
| **更多 → 文件传输（含从电脑下载）** | • **发送照片＆视频**：Android `PickVisualMedia` / `ACTION_OPEN_DOCUMENT` (`image/*, video/*`)；iOS `PHPickerViewController`<br>• **发送文件**：Android `ACTION_OPEN_DOCUMENT`；iOS `UIDocumentPickerViewController` → 走官方 64KiB 分块 ACK `FileTransferSession`<br>• **从电脑下载文件到手机**：当 `HostInfo::supports_file_browser == true` 时，通过新桥接的官方 C++ `crossdesk::FileBrowser::List` 浏览远端目录栈（初始根 `""` 列出磁盘/主目录），选中文件调用 `FileBrowser::Copy(..., download=true)` 拉取至本地会话接收目录，支持导出分享与同名冲突确认！ | 若旧版被控端 `supports_file_browser == false`，则隐藏或置灰提示“需升级电脑端 CrossDesk 以支持浏览远端目录”，发送与被动接收依然 100% 可用。 |
| **更多 → 网络状态 / 自动隐藏工具栏 / 高级选项 / 操控指南** | • **网络状态**：展示实时收发码率（视频/音频/数据/合计）、丢包率、提交 FPS、解码分辨率、编码器名称、端到端画面延时、平滑 RTT、P2P/TURN 模式与 SRTP 加密锁标<br>• **自动隐藏工具栏**：`按键映射启用时隐藏 / 全局隐藏 / 不隐藏`<br>• **高级选项**：集中承载 **D5 三项实用增强开关**（单指长按触发右键、电脑键盘悬浮缩放模式、修饰键常驻锁定）+「虚拟鼠标按键跟随指针」开关<br>• **操控指南**：全屏横屏 3 步交互图文引导 | 全部本地持久化（支持全局默认 + 按被控设备独立覆盖）。 |

### 3.2 明确隐藏与剔除的 UU 私有/不兼容项清单（保持界面零废项）
根据决策 **D3**，以下项目在 UI 中**彻底移除，不留无效占位**：
1. 全部 **VIP 会员角标**、会员升级横幅、中转加速付费广告、云电脑（挂机/定时关机/U 币提醒）、云盘挂载、MuMu 模拟器实例管理与终端子会话。
2. CrossDesk 线协议未定义的远端控制项：自定义 Mbps 码率滑块、全屏单窗口点选采集（`CaptureWindow`）、远端系统旋转屏幕（`FlipScreen`）、虚拟屏/超级屏驱动、HDR/色度采样切换、被控端系统扬声器静音/恢复、隐私屏保自定义壁纸上传库、远端桌面同步红笔批注、远端重启/关机 RPC、自动输入系统锁屏密码（自动解锁）、鼠标前/后侧键与虚拟 Xbox/PS 手柄方案。

---

## 4. Android 与 iOS 平台关键机制深度适配

### 4.1 系统输入法（IME）组字保护与差分算法
- **Android (`UuImeInputView` + `InputConnectionWrapper`)**：
  - `setComposingText(text, newCursorPosition)`：仅保存在本地预编辑缓冲，**绝不向远端发送任何拼音字母**。
  - `commitText(text, newCursorPosition)`：清空预编辑缓冲；若提交内容为独立换行 `"\n"` / `"\r"` / `"\r\n"`，发送 `VK_RETURN (0x0D)` 按下与抬起；其余字符串（含中文词组、全角标点、Emoji、语音听写整句）若 `supports_text_input` 为真则直接调用 `nText(utf8_bytes)`（否则对纯 ASCII 回退按键序列，非 ASCII 提示使用剪贴板）。
  - `deleteSurroundingText(before, after)`：无论参数值大小，单次触发**一次**远端 `VK_BACK (0x08)` 按下与抬起。
- **iOS (`UuHiddenSystemTextInput` : `UIView<UITextInput>`)**：
  - 实时追踪 `markedTextRange`：当处于中文拼音九宫格/全键盘候选组字期间（`markedTextRange != nil`），完全在本地吸收变更，不发远端事件。
  - 已确认文本维护**哨兵前缀 + Swift `Character`（Unicode Extended Grapheme Cluster 字素簇）快照**：当自动纠错或连续听写修改已发送后缀时，**按字素簇（而非 UTF-16 code unit！）计算公共前缀与需删除字符数**，在同一个串行 RTC 任务中先发 `N` 次 `VK_BACK (0x08)` 再发新后缀 `sendCommittedText`，**彻底根治原版 UU Compose 将单个 Emoji 误发两次退格的缺陷**！点击远端画面、按下回车或收起键盘时重置本地快照上下文。

### 4.2 视觉设计 Token 与自绘矢量图标规范（D6）

所有界面严格区分三大明暗场景，拒绝“千篇一律卡片风”：
1. **会话叠层（控制中心抽屉 / 四项主导航 / 运行态键盘）**：暗色半透明沉浸叠层
   - 主导航底色：`#B3000000`（70% 黑）
   - 控制中心抽屉底色：`#D918191E`（85% 深灰黑，iOS 叠加 `ultraThinMaterialDark` 质感），分组卡片底色 `#FF24262D`，卡片圆角 `12dp`
   - 主题品牌高亮蓝（`Brand1`）：常态 `#FF3A7BFC`，按下 `#FF275BD6`
2. **全屏深色专业编辑器（新增快捷键 / 单键与组合键选键器 / 宏时间线 / 编辑功能夹）**：不透明深色工作台
   - 页面根背景 `bg400`：`#FF28282F`
   - 编辑器顶栏（`42dp` 高）：`#99000000`（或 `#FF101013`），二级属性动作条（`42dp` 高）：`#70000000`，顶部分隔线 `1dp #1FFFFFFF`
   - 灰按钮常态 `#FF31353C` / 按下 `#FF242429`；属性动作灰按钮常态 `#FF313842` / 按下 `#FF4F5A6B`；禁用态统一 `#FF1F1F1F` 底 + `#FF48484D` 字；圆角 `4dp`
   - VK 控件与功能夹选中高亮描边：`#FF639CFF`；容器常态描边 `#1FFFFFFF`；功能夹列表补位禁用格 `#19FFFFFF`；轮盘选中扇区填充 `#CD3A7BFC`
3. **全屏浅色工具页（VK 操控方案列表 / 文件传输与远端目录浏览页）**：清爽浅色系（跟随官方首页明暗或标准 `#FFF5F6FA` 浅灰底 + `#FFFFFFFF` 白卡片 + `#FF1D1E22` 主文字），保持与 UU 方案库及文件页一致的层次感。
4. **自绘矢量图标管线 (`scripts/generate_uu_assets.py`)**：
   - 统一以纯净几何 SVG 模板定义全部 ~45 个工具栏/键盘/虚拟控件图标（操作、键盘、显示桌面、所有窗口、退出、旋转、声音、仅观看、小窗、触控、指针、虚拟鼠标、显示器、分辨率、防窥、锁屏、剪贴板、麦克风、文件、网络、指南、摇杆、宏、轮盘夹、列表夹、增删替换槽位等）与 16 种标准鼠标光标。
   - 构建脚本一键导出为 Android `res/drawable/*.xml` (`VectorDrawable`) 与 iOS `Assets.xcassets/*.imageset`（单色 Template PDF 矢量 + 多色光标 PNG），零外部版权风险、任意分辨率锐利无锯齿。
