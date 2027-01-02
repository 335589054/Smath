# Smath

Smath 是一个原生 Android（Kotlin + Jetpack Compose）对话型 AI Agent，界面参考 DeepSeek 消费端 App，只做文字对话与图片输入，把「讲题」这件事做得尽量完整：学段与风格预设、Markdown 与公式渲染、网页搜索、会话文件夹、以及本地工具调用。

最新版本 **4.0.0**：
1. **单常驻 WebView 对话视口重构**：主对话流收敛为单个常驻 WebView，移植增量 Markdown/KaTeX 分块冻结、贴底状态机与超长对话分页窗口预载，大幅提升长对话流畅度。
2. **分文件异步存储与细粒度状态流**：拆分存储至 `smath_v4/`（自动从旧版 `smath_data.json` 无损迁移），输入态下沉至独立 `V4ComposerDock`，消除打字与流式生成时的全屏重组。
3. **Word（`.docx`）内嵌图片完整读取**：按正文阅读顺序提取 `.docx` 内嵌图片（含 DrawingML / VML / 脚注与 `word/media/` 兜底，支持透明图白底转换与纯图片文档），并在正文中插入 `[图片 N]` 对应标记随消息一并发送。

## 功能

- **复杂分支对话**：新建会话时可开启。一轮问答＝一个节点，`@` 位置变成分支图标，点开是「对话拓扑」：长按看详情、拖动摆位、单击多选；选 1 个从该节点新建分支，选 2 个以上合并上游上下文（拓扑关系一并交给模型）。删除节点会连带下游并先确认，「跳转」只跳当前分支。
- **对话与渲染**：流式输出、思考过程（默认折叠，折叠时显示最后一行，右上角「展开 / 收起」小区域点击展开，整行不响应点击，滑动时不会误触）、Markdown、KaTeX 公式（超宽公式可横向拖动，拖动时不会误触发页面滚动）、代码块、表格、引用；长回答自动续写，避免被长度上限截断；计时口径是整个输出过程的总耗时。
- **多步工具调用**：主对话使用 OpenAI 兼容的原生 `tool_calls` / `role=tool` 协议，应用本地执行 `smath_calculate`、`smath_draw`、`smath_linear_algebra`、`smath_lean_check` 及文件 Agent 工具（`smath_fs_list`、`smath_fs_read`、`smath_fs_write`、`smath_fs_edit`）并把真实结果回传，模型据此继续作答；工具往返不设固定 8 轮上限。工具卡片可展开参数、结果与 Lean 文档；旧会话中的文本工具块仍可渲染，但不会自动重复执行。状态栏显示轮数、工具步数、tok/s、总 token、缓存与上下文占用。
  - 计算器：复数、常见数值函数。
  - 绘图 Agent：函数图像、参数方程（`param("x(t)","y(t)",t0,t1,采样数)`，精度可调，画不准的曲线会被拒绝）、直线、点、文字标注，无限画布，支持双指缩放与拖动，可编辑重绘。绘制成功后模型会把同一段绘图命令用 `[$$paint_start$$]`/`[$$paint_end$$]` 写进回答正文，回答里直接显示这张图，而不是只有一句“已绘制”。
  - 线性代数计算器：`det / rank / inv / rref / transpose / trace / charpoly / solve / mul / factor / expand / simplify / subst`，结果用 LaTeX 显示。设置页提供「查看工具示例效果」。
  - lean 编译 Agent：通过原生 `smath_lean_check` 工具把 Lean 4 代码发到电脑上的 `tools/lean_server.py`，由真正的 lean 编译一遍再回传 stdout/stderr；没填地址与 Key 时开关不可用。设置页可查看、复制或分享接口约定及最近一次真实 ping/check 请求文档，敏感请求头与密钥均脱敏；没有真实记录时会明确标注示例。
  - 文件 Agent：开启并授权后（Android 11+ 所有文件访问权限 / Android 10 及以下存储读写权限），模型可主动列出、读取、写入与修改沙盒文件夹内的文本文件；默认沙盒为 `Documents/Smath`，支持手动输入路径、系统文件夹选择器指定、一键打开文件夹与恢复默认沙盒，越界路径（`../`、符号链接逃逸等）一律拒绝。
- **Agent 预设**：数学问题、英语问题、知识点整理、苏格拉底式讲题、自定义；支持新建多个预设、排序、勾选后导出/导入 ZIP。预设只在会话开始时注入一次，用来设置学段与解答风格。
  - 学段：大学 / 高中 / 初中 / 小学。
  - 风格：通俗、严谨、优美、数学符号化、解释复杂符号的含义、从更本质的方法回答、先总体思路再详细过程、图文并茂（需开启绘图 Agent）、多用计算器agent（需开启任一计算类 Agent）、鼓励使用lean编译agent（需开启 lean 编译 Agent）。
- **模型与 API Key**：预设 DeepSeek 官方（不再内置 OpenAI / ChatGPT 服务商与模型，需要时自行添加 OpenAI 兼容服务商），可添加任意 OpenAI 兼容服务商（Base URL、模型列表、Key）；在聊天模型选择器、已有服务商卡片和新增服务商流程中均可通过 OpenAI 兼容 `GET /models` 一键获取模型，支持搜索、多选、全选、取消全选与并集合并；支持思考强度（关闭 / 低 / 中 / 高 / 最高）。Key 仅保存在应用私有目录，不参与备份。
- **联网搜索**：默认使用 DeepSeek 官方 `/v1/tools/search`，可单独配置 Key 与返回条数，结果作为上下文注入；设置中可关闭「显示搜索来源」以隐藏底部来源卡片及正文引用编号。
- **图片与文件上传**：拍照、相册选图后进入编辑/画笔页，也可通过「文件」打开系统文件选择器多选上传纯文本/代码、`.docx`（自动提取正文并按阅读顺序拆出内嵌图片）、`.xlsx`/`.pptx`（自动提取文本）及 PDF（逐页拆解为图片解析）；也可附加历史对话片段作为上下文。
- **会话与上下文管理**：文件夹（手动整理 / AI 整理 / 按日期分组）、置顶、重命名、Markdown 与 ZIP 批量导出（位于「设置 → 数据管理」），支持对话右上角一键压缩上下文，以及单模型 `128k` / `384k` / `1M` 上下文长度设置与接近上限时自动压缩。
- **其他**：分级设置页导航、对话字号（80%–160%，正文、思考、标题、代码与公式等比缩放，带实时预览与一键复位）、平板截屏悬浮按钮（打开开关即请求一次录屏授权，之后点悬浮球直接截图并进入裁剪）、检查更新（对比 GitHub 最新 tag，可走 gh-proxy 镜像或官方源）、错误码解释（把模型接口返回的错误用人话写在对话流里）、自动跟随输出开关。
- **后台生成与用量**：回答生成在前台服务里跑，切后台、锁屏都不会断（通知栏显示「正在回答」）；对话页输入框下方状态栏显示轮数、工具步数、tok/s、总 token、缓存命中率与上下文占用，设置页按服务商 / 模型累计 token（单位 M），可一键清空（有二次确认）。图片可选用压缩模式（长边 1024）节省 token。

## 安装

从 [Releases](https://github.com/335589054/Smath/releases) 下载 APK 安装即可，minSdk 26（Android 8.0），targetSdk 35。

当前源码版本 **4.0.0**（versionCode 36）。发布 APK 后应以实际构建产物更新文件名、大小与 SHA-256；不要复用旧版本校验和。

`dist/` 目录保存历史版本产物与 `SHA256SUMS.txt` 校验和，具体变更见 `docs/release-notes-3.0.0.md`、`docs/release-notes-3.0.2.md`、`docs/release-notes-3.0.3.md`、`docs/release-notes-3.0.4.md`、`docs/release-notes-3.0.5.md`、`docs/release-notes-3.0.6.md`、`docs/release-notes-3.0.7.md`、`docs/release-notes-3.0.8.md`、`docs/release-notes-3.0.9.md`、`docs/release-notes-3.1.0.md`、`docs/release-notes-3.2.0.md`、`docs/release-notes-3.4.0.md`、`docs/release-notes-3.5.0.md`、`docs/release-notes-4.0.0-rc1.md` 与 `docs/release-notes-4.0.0.md`。

## 配置

1. 首次启动进入「设置 → 模型和 API Key」，选一个服务商填入 API Key（或添加自定义服务商）。
2. 需要联网搜索时填写 DeepSeek Key（可与服务商 Key 相同）。
3. 在首页选择 Agent 预设；需要工具能力时到「特殊 Agent」开启绘图 / 计算器 / 线性代数计算器。
4. 想用 lean 编译：先在电脑上准备 lean，最省事是让服务自己装（PyPI 的 `lemma-lean`）：
   ```bash
   python tools/lean_server.py --install-lean        # 用 pip 装 Lean4 工具链
   python tools/lean_server.py --self-test           # 确认电脑认得到 lean
   python tools/lean_server.py --key 你的密钥         # 启动服务，会打印 http://电脑IP:8788
   ```
   把打印出的地址和 `--key` 填进手机设置页的「lean 编译 Agent」，开关才能打开。
   已经装过 elan / 官方 zip 的机器不用重复安装；lean 只能用模块方式启动时加 `--lean "python -m 模块名"`。
   注意**不要** `pip install lean`，那是量化交易 CLI，和定理证明器无关。
5. 全局提示词可在设置中查看与修改，只影响之后新建的会话。

## 构建

```powershell
$env:GRADLE_USER_HOME=".\.gradle-home"
$env:GRADLE_RO_DEP_CACHE="$env:USERPROFILE\.gradle\caches"
gradle --offline assembleRelease
```

- `local.properties` 需要指向本机 Android SDK。
- release 签名读取 `keystore.properties`（不入库），缺失时请自行生成 keystore。
- 公式与 Markdown 依赖随包内置：`app/src/main/assets/vendor/` 下的 marked、DOMPurify、KaTeX（含全部字体）。

## 目录

```
app/src/main/java/com/smath/app/
  api/        聊天与搜索接口、错误码目录
  agent/      计算器、绘图解析、符号计算、lean 编译客户端、沙盒文件、工具执行器
  data/       数据模型、持久化、预设导入导出
  export/     会话导出（Markdown / ZIP）
  screenshot/ 截屏悬浮窗与录屏服务
  ui/         聊天、分级设置、抽屉、裁剪、Markdown 视图
  util/       图片处理、文件选择器与 PDF 拆图解析
app/src/main/assets/markdown.html   Markdown + KaTeX 渲染页
tools/lean_server.py   局域网 lean 编译服务（可选）
docs/         各版发布说明
```

## 数据与隐私

- 会话、预设与服务商配置保存在应用私有目录的 `smath_v4/`（从旧版 `smath_data.json` 自动迁移），系统备份已关闭。
- 只有发起对话时才会把消息发送到你选择的服务商；联网搜索会先把查询词发给 DeepSeek。
- 本仓库不含任何 API Key。

## 许可

代码以 MIT 许可发布，见 [LICENSE](LICENSE)。内置第三方组件（marked、DOMPurify、KaTeX 及其字体）遵循各自许可，见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。