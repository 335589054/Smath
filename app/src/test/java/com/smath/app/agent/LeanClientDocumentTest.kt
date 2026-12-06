package com.smath.app.agent

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LeanClientDocumentTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun checkPublishesRedactedRequestAndOutputDocument() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"ok":true,"lean_available":true,"lean_version":"4.0.0","exit_code":0,"stdout":"checked","stderr":"","elapsed_ms":12}"""
        ))
        val secret = "lean-super-secret"
        val config = LeanClient.LeanConfig(server.url("/").toString(), secret)
        val result = LeanClient.check(config, "example : 1 + 1 = 2 := by rfl")
        assertTrue(result.summary.contains("通过") || result.summary.contains("成功"))
        val document = result.document
        assertNotNull(document)
        document!!
        assertEquals("POST", document.method)
        assertEquals("<redacted>", document.headers["X-API-Key"])
        assertTrue(document.requestBody.contains("Main.lean"))
        assertTrue(document.responseBody.contains("checked"))
        val markdown = document.asMarkdown()
        assertTrue(markdown.contains("## 请求体"))
        assertTrue(markdown.contains("## 输出"))
        assertFalse(markdown.contains(secret))
        assertEquals(200, document.httpStatus)

        val sent = server.takeRequest()
        assertEquals("/v1/check", sent.path)
        assertEquals(secret, sent.getHeader("X-API-Key"))
        val body = JsonParser.parseString(sent.body.readUtf8()).asJsonObject
        assertEquals("Main.lean", body.get("filename").asString)
    }
}
