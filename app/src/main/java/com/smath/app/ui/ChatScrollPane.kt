package com.smath.app.ui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.smath.app.data.AttachedFile
import com.smath.app.data.ChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

internal const val V3_STREAMING_THINKING_KEY = "streaming"

/**
 * 聊天滚动模块的对外控制器：输入区“底部/查看回答”、跳转面板、分支跳转等
 * 都通过它操作列表，不直接持有 LazyListState。
 */
class ChatScrollController {
    internal val stickState = mutableStateOf(true)
    internal val dragState = mutableStateOf(false)
    internal val forwardState = mutableStateOf(false)
    internal var pinAction: (suspend () -> Unit)? = null
    internal var jumpAction: ((Int) -> Unit)? = null

    /** 还能往更新的方向滚（＝没贴在对话结尾）。 */
    val canScrollForward: Boolean get() = forwardState.value

    /** 声明“接下来要贴底”：新对话、发送、重试、重新生成、跳到底部等。 */
    fun requestStick() {
        stickState.value = true
        dragState.value = false
    }

    fun pinToBottom(scope: CoroutineScope) {
        scope.launch { pinAction?.invoke() }
    }

    /** index 为消息列表下标（不含欢迎页/流式/免责声明）。 */
    fun jumpToMessage(index: Int) {
        jumpAction?.invoke(index)
    }
}

@Composable
fun rememberChatScrollController(): ChatScrollController = remember { ChatScrollController() }

/**
 * 主界面中间的聊天滚动模块（3.0.8 从零重写）。
 *
 * 高度契约：
 *  - 每个 Markdown 段盒子的高度＝该段当前内容的实测高度；进入组合时先用上一次
 *    已知高度做初值（绝不塌回 20dp），渲染后强制上报收敛到真实值；
 *  - 高度变化在同一主线程回调里做同步锚点补偿，惯性滑动经过条目开头不瞬移；
 *  - WebView 暖池复用，回收/重进不做现场初始化，惯性期间不卡主线程。
 *
 * 滚动契约：
 *  - 只有“贴底声明 + 未拖动 + 未在惯性”三者同时成立才自动贴底，且挂起一帧后复查；
 *  - 非生成期只有真的停在底部才对齐；惯性结束时停在历史中间绝不贴底；
 *  - 跳转面板/查看回答用 animateScrollToItem 把目标条目顶边对齐视口顶边。
 */
@Composable
fun ChatScrollPane(
    activeId: String?,
    messages: List<ChatMessage>,
    streaming: StreamingMessage?,
    dark: Boolean,
    drawingCanvasSize: Int,
    fontScale: Float = 1f,
    autoFollowStreaming: Boolean,
    showSearchCitations: Boolean = true,
    compressedUpToMessageId: String? = null,
    onViewCompressedSummary: () -> Unit = {},
    thinkingStates: MutableMap<String, Boolean>,
    heights: MutableMap<String, Int>,
    heightRevision: Int,
    onHeightRevision: () -> Unit,
    controller: ChatScrollController,
    onEditMessage: (ChatMessage) -> Unit,
    onImageClick: (String) -> Unit,
    onFileClick: (AttachedFile) -> Unit = {},
    onRetry: () -> Unit,
    onRegenerate: () -> Unit,
    welcome: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    var stickToBottom by controller.stickState
    var userDragging by controller.dragState
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val viewportHeight = remember { intArrayOf(0) }

    // 最终消息已落库时不再画流式条目，避免同 id 内容同时出现一帧。
    val live = streaming?.takeIf { s -> messages.none { it.id == s.messageId } }
    val welcomeOffset = if (messages.isEmpty() && live == null) 1 else 0
    val bottomItemIndex = welcomeOffset + messages.size + (if (live != null) 1 else 0)
    val lastUserId = messages.lastOrNull { it.isUser }?.id
    val lastMessageId = messages.lastOrNull()?.id

    suspend fun pinToBottom() {
        android.util.Log.d(
            "SmathScroll",
            "pin bottom=$bottomItemIndex stick=$stickToBottom drag=$userDragging scrolling=${listState.isScrollInProgress}"
        )
        listState.scrollToItem(bottomItemIndex, Int.MAX_VALUE)
    }

    fun jumpToMessage(index: Int) {
        if (index < 0) return
        stickToBottom = false
        scope.launch { listState.animateScrollToItem(index + welcomeOffset) }
    }

    fun autoFollowAllowed(): Boolean = stickToBottom && !userDragging && !listState.isScrollInProgress

    controller.pinAction = { pinToBottom() }
    controller.jumpAction = { jumpToMessage(it) }
    controller.forwardState.value = listState.canScrollForward

    LaunchedEffect(activeId) {
        stickToBottom = true
        userDragging = false
        pinToBottom()
    }

    // 生成结束时只对齐一次底部；平时的高度位移由同步锚点补偿处理。
    LaunchedEffect(streaming == null, activeId) {
        if (streaming != null) return@LaunchedEffect
        if (!stickToBottom || userDragging || listState.isScrollInProgress) return@LaunchedEffect
        pinToBottom()
    }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> userDragging = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> userDragging = false
            }
        }
    }

    // 惯性滑动结束时才判定是否继续贴底；滑动过程中绝不做自动滚动。
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .drop(1)
            .collect { scrolling ->
                if (!scrolling) {
                    stickToBottom = !listState.canScrollForward
                    if (stickToBottom) pinToBottom()
                }
            }
    }

    // 取证：锚点突变记 JUMP；惯性期间帧间隔 >80ms 记 JANK（主线程被占住）。
    LaunchedEffect(listState) {
        var prevIndex = -1
        var prevOffset = 0
        var prevNanos = 0L
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val now = System.nanoTime()
                val gapMs = if (prevNanos == 0L) 0L else (now - prevNanos) / 1_000_000
                prevNanos = now
                if (listState.isScrollInProgress && gapMs > 80) {
                    android.util.Log.d("SmathScroll", "JANK gap=${gapMs}ms idx=$index off=$offset stick=$stickToBottom")
                }
                if (prevIndex >= 0) {
                    val indexJump = kotlin.math.abs(index - prevIndex) >= 2
                    val offsetJump = index == prevIndex && kotlin.math.abs(offset - prevOffset) > 600
                    if (indexJump || offsetJump) {
                        android.util.Log.d(
                            "SmathScroll",
                            "JUMP idx $prevIndex->$index off $prevOffset->$offset " +
                                "drag=$userDragging scrolling=${listState.isScrollInProgress} stick=$stickToBottom " +
                                "items=" + listState.layoutInfo.visibleItemsInfo.joinToString(",") {
                                    "${it.index}:${it.size}"
                                }
                        )
                    }
                }
                prevIndex = index
                prevOffset = offset
            }
    }

    // 贴底跟随：感知消息数、流式长度与任何一次量高；挂起一帧后必须复查，
    // 避免抬手与惯性启动之间一帧空窗里误贴底。
    LaunchedEffect(listState) {
        snapshotFlow {
            listOf(
                messages.size,
                streaming?.content?.length ?: 0,
                streaming?.reasoning?.length ?: 0,
                heightRevision
            )
        }.collect {
            if (!autoFollowAllowed()) return@collect
            if (!autoFollowStreaming && streaming != null) return@collect
            withFrameNanos { }
            if (!autoFollowAllowed()) return@collect
            if (streaming == null && listState.canScrollForward) return@collect
            pinToBottom()
        }
    }

    /**
     * 高度管理唯一入口：写缓存 + 同步锚点补偿。
     * 补偿对象＝锚点侧条目（顶边已到达/越过视口顶边，或就是首可见条目）；
     * 从底边新进入且非首可见的条目不补偿——它长高只推尚未可见的内容。
     */
    fun onMarkdownHeight(itemIndex: Int, key: String, value: Int) {
        if (value <= 0) return
        val old = heights[key] ?: 0
        if (old == value) return
        heights[key] = value
        onHeightRevision()
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == itemIndex } ?: return
        val isAnchorSide = item.offset <= info.viewportStartOffset ||
            item.index == info.visibleItemsInfo.firstOrNull()?.index
        android.util.Log.d(
            "SmathScroll",
            "height idx=$itemIndex old=$old new=$value anchor=$isAnchorSide " +
                "drag=$userDragging scrolling=${listState.isScrollInProgress} stick=$stickToBottom"
        )
        if (isAnchorSide) {
            listState.dispatchRawDelta((value - old).toFloat())
        }
    }

    Box(
        modifier = modifier
            // 键盘弹出/收起改变视口高度：贴底状态下重新对齐。
            .onSizeChanged { size ->
                val previous = viewportHeight[0]
                viewportHeight[0] = size.height
                if (previous != 0 && previous != size.height && stickToBottom && !userDragging) {
                    scope.launch {
                        withFrameNanos { }
                        pinToBottom()
                    }
                }
            },
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            state = listState,
            reverseLayout = false,
            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth().fillMaxHeight(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            if (messages.isEmpty() && live == null && welcome != null) {
                item(key = "welcome") { welcome() }
            }
            itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
                if (message.isUser) {
                    V3UserMessage(
                        message = message,
                        canEdit = message.id == lastUserId && streaming == null,
                        onEdit = { onEditMessage(message) },
                        onImageClick = onImageClick,
                        onFileClick = onFileClick,
                        fontScale = fontScale
                    )
                } else {
                    V3AssistantMessage(
                        message = message,
                        dark = dark,
                        drawingCanvasSize = drawingCanvasSize,
                        thinkingExpanded = thinkingStates[message.id] == true,
                        onToggleThinking = {
                            thinkingStates[message.id] = !(thinkingStates[message.id] ?: false)
                        },
                        heights = heights,
                        onSegmentHeight = { key, value -> onMarkdownHeight(index, key, value) },
                        showSearchCitations = showSearchCitations,
                        canRetry = message.id == lastMessageId && message.error != null && streaming == null,
                        onRetry = onRetry,
                        canRegenerate = message.id == lastMessageId && streaming == null,
                        onRegenerate = onRegenerate,
                        fontScale = fontScale
                    )
                }
                if (compressedUpToMessageId != null && message.id == compressedUpToMessageId) {
                    V3CompressionDivider(onClick = onViewCompressedSummary)
                }
            }
            if (live != null) {
                item(key = "streaming") {
                    V3StreamingMessage(
                        streaming = live,
                        dark = dark,
                        drawingCanvasSize = drawingCanvasSize,
                        thinkingExpanded = thinkingStates[V3_STREAMING_THINKING_KEY] == true,
                        onToggleThinking = {
                            thinkingStates[V3_STREAMING_THINKING_KEY] =
                                !(thinkingStates[V3_STREAMING_THINKING_KEY] ?: false)
                        },
                        heights = heights,
                        onSegmentHeight = { key, value -> onMarkdownHeight(messages.size, key, value) },
                        fontScale = fontScale
                    )
                }
            }
            item(key = "disclaimer") {
                Text(
                    text = "内容由 AI 生成，请仔细甄别",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.58f),
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
