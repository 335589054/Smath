package com.smath.app.data

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 启动阶段与侧边栏所需的轻量数据壳，不含任何会话正文。 */
data class StoredShell(
    val settings: AppSettings = defaultSettings(),
    val folders: List<ConversationFolder> = emptyList(),
    val usage: List<TokenUsage> = emptyList(),
    val index: List<ConversationMeta> = emptyList()
)

private data class StoredSettingsBundle(
    val settings: AppSettings? = null,
    val folders: List<ConversationFolder>? = null,
    val usage: List<TokenUsage>? = null
)

private data class StoredConversationIndex(
    val conversations: List<ConversationMeta>? = null
)

/**
 * v4.0 分文件流式存储：
 * - `smath_v4/settings.json`：设置、文件夹、token 用量
 * - `smath_v4/index.json`：会话轻量元数据（供冷启动与侧边栏使用）
 * - `smath_v4/conversations/<id>.json`：单个会话完整记录，按需懒加载与增量覆写
 *
 * 首次检测到旧版单文件 `smath_data.json` 时自动无损迁移并备份为 `smath_data.v3.bak.json`，
 * 全部采用紧凑 JSON + 流式 Writer/Reader，消除大对象字符串拷贝与主线程全量落盘卡顿。
 */
class AppStore(private val rootDir: File) {
    constructor(context: Context) : this(context.filesDir)

    private val gson: Gson = Gson()
    private val v4Dir = File(rootDir, "smath_v4")
    private val conversationsDir = File(v4Dir, "conversations")
    private val settingsFile = File(v4Dir, "settings.json")
    private val indexFile = File(v4Dir, "index.json")
    private val legacyFile = File(rootDir, "smath_data.json")
    private val legacyBackupFile = File(rootDir, "smath_data.v3.bak.json")
    private val lock = Any()

    /**
     * 读取轻量外壳（设置 + 文件夹 + 用量 + 会话索引）。
     * 如仍处于 v3 单文件格式，会自动完成一次迁移。
     */
    fun loadShell(): StoredShell {
        synchronized(lock) {
            ensureV4Dirs()
            if (!settingsFile.exists() && legacyFile.exists()) {
                migrateFromLegacyLocked()
            }
            val bundle = readJsonLocked(settingsFile, StoredSettingsBundle::class.java)
            val settings = sanitizeSettings(bundle?.settings ?: defaultSettings())
            val folders = bundle?.folders.orEmpty()
            val usage = bundle?.usage.orEmpty()
            val indexObj = readJsonLocked(indexFile, StoredConversationIndex::class.java)
            val rawIndex = indexObj?.conversations
            val index = if (rawIndex != null) {
                rawIndex.map { sanitizeMeta(it) }
            } else {
                rebuildIndexFromConversationFilesLocked()
            }
            return StoredShell(
                settings = settings,
                folders = folders,
                usage = usage,
                index = index
            )
        }
    }

    /** 按会话 id 懒加载单个会话正文。 */
    fun loadConversation(id: String): Conversation? {
        synchronized(lock) {
            val file = conversationFile(id)
            if (!file.exists()) return null
            val loaded = readJsonLocked(file, Conversation::class.java) ?: return null
            return sanitizeConversation(loaded)
        }
    }

    /** 读取所有完整会话（仅用于全量 ZIP 导出或按需扫描）。 */
    fun loadAllConversations(orderedIds: List<String>? = null): List<Conversation> {
        synchronized(lock) {
            ensureV4Dirs()
            if (!settingsFile.exists() && legacyFile.exists()) {
                migrateFromLegacyLocked()
            }
            val loadedById = LinkedHashMap<String, Conversation>()
            if (orderedIds != null) {
                for (id in orderedIds) {
                    val conv = loadConversation(id)
                    if (conv != null) loadedById[conv.id] = conv
                }
            }
            val files = conversationsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            for (file in files) {
                val conv = readJsonLocked(file, Conversation::class.java)?.let(::sanitizeConversation) ?: continue
                loadedById.putIfAbsent(conv.id, conv)
            }
            return loadedById.values.toList()
        }
    }

    /** 兼容旧调用：一次性加载完整 AppData。 */
    fun load(): AppData {
        val shell = loadShell()
        val conversations = loadAllConversations(shell.index.map { it.id })
        return AppData(
            settings = shell.settings,
            conversations = conversations,
            folders = shell.folders,
            usage = shell.usage
        )
    }

    fun saveSettings(
        settings: AppSettings,
        folders: List<ConversationFolder>,
        usage: List<TokenUsage>
    ) {
        synchronized(lock) {
            ensureV4Dirs()
            writeJsonAtomicLocked(
                settingsFile,
                StoredSettingsBundle(settings = settings, folders = folders, usage = usage)
            )
        }
    }

    fun saveIndex(index: List<ConversationMeta>) {
        synchronized(lock) {
            ensureV4Dirs()
            writeJsonAtomicLocked(indexFile, StoredConversationIndex(conversations = index))
        }
    }

    fun saveConversation(conversation: Conversation) {
        synchronized(lock) {
            ensureV4Dirs()
            writeJsonAtomicLocked(conversationFile(conversation.id), conversation)
        }
    }

    fun deleteConversation(id: String) {
        synchronized(lock) {
            val file = conversationFile(id)
            if (file.exists()) {
                runCatching { file.delete() }
            }
        }
    }

    /** 兼容旧调用：保存完整 AppData。 */
    fun save(data: AppData) {
        synchronized(lock) {
            ensureV4Dirs()
            writeJsonAtomicLocked(
                settingsFile,
                StoredSettingsBundle(
                    settings = data.settings,
                    folders = data.folders,
                    usage = data.usage
                )
            )
            writeJsonAtomicLocked(
                indexFile,
                StoredConversationIndex(conversations = data.conversations.map { it.toMeta() })
            )
            val liveIds = HashSet<String>(data.conversations.size)
            for (conv in data.conversations) {
                liveIds += safeFileStem(conv.id)
                writeJsonAtomicLocked(conversationFile(conv.id), conv)
            }
            conversationsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.forEach { file ->
                    val stem = file.name.removeSuffix(".json")
                    if (stem !in liveIds) runCatching { file.delete() }
                }
        }
    }

    private fun migrateFromLegacyLocked() {
        try {
            val legacy = readJsonLocked(legacyFile, AppData::class.java) ?: AppData()
            val sanitized = sanitizeLegacy(legacy)
            writeJsonAtomicLocked(
                settingsFile,
                StoredSettingsBundle(
                    settings = sanitized.settings,
                    folders = sanitized.folders,
                    usage = sanitized.usage
                )
            )
            val metas = ArrayList<ConversationMeta>(sanitized.conversations.size)
            for (conv in sanitized.conversations) {
                // 迁移时剥离旧版冗余落盘的 internal 协议消息，工具轨迹保留在 assistant.toolTrace 中。
                val slim = conv.copy(messages = conv.messages.filterNot { it.internal })
                writeJsonAtomicLocked(conversationFile(slim.id), slim)
                metas += slim.toMeta()
            }
            writeJsonAtomicLocked(indexFile, StoredConversationIndex(conversations = metas))
            runCatching {
                Files.move(
                    legacyFile.toPath(),
                    legacyBackupFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (t: Throwable) {
            safeLogError("Failed to migrate legacy data", t)
            runCatching {
                legacyFile.copyTo(File(rootDir, "smath_data.corrupt.json"), overwrite = true)
            }
        }
    }

    private fun rebuildIndexFromConversationFilesLocked(): List<ConversationMeta> {
        val files = conversationsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        val metas = files.mapNotNull { file ->
            readJsonLocked(file, Conversation::class.java)?.let(::sanitizeConversation)?.toMeta()
        }.sortedByDescending { it.updatedAt }
        if (metas.isNotEmpty()) {
            writeJsonAtomicLocked(indexFile, StoredConversationIndex(conversations = metas))
        }
        return metas
    }

    private fun ensureV4Dirs() {
        if (!v4Dir.exists()) v4Dir.mkdirs()
        if (!conversationsDir.exists()) conversationsDir.mkdirs()
    }

    private fun conversationFile(id: String): File =
        File(conversationsDir, "${safeFileStem(id)}.json")

    private fun safeFileStem(id: String): String =
        id.replace(SAFE_ID_REGEX, "_").ifBlank { "conv" }

    private fun <T> readJsonLocked(file: File, clazz: Class<T>): T? {
        if (!file.exists() || file.length() == 0L) return null
        return try {
            BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 16 * 1024).use { reader ->
                gson.fromJson(reader, clazz)
            }
        } catch (t: Throwable) {
            safeLogError("Failed to read ${file.name}", t)
            null
        }
    }

    private fun writeJsonAtomicLocked(target: File, payload: Any) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        try {
            BufferedWriter(OutputStreamWriter(FileOutputStream(temp), Charsets.UTF_8), 16 * 1024).use { writer ->
                gson.toJson(payload, writer)
            }
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Throwable) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            safeLogError("Failed to save ${target.name}", t)
            runCatching { temp.delete() }
        }
    }

    private fun sanitizeLegacy(data: AppData): AppData {
        val settings = sanitizeSettings(data.settings)
        val conversations = data.conversations.orEmpty().map(::sanitizeConversation)
        return data.copy(
            settings = settings,
            conversations = conversations,
            folders = data.folders.orEmpty(),
            usage = data.usage.orEmpty()
        )
    }

    private fun sanitizeSettings(raw: AppSettings): AppSettings {
        var settings = raw
        val rawProviders = settings.providers.orEmpty()
        if (rawProviders.isEmpty()) {
            settings = settings.copy(providers = defaultProviders())
        }
        // 旧版本内置过 APIGoto 与 ChatGPT/OpenAI 预设；3.0 起只保留 DeepSeek 官方，
        // 其他服务商由用户自己添加。未填 Key 的旧内置项直接移除，填过 Key 的保留。
        val providers = settings.providers.orEmpty()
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
        val rawPresets = settings.presets.orEmpty()
        if (rawPresets.isEmpty()) {
            settings = settings.copy(presets = DEFAULT_PRESETS)
        }
        val missingBuiltIns = DEFAULT_PRESETS.filter { preset ->
            preset.builtIn && settings.presets.orEmpty().none { it.id == preset.id }
        }
        val presets = (settings.presets.orEmpty() + missingBuiltIns).map { preset ->
            if (preset.id == "custom" && preset.builtIn) preset.copy(builtIn = false) else preset
        }
        val lastPresetId = settings.lastPresetId.takeIf { id -> presets.any { it.id == id } }
            ?: presets.firstOrNull()?.id.orEmpty()
        settings = settings.copy(presets = presets, lastPresetId = lastPresetId)
        if (settings.providers.none { it.id == settings.activeProviderId }) {
            val p = settings.providers.first()
            settings = settings.copy(activeProviderId = p.id, activeModel = p.displayModel)
        }
        val savedPrompt = (settings.globalPrompt as String?)?.trim()
        val globalPrompt = when {
            savedPrompt.isNullOrBlank() -> BASE_AGENT_PROMPT
            savedPrompt == LEGACY_BASE_AGENT_PROMPT -> BASE_AGENT_PROMPT
            else -> savedPrompt
        }
        return settings.copy(
            globalPrompt = globalPrompt,
            thinkingLevel = settings.thinking,
            drawingCanvasSize = settings.drawingCanvasSize.takeIf { it in 320..1600 } ?: 720,
            chatFontScale = settings.chatFontScale.takeIf { it in 0.8f..1.6f } ?: 1f,
            sandboxPath = (settings.sandboxPath as String?).orEmpty(),
            showSearchCitations = settings.displaySearchCitations
        )
    }

    private fun sanitizeMeta(meta: ConversationMeta): ConversationMeta = meta.copy(
        title = (meta.title as String?).orEmpty().ifBlank { "新对话" },
        presetId = (meta.presetId as String?).orEmpty(),
        presetName = (meta.presetName as String?).orEmpty(),
        stageLabel = (meta.stageLabel as String?).orEmpty(),
        styles = meta.styles.orEmpty()
    )

    private fun sanitizeConversation(conversation: Conversation): Conversation =
        conversation.copy(
            title = (conversation.title as String?).orEmpty().ifBlank { "新对话" },
            messages = conversation.messages.orEmpty().map { message ->
                message.copy(
                    content = (message.content as String?).orEmpty(),
                    reasoning = (message.reasoning as String?).orEmpty(),
                    imagePaths = message.imagePaths.orEmpty(),
                    attachedFiles = message.attachedFiles.orEmpty(),
                    citations = message.citations.orEmpty(),
                    contextRefs = message.contextRefs.orEmpty(),
                    toolCalls = message.toolCalls.orEmpty(),
                    toolTrace = message.toolTrace.orEmpty()
                )
            },
            styles = conversation.styles.orEmpty(),
            nodes = conversation.nodes.orEmpty(),
            pendingParentIds = conversation.pendingParentIds.orEmpty(),
            lastTurnStats = conversation.lastTurnStats ?: TurnStatistics(),
            compressedSummary = (conversation.compressedSummary as String?).orEmpty()
        )

    private fun safeLogError(message: String, t: Throwable) {
        try {
            Log.e("SmathStore", message, t)
        } catch (_: Throwable) {
            // 纯 JVM 单元测试环境中 android.util.Log 不可用时静默忽略。
        }
    }

    companion object {
        private val SAFE_ID_REGEX = Regex("[^a-zA-Z0-9._-]")
    }
}
