package com.smath.app.ui

import com.smath.app.agent.LeanClient
import com.smath.app.agent.SandboxFiles
import com.smath.app.agent.ToolRunner
import com.smath.app.api.ChatApi
import com.smath.app.data.AppSettings
import com.smath.app.data.ChatMessage
import com.smath.app.data.Citation
import com.smath.app.data.ProviderConfig
import com.smath.app.data.ToolCallRecord
import com.smath.app.data.TurnStatistics
import java.util.UUID

internal data class NativeEngineState(
    val content: String = "",
    val reasoning: String = "",
    val phase: String = "正在思考",
    val toolEvents: List<ToolEvent> = emptyList(),
    val citations: List<Citation> = emptyList(),
    val stats: TurnStatistics = TurnStatistics(),
    val lastPromptTokens: Long = 0,
    val lastCachedTokens: Long = 0,
    val lastCompletionTokens: Long = 0
)

internal fun ToolEvent.toRecord(): ToolCallRecord = ToolCallRecord(
    id = callId,
    name = when (kind) {
        ToolRunner.KIND_CALC -> "smath_calculate"
        ToolRunner.KIND_PAINT -> "smath_draw"
        ToolRunner.KIND_LINALG -> "smath_linear_algebra"
        ToolRunner.KIND_LEAN -> "smath_lean_check"
        else -> if (kind.startsWith("smath_fs_")) kind else label
    },
    arguments = arguments,
    label = label,
    kind = kind,
    result = result,
    ok = ok,
    elapsedMs = elapsedMs
)

internal data class NativeGenerationResult(
    val content: String,
    val reasoning: String,
    val toolEvents: List<ToolEvent>,
    val citations: List<Citation>,
    val protocolMessages: List<ChatMessage>,
    val stats: TurnStatistics,
    val lastPromptTokens: Long,
    val lastCachedTokens: Long,
    val lastCompletionTokens: Long,
    val finishReason: String?,
    val continuations: Int
)

/**
 * 3.0 原生对话循环：assistant tool_calls → 本地执行 → role=tool → 下一请求。
 * 没有工具轮数或调用次数上限；停止条件只由模型响应、用户取消或真实错误决定。
 */
internal class NativeChatEngine(private val api: ChatApi) {
    suspend fun run(
        provider: ProviderConfig,
        model: String,
        systemPrompt: String,
        history: List<ChatMessage>,
        settings: AppSettings,
        initialCitations: List<Citation>,
        onUsage: (prompt: Long, completion: Long, cached: Long) -> Unit,
        onState: (NativeEngineState) -> Unit
    ): NativeGenerationResult {
        val transcript = history.toMutableList()
        val protocolMessages = mutableListOf<ChatMessage>()
        val visibleContent = StringBuilder()
        val visibleReasoning = StringBuilder()
        val startedAt = System.nanoTime()
        var events = emptyList<ToolEvent>()
        var citations = initialCitations.distinctBy { it.url }
        var requests = 0
        var steps = 0
        var promptTokens = 0L
        var completionTokens = 0L
        var cachedTokens = 0L
        var lastPromptTokens = 0L
        var lastCachedTokens = 0L
        var lastCompletionTokens = 0L
        var finishReason: String? = null
        var continuations = 0
        var phase = "正在思考"
        var lastPublishNanos = 0L

        // 流式文本块按 50ms 窗口节流快照，避免每个 token 都执行 StringBuilder.toString() 产生 O(N^2) 分配；
        // 阶段变更、工具状态、引用、用量与最终完成则 force=true 立即发出。
        fun publish(force: Boolean = false) {
            val now = System.nanoTime()
            if (!force && lastPublishNanos != 0L && now - lastPublishNanos < 50_000_000L) return
            lastPublishNanos = now
            onState(
                NativeEngineState(
                    content = visibleContent.toString(),
                    reasoning = visibleReasoning.toString(),
                    phase = phase,
                    toolEvents = events,
                    citations = citations,
                    stats = TurnStatistics(
                        requests = requests,
                        steps = steps,
                        promptTokens = promptTokens,
                        completionTokens = completionTokens,
                        cachedTokens = cachedTokens,
                        elapsedMs = (now - startedAt) / 1_000_000
                    ),
                    lastPromptTokens = lastPromptTokens,
                    lastCachedTokens = lastCachedTokens,
                    lastCompletionTokens = lastCompletionTokens
                )
            )
        }

        val tools = ToolRunner.nativeTools(
            drawingEnabled = settings.drawingAgentEnabled,
            calculatorEnabled = settings.calculatorAgentEnabled,
            linearAlgebraEnabled = settings.linearAlgebraAgentEnabled,
            leanEnabled = settings.leanAgentEnabled,
            fileEnabled = settings.fileAgentEnabled
        )
        val leanConfig = LeanClient.LeanConfig(settings.leanServerUrl, settings.leanApiKey)
        val sandboxRoot = if (settings.fileAgentEnabled) {
            SandboxFiles.resolveRoot(settings.sandboxPath)
        } else null

        while (true) {
            requests += 1
            steps += 1
            val roundContent = StringBuilder()
            val roundReasoning = StringBuilder()
            finishReason = null
            var usageRecorded = false
            phase = if (requests == 1) "正在思考" else "正在继续回答"
            publish(force = true)

            val response = api.streamChat(
                provider = provider,
                model = model,
                systemPrompt = systemPrompt,
                messages = transcript,
                thinkingLevel = settings.thinking,
                imageCompression = settings.imageCompressionEnabled,
                onReasoning = { chunk ->
                    roundReasoning.append(chunk)
                    visibleReasoning.append(chunk)
                    publish(force = false)
                },
                onContent = { chunk ->
                    roundContent.append(chunk)
                    visibleContent.append(chunk)
                    val changed = phase != "正在回答"
                    phase = "正在回答"
                    publish(force = changed)
                },
                onCitations = { list ->
                    citations = (citations + list).distinctBy { it.url }
                    publish(force = true)
                },
                onUsage = { prompt, completion, cached ->
                    // 每次 HTTP 请求只累计一次；总量包含本轮全部工具往返。
                    if (!usageRecorded) {
                        usageRecorded = true
                        promptTokens += prompt
                        completionTokens += completion
                        cachedTokens += cached
                        lastPromptTokens = prompt
                        lastCachedTokens = cached
                        lastCompletionTokens = completion
                        onUsage(prompt, completion, cached)
                        publish(force = true)
                    }
                },
                onFinish = { finishReason = it },
                tools = tools
            )
            finishReason = response.finishReason ?: finishReason

            // 某些 OpenAI 兼容网关漏发 id；补齐稳定 id，保证 role=tool 能严格配对。
            val calls = response.toolCalls.map { call ->
                if (call.id.isBlank()) call.copy(id = "call_${UUID.randomUUID()}") else call
            }
            if (calls.isNotEmpty()) {
                val assistant = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    content = roundContent.toString(),
                    reasoning = roundReasoning.toString(),
                    toolCalls = calls,
                    internal = true
                )
                transcript += assistant
                protocolMessages += assistant
                if (visibleContent.isNotBlank() && !visibleContent.endsWith("\n")) {
                    visibleContent.append("\n\n")
                }

                for (call in calls) {
                    steps += 1
                    val running = ToolEvent(
                        kind = "native",
                        label = call.name,
                        detail = "正在执行",
                        ok = false,
                        callId = call.id,
                        arguments = call.arguments,
                        running = true
                    )
                    events = events + running
                    phase = "正在执行 ${call.name}"
                    publish(force = true)

                    val execution = ToolRunner.executeNative(
                        call = call,
                        drawingCanvasSize = settings.drawingCanvasSize,
                        lean = leanConfig,
                        sandboxRoot = sandboxRoot
                    )
                    val completed = ToolEvent(
                        kind = execution.kind,
                        label = execution.label,
                        detail = execution.result.lineSequence()
                            .firstOrNull { it.isNotBlank() }?.trim()?.take(120).orEmpty(),
                        ok = execution.ok,
                        callId = execution.callId,
                        arguments = execution.arguments,
                        result = execution.result,
                        elapsedMs = execution.elapsedMs
                    )
                    events = events.map { if (it.callId == call.id) completed else it }
                    val toolMessage = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "tool",
                        content = execution.result,
                        toolCallId = call.id,
                        internal = true
                    )
                    transcript += toolMessage
                    protocolMessages += toolMessage
                    phase = if (execution.ok) "工具执行完成，正在整理结果" else "工具执行失败，正在处理错误"
                    publish(force = true)
                }
                continue
            }

            if (finishReason == "length" && roundContent.isNotBlank()) {
                continuations += 1
                val partial = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "assistant",
                    content = roundContent.toString(),
                    internal = true
                )
                val continueRequest = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "user",
                    content = "上一条回答因输出长度限制被截断。请紧接截断处继续，不要重复、重开开头或总结。",
                    internal = true
                )
                transcript += partial
                transcript += continueRequest
                protocolMessages += partial
                protocolMessages += continueRequest
                if (!visibleContent.endsWith("\n")) visibleContent.append("\n")
                continue
            }
            break
        }

        publish(force = true)
        return NativeGenerationResult(
            content = visibleContent.toString(),
            reasoning = visibleReasoning.toString(),
            toolEvents = events,
            citations = citations,
            protocolMessages = protocolMessages,
            stats = TurnStatistics(
                requests = requests,
                steps = steps,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                cachedTokens = cachedTokens,
                elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            ),
            lastPromptTokens = lastPromptTokens,
            lastCachedTokens = lastCachedTokens,
            lastCompletionTokens = lastCompletionTokens,
            finishReason = finishReason,
            continuations = continuations
        )
    }
}
