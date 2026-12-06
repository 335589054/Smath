package com.smath.app.api

import com.google.gson.JsonParser
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** OpenAI 兼容服务商的模型目录接口。 */
object ProviderModelsApi {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * 拉取 `data[].id`。HTTP、JSON 或模型结构错误会以 [ProviderModelsException] 抛出。
     * Key 为空时不发送 Authorization，以兼容无需鉴权的本地服务。
     */
    suspend fun fetchModels(baseUrl: String, apiKey: String): List<String> =
        suspendCancellableCoroutine { continuation ->
            val request = try {
                Request.Builder()
                    .url(modelsEndpoint(baseUrl))
                    .header("Accept", "application/json")
                    .apply {
                        val key = apiKey.trim()
                        if (key.isNotEmpty()) header("Authorization", "Bearer $key")
                    }
                    .get()
                    .build()
            } catch (t: Throwable) {
                continuation.resumeWithException(
                    ProviderModelsException("Base URL 不合法，请填写例如 https://api.example.com/v1")
                )
                return@suspendCancellableCoroutine
            }

            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val message = if (call.isCanceled()) "获取模型已取消" else "连接失败：${e.message ?: "网络错误"}"
                    continuation.resumeWithException(ProviderModelsException(message))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!continuation.isActive) return
                        val body = try {
                            it.body?.string().orEmpty()
                        } catch (t: Throwable) {
                            continuation.resumeWithException(ProviderModelsException("读取模型列表失败，请重试"))
                            return
                        }
                        if (it.code !in 200..299) {
                            continuation.resumeWithException(ProviderModelsException(httpError(it.code)))
                            return
                        }
                        try {
                            continuation.resume(parseModelIds(body))
                        } catch (t: ProviderModelsException) {
                            continuation.resumeWithException(t)
                        } catch (t: Throwable) {
                            continuation.resumeWithException(
                                ProviderModelsException("模型接口返回了无法解析的内容")
                            )
                        }
                    }
                }
            })
        }

    /** 同时接受服务根地址、/v1、完整 /chat/completions 或已填写的 /models。 */
    fun modelsEndpoint(baseUrl: String): String {
        val trimmed = baseUrl.trim()
        require(trimmed.isNotEmpty()) { "Base URL 不能为空" }
        var endpoint = when {
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }.trimEnd('/')
        if (endpoint.endsWith("/chat/completions", ignoreCase = true)) {
            endpoint = endpoint.dropLast("/chat/completions".length)
        }
        if (!endpoint.endsWith("/models", ignoreCase = true)) endpoint += "/models"
        return endpoint
    }

    /** 本地模型优先，远端所选模型追加；不会用远端列表清空本地配置。 */
    fun mergeModels(existing: List<String>, selected: List<String>): List<String> =
        (existing + selected).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun parseModelIds(body: String): List<String> {
        val root = JsonParser.parseString(body)
        if (!root.isJsonObject) throw ProviderModelsException("模型接口格式不兼容：根节点应为对象")
        val data = root.asJsonObject.get("data")
        if (data == null || !data.isJsonArray) {
            throw ProviderModelsException("模型接口格式不兼容：缺少 data 数组")
        }
        val entries = data.asJsonArray
        val models = entries.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val id = element.asJsonObject.get("id") ?: return@mapNotNull null
            if (!id.isJsonPrimitive) return@mapNotNull null
            runCatching { id.asString.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        }.distinct()
        if (entries.size() > 0 && models.isEmpty()) {
            throw ProviderModelsException("模型接口格式不兼容：data 项缺少有效的 id")
        }
        return models
    }

    private fun httpError(code: Int): String = when (code) {
        401, 403 -> "API Key 无效或没有模型列表权限（HTTP $code）"
        404 -> "未找到 /models（HTTP 404），请检查 Base URL 是否包含正确的 /v1"
        429 -> "请求过于频繁（HTTP 429），请稍后重试"
        in 500..599 -> "服务商暂时不可用（HTTP $code），请稍后重试"
        else -> "获取模型失败（HTTP $code）"
    }
}

class ProviderModelsException(message: String) : IOException(message)
