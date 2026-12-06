# Smath 3.0.7

## 取证结论（3.0.6 真机日志 out/scroll-trace-3.0.6.txt）

```
JUMP idx 3->6 off 50537->7229 drag=false scrolling=true stick=true items=6:8615,7:59
JUMP idx 4->6 off 28->7229    drag=false scrolling=true stick=true items=6:8615,7:59
```

落点 7229 + 视口高 ≈ 8615 + 59，恰为**内容底边夹断点**；且这些时刻**没有任何 pin / height 日志**
→ 不是自动贴底、也不是锚点补偿，而是**条目高度骤然塌缩后 LazyColumn 把滚动位置夹到边界**。
塌缩来源：高度缓存键带内容长度（`…@text.length`），流式每个 token、落库、编辑都会缓存 miss，
MarkdownView 盒子塌回 20dp。另一来源：条目回收即 `WebView.destroy()`、重进现场初始化 + KaTeX 重渲，
主线程被占住数百毫秒，fling 丢帧后下一帧落点极远＝肉眼瞬移（与“跳变固定在上一轮会话开头”吻合：
那里正是新 WebView 进入视口被创建的位置）。

## 修复

- `app/src/main/java/com/smath/app/ui/SpecialAgentContent.kt`：高度缓存键改为只按“消息+段”
  （`heightKey#key`），不再带内容长度；内容变化时先沿用上一次高度、再由同帧锚点补偿修正，绝不塌缩。
- `app/src/main/java/com/smath/app/ui/MarkdownView.kt`：新增暖 WebView 池（上限 8）。
  回收时已加载完成的视图回池复用而非 destroy；重进时直接 `evaluateJavascript` 重渲，
  不再现场初始化 WebView / 加载 markdown.html，消除惯性滑动期间的主线程卡顿。
- `app/src/main/java/com/smath/app/ui/ChatScreen.kt`：取证日志新增 `JANK gap=…ms`
  （惯性期间两帧间隔 >80ms 即记录），用于确认卡顿是否消除。

## 版本

- `versionCode` 27，`versionName` 3.0.7。