# Smath 3.0.9

## 空白/截断的真正根因（3.0.7/3.0.8 遗留）

真机日志（`out/scroll-trace-3.0.8.txt`）里**一条 `height` 上报都没有**：暖 WebView 池复用后
高度上报永久失效，所有 Markdown 盒子停在初值（无缓存时 22dp），页面因此大面积空白、结尾截断；
同时因为高度不再变化，3.0.7/3.0.8 的“不跳”其实是高度冻结的假象。

机制：`addJavascriptInterface` 注入的对象绑定在页面加载时的 JS 上下文；旧实现在条目回收时
`removeJavascriptInterface("SmathBridge")`、复用时再 `addJavascriptInterface`，但**已加载页面不会
因 remove+re-add 刷新注入对象**，暖视图里 `window.SmathBridge` 失效，`notify()` 静默跳过上报。

## 第二个根因：锚点补偿从未生效

`SpecialAgentContent.record()` 先写高度缓存、再通知滚动模块；滚动模块用“旧值→新值”的差做
同帧补偿，读到的旧值已等于新值 → `old == value` 静默 return。所以 3.0.4–3.0.6 的补偿一次都没
执行过（日志里零条 `height` 记录），跳变一直存在。

修复：`record()` 改为**先通知滚动模块、再写缓存**，补偿拿到真实差值。

## 修复

`app/src/main/java/com/smath/app/ui/MarkdownView.kt`：
- 新增常驻桥 `MarkdownBridge`（`onHeight`/`onFormulaLock`，主线程 post 回调），与 WebView 同生命周期，
  **只注入一次**；池改为 `ArrayDeque<Pair<WebView, MarkdownBridge>>`。
- 复用时只换桥的回调指向（`heightSink`/`lockSink`/`view`），回收时置空，不再 remove/re-add 注入。
- 高度上报恢复后，盒子收敛到真实内容高度（空白/截断消除），同帧锚点补偿重新生效（防跳变）。

保留 3.0.8 的 `ChatScrollPane` 重写与 `render()` 高度去重重置。

## 版本

- `versionCode` 29，`versionName` 3.0.9。