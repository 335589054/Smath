package com.smath.app.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smath.app.data.AgentPreset
import com.smath.app.data.BranchNode
import com.smath.app.data.ContextReference
import com.smath.app.data.Conversation
import com.smath.app.data.contextWindowFor
import com.smath.app.data.providerKindColor
import com.smath.app.export.ConversationExport
import com.smath.app.util.ImageUtils
import java.io.File
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private const val V3_STREAMING_THINKING_KEY = "streaming"
private const val V3_PENDING_NODE_ID = "pending-edit-node"

/**
 * Smath 3.0 主对话工作台。
 *
 * 此文件只负责会话状态、系统能力和滚动协调；所有视觉组件位于
 * ChatScreenV3Components.kt。图片裁剪、特殊 Agent、分支拓扑和导出仍使用原模块。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    dark: Boolean,
    onMenu: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestCrop: (sourcePath: String, onDone: (String) -> Unit) -> Unit,
    externalDraftImage: String? = null,
    onExternalDraftImageConsumed: () -> Unit = {}
) {
    val data by viewModel.data.collectAsStateWithLifecycle()
    val active by viewModel.activeConversation.collectAsStateWithLifecycle()
    val streamingAll by viewModel.streaming.collectAsStateWithLifecycle()
    val selectedPresetId by viewModel.selectedPresetId.collectAsStateWithLifecycle()
    val branchModeOn by viewModel.branchMode.collectAsStateWithLifecycle()
    val liveUsage by viewModel.liveUsage.collectAsStateWithLifecycle()
    val streaming = streamingAll?.takeIf { it.conversationId == active?.id }
    val settings = data.settings

    var input by remember(active?.id) { mutableStateOf("") }
    var draftImages by remember(active?.id) { mutableStateOf(emptyList<String>()) }
    var draftContexts by remember(active?.id) { mutableStateOf(emptyList<ContextReference>()) }
    val thinkingStates = remember(active?.id) { mutableStateMapOf<String, Boolean>() }
    val markdownHeights = remember(active?.id) { mutableStateMapOf<String, Int>() }

    var showModelSheet by remember { mutableStateOf(false) }
    var showPresetLibrary by remember { mutableStateOf(false) }
    var presetSheetTarget by remember { mutableStateOf<AgentPreset?>(null) }
    var presetSheetIsNew by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showContextSheet by remember { mutableStateOf(false) }
    var previewImage by remember { mutableStateOf<String?>(null) }
    var showJumpSheet by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<String?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var showBranchGraph by remember { mutableStateOf(false) }
    var deleteNodeId by remember { mutableStateOf<String?>(null) }

    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraStartedAt by rememberSaveable { mutableLongStateOf(0L) }
    var exporting by remember { mutableStateOf(false) }
    var pendingExportKind by remember { mutableStateOf<String?>(null) }
    var exportTarget by remember { mutableStateOf<Conversation?>(null) }

    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var stickToBottom by remember(active?.id) { mutableStateOf(true) }
    // 手指正在拖动列表
    var userDragging by remember(active?.id) { mutableStateOf(false) }
    // reverseLayout 下“还能往更新的方向滚”= canScrollBackward（偏移还能减小）。
    val canScrollBackward by remember { derivedStateOf { listState.canScrollBackward } }
    // 列表视口高度（键盘弹出/收起时会变），用数组避免写入触发重组。
    val viewportHeight = remember { intArrayOf(0) }

    LaunchedEffect(externalDraftImage) {
        val path = externalDraftImage
        if (!path.isNullOrBlank()) {
            draftImages = draftImages + path
            onExternalDraftImageConsumed()
        }
    }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val stored = cameraPath
        val kept = stored?.takeIf { File(it).let { file -> file.exists() && file.length() > 0 } }
        val fallback = if (kept == null) {
            val since = if (cameraStartedAt > 0L) cameraStartedAt - 2000L
            else System.currentTimeMillis() - 10 * 60 * 1000L
            ImageUtils.latestCameraFile(context, since)?.absolutePath
        } else null
        val path = kept ?: fallback
        cameraPath = null
        cameraStartedAt = 0L
        if (path != null) {
            onRequestCrop(path) { cropped -> draftImages = draftImages + cropped }
        } else if (success) {
            Toast.makeText(context, "拍照完成但找不到照片文件", Toast.LENGTH_SHORT).show()
        }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val path = ImageUtils.copyToCache(context, uri)
            if (path == null) {
                Toast.makeText(context, "无法读取这张图片", Toast.LENGTH_SHORT).show()
            } else {
                onRequestCrop(path) { cropped -> draftImages = draftImages + cropped }
            }
        }
    }

    fun runExport(uri: Uri?) {
        val conversation = exportTarget
        val requested = pendingExportKind
        exportTarget = null
        pendingExportKind = null
        if (uri == null || requested == null) return
        scope.launch {
            exporting = true
            try {
                when (requested) {
                    "markdown" -> {
                        val target = conversation ?: return@launch
                        ConversationExport.writeMarkdown(context, uri, target)
                        Toast.makeText(context, "已导出 Markdown", Toast.LENGTH_SHORT).show()
                    }
                    "zip" -> {
                        val count = ConversationExport.writeAllZip(context, uri, viewModel.data.value)
                        Toast.makeText(context, "已导出 $count 个对话", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (t: Throwable) {
                Toast.makeText(context, "导出失败：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            } finally {
                exporting = false
            }
        }
    }

    val createMarkdownExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri -> runExport(uri) }
    val createZipExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> runExport(uri) }

    val launchCamera: () -> Unit = {
        try {
            val file = ImageUtils.cameraFile(context)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            cameraPath = file.absolutePath
            cameraStartedAt = System.currentTimeMillis()
            takePicture.launch(uri)
        } catch (t: Throwable) {
            Toast.makeText(context, "无法打开相机：${t.message}", Toast.LENGTH_SHORT).show()
        }
    }
    val launchPicker: () -> Unit = {
        try {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (t: Throwable) {
            Toast.makeText(context, "无法打开相册：${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 列表是 reverseLayout：索引 0（免责声明/最新一条）永远贴在视口底边，
     * 偏移 0 就是“对话结尾”。贴底只需要回到偏移 0，不需要逐帧追高度。
     */
    suspend fun pinToBottom() {
        listState.scrollToItem(0)
    }

    /**
     * 是否允许自动贴底：只有用户没有拖动、列表也没有在惯性滑动时才允许。
     * 之前只判断拖动结束，惯性滑动期间来一个 token 就会把用户甩到对话结尾。
     */
    fun autoFollowAllowed(): Boolean = stickToBottom && !userDragging && !listState.isScrollInProgress

    val displayPresetId = active?.presetId?.takeIf { it.isNotBlank() } ?: selectedPresetId
    val activePreset = settings.presets.firstOrNull { it.id == displayPresetId } ?: settings.presets.firstOrNull()
    val exportableConversation = active?.takeIf { it.messages.isNotEmpty() && streaming == null }
    val chatMessages = viewModel.visibleMessages(active)
    // 最终消息已经落库时不再画流式条目：否则两条同 id 的内容会同时出现一帧，页面会先长后短地跳一下。
    val liveStreaming = streaming?.takeIf { live -> chatMessages.none { it.id == live.messageId } }
    val lastUserId = chatMessages.lastOrNull { it.isUser }?.id
    val lastMessageId = chatMessages.lastOrNull()?.id
    val lastAssistantIndex = chatMessages.indexOfLast { it.isAssistant }
    val lastAnswerIndex = when {
        liveStreaming != null -> chatMessages.size
        lastAssistantIndex >= 0 -> lastAssistantIndex
        else -> -1
    }
    val canJump = chatMessages.isNotEmpty()
    val currentNodeLabel = active?.nodes?.firstOrNull { it.id == active?.currentNodeId }?.snippet?.take(18)
    val atBranchPoint = active?.complexBranching == true && active?.pendingParentIds?.isEmpty() == true &&
        active?.currentNodeId != null && active?.nodes?.lastOrNull()?.id != active?.currentNodeId

    val stats = streaming?.stats ?: active?.lastTurnStats ?: com.smath.app.data.TurnStatistics()
    val livePrompt = liveUsage?.getOrNull(0) ?: 0L
    val contextTokens = if (streaming != null && livePrompt > 0L) livePrompt else active?.lastPromptTokens ?: 0L
    val contextWindow = contextWindowFor(settings.activeModel)

    fun jumpToMessage(index: Int) {
        if (index < 0) return
        // 数据顺序已反转为“新→旧”，再叠加底部的免责声明与流式条目两个固定项。
        val reversed = (chatMessages.size - 1 - index) + 1 + (if (liveStreaming != null) 1 else 0)
        stickToBottom = false
        scope.launch {
            listState.animateScrollToItem(reversed.coerceAtLeast(0))
            // reverseLayout 默认把条目底边对齐视口底边；比视口高的条目要把顶边露出来。
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == reversed }
            if (item != null) {
                val viewport = info.viewportEndOffset - info.viewportStartOffset
                val overflow = item.size - viewport
                if (overflow > 0) listState.scrollToItem(reversed, overflow)
            }
        }
    }

    fun openPresetConfiguration(preset: AgentPreset) {
        showPresetLibrary = false
        presetSheetIsNew = false
        presetSheetTarget = preset
    }

    fun openNewPreset() {
        showPresetLibrary = false
        presetSheetIsNew = true
        presetSheetTarget = AgentPreset(id = "", name = "新预设", builtIn = false, icon = "custom")
    }

    LaunchedEffect(active?.id) {
        stickToBottom = true
        userDragging = false
        // reverseLayout 偏移 0 即对话结尾；切换会话时回到偏移 0。
        listState.scrollToItem(0)
    }

    // 生成结束时只对齐一次底部；reverseLayout 下偏移 0 天然贴底，页面高度保持稳定。
    LaunchedEffect(streaming == null, active?.id) {
        if (streaming != null) return@LaunchedEffect
        if (!stickToBottom || userDragging) return@LaunchedEffect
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
            .drop(1) // 跳过初始值，避免刚进入会话就被判定成“用户滚过”
            .collect { scrolling ->
                if (!scrolling) stickToBottom = !listState.canScrollBackward
            }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(active?.messages?.size ?: 0, streaming?.content?.length ?: 0, streaming?.reasoning?.length ?: 0)
        }.collect {
            if (!autoFollowAllowed()) return@collect
            if (!settings.autoFollowStreaming && streaming != null) return@collect
            withFrameNanos { }
            pinToBottom()
        }
    }

    // 高度变化只用于缓存，不再用 scrollBy 补偿：WebView 重新量高时的高频 delta
    // 曾把列表甩到上一轮开头，这里只保留稳定高度缓存。
    fun onMarkdownHeight(key: String, value: Int) {
        if (value <= 0) return
        if (markdownHeights[key] == value) return
        markdownHeights[key] = value
    }

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
    ) {
        V3ChatTopBar(
            title = active?.title ?: "新对话",
            presetName = active?.presetName?.ifBlank { null } ?: activePreset?.name.orEmpty(),
            providerName = settings.providers.firstOrNull { it.id == settings.activeProviderId }?.name.orEmpty(),
            modelName = settings.activeModel,
            providerColor = providerKindColor(
                settings.providers.firstOrNull { it.id == settings.activeProviderId }?.kind ?: "custom"
            ),
            onMenu = onMenu,
            onNewChat = {
                viewModel.newChat()
                stickToBottom = true
            },
            onPickModel = { showModelSheet = true },
            onOpenPresets = { showPresetLibrary = true },
            onExportMarkdown = exportableConversation?.let { conversation ->
                {
                    pendingExportKind = "markdown"
                    exportTarget = conversation
                    createMarkdownExport.launch(ConversationExport.suggestedMarkdownName(conversation))
                }
            },
            onExportAll = if (data.conversations.isNotEmpty()) {
                {
                    pendingExportKind = "zip"
                    exportTarget = null
                    createZipExport.launch(ConversationExport.suggestedZipName())
                }
            } else null
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                // 键盘弹出/收起会改变列表视口高度：贴底状态下重新对齐，
                // 否则视口一变，用户看到的就是内容“跳”到上一轮开头。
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
                // 聊天列表标准做法：reverseLayout 让最新消息钉在视口底边（偏移 0）。
                // 往历史方向翻时，新组合的条目从“非锚点侧”进入，WebView 异步量高
                // 不再推动锚点，也就不会把整页拽走（正向列表向上滑必跳的根因）。
                // 空会话仍用正向布局，让欢迎页从顶部开始而不是沉在底边。
                reverseLayout = chatMessages.isNotEmpty() || liveStreaming != null,
                modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth().fillMaxHeight(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                if (chatMessages.isEmpty() && liveStreaming == null) {
                    item(key = "welcome") {
                        V3Welcome(
                            presets = settings.presets,
                            selectedPreset = activePreset,
                            onSelectPreset = viewModel::selectPreset,
                            onOpenPresets = { showPresetLibrary = true },
                            onAddPreset = ::openNewPreset,
                            branchMode = branchModeOn,
                            onToggleBranchMode = viewModel::setBranchMode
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
                if (liveStreaming != null) {
                    item(key = "streaming") {
                        V3StreamingMessage(
                            streaming = liveStreaming,
                            dark = dark,
                            drawingCanvasSize = settings.drawingCanvasSize,
                            thinkingExpanded = thinkingStates[V3_STREAMING_THINKING_KEY] == true,
                            onToggleThinking = {
                                thinkingStates[V3_STREAMING_THINKING_KEY] =
                                    !(thinkingStates[V3_STREAMING_THINKING_KEY] ?: false)
                            },
                            heights = markdownHeights,
                            onSegmentHeight = { key, value ->
                                onMarkdownHeight(key, value)
                            }
                        )
                    }
                }
                itemsIndexed(chatMessages.asReversed(), key = { _, message -> message.id }) { _, message ->
                    if (message.isUser) {
                        V3UserMessage(
                            message = message,
                            canEdit = message.id == lastUserId && streaming == null,
                            onEdit = {
                                editTarget = message.id
                                editDraft = message.content
                            },
                            onImageClick = { previewImage = it }
                        )
                    } else {
                        V3AssistantMessage(
                            message = message,
                            dark = dark,
                            drawingCanvasSize = settings.drawingCanvasSize,
                            thinkingExpanded = thinkingStates[message.id] == true,
                            onToggleThinking = {
                                thinkingStates[message.id] = !(thinkingStates[message.id] ?: false)
                            },
                            heights = markdownHeights,
                            onSegmentHeight = { key, value -> onMarkdownHeight(key, value) },
                            canRetry = message.id == lastMessageId && message.error != null && streaming == null,
                            onRetry = {
                                stickToBottom = true
                                viewModel.retryLast()
                            },
                            canRegenerate = message.id == lastMessageId && streaming == null,
                            onRegenerate = {
                                stickToBottom = true
                                viewModel.regenerateLast()
                            }
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 880.dp).fillMaxWidth()) {
                if (active != null && active?.complexBranching == true &&
                    (active?.pendingParentIds?.isNotEmpty() == true || atBranchPoint)
                ) {
                    V3PendingBranchBanner(
                        count = active?.pendingParentIds?.size ?: 0,
                        nodeLabel = if (active?.pendingParentIds?.isNotEmpty() == true) null else currentNodeLabel,
                        onCancel = if (active?.pendingParentIds?.isNotEmpty() == true) {
                            { viewModel.cancelPendingBranch() }
                        } else null,
                        onOpenGraph = { showBranchGraph = true }
                    )
                }
                V3Composer(
                    input = input,
                    onInputChange = { input = it },
                    images = draftImages,
                    onRemoveImage = { path -> draftImages = draftImages - path },
                    onPreviewImage = { previewImage = it },
                    onAddImage = { showAttachSheet = true },
                    contexts = draftContexts,
                    onRemoveContext = { ref -> draftContexts = draftContexts.filterNot { it.id == ref.id } },
                    onAddContext = { showContextSheet = true },
                    branchMode = active?.complexBranching == true || active == null && branchModeOn,
                    pendingBranchCount = active?.pendingParentIds?.size ?: 0,
                    onOpenGraph = {
                        if (active?.complexBranching == true) showBranchGraph = true else showPresetLibrary = true
                    },
                    webSearch = settings.webSearchByDefault,
                    onToggleSearch = viewModel::setWebSearch,
                    canViewAnswer = lastAnswerIndex >= 0,
                    onViewAnswer = { jumpToMessage(lastAnswerIndex) },
                    canJump = canJump,
                    onOpenJump = { showJumpSheet = true },
                    canJumpBottom = canScrollBackward,
                    onJumpBottom = {
                        stickToBottom = true
                        userDragging = false
                        scope.launch { pinToBottom() }
                    },
                    generating = streaming != null,
                    stats = stats,
                    contextTokens = contextTokens,
                    contextWindow = contextWindow,
                    onSend = {
                        val text = input.trim()
                        if ((text.isNotEmpty() || draftImages.isNotEmpty()) && streaming == null) {
                            viewModel.send(text, draftImages, draftContexts)
                            input = ""
                            draftImages = emptyList()
                            draftContexts = emptyList()
                            keyboard?.hide()
                            stickToBottom = true
                            userDragging = false
                        }
                    },
                    onStop = viewModel::stopGenerating
                )
            }
        }
    }

    if (showBranchGraph) {
        val conv = active
        if (conv != null && conv.complexBranching) {
            val placeholder = if (conv.pendingParentIds.isNotEmpty() || conv.nodes.isEmpty()) {
                val parents = conv.nodes.filter { it.id in conv.pendingParentIds }
                val parentXs = parents.mapNotNull { it.x }
                val parentYs = parents.mapNotNull { it.y }
                BranchNode(
                    id = V3_PENDING_NODE_ID,
                    parentIds = conv.pendingParentIds,
                    question = "正在编辑：等待你的提问",
                    x = if (parentXs.isEmpty()) 0f else parentXs.average().toFloat(),
                    y = if (parentYs.isEmpty()) 0f else parentYs.maxOrNull()!! + 126f,
                    createdAt = Long.MAX_VALUE
                )
            } else null
            BranchGraphSheet(
                nodes = if (placeholder != null) conv.nodes + placeholder else conv.nodes,
                currentNodeId = placeholder?.id ?: conv.currentNodeId,
                pendingParentIds = conv.pendingParentIds,
                onDismiss = { showBranchGraph = false },
                onCreateBranch = { ids ->
                    viewModel.createBranchFromNodes(ids.filter { it != V3_PENDING_NODE_ID })
                },
                onDeleteNode = { id -> if (id != V3_PENDING_NODE_ID) deleteNodeId = id },
                onMoveNode = { id, x, y ->
                    if (id != V3_PENDING_NODE_ID) viewModel.moveBranchNodes(mapOf(id to (x to y)))
                },
                onJumpToNode = { id ->
                    if (id != V3_PENDING_NODE_ID) {
                        viewModel.jumpToBranchNode(id)
                        showBranchGraph = false
                        stickToBottom = true
                    }
                },
                onTidy = viewModel::tidyBranchLayout
            )
        }
    }

    deleteNodeId?.let { id ->
        val downstream = viewModel.branchDownstreamIds(id)
        SmathConfirmDialog(
            title = if (downstream.size > 1) "删除节点及下游？" else "删除节点？",
            message = if (downstream.size > 1) {
                "这个节点还有 ${downstream.size - 1} 个下游节点，删除后会一起移除，无法恢复。"
            } else "删除后这一轮问答会从对话中移除，无法恢复。",
            confirmLabel = "删除",
            destructive = true,
            onDismiss = { deleteNodeId = null },
            onConfirm = {
                viewModel.deleteBranchNode(id)
                deleteNodeId = null
            }
        )
    }

    if (showJumpSheet) {
        V3ConversationJumpSheet(
            messages = chatMessages,
            streaming = streaming,
            onDismiss = { showJumpSheet = false },
            onJump = { index ->
                showJumpSheet = false
                jumpToMessage(index)
            }
        )
    }

    editTarget?.let { targetId ->
        SmathTextFieldDialog(
            title = "修改提问",
            subtitle = "保存后会从这条消息重新生成回答，后面的内容将被覆盖",
            label = "消息内容",
            initial = editDraft,
            confirmLabel = "保存并重新生成",
            singleLine = false,
            minLines = 3,
            onDismiss = { editTarget = null },
            onConfirm = { text ->
                editTarget = null
                stickToBottom = true
                viewModel.editUserMessage(targetId, text)
            }
        )
    }

    if (showModelSheet) {
        ModelPickerSheet(
            settings = settings,
            onDismiss = { showModelSheet = false },
            onSelect = { providerId, model ->
                viewModel.setActiveProvider(providerId)
                viewModel.setActiveModel(model)
            },
            onThinkingLevel = viewModel::setThinkingLevel,
            onManage = onOpenSettings
        )
    }

    if (showPresetLibrary) {
        V3PresetLibrarySheet(
            presets = settings.presets,
            selectedPresetId = displayPresetId,
            selectionEnabled = active == null,
            branchMode = active?.complexBranching ?: branchModeOn,
            branchModeEnabled = active == null,
            onToggleBranchMode = viewModel::setBranchMode,
            onSelect = {
                viewModel.selectPreset(it)
                showPresetLibrary = false
            },
            onConfigure = ::openPresetConfiguration,
            onAdd = ::openNewPreset,
            onDismiss = { showPresetLibrary = false }
        )
    }

    presetSheetTarget?.let { target ->
        PresetConfigSheet(
            preset = target,
            locked = !presetSheetIsNew && active != null,
            isNew = presetSheetIsNew,
            onDismiss = {
                presetSheetTarget = null
                presetSheetIsNew = false
            },
            onSave = {
                if (presetSheetIsNew) viewModel.addPreset(it) else viewModel.updatePreset(it)
            },
            onReset = { if (!presetSheetIsNew) viewModel.resetPresetToDefault(target.id) },
            onDelete = if (!presetSheetIsNew && !target.builtIn) {
                { viewModel.deletePreset(target.id) }
            } else null,
            drawingEnabled = settings.drawingAgentEnabled,
            calcEnabled = settings.calculatorAgentEnabled || settings.linearAlgebraAgentEnabled,
            leanEnabled = settings.leanAgentEnabled
        )
    }

    if (showContextSheet) {
        ContextPickerSheet(
            active = active,
            conversations = data.conversations,
            selected = draftContexts,
            onDismiss = { showContextSheet = false },
            onToggle = { ref ->
                draftContexts = if (draftContexts.any { it.id == ref.id }) {
                    draftContexts.filterNot { it.id == ref.id }
                } else draftContexts + ref
            }
        )
    }

    if (showAttachSheet) {
        V3AttachmentSheet(
            onDismiss = { showAttachSheet = false },
            onCamera = {
                showAttachSheet = false
                launchCamera()
            },
            onGallery = {
                showAttachSheet = false
                launchPicker()
            }
        )
    }

    previewImage?.let { path -> V3ImagePreviewDialog(path = path, onDismiss = { previewImage = null }) }
    if (exporting) V3ExportProgressDialog()
}
