# CrossDesk macOS 桌面端独立维护说明

本仓库目前统一维护 **iOS**、**Android** 与 **macOS 桌面端**三端。

## 维护边界

`apps/desktop` 基于上游 `kunkundi/crossdesk` 正式版 `v1.7.10` (`78ce34a8`) 同步维护，且**仅保留 macOS 端并只维护「原生显示桌面（推开窗口）」与本地 Apple Development 签名两项独立差异**（不包含 Windows/Linux 专用驱动与打包脚本），方便后续与上游同步：

- **macOS 桌面端改动**：[keyboard_capturer.cpp](src/platform/macos/input/keyboard/keyboard_capturer.cpp)
  1. 收到移动端发来的带 `extended=true` 标记的无修饰 `VK_F11 (0x7A)` 时，通过 `CoreDockSendNotification("com.apple.showdesktop.awake", nullptr)` 直接触发 macOS 调度中心原生「显示桌面」（所有窗口向四周推开露出桌面，再次点击恢复原位，不隐藏/最小化后台应用）。
  2. 为所有 `F1–F12` 功能键注入补齐 `kCGEventFlagMaskSecondaryFn`（与物理 Mac 键盘及上游方向键 Mission Control 修复一致），同时兼作降级兜底。
- **移动端改动**：[uu_session_facade.cpp](../../libs/uu_session/src/uu_session_facade.cpp)
  - `HostPlatform::MacOS` 触发 `ShowDesktop` 时发送带 `extended=true`、`scan_code=0x57` 的平衡 `VK_F11 (0x7A)` 键盘事件，与上游 wire 协议完全兼容。
- **单元测试**：
  - macOS 桌面端：[macos_keyboard_capturer_test.cpp](tests/macos_keyboard_capturer_test.cpp)
  - 移动端公共引擎：[uu_session_test.cpp](../../libs/uu_session/tests/uu_session_test.cpp)

## 本地编译与打包（macOS）

仓库默认关闭桌面端目标（`CROSSDESK_BUILD_DESKTOP=false`）以保持移动端编译轻量；需要编译 macOS 桌面端时显式开启即可：

```bash
# 1. 配置并运行 macOS 键盘捕获单元测试
xmake f -m release --CROSSDESK_BUILD_DESKTOP=true --target_minver=14.0 --USE_CUDA=false -y
xmake b macos_keyboard_capturer_test && xmake run macos_keyboard_capturer_test

# 2. 编译 macOS 桌面端主程序
xmake b crossdesk

# 3. 打包为 CrossDesk.app 与 .pkg 安装包（Apple Silicon；建议传入本机 Apple Development 证书以稳定保持 TCC 权限）
CROSSDESK_MACOS_SIGN_IDENTITY="Apple Development: <你的开发证书名称>" \
  ./apps/desktop/scripts/macos/pkg_arm64.sh v1.7.10
```

> 若从官方签名版本切换到本地开发证书签名版本，先在终端执行一次 `tccutil reset All cn.crossdesk.app`（或在系统设置里点 `−` 删除旧的 CrossDesk 条目后重新勾选「辅助功能」与「录屏与系统录音」），之后用同一开发证书重编升级不会再丢失权限。
