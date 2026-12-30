# CrossDesk 界面本地化指南

[项目首页](../README_ZH.md) · [开发与构建指南](../docs/DEVELOPMENT.md)

本仓库维护的 **iOS**、**Android** 与 **桌面端（macOS / Windows / Linux）** 支持以下 14 种界面语言：

| 语言 | 标识 |
| :--- | :--- |
| 简体中文 | `zh-Hans` |
| English | `en` |
| Русский | `ru` |
| 繁體中文 | `zh-Hant` |
| 日本語 | `ja` |
| 한국어 | `ko` |
| Deutsch | `de` |
| Français | `fr` |
| Español | `es` |
| Português (Brasil) | `pt-BR` |
| Türkçe | `tr` |
| עברית | `he` |
| Tiếng Việt | `vi` |
| العربية | `ar` |

---

## 语言匹配规则

- **桌面端**：新安装默认「跟随系统」，也可在设置中手动指定语言。
- **移动端（iOS / Android）**：默认跟随系统首选语言列表，同时支持系统级「单应用语言设置」。
- **地区变体**：中文优先识别 `Hans` / `Hant`（中国台湾、中国香港、中国澳门默认使用繁体）；葡萄牙语地区变体共用 `pt-BR`；无匹配语言时回退至英文。
- **翻译边界**：仅翻译应用自身界面；远端设备名称、文件名、用户输入、服务器公告与协议数据保持原文。隐私政策正文使用随包提供的 [PRIVACY.md](../PRIVACY.md)，第三方开源许可保留原文。

---

## 资源生成与维护

上游共享文案统一由 [catalog.json](catalog.json) 维护，通过 [generate.py](generate.py) 生成离线平台资源（仅依赖 Python 标准库，运行时无联网翻译依赖）：

```sh
python3 localization/generate.py
python3 localization/generate.py --check
```

### 维护约定
1. **上游同步词条**：与上游共享的界面文案在 `catalog.json` 中提供全部语言译文并加入 `platforms` 对应平台列表；Slint 键追加到 `slint` 列表末尾，不得重排既有索引；新增语言追加到 `languages` 末尾（桌面配置值 10 保留给“跟随系统”，土耳其语 11，希伯来语 12，越南语 13，阿拉伯语 14）。
2. **平台特殊目录**：Android 希伯来语目录使用旧代码 `values-iw`，`locales_config.xml` 仍声明 `he`；系统返回 `iw` 时自动映射为希伯来语。
3. **占位符规范**：Android 使用 `{0}` 等位置占位符，iOS 使用 `%1$@` 等位置格式；允许按语序调整位置，但不得改变数量或类型。
4. **扩展文案**：本仓库新增的移动端专属词条（如外观主题切换、远程终端 / SSH 等）直接补充至对应平台资源文件（Android `strings.xml` + `LocalizationKeys.java`，iOS `*.lproj/Localizable.strings`，桌面端 `ui_localization.h`），在上游同步更新资源文件时需一并保留并覆盖全部 14 种语言。
