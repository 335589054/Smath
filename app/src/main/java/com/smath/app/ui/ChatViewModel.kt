package com.smath.app.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.smath.app.SmathAppContext
import com.smath.app.agent.LeanClient
import com.smath.app.agent.ToolRunner
import com.smath.app.api.ApiCallException
import com.smath.app.api.ApiErrorCatalog
import com.smath.app.api.ChatApi
import com.smath.app.api.buildSearchContext
import com.smath.app.data.AgentPreset
import com.smath.app.data.AnswerStyle
import com.smath.app.data.AppData
import com.smath.app.data.AppStore
import com.smath.app.data.BranchNode
import com.smath.app.data.ChatMessage
import com.smath.app.data.ContextReference
import com.smath.app.data.Conversation
import com.smath.app.data.ConversationFolder
import com.smath.app.data.ListMode
import com.smath.app.data.BASE_AGENT_PROMPT
import com.smath.app.data.ProviderConfig
import com.smath.app.data.Stage
import com.smath.app.data.ThinkingLevel
import com.smath.app.data.TokenUsage
import com.smath.app.data.buildSystemPrompt
import com.smath.app.data.defaultSettings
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** 一次工具调用在界面上的展示信息（参考 DeepSeek Harness 的工具调用条目）。 */
data class ToolEvent(
    val kind: String,
    val label: String,
    val detail: String,
    val ok: Boolean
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
    val toolEvents: List<ToolEvent> = emptyList()
)

data class OrganizeUiState(
    val running: Boolean = false,
    val error: String? = null,
    val result: String? = null
)

/**
 * 拉取远端模型列表的结果。
 * error 非空表示这次没拿到（Key 没填、地址错、服务商不提供 /models），
 * 界面上要如实告诉用户，并保留手动填写的入口。
 */
data class RemoteModelsResult(
    val models: List<String> = emptyList(),
    val error: String? = null
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AppStore(application)
    private val api = ChatApi()

    private val _data = MutableStateFlow(store.load())
    val data: StateFlow<AppData> = _data.asStateFlow()

    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()

    private val _selectedPresetId = MutableStateFlow(
        _data.value.settings.presets.firstOrNull { it.id == _data.value.settings.lastPresetId }?.id
            ?: _data.value.settings.presets.firstOrNull()?.id.orEmpty()
    )
    val selectedPresetId: StateFlow<String> = _selectedPresetId.asStateFlow()

    val activeConversation: StateFlow<Conversation?> =
        combine(_data, _activeId) { data, id -> data.conversations.firstOrNull { it.id == id } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _streaming = MutableStateFlow<StreamingMessage?>(null)
    val streaming: StateFlow<StreamingMessage?> = _streaming.asStateFlow()

    private val _organize = MutableStateFlow(OrganizeUiState())
    val organize: StateFlow<OrganizeUiState> = _organize.asStateFlow()

    /** 新会话是否开启「复杂分支对话」，只影响接下来创建的会话。 */
    private val _branchMode = MutableStateFlow(false)
    val branchMode: StateFlow<Boolean> = _branchMode.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val saveRequests = Channel<Unit>(Channel.CONFLATED)
    private var generationJob: Job? = null
    private var generationToken = 0
    private var organizeJob: Job? = null

    /** 拓扑图节点间距（dp）：x 为同层相邻节点间距，y 为层间距。 */
    private val NODE_X_GAP = 158f
    private val NODE_Y_GAP = 126

    init {
        viewModelScope.launch(Dispatchers.IO) {
            for (ignored in saveRequests) {
                store.save(_data.value)
            }
        }
    }

    val isGenerating: Boolean get() = generationJob?.isActive == true

    private fun persist() {
        saveRequests.trySend(Unit)
    }

    private fun updateData(transform: (AppData) -> AppData) {
        _data.update(transform)
        persist()
    }

    private fun updateConversation(id: String, transform: (Conversation) -> Conversation) {
        updateData { data ->
            data.copy(conversations = data.conversations.map {
                if (it.id == id) transform(it) else it
            })
        }
    }

    fun currentPreset(): AgentPreset {
        val settings = _data.value.settings
        return settings.presets.firstOrNull { it.id == _selectedPresetId.value }
            ?: settings.presets.firstOrNull()
            ?: AgentPreset(id = "custom", name = "自定义预设")
    }

    fun newChat() {
        if (_activeId.value == null) {
            _events.tryEmit("已在新会话中")
            return
        }
        if (generationJob?.isActive == true) generationJob?.cancel()
        _activeId.value = null
        val last = _data.value.settings.lastPresetId
        _selectedPresetId.value = _data.value.settings.presets
            .firstOrNull { it.id == last }?.id
            ?: _data.value.settings.presets.firstOrNull()?.id.orEmpty()
    }

    /** direction 为 -1 上移、1 下移；排序结果会直接保存并同步到首页预设列表。 */
    fun movePreset(presetId: String, direction: Int) {
        updateData { data ->
            val list = data.settings.presets.toMutableList()
            val index = list.indexOfFirst { it.id == presetId }
            if (index < 0) return@updateData data
            val target = (index + direction).coerceIn(0, list.lastIndex)
            if (target == index) return@updateData data
            val item = list.removeAt(index)
            list.add(target, item)
            data.copy(settings = data.settings.copy(presets = list))
        }
    }

    fun openConversation(id: String) {
        if (_activeId.value == id) return
        if (generationJob?.isActive == true) generationJob?.cancel()
        _activeId.value = id
        // 旧数据或异常中断时 currentNodeId 可能为空，补成最后一个节点。
        val conv = _data.value.conversations.firstOrNull { it.id == id } ?: return
        if (conv.complexBranching && conv.currentNodeId == null && conv.nodes.isNotEmpty()) {
            updateConversation(id) { it.copy(currentNodeId = it.nodes.maxByOrNull { node -> node.createdAt }?.id) }
        }
    }

    private val _liveUsage = MutableStateFlow<LongArray?>(null)

    /** 本轮请求的 (输入, 输出, 命中缓存) token，用于输入框下方实时显示。 */
    val liveUsage: StateFlow<LongArray?> = _liveUsage

    /** 检查更新 / 下载的源：official、gh-proxy.com、gh-proxy.org。 */
    fun setUpdateSource(source: String) {
        updateData { it.copy(settings = it.settings.copy(updateSource = source)) }
    }

    /** 发送图片前是否压缩（省 token）。 */
    fun setImageCompressionEnabled(enabled: Boolean) {
        updateData { it.copy(settings = it.settings.copy(imageCompressionEnabled = enabled)) }
    }

    fun clearTokenUsage() {
        updateData { it.copy(usage = emptyList()) }
        _events.tryEmit("已清空用量统计")
    }

    /** 按「服务商 + 模型」累加 token 用量。 */
    private fun recordTokenUsage(
        provider: ProviderConfig,
        model: String,
        promptTokens: Long,
        completionTokens: Long,
        cachedTokens: Long
    ) {
        if (promptTokens <= 0 && completionTokens <= 0) return
        val now = System.currentTimeMillis()
        updateData { data ->
            val existing = data.usage.firstOrNull { it.providerId == provider.id && it.model == model }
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
            val rest = data.usage.filterNot { it.providerId == provider.id && it.model == model }
            data.copy(usage = (rest + merged).sortedByDescending { it.totalTokens })
        }
    }

    fun selectPreset(id: String) {
        if (_activeId.value != null) {
            _events.tryEmit("预设只在新对话开始时注入，请先新建对话")
            return
        }
        val preset = _data.value.settings.presets.firstOrNull { it.id == id } ?: return
        _selectedPresetId.value = id
        updateData { it.copy(settings = it.settings.copy(lastPresetId = preset.id)) }
    }

    fun updatePreset(preset: AgentPreset) {
        updateData { data ->
            data.copy(settings = data.settings.copy(
                presets = data.settings.presets.map { if (it.id == preset.id) preset else it }
            ))
        }
    }

    fun addPreset(preset: AgentPreset) {
        val created = preset.copy(
            id = "custom-${UUID.randomUUID()}",
            name = preset.name.trim().ifBlank { "自定义预设" },
            builtIn = false,
            icon = preset.icon.ifBlank { "custom" }
        )
        updateData { data ->
            data.copy(settings = data.settings.copy(
                presets = data.settings.presets + created,
                lastPresetId = created.id
            ))
        }
        if (_activeId.value == null) _selectedPresetId.value = created.id
    }

    /** 导入的预设一律作为新的自定义预设追加，并自动处理重名。 */
    fun importPresets(presets: List<AgentPreset>) {
        if (presets.isEmpty()) return
        val used = _data.value.settings.presets.map { it.name }.toMutableSet()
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
        updateData { data ->
            data.copy(settings = data.settings.copy(presets = data.settings.presets + created))
        }
        _events.tryEmit("已导入 ${created.size} 个预设")
    }

    fun deletePreset(presetId: String) {
        val target = _data.value.settings.presets.firstOrNull { it.id == presetId } ?: return
        if (target.builtIn) return
        val remaining = _data.value.settings.presets.filterNot { it.id == presetId }
        val fallbackId = remaining.firstOrNull()?.id.orEmpty()
        updateData { data ->
            data.copy(settings = data.settings.copy(
                presets = remaining,
                lastPresetId = if (data.settings.lastPresetId == presetId) {
                    fallbackId
                } else {
                    data.settings.lastPresetId
                }
            ))
        }
        if (_selectedPresetId.value == presetId) {
            _selectedPresetId.value = fallbackId
        }
    }

    fun resetPresetToDefault(presetId: String) {
        val defaults = com.smath.app.data.DEFAULT_PRESETS
        val original = defaults.firstOrNull { it.id == presetId } ?: return
        updatePreset(original)
    }

    fun send(
        text: String,
        imagePaths: List<String>,
        contextRefs: List<ContextReference> = emptyList()
    ) {
        val clean = text.trim()
        if (clean.isEmpty() && imagePaths.isEmpty()) return
        if (generationJob?.isActive == true) {
            _events.tryEmit("正在回答中，请稍候或先停止生成")
            return
        }
        var conv = _activeId.value?.let { id -> _data.value.conversations.firstOrNull { it.id == id } }
        if (conv == null) {
            val preset = currentPreset()
            conv = Conversation(
                id = UUID.randomUUID().toString(),
                title = makeTitle(clean, imagePaths.isNotEmpty()),
                systemPrompt = buildSystemPrompt(
                    preset = preset,
                    globalPrompt = _data.value.settings.globalPrompt,
                    drawingEnabled = _data.value.settings.drawingAgentEnabled,
                    calculatorEnabled = _data.value.settings.calculatorAgentEnabled,
                    linearAlgebraEnabled = _data.value.settings.linearAlgebraAgentEnabled,
                    leanEnabled = _data.value.settings.leanAgentEnabled
                ),
                presetId = preset.id,
                presetName = preset.name,
                stageLabel = if (preset.stage == Stage.NONE) "" else preset.stage.label,
                styles = preset.effectiveStyles.map { it.label },
                messages = emptyList(),
                complexBranching = _branchMode.value
            )
            val created = conv
            updateData { data ->
                data.copy(
                    conversations = listOf(created) + data.conversations,
                    settings = data.settings.copy(lastPresetId = preset.id)
                )
            }
            _activeId.value = created.id
            _selectedPresetId.value = preset.id
            conv = created
        }
        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            role = "user",
            content = clean,
            imagePaths = imagePaths,
            contextRefs = contextRefs
        )
        val firstUser = conv.messages.none { it.role == "user" }
        updateConversation(conv.id) { current ->
            current.copy(
                title = if (firstUser) makeTitle(clean, imagePaths.isNotEmpty()) else current.title,
                messages = current.messages + userMessage,
                updatedAt = System.currentTimeMillis()
            )
        }
        startGeneration(conv.id)
    }

    private fun makeTitle(text: String, hasImages: Boolean): String {
        val base = text.replace(Regex("\\s+"), " ").trim()
        return when {
            base.isNotEmpty() -> base.take(24)
            hasImages -> "图片对话"
            else -> "新对话"
        }
    }

    private fun startGeneration(conversationId: String) {
        val conversation = _data.value.conversations.firstOrNull { it.id == conversationId } ?: return
        val settings = _data.value.settings
        val provider = settings.providers.firstOrNull { it.id == settings.activeProviderId }
        val model = settings.activeModel.ifBlank { provider?.displayModel.orEmpty() }
        generationToken += 1
        val token = generationToken
        val messageId = UUID.randomUUID().toString()
        val startedAt = SystemClock.elapsedRealtime()
        _liveUsage.value = null

        generationJob = viewModelScope.launch {
            SmathAppContext.get()?.let { GenerationService.start(it, conversation.title) }
            val content = StringBuilder()
            val reasoning = StringBuilder()
            var lastPublish = 0L
            var firstContentAt = 0L
            var citations = emptyList<com.smath.app.data.Citation>()
            var searchNotice: String? = null
            var phase = "正在思考"
            var toolEvents = emptyList<ToolEvent>()

            fun publish(force: Boolean = false) {
                val now = SystemClock.elapsedRealtime()
                if (!force && now - lastPublish < 55) return
                lastPublish = now
                if (token != generationToken) return
                _streaming.value = StreamingMessage(
                    conversationId = conversationId,
                    messageId = messageId,
                    content = content.toString(),
                    reasoning = reasoning.toString(),
                    phase = phase,
                    startedAt = startedAt,
                    searchNotice = searchNotice,
                    toolEvents = toolEvents
                )
            }

            publish(true)
            // 复杂分支对话：只把当前节点路径（或多父节点的全部上游）作为上下文。
            // 声明在 try 外，取消/异常分支也要用它挂节点。
            val roundUser = conversation.messages.lastOrNull { it.role == "user" }
            val branchParents = if (conversation.complexBranching) {
                conversation.pendingParentIds.ifEmpty { listOfNotNull(conversation.currentNodeId) }
            } else {
                emptyList()
            }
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
                    phase = "正在联网搜索"
                    publish(true)
                    val query = conversation.messages.lastOrNull { it.role == "user" }?.content.orEmpty()
                        .ifBlank { "图片内容" }
                    val searchKey = settings.searchApiKey.ifBlank {
                        settings.providers.firstOrNull { it.id == "deepseek" }?.apiKey.orEmpty()
                    }
                    try {
                        val outcome = api.search(query, searchKey, settings.searchCount)
                        citations = outcome.citations
                        searchNotice = "已联网搜索 · ${outcome.citations.size} 个来源"
                    } catch (e: ApiCallException) {
                        searchNotice = "联网搜索未完成：${e.info.label}。已改为直接回答。"
                    }
                    phase = "正在思考"
                    publish(true)
                }
                // 复杂分支对话：只把当前节点路径（或多父节点的全部上游）作为上下文。
                val history = if (conversation.complexBranching) {
                    branchHistory(conversation, branchParents)
                        .filter {
                            it.role == "user" ||
                                (it.role == "assistant" && it.error == null && it.content.isNotBlank())
                        }
                } else {
                    conversation.messages.filter {
                        it.role == "user" || (it.role == "assistant" && it.error == null && it.content.isNotBlank())
                    }
                }
                val searchContext = if (citations.isNotEmpty()) {
                    val outcome = com.smath.app.api.SearchOutcome(
                        conversation.messages.lastOrNull { it.role == "user" }?.content.orEmpty(),
                        citations
                    )
                    buildSearchContext(outcome)
                } else ""
                val topology = if (conversation.complexBranching && branchParents.size >= 2) {
                    branchTopologyText(conversation, branchParents)
                } else {
                    ""
                }
                val system = listOf(conversation.systemPrompt, topology, searchContext)
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                val isFirstExchange = conversation.messages.count { it.role == "user" } == 1

                var finishReason: String? = null
                var continuation = 0
                // 多步调用：工具往返用的额外消息（上一轮的部分回答 + 工具执行结果）。
                val toolHistory = mutableListOf<ChatMessage>()
                var toolRounds = 0
                var toolCalls = 0
                // 正文与思考各自记录扫描游标：模型可以在任何一处调用工具。
                var contentScannedUpTo = 0
                var reasoningScannedUpTo = 0
                var lastPromptTokens = 0L
                var lastCompletionTokens = 0L
                var lastCachedTokens = 0L
                while (true) {
                    continuation = 0
                    // 内层循环处理“输出被长度上限截断后自动续写”。
                    while (true) {
                        val requestHistory = if (continuation == 0) {
                            history + toolHistory
                        } else {
                            history + toolHistory + listOf(
                                ChatMessage(
                                    id = "$messageId-continued-$continuation",
                                    role = "assistant",
                                    content = content.toString()
                                ),
                                ChatMessage(
                                    id = "$messageId-continue-request-$continuation",
                                    role = "user",
                                    content = "你上一条回答在句子中间被输出长度上限截断了。请紧接截断处继续写，不要重复已经输出的内容，也不要重新开头或总结。"
                                )
                            )
                        }
                        finishReason = null
                        api.streamChat(
                            provider = provider,
                            model = model,
                            systemPrompt = system,
                            messages = requestHistory,
                            thinkingLevel = settings.thinking,
                            imageCompression = settings.imageCompressionEnabled,
                            onReasoning = { chunk ->
                                if (token == generationToken) {
                                    reasoning.append(chunk)
                                    publish()
                                }
                            },
                            onContent = { chunk ->
                                if (token == generationToken) {
                                    if (firstContentAt == 0L) firstContentAt = SystemClock.elapsedRealtime()
                                    phase = "正在回答"
                                    content.append(chunk)
                                    publish()
                                }
                            },
                            onCitations = { list ->
                                if (token == generationToken) {
                                    citations = (citations + list).distinctBy { it.url }
                                    publish(true)
                                }
                            },
                            onUsage = { prompt, completion, cached ->
                                if (token == generationToken) {
                                    lastPromptTokens = prompt
                                    lastCompletionTokens = completion
                                    lastCachedTokens = cached
                                    _liveUsage.value = longArrayOf(prompt, completion, cached)
                                    recordTokenUsage(provider, model, prompt, completion, cached)
                                }
                            },
                            onFinish = { reason -> finishReason = reason }
                        )
                        if (finishReason != "length" || content.isBlank() || continuation >= 2) break
                        continuation += 1
                        if (!content.endsWith("\n")) content.append("\n")
                        phase = "正在继续回答"
                        publish(true)
                    }

                    // 模型可能在本轮里调用了工具（正文、思考里都算）：本地执行后把结果回灌，再请求下一轮。
                    val leanConfig = LeanClient.LeanConfig(
                        baseUrl = settings.leanServerUrl,
                        apiKey = settings.leanApiKey
                    )
                    val contentScan = ToolRunner.scanAsync(
                        content = content.toString(),
                        fromIndex = contentScannedUpTo,
                        drawingCanvasSize = settings.drawingCanvasSize,
                        lean = leanConfig
                    )
                    contentScannedUpTo = contentScan.nextIndex
                    val reasoningScan = ToolRunner.scanAsync(
                        content = reasoning.toString(),
                        fromIndex = reasoningScannedUpTo,
                        drawingCanvasSize = settings.drawingCanvasSize,
                        lean = leanConfig
                    )
                    reasoningScannedUpTo = reasoningScan.nextIndex
                    val executions = contentScan.executions + reasoningScan.executions
                    if (executions.isEmpty() || toolRounds >= ToolRunner.MAX_TOOL_ROUNDS) break
                    toolRounds += 1
                    toolCalls += executions.size
                    toolEvents = toolEvents + executions.map { exec ->
                        ToolEvent(
                            kind = exec.kind,
                            label = when (exec.kind) {
                                ToolRunner.KIND_CALC -> "计算器"
                                ToolRunner.KIND_PAINT -> "绘图"
                                ToolRunner.KIND_LINALG -> "线性代数"
                                else -> "Lean 编译"
                            },
                            detail = exec.source.lineSequence()
                                .firstOrNull { it.isNotBlank() }
                                ?.trim()
                                ?.take(80)
                                .orEmpty(),
                            ok = exec.ok
                        )
                    }
                    phase = if (toolRounds == 1) "正在执行工具" else "正在执行工具（第 $toolRounds 次）"
                    publish(true)
                    if (!content.endsWith("\n")) content.append("\n")
                    val partial = content.toString().ifBlank { "（本轮在思考里调用了工具，还没有写正文）" }
                    toolHistory += ChatMessage(
                        id = "$messageId-tool-call-$toolRounds",
                        role = "assistant",
                        content = partial
                    )
                    toolHistory += ChatMessage(
                        id = "$messageId-tool-result-$toolRounds",
                        role = "user",
                        content = ToolRunner.resultMessage(executions)
                    )
                    phase = "正在继续回答"
                    publish(true)
                }
                val finalContent = content.toString()
                val finalReasoning = reasoning.toString()
                // 时间统计口径：整个输出过程（含思考、工具执行、续写）的总耗时。
                val elapsedMs = SystemClock.elapsedRealtime() - startedAt
                val notice = buildList {
                    searchNotice?.let(::add)
                    if (toolCalls > 0) add("已调用工具 $toolCalls 次 · $toolRounds 轮")
                    if (finishReason == "length") {
                        add(if (continuation > 0) "已自动续写 $continuation 次，输出仍达到长度上限" else "输出达到长度上限，内容可能不完整")
                    }
                }.joinToString(" · ").ifBlank { null }
                appendAssistant(
                    conversationId = conversationId,
                    ChatMessage(
                        id = messageId,
                        role = "assistant",
                        content = finalContent.ifBlank { "（模型没有返回内容，请重试。）" },
                        reasoning = finalReasoning,
                        thinkingMs = elapsedMs,
                        citations = citations,
                        notice = notice
                    )
                )
                if (conversation.complexBranching && token == generationToken) {
                    attachBranchNode(
                        conversationId = conversationId,
                        userMessage = roundUser,
                        assistantMessageId = messageId,
                        answer = finalContent,
                        parents = branchParents
                    )
                }
                if (isFirstExchange && finalContent.isNotBlank() && token == generationToken) {
                    generateConversationTitle(
                        conversationId = conversationId,
                        provider = provider,
                        model = model,
                        userText = conversation.messages.lastOrNull { it.role == "user" }?.content.orEmpty(),
                        assistantText = finalContent
                    )
                }
                if (token == generationToken && lastPromptTokens > 0) {
                    updateConversation(conversationId) {
                        it.copy(
                            lastPromptTokens = lastPromptTokens,
                            lastCachedTokens = lastCachedTokens,
                            lastCompletionTokens = lastCompletionTokens
                        )
                    }
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    if (token == generationToken) {
                        val finalContent = content.toString()
                        appendAssistant(
                            conversationId = conversationId,
                            ChatMessage(
                                id = messageId,
                                role = "assistant",
                                content = finalContent.ifBlank { "（已停止生成）" },
                                reasoning = reasoning.toString(),
                                citations = citations,
                                notice = if (finalContent.isNotBlank()) "已停止生成" else null
                            )
                        )
                        if (conversation.complexBranching) {
                            attachBranchNode(
                                conversationId = conversationId,
                                userMessage = roundUser,
                                assistantMessageId = messageId,
                                answer = finalContent,
                                parents = branchParents
                            )
                        }
                    }
                }
                throw e
            } catch (e: ApiCallException) {
                if (token == generationToken) {
                    appendAssistant(
                        conversationId = conversationId,
                        ChatMessage(
                            id = messageId,
                            role = "assistant",
                            content = content.toString(),
                            reasoning = reasoning.toString(),
                            citations = citations,
                            error = e.info,
                            notice = searchNotice
                        )
                    )
                }
            } catch (t: Throwable) {
                if (token == generationToken) {
                    appendAssistant(
                        conversationId = conversationId,
                        ChatMessage(
                            id = messageId,
                            role = "assistant",
                            content = content.toString(),
                            reasoning = reasoning.toString(),
                            citations = citations,
                            error = ApiErrorCatalog.fromThrowable(t),
                            notice = searchNotice
                        )
                    )
                }
            } finally {
                if (token == generationToken) {
                    _streaming.value = null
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
            // 用户可能在标题生成期间手动改名；titleGenerated 为 true 时不覆盖。
            updateConversation(conversationId) { conv ->
                if (conv.titleGenerated) conv
                else conv.copy(title = title, titleGenerated = true)
            }
        }
    }

    private fun cleanGeneratedTitle(raw: String): String {
        var title = raw.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        title = title.removePrefix("标题：").removePrefix("标题:").trim()
        title = title.trim('"', '\'', '“', '”', '「', '」', '《', '》', '。', '.', ' ')
        return title.replace(Regex("\\s+"), " ").take(24)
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
        val conv = _activeId.value?.let { id -> _data.value.conversations.firstOrNull { it.id == id } } ?: return
        if (generationJob?.isActive == true) {
            _events.tryEmit("正在回答中，请稍候或先停止生成")
            return
        }
        val lastAssistant = conv.messages.indexOfLast { it.isAssistant }
        val kept = if (lastAssistant >= 0) conv.messages.take(lastAssistant) else conv.messages
        if (kept.none { it.role == "user" }) return
        updateConversation(conv.id) {
            it.copy(messages = kept, updatedAt = System.currentTimeMillis())
        }
        startGeneration(conv.id)
    }

    /**
     * 修改某条用户消息后重新生成：截断该消息之后的所有内容，用新文本重新提问。
     * 图片与 @ 上下文引用保持不变。
     */
    fun editUserMessage(messageId: String, newText: String) {
        val conv = _activeId.value?.let { id -> _data.value.conversations.firstOrNull { it.id == id } } ?: return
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
        updateConversation(conv.id) {
            it.copy(
                messages = kept,
                title = if (it.titleGenerated) it.title else makeTitle(clean, edited.imagePaths.isNotEmpty()),
                updatedAt = System.currentTimeMillis()
            )
        }
        startGeneration(conv.id)
    }

    fun setWebSearch(enabled: Boolean) {
        updateData { it.copy(settings = it.settings.copy(webSearchByDefault = enabled)) }
    }

    fun setListMode(mode: ListMode) {
        updateData { it.copy(settings = it.settings.copy(listMode = mode)) }
    }

    fun setThinkingLevel(level: ThinkingLevel) {
        updateData { it.copy(settings = it.settings.copy(thinkingLevel = level)) }
    }

    fun setDarkMode(mode: String) {
        val safe = mode.takeIf { it in listOf("system", "light", "dark") } ?: "system"
        updateData { it.copy(settings = it.settings.copy(darkMode = safe)) }
    }

    fun setScreenshotEnabled(enabled: Boolean) {
        updateData { it.copy(settings = it.settings.copy(screenshotEnabled = enabled)) }
    }

    fun setGlobalPrompt(prompt: String) {
        val clean = prompt.trim().ifBlank { BASE_AGENT_PROMPT }
        updateData { it.copy(settings = it.settings.copy(globalPrompt = clean)) }
    }

    fun setDrawingAgentEnabled(enabled: Boolean) {
        updateData { it.copy(settings = it.settings.copy(drawingAgentEnabled = enabled)) }
    }

    fun setCalculatorAgentEnabled(enabled: Boolean) {
        updateData { it.copy(settings = it.settings.copy(calculatorAgentEnabled = enabled)) }
    }

    fun setLinearAlgebraAgentEnabled(enabled: Boolean) {
        updateData { it.copy(settings = it.settings.copy(linearAlgebraAgentEnabled = enabled)) }
    }

    fun setAutoFollowStreaming(enabled: Boolean) {
        updateData { it.copy(settings = it.settings.copy(autoFollowStreaming = enabled)) }
    }

    /** lean 编译 Agent 只有在服务地址与 Key 都填好后才允许开启。 */
    fun setLeanAgentEnabled(enabled: Boolean) {
        if (enabled) {
            val settings = _data.value.settings
            if (settings.leanServerUrl.isBlank() || settings.leanApiKey.isBlank()) {
                _events.tryEmit("请先填写 lean 服务地址和 Key，再开启 lean 编译 Agent")
                return
            }
        }
        updateData { it.copy(settings = it.settings.copy(leanAgentEnabled = enabled)) }
    }

    fun setLeanServerUrl(url: String) {
        val clean = LeanClient.normalizeBaseUrl(url)
        val disable = clean.isBlank()
        updateData {
            it.copy(
                settings = it.settings.copy(
                    leanServerUrl = clean,
                    leanAgentEnabled = if (disable) false else it.settings.leanAgentEnabled
                )
            )
        }
    }

    fun setLeanApiKey(key: String) {
        val clean = key.trim()
        updateData {
            it.copy(
                settings = it.settings.copy(
                    leanApiKey = clean,
                    leanAgentEnabled = if (clean.isEmpty()) false else it.settings.leanAgentEnabled
                )
            )
        }
    }

    /** 设置页「测试连接」：带上当前配置打一次 /health。 */
    fun testLeanConnection() {
        val settings = _data.value.settings
        val config = LeanClient.LeanConfig(settings.leanServerUrl, settings.leanApiKey)
        viewModelScope.launch {
            val result = LeanClient.ping(config)
            _events.tryEmit(result.summary)
        }
    }

    fun setDrawingCanvasSize(size: Int) {
        val safe = size.coerceIn(320, 1600)
        updateData { it.copy(settings = it.settings.copy(drawingCanvasSize = safe)) }
    }

    fun createFolder(name: String): String? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val existing = _data.value.folders.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        if (existing != null) return existing.id
        val folder = ConversationFolder(
            id = UUID.randomUUID().toString(),
            name = clean.take(24),
            sortOrder = _data.value.folders.size
        )
        updateData { it.copy(folders = it.folders + folder) }
        return folder.id
    }

    fun renameFolder(folderId: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        updateData { data ->
            data.copy(folders = data.folders.map {
                if (it.id == folderId) it.copy(name = clean.take(24)) else it
            })
        }
    }

    fun deleteFolder(folderId: String) {
        updateData { data ->
            data.copy(
                folders = data.folders.filterNot { it.id == folderId },
                conversations = data.conversations.map {
                    if (it.folderId == folderId) it.copy(folderId = null) else it
                }
            )
        }
    }

    fun moveConversation(conversationId: String, folderId: String?) {
        updateConversation(conversationId) { it.copy(folderId = folderId) }
    }

    fun togglePinned(conversationId: String) {
        updateConversation(conversationId) { it.copy(pinned = !it.pinned) }
    }

    fun renameConversation(conversationId: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        updateConversation(conversationId) {
            it.copy(title = clean.take(40), titleGenerated = true)
        }
    }

    fun deleteConversation(conversationId: String) {
        if (_activeId.value == conversationId) {
            if (generationJob?.isActive == true) generationJob?.cancel()
            _activeId.value = null
        }
        updateData { data -> data.copy(conversations = data.conversations.filterNot { it.id == conversationId }) }
    }

    fun updateProvider(provider: ProviderConfig) {
        updateData { data ->
            val isActive = data.settings.activeProviderId == provider.id
            var model = data.settings.activeModel
            if (isActive) {
                model = if (provider.models.contains(model)) model else provider.displayModel
            }
            data.copy(settings = data.settings.copy(
                providers = data.settings.providers.map { if (it.id == provider.id) provider else it },
                activeModel = model
            ))
        }
    }

    /**
     * 新建服务商。以前这里直接把 name / baseUrl / 模型写成示例值塞进输入框，
     * 用户得先删掉 "https://api.example.com/v1" 才能填自己的地址——现在只写入
     * 用户真正填过的内容，示例值退到 placeholder。
     */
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
            colorIndex = _data.value.settings.providers.size
        )
        updateData { it.copy(settings = it.settings.copy(providers = it.settings.providers + provider)) }
        return provider.id
    }

    /**
     * 从服务商拉取可用模型列表（GET {baseUrl}/models）。
     * 失败不抛异常，把原因回传给界面显示，用户可以继续手动填模型名。
     */
    suspend fun fetchRemoteModels(
        baseUrl: String,
        apiKey: String,
        kind: String = "custom"
    ): RemoteModelsResult = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl)
        if (url.isBlank()) {
            return@withContext RemoteModelsResult(error = "请先填写 Base URL")
        }
        try {
            val models = api.listModels(
                ProviderConfig(
                    id = "probe",
                    name = "probe",
                    baseUrl = url,
                    apiKey = apiKey.trim(),
                    kind = kind
                )
            )
            if (models.isEmpty()) {
                RemoteModelsResult(error = "服务商没有返回任何模型，可以手动填写")
            } else {
                RemoteModelsResult(models = models)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiCallException) {
            RemoteModelsResult(error = e.info.summary.ifBlank { e.info.label })
        } catch (e: Throwable) {
            RemoteModelsResult(error = e.message ?: "获取模型列表失败")
        }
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
        val settings = _data.value.settings
        if (settings.providers.size <= 1) return
        val remaining = settings.providers.filterNot { it.id == providerId }
        val active = if (settings.activeProviderId == providerId) remaining.first() else null
        updateData {
            it.copy(settings = it.settings.copy(
                providers = remaining,
                activeProviderId = active?.id ?: settings.activeProviderId,
                activeModel = active?.displayModel ?: settings.activeModel
            ))
        }
    }

    fun setActiveProvider(providerId: String) {
        val provider = _data.value.settings.providers.firstOrNull { it.id == providerId } ?: return
        updateData { it.copy(settings = it.settings.copy(
            activeProviderId = provider.id,
            activeModel = provider.displayModel
        )) }
    }

    fun setActiveModel(model: String) {
        updateData { it.copy(settings = it.settings.copy(activeModel = model)) }
    }

    fun setSearchKey(key: String) {
        updateData { it.copy(settings = it.settings.copy(searchApiKey = key)) }
    }

    fun setSearchCount(count: Int) {
        updateData { it.copy(settings = it.settings.copy(searchCount = count.coerceIn(1, 20))) }
    }

    fun organizeWithAi() {
        if (_organize.value.running) return
        val data = _data.value
        if (data.conversations.isEmpty()) {
            _organize.value = OrganizeUiState(error = "还没有可以整理的会话。")
            return
        }
        val settings = data.settings
        val provider = settings.providers.firstOrNull { it.id == settings.activeProviderId }
        if (provider == null) {
            _organize.value = OrganizeUiState(error = "请先在设置中选择一个模型服务商。")
            return
        }
        _organize.value = OrganizeUiState(running = true)
        organizeJob?.cancel()
        organizeJob = viewModelScope.launch {
            try {
                val titles = data.conversations.take(200).joinToString("\n") { conv ->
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
                val plan = parseOrganizePlan(builder.toString(), data.conversations.map { it.id }.toSet())
                if (plan.isEmpty()) {
                    _organize.value = OrganizeUiState(error = "AI 返回的内容不是可识别的整理方案，请重试。")
                    return@launch
                }
                applyOrganizePlan(plan)
                _organize.value = OrganizeUiState(
                    result = "已整理为 ${plan.size} 个文件夹"
                )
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
        updateData { data ->
            data.copy(
                folders = newFolders,
                conversations = data.conversations.map {
                    it.copy(folderId = convFolder[it.id])
                }
            )
        }
    }

    fun clearOrganizeState() {
        _organize.value = OrganizeUiState()
    }

    // ---------------- 复杂分支对话 ----------------

    /** 新会话是否开启「复杂分支对话」；已进入会话后不能改。 */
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
        if (!conversation.complexBranching || conversation.nodes.isEmpty()) return conversation.messages
        val allowed = ancestors(conversation.nodes, listOfNotNull(conversation.currentNodeId))
            .flatMap { node ->
                listOfNotNull(
                    node.userMessageId.ifBlank { null },
                    node.assistantMessageId.ifBlank { null }
                )
            }
            .toHashSet()
        // 还没挂到任何节点上的最后一条提问（正在等回答）也要显示；
        // 已经挂了节点的提问属于别的分支，不能漏进当前视图。
        val attachedUserIds = conversation.nodes.map { it.userMessageId }.toHashSet()
        val pendingUser = conversation.messages.lastOrNull { it.role == "user" && it.id !in attachedUserIds }
        return conversation.messages.filter { it.id in allowed || (pendingUser != null && it.id == pendingUser.id) }
    }

    /** 从给定根节点沿 parentIds 向上回溯，返回全部祖先（含根），按时间升序。 */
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
        val lastUser = conversation.messages.lastOrNull { it.role == "user" }
        return conversation.messages.filter { it.id in ids || (lastUser != null && it.id == lastUser.id) }
    }

    /** 合并分支时把拓扑关系也写进上下文，模型才知道这些内容分别来自哪条线。 */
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

    /** 一轮问答结束后登记成节点；同一轮重复生成时更新而不是新增。 */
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

    /** 自动布局：按层分 y、按叶子分 x，用户拖过的节点保持原位。 */
    /**
     * 按层级重新排布节点。返回 null 表示这张图目前排不了（存在环），调用方应放弃并提示用户。
     *
     * 规则：
     * 1. 深度 = 最长路径深度（0 起），同一深度的节点落在同一行，按创建顺序从左到右。
     * 2. 普通合并（两个同一行的节点汇合）：新节点落在下一行，横向位置由同层顺序自然决定。
     * 3. 「回卷合并」（把一个非末端节点与它自己下游的某个节点合并，例如 1-2-3-4 再把 2 和 4 合并）：
     *    深度演算会退化成一条直线，所以这类节点改为落在**最深的那个父节点所在行**，并排到该行最右侧，
     *    这样图上看得出它是从两条线拉过来的分叉，而不是链的延续。
     */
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

        // 回卷合并检测：某个父亲是另一个父亲的祖先，说明这条边跨过了已有的下游链路。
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
            // 被回卷合并影响的下游节点，深度需要重新按「父节点深度 +1」放宽。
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
            // 先给普通节点按创建顺序排成一行
            var column = 0f
            ids.filter { it !in wrapped }.forEach { id ->
                xs[id] = column
                column += NODE_X_GAP
            }
            // 回卷合并的节点贴在自己最深父节点的右侧，尽量少占横向空间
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

    /** 选中节点后，下一条提问会以它们为父节点开启新分支（1 个＝从该节点续写新分支，多个＝合并上游）。 */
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

    /** 一次性写回多个节点的位置（拖动一个节点时它的下游子树会一起移动）。 */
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

    /** 一键整理画布：丢掉手工位置，按层级重新排布，让分支不重叠。 */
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

    /** 该节点及其全部下游节点 id（删除前用于提示会一起删掉多少）。 */
    fun branchDownstreamIds(nodeId: String): List<String> {
        val conv = activeConversation.value ?: return emptyList()
        val children = mutableMapOf<String, MutableList<String>>()
        conv.nodes.forEach { node -> node.parentIds.forEach { parent -> children.getOrPut(parent) { mutableListOf() } += node.id } }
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

    /** 跳到某个节点继续对话（下游内容会重新变成“当前分支”）。 */
    fun jumpToBranchNode(nodeId: String) {
        val conv = activeConversation.value ?: return
        if (conv.nodes.none { it.id == nodeId }) return
        updateConversation(conv.id) { it.copy(currentNodeId = nodeId, pendingParentIds = emptyList()) }
    }

    fun dismissEvent() {}
}