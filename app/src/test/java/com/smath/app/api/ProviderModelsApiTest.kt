package com.smath.app.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProviderModelsApiTest {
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
    fun fetchesModelsAndMergesSelectionWithoutDroppingExistingModels() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"object":"list","data":[{"id":"model-b","object":"model"},{"id":"model-a","object":"model"},{"id":"model-a","object":"model"}]}"""
        ))
        val base = server.url("/v1").toString().removeSuffix("/")
        val discovered = ProviderModelsApi.fetchModels(base, "secret")
        assertEquals(listOf("model-b", "model-a"), discovered)
        val request = server.takeRequest()
        assertEquals("/v1/models", request.path)
        assertEquals("Bearer secret", request.getHeader("Authorization"))
        assertEquals("GET", request.method)

        val merged = ProviderModelsApi.mergeModels(
            existing = listOf("custom-model", "model-a"),
            selected = listOf("model-b", "model-a")
        )
        assertEquals(listOf("custom-model", "model-a", "model-b"), merged)
    }

    @Test
    fun failureDoesNotReturnAPartialModelList() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        val base = server.url("/").toString()
        val result = runCatching {
            runBlocking { ProviderModelsApi.fetchModels(base, "bad-key") }
        }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("401") == true)
    }
}
