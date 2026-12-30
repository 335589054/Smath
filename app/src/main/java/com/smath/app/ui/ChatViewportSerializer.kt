package com.smath.app.ui

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.smath.app.agent.LinearAlgebraTool
import com.smath.app.agent.PaintCommand
import com.smath.app.agent.PaintDocument
import com.smath.app.agent.evalMath
import com.smath.app.agent.formatComplex
import com.smath.app.agent.parsePaint
import com.smath.app.data.ChatMessage
import com.smath.app.data.ToolCallRecord
import com.smath.app.util.FileAttachmentUtils
import com.smath.app.util.TimeUtils
import java.net.URLEncoder

/**
 * 将会话消息与流式状态序列化为单 WebView 视口所需的紧凑 JSON 载荷。
 *
 * - 全部数学/符号计算（Calculator、LinearAlgebraTool）与绘图语法解析（parsePaint）
 *   在 Kotlin 侧完成并做有界 LRU 缓存，保证与原版 100% 语义一致且零重复解析。
 * - 纯 JVM 可运行，便于直接编写单元测试校验分段与序列化行为。
 */
internal object ChatViewportSerializer {
    private val gson = Gson()
    private val prettyGson = GsonBuilder().setPrettyPrinting().create()

    private val specialBlockRegex = Regex(
        """\[\$\$(paint|calc|linalg)_start\$\$\]([\s\S]*?)(?:\[\$\$\1_end\$\$\]|$)"""
    )

    private val paintCache = lruMap<String, JsonObject>(96)
    private val calcCache = lruMap<String, Pair<String?, String?>>(128)
    private val linalgCache = lruMap<String, Pair<String, String>>(96)
    private val prettyArgsCache = lruMap<String, String>(128)

    private fun <K, V> lruMap(maxSize: Int): MutableMap<K, V> =
        object : LinkedHashMap<K, V>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
                size > maxSize
        }

    fun buildConfigJson(
        dark: Boolean,
        fontScale: Float,
        autoFollowStreaming: Boolean,
        showSearchCitations: Boolean
    ): String {
        val obj = JsonObject().apply {
            addProperty("dark", dark)
            addProperty("fontScale", fontScale)
            addProperty("autoFollowStreaming", autoFollowStreaming)
            addProperty("showSearchCitations", showSearchCitations)
        }
        return gson.toJson(obj)
    }

    fun buildMessagesPayloadJson(
        conversationId: String?,
        messages: List<ChatMessage>,
        compressedUpToMessageId: String?,
        streamingActive: Boolean,
        drawingCanvasSize: Int
    ): String {
        val lastUserId = messages.lastOrNull { it.isUser }?.id
        val lastMessageId = messages.lastOrNull()?.id
        val arr = JsonArray()
        for (message in messages) {
            val canEdit = message.isUser && message.id == lastUserId && !streamingActive
            val canRetry = !message.isUser && message.id == lastMessageId && message.error != null && !streamingActive
            val canRegenerate = !message.isUser && message.id == lastMessageId && !streamingActive
            arr.add(
                serializeMessage(
                    message = message,
                    canEdit = canEdit,
                    canRetry = canRetry,
                    canRegenerate = canRegenerate,
                    drawingCanvasSize = drawingCanvasSize
                )
            )
        }
        val root = JsonObject().apply {
            if (conversationId != null) addProperty("conversationId", conversationId)
            if (compressedUpToMessageId != null) addProperty("compressedUpToMessageId", compressedUpToMessageId)
            add("messages", arr)
        }
        return gson.toJson(root)
    }

    fun buildStreamingPayloadJson(
        streaming: StreamingMessage?,
        drawingCanvasSize: Int
    ): String {
        if (streaming == null) return "null"
        val obj = JsonObject().apply {
            addProperty("messageId", streaming.messageId)
            addProperty("phase", streaming.phase)
            addProperty("reasoning", streaming.reasoning)
            addProperty("elapsedMs", streaming.stats.elapsedMs)
            streaming.searchNotice?.takeIf { it.isNotBlank() }?.let { addProperty("searchNotice", it) }
            if (streaming.toolEvents.isNotEmpty()) {
                val tools = JsonArray()
                for (ev in streaming.toolEvents) {
                    tools.add(
                        serializeToolTrace(
                            id = ev.callId,
                            name = ev.label,
                            label = ev.label,
                            kind = ev.kind,
                            arguments = ev.arguments,
                            result = ev.result,
                            detail = ev.detail,
                            ok = ev.ok,
                            elapsedMs = ev.elapsedMs,
                            running = ev.running,
                            drawingCanvasSize = drawingCanvasSize
                        )
                    )
                }
                add("toolTrace", tools)
            }
            if (streaming.content.isNotBlank()) {
                add("segments", buildSegments(streaming.content, drawingCanvasSize, streaming = true))
            }
        }
        return gson.toJson(obj)
    }

    fun buildPaintDocumentJson(source: String, drawingCanvasSize: Int, complete: Boolean = true): String {
        return gson.toJson(paintDocJsonCached(source, drawingCanvasSize, complete))
    }

    private fun serializeMessage(
        message: ChatMessage,
        canEdit: Boolean,
        canRetry: Boolean,
        canRegenerate: Boolean,
        drawingCanvasSize: Int
    ): JsonObject {
        val timeLabel = TimeUtils.formatRelative(message.createdAt)
        val sig = buildString {
            append(message.id).append('|')
            append(message.role).append('|')
            append(message.content.length).append(':').append(message.content.hashCode()).append('|')
            append(message.reasoning.length).append(':').append(message.reasoning.hashCode()).append('|')
            append(message.thinkingMs).append('|')
            append(message.imagePaths.size).append('|')
            append(message.files.size).append('|')
            append(message.contexts.size).append('|')
            append(message.toolTrace.size).append('|')
            append(message.citations.size).append('|')
            append(message.notice?.hashCode() ?: 0).append('|')
            append(message.error?.hashCode() ?: 0).append('|')
            append(canEdit).append(',').append(canRetry).append(',').append(canRegenerate).append('|')
            append(drawingCanvasSize).append('|').append(timeLabel)
        }
        return JsonObject().apply {
            addProperty("id", message.id)
            addProperty("role", if (message.isUser) "user" else "assistant")
            addProperty("sig", sig)
            addProperty("timeLabel", timeLabel)
            addProperty("content", message.content)
            if (message.isUser) {
                addProperty("canEdit", canEdit)
                if (message.contexts.isNotEmpty()) {
                    val arr = JsonArray()
                    message.contexts.forEach { ref ->
                        arr.add(JsonObject().apply {
                            addProperty("id", ref.id)
                            addProperty("title", ref.title)
                        })
                    }
                    add("contexts", arr)
                }
                if (message.imagePaths.isNotEmpty()) {
                    val arr = JsonArray()
                    message.imagePaths.forEach { path ->
                        arr.add(JsonObject().apply {
                            addProperty("path", path)
                            addProperty("url", localImageUrl(path))
                        })
                    }
                    add("images", arr)
                }
                if (message.files.isNotEmpty()) {
                    val arr = JsonArray()
                    message.files.forEach { file ->
                        arr.add(JsonObject().apply {
                            addProperty("id", file.id)
                            addProperty("name", file.name)
                            addProperty("badge", FileAttachmentUtils.badgeLabel(file.name))
                            addProperty("sizeLabel", FileAttachmentUtils.formatSize(file.sizeBytes))
                            addProperty("truncated", file.truncated)
                        })
                    }
                    add("files", arr)
                }
            } else {
                addProperty("canRetry", canRetry)
                addProperty("canRegenerate", canRegenerate)
                if (message.reasoning.isNotBlank()) {
                    addProperty("reasoning", message.reasoning)
                    addProperty("thinkingMs", message.thinkingMs)
                    if (specialBlockRegex.containsMatchIn(message.reasoning)) {
                        add("reasoningSegments", buildSegments(message.reasoning, drawingCanvasSize, streaming = false))
                    }
                }
                if (message.toolTrace.isNotEmpty()) {
                    val arr = JsonArray()
                    for (rec in message.toolTrace) {
                        arr.add(serializeToolRecord(rec, drawingCanvasSize))
                    }
                    add("toolTrace", arr)
                }
                message.notice?.takeIf { it.isNotBlank() }?.let { addProperty("notice", it) }
                if (message.content.isNotBlank()) {
                    add("segments", buildSegments(message.content, drawingCanvasSize, streaming = false))
                }
                if (message.citations.isNotEmpty()) {
                    val arr = JsonArray()
                    message.citations.forEach { c ->
                        arr.add(JsonObject().apply {
                            addProperty("title", c.title)
                            addProperty("url", c.url)
                            addProperty("site", c.site)
                            addProperty("date", c.date)
                        })
                    }
                    add("citations", arr)
                }
                message.error?.let { err ->
                    add("error", JsonObject().apply {
                        addProperty("code", err.code)
                        addProperty("label", err.label)
                        addProperty("summary", err.summary)
                        addProperty("detail", err.detail)
                        addProperty("raw", err.raw)
                    })
                }
            }
        }
    }

    private fun serializeToolRecord(rec: ToolCallRecord, drawingCanvasSize: Int): JsonObject {
        val detail = rec.result.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return serializeToolTrace(
            id = rec.id,
            name = rec.name,
            label = rec.label,
            kind = rec.kind,
            arguments = rec.arguments,
            result = rec.result,
            detail = detail,
            ok = rec.ok,
            elapsedMs = rec.elapsedMs,
            running = false,
            drawingCanvasSize = drawingCanvasSize
        )
    }

    private fun serializeToolTrace(
        id: String,
        name: String,
        label: String,
        kind: String,
        arguments: String,
        result: String,
        detail: String,
        ok: Boolean,
        elapsedMs: Long,
        running: Boolean,
        drawingCanvasSize: Int
    ): JsonObject {
        val isLean = kind.equals("lean", true) || name.contains("lean", true)
        val isPaint = kind.equals("paint", true) || name.contains("paint", true) || name.contains("draw", true)
        val obj = JsonObject().apply {
            addProperty("id", id)
            addProperty("name", name)
            addProperty("label", label)
            addProperty("kind", kind)
            addProperty("detail", detail)
            addProperty("result", result)
            addProperty("ok", ok)
            addProperty("elapsedMs", elapsedMs)
            addProperty("running", running)
            addProperty("isLean", isLean)
        }
        if (isLean) {
            val code = argumentField(arguments, "code")
            if (!code.isNullOrBlank()) obj.addProperty("leanCode", code)
            if (arguments.isNotBlank()) obj.addProperty("arguments", arguments)
        } else {
            if (isPaint) {
                val commands = argumentField(arguments, "commands")
                if (!commands.isNullOrBlank()) {
                    obj.add("paintDoc", paintDocJsonCached(commands, drawingCanvasSize, complete = !running))
                }
            }
            if (arguments.isNotBlank()) {
                obj.addProperty("prettyArgs", prettyJsonCached(arguments))
            }
        }
        return obj
    }

    internal fun buildSegments(
        markdown: String,
        drawingCanvasSize: Int,
        streaming: Boolean
    ): JsonArray {
        val arr = JsonArray()
        val matches = specialBlockRegex.findAll(markdown).toList()
        if (matches.isEmpty()) {
            arr.add(JsonObject().apply {
                addProperty("type", "markdown")
                addProperty("text", markdown)
            })
            return arr
        }
        var cursor = 0
        for (match in matches) {
            if (match.range.first > cursor) {
                val plain = markdown.substring(cursor, match.range.first).trim()
                if (plain.isNotBlank()) {
                    arr.add(JsonObject().apply {
                        addProperty("type", "markdown")
                        addProperty("text", plain)
                    })
                }
            }
            val kind = match.groupValues[1]
            val body = match.groupValues[2]
            val closingMarker = "[\$\$${kind}_end\$\$]"
            val closed = match.value.trimEnd().endsWith(closingMarker)
            when (kind) {
                "paint" -> {
                    val complete = closed && !streaming
                    arr.add(JsonObject().apply {
                        addProperty("type", "paint")
                        addProperty("source", body)
                        addProperty("closed", closed)
                        if (complete) {
                            add("paintDoc", paintDocJsonCached(body, drawingCanvasSize, complete = true))
                        }
                    })
                }
                "calc" -> {
                    val expr = body.trim()
                    arr.add(JsonObject().apply {
                        addProperty("type", "calc")
                        addProperty("expression", expr)
                        addProperty("closed", closed)
                        if (closed) {
                            val (value, err) = evalCalcCached(expr)
                            if (value != null) addProperty("value", value)
                            if (err != null) addProperty("error", err)
                        }
                    })
                }
                "linalg" -> {
                    val src = body.trim()
                    arr.add(JsonObject().apply {
                        addProperty("type", "linalg")
                        addProperty("closed", closed)
                        if (closed) {
                            val (previewMd, copyText) = evalLinalgCached(src)
                            addProperty("previewMarkdown", previewMd)
                            addProperty("copyText", copyText)
                        }
                    })
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < markdown.length) {
            val tail = markdown.substring(cursor).trim()
            if (tail.isNotBlank()) {
                arr.add(JsonObject().apply {
                    addProperty("type", "markdown")
                    addProperty("text", tail)
                })
            }
        }
        return arr
    }

    private fun paintDocJsonCached(source: String, defaultSize: Int, complete: Boolean): JsonObject {
        val key = "$defaultSize|$complete|${source.hashCode()}|$source"
        synchronized(paintCache) {
            paintCache[key]?.let { return it }
        }
        val doc = parsePaint(source, defaultSize, complete)
        val json = paintDocumentToJson(doc)
        synchronized(paintCache) {
            paintCache[key] = json
        }
        return json
    }

    private fun paintDocumentToJson(doc: PaintDocument): JsonObject {
        val commands = JsonArray()
        for (cmd in doc.commands) {
            when (cmd) {
                is PaintCommand.Axes -> commands.add(JsonObject().apply {
                    addProperty("type", "axes")
                    addProperty("scale", cmd.scale)
                    addProperty("gridStep", cmd.gridStep)
                })
                is PaintCommand.Color -> commands.add(JsonObject().apply {
                    addProperty("type", "color")
                    addProperty("r", cmd.red)
                    addProperty("g", cmd.green)
                    addProperty("b", cmd.blue)
                })
                is PaintCommand.StrokeWidth -> commands.add(JsonObject().apply {
                    addProperty("type", "stroke")
                    addProperty("width", cmd.width)
                })
                is PaintCommand.Text -> commands.add(JsonObject().apply {
                    addProperty("type", "text")
                    addProperty("text", cmd.text)
                    addProperty("x", cmd.x)
                    addProperty("y", cmd.y)
                    addProperty("scale", cmd.scale)
                })
                is PaintCommand.FunctionPlot -> commands.add(JsonObject().apply {
                    addProperty("type", "function")
                    addProperty("expression", cmd.expression)
                    addProperty("scale", cmd.scale)
                })
                is PaintCommand.Parametric -> commands.add(JsonObject().apply {
                    addProperty("type", "param")
                    addProperty("xExpression", cmd.xExpression)
                    addProperty("yExpression", cmd.yExpression)
                    addProperty("tStart", cmd.tStart)
                    addProperty("tEnd", cmd.tEnd)
                    addProperty("samples", cmd.samples)
                    addProperty("scale", cmd.scale)
                })
                is PaintCommand.Line -> commands.add(JsonObject().apply {
                    addProperty("type", "line")
                    addProperty("x1", cmd.x1)
                    addProperty("y1", cmd.y1)
                    addProperty("x2", cmd.x2)
                    addProperty("y2", cmd.y2)
                })
                is PaintCommand.Point -> commands.add(JsonObject().apply {
                    addProperty("type", "point")
                    addProperty("x", cmd.x)
                    addProperty("y", cmd.y)
                })
            }
        }
        val errors = JsonArray()
        doc.errors.forEach { e ->
            errors.add(JsonObject().apply {
                addProperty("line", e.line)
                addProperty("column", e.column)
                addProperty("message", e.message)
            })
        }
        val warnings = JsonArray()
        doc.warnings.forEach { w ->
            warnings.add(JsonObject().apply {
                addProperty("line", w.line)
                addProperty("column", w.column)
                addProperty("message", w.message)
            })
        }
        return JsonObject().apply {
            addProperty("width", doc.width)
            addProperty("height", doc.height)
            add("commands", commands)
            add("errors", errors)
            add("warnings", warnings)
        }
    }

    private fun evalCalcCached(expression: String): Pair<String?, String?> {
        synchronized(calcCache) {
            calcCache[expression]?.let { return it }
        }
        val result = runCatching { formatComplex(evalMath(expression)) }.fold(
            onSuccess = { it to null },
            onFailure = { null to (it.message ?: "无法计算") }
        )
        synchronized(calcCache) {
            calcCache[expression] = result
        }
        return result
    }

    private fun evalLinalgCached(source: String): Pair<String, String> {
        synchronized(linalgCache) {
            linalgCache[source]?.let { return it }
        }
        val results = LinearAlgebraTool.runBlock(source)
        val d = "$"
        val preview = results.joinToString("\n\n") { item ->
            if (item.error != null) {
                "`${item.command}`\n\n> ⚠️ ${item.error}"
            } else {
                val tex = item.latex?.takeIf { it.isNotBlank() }
                if (tex != null) "`${item.command}`\n\n$d$d$tex$d$d"
                else "`${item.command}`\n\n$d$d${item.plain}$d$d"
            }
        }
        val copyText = results.joinToString("\n") { item ->
            if (item.error != null) "${item.command} -> error: ${item.error}"
            else "${item.command} = ${item.plain}"
        }
        val pair = preview to copyText
        synchronized(linalgCache) {
            linalgCache[source] = pair
        }
        return pair
    }

    private fun argumentField(arguments: String, field: String): String? {
        if (arguments.isBlank()) return null
        return runCatching {
            val element = JsonParser.parseString(arguments).asJsonObject.get(field)
            when {
                element == null || element.isJsonNull -> null
                element.isJsonPrimitive -> element.asString
                else -> element.toString()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun prettyJsonCached(arguments: String): String {
        synchronized(prettyArgsCache) {
            prettyArgsCache[arguments]?.let { return it }
        }
        val formatted = runCatching {
            prettyGson.toJson(JsonParser.parseString(arguments))
        }.getOrDefault(arguments)
        synchronized(prettyArgsCache) {
            prettyArgsCache[arguments] = formatted
        }
        return formatted
    }

    private fun localImageUrl(path: String): String =
        "https://smath.local/img?p=${URLEncoder.encode(path, "UTF-8")}"
}
