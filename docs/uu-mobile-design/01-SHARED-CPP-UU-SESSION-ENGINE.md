# C++17 跨端共享 UU 会话交互引擎 (`libs/uu_session`) 详细设计

> **设计定位**：将所有与平台渲染无关、但对交互手感与 1:1 复刻精度至关重要的状态机、坐标数学、键码转换、防卡键账本、宏校验与功能夹 `float32` 几何插值统一封装为无锁/单线程驱动的纯 C++17 静态库 `uu_session`（`FileBrowser` 适配器使用 C++20）。Android 通过 JNI、iOS 通过 Objective-C++ 直接调用，保证双端行为 100% 一致且可在 macOS 主机秒级运行离线回归测试。

---

## 1. 模块划分与线程安全契约

### 1.1 线程与时钟契约
- **纯确定性状态机（外部注入单调时钟 `now_ms`）**：`UuSessionFacade` 内部**不自行创建后台定时器线程**（宏延迟步进、300ms 长按判定、`[70, 100)ms` 随机点击抬起均由宿主 UI 主线程帧回调或轻量 `Tick(int64_t now_ms)` 驱动，返回 `next_wakeup_ms` 供宿主 `Handler.postDelayed` / `DispatchSourceTimer` 精准唤醒）。这样彻底避免了跨 JNI/ObjC++ 多线程竞态，且单元测试可 0 等待虚拟推进时间！
- **输出动作队列（`std::vector<OutboundCommand>`）**：每次输入事件或 `Tick(now_ms)` 处理完毕后，统一产出一批有序的 `OutboundCommand`（包含 `CrossDesk::RemoteAction` 线协议消息、本地视口变换指令、UI 状态变更通知、震动触发信号），由桥接层按序投递至 CrossDesk 单线程 `RTC` 队列与 UI 视图。

---

## 2. 核心头文件与数据结构规范

### 2.1 基础类型与增强开关 (`uu_types.h`)

```cpp
#pragma once
#include <cstdint>
#include <optional>
#include <string>
#include <vector>
#include <remote_action.h>

namespace crossdesk::uu {

// 会话主控制模式
enum class SessionControlMode : uint8_t {
  NormalTouch = 0,     // 屏幕触控模式（触点直映远端位置）
  NormalPointer = 1,   // 鼠标指针模式（触控板相对位移驱动光标）
  RawMultiTouch = 2,   // 原生平板多点触控模式（需 HostInfo::supports_native_touch）
  KeymappingVk = 3,    // 游戏按键映射模式 (mode_vk)
  ViewOnly = 4,        // 仅观看模式（仅保留本地缩放与画面平移，阻断一切远端输入）
};

// 屏幕键盘面板四态（严格对齐 Legacy 基线 + 可选悬浮扩展）
enum class KeyboardPanelState : uint8_t {
  Gone = 0,
  Ime = 1,             // 系统输入法标签
  Shortcut = 2,        // 快捷键网格标签
  Combined = 3,        // 两页电脑键盘标签（或开启增强开关后的悬浮比例键盘）
};

// 工具栏自动隐藏策略
enum class AutoHideToolbarPolicy : uint8_t {
  WhenVk = 0,          // 仅启用按键映射时收起为悬浮球
  Always = 1,          // 全局自动收起为悬浮球（默认推荐）
  Never = 2,           // 始终固定展开四项主导航栏
};

// D5 已确认：在严格 Legacy 1:1 基线之上的 3 项可选实用增强开关
struct EnhancementSwitches {
  bool single_finger_long_press_right_click = false; // false(默认): 300ms长按左键拖拽; true: 300ms长按原地触发右键
  bool floating_resizable_keyboard = false;          // false(默认): 底部固定两页键盘; true: JSON比例悬浮可拖动/0.75~1.0x缩放键盘
  bool persistent_modifier_lock = false;             // false(默认): 组合键模式单次触发后释放修饰键; true: 支持双击/上滑48dp常驻锁定修饰键
};

// 设备密度与手势系统阈值参数（屏幕旋转或初始化时注入）
struct DeviceMetrics {
  float density = 2.5f;              // displayMetrics.density (iOS 为 UIScreen scale 或 1pt=1dp 逻辑密度)
  float scaled_touch_slop_px = 24.f; // Android ViewConfiguration.scaledTouchSlop; iOS 传 8.0f * point_scale
  int container_width_px = 0;
  int container_height_px = 0;
  int remote_frame_width = 0;        // 远端视频流实际解码宽
  int remote_frame_height = 0;       // 远端视频流实际解码高
  int safe_inset_left = 0, safe_inset_top = 0, safe_inset_right = 0, safe_inset_bottom = 0;
  int keyboard_occluded_top_px = 0;  // 底部键盘/工具栏遮挡顶边 Y（0 表示未遮挡）
};

// 输入来源标识（用于全局 ReleaseLedger 隔离追踪）
enum class InputSourceKind : uint8_t {
  TouchGesture = 0,
  VirtualMousePanel = 1,
  BuiltInPcKeyboard = 2,
  ShortcutRunner = 3,
  PhysicalKeyboard = 4,
  PhysicalMouse = 5,
  VkSingleOrMouse = 6,
  VkCombination = 7,
  VkWheel8Way = 8,
  VkMacroRunner = 9,
};

// 引擎输出给宿主/RTC 的统一指令包
struct OutboundCommand {
  enum class Kind : uint8_t {
    SendWireAction,       // 直接序列化发送 CrossDesk::RemoteAction（走 mouse / keyboard / control_data 流）
    SendRelativeMouse,    // 走无位置相对鼠标消息 (flag, dx, dy, wheel)
    ViewportUpdated,      // 通知 UI 更新视频层 scale / translationX / translationY 与本地光标屏幕坐标
    TriggerHaptic,        // 触发本地轻触震动（键盘按键 / VK 点击，宏子步静默不触发）
    ToggleKeyboardPanel,  // VK 功能键 keyboard_switch 切换键盘显隐
    ToggleVkVisibility,   // VK 功能键 visibility_switch 切换全部虚拟控件可见性
    ToastMessage,         // 弹出轻提示（如“请先编辑当前按键”、“栏位已添加”）
  };
  Kind kind;
  crossdesk::RemoteAction wire_action{};
  float rel_dx = 0.f, rel_dy = 0.f;
  int wheel_delta = 0;
  std::string message;
};

} // namespace crossdesk::uu
```

---

## 3. 三套隔离坐标空间与视口/光标引擎 (`uu_viewport.h`)

严格落实 [27-final-replication-design.md §2.2 & §2.3](file:///Users/rem/Documents/Git/uu_163_apk_research/reports/27-final-replication-design.md#L74-L101)：

### 3.1 坐标空间 A：普通桌面归一化输入坐标
1. 设容器宽高 `(Wc, Hc)`，远端视频在 `scale = 1.0` 下按等比居中（Aspect-Fit）计算的基准显示宽高为 `(W0, H0)`，当前本地缩放倍率为 `S`（初始 `1.0`），画面平移量为 `(tx, ty)`：
   - `frameWidth = W0 * S`，`frameHeight = H0 * S`
   - `frameLeft = tx + (Wc - frameWidth) * 0.5f`
   - `frameTop  = ty + (Hc - frameHeight) * 0.5f`
   - `u = (screenX - frameLeft) / frameWidth`
   - `v = (screenY - frameTop)  / frameHeight`
2. **黑边点击严禁夹取**：普通触控点击、右键定位、原生多点触控仅接受 **`0.0f <= u <= 1.0f && 0.0f <= v <= 1.0f`**；落在黑边（Letterbox）的点击直接忽略，绝不自动吸附到画面边缘！
3. **切换分辨率/显示器防错位门禁**：发出 `display_id` 或 `display_resolution` 请求后，标记 `awaiting_new_frame_geometry = true`，收到新首帧尺寸回调后才更新 `(remote_frame_width, remote_frame_height)` 并复位缩放平移，严禁拿请求宽高提前解释旧帧坐标。

### 3.2 本地画面缩放与光标 `8dp` 触边跟随
- **缩放接受区间 `[0.8, 6.0]`**：
  - 双指捏合步进得到 `candidate_scale = current_scale * factor`。若 `candidate_scale < 0.8f || candidate_scale > 6.0f`，**直接丢弃本次变化量**（不钳制到端点，保持焦点稳定）。
  - 松手收尾：若 `current_scale < 1.0f`（或 `std::abs(current_scale - 1.0f) < 0.001f`），平滑回弹至 `scale = 1.0f, tx = 0, ty = 0`；若 `current_scale > 1.0f`，根据当前 `frame` 与 `safe_insets` 修正越界平移（当软键盘可见时跳过底部回弹裁切，保留输入避让高度）。
- **本地光标与触边平移**：
  - 本地光标坐标 `(cx, cy)` 首先夹在当前 `frame` 矩形 `[frameLeft, frameLeft+frameWidth] × [frameTop, frameTop+frameHeight]` 内。
  - 再计算有效可视活动窗：左/上/右受 `safe_insets + 8dp` 内缘限制，下受 `min(Hc - safe_inset_bottom, keyboard_occluded_top_px) - 8dp` 限制。
  - 当 `current_scale > 1.0f`（或键盘遮挡画面下半部）且指针移动越过 `8dp` 内缘时，反向补偿 `(tx, ty)` 带动画面平移，直到 `frame` 对应边缘贴齐可视边界为止。

### 3.3 坐标空间 B：`VKWidget` 父容器中心百分比空间
- 存储字段：`rel_x, rel_y ∈ [0.0, 100.0]`（代表控件**圆心/几何中心**占 `VKControlLayout` 可用宽高的百分比）。
- 读取布局：`rateX = clamp(rel_x / 100.0f, 0.0f, 1.0f)`，`left = parentW * rateX - halfW`，`top = parentH * rateY - halfH`，再夹在 `[0, parentW - W] × [0, parentH - H]` 内。
- 保存反向：`rel_x = ((left + halfW) / parentW) * 100.0f`。
- **单一全局百分比**：不拆分横竖屏两套数组；当容器尺寸改变（`OnViewportResized`）时按百分比重算像素位置，并**自动折叠任何处于展开态的 `CollectionTableVKView` 列表功能夹**。

---

## 4. 触控、指针与外设输入状态机 (`uu_gesture_arbiter.h`)

### 4.1 五布尔互斥仲裁器 (`GestureArbiter`)
维护 `pointer_active`, `touch_active`, `long_active`, `scale_active`, `scroll_active` 五个状态位，以及模式切换强制契约：
- **`SwitchMode(new_mode)`**：**必须先对当前所有活跃识别器派发 `OnCancel(now_ms)`，并通过 `ReleaseLedger` 排空 `TouchGesture` 来源的全部未释放鼠标按键，清零五个布尔位，然后再装配新模式的识别器管线**。
- **互斥守卫表**：
  - `scroll_active` → 拒绝 `LeftTap`、`RightTap`
  - `long_active` 起始 → 要求 `!scroll_active && !scale_active`
  - `touch_active` 起始 → 要求 `!scroll_active && !long_active && !scale_active`
  - `scroll_active` 起始 → 要求 `!scale_active && !long_active`
  - `scale_active` 起始 → 要求 `!scroll_active && !long_active`
  - 双指同向画面平移（`TwoFingerPan`） → **必须 `scale_active == true`**（未处于缩放态时的双指同向滑动走滚轮 `SCROLL`！）
  - `RawMultiTouch` 帧 → `scale_active` 时拒绝

### 4.2 核心手势精确参数
1. **单指轻点 (`LeftTap`)**：按下至抬起严格 `< 300ms`，全过程最大轴偏移 `<= s`（`scaledTouchSlop`），且期间无物理鼠标按键介入。在 `UP` 时刻触发：
   - 触控模式：先移动到 `DOWN` 归一化点 `(u, v)`；指针模式：使用当前本地光标 `(u, v)`。
   - 发出 `MouseFlag::left_down`（若处于 VK 右键模式则为 `right_down`），并在随机 **`[70, 100) ms`** 后由 `Tick` 自动发出对应 `_up`（登记在 `ReleaseLedger` 中，若期间取消同样保证释放）。
2. **连续双击坐标复用**：无独立双击协议包。若第二次轻点与第一次间隔 `< 300ms` 且距离 `<= s`，**强制复用第一次点击的精确归一化坐标 `(u1, v1)`** 发出第二对 `down/up`，确保远端 OS 100% 识别为双击。
3. **指针模式单指移动 (`PointerMove`)**：仅 `pointerCount == 1` 时生效（无 `slop` 启动门槛；第二指按下立即暂停一指增量）。累加位移至本地光标并发出 `MouseFlag::move` 绝对坐标；当光标隐藏且 `HostInfo::supports_relative_mouse`（如 FPS 游戏视角）时，发出 `RelativeMouseMessage` 相对像素位移。
4. **触控模式单指滑动 (`TouchDrag`)**：欧氏位移 `>= s` 触发：
   - 若 `scale == 1.0f` 且键盘未遮挡：起始帧 `move(u0,v0) + left_down`，后续帧持续 `move(u,v)`，`UP/CANCEL` 发出 `left_up`（第二指按下立即结束触控拖拽并释放左键）。
   - 若 `scale > 1.0f` 或键盘遮挡画面：**自动转为本地画面平移**，不发远端鼠标拖拽！
5. **单指长按 (`LongPressDrag` + D5 增强开关)**：`DOWN` 启动 `300ms` 倒计时，期间要求切比雪夫半阈值 `max(|dx|, |dy|) <= s * 0.5f` 且 `!scroll_active && !scale_active`：
   - **默认基线（`single_finger_long_press_right_click == false`）**：满 `300ms` 立即按下当前默认鼠标键（左键，VK 右键模式下为右键）并进入持续拖拽，直至 `UP/CANCEL` 释放。
   - **增强开关开启（`single_finger_long_press_right_click == true`）**：满 `300ms` 触发轻震动并在当前点位发送一次完整的 `right_down` + `[70,100)ms` `right_up`，标记本轮触点已消费，不再转左键拖拽。
6. **五源双指右键 (`RightTap`)**：覆盖 `SIMPLE_TAP`（指针双指短击）、`TOUCH_TAP`（触控双指短击，定位在首指起点）、`POINTER_MOVE`（一指移动中次指 `<300ms & <=s` 轻点）、`TOUCH_MOVE`（触控拖拽中次指轻点）、`LONG_PRESS_DRAG`（长按拖拽中次指轻点）。
   - **铁律**：后三种拖拽中触发右键前，**必须先通过 `ReleaseLedger` 释放活跃的 `left_down` 并重置拖拽识别器**，然后再发送 `right_down / right_up`，严禁左键未松直接叠发右键！
7. **双指 `60°` 向量分类器与分段加速滚轮**：
   - 分类等待：双指均 `< s` 且 `< 50ms` 等待；任一指 `< 1dp` 且另一指 `< screenHeight/5` 且 `< 500ms` 等待；一指 `< 1dp` 而另一指 `>= 8dp` 锁定为 `SCALE`；双指均移动时，计算位移向量夹角 `θ = acos(dot / (L1 * L2))`：**`θ > 60°` 锁定 `SCALE`，`θ <= 60°` 锁定 `SCROLL`**（本轮手势结束前不再跳变）。
   - 触摸滚轮分段加速公式：取两指中欧氏帧位移较大者，选主轴（`|dx| > |dy|` 走横轴，平局走纵轴），设 `a = abs(delta_px)`：
     - `a < 20` → `mag = ceil(a)`
     - `20 <= a < 40` → `mag = ceil(2 * a)`
     - `a >= 40` → `mag = ceil(4 * a)`
     - 还原符号（横轴取反，纵轴保持），映射为 CrossDesk 高精度 `Mouse::wheel_delta`（当 `supports_precise_wheel` 为真时直接按平滑比例投递 `wheel_delta`，否则累积 `120` 步进投递 `s`）。剩一指时仅在轴向速度 `>= 50 px/s` 时续滚，抬手无惯性定时器。
   - **实体鼠标滚轮隔离**：物理鼠标 `ACTION_SCROLL` / `GCMouse` 滚轮直接乘 `120` 标准刻度，绝不套用触摸分段加速公式！

---

## 5. 规范键名映射、组合键、快捷键解析与全局 `ReleaseLedger` (`uu_keymap_ledger.h`)

### 5.1 规范键名 → CrossDesk Wire `Windows VK_*` 映射层
- **内部统一键名**：直接复用 `uu_163_apk_research` 已验证的 103 个 UI 规范键名（`key_codes.json`）与 275 个原生标签（`native-keymap.json`），避免在双端代码中混写 Android `KeyEvent` 魔数或 iOS `UIKeyboardHIDUsage` 魔数：
  - Android 侧：`Android KeyEvent keyCode` → 规范标签 `CanonicalKeyLabel`
  - iOS 侧：`UIKeyboardHIDUsage`（直接对应 `native-keymap.json` 中 `IOS` 表的 112 项 HID Usage ID！） → 规范标签 `CanonicalKeyLabel`
  - Wire 输出侧：`CanonicalKeyLabel` → **CrossDesk 标准 `Windows VK_*` 码**（如 `A=0x41`, `CTRL_LEFT=0x11/0xA2`, `SHIFT_LEFT=0x10/0xA0`, `ALT_LEFT=0x12/0xA4`, `WINDOW=0x5B`, `ENTER=0x0D`, `DEL=0x08`, `FORWARD_DEL=0x2E`, `ESCAPE=0x1B`）。CrossDesk 桌面端（Windows / macOS / Linux）已在宿主侧将 `0x5B` 映射为 `Win / Command / Super`、将 `0x12` 映射为 `Alt / Option`，无需客户端切分两套协议码！
- **UI 显示别名层**：内部存储统一用规范名 `Win` / `Alt` / `Ctrl` / `Shift`；当 `HostInfo::platform == HostPlatform::MacOS` 时，UI 渲染层自动展示短名 `Cmd / Opt`（键帽图标 `⌘`）与长名 `Command / Option`。

### 5.2 屏幕电脑键盘修饰键状态机（Legacy 基线 + D5 常驻锁定开关）
- **普通模式（`combo_mode_checked == false`）**：点按任意键（含修饰键）均为 `TouchDown -> key_down`、`TouchUp -> key_up`。
- **组合键模式（`combo_mode_checked == true`）**：
  - **默认单次粘滞（`persistent_modifier_lock == false`）**：修饰键在 `TouchUp` 切换粘滞态（未选 → 立即发 `key_down` 并高亮蓝色；已选 → 立即发 `key_up` 并取消高亮）。随后点击任意普通键 `K`：发出 `K down -> K up -> 逆序释放全部粘滞修饰键 up`，**清除修饰键蓝色高亮，但保持「组合键模式」勾选框仍处于开启态**（严格对齐报告 28 实测！）。取消勾选「组合键模式」时立即释放所有剩余粘滞修饰键。
  - **常驻锁定增强（`persistent_modifier_lock == true`）**：在修饰键上**双击（`<300ms`）或上滑 `>= 48dp`** 进入「常驻锁定态（双下划线/锁标蓝底）」；点击普通键 `K` 后，单次粘滞的修饰键自动释放，而处于「常驻锁定态」的修饰键保持按住不释放，直到再次点击该修饰键或关闭键盘时才由 `ReleaseLedger` 释放。

### 5.3 快捷键列表、贪婪解析器与自定义 CRUD
- **14 项平台默认列表**：完整内置报告 27 第 6.1 节的 Windows 14 项与 macOS 14 项默认配置（Linux 复用 Windows 列表并额外支持终端复制/粘贴预设）。
- **贪婪最长规范名解析器**：解析 `Ctrl+= +` 等含加号键名时，按最长合法规范键名贪婪匹配，严禁裸 `split('+')`；普通快捷键若含任一非法 token 则整组拒绝；执行时**按选定顺序正向 `key_down`，逆序 `key_up`**（如 `Ctrl down -> Alt down -> Del down -> Del up -> Alt up -> Ctrl up`；特例：Windows 平台触发 `Ctrl+Alt+Del` 时自动路由至 `ServiceCommandFlag::send_sas` 以穿透 UAC/安全桌面！）。
- **编辑器模型**：最多 **4 个不重复规范键**（保留用户点选顺序，`Ctrl+C` 与 `C+Ctrl` 不强行重排，第 5 键忽略），别名非空（ASCII 默认限制或支持 5~8 字显示）才激活保存；整页完成时按平台独立持久化 JSON（重算 `level = size - index`，同 `keyName` 新增置前、编辑替换保位去重）。

### 5.4 全局 `ReleaseLedger` 防卡键账本（P0-03 安全硬化核心）
为彻底根除原版 APK 在宏延迟中断、Activity 销毁或切后台时遗留按下态的隐患，设计统一的 `ReleaseLedger`：

```cpp
class ReleaseLedger {
 public:
  struct Entry {
    InputSourceKind source;
    int32_t device_id;      // 触摸 pointerId / 外设 deviceId / VK widgetId
    int32_t local_slot;     // 原始物理 keyCode 或槽位号（解决按住期间改映射设置后的配对释放！）
    bool is_mouse_button;   // true: MouseFlag (left/right/middle); false: Windows VK key_value
    int32_t wire_code;      // 实际发往远端的 VK 码或鼠标按钮 ID (1=Left, 2=Right, 3=Middle)
    uint64_t sequence;      // 递增序号，保证严格逆序 LIFO 释放
  };

  // 引用计数感知：当两个不同来源（如物理 Shift 与虚拟按钮 Shift）同时按住同一 wire_code 时，
  // 仅首次记账时发 wire down，仅最后一个持有者释放时才发 wire up！
  std::optional<crossdesk::RemoteAction> AcquireKey(InputSourceKind src, int32_t dev, int32_t slot, int32_t vk);
  std::optional<crossdesk::RemoteAction> ReleaseSlot(InputSourceKind src, int32_t dev, int32_t slot);

  // 按来源/设备局部排空（如外设拔出、关闭虚拟鼠标面板、退出 VK 模式、取消正在运行的宏）
  std::vector<crossdesk::RemoteAction> FlushSource(InputSourceKind src);
  std::vector<crossdesk::RemoteAction> FlushDevice(InputSourceKind src, int32_t dev);

  // 全局强制排空（进入仅观看 ViewOnly、进入画中画 PiP、退后台 onStop/scenePhase!=active、切换显示器、断开连接）
  // 注意：即使当前 viewOnly == true，FlushAll 产出的释放包也带有 bypass_view_only 标记，必须无条件发往 RTC！
  std::vector<crossdesk::RemoteAction> FlushAll();
};
```

---

## 6. 游戏按键映射全量引擎 (`uu_vk_model.h`, `uu_macro_engine.h`, `uu_folder_engine.h`)

### 6.1 方案 Schema 与兼容协议裁剪（D3 × D4）
- 100% 兼容 `default_vk_plan.json` 的三段式 JSON 结构：`{ config_info, game_view_control, virtual_keys }`，按目标平台（`windows` / `macos` / `linux`）记忆上次启用的方案 ID，支持内置默认方案、新建/复制/重命名/删除自定义方案，以及**剪贴板 JSON 文本/本地 `.json` 文件双向导入导出**（替代 UU 私有云服务器分享码）。
- **协议洁净规则（D3 约束）**：单键选键器的「鼠标按键与轮盘」分类完整提供：**WASD 轮盘、方向轮盘、左键、右键、中键、上滚轮、下滚轮、双向滚轮**（自动隐藏 CrossDesk `MouseFlag` 不支持的上/下侧键，且不提供依赖私有远端驱动的 `xbox/ps` 虚拟手柄方案，保证所有可见按键 100% 真实有效！）。

### 6.2 单键、组合键、8 向摇杆与滚轮控件
1. **单键 (`SingleVKView` / `MouseVKView`) 三种触发优先级**：
   - `press_can_be_dragged == true`（**按住移动视角**，优先级最高）：`DOWN` 通过 `ReleaseLedger` 按下对应键/鼠标左或右键；按住期间滑动触点的 `(dx, dy)` 乘 `per_key_sens * (global_vk_sens / 100.0f)` 实时输出 `RelativeMouseMessage`（若被控端不支持相对鼠标则驱动本地光标绝对移动）；`UP/CANCEL` 释放按键。
   - `press_and_lock == true`（**单击锁定**）：第一次点击按下并保持高亮锁定态（配锁定波纹动效），第二次点击释放（非长按计时锁定！）。
   - 默认（**普通按住**）：`DOWN` 按下，`UP/CANCEL` 释放。
   - **4 类特殊功能单键**：`visibility_switch`（松手切换其余全部 VK 控件显隐，不删配置）、`keyboard_switch`（松手呼出/收起屏幕键盘）、`right_mouse_mode`（切换触控默认点击键为右键）、`quick_zoom`（松手切换本地 `zoom_factor` 快捷放大，缺省 `1.5x`，范围 `1.1x..2.5x`）。
2. **虚拟组合键 (`CombinedVKView`)**：允许配置 **2~4 个不重复按键**（支持键盘键 + 鼠标左/中/右键混合组合！），按下时按配置顺序依次发出 `down`，松手逆序 `up`（配置中若含无法识别的历史 token 则跳过单个无效项，全部无效才忽略）。
3. **8 向方向摇杆 (`WheelVKView`)**：
   - 扇区划分：以 `22.5°` 为边界划分 8 个 `45°` 扇区，位掩码 `Left=1, Up=2, Right=4, Down=8`（斜向按位或 `3, 6, 9, 12`，死区内为 `0`；外圈 `deadzone_percent` 新建 WASD 默认 `0.1`）。
   - 异或增量收发：仅当 `new_mask != old_mask` 时计算 `diff = old_mask ^ new_mask`，对清除位发 `Release`、对新增位发 `Acquire`（先按新方向再松旧方向以保证斜向切正方向不断步），`UP/CANCEL` 归零释放全部方向位。
   - 左下自由摇杆代理：当 `bind_quadrant == 3` 且控件中心位于左下半屏（`rel_x <= 50 && rel_y >= 50`）时，激活左下半屏空白处跟随起杆代理（编辑态默认锚定 `(22%, 75%), alpha=30%`）。
4. **滚轮控件**：
   - 双向滚轮：`MOVE` 累积 `|dy| >= 5.0f` 原始 px 触发，`val = round((dy * 4.0f) * (0.1f + 0.9f * sens / 100.0f))`，输出纵向滚轮 `-val`。
   - 单向滚轮（上/下）：按住期间每 `160ms` 按速率 `round(300 * (0.1f + 0.9f * sens / 100.0f))` 步进触发，松手立即停止队列。

### 6.3 宏编辑器校验器与时间线运行器 (`uu_macro_engine.h`)
1. **间隔输入框逐字符状态机（100% 复刻报告 10.2 & 21 DEX 逻辑）**：
   - 维护 `last_valid_delay_ms`（新插步骤默认 `300`，后续新插步骤继承前一步 `delay`）与当前编辑字符串 `raw_text`（**不设 5 字符 `maxLength`**，允许输入 `"0000012"` 保持 7 字符显示！）。
   - 每次文本变更 `OnDelayTextChanged(new_str)`：
     - 若 `new_str.empty()`：保留界面空串显示，**不修改** `last_valid_delay_ms`。
     - 若包含任何非 ASCII 数字字符（如 `-`, `.`, `abc`）或解析出的无符号整数 `> 99999`：**立即拒绝本次输入并回滚显示文本为 `std::to_string(last_valid_delay_ms)`**（故逐字符输入 `123456` 在第 6 位回滚为 `12345`，而输入 `999999` 回滚为 `99999`，`0` 合法保留）。
     - 若合法 `0 <= val <= 99999`：更新 `last_valid_delay_ms = val`，保留 `new_str` 当前前导零显示。
   - 失焦规范化 `OnDelayFocusLost()`：强制用 `std::to_string(last_valid_delay_ms)` 回填（自动消除 `"0000012"` 前导零为 `"12"`，空串自动恢复修改前有效整数而非重置 300）。
2. **步骤增删守卫**：支持无限步（无 12 步上限，设合理防爆保护如 `256` 步）；当存在未选键的“请添加”后继占位时点击其他步骤，拒绝切换并提示 `"请先编辑当前按键"`；删除某按键步骤时连带移除其紧邻的 `delay` 节点，严禁留下孤立间隔。
3. **运行态时间线与进度动画**：
   - 名义总时长 `T = sum(delays) + 85 * click_count`，尾补齐等待 `P = max(0, 500 - T)`，圆环进度总周期 `T + P`。
   - 执行序列（子步静默，不触发按键震动）：`press` → `ReleaseLedger.Acquire`；`release` → `ReleaseLedger.Release`；`delay(d)` → 挂起 `d` ms；`click` → `Acquire` + **随机 `[70, 100) ms`** + `Release`。
   - **安全增强**：当宏在执行中途被再次点击取消、关闭映射或切后台中断时，立即调用 `ReleaseLedger.FlushSource(VkMacroRunner)` 释放该宏已按下但尚未配对 `release` 的全部按键！

### 6.4 轮盘（2–6 槽）与列表（2–10 槽）功能夹及 `float32` 精确几何 (`uu_folder_engine.h`)
1. **三计数精确守卫（`N` = 槽数组长度含空槽，`K` = 非空按键数，`M` = 视觉网格数）**：
   - 初选与槽上限：轮盘 `2 <= initial_K <= 6` 且 `2 <= N <= 6`；列表 `2 <= initial_K <= 10` 且 `2 <= N <= 10`（两列渲染时 `M = (N % 2 == 0) ? N : N + 1`，奇数补出的尾格为纯视觉禁用格 `#19FFFFFF`，不分配槽 ID）。当前方案中的摇杆不进入候选；已被本功能夹占用的键在替换/补键候选页禁选。
   - **添加栏位**：需先选中某槽且 `N < max_N`；在选中槽**之后**插入一个空槽，后续按键右移，焦点移至新空槽，提示 `"栏位已添加"`。
   - **减少栏位**：需先选中某槽且 **`N > 2`**；删除该槽及其内按键，清空选中态，提示 `"栏位已移除"`。
   - **移除按键（原位清空）**：需选中非空槽且 **`K > 2`**；将该槽置为空槽（`N` 不变、右侧按键不前移！`K == 2` 时禁用此按钮）。
   - **关键合法态 `[空, S]`**：在 `[A, 空, S]`（`N=3, K=2`）选中 `A` 点「减少栏位」，因为检查的是 `N > 2`，合法得到 **`[空, S]`（`N=2, K=1`）**！引擎完整保留并支持该形态的保存与加载，绝不擅自“修正”删槽。
2. **IEEE-754 `binary32` 逐步舍入几何公式（100% 落地报告 26 闭合公式）**：
   在 C++ 中显式使用 `volatile float` 或独立 `float` 辅助函数保证每一步均按 IEEE-754 `float32` 舍入（避免编译器 `fast-math` 或双精度融合改变截断边界），`std::rint` 处理千分位 `ties-to-even`：
   - **轮盘三半径分离**：`A=86, B=320, L=dp(90), U=dp(324), G=dp(5)`，比例常数 `H = std::bit_cast<float>(0x3ea66666u)`（`≈ 0.325f`）：
     - 外框尺寸 `v = o(rate, viewScale, L, U)`，取偶 `S = (v & 1) ? (v + 1) : v`
     - 外半径 `I = (S / 2) - G`
     - 内半径 `J = static_cast<int>(static_cast<float>(I) * H)`（随 `viewScale > 1` 放大）
     - 图标/文字基准半径 `K`：使用 `sCap = min(viewScale, 1.0f)` 计算 `N_cap = n(rate, sCap, L, U)`（不补偶！），`K = static_cast<int>(static_cast<float>((N_cap / 2) - G) * H)`（**当 `viewScale > 1` 时 `K != J`**，标签盒宽 `int(1.6f * K)`、高 `int(1.2f * K)`，关闭图标 `int(K * 39 / 36)`）。
   - **轮盘扇区中心角固定表**（右 `0°` 顺时针）：
     - `2 槽`: `{270°, 90°}` | `3 槽`: `{270°, 30°, 150°}` | `4 槽`: `{270°, 0°, 90°, 180°}`
     - **`5 槽`**: **`{306°, 18°, 90°, 162°, 234°}`**（首扇区 `270°..342°`，绝不居中在正上方 `270°`！）
     - `6 槽`: `{270°, 330°, 30°, 90°, 150°, 210°}`
   - **列表两列几何**：单格 `64×40dp`，外框 `10dp` 圆角 / `1dp` 描边，内裁剪 `9dp`；分隔线厚度 `g = (dp(1) & 1) ? (dp(1) + 1) : dp(1)`（强制偶数 px），左列横向边距 `(0, g/2)`、右列 `(g/2, 0)`，首行顶/末行底为 `0`、内部行上下各 `g/2`。
