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

internal fun buildNativeToolSchemas(
    drawingEnabled: Boolean,
    calculatorEnabled: Boolean,
    linearAlgebraEnabled: Boolean,
    leanEnabled: Boolean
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

