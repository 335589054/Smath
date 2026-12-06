# Smath 3.0.5

3.0.4 复测仍有跳变。本版不再继续猜布局原因，改为「手势层加固 + 跳变取证」双管齐下。

## 手势层加固

- `MarkdownView` 的触摸监听在 `ACTION_UP`/`ACTION_CANCEL` 也解除 `requestDisallowInterceptTouchEvent`：公式横滑锁此前只靠 JS `touchend` 解除，手势被上层抢走只发 `cancel` 时锁会残留，后续整段手势不被列表拦截，表现为滑动断档/跳变。
- `markdown.html` 的 `html, body` 增加 `overflow: hidden`：宿主已按内容高度给定 WebView 尺寸，页面自身不允许纵向滚动，杜绝 WebView 抢纵向手势。

## 跳变取证（只记录、不干预）

- `SmathScroll` 日志标签：
  - `JUMP idx a->b off x->y drag= scrolling= stick=`：连续两帧锚点索引差 ≥2 或同索引偏移差 >600px 时记录；
  - `height idx= old= new= anchor= ...`：每次高度写入与是否补偿；
  - `pin bottom= stick= drag= scrolling=`：每次自动贴底。
- 复现一次后 `adb logcat -d -s SmathScroll` 即可区分跳变来自高度补偿、自动贴底还是手势断档。

## 版本

- `versionCode` 25，`versionName` 3.0.5。