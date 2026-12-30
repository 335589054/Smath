package com.smath.app.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.smath.app.SmathAppContext
import com.smath.app.agent.LeanClient
import com.smath.app.agent.SandboxFiles
import com.smath.app.api.ApiCallException
import com.smath.app.api.ApiErrorCatalog
import com.smath.app.api.ChatApi
import com.smath.app.api.buildSearchContext
import com.smath.app.data.AgentPreset
import com.smath.app.data.AppData
import com.smath.app.data.AppSettings
import com.smath.app.data.AppStore
import com.smath.app.data.AttachedFile
import com.smath.app.data.BASE_AGENT_PROMPT
import com.smath.app.data.BranchNode
import com.smath.app.data.ChatMessage
import com.smath.app.data.ContextReference
import com.smath.app.data.Conversation
import com.smath.app.data.ConversationFolder
import com.smath.app.data.ConversationMeta
import com.smath.app.data.ListMode
import com.smath.app.data.LiveUsage
import com.smath.app.data.ProviderConfig
import com.smath.app.data.Stage
import com.smath.app.data.ThinkingLevel
import com.smath.app.data.TokenUsage
import com.smath.app.data.TurnStatistics
import com.smath.app.data.buildSystemPrompt
import com.smath.app.data.contextWindowFor
import com.smath.app.data.defaultSettings
import com.smath.app.data.migrateSystemPromptToNative
import com.smath.app.data.toMeta
import com.smath.app.service.GenerationService
import com.smath.app.util.TimeUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

/** 一次工具调用在界面上的展示信息（参考 DeepSeek Harness 的工具调用条目）。 */
data class ToolEvent(
    val kind: String,
    val label: String,
    val detail: String,
    val ok: Boolean,
    val callId: String = "",
    val arguments: String = "",
    val result: String = "",
    val elapsedMs: Long = 0,
    val running: Boolean = false
)

data class StreamingMessage(
    val conversationId: String,
    val messageId: String,
    val content: String = "",
    val reasoning: String = "",
    val phase: String = "正在思考",
    val startedAt: Long = SystemClock.elapsedRealtime(),
    val searchNotice: String? = null,
    /** 本轮已经真实执行过的工具调用，按执行顺序排列。 */
    val toolEvents: List<ToolEvent> = emptyList(),
    val stats: TurnStatistics = TurnStatistics(),
    val liveUsage: LiveUsage = LiveUsage()
)

data class OrganizeUiState(
    val running: Boolean = false,
    val error: String? = null,
    val result: String? = null
)

/** SmathApp 根节点唯一需要订阅的轻量配置，避免全局数据变更触发根组件重组。 */
data class AppThemeState(
    val darkMode: String = "system",
    val screenshotEnabled: Boolean = false
)

/** 侧边栏抽屉专用状态切片：只含轻量索引与文件夹，不随流式或 token 统计刷新。 */
data class DrawerUiState(
    val listMode: ListMode = ListMode.FOLDERS,
    val folders: List<ConversationFolder> = emptyList(),
    val conversations: List<ConversationMeta> = emptyList()
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AppStore(application)
    private val api = ChatApi()

    private val _settings = MutableStateFlow(defaultSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _folders = MutableStateFlow<List<ConversationFolder>>(emptyList())
    private val _usage = MutableStateFlow<List<TokenUsage>>(emptyList())
    val usage: StateFlow<List<TokenUsage>> = _usage.asStateFlow()

    private val _conversationIndex = MutableStateFlow<List<ConversationMeta>>(emptyList())
    val conversationIndex: StateFlow<List<ConversationMeta>> = _conversationIndex.asStateFlow()

    /** 已打开/近期访问的会话正文缓存（LRU 上限，避免几十个长会话常驻内存）。 */
    private val _loadedConversations = MutableStateFlow<Map<String, Conversation>>(emptyMap())
    private val loadedOrder = ArrayDeque<String>()

    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private val _storageReady = MutableStateFlow(false)
    val storageReady: StateFlow<Boolean> = _storageReady.asStateFlow()

    private val _selectedPresetId = MutableStateFlow(
        defaultSettings().presets.firstOrNull()?.id.orEmpty()
    )
    val selectedPresetId: StateFlow<String> = _selectedPresetId.asStateFlow()

    val themeState: StateFlow<AppThemeState> = _settings
        .map { AppThemeState(it.darkMode, it.screenshotEnabled) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppThemeState())

    val drawerState: StateFlow<DrawerUiState> =
        combine(_settings.map { it.listMode }.distinctUntilChanged(), _folders, _conversationIndex) {
            mode, folders, index ->
            DrawerUiState(listMode = mode, folders = folders, conversations = index)
        }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DrawerUiState())

    val activeConversation: StateFlow<Conversation?> =
        combine(_loadedConversations, _activeId) { loaded, id -> id?.let(loaded::get) }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 预计算好的当前可见消息列表：组合阶段无需重复过滤或重跑分支 BFS，引用稳定可跳过重组。 */
    val activeVisibleMessages: StateFlow<List<ChatMessage>> = activeConversation
        .map { visibleMessages(it) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 兼容 SettingsScreen 的轻量数据视图（conversations 仅作为数量/空判定的索引壳；
     * 全量 ZIP 导出请调用 [exportAllData] 在 IO 线程加载全部完整会话）。
     */
    val data: StateFlow<AppData> =
        combine(_settings, _folders, _usage, _conversationIndex) { settings, folders, usage, index ->
            AppData(
                settings = settings,
                conversations = index.map { meta ->
                    Conversation(
                        id = meta.id,
                        title = meta.title,
                        titleGenerated = meta.titleGenerated,
                        createdAt = meta.createdAt,
                        updatedAt = meta.updatedAt,
                        presetId = meta.presetId,
                        presetName = meta.presetName,
                        stageLabel = meta.stageLabel,
                        styles = meta.styles,
                        folderId = meta.folderId,
                        pinned = meta.pinned,
                        complexBranching = meta.complexBranching
                    )
                },
                folders = folders,
                usage = usage
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppData())

    private val _streaming = MutableStateFlow<StreamingMessage?>(null)
    val streaming: StateFlow<StreamingMessage?> = _streaming.asStateFlow()

    /** 本轮请求的 (输入, 输出, 命中缓存) token；使用 data class 值相等，避免 LongArray 引用不等引发无效广播。 */
    private val _liveUsage = MutableStateFlow<LiveUsage?>(null)
    val liveUsage: StateFlow<LiveUsage?> = _liveUsage.asStateFlow()

    private val _organize = MutableStateFlow(OrganizeUiState())
    val organize: StateFlow<OrganizeUiState> = _organize.asStateFlow()

    /** 新会话是否开启「复杂分支对话」，只影响接下来创建的会话。 */
    private val _branchMode = MutableStateFlow(false)
    val branchMode: StateFlow<Boolean> = _branchMode.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val _compressing = MutableStateFlow(false)
    val compressing: StateFlow<Boolean> = _compressing.asStateFlow()

    private val persistLock = Any()
    private var dirtySettings = false
    private var dirtyIndex = false
    private val dirtyConversations = LinkedHashSet<String>()
    private val deletedConversations = LinkedHashSet<String>()
    private val pendingUnloadedPatches = LinkedHashMap<String, MutableList<(Conversation) -> Conversation>>()
    private val saveRequests = Channel<Unit>(Channel.CONFLATED)

    private var generationJob: Job? = null
    private var generationToken = 0
    private var organizeJob: Job? = null
    private var openJob: Job? = null

    /** 拓扑图节点间距（dp）：x 为同层相邻节点间距，y 为层间距。 */
    private val NODE_X_GAP = 158f
    private val NODE_Y_GAP = 126

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val shell = store.loadShell()
            _settings.value = shell.settings
            _folders.value = shell.folders
            _usage.value = shell.usage
            _conversationIndex.value = shell.index
            _selectedPresetId.value = shell.settings.presets
                .firstOrNull { it.id == shell.settings.lastPresetId }?.id
                ?: shell.settings.presets.firstOrNull()?.id.orEmpty()
            _storageReady.value = true
        }
        viewModelScope.launch(Dispatchers.IO) {
            for (ignored in saveRequests) {
                flushDirtyToDisk()
            }
        }
    }

    val isGenerating: Boolean get() = generationJob?.isActive == true

    private fun flushDirtyToDisk() {
        var needSettings: Boolean
        var needIndex: Boolean
        var toSaveIds: List<String>
        var toDeleteIds: List<String>
        var patches: Map<String, List<(Conversation) -> Conversation>>
        synchronized(persistLock) {
            needSettings = dirtySettings
            needIndex = dirtyIndex
            toSaveIds = dirtyConversations.toList()
            toDeleteIds = deletedConversations.toList()
            patches = pendingUnloadedPatches.mapValues { it.value.toList() }
            dirtySettings = false
            dirtyIndex = false
            dirtyConversations.clear()
            deletedConversations.clear()
            pendingUnloadedPatches.clear()
        }
        if (needSettings) {
            store.saveSettings(_settings.value, _folders.value, _usage.value)
        }
        for (id in toDeleteIds) {
            store.deleteConversation(id)
        }
        val loaded = _loadedConversations.value
        for (id in toSaveIds) {
            if (id in toDeleteIds) continue
            val conv = loaded[id] ?: continue
            store.saveConversation(conv)
        }
        for ((id, ops) in patches) {
            if (id in toDeleteIds || id in toSaveIds) continue
            val onDisk = store.loadConversation(id) ?: continue
            var updated = onDisk
            for (op in ops) updated = op(updated)
            store.saveConversation(updated)
        }
        if (needIndex) {
            store.saveIndex(_conversationIndex.value)
        }
    }

    private fun markSettingsDirty() {
        synchronized(persistLock) { dirtySettings = true }
        saveRequests.trySend(Unit)
    }

    private fun markIndexDirty() {
        synchronized(persistLock) { dirtyIndex = true }
        saveRequests.trySend(Unit)
    }

    private fun markConversationDirty(id: String) {
        synchronized(persistLock) {
            deletedConversations.remove(id)
            dirtyConversations.add(id)
            dirtyIndex = true
        }
        saveRequests.trySend(Unit)
    }

    private fun markConversationDeleted(id: String) {
        synchronized(persistLock) {
            dirtyConversations.remove(id)
            pendingUnloadedPatches.remove(id)
            deletedConversations.add(id)
            dirtyIndex = true
        }
        saveRequests.trySend(Unit)
    }

    private fun queueUnloadedPatch(id: String, transform: (Conversation) -> Conversation) {
        synchronized(persistLock) {
            if (id in deletedConversations) return
            pendingUnloadedPatches.getOrPut(id) { mutableListOf() }.add(transform)
            dirtyIndex = true
        }
        saveRequests.trySend(Unit)
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        _settings.update(transform)
        markSettingsDirty()
    }

    private fun cacheLoadedConversation(conv: Conversation) {
        _loadedConversations.update { current ->
            val next = LinkedHashMap(current)
            next[conv.id] = conv
            synchronized(loadedOrder) {
                loadedOrder.remove(conv.id)
                loadedOrder.addLast(conv.id)
                while (loadedOrder.size > MAX_CACHED_CONVERSATIONS) {
                    val candidate = loadedOrder.firstOrNull { id ->
                        id != _activeId.value &&
                            id != conv.id &&
                            synchronized(persistLock) { id !in dirtyConversations }
                    } ?: break
                    loadedOrder.remove(candidate)
                    next.remove(candidate)
                }
            }
            next
        }
    }

    private fun upsertMeta(meta: ConversationMeta, moveToFront: Boolean = false) {
        _conversationIndex.update { list ->
            val exists = list.any { it.id == meta.id }
            when {
                !exists && moveToFront -> listOf(meta) + list
                !exists -> list + meta
                else -> list.map { if (it.id == meta.id) meta else it }
            }
        }
    }

    private fun updateConversation(id: String, transform: (Conversation) -> Conversation) {
        val current = _loadedConversations.value[id]
        if (current != null) {
            val updated = transform(current)
            if (updated == current) return
            cacheLoadedConversation(updated)
            upsertMeta(updated.toMeta())
            markConversationDirty(id)
        } else {
            // 针对未加载到内存的会话做元数据更新（如抽屉里重命名/置顶/移动文件夹）
            queueUnloadedPatch(id, transform)
        }
    }

    private fun updateConversationMetaOnly(
        id: String,
        metaTransform: (ConversationMeta) -> ConversationMeta,
        convTransform: (Conversation) -> Conversation
    ) {
        _conversationIndex.update { list ->
            list.map { if (it.id == id) metaTransform(it) else it }
        }
        val loaded = _loadedConversations.value[id]
        if (loaded != null) {
            val updated = convTransform(loaded)
            cacheLoadedConversation(updated)
            markConversationDirty(id)
        } else {
            queueUnloadedPatch(id, convTransform)
        }
    }

    /** 全量 ZIP 导出专用：在 IO 线程读取所有会话的完整记录。 */
    suspend fun exportAllData(): AppData = withContext(Dispatchers.IO) {
        flushDirtyToDisk()
        val orderedIds = _conversationIndex.value.map { it.id }
        val loaded = _loadedConversations.value
        val all = store.loadAllConversations(orderedIds).map { onDisk ->
            loaded[onDisk.id] ?: onDisk
        }
        AppData(
            settings = _settings.value,
            conversations = all,
            folders = _folders.value,
            usage = _usage.value
        )
    }

    /** @ 上下文引用面板按需读取近期其他会话的完整消息。 */
    suspend fun loadRecentConversationsForContext(limit: Int = 24): List<Conversation> =
        withContext(Dispatchers.IO) {
            val active = _activeId.value
            val loaded = _loadedConversations.value
            _conversationIndex.value
                .asSequence()
                .filter { it.id != active }
                .sortedByDescending { it.updatedAt }
                .take(limit)
                .mapNotNull { meta -> loaded[meta.id] ?: store.loadConversation(meta.id) }
                .toList()
        }

    fun currentPreset(): AgentPreset {
        val settings = _settings.value
        return settings.presets.firstOrNull { it.id == _selectedPresetId.value }
            ?: settings.presets.firstOrNull()
            ?: AgentPreset(id = "custom", name = "自定义预设")
    }

    fun newChat() {
        if (_activeId.value == null) {
            _events.tryEmit("已在新会话中")
            return
        }
        openJob?.cancel()
        if (generationJob?.isActive == true) generationJob?.cancel()
        _activeId.value = null
        val last = _settings.value.lastPresetId
        _selectedPresetId.value = _settings.value.presets
            .firstOrNull { it.id == last }?.id
            ?: _settings.value.presets.firstOrNull()?.id.orEmpty()
    }

    /** direction 为 -1 上移、1 下移；排序结果会直接保存并同步到首页预设列表。 */
    fun movePreset(presetId: String, direction: Int) {
        updateSettings { settings ->
            val list = settings.presets.toMutableList()
            val index = list.indexOfFirst { it.id == presetId }
            if (index < 0) return@updateSettings settings
            val target = (index + direction).coerceIn(0, list.lastIndex)
            if (target == index) return@updateSettings settings
            val item = list.removeAt(index)
            list.add(target, item)
            settings.copy(presets = list)
        }
    }

    fun openConversation(id: String) {
        if (_activeId.value == id && _loadedConversations.value.containsKey(id)) return
        openJob?.cancel()
        if (generationJob?.isActive == true) generationJob?.cancel()
        _activeId.value = id

        val cached = _loadedConversations.value[id]
        if (cached != null) {
            fixMissingBranchNode(cached)
            return
        }
        openJob = viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                store.loadConversation(id)
            } ?: return@launch
            if (_activeId.value != id) return@launch
            cacheLoadedConversation(loaded)
            fixMissingBranchNode(loaded)
        }
    }

    private fun fixMissingBranchNode(conv: Conversation) {
        if (conv.complexBranching && conv.currentNodeId == null && conv.nodes.isNotEmpty()) {
            updateConversation(conv.id) {
                it.copy(currentNodeId = it.nodes.maxByOrNull { node -> node.createdAt }?.id)
            }
        }
    }

    /** 检查更新 / 下载的源：official、gh-proxy.com、gh-proxy.org。 */
    fun setUpdateSource(source: String) {
        updateSettings { it.copy(updateSource = source) }
    }

    /** 发送图片前是否压缩（省 token）。 */
    fun setImageCompressionEnabled(enabled: Boolean) {
        updateSettings { it.copy(imageCompressionEnabled = enabled) }
    }

    fun clearTokenUsage() {
        _usage.value = emptyList()
        markSettingsDirty()
        _events.tryEmit("已清空用量统计")
    }

    /** 按「服务商 + 模型」累加 token 用量（只写 settings.json，不触发对话列表或抽屉重组）。 */
    private fun recordTokenUsage(
        provider: ProviderConfig,
        model: String,
        promptTokens: Long,
        completionTokens: Long,
        cachedTokens: Long
    ) {
        if (promptTokens <= 0 && completionTokens <= 0) return
        val now = System.currentTimeMillis()
        _usage.update { list ->
            val existing = list.firstOrNull { it.providerId == provider.id && it.model == model }
            val merged = if (existing == null) {
                TokenUsage(
                    providerId = provider.id,
                    providerName = provider.name,
                    model = model,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    cachedTokens = cachedTokens,
                    requests = 1,
                    lastAt = now
                )
            } else {
                existing.copy(
                    providerName = provider.name,
                    promptTokens = existing.promptTokens + promptTokens,
                    completionTokens = existing.completionTokens + completionTokens,
                    cachedTokens = existing.cachedTokens + cachedTokens,
                    requests = existing.requests + 1,
                    lastAt = now
                )
            }
            val rest = list.filterNot { it.providerId == provider.id && it.model == model }
            (rest + merged).sortedByDescending { it.totalTokens }
        }
        markSettingsDirty()
    }

    fun selectPreset(id: String) {
        if (_activeId.value != null) {
            _events.tryEmit("预设只在新对话开始时注入，请先新建对话")
            return
        }
        val preset = _settings.value.presets.firstOrNull { it.id == id } ?: return
        _selectedPresetId.value = id
        updateSettings { it.copy(lastPresetId = preset.id) }
    }

    fun updatePreset(preset: AgentPreset) {
        updateSettings { settings ->
            settings.copy(
                presets = settings.presets.map { if (it.id == preset.id) preset else it }
            )
        }
    }

    fun addPreset(preset: AgentPreset) {
        val created = preset.copy(
            id = "custom-${UUID.randomUUID()}",
            name = preset.name.trim().ifBlank { "自定义预设" },
            builtIn = false,
            icon = preset.icon.ifBlank { "custom" }
        )
        updateSettings { settings ->
            settings.copy(
                presets = settings.presets + created,
                lastPresetId = created.id
            )
        }
        if (_activeId.value == null) _selectedPresetId.value = created.id
    }

    /** 导入的预设一律作为新的自定义预设追加，并自动处理重名。 */
    fun importPresets(presets: List<AgentPreset>) {
        if (presets.isEmpty()) return
        val used = _settings.value.presets.map { it.name }.toMutableSet()
        val created = presets.map { preset ->
            val base = preset.name.trim().ifBlank { "自定义预设" }
            var candidate = base
            var index = 2
            while (candidate in used) {
                candidate = "$base ($index)"
                index++
            }
            used += candidate
            preset.copy(
                id = "custom-${UUID.randomUUID()}",
                name = candidate,
                builtIn = false,
                icon = preset.icon.ifBlank { "custom" }
            )
        }
        updateSettings { settings ->
            settings.copy(presets = settings.presets + created)
        }
        _events.tryEmit("已导入 ${created.size} 个预设")
    }

    fun deletePreset(presetId: String) {
        val target = _settings.value.presets.firstOrNull { it.id == presetId } ?: return
        if (target.builtIn) return
        val remaining = _settings.value.presets.filterNot { it.id == presetId }
        val fallbackId = remaining.firstOrNull()?.id.orEmpty()
        updateSettings { settings ->
            settings.copy(
                presets = remaining,
                lastPresetId = if (settings.lastPresetId == presetId) fallbackId else settings.lastPresetId
            )
        }
        if (_selectedPresetId.value == presetId) {
            _selectedPresetId.value = fallbackId
        }
    }

    fun resetPresetToDefault(presetId: String) {
        val original = com.smath.app.data.DEFAULT_PRESETS.firstOrNull { it.id == presetId } ?: return
        updatePreset(original)
    }

    fun send(
        text: String,
        imagePaths: List<String>,
        contextRefs: List<ContextReference> = emptyList(),
        attachedFiles: List<AttachedFile> = emptyList()
    ) {
        val clean = text.trim()
        if (clean.isEmpty() && imagePaths.isEmpty() && attachedFiles.isEmpty()) return
        if (generationJob?.isActive == true) {
            _events.tryEmit("正在回答中，请稍候或先停止生成")
            return
        }
        var conv = _activeId.value?.let { id -> _loadedConversations.value[id] }
        if (conv == null) {
            val preset = currentPreset()
            val curSettings = _settings.value
            val created = Conversation(
                id = UUID.randomUUID().toString(),
                title = makeTitle(clean, imagePaths.isNotEmpty(), attachedFiles),
                systemPrompt = buildSystemPrompt(
                    preset = preset,
                    globalPrompt = curSettings.globalPrompt,
                    drawingEnabled = curSettings.drawingAgentEnabled,
                    calculatorEnabled = curSettings.calculatorAgentEnabled,
                    linearAlgebraEnabled = curSettings.linearAlgebraAgentEnabled,
                    leanEnabled = curSettings.leanAgentEnabled,
                    fileEnabled = curSettings.fileAgentEnabled
                ),
                presetId = preset.id,
                presetName = preset.name,
                stageLabel = if (preset.stage == Stage.NONE) "" else preset.stage.label,
                styles = preset.effectiveStyles.map { it.label },
                messages = emptyList(),
                complexBranching = _branchMode.value
            )
            cacheLoadedConversation(created)
            upsertMeta(created.toMeta(), moveToFront = true)
            markConversationDirty(created.id)
            updateSettings { it.copy(lastPresetId = preset.id) }
            _activeId.value = created.id
            _selectedPresetId.value = preset.id
            conv = created
        }
        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            content = clean,
            imagePaths = imagePaths,
            attachedFiles = attachedFiles,
            contextRefs = contextRefs
        )
        val firstUser = conv.messages.none { it.role == "user" }
        updateConversation(conv.id) { current ->
            current.copy(
                title = if (firstUser) makeTitle(clean, imagePaths.isNotEmpty(), attachedFiles) else current.title,
                messages = current.messages + userMessage,
                updatedAt = System.currentTimeMillis()
            )
        }
        startGeneration(conv.id)
    }

    private fun makeTitle(
        text: String,
        hasImages: Boolean,
        files: List<AttachedFile> = emptyList()
    ): String {
        val base = text.replace(WHITESPACE_REGEX_VM, " ").trim()
        return when {
            base.isNotEmpty() -> base.take(24)
            files.size == 1 -> "分析 ${files.first().name}".take(24)
            files.isNotEmpty() -> "分析 ${files.size} 个文件"
            hasImages -> "图片对话"
            else -> "新对话"
        }
    }

    private fun startGeneration(conversationId: String) {
        val conversation = _loadedConversations.value[conversationId] ?: return
        val settings = _settings.value
        val provider = settings.providers.firstOrNull { it.id == settings.activeProviderId }
        val model = settings.activeModel.ifBlank { provider?.displayModel.orEmpty() }
        generationToken += 1
        val token = generationToken
        val messageId = UUID.randomUUID().toString()
        val startedAt = SystemClock.elapsedRealtime()
        _liveUsage.value = null

        generationJob = viewModelScope.launch {
            SmathAppContext.get()?.let { GenerationService.start(it, conversation.title) }
            var latest = NativeEngineState()
            var searchNotice: String? = null
            var lastPublish = 0L

            fun publish(force: Boolean = false) {
                val now = SystemClock.elapsedRealtime()
                if (!force && now - lastPublish < 55) return
                lastPublish = now
                if (token != generationToken) return
                val usageNow = LiveUsage(
                    promptTokens = latest.lastPromptTokens,
                    completionTokens = latest.lastCompletionTokens,
                    cachedTokens = latest.lastCachedTokens
                )
                if (usageNow.promptTokens > 0 || usageNow.completionTokens > 0) {
                    _liveUsage.value = usageNow
                }
                _streaming.value = StreamingMessage(
                    conversationId = conversationId,
                    messageId = messageId,
                    content = latest.content,
                    reasoning = latest.reasoning,
                    phase = latest.phase,
                    startedAt = startedAt,
                    searchNotice = searchNotice,
                    toolEvents = latest.toolEvents,
                    stats = latest.stats.copy(elapsedMs = now - startedAt),
                    liveUsage = usageNow
                )
            }

            publish(true)
            val roundUser = conversation.messages.lastOrNull { it.role == "user" && !it.internal }
            val branchParents = if (conversation.complexBranching) {
                conversation.pendingParentIds.ifEmpty { listOfNotNull(conversation.currentNodeId) }
            } else emptyList()

            try {
                if (provider == null) {
                    throw ApiCallException(
                        com.smath.app.data.ApiErrorInfo(
                            code = 0,
                            label = "没有可用的服务商",
                            summary = "当前没有选择模型服务商。",
                            detail = "请到「模型和 API Key」中添加并选择一个服务商。",
                            retryable = false
                        )
                    )
                }
                if (settings.webSearchByDefault) {
                    latest = latest.copy(phase = "正在联网搜索")
                    publish(true)
                    val query = roundUser?.content.orEmpty().ifBlank {
                        when {
                            roundUser?.files?.isNotEmpty() == true -> roundUser.files.first().name
                            else -> "图片内容"
                        }
                    }
                    val searchKey = settings.searchApiKey.ifBlank {
                        settings.providers.firstOrNull { it.id == "deepseek" }?.apiKey.orEmpty()
                    }
                    try {
                        val outcome = api.search(query, searchKey, settings.searchCount)
                        latest = latest.copy(citations = outcome.citations)
                        searchNotice = if (settings.displaySearchCitations) {
                            "已联网搜索 · ${outcome.citations.size} 个来源"
                        } else {
                            "已联网搜索"
                        }
                    } catch (e: ApiCallException) {
                        searchNotice = "联网搜索未完成：${e.info.label}。已改为直接回答。"
                    }
                    latest = latest.copy(phase = "正在思考")
                    publish(true)
                }

                // 已完成回合只发送用户问题与最终回答；当前回合内部使用完整原生工具消息链。
                val sourceMessages = if (conversation.complexBranching) {
                    branchHistory(conversation, branchParents)
                } else conversation.messages
                val fullHistory = sourceMessages.filter {
                    !it.internal && (it.role == "user" ||
                        (it.role == "assistant" && it.error == null && it.content.isNotBlank()))
                }
                val nativeSystemPrompt = migrateSystemPromptToNative(
                    systemPrompt = conversation.systemPrompt,
                    drawingEnabled = settings.drawingAgentEnabled,
                    calculatorEnabled = settings.calculatorAgentEnabled,
                    linearAlgebraEnabled = settings.linearAlgebraAgentEnabled,
                    leanEnabled = settings.leanAgentEnabled,
                    fileEnabled = settings.fileAgentEnabled
                )

                var activeSummary = ""
                var history = fullHistory
                var autoCompressedNotice: String? = null
                if (!conversation.complexBranching) {
                    val (existingSummary, activeWindow) = activeWindowMessages(conversation, fullHistory)
                    activeSummary = existingSummary
                    history = activeWindow
                    val contextWindow = contextWindowFor(model, provider)
                    val threshold = (contextWindow * 0.85).toLong()
                    val beforeCurrentUser = if (activeWindow.lastOrNull()?.isUser == true) {
                        activeWindow.dropLast(1)
                    } else {
                        activeWindow
                    }
                    val estimated = maxOf(
                        conversation.lastPromptTokens,
                        estimateContextTokens(nativeSystemPrompt, activeSummary, activeWindow)
                    )
                    if (estimated >= threshold && beforeCurrentUser.size >= 2) {
                        latest = latest.copy(phase = "上下文接近上限，正在自动压缩…")
                        publish(true)
                        val compressed = runCatching {
                            api.compressContext(
                                provider = provider,
                                model = model,
                                existingSummary = activeSummary,
                                messages = beforeCurrentUser
                            )
                        }.getOrNull()
                        if (compressed != null) {
                            activeSummary = compressed.summary
                            val compressedUpToId = beforeCurrentUser.last().id
                            if (compressed.promptTokens > 0 || compressed.completionTokens > 0) {
                                recordTokenUsage(
                                    provider,
                                    model,
                                    compressed.promptTokens,
                                    compressed.completionTokens,
                                    compressed.cachedTokens
                                )
                            }
                            updateConversation(conversationId) {
                                it.copy(
                                    compressedSummary = compressed.summary,
                                    compressedUpToMessageId = compressedUpToId,
                                    compressedAt = System.currentTimeMillis()
                                )
                            }
                            history = if (activeWindow.lastOrNull()?.isUser == true) {
                                listOf(activeWindow.last())
                            } else {
                                emptyList()
                            }
                            autoCompressedNotice = "已自动压缩历史上下文"
                        }
                        latest = latest.copy(phase = "正在思考")
                        publish(true)
                    }
                }

                val summaryContext = if (activeSummary.isNotBlank()) {
                    "<conversation_summary>\n以下是此前已压缩的历史对话摘要，请以此作为已知背景继续回答：\n$activeSummary\n</conversation_summary>"
                } else ""
                val searchContext = if (latest.citations.isNotEmpty()) {
                    buildSearchContext(
                        outcome = com.smath.app.api.SearchOutcome(roundUser?.content.orEmpty(), latest.citations),
                        includeCitationMarkers = settings.displaySearchCitations
                    )
                } else ""
                val topology = if (conversation.complexBranching && branchParents.size >= 2) {
                    branchTopologyText(conversation, branchParents)
                } else ""
                val system = listOf(nativeSystemPrompt, summaryContext, topology, searchContext)
                    .filter { it.isNotBlank() }.joinToString("\n\n")
                val isFirstExchange = conversation.messages.count { it.role == "user" && !it.internal } == 1

                val result = NativeChatEngine(api).run(
                    provider = provider,
                    model = model,
                    systemPrompt = system,
                    history = history,
                    settings = settings,
                    initialCitations = latest.citations,
                    onUsage = { prompt, completion, cached ->
                        if (token == generationToken) recordTokenUsage(provider, model, prompt, completion, cached)
                    },
                    onState = { state ->
                        if (token == generationToken) {
                            val phaseChanged = state.phase != latest.phase ||
                                state.toolEvents.size != latest.toolEvents.size
                            latest = state
                            publish(force = phaseChanged)
                        }
                    }
                )
                latest = NativeEngineState(
                    content = result.content,
                    reasoning = result.reasoning,
                    toolEvents = result.toolEvents,
                    citations = result.citations,
                    stats = result.stats,
                    lastPromptTokens = result.lastPromptTokens,
                    lastCachedTokens = result.lastCachedTokens,
                    lastCompletionTokens = result.lastCompletionTokens
                )
                val notice = buildList {
                    autoCompressedNotice?.let(::add)
                    searchNotice?.let(::add)
                    if (result.toolEvents.isNotEmpty()) {
                        add("已调用工具 ${result.toolEvents.size} 次 · ${result.stats.requests} 次模型请求")
                    }
                    if (result.finishReason == "length") {
                        add(
                            if (result.continuations > 0) "已自动续写 ${result.continuations} 次，输出仍达到长度上限"
                            else "输出达到长度上限，内容可能不完整"
                        )
                    }
                }.joinToString(" · ").ifBlank { null }
                val assistant = ChatMessage(
                    id = messageId,
                    role = "assistant",
                    content = result.content.ifBlank { "（模型没有返回内容，请重试。）" },
                    reasoning = result.reasoning,
                    thinkingMs = result.stats.elapsedMs,
                    citations = result.citations,
                    notice = notice,
                    toolTrace = result.toolEvents.map { it.toRecord() }
                )
                // v4.0: 不再将既不展示也不发往后续回合的 internal protocolMessages 冗余持久化，
                // 工具调用完整记录由 assistant.toolTrace 承载。
                updateConversation(conversationId) {
                    it.copy(
                        messages = it.messages + assistant,
                        lastPromptTokens = result.lastPromptTokens,
                        lastCachedTokens = result.lastCachedTokens,
                        lastCompletionTokens = result.lastCompletionTokens,
                        lastTurnStats = result.stats,
                        updatedAt = System.currentTimeMillis()
                    )
                }
                if (conversation.complexBranching && token == generationToken) {
                    attachBranchNode(conversationId, roundUser, messageId, result.content, branchParents)
                }
                if (isFirstExchange && result.content.isNotBlank() && token == generationToken) {
                    generateConversationTitle(
                        conversationId = conversationId,
                        provider = provider,
                        model = model,
                        userText = roundUser?.content.orEmpty(),
                        assistantText = result.content
                    )
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    if (token == generationToken) {
                        val finalContent = latest.content
                        appendAssistant(
                            conversationId,
                            ChatMessage(
                                id = messageId,
                                role = "assistant",
                                content = finalContent.ifBlank { "（已停止生成）" },
                                reasoning = latest.reasoning,
                                thinkingMs = latest.stats.elapsedMs,
                                citations = latest.citations,
                                notice = if (finalContent.isNotBlank()) "已停止生成" else null,
                                toolTrace = latest.toolEvents.map { it.toRecord() }
                            )
                        )
                        updateConversation(conversationId) { it.copy(lastTurnStats = latest.stats) }
                        if (conversation.complexBranching) {
                            attachBranchNode(conversationId, roundUser, messageId, finalContent, branchParents)
                        }
                    }
                }
                throw e
            } catch (e: ApiCallException) {
                if (token == generationToken) {
                    appendAssistant(
                        conversationId,
                        ChatMessage(
                            id = messageId,
                            role = "assistant",
                            content = latest.content,
                            reasoning = latest.reasoning,
                            thinkingMs = latest.stats.elapsedMs,
                            citations = latest.citations,
                            error = e.info,
                            notice = searchNotice,
                            toolTrace = latest.toolEvents.map { it.toRecord() }
                        )
                    )
                }
            } catch (t: Throwable) {
                if (token == generationToken) {
                    appendAssistant(
                        conversationId,
                        ChatMessage(
                            id = messageId,
                            role = "assistant",
                            content = latest.content,
                            reasoning = latest.reasoning,
                            thinkingMs = latest.stats.elapsedMs,
                            citations = latest.citations,
                            error = ApiErrorCatalog.fromThrowable(t),
                            notice = searchNotice,
                            toolTrace = latest.toolEvents.map { it.toRecord() }
                        )
                    )
                }
            } finally {
                if (token == generationToken) {
                    _streaming.value = null
                    _liveUsage.value = null
                    generationJob = null
                    SmathAppContext.get()?.let { GenerationService.stop(it) }
                }
            }
        }
    }

    private fun generateConversationTitle(
        conversationId: String,
        provider: ProviderConfig,
        model: String,
        userText: String,
        assistantText: String
    ) {
        if (userText.isBlank() || assistantText.isBlank()) return
        viewModelScope.launch {
            val raw = runCatching {
                api.generateTitle(provider, model, userText, assistantText)
            }.getOrNull().orEmpty()
            val title = cleanGeneratedTitle(raw)
            if (title.isBlank()) return@launch
            updateConversationMetaOnly(
                id = conversationId,
                metaTransform = { meta -> if (meta.titleGenerated) meta else meta.copy(title = title, titleGenerated = true) },
                convTransform = { conv -> if (conv.titleGenerated) conv else conv.copy(title = title, titleGenerated = true) }
            )
        }
    }

    private fun cleanGeneratedTitle(raw: String): String {
        var title = raw.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        title = title.removePrefix("标题：").removePrefix("标题:").trim()
        title = title.trim('"', '\'', '“', '”', '「', '」', '《', '》', '。', '.', ' ')
        return title.replace(WHITESPACE_REGEX_VM, " ").take(24)
    }

    private fun appendAssistant(conversationId: String, message: ChatMessage) {
        updateConversation(conversationId) { conv ->
            if (conv.messages.any { it.id == message.id }) conv
            else conv.copy(messages = conv.messages + message, updatedAt = System.currentTimeMillis())
        }
    }

    fun stopGenerating() {
        generationJob?.cancel()
    }

    fun retryLast() {
        regenerateLast()
    }

    /** 重新生成最后一次回答：丢掉末尾的 assistant 消息，再从用户那一轮重新请求。 */
    fun regenerateLast() {
        val conv = _activeId.value?.let { id -> _loadedConversations.value[id] } ?: return
        if (generationJob?.isActive == true) {
            _events.tryEmit("正在回答中，请稍候或先停止生成")
            return
        }
        val lastUser = conv.messages.indexOfLast { it.role == "user" && !it.internal }
        if (lastUser < 0) return
        val kept = conv.messages.take(lastUser + 1)
        val keepSummary = conv.compressedUpToMessageId != null &&
            kept.any { it.id == conv.compressedUpToMessageId }
        updateConversation(conv.id) {
            it.copy(
                messages = kept,
                compressedSummary = if (keepSummary) it.compressedSummary else "",
                compressedUpToMessageId = if (keepSummary) it.compressedUpToMessageId else null,
                compressedAt = if (keepSummary) it.compressedAt else 0L,
                updatedAt = System.currentTimeMillis()
            )
        }
        startGeneration(conv.id)
    }

    /**
     * 修改某条用户消息后重新生成：截断该消息之后的所有内容，用新文本重新提问。
     * 图片与 @ 上下文引用保持不变。
     */
    fun editUserMessage(messageId: String, newText: String) {
        val conv = _activeId.value?.let { id -> _loadedConversations.value[id] } ?: return
        if (generationJob?.isActive == true) {
            _events.tryEmit("正在回答中，请稍候或先停止生成")
            return
        }
        val index = conv.messages.indexOfFirst { it.id == messageId && it.role == "user" }
        if (index < 0) return
        val clean = newText.trim()
        if (clean.isEmpty()) {
            _events.tryEmit("消息内容不能为空")
            return
        }
        val edited = conv.messages[index].copy(content = clean)
        val kept = conv.messages.take(index) + edited
        val keepSummary = conv.compressedUpToMessageId != null &&
            kept.any { it.id == conv.compressedUpToMessageId }
        updateConversation(conv.id) {
            it.copy(
                messages = kept,
                compressedSummary = if (keepSummary) it.compressedSummary else "",
                compressedUpToMessageId = if (keepSummary) it.compressedUpToMessageId else null,
                compressedAt = if (keepSummary) it.compressedAt else 0L,
                title = if (it.titleGenerated) it.title else makeTitle(clean, edited.imagePaths.isNotEmpty(), edited.files),
                updatedAt = System.currentTimeMillis()
            )
        }
        startGeneration(conv.id)
    }

    /** 手动压缩当前非复杂分支对话的未压缩历史上下文。 */
    fun compressActiveConversation() {
        val conv = _activeId.value?.let { id -> _loadedConversations.value[id] } ?: return
        if (conv.complexBranching) {
            _events.tryEmit("复杂分支对话不支持压缩上下文")
            return
        }
        if (generationJob?.isActive == true || _compressing.value) {
            _events.tryEmit("正在处理中，请稍候")
            return
        }
        val visible = visibleMessages(conv).filter {
            it.role == "user" || (it.role == "assistant" && it.error == null && it.content.isNotBlank())
        }
        val (existingSummary, targets) = activeWindowMessages(conv, visible)
        if (targets.size < 2) {
            _events.tryEmit("当前没有足够的新增历史可压缩")
            return
        }
        val settings = _settings.value
        val provider = settings.providers.firstOrNull { it.id == settings.activeProviderId }
        if (provider == null) {
            _events.tryEmit("请先选择模型服务商")
            return
        }
        val model = settings.activeModel.ifBlank { provider.displayModel }
        viewModelScope.launch {
            _compressing.value = true
            try {
                val result = api.compressContext(
                    provider = provider,
                    model = model,
                    existingSummary = existingSummary,
                    messages = targets
                )
                if (result.promptTokens > 0 || result.completionTokens > 0) {
                    recordTokenUsage(provider, model, result.promptTokens, result.completionTokens, result.cachedTokens)
                }
                val estimatedAfter = estimateContextTokens(conv.systemPrompt, result.summary, emptyList())
                updateConversation(conv.id) {
                    it.copy(
                        compressedSummary = result.summary,
                        compressedUpToMessageId = targets.last().id,
                        compressedAt = System.currentTimeMillis(),
                        lastPromptTokens = estimatedAfter,
                        lastCachedTokens = 0L,
                        lastCompletionTokens = 0L
                    )
                }
                _events.tryEmit("已压缩 ${targets.size} 条历史消息")
            } catch (e: ApiCallException) {
                _events.tryEmit("压缩失败：${e.info.summary}")
            } catch (t: Throwable) {
                _events.tryEmit("压缩失败：${t.message ?: t.javaClass.simpleName}")
            } finally {
                _compressing.value = false
            }
        }
    }

    private fun activeWindowMessages(
        conversation: Conversation,
        visible: List<ChatMessage>
    ): Pair<String, List<ChatMessage>> {
        if (conversation.complexBranching || conversation.compressedSummary.isBlank()) {
            return "" to visible
        }
        val upToId = conversation.compressedUpToMessageId ?: return "" to visible
        val idx = visible.indexOfFirst { it.id == upToId }
        if (idx < 0) return "" to visible
        return conversation.compressedSummary to visible.drop(idx + 1)
    }

    private fun estimateContextTokens(
        systemPrompt: String,
        summary: String,
        messages: List<ChatMessage>
    ): Long {
        fun approxTokens(text: String): Long {
            if (text.isEmpty()) return 0L
            var ascii = 0L
            var other = 0L
            for (ch in text) {
                if (ch.code < 128) ascii++ else other++
            }
            return ((ascii * 3 + other * 15) / 10).coerceAtLeast(1L)
        }
        var total = approxTokens(systemPrompt) + approxTokens(summary)
        for (m in messages) {
            total += approxTokens(m.content)
            for (f in m.files) total += approxTokens(f.content)
            for (r in m.contexts) total += approxTokens(r.content)
            total += m.imagePaths.size * 1000L
        }
        return total
    }

    fun setWebSearch(enabled: Boolean) {
        updateSettings { it.copy(webSearchByDefault = enabled) }
    }

    fun setShowSearchCitations(enabled: Boolean) {
        updateSettings { it.copy(showSearchCitations = enabled) }
    }

    fun setListMode(mode: ListMode) {
        updateSettings { it.copy(listMode = mode) }
    }

    fun setThinkingLevel(level: ThinkingLevel) {
        updateSettings { it.copy(thinkingLevel = level) }
    }

    fun setDarkMode(mode: String) {
        val safe = mode.takeIf { it in listOf("system", "light", "dark") } ?: "system"
        updateSettings { it.copy(darkMode = safe) }
    }

    fun setScreenshotEnabled(enabled: Boolean) {
        updateSettings { it.copy(screenshotEnabled = enabled) }
    }

    fun setGlobalPrompt(prompt: String) {
        val clean = prompt.trim().ifBlank { BASE_AGENT_PROMPT }
        updateSettings { it.copy(globalPrompt = clean) }
    }

    fun setDrawingAgentEnabled(enabled: Boolean) {
        updateSettings { it.copy(drawingAgentEnabled = enabled) }
    }

    fun setCalculatorAgentEnabled(enabled: Boolean) {
        updateSettings { it.copy(calculatorAgentEnabled = enabled) }
    }

    fun setLinearAlgebraAgentEnabled(enabled: Boolean) {
        updateSettings { it.copy(linearAlgebraAgentEnabled = enabled) }
    }

    fun setFileAgentEnabled(enabled: Boolean) {
        if (enabled) {
            if (!SandboxFiles.hasPermission(getApplication())) {
                _events.tryEmit("未获得文件访问权限，无法开启文件 Agent")
                return
            }
            val root = SandboxFiles.resolveRoot(_settings.value.sandboxPath)
            SandboxFiles.ensureRoot(root)?.let { error ->
                _events.tryEmit(error)
                return
            }
        }
        updateSettings { it.copy(fileAgentEnabled = enabled) }
    }

    fun setSandboxPath(path: String) {
        val clean = path.trim().let { if (it.length > 1) it.trimEnd('/') else it }
        val defaultPath = SandboxFiles.defaultRoot().absolutePath
        val stored = if (clean == defaultPath) "" else clean
        if (stored.isNotEmpty() && SandboxFiles.hasPermission(getApplication())) {
            SandboxFiles.ensureRoot(SandboxFiles.resolveRoot(stored))?.let { _events.tryEmit(it) }
        }
        updateSettings { it.copy(sandboxPath = stored) }
    }

    fun setAutoFollowStreaming(enabled: Boolean) {
        updateSettings { it.copy(autoFollowStreaming = enabled) }
    }

    fun setChatFontScale(scale: Float) {
        val safe = (scale.coerceIn(0.8f, 1.6f) * 20).roundToInt() / 20f
        updateSettings { it.copy(chatFontScale = safe) }
    }

    fun setLeanAgentEnabled(enabled: Boolean) {
        if (enabled) {
            val settings = _settings.value
            if (settings.leanServerUrl.isBlank() || settings.leanApiKey.isBlank()) {
                _events.tryEmit("请先填写 lean 服务地址和 Key，再开启 lean 编译 Agent")
                return
            }
        }
        updateSettings { it.copy(leanAgentEnabled = enabled) }
    }

    fun setLeanServerUrl(url: String) {
        val clean = LeanClient.normalizeBaseUrl(url)
        val disable = clean.isBlank()
        updateSettings {
            it.copy(
                leanServerUrl = clean,
                leanAgentEnabled = if (disable) false else it.leanAgentEnabled
            )
        }
    }

    fun setLeanApiKey(key: String) {
        val clean = key.trim()
        updateSettings {
            it.copy(
                leanApiKey = clean,
                leanAgentEnabled = if (clean.isEmpty()) false else it.leanAgentEnabled
            )
        }
    }

    fun testLeanConnection() {
        val settings = _settings.value
        val config = LeanClient.LeanConfig(settings.leanServerUrl, settings.leanApiKey)
        viewModelScope.launch {
            val result = LeanClient.ping(config)
            _events.tryEmit(result.summary)
        }
    }

    fun setDrawingCanvasSize(size: Int) {
        val safe = size.coerceIn(320, 1600)
        updateSettings { it.copy(drawingCanvasSize = safe) }
    }

    fun createFolder(name: String): String? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val existing = _folders.value.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        if (existing != null) return existing.id
        val folder = ConversationFolder(
            id = UUID.randomUUID().toString(),
            name = clean.take(24),
            sortOrder = _folders.value.size
        )
        _folders.update { it + folder }
        markSettingsDirty()
        return folder.id
    }

    fun renameFolder(folderId: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        _folders.update { list ->
            list.map { if (it.id == folderId) it.copy(name = clean.take(24)) else it }
        }
        markSettingsDirty()
    }

    fun deleteFolder(folderId: String) {
        _folders.update { list -> list.filterNot { it.id == folderId } }
        markSettingsDirty()
        val affected = _conversationIndex.value.filter { it.folderId == folderId }.map { it.id }
        for (id in affected) {
            updateConversationMetaOnly(
                id = id,
                metaTransform = { it.copy(folderId = null) },
                convTransform = { it.copy(folderId = null) }
            )
        }
    }

    fun moveConversation(conversationId: String, folderId: String?) {
        updateConversationMetaOnly(
            id = conversationId,
            metaTransform = { it.copy(folderId = folderId) },
            convTransform = { it.copy(folderId = folderId) }
        )
    }

    fun togglePinned(conversationId: String) {
        updateConversationMetaOnly(
            id = conversationId,
            metaTransform = { it.copy(pinned = !it.pinned) },
            convTransform = { it.copy(pinned = !it.pinned) }
        )
    }

    fun renameConversation(conversationId: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val safe = clean.take(40)
        updateConversationMetaOnly(
            id = conversationId,
            metaTransform = { it.copy(title = safe, titleGenerated = true) },
            convTransform = { it.copy(title = safe, titleGenerated = true) }
        )
    }

    fun deleteConversation(conversationId: String) {
        if (_activeId.value == conversationId) {
            openJob?.cancel()
            if (generationJob?.isActive == true) generationJob?.cancel()
            _activeId.value = null
        }
        _conversationIndex.update { list -> list.filterNot { it.id == conversationId } }
        _loadedConversations.update { map -> map - conversationId }
        synchronized(loadedOrder) { loadedOrder.remove(conversationId) }
        markConversationDeleted(conversationId)
    }

    fun updateProvider(provider: ProviderConfig) {
        updateSettings { settings ->
            val isActive = settings.activeProviderId == provider.id
            var model = settings.activeModel
            if (isActive) {
                model = if (provider.models.contains(model)) model else provider.displayModel
            }
            settings.copy(
                providers = settings.providers.map { if (it.id == provider.id) provider else it },
                activeModel = model
            )
        }
    }

    fun addProvider(
        name: String,
        baseUrl: String,
        modelNames: List<String>,
        apiKey: String = ""
    ): String? {
        val cleanUrl = normalizeBaseUrl(baseUrl)
        val models = modelNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanUrl.isBlank() || models.isEmpty()) return null
        val provider = ProviderConfig(
            id = "custom_${System.currentTimeMillis()}",
            name = name.trim().ifBlank { "自定义服务商" },
            baseUrl = cleanUrl,
            apiKey = apiKey.trim(),
            models = models,
            defaultModel = models.first(),
            kind = "custom",
            colorIndex = _settings.value.providers.size
        )
        updateSettings { it.copy(providers = it.providers + provider) }
        return provider.id
    }

    private fun normalizeBaseUrl(raw: String): String {
        val text = raw.trim().trimEnd('/')
        if (text.isBlank()) return ""
        return when {
            text.startsWith("http://", ignoreCase = true) -> text
            text.startsWith("https://", ignoreCase = true) -> text
            else -> "https://$text"
        }
    }

    fun deleteProvider(providerId: String) {
        val settings = _settings.value
        if (settings.providers.size <= 1) return
        val remaining = settings.providers.filterNot { it.id == providerId }
        val active = if (settings.activeProviderId == providerId) remaining.first() else null
        updateSettings {
            it.copy(
                providers = remaining,
                activeProviderId = active?.id ?: it.activeProviderId,
                activeModel = active?.displayModel ?: it.activeModel
            )
        }
    }

    fun setActiveProvider(providerId: String) {
        val provider = _settings.value.providers.firstOrNull { it.id == providerId } ?: return
        updateSettings {
            it.copy(
                activeProviderId = provider.id,
                activeModel = provider.displayModel
            )
        }
    }

    fun setActiveModel(model: String) {
        updateSettings { it.copy(activeModel = model) }
    }

    fun setSearchKey(key: String) {
        updateSettings { it.copy(searchApiKey = key) }
    }

    fun setSearchCount(count: Int) {
        updateSettings { it.copy(searchCount = count.coerceIn(1, 20)) }
    }

    fun organizeWithAi() {
        if (_organize.value.running) return
        val indexList = _conversationIndex.value
        if (indexList.isEmpty()) {
            _organize.value = OrganizeUiState(error = "还没有可以整理的会话。")
            return
        }
        val settings = _settings.value
        val provider = settings.providers.firstOrNull { it.id == settings.activeProviderId }
        if (provider == null) {
            _organize.value = OrganizeUiState(error = "请先在设置中选择一个模型服务商。")
            return
        }
        _organize.value = OrganizeUiState(running = true)
        organizeJob?.cancel()
        organizeJob = viewModelScope.launch {
            try {
                val titles = indexList.take(200).joinToString("\n") { conv ->
                    "- id=${conv.id} | 标题=${conv.title.replace("\n", " ").take(60)} | 最近更新=${TimeUtils.formatDateTime(conv.updatedAt)}"
                }
                val prompt = """
                    请把下面的会话整理成少量主题文件夹，方便在侧边栏查找。
                    要求：
                    1. 文件夹数量控制在 3 到 8 个，名称简洁（不超过 8 个汉字）。
                    2. 每个会话必须且只能放入一个文件夹，不能遗漏。
                    3. 文件夹名称要能概括其中的会话内容，不要使用日期作为名称。
                    4. 只输出 JSON，不要输出 Markdown 代码块或解释。

                    输出格式：
                    {"folders":[{"name":"文件夹名","conversation_ids":["id1","id2"]}]}

                    会话列表：
                    $titles
                """.trimIndent()
                val system = "你是会话整理助手。你只输出合法 JSON，不输出任何其他文字。"
                val builder = StringBuilder()
                api.streamChat(
                    provider = provider,
                    model = settings.activeModel.ifBlank { provider.displayModel },
                    systemPrompt = system,
                    messages = listOf(
                        ChatMessage(
                            id = UUID.randomUUID().toString(),
                            role = "user",
                            content = prompt
                        )
                    ),
                    onContent = { builder.append(it) }
                )
                val plan = parseOrganizePlan(builder.toString(), indexList.map { it.id }.toSet())
                if (plan.isEmpty()) {
                    _organize.value = OrganizeUiState(error = "AI 返回的内容不是可识别的整理方案，请重试。")
                    return@launch
                }
                applyOrganizePlan(plan)
                _organize.value = OrganizeUiState(result = "已整理为 ${plan.size} 个文件夹")
            } catch (e: ApiCallException) {
                _organize.value = OrganizeUiState(
                    error = "${e.info.label}：${e.info.summary}\n${e.info.detail}"
                )
            } catch (t: Throwable) {
                _organize.value = OrganizeUiState(
                    error = "整理失败：${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    private data class AiFolderPlan(val name: String, val ids: List<String>)

    private fun parseOrganizePlan(raw: String, validIds: Set<String>): List<AiFolderPlan> {
        var text = raw.trim()
        text = text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        text = text.substring(start, end + 1)
        return try {
            val root = JsonParser.parseString(text)
            if (!root.isJsonObject) return emptyList()
            val obj = root.asJsonObject
            val foldersArray = obj.getAsJsonArray("folders")
            val result = mutableListOf<AiFolderPlan>()
            if (foldersArray != null) {
                foldersArray.forEach { element ->
                    if (!element.isJsonObject) return@forEach
                    val folderObj = element.asJsonObject
                    val name = folderObj.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                        ?: return@forEach
                    val ids = readIds(folderObj).filter { validIds.contains(it) }.distinct()
                    if (name.isNotBlank() && ids.isNotEmpty()) {
                        result += AiFolderPlan(name.take(24), ids)
                    }
                }
            } else {
                obj.entrySet().forEach { (name, value) ->
                    if (!value.isJsonArray) return@forEach
                    val ids = value.asJsonArray.mapNotNull {
                        if (it.isJsonPrimitive) it.asString else null
                    }.filter { validIds.contains(it) }.distinct()
                    if (name.isNotBlank() && ids.isNotEmpty()) {
                        result += AiFolderPlan(name.take(24), ids)
                    }
                }
            }
            result
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun readIds(obj: JsonObject): List<String> {
        val keys = listOf("conversation_ids", "conversationIds", "ids")
        keys.forEach { key ->
            val arr = obj.getAsJsonArray(key)
            if (arr != null) {
                return arr.mapNotNull { if (it.isJsonPrimitive) it.asString else null }
            }
        }
        return emptyList()
    }

    private fun applyOrganizePlan(plan: List<AiFolderPlan>) {
        val now = System.currentTimeMillis()
        val newFolders = mutableListOf<ConversationFolder>()
        val nameToId = mutableMapOf<String, String>()
        val convFolder = mutableMapOf<String, String>()
        plan.forEachIndexed { index, aiFolder ->
            val key = aiFolder.name.trim().lowercase()
            if (key.isEmpty() || nameToId.containsKey(key)) return@forEachIndexed
            val folder = ConversationFolder(
                id = UUID.randomUUID().toString(),
                name = aiFolder.name,
                createdAt = now,
                sortOrder = index
            )
            nameToId[key] = folder.id
            newFolders += folder
            aiFolder.ids.forEach { convFolder[it] = folder.id }
        }
        _folders.value = newFolders
        markSettingsDirty()
        val allIds = _conversationIndex.value.map { it.id }
        for (id in allIds) {
            val folderId = convFolder[id]
            updateConversationMetaOnly(
                id = id,
                metaTransform = { it.copy(folderId = folderId) },
                convTransform = { it.copy(folderId = folderId) }
            )
        }
    }

    fun clearOrganizeState() {
        _organize.value = OrganizeUiState()
    }

    // ---------------- 复杂分支对话 ----------------

    fun setBranchMode(enabled: Boolean) {
        if (_activeId.value != null) {
            _events.tryEmit("分支模式只在新会话开始时选择")
            return
        }
        _branchMode.value = enabled
    }

    /** 界面上真正要渲染的消息：复杂分支会话只显示当前节点所在路径。 */
    fun visibleMessages(conversation: Conversation?): List<ChatMessage> {
        if (conversation == null) return emptyList()
        if (!conversation.complexBranching || conversation.nodes.isEmpty()) {
            return conversation.messages.filter {
                !it.internal && (it.role == "user" || it.role == "assistant")
            }
        }
        val allowed = ancestors(conversation.nodes, listOfNotNull(conversation.currentNodeId))
            .flatMap { node ->
                listOfNotNull(
                    node.userMessageId.ifBlank { null },
                    node.assistantMessageId.ifBlank { null }
                )
            }
            .toHashSet()
        val attachedUserIds = conversation.nodes.map { it.userMessageId }.toHashSet()
        val pendingUser = conversation.messages.lastOrNull {
            it.role == "user" && !it.internal && it.id !in attachedUserIds
        }
        return conversation.messages.filter {
            !it.internal && (it.role == "user" || it.role == "assistant") &&
                (it.id in allowed || (pendingUser != null && it.id == pendingUser.id))
        }
    }

    private fun ancestors(nodes: List<BranchNode>, roots: List<String>): List<BranchNode> {
        val byId = nodes.associateBy { it.id }
        val seen = LinkedHashMap<String, BranchNode>()
        val queue = ArrayDeque<String>()
        roots.forEach { queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            val node = byId[id] ?: continue
            if (seen.putIfAbsent(id, node) != null) continue
            node.parentIds.forEach { queue.addLast(it) }
        }
        return seen.values.sortedBy { it.createdAt }
    }

    private fun branchHistory(conversation: Conversation, parents: List<String>): List<ChatMessage> {
        val ids = ancestors(conversation.nodes, parents)
            .flatMap { node ->
                listOfNotNull(
                    node.userMessageId.ifBlank { null },
                    node.assistantMessageId.ifBlank { null }
                )
            }
            .toHashSet()
        val lastUser = conversation.messages.lastOrNull { it.role == "user" && !it.internal }
        return conversation.messages.filter {
            !it.internal && (it.id in ids || (lastUser != null && it.id == lastUser.id))
        }
    }

    private fun branchTopologyText(conversation: Conversation, parents: List<String>): String {
        val involved = ancestors(conversation.nodes, parents)
        if (involved.isEmpty()) return ""
        val indexOf = involved.withIndex().associate { (index, node) -> node.id to (index + 1) }
        val builder = StringBuilder()
        builder.appendLine("这次回答来自一次「分支合并」：用户选中了多条分支，你需要综合它们的内容。")
        builder.appendLine("节点拓扑（节点 = 一轮问答，箭头表示 上游 → 下游）：")
        involved.forEach { node ->
            val from = node.parentIds.mapNotNull { indexOf[it] }.joinToString("、") { "#$it" }
                .ifBlank { "起点" }
            builder.appendLine("- #${indexOf[node.id]}（上游 $from）：" + node.snippet.take(60))
        }
        val merged = parents.mapNotNull { indexOf[it] }.joinToString("、") { "#$it" }
        builder.appendLine("新分支由 $merged 合并而来：请综合利用这些分支里的信息，必要时说明不同分支的思路差异。")
        return builder.toString().trim()
    }

    private fun attachBranchNode(
        conversationId: String,
        userMessage: ChatMessage?,
        assistantMessageId: String,
        answer: String,
        parents: List<String>
    ) {
        if (userMessage == null) return
        updateConversation(conversationId) { conv ->
            if (!conv.complexBranching) return@updateConversation conv
            val existing = conv.nodes.firstOrNull { it.userMessageId == userMessage.id }
            val validParents = parents.filter { pid -> conv.nodes.any { it.id == pid } }
            val node = if (existing != null) {
                existing.copy(assistantMessageId = assistantMessageId, answer = answer)
            } else {
                BranchNode(
                    id = UUID.randomUUID().toString(),
                    parentIds = validParents,
                    userMessageId = userMessage.id,
                    assistantMessageId = assistantMessageId,
                    question = userMessage.content.ifBlank { "（图片问题）" },
                    answer = answer,
                    createdAt = userMessage.createdAt
                )
            }
            val nodes = if (existing != null) {
                conv.nodes.map { if (it.id == node.id) node else it }
            } else {
                conv.nodes + node
            }
            conv.copy(
                nodes = layoutNodes(nodes) ?: nodes,
                currentNodeId = node.id,
                pendingParentIds = emptyList(),
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    private fun layoutNodes(nodes: List<BranchNode>): List<BranchNode>? {
        if (nodes.isEmpty()) return nodes
        val byId = nodes.associateBy { it.id }
        val ordered = nodes.sortedBy { it.createdAt }

        val depth = mutableMapOf<String, Int>()
        fun depthOf(id: String, visiting: MutableSet<String>): Int {
            depth[id]?.let { return it }
            if (!visiting.add(id)) return -1
            val parents = byId[id]?.parentIds.orEmpty().filter { byId.containsKey(it) }
            var value = 0
            if (parents.isNotEmpty()) {
                var maxParent = -1
                parents.forEach { parent ->
                    val parentDepth = depthOf(parent, visiting)
                    if (parentDepth < 0) return -1
                    if (parentDepth > maxParent) maxParent = parentDepth
                }
                value = maxParent + 1
            }
            visiting.remove(id)
            depth[id] = value
            return value
        }
        nodes.forEach { if (depthOf(it.id, mutableSetOf()) < 0) return null }

        fun isAncestor(candidate: String, of: String): Boolean {
            val seen = HashSet<String>()
            val queue = ArrayDeque<String>()
            queue.addLast(of)
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                if (!seen.add(id)) continue
                byId[id]?.parentIds.orEmpty().forEach { parent ->
                    if (parent == candidate) return true
                    if (byId.containsKey(parent)) queue.addLast(parent)
                }
            }
            return false
        }

        val wrapped = mutableSetOf<String>()
        ordered.forEach { node ->
            val parents = node.parentIds.filter { byId.containsKey(it) }
            if (parents.size >= 2) {
                val wrap = parents.any { a -> parents.any { b -> a != b && isAncestor(a, b) } }
                if (wrap) {
                    depth[node.id] = parents.maxOf { depth[it] ?: 0 }
                    wrapped += node.id
                }
            }
        }
        if (wrapped.isNotEmpty()) {
            val relaxed = mutableMapOf<String, Int>()
            fun relax(id: String, visiting: MutableSet<String>): Int {
                relaxed[id]?.let { return it }
                if (!visiting.add(id)) return 0
                val parents = byId[id]?.parentIds.orEmpty().filter { byId.containsKey(it) }
                val value = if (parents.isEmpty()) depth[id] ?: 0 else parents.maxOf { relax(it, visiting) } + 1
                visiting.remove(id)
                relaxed[id] = value
                return value
            }
            nodes.forEach { relax(it.id, mutableSetOf()) }
            relaxed.forEach { (id, value) -> depth[id] = if (id in wrapped) depth[id] ?: value else value }
        }

        val rows = LinkedHashMap<Int, MutableList<String>>()
        ordered.forEach { node ->
            val row = depth[node.id] ?: 0
            rows.getOrPut(row) { mutableListOf() }.add(node.id)
        }
        val xs = mutableMapOf<String, Float>()
        val nodeWidth = 132f
        rows.forEach { (_, ids) ->
            var column = 0f
            ids.filter { it !in wrapped }.forEach { id ->
                xs[id] = column
                column += NODE_X_GAP
            }
            ids.filter { it in wrapped }.forEach { id ->
                val parents = byId[id]?.parentIds.orEmpty().filter { byId.containsKey(it) }
                val base = parents.mapNotNull { xs[it] }.maxOrNull() ?: 0f
                var candidate = base + nodeWidth + 26f
                var guard = 0
                while (guard++ < 40 && ids.any { other ->
                        other != id && xs[other]?.let { otherX ->
                            kotlin.math.abs(otherX - candidate) < nodeWidth + 12f
                        } == true
                    }
                ) {
                    candidate += NODE_X_GAP
                }
                xs[id] = candidate
            }
        }
        return nodes.map { node ->
            node.copy(
                x = node.x ?: (xs[node.id] ?: 0f),
                y = node.y ?: ((depth[node.id] ?: 0) * NODE_Y_GAP).toFloat()
            )
        }
    }

    fun createBranchFromNodes(nodeIds: List<String>) {
        val conv = activeConversation.value ?: return
        if (!conv.complexBranching) return
        val valid = nodeIds.distinct().filter { id -> conv.nodes.any { it.id == id } }
        if (valid.isEmpty()) {
            _events.tryEmit("请先选择一个节点")
            return
        }
        updateConversation(conv.id) { it.copy(pendingParentIds = valid) }
        _events.tryEmit(
            if (valid.size == 1) "已选定该节点，下一条提问会从这里新建分支"
            else "已选定 ${valid.size} 个节点，下一条提问会合并它们的上游新建分支"
        )
    }

    fun cancelPendingBranch() {
        val conv = activeConversation.value ?: return
        updateConversation(conv.id) { it.copy(pendingParentIds = emptyList()) }
    }

    fun moveBranchNode(nodeId: String, x: Float, y: Float) {
        moveBranchNodes(mapOf(nodeId to (x to y)))
    }

    fun moveBranchNodes(moves: Map<String, Pair<Float, Float>>) {
        if (moves.isEmpty()) return
        val conv = activeConversation.value ?: return
        updateConversation(conv.id) { current ->
            current.copy(
                nodes = current.nodes.map { node ->
                    val move = moves[node.id] ?: return@map node
                    node.copy(x = move.first, y = move.second)
                }
            )
        }
    }

    fun tidyBranchLayout() {
        val conv = activeConversation.value ?: return
        if (conv.nodes.isEmpty()) return
        val cleared = conv.nodes.map { it.copy(x = null, y = null) }
        val arranged = layoutNodes(cleared)
        if (arranged == null) {
            _events.tryEmit("这张图的合并关系成环了，暂时无法自动整理")
            return
        }
        updateConversation(conv.id) { it.copy(nodes = arranged) }
        _events.tryEmit("画布已整理")
    }

    fun branchDownstreamIds(nodeId: String): List<String> {
        val conv = activeConversation.value ?: return emptyList()
        val children = mutableMapOf<String, MutableList<String>>()
        conv.nodes.forEach { node ->
            node.parentIds.forEach { parent ->
                children.getOrPut(parent) { mutableListOf() } += node.id
            }
        }
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(nodeId)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!result.add(id)) continue
            children[id].orEmpty().forEach { queue.addLast(it) }
        }
        return result.toList()
    }

    fun deleteBranchNode(nodeId: String) {
        val conv = activeConversation.value ?: return
        val remove = branchDownstreamIds(nodeId).toSet()
        if (remove.isEmpty()) return
        val messageIds = conv.nodes.filter { it.id in remove }
            .flatMap { listOf(it.userMessageId, it.assistantMessageId) }
            .filter { it.isNotBlank() }
            .toSet()
        val remaining = conv.nodes.filterNot { it.id in remove }
        updateConversation(conv.id) {
            it.copy(
                nodes = layoutNodes(remaining) ?: remaining,
                messages = it.messages.filterNot { message -> message.id in messageIds },
                currentNodeId = if (it.currentNodeId in remove) remaining.lastOrNull()?.id else it.currentNodeId,
                pendingParentIds = it.pendingParentIds.filterNot { id -> id in remove }
            )
        }
        _events.tryEmit(if (remove.size > 1) "已删除 ${remove.size} 个节点" else "已删除节点")
    }

    fun jumpToBranchNode(nodeId: String) {
        val conv = activeConversation.value ?: return
        if (conv.nodes.none { it.id == nodeId }) return
        updateConversation(conv.id) { it.copy(currentNodeId = nodeId, pendingParentIds = emptyList()) }
    }

    fun dismissEvent() {}

    override fun onCleared() {
        flushDirtyToDisk()
        super.onCleared()
    }

    companion object {
        private const val MAX_CACHED_CONVERSATIONS = 8
        private val WHITESPACE_REGEX_VM = Regex("\\s+")
    }
}
