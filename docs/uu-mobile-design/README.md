# CrossDesk Mobile (UU Interaction Edition) — 设计与实施文档总览

本目录包含基于 [`kunkundi/crossdesk`](https://github.com/kunkundi/crossdesk) 官方底座与 `/Users/rem/Documents/Git/uu_163_apk_research`（网易 UU 远程 `4.50.1` 1:1 交互研究规格）融合构建全新 **Android + iOS** 移动端客户端的完整工程设计方案与施行计划：

1. **[00-ARCHITECTURE-OVERVIEW.md](./00-ARCHITECTURE-OVERVIEW.md) — 总体架构与仓库组织设计**
   - 已确认的 6 大核心技术与产品边界决策（D1–D6）
   - 四层架构图（CrossDesk 媒体协议底座 → `libs/uu_session` C++17 跨端共享状态机 → JNI/ObjC++ 桥接 → 双端原生零拷贝 UI）
   - 专注移动端的派生仓库目录树、上游 `upstream` 同步策略、官方模块复用边界、独立包名共存与 `GPL-3.0-only` 合规方案
2. **[01-SHARED-CPP-UU-SESSION-ENGINE.md](./01-SHARED-CPP-UU-SESSION-ENGINE.md) — C++17 跨端共享会话核心 (`libs/uu_session`) 详细设计**
   - 外部单调时钟驱动的确定性状态机契约与完整头文件数据结构
   - 三套严格隔离坐标空间、`[0.8, 6.0]` 本地缩放、`8dp` 光标触边平移
   - 五布尔互斥手势仲裁器、双指 `60°` 向量分类器、分段加速滚轮公式与 5 源右键释放规则
   - 规范键名 → CrossDesk `Windows VK_*` 映射、粘滞/常驻锁定修饰键、贪婪快捷键解析与**全局 `ReleaseLedger` 防卡键账本**
   - 游戏虚拟按键全套状态机：单键（按住/移动/锁定/4 功能键）、组合键、8 向摇杆异或掩码、宏 `0..99999` 逐字符校验与时间线、轮盘（2–6 槽）/列表（2–10 槽）功能夹守卫及 IEEE-754 `float32` 精确几何计算
3. **[02-UI-INTERACTION-AND-PROTOCOL-SPEC.md](./02-UI-INTERACTION-AND-PROTOCOL-SPEC.md) — 双端界面布局、交互规范与协议映射全表**
   - 8 层 Z-Order 会话根容器与触摸穿透规则
   - 横竖屏双态异构重排全表（悬浮球、四项主导航、控制中心抽屉、两页/悬浮缩放电脑键盘、9/5 列快捷键网格、全屏编辑器）
   - 未修改官方 CrossDesk 被控端下的协议直通、客户端快捷键合成、`FileBrowser` 远端目录下载桥接与不兼容/商业私有项剔除清单
   - Android `InputConnection` 与 iOS `UITextInput` 字素簇差分 IME 适配、视觉色板 Token 与自绘矢量图标管线
4. **[03-IMPLEMENTATION-PLAN.md](./03-IMPLEMENTATION-PLAN.md) — 全量可施行开发与验证计划**
   - 本地 macOS 工具链就绪检查与 `xmake` 等前置安装指令
   - M0 – M7 共 8 个递进里程碑的任务拆解、交付物、自动化测试命令与完成标准（DoD）
   - 针对真机适配、防卡键、平台差异与旧版被控端兼容的工程风险预案
