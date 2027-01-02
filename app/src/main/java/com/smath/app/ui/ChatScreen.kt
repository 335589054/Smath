package com.smath.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smath.app.data.AgentPreset
import com.smath.app.data.AppSettings
import com.smath.app.data.AttachedFile
import com.smath.app.data.BranchNode
import com.smath.app.data.ContextReference
import com.smath.app.data.Conversation
import com.smath.app.data.TurnStatistics
import com.smath.app.data.contextWindowFor
import com.smath.app.data.providerKindColor
import com.smath.app.util.FileAttachmentUtils
import com.smath.app.util.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val V3_PENDING_NODE_ID = "pending-edit-node"

private data class PaintEditTarget(
    val paintKey: String,
    val source: String
)

/**
 * Smath 4.0 主对话工作台。
 *
 * - 聊天滚动区收敛为单常驻 WebView（ChatScrollPane.kt + assets/chat/）；
 * - 订阅细粒度 StateFlow（settings / activeConversation / activeVisibleMessages / streaming），
 *   输入草稿状态完全下沉至 [V4ComposerDock]，打字与流式不再引发全屏重组。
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
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val activeId by viewModel.activeId.collectAsStateWithLifecycle()
    val active by viewModel.activeConversation.collectAsStateWithLifecycle()
    val chatMessages by viewModel.activeVisibleMessages.collectAsStateWithLifecycle()
    val streamingAll by viewModel.streaming.collectAsStateWithLifecycle()
    val selectedPresetId by viewModel.selectedPresetId.collectAsStateWithLifecycle()
    val branchModeOn by viewModel.branchMode.collectAsStateWithLifecycle()
    val compressing by viewModel.compressing.collectAsStateWithLifecycle()

    val streaming = streamingAll?.takeIf { it.conversationId == active?.id }
    val loadingConversation = activeId != null && active == null

    var draftImages by remember(activeId) { mutableStateOf(emptyList<String>()) }
    var draftFiles by remember(activeId) { mutableStateOf(emptyList<AttachedFile>()) }
    var draftContexts by remember(activeId) { mutableStateOf(emptyList<ContextReference>()) }

    var showModelSheet by remember { mutableStateOf(false) }
    var showPresetLibrary by remember { mutableStateOf(false) }
    var presetSheetTarget by remember { mutableStateOf<AgentPreset?>(null) }
    var presetSheetIsNew by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showContextSheet by remember { mutableStateOf(false) }
    var previewImage by remember { mutableStateOf<String?>(null) }
    var previewFile by remember { mutableStateOf<AttachedFile?>(null) }
    var pickingFiles by remember { mutableStateOf(false) }
    var showJumpSheet by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<String?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var paintEditTarget by remember { mutableStateOf<PaintEditTarget?>(null) }
    var showBranchGraph by remember { mutableStateOf(false) }
    var deleteNodeId by remember { mutableStateOf<String?>(null) }
    var showSummaryDialog by remember { mutableStateOf(false) }

    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraStartedAt by rememberSaveable { mutableLongStateOf(0L) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollController = rememberChatScrollController()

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
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            pickingFiles = true
            try {
                val outcomes = withContext(Dispatchers.IO) {
                    uris.map { uri -> FileAttachmentUtils.readPickedUri(context, uri) }
                }
                val newImages = mutableListOf<String>()
                val newFiles = mutableListOf<AttachedFile>()
                val notices = mutableListOf<String>()
                val warnings = mutableListOf<String>()
                var remainingDocs = (FileAttachmentUtils.MAX_FILES_PER_MESSAGE - draftFiles.size).coerceAtLeast(0)
                outcomes.forEach { outcome ->
                    when (outcome) {
                        is FileAttachmentUtils.PickOutcome.Image -> newImages += outcome.path
                        is FileAttachmentUtils.PickOutcome.PdfImages -> {
                            newImages += outcome.paths
                            notices += if (outcome.truncated) {
                                "PDF「${outcome.name}」共 ${outcome.totalPages} 页，已拆解前 ${outcome.paths.size} 页为图片"
                            } else {
                                "已将 PDF「${outcome.name}」拆解为 ${outcome.paths.size} 页图片"
                            }
                        }
                        is FileAttachmentUtils.PickOutcome.Document -> {
                            val docFile = outcome.file
                            if (docFile != null) {
                                if (remainingDocs > 0) {
                                    newFiles += docFile
                                    remainingDocs--
                                    if (outcome.imagePaths.isNotEmpty()) {
                                        newImages += outcome.imagePaths
                                        val baseNotice = if (outcome.imagesTruncated) {
                                            "「${outcome.name}」共含 ${outcome.totalImages} 张内嵌图片，已提取前 ${outcome.imagePaths.size} 张"
                                        } else {
                                            "已从「${outcome.name}」提取 ${outcome.imagePaths.size} 张内嵌图片"
                                        }
                                        val skipSuffix = if (outcome.skippedImages > 0) {
                                            "（另有 ${outcome.skippedImages} 张暂不支持的格式已跳过）"
                                        } else {
                                            ""
                                        }
                                        notices += baseNotice + skipSuffix
                                    } else if (outcome.skippedImages > 0) {
                                        notices += "「${outcome.name}」含 ${outcome.skippedImages} 张暂不支持的矢量图片，已提取正文文本"
                                    }
                                } else {
                                    outcome.imagePaths.forEach { path -> runCatching { File(path).delete() } }
                                    warnings += "单条消息最多附加 ${FileAttachmentUtils.MAX_FILES_PER_MESSAGE} 个文件"
                                }
                            } else if (outcome.imagePaths.isNotEmpty()) {
                                newImages += outcome.imagePaths
                                val baseNotice = if (outcome.imagesTruncated) {
                                    "「${outcome.name}」共含 ${outcome.totalImages} 张内嵌图片，已提取前 ${outcome.imagePaths.size} 张"
                                } else {
                                    "已从「${outcome.name}」提取 ${outcome.imagePaths.size} 张内嵌图片"
                                }
                                val skipSuffix = if (outcome.skippedImages > 0) {
                                    "（另有 ${outcome.skippedImages} 张暂不支持的格式已跳过）"
                                } else {
                                    ""
                                }
                                notices += baseNotice + skipSuffix
                            }
                        }
                        is FileAttachmentUtils.PickOutcome.Unsupported -> {
                            warnings += "${outcome.name}：${outcome.reason}"
                        }
                    }
                }
                if (newImages.isNotEmpty()) draftImages = draftImages + newImages
                if (newFiles.isNotEmpty()) draftFiles = draftFiles + newFiles
                val feedback = (warnings.distinct() + notices).take(2)
                if (feedback.isNotEmpty()) {
                    Toast.makeText(context, feedback.joinToString("\n"), Toast.LENGTH_LONG).show()
                }
            } finally {
                pickingFiles = false
            }
        }
    }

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
    val launchFilePicker: () -> Unit = {
        try {
            pickFiles.launch(arrayOf("*/*"))
        } catch (t: Throwable) {
            Toast.makeText(context, "无法打开文件选择器：${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    val displayPresetId = active?.presetId?.takeIf { it.isNotBlank() } ?: selectedPresetId
    val activePreset = remember(settings.presets, displayPresetId) {
        settings.presets.firstOrNull { it.id == displayPresetId } ?: settings.presets.firstOrNull()
    }
    val activeProvider = remember(settings.providers, settings.activeProviderId) {
        settings.providers.firstOrNull { it.id == settings.activeProviderId }
    }
    val isBranchMode = active?.complexBranching == true || (activeId == null && branchModeOn)
    val compressedUpToMessageId = active?.takeIf {
        !it.complexBranching && it.compressedSummary.isNotBlank()
    }?.compressedUpToMessageId
    val liveStreaming = streaming?.takeIf { live -> chatMessages.none { it.id == live.messageId } }
    val lastAssistantIndex = remember(chatMessages) { chatMessages.indexOfLast { it.isAssistant } }
    val lastAnswerIndex = when {
        liveStreaming != null -> chatMessages.size
        lastAssistantIndex >= 0 -> lastAssistantIndex
        else -> -1
    }
    val canJump = chatMessages.isNotEmpty()
    val currentNodeLabel = remember(active?.nodes, active?.currentNodeId) {
        active?.nodes?.firstOrNull { it.id == active?.currentNodeId }?.snippet?.take(18)
    }
    val atBranchPoint = active?.complexBranching == true && active?.pendingParentIds?.isEmpty() == true &&
        active?.currentNodeId != null && active?.nodes?.lastOrNull()?.id != active?.currentNodeId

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        V3ChatTopBar(
            title = active?.title ?: "新对话",
            presetName = active?.presetName?.ifBlank { null } ?: activePreset?.name.orEmpty(),
            providerName = activeProvider?.name.orEmpty(),
            modelName = settings.activeModel,
            providerColor = providerKindColor(activeProvider?.kind ?: "custom"),
            onMenu = onMenu,
            onNewChat = {
                viewModel.newChat()
                scrollController.requestStick()
            },
            onPickModel = { showModelSheet = true },
            onOpenPresets = { showPresetLibrary = true },
            showCompress = !isBranchMode,
            compressing = compressing,
            canCompress = !isBranchMode && active != null && chatMessages.size >= 2 && streaming == null && !compressing,
            onCompress = viewModel::compressActiveConversation
        )

        ChatScrollPane(
            activeId = active?.id,
            messages = chatMessages,
            streaming = streaming,
            dark = dark,
            drawingCanvasSize = settings.drawingCanvasSize,
            fontScale = settings.chatFontScale,
            autoFollowStreaming = settings.autoFollowStreaming,
            showSearchCitations = settings.displaySearchCitations,
            compressedUpToMessageId = compressedUpToMessageId,
            loadingConversation = loadingConversation,
            onViewCompressedSummary = { showSummaryDialog = true },
            controller = scrollController,
            onEditMessage = { message ->
                editTarget = message.id
                editDraft = message.content
            },
            onImageClick = { previewImage = it },
            onFileClick = { previewFile = it },
            onEditPaint = { paintKey, source ->
                paintEditTarget = PaintEditTarget(paintKey, source)
            },
            onRetry = {
                scrollController.requestStick()
                viewModel.retryLast()
            },
            onRegenerate = {
                scrollController.requestStick()
                viewModel.regenerateLast()
            },
            welcome = if (!loadingConversation && chatMessages.isEmpty() && liveStreaming == null) {
                {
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
            } else null,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        V4ComposerDock(
            activeId = activeId,
            active = active,
            streaming = streaming,
            settings = settings,
            activeProviderKindContextWindow = contextWindowFor(settings.activeModel, activeProvider),
            branchModeOn = branchModeOn,
            atBranchPoint = atBranchPoint,
            currentNodeLabel = currentNodeLabel,
            draftImages = draftImages,
            onRemoveImage = { path -> draftImages = draftImages - path },
            onPreviewImage = { previewImage = it },
            draftFiles = draftFiles,
            onRemoveFile = { file -> draftFiles = draftFiles.filterNot { it.id == file.id } },
            onPreviewFile = { previewFile = it },
            pickingFiles = pickingFiles,
            draftContexts = draftContexts,
            onRemoveContext = { ref -> draftContexts = draftContexts.filterNot { it.id == ref.id } },
            onAddImage = { showAttachSheet = true },
            onAddContext = { showContextSheet = true },
            onOpenGraph = {
                if (active?.complexBranching == true) showBranchGraph = true else showPresetLibrary = true
            },
            onCancelPendingBranch = viewModel::cancelPendingBranch,
            onToggleSearch = viewModel::setWebSearch,
            canViewAnswer = lastAnswerIndex >= 0,
            onViewAnswer = { scrollController.jumpToMessage(lastAnswerIndex) },
            canJump = canJump,
            onOpenJump = { showJumpSheet = true },
            scrollController = scrollController,
            onSendText = { text ->
                viewModel.send(text, draftImages, draftContexts, draftFiles)
                draftImages = emptyList()
                draftFiles = emptyList()
                draftContexts = emptyList()
                scrollController.requestStick()
            },
            onStop = viewModel::stopGenerating
        )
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
                        scrollController.requestStick()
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
                scrollController.jumpToMessage(index)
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
                scrollController.requestStick()
                viewModel.editUserMessage(targetId, text)
            }
        )
    }

    paintEditTarget?.let { target ->
        PaintEditorDialog(
            initial = target.source,
            onDismiss = { paintEditTarget = null },
            onApply = { updatedSource ->
                val docJson = ChatViewportSerializer.buildPaintDocumentJson(
                    source = updatedSource,
                    drawingCanvasSize = settings.drawingCanvasSize,
                    complete = true
                )
                scrollController.updatePaintBlock(target.paintKey, updatedSource, docJson)
                paintEditTarget = null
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
            selectionEnabled = activeId == null,
            branchMode = active?.complexBranching ?: branchModeOn,
            branchModeEnabled = activeId == null,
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
            locked = !presetSheetIsNew && activeId != null,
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
            loadOtherConversations = { viewModel.loadRecentConversationsForContext(24) },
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
            },
            onFile = {
                showAttachSheet = false
                launchFilePicker()
            }
        )
    }

    previewImage?.let { path -> V3ImagePreviewDialog(path = path, onDismiss = { previewImage = null }) }
    previewFile?.let { file -> V3FilePreviewDialog(file = file, onDismiss = { previewFile = null }) }
    if (showSummaryDialog && active?.compressedSummary?.isNotBlank() == true) {
        V3CompressedSummaryDialog(
            summary = active?.compressedSummary.orEmpty(),
            onDismiss = { showSummaryDialog = false }
        )
    }
}

/**
 * 独立底部输入坞：持有输入文字 `input` 与读取 `scrollController.canScrollForward`，
 * 把高频打字和滚动按钮显隐的重组严格隔离在输入框内部，不波及 ChatScreen 与 ChatScrollPane。
 */
@Composable
private fun V4ComposerDock(
    activeId: String?,
    active: Conversation?,
    streaming: StreamingMessage?,
    settings: AppSettings,
    activeProviderKindContextWindow: Long,
    branchModeOn: Boolean,
    atBranchPoint: Boolean,
    currentNodeLabel: String?,
    draftImages: List<String>,
    onRemoveImage: (String) -> Unit,
    onPreviewImage: (String) -> Unit,
    draftFiles: List<AttachedFile>,
    onRemoveFile: (AttachedFile) -> Unit,
    onPreviewFile: (AttachedFile) -> Unit,
    pickingFiles: Boolean,
    draftContexts: List<ContextReference>,
    onRemoveContext: (ContextReference) -> Unit,
    onAddImage: () -> Unit,
    onAddContext: () -> Unit,
    onOpenGraph: () -> Unit,
    onCancelPendingBranch: () -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    canViewAnswer: Boolean,
    onViewAnswer: () -> Unit,
    canJump: Boolean,
    onOpenJump: () -> Unit,
    scrollController: ChatScrollController,
    onSendText: (String) -> Unit,
    onStop: () -> Unit
) {
    var input by remember(activeId) { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    val stats = streaming?.stats ?: active?.lastTurnStats ?: TurnStatistics()
    val livePrompt = streaming?.liveUsage?.promptTokens ?: 0L
    val contextTokens = if (streaming != null && livePrompt > 0L) livePrompt else active?.lastPromptTokens ?: 0L

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 880.dp).fillMaxWidth()) {
            if (active != null && active.complexBranching &&
                (active.pendingParentIds.isNotEmpty() || atBranchPoint)
            ) {
                V3PendingBranchBanner(
                    count = active.pendingParentIds.size,
                    nodeLabel = if (active.pendingParentIds.isNotEmpty()) null else currentNodeLabel,
                    onCancel = if (active.pendingParentIds.isNotEmpty()) onCancelPendingBranch else null,
                    onOpenGraph = onOpenGraph
                )
            }
            V3Composer(
                input = input,
                onInputChange = { input = it },
                images = draftImages,
                onRemoveImage = onRemoveImage,
                onPreviewImage = onPreviewImage,
                onAddImage = onAddImage,
                files = draftFiles,
                onRemoveFile = onRemoveFile,
                onPreviewFile = onPreviewFile,
                pickingFiles = pickingFiles,
                contexts = draftContexts,
                onRemoveContext = onRemoveContext,
                onAddContext = onAddContext,
                branchMode = active?.complexBranching == true || (activeId == null && branchModeOn),
                pendingBranchCount = active?.pendingParentIds?.size ?: 0,
                onOpenGraph = onOpenGraph,
                webSearch = settings.webSearchByDefault,
                onToggleSearch = onToggleSearch,
                canViewAnswer = canViewAnswer,
                onViewAnswer = onViewAnswer,
                canJump = canJump,
                onOpenJump = onOpenJump,
                canJumpBottom = scrollController.canScrollForward,
                onJumpBottom = {
                    scrollController.requestStick()
                    scrollController.pinToBottom(scope)
                },
                generating = streaming != null,
                stats = stats,
                contextTokens = contextTokens,
                contextWindow = activeProviderKindContextWindow,
                onSend = {
                    val text = input.trim()
                    if ((text.isNotEmpty() || draftImages.isNotEmpty() || draftFiles.isNotEmpty()) && streaming == null) {
                        onSendText(text)
                        input = ""
                        keyboard?.hide()
                    }
                },
                onStop = onStop
            )
        }
    }
}
