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

上游共享文案由 [catalog.json](catalog.json) 维护（上游同步时保持零冲突），本仓库新增的全平台扩展文案（远程终端 / SSH、P2P 持久会话、文件浏览器、虚拟键鼠方案、一键远控分享、外观主题、相机权限等）统一由 [catalog_ext.json](catalog_ext.json) 维护。通过 [generate.py](generate.py) 自动合并两份词库并生成所有离线平台资源（仅依赖 Python 标准库，运行时无联网翻译依赖）：

```sh
python3 localization/generate.py
python3 localization/generate.py --check
python3 localization/audit_i18n.py
```

### 维护约定
1. **上游词库与扩展词库分离**：请勿直接修改上游 [catalog.json](catalog.json) 中的既有结构或重排 `slint` 数组索引；本仓库新增或覆盖的词条统一写入 [catalog_ext.json](catalog_ext.json) 的 `strings`（必须提供全部 14 种语言译文）与 `platforms`（`desktop` / `android` / `ios`）。新增语言追加到 `languages` 末尾（桌面配置值 10 保留给“跟随系统”，土耳其语 11，希伯来语 12，越南语 13，阿拉伯语 14）。
2. **平台特殊目录与权限文案**：Android 希伯来语目录使用旧代码 `values-iw`，`locales_config.xml` 仍声明 `he`；系统返回 `iw` 时自动映射为希伯来语。iOS `*.lproj/InfoPlist.strings`（含 `pt.lproj` 回退）由 `generate.py` 自动生成全部权限说明（本地网络、麦克风、运动传感器、相机扫码）。
3. **占位符规范**：跨平台格式化统一优先使用 `{0}`、`{1}` 等位置占位符（桌面端 `localization::Format` / `Fmt`，Android `L10n.format`，iOS `L10n.format`，共享 `ssh_terminal` `FmtMsg`）；历史遗留的 `%s` / `%1$@` 占位符允许按语序调整位置，但不得改变数量或类型。
4. **CI 自动化校验**：[audit_i18n.py](audit_i18n.py) 会在每次 CI 中自动执行 `generate.py --check`、校验 14 种语言完整性与占位符一致性、核对代码引用的所有翻译键均已注册到对应平台资源，并阻止界面源码中引入未包装的硬编码中文文案。
