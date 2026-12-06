package com.smath.app.agent

import com.smath.app.data.ToolCallRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeToolExecutionTest {
    @Test
    fun onlyEnabledToolsAreDeclared() {
        val tools = ToolRunner.nativeTools(
            drawingEnabled = true,
            calculatorEnabled = false,
            linearAlgebraEnabled = true,
            leanEnabled = false
        )
        assertEquals(listOf("smath_draw", "smath_linear_algebra"), tools.map { it.name })
        tools.forEach { tool ->
            assertEquals("object", tool.parameters.get("type").asString)
            assertTrue(tool.parameters.has("required"))
        }
    }

    @Test
    fun calculatorUsesExistingMathKernel() = runBlocking {
        val result = ToolRunner.executeNative(
            call = ToolCallRecord(
                id = "call_calc",
                name = "smath_calculate",
                arguments = "{\"expression\":\"2+3*4\"}"
            ),
            drawingCanvasSize = 720,
            lean = LeanClient.LeanConfig("", "")
        )
        assertTrue(result.ok)
        assertEquals("calc", result.kind)
        assertEquals("14", result.result)
    }

    @Test
    fun malformedArgumentsBecomeToolFailure() = runBlocking {
        val result = ToolRunner.executeNative(
            call = ToolCallRecord(id = "bad", name = "smath_calculate", arguments = "{"),
            drawingCanvasSize = 720,
            lean = LeanClient.LeanConfig("", "")
        )
        assertFalse(result.ok)
        assertTrue(result.result.contains("工具参数错误"))
    }

    @Test
    fun unknownToolDoesNotCrashRun() = runBlocking {
        val result = ToolRunner.executeNative(
            call = ToolCallRecord(id = "unknown", name = "other", arguments = "{}"),
            drawingCanvasSize = 720,
            lean = LeanClient.LeanConfig("", "")
        )
        assertFalse(result.ok)
        assertEquals("unknown", result.kind)
        assertTrue(result.result.contains("未知工具"))
    }
}
