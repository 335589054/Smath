package com.smath.app.agent

import com.smath.app.api.NativeToolCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 多步调用里的“工具执行器”。
 *
 * 3.0 主对话通过 [executeNative] 执行 OpenAI 兼容 `tool_calls`，并把结果作为 `role=tool`
 * 消息回灌。下方 [scan] / [scanAsync] 仅保留给旧正文标记与特殊 Agent 的兼容路径；
 * 新主对话不会再扫描正文来触发工具。
 *
 * 工具分两类：
 * - `calc` / `paint` / `linalg`：纯本地计算，[scan] 就能直接跑；
 * - `lean`：要交给电脑上的 lean_server.py，得用 suspend 的 [scanAsync] 并传入 [LeanClient.LeanConfig]。
 */
object ToolRunner {

    const val KIND_PAINT = "paint"
    const val KIND_CALC = "calc"
    const val KIND_LINALG = "linalg"
    const val KIND_LEAN = "lean"

    /** 同步入口没有网络能力，遇到 lean 块只给这个占位结论。 */
    private const val LEAN_NOT_CONFIGURED = "lean 编译工具尚未配置，本次无法使用"

    /** 有 lean 块因为“没配置”失败时追加的提示，去掉它就无法引导用户去设置页。 */
    private const val LEAN_SETUP_HINT =
        "（提示：如果用户希望你使用 lean，请提醒他在设置里配置 lean 编译工具的地址和 Key。）"

    data class Execution(
        val index: Int,
        val kind: String,
        val source: String,
        val summary: String,
        val ok: Boolean
    )

    data class ScanResult(
        val executions: List<Execution>,
        /** 下一次扫描的起点：已执行到的位置，防止同一个块被重复执行。 */
        val nextIndex: Int
    )

    /** 原生 function call 的一次真实执行；arguments 原样保留，供 UI 重放绘图等命令。 */
    data class NativeExecution(
        val callId: String,
        val kind: String,
        val label: String,
        val arguments: String,
        val result: String,
        val ok: Boolean,
        val elapsedMs: Long
    )

    private val blockRegex = Regex(
        """\[\$\$(paint|calc|linalg|lean)_start\$\$\]([\s\S]*?)\[\$\$\1_end\$\$\]"""
    )

    /** 扫描出来的一个工具块；body 只去掉首尾空行，每行的缩进原样保留（lean 对缩进敏感）。 */
    private data class RawBlock(val kind: String, val body: String, val endIndex: Int)

    /** 纯本地执行（不含 lean），模型流式输出结束时用这个。 */
    fun scan(
        content: String,
        fromIndex: Int,
        drawingCanvasSize: Int
    ): ScanResult {
        val (blocks, nextIndex) = findBlocks(content, fromIndex)
        val executions = blocks.mapIndexed { offset, block ->
            executeLocal(offset + 1, block, drawingCanvasSize)
        }
        return ScanResult(executions, nextIndex)
    }

    /**
     * 带 lean 的异步执行入口：顺序与文本中出现顺序一致。
     * `lean` 为 null 或未配置时，lean 块会得到“尚未配置”的失败结论，不影响其它工具。
     */
    suspend fun scanAsync(
        content: String,
        fromIndex: Int,
        drawingCanvasSize: Int,
        lean: LeanClient.LeanConfig?
    ): ScanResult {
        val (blocks, nextIndex) = findBlocks(content, fromIndex)
        val config = lean ?: LeanClient.LeanConfig("", "")
        val executions = blocks.mapIndexed { offset, block ->
            val order = offset + 1
            if (block.kind != KIND_LEAN) {
                executeLocal(order, block, drawingCanvasSize)
            } else {
                val result = LeanClient.check(config, block.body)
                Execution(
                    index = order,
                    kind = KIND_LEAN,
                    source = block.body,
                    summary = result.summary,
                    ok = result.ok
                )
            }
        }
        return ScanResult(executions, nextIndex)
    }

    /** 声明原生工具；空列表表示本次请求不启用工具。 */
    fun nativeTools(
        drawingEnabled: Boolean,
        calculatorEnabled: Boolean,
        linearAlgebraEnabled: Boolean,
        leanEnabled: Boolean,
        fileEnabled: Boolean = false
    ): List<NativeToolSchema> = buildNativeToolSchemas(
        drawingEnabled = drawingEnabled,
        calculatorEnabled = calculatorEnabled,
        linearAlgebraEnabled = linearAlgebraEnabled,
        leanEnabled = leanEnabled,
        fileEnabled = fileEnabled
    )

    /**
     * 执行一个原生 function call。这里只消费 call.arguments，不扫描正文或 reasoning，
     * 也不限制调用轮数；是否继续调用完全由模型的 finish_reason/tool_calls 决定。
     */
    suspend fun executeNative(
        call: NativeToolCall,
        drawingCanvasSize: Int,
        lean: LeanClient.LeanConfig,
        /** 文件 Agent 的沙盒根目录；null 表示未开启文件 Agent。 */
        sandboxRoot: java.io.File? = null
    ): NativeExecution = withContext(Dispatchers.IO) {
        val startedNs = System.nanoTime()
        val kind = when (call.name) {
            NATIVE_CALCULATE -> KIND_CALC
            NATIVE_DRAW -> KIND_PAINT
            NATIVE_LINEAR_ALGEBRA -> KIND_LINALG
            NATIVE_LEAN_CHECK -> KIND_LEAN
            in NATIVE_FS_TOOLS -> call.name
            else -> "unknown"
        }
        val label = when (call.name) {
            NATIVE_CALCULATE -> "数值计算"
            NATIVE_DRAW -> "函数绘图"
            NATIVE_LINEAR_ALGEBRA -> "线性代数"
            NATIVE_LEAN_CHECK -> "Lean 4 检查"
            NATIVE_FS_LIST -> "列出文件"
            NATIVE_FS_READ -> "读取文件"
            NATIVE_FS_WRITE -> "写入文件"
            NATIVE_FS_EDIT -> "修改文件"
            else -> "未知工具"
        }
        var result: String
        var ok = false
        try {
            when (call.name) {
                NATIVE_CALCULATE -> {
                    val args = parseNativeArguments(call.arguments)
                    val execution = runCalculator(0, args.requireNativeString("expression"))
                    result = execution.summary
                    ok = execution.ok
                }
                NATIVE_DRAW -> {
                    val args = parseNativeArguments(call.arguments)
                    val execution = runPainter(
                        order = 0,
                        body = args.requireNativeString("commands"),
                        drawingCanvasSize = drawingCanvasSize
                    )
                    // 用户希望在回答正文里直接看到图：明确告诉模型可以把这段命令再写进正文。
                    result = execution.summary + if (execution.ok) {
                        "\n如需让用户直接在回答里看到这张图，可把上面这段绘图命令用 " +
                            "[${'$'}${'$'}paint_start${'$'}${'$'}] 和 [${'$'}${'$'}paint_end${'$'}${'$'}] " +
                            "各占一行重新包起来写在回答正文中，应用会渲染成图。"
                    } else {
                        ""
                    }
                    ok = execution.ok
                }
                NATIVE_LINEAR_ALGEBRA -> {
                    val args = parseNativeArguments(call.arguments)
                    val execution = runLinearAlgebra(0, args.requireNativeString("commands"))
                    result = execution.summary
                    ok = execution.ok
                }
                NATIVE_LEAN_CHECK -> {
                    val args = parseNativeArguments(call.arguments)
                    val check = LeanClient.check(lean, args.requireNativeString("code"))
                    result = check.raw.ifBlank { check.summary }
                    ok = check.ok
                }
                in NATIVE_FS_TOOLS -> {
                    val root = sandboxRoot ?: throw SandboxFiles.SandboxException(
                        "文件 Agent 未开启。如需读写文件，请提醒用户在「设置 - 特殊 Agent」中开启文件 Agent。"
                    )
                    val args = parseNativeArguments(call.arguments.ifBlank { "{}" })
                    val outcome = when (call.name) {
                        NATIVE_FS_LIST -> SandboxFiles.list(
                            root = root,
                            path = args.optionalNativeString("path"),
                            recursive = args.optionalNativeBoolean("recursive") ?: false
                        )
                        NATIVE_FS_READ -> SandboxFiles.read(
                            root = root,
                            path = args.requireNativeString("path"),
                            startLine = args.optionalNativeInt("start_line"),
                            maxLines = args.optionalNativeInt("max_lines")
                        )
                        NATIVE_FS_WRITE -> SandboxFiles.write(
                            root = root,
                            path = args.requireNativeString("path"),
                            content = args.requireNativeText("content"),
                            append = args.optionalNativeBoolean("append") ?: false
                        )
                        else -> SandboxFiles.edit(
                            root = root,
                            path = args.requireNativeString("path"),
                            oldText = args.requireNativeText("old_text"),
                            newText = args.requireNativeText("new_text"),
                            replaceAll = args.optionalNativeBoolean("replace_all") ?: false
                        )
                    }
                    result = outcome.text
                    ok = outcome.ok
                }
                else -> {
                    result = "未知工具：${call.name.ifBlank { "（空工具名）" }}；" +
                        "支持 smath_calculate、smath_draw、smath_linear_algebra、smath_lean_check、" +
                        "smath_fs_list、smath_fs_read、smath_fs_write、smath_fs_edit"
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: NativeArgumentException) {
            result = "工具参数错误：${e.message ?: "无法读取参数"}"
        } catch (e: SandboxFiles.SandboxException) {
            result = "文件操作失败：${e.message ?: "未知错误"}"
        } catch (e: SecurityException) {
            result = "文件操作被系统拒绝（缺少文件访问权限）：${e.message ?: ""}。" +
                "请提醒用户在「设置 - 特殊 Agent - 文件 Agent」中重新授权。"
        } catch (e: java.io.IOException) {
            result = "文件读写失败：${e.message ?: e.javaClass.simpleName}（可能缺少文件访问权限或文件被占用）"
        } catch (t: Throwable) {
            result = "工具执行失败：${t.message ?: t.javaClass.simpleName}"
        }
        NativeExecution(
            callId = call.id,
            kind = kind,
            label = label,
            arguments = call.arguments,
            result = result,
            ok = ok,
            elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000).coerceAtLeast(0)
        )
    }

    /**
     * 找出所有闭合工具块。返回 (块列表, 下一次的起点)；
     * 空 body 的块会被跳过，但仍然推进游标，避免同一位置被反复扫描。
     */
    private fun findBlocks(content: String, fromIndex: Int): Pair<List<RawBlock>, Int> {
        if (fromIndex >= content.length) return emptyList<RawBlock>() to fromIndex
        val start = fromIndex.coerceAtLeast(0)
        val region = content.substring(start)
        val blocks = mutableListOf<RawBlock>()
        var end = start
        blockRegex.findAll(region).forEach { match ->
            end = start + match.range.last + 1
            val body = trimBlankLines(match.groupValues[2])
            if (body.isNotBlank()) {
                blocks += RawBlock(match.groupValues[1], body, end)
            }
        }
        return blocks to maxOf(end, start)
    }

    /**
     * 只去掉首尾的空行，保留每行原来的缩进。
     * 之前这里用的是 trim()，它会把第一行的缩进也吃掉；lean 靠缩进表达结构，所以单独处理。
     */
    private fun trimBlankLines(text: String): String {
        val lines = text.split('\n')
        var first = 0
        var last = lines.size
        while (first < last && lines[first].isBlank()) first++
        while (last > first && lines[last - 1].isBlank()) last--
        return lines.subList(first, last).joinToString("\n")
    }

    private fun executeLocal(order: Int, block: RawBlock, drawingCanvasSize: Int): Execution =
        when (block.kind) {
            KIND_CALC -> runCalculator(order, block.body)
            KIND_PAINT -> runPainter(order, block.body.trim(), drawingCanvasSize)
            KIND_LINALG -> runLinearAlgebra(order, block.body.trim())
            KIND_LEAN -> Execution(order, KIND_LEAN, block.body, LEAN_NOT_CONFIGURED, false)
            else -> Execution(order, block.kind, block.body, "未知工具：${block.kind}", false)
        }

    private fun runCalculator(order: Int, body: String): Execution {
        val expression = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return try {
            val value = evalMath(expression)
            Execution(
                index = order,
                kind = KIND_CALC,
                source = expression,
                summary = formatComplex(value),
                ok = true
            )
        } catch (e: MathEvalException) {
            Execution(order, KIND_CALC, expression, "计算出错：${e.message}", false)
        } catch (t: Throwable) {
            Execution(order, KIND_CALC, expression, "计算出错：${t.message ?: "未知错误"}", false)
        }
    }

    private fun runPainter(order: Int, body: String, drawingCanvasSize: Int): Execution {
        val document = parsePaint(body, drawingCanvasSize, complete = true)
        if (document.errors.isNotEmpty()) {
            val first = document.errors.first()
            return Execution(
                index = order,
                kind = KIND_PAINT,
                source = body,
                summary = "绘图有 ${document.errors.size} 处错误，首条在第 ${first.line} 行第 ${first.column} 列：${first.message}",
                ok = false
            )
        }
        val functionCount = document.commands.count { it is PaintCommand.FunctionPlot }
        val detail = buildString {
            append("绘图已渲染，共 ${document.commands.size} 条命令")
            if (functionCount > 0) append("（其中 $functionCount 条函数曲线）")
            if (!document.hasAxes) append("；注意：没有声明 axes，画布上不会出现坐标轴")
        }
        return Execution(order, KIND_PAINT, body, detail, true)
    }

    private fun runLinearAlgebra(order: Int, body: String): Execution {
        val results = LinearAlgebraTool.runBlock(body)
        if (results.isEmpty()) {
            return Execution(order, KIND_LINALG, body, "线性代数计算器没有读到有效命令", false)
        }
        val failed = results.count { it.error != null }
        val summary = results.joinToString("\n") { item ->
            if (item.error != null) {
                "${item.command} → 错误：${item.error}"
            } else {
                "${item.command} → ${item.plain}"
            }
        }
        return Execution(order, KIND_LINALG, body, summary, failed == 0)
    }

    /**
     * 把执行结果写成回灌给模型的消息。
     * 明确告诉模型“这些是真实的执行结果”，并要求它接着写，避免重复输出。
     */
    fun resultMessage(executions: List<Execution>): String {
        val body = executions.joinToString("\n") { item ->
            val head = when (item.kind) {
                KIND_CALC -> "计算器"
                KIND_PAINT -> "绘图工具"
                KIND_LINALG -> "线性代数计算器"
                KIND_LEAN -> "lean 编译器"
                else -> item.kind
            }
            val status = if (item.ok) "成功" else "失败"
            "$head（$status）：\n${item.summary}"
        }
        // 只要有一个 lean 块是因为“没配置”失败的，就提醒模型去引导用户配置。
        val leanMissing = executions.any { item ->
            item.kind == KIND_LEAN && !item.ok && item.summary.contains("尚未配置")
        }
        return buildString {
            append("应用已执行你刚才调用的工具，结果如下（这是本机的真实执行结果，请以此为准）：\n\n")
            append(body)
            append("\n\n请基于上面的结果继续完成回答：")
            append("不要重复已经输出过的内容，也不要再把工具命令贴一遍；")
            append("如果有工具失败，请修正后重新调用，或换一种方法并说明。")
            if (leanMissing) {
                append("\n")
                append(LEAN_SETUP_HINT)
            }
        }
    }
}