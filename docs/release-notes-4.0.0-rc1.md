# Smath 4.0.0-rc1 更新说明

> 预发布候选版本（RC1）：聚焦长对话主界面渲染与存储架构重构，欢迎真机测试与反馈。

## 主界面渲染与长对话性能全面重构

- **单常驻 WebView 对话视口（路线 A）**：彻底移除原有的 `LazyColumn` + 多 `WebView` 暖池与异步高度补偿胶水层，主对话流整体收敛为单个常驻 WebView（保留全部原生顶部栏、输入框、弹窗、裁剪与分支拓扑）。
- **移植 DeepSeek Harness 0.4.1 核心机制**：
  - 移植 `ScrollFollow` 状态机与 `ResizeObserver` 贴底协调，流畅支持软键盘升降、手势打断与无缝贴底跟随；
  - 移植 `IncrementalMarkdownParser` 增量分块策略（保留末尾 2 个活跃块，已完成段落与 KaTeX 公式冻结不再重排），并采用读写分批的 `setupDisplayMath` 消除强制同步布局抖动；
  - 思考过程展开时采用吸顶收起栏与尾部行快速反扫预览。
- **超长对话分页窗口挂载 + `content-visibility: auto`**：打开超长对话首屏仅挂载尾部最近 36 条消息，上滑接近顶部时自动无跳变预载更早历史，跳转面板支持直达任意历史位置。
- **完整保留全部功能**：思考折叠、原生工具轨迹（含 Lean 文档与绘图预览）、交互式 HTML5 `<canvas>` 无限画布（含命令编辑弹窗）、计算器与线性代数符号块、图片/文件/@上下文附件、联网引用、错误卡片与重试、上下文压缩分割线及摘要弹窗。

## 存储与状态流架构重构

- **分文件流式异步存储（`smath_v4/`）**：拆分为 `settings.json`、`index.json` 与 `conversations/<id>.json`，启动不再阻塞主线程，修改单条会话不再全量重序列化所有历史；首次启动自动从旧版 `smath_data.json` 无损迁移并备份为 `smath_data.v3.bak.json`。
- **细粒度状态切片与输入态下沉**：`SmathApp`、`ConversationDrawer`、`ChatScreen` 仅订阅各自需要的轻量状态流，输入草稿下沉至独立 `V4ComposerDock`，打字与流式生成不再触发全局级联重组。
- **流式与计算专项优化**：修复 `_liveUsage` 绕过节流与 `NativeChatEngine` 逐 token 字符串拷贝，不再冗余落盘 `internal` 协议消息；`MathEval` 新增 AST 预编译缓存；`ImageUtils.toDataUrl` 新增 LRU 缓存避免多轮重复编码历史图片。

## 校验信息

- APK：`Smath-4.0.0-rc1-release.apk`
- SHA-256：`E5A852F4E9D9C89F0D64FCEAEB7ECE6E3CDD93807521D319FA1FDBCA840ECFAD`
