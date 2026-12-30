package com.smath.app.data

import com.google.gson.GsonBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppStoreV4Test {

    @Test
    fun migratesLegacySingleFileAndStripsInternalProtocolMessages() {
        val root = Files.createTempDirectory("smath_store_migrate").toFile()
        try {
            val legacyConv = Conversation(
                id = "conv-1",
                title = "微积分长对话",
                titleGenerated = true,
                pinned = true,
                folderId = "folder-math",
                compressedSummary = "前 20 轮摘要",
                compressedUpToMessageId = "m2",
                messages = listOf(
                    ChatMessage(id = "m1", role = "user", content = "求积分 \\int_0^1 x^2 dx"),
                    ChatMessage(
                        id = "proto-1",
                        role = "assistant",
                        content = "",
                        toolCalls = listOf(ToolCallRecord(id = "call_1", name = "smath_calculate", arguments = "{}")),
                        internal = true
                    ),
                    ChatMessage(
                        id = "proto-2",
                        role = "tool",
                        content = "0.3333333333",
                        toolCallId = "call_1",
                        internal = true
                    ),
                    ChatMessage(
                        id = "m2",
                        role = "assistant",
                        content = "结果是 $\\frac{1}{3}$。",
                        reasoning = "分步推导",
                        toolTrace = listOf(
                            ToolCallRecord(
                                id = "call_1",
                                name = "smath_calculate",
                                label = "计算器",
                                kind = "calc",
                                result = "0.3333333333",
                                ok = true
                            )
                        )
                    )
                )
            )
            val legacyData = AppData(
                settings = defaultSettings().copy(darkMode = "dark", chatFontScale = 1.25f),
                conversations = listOf(legacyConv),
                folders = listOf(ConversationFolder(id = "folder-math", name = "数学")),
                usage = listOf(TokenUsage(providerId = "deepseek", providerName = "DeepSeek", model = "deepseek-flash", promptTokens = 1200, completionTokens = 400))
            )
            val legacyFile = File(root, "smath_data.json")
            legacyFile.writeText(GsonBuilder().setPrettyPrinting().create().toJson(legacyData), Charsets.UTF_8)

            val store = AppStore(root)
            val shell = store.loadShell()

            assertEquals("dark", shell.settings.darkMode)
            assertEquals(1.25f, shell.settings.chatFontScale, 0.001f)
            assertEquals(1, shell.folders.size)
            assertEquals(1, shell.usage.size)
            assertEquals(1, shell.index.size)
            assertEquals("微积分长对话", shell.index[0].title)
            assertEquals(2, shell.index[0].messageCount)
            assertTrue(shell.index[0].pinned)

            // 迁移后旧文件应备份，且新目录存在独立文件
            assertFalse(legacyFile.exists())
            assertTrue(File(root, "smath_data.v3.bak.json").exists())
            assertTrue(File(root, "smath_v4/settings.json").exists())
            assertTrue(File(root, "smath_v4/index.json").exists())
            assertTrue(File(root, "smath_v4/conversations/conv-1.json").exists())

            val loaded = store.loadConversation("conv-1")
            assertNotNull(loaded)
            assertEquals(2, loaded!!.messages.size)
            assertTrue(loaded.messages.none { it.internal })
            assertEquals(1, loaded.messages[1].toolTrace.size)
            assertEquals("前 20 轮摘要", loaded.compressedSummary)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun incrementalSaveAndDeleteAffectOnlyTargetConversation() {
        val root = Files.createTempDirectory("smath_store_inc").toFile()
        try {
            val store = AppStore(root)
            val c1 = Conversation(
                id = "c1",
                title = "对话一",
                messages = listOf(ChatMessage(id = "u1", role = "user", content = "你好"))
            )
            val c2 = Conversation(
                id = "c2",
                title = "对话二",
                messages = listOf(ChatMessage(id = "u2", role = "user", content = "世界"))
            )
            store.saveSettings(defaultSettings(), emptyList(), emptyList())
            store.saveConversation(c1)
            store.saveConversation(c2)
            store.saveIndex(listOf(c1.toMeta(), c2.toMeta()))

            val rawJson = File(root, "smath_v4/conversations/c1.json").readText(Charsets.UTF_8)
            assertFalse("v4 存储应为紧凑 JSON 而非 pretty-print", rawJson.contains("\n  "))

            val all = store.loadAllConversations(listOf("c2", "c1"))
            assertEquals(listOf("c2", "c1"), all.map { it.id })

            store.deleteConversation("c1")
            assertNull(store.loadConversation("c1"))
            assertNotNull(store.loadConversation("c2"))
        } finally {
            root.deleteRecursively()
        }
    }
}
