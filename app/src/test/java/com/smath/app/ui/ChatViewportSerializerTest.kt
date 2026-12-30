package com.smath.app.ui

import com.google.gson.JsonParser
import com.smath.app.agent.MathEvalException
import com.smath.app.agent.compileMath
import com.smath.app.agent.evalMath
import com.smath.app.data.ApiErrorInfo
import com.smath.app.data.AttachedFile
import com.smath.app.data.ChatMessage
import com.smath.app.data.Citation
import com.smath.app.data.ContextReference
import com.smath.app.data.ToolCallRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.PI

class ChatViewportSerializerTest {

    @Test
    fun serializesUserAndAssistantMessagesWithSpecialBlocksAndTools() {
        val user = ChatMessage(
            id = "u1",
            role = "user",
            content = "画图并计算",
            imagePaths = listOf("/data/user/0/com.smath.app/files/images/a.jpg"),
            attachedFiles = listOf(
                AttachedFile(id = "f1", name = "notes.md", sizeBytes = 2048, content = "hello")
            ),
            contextRefs = listOf(
                ContextReference(id = "ctx1", title = "上文公式", content = "x^2+1")
            )
        )
        val assistant = ChatMessage(
            id = "a1",
            role = "assistant",
            reasoning = "先算后画",
            thinkingMs = 1500L,
            notice = "已调用工具 1 次 · 2 次模型请求",
            toolTrace = listOf(
                ToolCallRecord(
                    id = "t1",
                    name = "smath_lean_check",
                    label = "Lean 编译",
                    kind = "lean",
                    arguments = """{"code":"theorem t : 1 + 1 = 2 := rfl"}""",
                    result = "编译通过",
                    ok = true,
                    elapsedMs = 420L
                )
            ),
            content = """
                先计算：
                [${'$'}${'$'}calc_start${'$'}${'$'}]
                (3+4i) * (2-i)
                [${'$'}${'$'}calc_end${'$'}${'$'}]
                再画图：
                [${'$'}${'$'}paint_start${'$'}${'$'}]
                axes(40, 1);
                function("sin(x)");
                [${'$'}${'$'}paint_end${'$'}${'$'}]
                最后线代：
                [${'$'}${'$'}linalg_start${'$'}${'$'}]
                det: 1,2; 3,4
                [${'$'}${'$'}linalg_end${'$'}${'$'}]
            """.trimIndent(),
            citations = listOf(Citation(title = "示例来源", url = "https://example.com", site = "example.com")),
            error = ApiErrorInfo(code = 429, label = "限流", summary = "请求过快")
        )

        val json = ChatViewportSerializer.buildMessagesPayloadJson(
            conversationId = "conv-test",
            messages = listOf(user, assistant),
            compressedUpToMessageId = "a1",
            streamingActive = false,
            drawingCanvasSize = 720
        )
        val root = JsonParser.parseString(json).asJsonObject
        assertEquals("conv-test", root.get("conversationId").asString)
        assertEquals("a1", root.get("compressedUpToMessageId").asString)

        val msgs = root.getAsJsonArray("messages")
        assertEquals(2, msgs.size())

        val uObj = msgs[0].asJsonObject
        assertEquals("user", uObj.get("role").asString)
        assertTrue(uObj.get("canEdit").asBoolean)
        assertTrue(uObj.getAsJsonArray("images")[0].asJsonObject.get("url").asString.startsWith("https://smath.local/img?p="))
        assertEquals("MD", uObj.getAsJsonArray("files")[0].asJsonObject.get("badge").asString)
        assertEquals("上文公式", uObj.getAsJsonArray("contexts")[0].asJsonObject.get("title").asString)

        val aObj = msgs[1].asJsonObject
        assertEquals("assistant", aObj.get("role").asString)
        assertTrue(aObj.get("canRetry").asBoolean)
        assertTrue(aObj.get("canRegenerate").asBoolean)
        assertEquals(1, aObj.getAsJsonArray("toolTrace").size())
        assertTrue(aObj.getAsJsonArray("toolTrace")[0].asJsonObject.get("isLean").asBoolean)
        assertEquals("theorem t : 1 + 1 = 2 := rfl", aObj.getAsJsonArray("toolTrace")[0].asJsonObject.get("leanCode").asString)

        val segments = aObj.getAsJsonArray("segments")
        val types = segments.map { it.asJsonObject.get("type").asString }
        assertEquals(listOf("markdown", "calc", "markdown", "paint", "markdown", "linalg"), types)
        assertEquals("10 + 5i", segments[1].asJsonObject.get("value").asString)
        assertEquals(2, segments[3].asJsonObject.getAsJsonObject("paintDoc").getAsJsonArray("commands").size())
        assertTrue(segments[5].asJsonObject.get("copyText").asString.contains("-2"))
    }

    @Test
    fun streamingPayloadMarksUnclosedPaintBlockAsPending() {
        val stream = StreamingMessage(
            conversationId = "c1",
            messageId = "m99",
            content = "绘图准备中：\n[\$\$paint_start\$\$]\naxes(40,1);",
            reasoning = "思考中",
            phase = "正在回答",
            startedAt = 100L
        )
        val json = ChatViewportSerializer.buildStreamingPayloadJson(stream, 720)
        val obj = JsonParser.parseString(json).asJsonObject
        val segs = obj.getAsJsonArray("segments")
        assertEquals(2, segs.size())
        val paintSeg = segs[1].asJsonObject
        assertEquals("paint", paintSeg.get("type").asString)
        assertFalse(paintSeg.get("closed").asBoolean)
        assertFalse(paintSeg.has("paintDoc"))
    }

    @Test
    fun compiledMathEvaluatorMatchesComplexAndVariableExpressions() {
        val compiled = compileMath("2sin(x) + x^2 - 1")
        val v0 = compiled.eval(0.0)
        assertEquals(-1.0, v0.re, 1e-9)
        assertEquals(0.0, v0.im, 1e-9)

        val vPi2 = compiled.eval(PI / 2.0)
        assertEquals(2.0 + (PI / 2.0) * (PI / 2.0) - 1.0, vPi2.re, 1e-9)

        val complex = evalMath("(3+4i)*(2-i)")
        assertEquals(10.0, complex.re, 1e-9)
        assertEquals(5.0, complex.im, 1e-9)

        try {
            evalMath("1 + * 2")
            fail("Expected MathEvalException on invalid syntax")
        } catch (e: MathEvalException) {
            assertTrue(e.position >= 0)
        }
    }
}
