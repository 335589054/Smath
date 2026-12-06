package com.smath.app.ui

import com.google.gson.JsonParser
import com.smath.app.api.ChatApi
import com.smath.app.data.ChatMessage
import com.smath.app.data.ProviderConfig
import com.smath.app.data.ThinkingLevel
import com.smath.app.data.defaultSettings
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NativeChatEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: ProviderConfig

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = ProviderConfig(
            id = "test",
            name = "Test",
            baseUrl = server.url("/").toString().removeSuffix("/"),
            apiKey = "secret",
            models = listOf("test-model"),
            defaultModel = "test-model"
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun nativeToolLoopHasNoLegacyEightRoundCap() = runBlocking {
        repeat(9) { index ->
            server.enqueue(MockResponse().setBody(toolCallResponse("call_$index", "${index + 1}+1")))
        }
        server.enqueue(MockResponse().setBody(
            "data: {\"choices\":[{\"delta\":{\"content\":\"finished\"},\"finish_reason\":\"stop\"}]}\n\n" +
                "data: [DONE]\n\n"
        ))
        val settings = defaultSettings().copy(
            calculatorAgentEnabled = true,
            drawingAgentEnabled = false,
            linearAlgebraAgentEnabled = false,
            leanAgentEnabled = false,
            thinkingLevel = ThinkingLevel.OFF
        )
        val result = NativeChatEngine(ChatApi()).run(
            provider = provider,
            model = "test-model",
            systemPrompt = "system",
            history = listOf(ChatMessage(id = "user-1", role = "user", content = "keep calculating")),
            settings = settings,
            initialCitations = emptyList(),
            onUsage = { _, _, _ -> },
            onState = {}
        )

        assertEquals("finished", result.content)
        assertEquals(10, result.stats.requests)
        assertEquals(19, result.stats.steps)
        assertEquals(9, result.toolEvents.size)
        assertTrue(result.toolEvents.all { it.ok })
        assertEquals(18, result.protocolMessages.size)
        assertEquals(10, server.requestCount)
        val lastRequest = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
        assertEquals("test-model", lastRequest.get("model").asString)
    }

    private fun toolCallResponse(id: String, expression: String): String {
        val arguments = "{\"expression\":\"$expression\"}"
        val data = "{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0," +
            "\"id\":${quote(id)},\"function\":{\"name\":\"smath_calculate\"," +
            "\"arguments\":${quote(arguments)}}}]},\"finish_reason\":\"tool_calls\"}]}"
        return "data: $data\n\ndata: [DONE]\n\n"
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                else -> append(char)
            }
        }
        append('"')
    }
}
