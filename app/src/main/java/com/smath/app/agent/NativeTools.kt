package com.smath.app.agent

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** OpenAI 兼容 function tool 的声明；parameters 必须是 JSON Schema 对象。 */
data class NativeToolSchema(
    val name: String,
    val description: String,
    val parameters: JsonObject
)

internal const val NATIVE_CALCULATE = "smath_calculate"
internal const val NATIVE_DRAW = "smath_draw"
internal const val NATIVE_LINEAR_ALGEBRA = "smath_linear_algebra"
internal const val NATIVE_LEAN_CHECK = "smath_lean_check"
internal const val NATIVE_FS_LIST = "smath_fs_list"
internal const val NATIVE_FS_READ = "smath_fs_read"
internal const val NATIVE_FS_WRITE = "smath_fs_write"
internal const val NATIVE_FS_EDIT = "smath_fs_edit"

internal val NATIVE_FS_TOOLS = setOf(NATIVE_FS_LIST, NATIVE_FS_READ, NATIVE_FS_WRITE, NATIVE_FS_EDIT)

internal fun buildNativeToolSchemas(
    drawingEnabled: Boolean,
    calculatorEnabled: Boolean,
    linearAlgebraEnabled: Boolean,
    leanEnabled: Boolean,
    fileEnabled: Boolean = false
): List<NativeToolSchema> = buildList {
    if (calculatorEnabled) {
        add(
            NativeToolSchema(
                name = NATIVE_CALCULATE,
                description = "使用 Smath 内置数值计算器求值。适合精确验证算术、数值与复数运算；不要用于符号推导。",
                parameters = nativeSchema(
                    property = "expression",
                    propertyDescription = "一个数值表达式，不要包含等号、单位或解释。支持 + - * / ^、括号、pi、e、i，以及 sin/cos/tan/asin/acos/atan/sinh/cosh/tanh/sqrt/abs/exp/ln/log10/floor/ceil/round/re/im/conj/arg。"
                )
            )
        )
    }
    if (drawingEnabled) {
        add(
            NativeToolSchema(
                name = NATIVE_DRAW,
                description = "使用 Smath 绘图引擎绘制函数、参数方程、直线、点和文字。仅在图形有助于理解时调用。执行成功后可以把同一段命令用 [\$\$paint_start\$\$] 和 [\$\$paint_end\$\$] 包起来写进回答正文，用户就能直接在回答里看到这张图。",
                parameters = nativeSchema(
                    property = "commands",
                    propertyDescription = "绘图命令文本，每条命令以英文分号结尾，不要 Markdown 代码围栏。支持 axes(scale,gridStep)、function(\"x 的表达式\"[,axisId])、param(\"x(t)\",\"y(t)\",t0,t1,采样数[,axisId])、line(x1,y1,x2,y2)、point(x,y)、color(r,g,b)、stroke_width(n)、string(\"文本\",x,y,scale)。function 使用变量 x，param 使用变量 t；line/point/string 使用画布坐标。无需 canvas_init。"
                )
            )
        )
    }
    if (linearAlgebraEnabled) {
        add(
            NativeToolSchema(
                name = NATIVE_LINEAR_ALGEBRA,
                description = "使用 Smath 精确符号与线性代数内核执行矩阵或代数命令，保留每条命令的完整结果。",
                parameters = nativeSchema(
                    property = "commands",
                    propertyDescription = "一行一条命令，格式为“命令: 参数”，不要 Markdown 代码围栏。支持 det/rank/inv/rref/transpose/trace/charpoly: 矩阵，solve: A=... | b=...，mul: A=... | B=...，以及 factor/expand/simplify: 表达式、subst: 表达式 | x=2,y=1。矩阵行用分号、元素用逗号分隔。"
                )
            )
        )
    }
    if (leanEnabled) {
        add(
            NativeToolSchema(
                name = NATIVE_LEAN_CHECK,
                description = "把 Lean 4 源码交给用户配置的本地 Lean 服务真正编译，验证证明或检查代码；返回诊断与原始输出。",
                parameters = nativeSchema(
                    property = "code",
                    propertyDescription = "完整 Lean 4 源码，可有多行、多个定理和 import；不要包含 Markdown 代码围栏。"
                )
            )
        )
    }
    if (fileEnabled) {
        val pathHint = "相对沙盒根目录的路径，使用 / 分隔，例如 notes/hw1.md；不能用 .. 跳出沙盒。"
        add(
            NativeToolSchema(
                name = NATIVE_FS_LIST,
                description = "列出用户沙盒文件夹中某个目录的文件与子目录（含大小）。在读写文件前先用它了解有哪些文件。",
                parameters = objectSchema(
                    properties = listOf(
                        SchemaProperty("path", "string", "要列出的目录；留空或 . 表示沙盒根目录。$pathHint"),
                        SchemaProperty("recursive", "boolean", "是否递归列出子目录，默认 false。")
                    ),
                    required = emptyList()
                )
            )
        )
        add(
            NativeToolSchema(
                name = NATIVE_FS_READ,
                description = "读取用户沙盒文件夹中的一个 UTF-8 文本文件。大文件可用 start_line / max_lines 分段读取。",
                parameters = objectSchema(
                    properties = listOf(
                        SchemaProperty("path", "string", "要读取的文件。$pathHint"),
                        SchemaProperty("start_line", "integer", "从第几行开始读取（从 1 开始），默认 1。"),
                        SchemaProperty("max_lines", "integer", "最多读取多少行，默认读到文件末尾。")
                    ),
                    required = listOf("path")
                )
            )
        )
        add(
            NativeToolSchema(
                name = NATIVE_FS_WRITE,
                description = "在用户沙盒文件夹中创建文件、整体覆盖文件或在末尾追加内容；会自动创建缺失的父目录。修改已有文件的局部内容请优先使用 smath_fs_edit。",
                parameters = objectSchema(
                    properties = listOf(
                        SchemaProperty("path", "string", "要写入的文件。$pathHint"),
                        SchemaProperty("content", "string", "要写入的完整文本内容（UTF-8）。"),
                        SchemaProperty("append", "boolean", "true 表示追加到文件末尾，false（默认）表示创建或覆盖。")
                    ),
                    required = listOf("path", "content")
                )
            )
        )
        add(
            NativeToolSchema(
                name = NATIVE_FS_EDIT,
                description = "修改用户沙盒文件夹中已有文本文件的局部内容：把 old_text 精确替换为 new_text。old_text 必须逐字匹配（含空格与缩进），且默认必须在文件中唯一。",
                parameters = objectSchema(
                    properties = listOf(
                        SchemaProperty("path", "string", "要修改的文件。$pathHint"),
                        SchemaProperty("old_text", "string", "要被替换的原文片段，需先用 smath_fs_read 读取后逐字复制。"),
                        SchemaProperty("new_text", "string", "替换后的新内容；为空字符串表示删除该片段。"),
                        SchemaProperty("replace_all", "boolean", "是否替换所有出现处，默认 false。")
                    ),
                    required = listOf("path", "old_text", "new_text")
                )
            )
        )
    }
}

private data class SchemaProperty(val name: String, val type: String, val description: String)

private fun objectSchema(properties: List<SchemaProperty>, required: List<String>): JsonObject =
    JsonObject().apply {
        addProperty("type", "object")
        add("properties", JsonObject().apply {
            properties.forEach { property ->
                add(property.name, JsonObject().apply {
                    addProperty("type", property.type)
                    addProperty("description", property.description)
                })
            }
        })
        add("required", JsonArray().apply { required.forEach { add(it) } })
        addProperty("additionalProperties", false)
    }

private fun nativeSchema(property: String, propertyDescription: String): JsonObject = JsonObject().apply {
    addProperty("type", "object")
    add("properties", JsonObject().apply {
        add(property, JsonObject().apply {
            addProperty("type", "string")
            addProperty("description", propertyDescription)
        })
    })
    add("required", JsonArray().apply { add(property) })
    addProperty("additionalProperties", false)
}

internal class NativeArgumentException(message: String) : Exception(message)

internal fun parseNativeArguments(raw: String): JsonObject {
    if (raw.isBlank()) throw NativeArgumentException("工具参数为空；需要 JSON 对象")
    val parsed = try {
        com.google.gson.JsonParser.parseString(raw)
    } catch (t: Throwable) {
        throw NativeArgumentException("工具参数不是合法 JSON：${t.message ?: t.javaClass.simpleName}")
    }
    if (!parsed.isJsonObject) throw NativeArgumentException("工具参数必须是 JSON 对象")
    return parsed.asJsonObject
}

internal fun JsonObject.requireNativeString(key: String): String {
    val value = get(key) ?: throw NativeArgumentException("缺少必需参数 \"$key\"")
    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) {
        throw NativeArgumentException("参数 \"$key\" 必须是字符串")
    }
    return value.asString.takeIf { it.isNotBlank() }
        ?: throw NativeArgumentException("参数 \"$key\" 不能为空")
}

/** 必需但允许为空字符串的参数（如写入内容、替换文本）。 */
internal fun JsonObject.requireNativeText(key: String): String {
    val value = get(key) ?: throw NativeArgumentException("缺少必需参数 \"$key\"")
    if (!value.isJsonPrimitive) throw NativeArgumentException("参数 \"$key\" 必须是字符串")
    return value.asString
}

internal fun JsonObject.optionalNativeString(key: String): String? {
    val value = get(key) ?: return null
    if (value.isJsonNull) return null
    if (!value.isJsonPrimitive) throw NativeArgumentException("参数 \"$key\" 必须是字符串")
    return value.asString
}

internal fun JsonObject.optionalNativeBoolean(key: String): Boolean? {
    val value = get(key) ?: return null
    if (value.isJsonNull) return null
    if (!value.isJsonPrimitive) throw NativeArgumentException("参数 \"$key\" 必须是布尔值")
    val primitive = value.asJsonPrimitive
    return when {
        primitive.isBoolean -> primitive.asBoolean
        primitive.isString -> when (primitive.asString.trim().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no", "" -> false
            else -> throw NativeArgumentException("参数 \"$key\" 必须是布尔值")
        }
        primitive.isNumber -> primitive.asInt != 0
        else -> throw NativeArgumentException("参数 \"$key\" 必须是布尔值")
    }
}

internal fun JsonObject.optionalNativeInt(key: String): Int? {
    val value = get(key) ?: return null
    if (value.isJsonNull) return null
    if (!value.isJsonPrimitive) throw NativeArgumentException("参数 \"$key\" 必须是整数")
    val primitive = value.asJsonPrimitive
    return when {
        primitive.isNumber -> primitive.asDouble.toInt()
        primitive.isString -> {
            val text = primitive.asString.trim()
            if (text.isEmpty()) null
            else text.toIntOrNull() ?: throw NativeArgumentException("参数 \"$key\" 必须是整数")
        }
        else -> throw NativeArgumentException("参数 \"$key\" 必须是整数")
    }
}

