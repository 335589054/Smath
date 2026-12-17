package com.smath.app.data

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class AppStore(private val context: Context) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val file = File(context.filesDir, "smath_data.json")
    private val tempFile = File(context.filesDir, "smath_data.tmp")
    private val lock = Any()

    fun load(): AppData {
        synchronized(lock) {
            if (!file.exists()) return AppData()
            return try {
                val text = file.readText(Charsets.UTF_8)
                val data = gson.fromJson(text, AppData::class.java) ?: AppData()
                sanitize(data)
            } catch (t: Throwable) {
                Log.e("SmathStore", "Failed to load data", t)
                try {
                    file.copyTo(File(context.filesDir, "smath_data.corrupt.json"), overwrite = true)
                } catch (_: Throwable) {
                }
                AppData()
            }
        }
    }

    fun save(data: AppData) {
        synchronized(lock) {
            try {
                tempFile.writeText(gson.toJson(data), Charsets.UTF_8)
                try {
                    Files.move(
                        tempFile.toPath(),
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: Throwable) {
                    Files.move(tempFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (t: Throwable) {
                Log.e("SmathStore", "Failed to save data", t)
            }
        }
    }

    private fun sanitize(data: AppData): AppData {
        var settings = data.settings
        if (settings.providers.isEmpty()) {
            settings = settings.copy(providers = defaultProviders())
        }
        // 旧版本内置过 APIGoto 与 ChatGPT/OpenAI 预设；3.0 起只保留 DeepSeek 官方，
        // 其他服务商由用户自己添加。未填 Key 的旧内置项直接移除，填过 Key 的保留。
        val providers = settings.providers
            .filterNot { it.id == "apigoto" }
            .filterNot { it.id == "chatgpt" && it.apiKey.isBlank() }
            .filterNot { isLegacyBuiltInOpenAiProvider(it) }
            .map { it.copy(modelContextLengths = it.modelContextLengths.orEmpty()) }
            .ifEmpty { defaultProviders() }
        settings = if (settings.activeProviderId == "apigoto") {
            settings.copy(
                providers = providers,
                activeProviderId = "deepseek",
                activeModel = "deepseek-flash"
            )
        } else {
            settings.copy(providers = providers)
        }
        if (settings.presets.isEmpty()) {
            settings = settings.copy(presets = DEFAULT_PRESETS)
        }
        val missingBuiltIns = DEFAULT_PRESETS.filter { preset ->
            preset.builtIn && settings.presets.none { it.id == preset.id }
        }
        val presets = (settings.presets + missingBuiltIns).map { preset ->
            // 旧版本的“自定义预设”是内置占位项，现在改为可重命名/可删除的普通自定义预设。
            if (preset.id == "custom" && preset.builtIn) preset.copy(builtIn = false) else preset
        }
        val lastPresetId = settings.lastPresetId.takeIf { id -> presets.any { it.id == id } }
            ?: presets.firstOrNull()?.id.orEmpty()
        settings = settings.copy(presets = presets, lastPresetId = lastPresetId)
        if (settings.providers.none { it.id == settings.activeProviderId }) {
            val p = settings.providers.first()
            settings = settings.copy(activeProviderId = p.id, activeModel = p.displayModel)
        }
        val savedPrompt = settings.globalPrompt?.trim()
        val globalPrompt = when {
            savedPrompt.isNullOrBlank() -> BASE_AGENT_PROMPT
            // 只迁移未改过的旧默认值，保留用户自定义内容。
            savedPrompt == LEGACY_BASE_AGENT_PROMPT -> BASE_AGENT_PROMPT
            else -> savedPrompt
        }
        settings = settings.copy(
            globalPrompt = globalPrompt,
            thinkingLevel = settings.thinking,
            drawingCanvasSize = settings.drawingCanvasSize.takeIf { it in 320..1600 } ?: 720,
            // Gson 读旧 JSON 时缺失的 Float 字段是 0 而不是 Kotlin 默认值 1，越界一律回落到标准字号。
            chatFontScale = settings.chatFontScale.takeIf { it in 0.8f..1.6f } ?: 1f,
            // Gson 读旧 JSON 时缺失的 String 字段为 null，这里统一回落为空串（= 默认沙盒）。
            sandboxPath = (settings.sandboxPath as String?).orEmpty(),
            showSearchCitations = settings.displaySearchCitations
        )
        // Gson 反序列化旧 JSON 时不会执行 Kotlin 字段默认值；显式修复新增集合，避免旧会话空指针。
        val conversations = data.conversations.map { conversation ->
            conversation.copy(
                messages = conversation.messages.map { message ->
                    message.copy(
                        imagePaths = message.imagePaths.orEmpty(),
                        attachedFiles = message.attachedFiles.orEmpty(),
                        citations = message.citations.orEmpty(),
                        contextRefs = message.contextRefs.orEmpty(),
                        toolCalls = message.toolCalls.orEmpty(),
                        toolTrace = message.toolTrace.orEmpty()
                    )
                },
                lastTurnStats = conversation.lastTurnStats ?: TurnStatistics(),
                compressedSummary = (conversation.compressedSummary as String?).orEmpty()
            )
        }
        return data.copy(settings = settings, conversations = conversations)
    }
}
