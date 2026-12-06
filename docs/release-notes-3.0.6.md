# Smath 3.0.6

## 取证结论（3.0.5 真机日志 out/scroll-trace-3.0.5.txt）

```
JUMP idx 1->3 off 8244->2770 drag=false scrolling=true stick=true items=3:4156,4:59
```

跳变发生在**惯性滑动进行中**、且 `stickToBottom=true`：视口被一次性拽回对话结尾
（锚点从消息 1 的 8244px 处跳到末条消息 3 的 2770px 处，恰等于 `scrollToItem(末条目, MAX)` 的落点）。
期间没有任何高度写入/补偿日志 → 与 WebView 量高、锚点补偿无关；前四轮布局侧修补方向错了。

## 根因

抬手（`DragInteraction.Stop`）与惯性启动之间存在一帧 `isScrollInProgress=false` 的空窗。
自动跟随的 `snapshotFlow.collect` 在空窗里通过 `autoFollowAllowed()` 判定，`withFrameNanos {}`
挂起一帧后**不再复查**就 `pinToBottom()`——此时惯性已经起跳，于是整页被拽回底部。
从底部向上滑时 `stickToBottom` 必为 true，故向上必跳；从历史向下滑时 stick 为 false，故不跳。
3.0.3 反向布局下两个方向的 stick 语义都对上了空窗，故双向都跳。

## 修复（app/src/main/java/com/smath/app/ui/ChatScreen.kt）

- 跟随 collect 在 `withFrameNanos {}` 之后**重新判定** `autoFollowAllowed()`；空窗通过、惯性已起跳的情形被拦截。
- 非生成期追加 `!listState.canScrollForward` 条件：惯性结束停在历史中间时，即使 stick 残留 true 也不贴底。
- 生成结束的对齐 effect 增加 `isScrollInProgress` 守卫：生成结束发生在惯性期间不再拽页。
- 惯性停止判定处：仅当确实停在底部才对齐一次（覆盖上一条守卫漏掉的情形），停在历史中间绝不贴底。
- 保留 3.0.5 的手势加固与 `SmathScroll` 取证日志，便于本轮复测确认。

## 版本

- `versionCode` 26，`versionName` 3.0.6。