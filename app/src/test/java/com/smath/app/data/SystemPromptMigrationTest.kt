package com.smath.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPromptMigrationTest {
    @Test
    fun oldConversationDropsTextProtocolAndKeepsCustomInstructions() {
        val legacy = buildString {
            append("用户自己的规则\n\n")
            append(MULTI_STEP_TOOL_PROTOCOL)
            append("\n\n")
            append(CALCULATOR_AGENT_PROMPT)
            append("\n\n")
            append(LINEAR_ALGEBRA_AGENT_PROMPT)
            append("\n\n")
            append(LEAN_AGENT_PROMPT)
        }
        val migrated = migrateSystemPromptToNative(
            systemPrompt = legacy,
            drawingEnabled = true,
            calculatorEnabled = true,
            linearAlgebraEnabled = false,
            leanEnabled = false
        )
        assertTrue(migrated.contains("用户自己的规则"))
        assertTrue(migrated.contains(NATIVE_TOOL_PROTOCOL))
        assertTrue(migrated.contains("smath_calculate"))
        assertTrue(migrated.contains("smath_draw"))
        assertFalse(migrated.contains("smath_lean_check（"))
        assertFalse(migrated.contains("一次回答里累计最多 8 次"))
        assertFalse(migrated.contains("多步工具调用（已启用）"))
        assertEquals(migrated, migrateSystemPromptToNative(
            systemPrompt = migrated,
            drawingEnabled = true,
            calculatorEnabled = true,
            linearAlgebraEnabled = false,
            leanEnabled = false
        ))
    }

    @Test
    fun disabledToolsDoNotInjectNativeProtocol() {
        val migrated = migrateSystemPromptToNative(
            systemPrompt = "保留这段提示\n\n$MULTI_STEP_TOOL_PROTOCOL",
            drawingEnabled = false,
            calculatorEnabled = false,
            linearAlgebraEnabled = false,
            leanEnabled = false
        )
        assertEquals("保留这段提示", migrated)
    }

    @Test
    fun drawingAgentCanShowFigureInsideAnswerBody() {
        val migrated = migrateSystemPromptToNative(
            systemPrompt = "用户自己的规则",
            drawingEnabled = true,
            calculatorEnabled = false,
            linearAlgebraEnabled = false,
            leanEnabled = false
        )
        // 3.0.1 起允许绘图工具在回答正文里再放一次绘图命令，用户才能直接看到图。
        assertTrue(migrated.contains("paint_start"))
        assertTrue(migrated.contains("绘图例外"))
    }

    @Test
    fun previousNativeProtocolIsReplacedNotDuplicated() {
        val old = buildString {
            append("用户自己的规则\n\n")
            append(LEGACY_NATIVE_TOOL_PROTOCOL)
            append("\n\n本轮可用工具：\n- smath_draw（函数、参数方程与几何绘图）\n")
            append("各工具的参数、命令语法和限制以 function schema 为准。")
        }
        val migrated = migrateSystemPromptToNative(
            systemPrompt = old,
            drawingEnabled = true,
            calculatorEnabled = false,
            linearAlgebraEnabled = false,
            leanEnabled = false
        )
        assertEquals(1, Regex("原生工具调用规则：").findAll(migrated).count())
        assertEquals(1, Regex("本轮可用工具：").findAll(migrated).count())
        assertTrue(migrated.contains("用户自己的规则"))
    }

    @Test
    fun turnStatisticsUseTokenWeightedCacheRate() {
        val stats = TurnStatistics(
            requests = 3,
            steps = 5,
            promptTokens = 2000,
            completionTokens = 500,
            cachedTokens = 1500
        )
        assertEquals(2500, stats.totalTokens)
        assertEquals(0.75f, stats.cacheRate)
    }
}
