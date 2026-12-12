# Smath 3.1.0

## 对话字号可调（80%–160%）

设置页新增「字体大小」滑杆：一个倍率同时作用于提问、回答、思考过程，以及
回答里的标题、代码与 KaTeX 公式，不再需要为了看清公式去改系统字体（那会把整个
界面一起放大，聊天页面反而更挤）。

- 滑杆范围 0.8–1.6，按 5% 一档吸附（`ChatViewModel.setChatFontScale` 里
  `(scale * 20).roundToInt() / 20f`），拖动时的浮点噪声不会写进存档。
- 滑杆下方有一行随倍率变化的实时预览，非 100% 时显示「恢复标准大小」。
- 偏好存进 `AppSettings.chatFontScale`（默认 1.0，即标准字号）。

## 为什么正文走 textZoom 而不是改 Compose 字号

Markdown 正文在 WebView 里渲染，标题、代码块、KaTeX 公式各有自己的字号体系。只改
Compose 的 `fontSize` 会出现“正文变大、公式没动”的错层，而 `WebSettings.textZoom`
是 WebView 自己按文本放大的机制，页面内所有文字（含公式）等比缩放，布局也随之重排。

`MarkdownView` 的计算方式是「系统字体缩放 × 应用内倍率」：

```kotlin
fun zoomOf(view: WebView): Int =
    ((scaledDensity / density) * 100 * fontScale).roundToInt()
```

所以用户之前为无障碍调大的系统字号不会被应用设置抹掉，两个倍率叠乘。

## 暖池复用视图也要刷倍率

`MarkdownWebViewPool` 回收的 WebView 会带着上一次的 `textZoom` 回来。若只在创建时设一次，
滚动中复用的旧视图就会以旧字号出现——同屏消息字号不一致。因此：
- 复用时（`init` 块末尾）无条件 `settings.textZoom = zoomOf(this)`；
- `LaunchedEffect` 的 key 里加入 `fontScale`，倍率变化时**先刷 textZoom、再重渲内容**，
  页面里的 `ResizeObserver` 把新高度报回来，滚动模块按「旧值 → 新值」做同帧锚点补偿，
  调字号的瞬间不会瞬移。

## 旧存档兼容

Gson 反序列化旧 `smath_data.json` 时缺失的 `Float` 字段得到的是 `0`，而**不是** Kotlin 的数据类默认值
`1f`。若原样读取，老用户升级后字号会变成 0，整页文字消失。`AppStore` 在加载时统一校正：

```kotlin
chatFontScale = settings.chatFontScale.takeIf { it in 0.8f..1.6f } ?: 1f
```

越界（含 0）一律回落到标准字号。

## 版本

- `versionCode` 30，`versionName` 3.1.0。
- 其余功能与 3.0.9 一致（含常驻 JS 桥与 `ChatScrollPane` 滚动实现）。