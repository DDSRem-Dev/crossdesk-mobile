# CrossDesk macOS 桌面端独立维护说明

[项目首页](../../README_ZH.md) · [系统架构](../../docs/ARCHITECTURE.md) · [开发与构建指南](../../docs/DEVELOPMENT.md)

本仓库统一维护 **iOS**、**Android** 与 **macOS 桌面端**三端。客户端版本号以 [xmake/options.lua](xmake/options.lua) 中的 `CROSSDESK_VERSION` 为准（与移动端版本号保持同步）。

---

## 维护边界

`apps/desktop` 持续跟踪上游 [`kunkundi/crossdesk`](https://github.com/kunkundi/crossdesk) 正式版，且**仅保留 macOS 端并只维护两项最小差异**（不包含 Windows/Linux 专用驱动与打包脚本），以便低冲突同步上游：

1. **原生调度中心「显示桌面」（推开窗口）** — [keyboard_capturer.cpp](src/platform/macos/input/keyboard/keyboard_capturer.cpp)：
   - 收到移动端发来的带 `extended=true` 标记的无修饰 `VK_F11 (0x7A)` 时，通过 `CoreDockSendNotification("com.apple.showdesktop.awake", nullptr)` 直接触发 macOS 调度中心原生「显示桌面」（所有窗口向四周推开露出桌面，再次点击恢复原位，不隐藏/最小化后台应用）。
   - 为 `F1–F12` 功能键注入补齐 `kCGEventFlagMaskSecondaryFn`（与物理 Mac 键盘行为一致），同时作为降级兜底。
   - 移动端对应发送逻辑见 [uu_session_facade.cpp](../../libs/uu_session/src/uu_session_facade.cpp)（发送带 `extended=true`、`scan_code=0x57` 的平衡 `VK_F11`，与上游 wire 协议完全兼容）。
2. **本地 Apple Development 签名脚本** — [scripts/macos/](scripts/macos/)：
   - 支持传入 `CROSSDESK_MACOS_SIGN_IDENTITY` 使用本机开发证书签名 `.app` / `.pkg`，保持 macOS TCC 权限（辅助功能、录屏与系统录音）在后续升级中稳定有效。

### 关联单元测试
- macOS 桌面端：[macos_keyboard_capturer_test.cpp](tests/macos_keyboard_capturer_test.cpp)
- 移动端公共引擎：[uu_session_test.cpp](../../libs/uu_session/tests/uu_session_test.cpp)

---

## 本地编译、测试与打包（macOS）

仓库默认关闭桌面端目标（`CROSSDESK_BUILD_DESKTOP=false`）以保持移动端构建轻量；编译 macOS 桌面端时显式开启即可：

```bash
# 1. 配置并运行 macOS 键盘捕获单元测试
xmake f -m release --CROSSDESK_BUILD_DESKTOP=true --target_minver=14.0 --USE_CUDA=false -y
xmake b macos_keyboard_capturer_test && xmake run macos_keyboard_capturer_test

# 2. 编译 macOS 桌面端主程序
xmake b crossdesk

# 3. 打包为 CrossDesk.app 与 .pkg 安装包（Apple Silicon；将 <version> 替换为当前版本号）
CROSSDESK_MACOS_SIGN_IDENTITY="Apple Development: <你的开发证书名称>" \
  ./apps/desktop/scripts/macos/pkg_arm64.sh "v<version>"

# 4. 完成后恢复默认移动端轻量配置
xmake f -m debug --CROSSDESK_BUILD_DESKTOP=false -y
```

Intel Mac 请使用 `./apps/desktop/scripts/macos/pkg_x64.sh "v<version>"`。统一三端 Tag 发布流水线见 [`.github/workflows/release.yml`](../../.github/workflows/release.yml)，日常校验见 [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml)。

> **TCC 权限提示**：首次从官方签名版本切换到本地开发证书签名版本时，建议先在终端执行一次 `tccutil reset All cn.crossdesk.app`（或在「系统设置 → 隐私与安全性」移除旧条目后重新勾选「辅助功能」与「录屏与系统录音」），此后使用同一证书重编升级不会再丢失权限。
