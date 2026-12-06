# Smath 3.0.8

## 背景

3.0.7 消除了跳变，但出现大量空白与结尾显示不完整。取证定位到空白/截断的来源：
暖 WebView 池复用后，`markdown.html` 的高度去重变量 `lastReportedHeight` 是**每个 WebView** 的；
新内容高度若恰好等于该视图上一条内容的上报值，`notify()` 直接 return，宿主盒子停在旧高度
（旧值偏大＝空白，旧值偏小＋`overflow:hidden`＝结尾截断）。

按用户要求，主界面中间的聊天滚动模块**从零重写**为独立文件，高度/滚动契约集中在一处。

## 重写：`app/src/main/java/com/smath/app/ui/ChatScrollPane.kt`

- `ChatScrollController`：对外只暴露 `canScrollForward`、`requestStick()`、`pinToBottom(scope)`、
  `jumpToMessage(index)`；输入区“底部/查看回答”、跳转面板、分支跳转不再直接持有 LazyListState。
- `ChatScrollPane`：拥有列表、贴底/跟随/跳转/视口对齐、锚点补偿与取证日志（JUMP/JANK/height/pin）。
  - 高度契约：盒子高度＝当前内容实测高度；进入组合先用上一次已知高度做初值（不塌回 20dp）；
    每次渲染强制上报收敛；高度变化同帧同步锚点补偿。
  - 滚动契约：贴底声明＋未拖动＋未惯性三者同时成立才自动贴底，挂起一帧后复查；
    非生成期仅真底部对齐；惯性结束停在历史中间绝不贴底。
- `ChatScreen.kt` 删除原列表/滚动/高度代码（约 250 行），改为装配 `ChatScrollPane` 与控制器。

## 空白/截断修复

- `app/src/main/assets/markdown.html`：`render()` 入口重置 `lastReportedHeight = -1`，
  暖池复用下每次渲染都上报真实高度，盒子不再停在旧高度。

## 版本

- `versionCode` 28，`versionName` 3.0.8。