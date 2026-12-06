package com.smath.app.api

import com.google.gson.JsonParser
import com.smath.app.agent.NativeToolSchema
import com.smath.app.data.ChatMessage
import com.smath.app.data.ProviderConfig
import com.smath.app.data.ThinkingLevel
import com.smath.app.data.ToolCallRecord
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatApiNativeToolsTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: ProviderConfig
    private val api = ChatApi()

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
    fun fragmentedToolCallsAreAggregatedByIndex() = runBlocking {
        server.enqueue(MockResponse().setBody(
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":1,\"id\":\"call_b\",\"function\":{\"name\":\"smath_\",\"arguments\":\"{\\\"expression\\\":\\\"2\"}}]}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_a\",\"function\":{\"name\":\"smath_calculate\",\"arguments\":\"{\\\"expression\\\":\\\"1\"}}]}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":1,\"function\":{\"name\":\"draw\",\"arguments\":\"+2\\\"}\"}},{\"index\":0,\"function\":{\"arguments\":\"+1\\\"}\"}}]}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":5,\"prompt_tokens_details\":{\"cached_tokens\":12}}}\n\n" +
                "data: [DONE]\n\n"
        ))
        val usages = mutableListOf<Triple<Long, Long, Long>>()
        val result = api.streamChat(
            provider = provider,
            model = "test-model",
            systemPrompt = "system",
            messages = listOf(ChatMessage(id = "user-1", role = "user", content = "calculate")),
            thinkingLevel = ThinkingLevel.OFF,
            onUsage = { prompt, completion, cached -> usages += Triple(prompt, completion, cached) }
        )

        assertEquals("tool_calls", result.finishReason)
        assertEquals(listOf("call_a", "call_b"), result.toolCalls.map { it.id })
        assertEquals("smath_calculate", result.toolCalls[0].name)
        assertEquals("{\"expression\":\"1+1\"}", result.toolCalls[0].arguments)
        assertEquals("smath_draw", result.toolCalls[1].name)
        assertEquals("{\"expression\":\"2+2\"}", result.toolCalls[1].arguments)
        assertEquals(listOf(Triple(20L, 5L, 12L)), usages)
    }

    @Test
    fun completeToolCallsReplaceEarlierFragments() = runBlocking {
        server.enqueue(MockResponse().setBody(
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"part\",\"function\":{\"name\":\"old\",\"arguments\":\"broken\"}}]}}]}\n\n" +
                "data: {\"choices\":[{\"message\":{\"tool_calls\":[{\"id\":\"full\",\"type\":\"function\",\"function\":{\"name\":\"smath_calculate\",\"arguments\":\"{\\\"expression\\\":\\\"6*7\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n" +
                "data: [DONE]\n\n"
        ))
        val result = api.streamChat(provider, "test-model", "", emptyList(), ThinkingLevel.OFF)
        assertEquals(1, result.toolCalls.size)
        assertEquals("full", result.toolCalls.single().id)
        assertEquals("smath_calculate", result.toolCalls.single().name)
        assertEquals("{\"expression\":\"6*7\"}", result.toolCalls.single().arguments)
    }

    @Test
    fun requestUsesStandardSchemasAndProtocolMessages() = runBlocking {
        server.enqueue(MockResponse().setBody(
            "data: {\"choices\":[{\"delta\":{\"content\":\"done\"},\"finish_reason\":\"stop\"}]}\n\n" +
                "data: [DONE]\n\n"
        ))
        val call = ToolCallRecord(
            id = "call_1",
            name = "smath_calculate",
            arguments = "{\"expression\":\"2+3\"}",
            label = "数值计算",
            kind = "calc",
            result = "UI only",
            ok = true,
            elapsedMs = 9
        )
        api.streamChat(
            provider = provider,
            model = "test-model",
            systemPrompt = "system",
            messages = listOf(
                ChatMessage(id = "user-1", role = "user", content = "2+3?"),
                ChatMessage(id = "assistant-1", role = "assistant", content = "", toolCalls = listOf(call), internal = true),
                ChatMessage(id = "tool-1", role = "tool", content = "5", toolCallId = "call_1", internal = true)
            ),
            thinkingLevel = ThinkingLevel.OFF,
            tools = listOf(NativeToolSchema(
                name = "smath_calculate",
                description = "calculate",
                parameters = JsonParser.parseString("{\"type\":\"object\"}").asJsonObject
            ))
        )

        val root = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
        assertTrue(root.get("stream").asBoolean)
        assertEquals("auto", root.get("tool_choice").asString)
        assertEquals("smath_calculate", root.getAsJsonArray("tools")[0].asJsonObject
            .getAsJsonObject("function").get("name").asString)
        val messages = root.getAsJsonArray("messages")
        val assistant = messages[2].asJsonObject
        val wireCall = assistant.getAsJsonArray("tool_calls")[0].asJsonObject
        assertEquals("call_1", wireCall.get("id").asString)
        assertEquals("function", wireCall.get("type").asString)
        assertEquals("{\"expression\":\"2+3\"}", wireCall.getAsJsonObject("function").get("arguments").asString)
        assertFalse(wireCall.has("result"))
        assertFalse(wireCall.has("elapsedMs"))
        val tool = messages[3].asJsonObject
        assertEquals("tool", tool.get("role").asString)
        assertEquals("call_1", tool.get("tool_call_id").asString)
        assertEquals("5", tool.get("content").asString)
    }
}
