package com.smath.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoSizeSelectLarge
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smath.app.agent.LeanClient
import com.smath.app.agent.SandboxFiles
import com.smath.app.api.ProviderModelsApi
import com.smath.app.data.AgentPreset
import com.smath.app.data.BASE_AGENT_PROMPT
import com.smath.app.data.Conversation
import com.smath.app.data.ListMode
import com.smath.app.data.MODEL_CONTEXT_OPTIONS
import com.smath.app.data.ProviderConfig
import com.smath.app.data.PresetTransfer
import com.smath.app.data.TokenUsage
import com.smath.app.data.contextWindowFor
import com.smath.app.data.contextWindowLabel
import com.smath.app.agent.LinearAlgebraTool
import com.smath.app.data.providerKindColor
import com.smath.app.export.ConversationExport
import com.smath.app.screenshot.ScreenCaptureActivity
import com.smath.app.screenshot.ScreenCaptureService
import com.smath.app.screenshot.ScreenshotOverlayService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class SettingsPage(val title: String, val subtitle: String) {
    ROOT("设置", "按分类管理模型、Agent 与体验"),
    MODELS("模型与 API Key", "服务商配置、模型发现与默认模型"),
    SEARCH("联网搜索", "搜索接口、返回条数与来源显示"),
    PRESETS("Agent 预设与提示词", "对话预设、导入导出与全局提示词"),
    SPECIAL_AGENTS("特殊 Agent", "绘图、计算器、线代、Lean 与文件 Agent"),
    CHAT_APPEARANCE("对话与外观", "主题、字号、自动跟随、图片压缩与截屏"),
    DATA_MANAGEMENT("数据管理", "导出会话、全量备份与 Token 用量"),
    SYSTEM("更新与关于", "版本检查与应用信息")
}

@Composable
fun SettingsScreen(
    viewModel: ChatViewModel,
    dark: Boolean,
    onClose: () -> Unit
) {
    val data by viewModel.data.collectAsStateWithLifecycle()
    val activeConversation by viewModel.activeConversation.collectAsStateWithLifecycle()
    val settings = data.settings
    var currentPage by remember { mutableStateOf(SettingsPage.ROOT) }
    var expandedProviderId by remember { mutableStateOf(settings.activeProviderId) }
    var deleteTarget by remember { mutableStateOf<ProviderConfig?>(null) }
    var editingPreset by remember { mutableStateOf<AgentPreset?>(null) }
    var editingPresetIsNew by remember { mutableStateOf(false) }
    var editingGlobalPrompt by remember { mutableStateOf(false) }
    var selectingPresets by remember { mutableStateOf(false) }
    var selectedPresetIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showAddProvider by remember { mutableStateOf(false) }
    var presetTransferBusy by remember { mutableStateOf(false) }
    var pendingPresetExport by remember { mutableStateOf<List<AgentPreset>>(emptyList()) }
    var exporting by remember { mutableStateOf(false) }
    var pendingExportKind by remember { mutableStateOf<String?>(null) }
    var exportTarget by remember { mutableStateOf<Conversation?>(null) }
    var showLinalgSample by remember { mutableStateOf(false) }
    var showLeanDocuments by remember { mutableStateOf(false) }
    var leanDocumentsForExport by remember { mutableStateOf(false) }
    var confirmingClearUsage by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun runExport(uri: Uri?) {
        val conversation = exportTarget
        val requested = pendingExportKind
        exportTarget = null
        pendingExportKind = null
        if (uri == null || requested == null) return
        scope.launch {
            exporting = true
            try {
                when (requested) {
                    "markdown" -> {
                        val target = conversation ?: return@launch
                        ConversationExport.writeMarkdown(context, uri, target)
                        Toast.makeText(context, "已导出 Markdown", Toast.LENGTH_SHORT).show()
                    }
                    "zip" -> {
                        val snapshot = viewModel.exportAllData()
                        val count = ConversationExport.writeAllZip(context, uri, snapshot)
                        Toast.makeText(context, "已导出 $count 个对话", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (t: Throwable) {
                Toast.makeText(context, "导出失败：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            } finally {
                exporting = false
            }
        }
    }

    val createMarkdownExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri -> runExport(uri) }
    val createZipExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> runExport(uri) }

    val createPresetZip = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val presets = pendingPresetExport
        pendingPresetExport = emptyList()
        if (uri == null || presets.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            presetTransferBusy = true
            try {
                val count = withContext(Dispatchers.IO) {
                    PresetTransfer.write(context, uri, presets)
                }
                Toast.makeText(context, "已导出 $count 个预设", Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) {
                Toast.makeText(
                    context,
                    "导出失败：${t.message ?: "未知错误"}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                presetTransferBusy = false
            }
        }
    }
    val openPresetZip = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            presetTransferBusy = true
            try {
                val imported = withContext(Dispatchers.IO) {
                    PresetTransfer.read(context, uri)
                }
                if (imported.isEmpty()) {
                    Toast.makeText(context, "没有找到可导入的预设", Toast.LENGTH_LONG).show()
                } else {
                    viewModel.importPresets(imported)
                    selectingPresets = false
                    selectedPresetIds = emptySet()
                }
            } catch (t: Throwable) {
                Toast.makeText(
                    context,
                    "导入失败：${t.message ?: "文件格式不正确"}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                presetTransferBusy = false
            }
        }
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(context)) {
            viewModel.setScreenshotEnabled(true)
            ScreenshotOverlayService.start(context)
            // 打开开关时就把录屏授权要到手，之后点悬浮球不再弹窗。
            ScreenCaptureActivity.requestArm(context)
        } else {
            viewModel.setScreenshotEnabled(false)
            Toast.makeText(context, "需要“显示在其他应用上层”权限才能使用截屏按钮", Toast.LENGTH_LONG)
                .show()
        }
    }

    val handleBack: () -> Unit = {
        if (currentPage == SettingsPage.ROOT) onClose() else currentPage = SettingsPage.ROOT
    }
    BackHandler(onBack = handleBack)

    // ── 文件 Agent：文件访问权限与沙盒文件夹选择 ──
    var fileAccessTick by remember { mutableStateOf(0) }
    var pendingFileAgentEnable by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                fileAccessTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    fun onFileAccessResult() {
        fileAccessTick += 1
        if (SandboxFiles.hasPermission(context)) {
            if (pendingFileAgentEnable) viewModel.setFileAgentEnabled(true)
        } else {
            if (settings.fileAgentEnabled) viewModel.setFileAgentEnabled(false)
            Toast.makeText(
                context,
                "未获得文件访问权限，文件 Agent 无法读写沙盒文件夹",
                Toast.LENGTH_LONG
            ).show()
        }
        pendingFileAgentEnable = false
    }
    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { onFileAccessResult() }
    val legacyStorageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { onFileAccessResult() }
    fun requestFileAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Toast.makeText(
                context,
                "请允许 Smath「访问所有文件」，以便文件 Agent 读写沙盒文件夹",
                Toast.LENGTH_LONG
            ).show()
            val launched = SandboxFiles.allFilesAccessIntents(context).any { intent ->
                runCatching { allFilesAccessLauncher.launch(intent) }.isSuccess
            }
            if (!launched) {
                pendingFileAgentEnable = false
                Toast.makeText(
                    context,
                    "无法打开授权页面，请在系统设置中手动授予「所有文件访问权限」",
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            runCatching { legacyStorageLauncher.launch(SandboxFiles.legacyPermissions) }
                .onFailure { pendingFileAgentEnable = false }
        }
    }
    val pickSandboxFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val path = SandboxFiles.treeUriToPath(uri)
        if (path == null) {
            Toast.makeText(context, "只支持本机存储中的文件夹", Toast.LENGTH_LONG).show()
        } else {
            viewModel.setSandboxPath(path)
            Toast.makeText(context, "沙盒文件夹已设为：$path", Toast.LENGTH_SHORT).show()
            if (!SandboxFiles.hasPermission(context)) requestFileAccess()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(60.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = handleBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text(
                    currentPage.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    currentPage.subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            SmathLogo(size = 28)
            Spacer(Modifier.width(10.dp))
        }

        val appVersion = remember {
            runCatching {
                context.packageManager
                    .getPackageInfo(context.packageName, 0)
                    .versionName
            }.getOrNull() ?: ""
        }

        key(currentPage) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (currentPage) {
                    SettingsPage.ROOT -> {
                        val activeProvider = settings.providers.firstOrNull { it.id == settings.activeProviderId }
                        val enabledAgents = buildList {
                            if (settings.drawingAgentEnabled) add("绘图")
                            if (settings.calculatorAgentEnabled) add("计算器")
                            if (settings.linearAlgebraAgentEnabled) add("线代")
                            if (settings.leanAgentEnabled) add("Lean")
                            if (settings.fileAgentEnabled) add("文件")
                        }
                        val darkLabel = when (settings.darkMode) {
                            "light" -> "浅色"
                            "dark" -> "深色"
                            else -> "跟随系统"
                        }
                        val followLabel = if (settings.autoFollowStreaming) "自动跟随" else "手动滚动"
                        val totalTokens = data.usage.sumOf { it.totalTokens }

                        item { SectionLabel("模型与搜索") }
                        item {
                            SettingsCategoryRow(
                                icon = Icons.Rounded.Key,
                                title = "模型与 API Key",
                                summary = "${activeProvider?.name ?: "未选择"} · ${settings.activeModel.ifBlank { "未选模型" }}",
                                onClick = { currentPage = SettingsPage.MODELS }
                            )
                        }
                        item {
                            SettingsCategoryRow(
                                icon = Icons.Rounded.Public,
                                title = "联网搜索",
                                summary = "${if (settings.webSearchByDefault) "默认开启" else "默认关闭"} · ${settings.searchCount} 条 · ${if (settings.displaySearchCitations) "显示来源" else "隐藏来源"}",
                                onClick = { currentPage = SettingsPage.SEARCH }
                            )
                        }

                        item { Spacer(Modifier.height(8.dp)) }
                        item { SectionLabel("Agent 能力") }
                        item {
                            SettingsCategoryRow(
                                icon = Icons.Rounded.Tune,
                                title = "Agent 预设与提示词",
                                summary = "${settings.presets.size} 个对话预设 · 全局提示词",
                                onClick = { currentPage = SettingsPage.PRESETS }
                            )
                        }
                        item {
                            SettingsCategoryRow(
                                icon = Icons.Rounded.AutoAwesome,
                                title = "特殊 Agent",
                                summary = if (enabledAgents.isEmpty()) "全部关闭" else "已开启：${enabledAgents.joinToString(" / ")}",
                                onClick = { currentPage = SettingsPage.SPECIAL_AGENTS }
                            )
                        }

                        item { Spacer(Modifier.height(8.dp)) }
                        item { SectionLabel("体验与界面") }
                        item {
                            SettingsCategoryRow(
                                icon = Icons.Rounded.Palette,
                                title = "对话与外观",
                                summary = "$darkLabel · 字号 ${(settings.chatFontScale * 100).roundToInt()}% · $followLabel",
                                onClick = { currentPage = SettingsPage.CHAT_APPEARANCE }
                            )
                        }

                        item { Spacer(Modifier.height(8.dp)) }
                        item { SectionLabel("系统与数据") }
                        item {
                            SettingsCategoryRow(
                                icon = Icons.Rounded.FolderZip,
                                title = "数据管理",
                                summary = "${data.conversations.size} 个对话 · 导出会话与 Token 统计（${formatTokensM(totalTokens)}）",
                                onClick = { currentPage = SettingsPage.DATA_MANAGEMENT }
                            )
                        }
                        item {
                            SettingsCategoryRow(
                                icon = Icons.Rounded.Info,
                                title = "更新与关于",
                                summary = "v${appVersion.ifBlank { "-" }} · 检查更新与应用信息",
                                onClick = { currentPage = SettingsPage.SYSTEM }
                            )
                        }
                    }

                    SettingsPage.MODELS -> {
                        item {
                            SectionLabel("模型和 API Key")
                            Text(
                                "预置了 DeepSeek 官方；其他 OpenAI 兼容服务商可自行添加并一键获取模型列表。Key 只保存在本机。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                        }

                        items(settings.providers, key = { it.id }) { provider ->
                            ProviderCard(
                                provider = provider,
                                active = provider.id == settings.activeProviderId,
                                activeModel = settings.activeModel,
                                expanded = expandedProviderId == provider.id,
                                canDelete = settings.providers.size > 1,
                                onToggle = {
                                    expandedProviderId = if (expandedProviderId == provider.id) "" else provider.id
                                },
                                onUse = { viewModel.setActiveProvider(provider.id) },
                                onSelectModel = { model ->
                                    viewModel.setActiveProvider(provider.id)
                                    viewModel.setActiveModel(model)
                                },
                                onUpdate = viewModel::updateProvider,
                                onDelete = { deleteTarget = provider }
                            )
                        }

                        item {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { showAddProvider = true },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.width(9.dp))
                                    Text(
                                        "添加自定义服务商",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }

                    SettingsPage.SEARCH -> {
                        item { SectionLabel("联网搜索") }
                        item {
                            SearchSettingsCard(
                                searchApiKey = settings.searchApiKey,
                                searchCount = settings.searchCount,
                                webSearchByDefault = settings.webSearchByDefault,
                                showSearchCitations = settings.displaySearchCitations,
                                onSearchKeyChange = viewModel::setSearchKey,
                                onSearchCountChange = viewModel::setSearchCount,
                                onToggleDefault = viewModel::setWebSearch,
                                onToggleShowCitations = viewModel::setShowSearchCitations
                            )
                        }
                    }

                    SettingsPage.PRESETS -> {
                        item { SectionLabel("Agent 预设") }
                        item {
                            Text(
                                "预设会在新对话开始时注入一次学段与解答风格提示词；对话开始后不可更改。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                        items(settings.presets, key = { "preset_${it.id}" }) { preset ->
                            val index = settings.presets.indexOfFirst { it.id == preset.id }
                            PresetRow(
                                preset = preset,
                                selecting = selectingPresets,
                                selected = preset.id in selectedPresetIds,
                                canMoveUp = index > 0,
                                canMoveDown = index in 0 until settings.presets.lastIndex,
                                onMoveUp = { viewModel.movePreset(preset.id, -1) },
                                onMoveDown = { viewModel.movePreset(preset.id, 1) },
                                onClick = {
                                    if (selectingPresets) {
                                        selectedPresetIds = if (preset.id in selectedPresetIds) {
                                            selectedPresetIds - preset.id
                                        } else {
                                            selectedPresetIds + preset.id
                                        }
                                    } else {
                                        editingPresetIsNew = false
                                        editingPreset = preset
                                    }
                                }
                            )
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = {
                                    openPresetZip.launch(arrayOf("application/zip", "application/json"))
                                }, enabled = !presetTransferBusy) {
                                    Text("导入")
                                }
                                TextButton(
                                    onClick = {
                                        val targets = settings.presets.filter { it.id in selectedPresetIds }
                                        if (targets.isEmpty()) return@TextButton
                                        pendingPresetExport = targets
                                        createPresetZip.launch(PresetTransfer.suggestedZipName())
                                    },
                                    enabled = !presetTransferBusy && selectedPresetIds.isNotEmpty()
                                ) {
                                    Text(
                                        if (selectedPresetIds.isEmpty()) {
                                            "导出所选"
                                        } else {
                                            "导出所选 (${selectedPresetIds.size})"
                                        }
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                if (selectingPresets) {
                                    TextButton(onClick = {
                                        selectedPresetIds = if (selectedPresetIds.size == settings.presets.size) {
                                            emptySet()
                                        } else {
                                            settings.presets.map { it.id }.toSet()
                                        }
                                    }) {
                                        Text(
                                            if (selectedPresetIds.size == settings.presets.size) {
                                                "取消全选"
                                            } else {
                                                "全选"
                                            }
                                        )
                                    }
                                }
                                TextButton(onClick = {
                                    selectingPresets = !selectingPresets
                                    selectedPresetIds = if (selectingPresets) {
                                        settings.presets.map { it.id }.toSet()
                                    } else {
                                        emptySet()
                                    }
                                }) {
                                    Text(if (selectingPresets) "完成" else "多选")
                                }
                            }
                        }
                        item {
                            TextButton(
                                onClick = {
                                    editingPresetIsNew = true
                                    editingPreset = AgentPreset(
                                        id = "",
                                        name = "新预设",
                                        builtIn = false,
                                        icon = "custom"
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("新建预设")
                            }
                        }
                        if (presetTransferBusy) {
                            item { LoadingRow("正在处理预设文件…") }
                        }

                        item { Spacer(Modifier.height(12.dp)) }
                        item { SectionLabel("全局提示词") }
                        item {
                            GlobalPromptCard(
                                prompt = settings.globalPrompt,
                                onEdit = { editingGlobalPrompt = true }
                            )
                        }
                    }

                    SettingsPage.SPECIAL_AGENTS -> {
                        item { SectionLabel("特殊 Agent") }
                        item {
                            SettingsCard {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "绘图 Agent",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "让模型用一组绘图命令生成可缩放、可编辑的函数图像。只在新对话开始时注入使用说明。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.drawingAgentEnabled,
                                            onCheckedChange = viewModel::setDrawingAgentEnabled
                                        )
                                    }
                                    if (settings.drawingAgentEnabled) {
                                        Spacer(Modifier.height(12.dp))
                                        Text(
                                            "初始视野尺寸",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            "画布没有边界，这里只决定第一次打开时的显示范围；坐标可以无限延伸。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(480, 720, 960).forEach { size ->
                                                FilterChip(
                                                    selected = settings.drawingCanvasSize == size,
                                                    onClick = { viewModel.setDrawingCanvasSize(size) },
                                                    label = { Text("$size px") }
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Spacer(Modifier.height(14.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.Calculate,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "计算器 Agent",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "让模型在回答中调用本地计算器，支持复数与常见数值函数，结果显示为可复制的卡片。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.calculatorAgentEnabled,
                                            onCheckedChange = viewModel::setCalculatorAgentEnabled
                                        )
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Spacer(Modifier.height(14.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.Functions,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "线性代数计算器 Agent",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "支持行列式、特征多项式、求逆、秩、解方程组、矩阵乘法与符号因式分解，结果以 LaTeX 显示。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.linearAlgebraAgentEnabled,
                                            onCheckedChange = viewModel::setLinearAlgebraAgentEnabled
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = { showLinalgSample = true },
                                        shape = CircleShape
                                    ) { Text("查看工具示例效果") }
                                    Spacer(Modifier.height(14.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Spacer(Modifier.height(14.dp))
                                    val leanReady = settings.leanServerUrl.isNotBlank() &&
                                        settings.leanApiKey.isNotBlank()
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.Science,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "lean 编译 Agent",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "需要lean编译工具：先在电脑上运行 tools/lean_server.py，把地址和 Key 填进来，才允许开启。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.leanAgentEnabled,
                                            enabled = leanReady,
                                            onCheckedChange = viewModel::setLeanAgentEnabled
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedTextField(
                                        value = settings.leanServerUrl,
                                        onValueChange = viewModel::setLeanServerUrl,
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("服务地址") },
                                        placeholder = { Text("http://192.168.1.10:8765") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(13.dp)
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = settings.leanApiKey,
                                        onValueChange = viewModel::setLeanApiKey,
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("API Key") },
                                        singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        shape = RoundedCornerShape(13.dp)
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedButton(
                                            onClick = viewModel::testLeanConnection,
                                            enabled = leanReady,
                                            shape = CircleShape
                                        ) { Text("测试连接") }
                                        if (!leanReady) {
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                "需要lean编译工具",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                leanDocumentsForExport = false
                                                showLeanDocuments = true
                                            },
                                            shape = CircleShape
                                        ) { Text("查看请求文档") }
                                        OutlinedButton(
                                            onClick = {
                                                leanDocumentsForExport = true
                                                showLeanDocuments = true
                                            },
                                            shape = CircleShape
                                        ) { Text("输出请求文档") }
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Spacer(Modifier.height(14.dp))
                                    // 读取 fileAccessTick，保证授权页返回后重新组合并刷新权限状态。
                                    val fileAccessGranted = fileAccessTick.let { SandboxFiles.hasPermission(context) }
                                    val sandboxRoot = SandboxFiles.resolveRoot(settings.sandboxPath)
                                    val sandboxIsDefault = settings.sandboxPath.isBlank()
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "文件 Agent",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "开启后，模型可以主动列出、读取沙盒文件夹中的文件，并在其中创建、写入和修改文件；无法访问沙盒以外的位置。需要授予文件访问权限。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.fileAgentEnabled,
                                            onCheckedChange = { enabled ->
                                                when {
                                                    !enabled -> viewModel.setFileAgentEnabled(false)
                                                    SandboxFiles.hasPermission(context) -> viewModel.setFileAgentEnabled(true)
                                                    else -> {
                                                        pendingFileAgentEnable = true
                                                        requestFileAccess()
                                                    }
                                                }
                                            }
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        if (sandboxIsDefault) "沙盒文件夹（默认）" else "沙盒文件夹（自定义）",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    SelectionContainer {
                                        Text(
                                            sandboxRoot.absolutePath,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!fileAccessGranted) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                "尚未授予文件访问权限",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(onClick = { requestFileAccess() }) { Text("去授权") }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    var sandboxDraft by remember(settings.sandboxPath) {
                                        mutableStateOf(sandboxRoot.absolutePath)
                                    }
                                    OutlinedTextField(
                                        value = sandboxDraft,
                                        onValueChange = { sandboxDraft = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("手动指定沙盒路径") },
                                        placeholder = { Text(SandboxFiles.defaultRoot().absolutePath) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(13.dp),
                                        trailingIcon = {
                                            if (sandboxDraft.trim() != sandboxRoot.absolutePath) {
                                                TextButton(onClick = {
                                                    val draft = sandboxDraft.trim()
                                                    if (draft.isNotEmpty() && !draft.startsWith("/")) {
                                                        Toast.makeText(
                                                            context,
                                                            "请输入以 / 开头的绝对路径",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    } else {
                                                        viewModel.setSandboxPath(draft)
                                                        Toast.makeText(
                                                            context,
                                                            if (draft.isEmpty()) "已恢复默认沙盒" else "沙盒路径已更新",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }) { Text("保存") }
                                            }
                                        }
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                runCatching {
                                                    pickSandboxFolder.launch(SandboxFiles.documentUri(sandboxRoot))
                                                }.onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        "没有可用的文件夹选择器，请手动输入路径",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                            },
                                            shape = CircleShape
                                        ) { Text("选择文件夹") }
                                        OutlinedButton(
                                            onClick = {
                                                if (!SandboxFiles.hasPermission(context)) {
                                                    requestFileAccess()
                                                } else if (!SandboxFiles.openFolder(context, sandboxRoot)) {
                                                    Toast.makeText(
                                                        context,
                                                        "没有可用的文件管理器，沙盒位于：${sandboxRoot.absolutePath}",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                            },
                                            shape = CircleShape
                                        ) { Text("打开文件夹") }
                                    }
                                    if (!sandboxIsDefault) {
                                        TextButton(onClick = { viewModel.setSandboxPath("") }) {
                                            Text("恢复默认沙盒")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsPage.CHAT_APPEARANCE -> {
                        item { SectionLabel("对话") }
                        item {
                            SettingsCard {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.ArrowDownward,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "自动跟随输出",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "开启后思考与回答持续输出时页面自动贴到底部；关闭后只有你滑到底或点「到底部」，页面才移动。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.autoFollowStreaming,
                                            onCheckedChange = viewModel::setAutoFollowStreaming
                                        )
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    Spacer(Modifier.height(14.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.PhotoSizeSelectLarge,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "压缩图片后再上传",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "开启后把图片长边压到 1024、质量 70 再发送，明显减少图片 token；关闭则保留更多细节，消耗更大。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.imageCompressionEnabled,
                                            onCheckedChange = viewModel::setImageCompressionEnabled
                                        )
                                    }
                                }
                            }
                        }

                        item { Spacer(Modifier.height(12.dp)) }
                        item { SectionLabel("外观与排版") }
                        item {
                            SettingsCard {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        "外观",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        DarkModeChip(
                                            text = "跟随系统",
                                            icon = Icons.Rounded.SettingsBrightness,
                                            selected = settings.darkMode == "system",
                                            onClick = { viewModel.setDarkMode("system") }
                                        )
                                        DarkModeChip(
                                            text = "浅色",
                                            icon = Icons.Rounded.LightMode,
                                            selected = settings.darkMode == "light",
                                            onClick = { viewModel.setDarkMode("light") }
                                        )
                                        DarkModeChip(
                                            text = "深色",
                                            icon = Icons.Rounded.DarkMode,
                                            selected = settings.darkMode == "dark",
                                            onClick = { viewModel.setDarkMode("dark") }
                                        )
                                    }
                                    Spacer(Modifier.height(18.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Spacer(Modifier.height(14.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.FormatSize,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            "字体大小",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            "${(settings.chatFontScale * 100).roundToInt()}%",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Text(
                                        "调节对话中提问与回答的正文大小，标题、公式与代码一起缩放。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("A", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Slider(
                                            value = settings.chatFontScale,
                                            onValueChange = viewModel::setChatFontScale,
                                            valueRange = 0.8f..1.6f,
                                            steps = 7,
                                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                                        )
                                        Text("A", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(
                                        "预览：设 f(x) = x²，则导数 f′(x) = 2x。",
                                        fontSize = (16f * settings.chatFontScale).sp,
                                        lineHeight = (25f * settings.chatFontScale).sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (settings.chatFontScale != 1f) {
                                        TextButton(onClick = { viewModel.setChatFontScale(1f) }) {
                                            Text("恢复标准大小")
                                        }
                                    }
                                    Spacer(Modifier.height(18.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    Spacer(Modifier.height(14.dp))
                                    Text(
                                        "会话列表默认方式",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        "文件夹可手动整理或让 AI 整理；日期模式按 Windows 风格分组。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        DarkModeChip(
                                            text = "文件夹",
                                            icon = Icons.Rounded.Folder,
                                            selected = settings.listMode == ListMode.FOLDERS,
                                            onClick = { viewModel.setListMode(ListMode.FOLDERS) }
                                        )
                                        DarkModeChip(
                                            text = "按日期",
                                            icon = Icons.Rounded.Language,
                                            selected = settings.listMode == ListMode.DATE,
                                            onClick = { viewModel.setListMode(ListMode.DATE) }
                                        )
                                    }
                                }
                            }
                        }

                        item { Spacer(Modifier.height(12.dp)) }
                        item { SectionLabel("截屏") }
                        item {
                            SettingsCard {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            Icons.Rounded.PhotoCamera,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "截屏悬浮按钮",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                "适合平板：开启后在屏幕上显示可拖动的截屏按钮，单击即可截屏并进入裁剪页。开启时会立即请求一次录屏授权，之后点按钮不再弹窗。",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = settings.screenshotEnabled,
                                            onCheckedChange = { enabled ->
                                                if (!enabled) {
                                                    viewModel.setScreenshotEnabled(false)
                                                    ScreenshotOverlayService.stop(context)
                                                    ScreenCaptureService.disarm(context)
                                                } else if (Settings.canDrawOverlays(context)) {
                                                    viewModel.setScreenshotEnabled(true)
                                                    ScreenshotOverlayService.start(context)
                                                    ScreenCaptureActivity.requestArm(context)
                                                } else {
                                                    Toast.makeText(
                                                        context,
                                                        "请允许 Smath 显示在其他应用上层",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                    runCatching {
                                                        overlayPermissionLauncher.launch(
                                                            Intent(
                                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                                Uri.parse("package:${context.packageName}")
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        )
                                    }
                                    if (settings.screenshotEnabled) {
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            "已开启。蓝色“截”按钮可拖动；截屏时会请求一次系统录屏授权。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SettingsPage.DATA_MANAGEMENT -> {
                        val exportableConversation = activeConversation?.takeIf { it.messages.isNotEmpty() }
                        item { SectionLabel("导出会话") }
                        item {
                            SettingsCard {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable(enabled = exportableConversation != null && !exporting) {
                                                val conv = exportableConversation ?: return@clickable
                                                pendingExportKind = "markdown"
                                                exportTarget = conv
                                                createMarkdownExport.launch(ConversationExport.suggestedMarkdownName(conv))
                                            }
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Rounded.Description,
                                            contentDescription = null,
                                            tint = if (exportableConversation != null) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            },
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "导出当前对话为 Markdown",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = if (exportableConversation != null) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                                }
                                            )
                                            Text(
                                                exportableConversation?.title?.ifBlank { "当前对话" }
                                                    ?: "当前没有可导出的对话",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 6.dp),
                                        color = MaterialTheme.colorScheme.outlineVariant
                                    )

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable(enabled = data.conversations.isNotEmpty() && !exporting) {
                                                pendingExportKind = "zip"
                                                exportTarget = null
                                                createZipExport.launch(ConversationExport.suggestedZipName())
                                            }
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Rounded.FolderZip,
                                            contentDescription = null,
                                            tint = if (data.conversations.isNotEmpty()) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            },
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "导出全部对话（ZIP）",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = if (data.conversations.isNotEmpty()) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                                }
                                            )
                                            Text(
                                                "共 ${data.conversations.size} 个对话（含图片与完整记录）",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Icon(
                                            Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    if (exporting) {
                                        Spacer(Modifier.height(6.dp))
                                        LoadingRow("正在导出，请稍候…")
                                    }
                                }
                            }
                        }

                        item { Spacer(Modifier.height(12.dp)) }
                        item { SectionLabel("Token 消耗") }
                        item {
                            TokenUsageCard(usage = data.usage, onClear = { confirmingClearUsage = true })
                        }

                        item {
                            if (confirmingClearUsage) {
                                SmathConfirmDialog(
                                    title = "清空用量统计？",
                                    message = "会把所有服务商与模型的累计 token、缓存命中记录一起清零，无法恢复。",
                                    confirmLabel = "清空",
                                    destructive = true,
                                    onDismiss = { confirmingClearUsage = false },
                                    onConfirm = {
                                        confirmingClearUsage = false
                                        viewModel.clearTokenUsage()
                                    }
                                )
                            }
                        }
                    }

                    SettingsPage.SYSTEM -> {
                        item { SectionLabel("检查更新") }
                        item {
                            UpdateCard(
                                currentVersion = appVersion,
                                source = settings.updateSource,
                                onSourceChange = viewModel::setUpdateSource,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        item { Spacer(Modifier.height(12.dp)) }
                        item { SectionLabel("关于") }
                        item {
                            SettingsCard {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        SmathLogo(size = 38)
                                        Spacer(Modifier.width(11.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "Smath",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                "Android 原生 · Kotlin / Compose",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            appVersion,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        "支持文字、图片与文件上传对话。回答由所选模型生成，AI 整理只会读取会话标题和更新时间，不会上传完整聊天内容。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { provider ->
        SmathConfirmDialog(
            title = "删除服务商？",
            message = "将移除「${provider.name}」及其本地 API Key 配置。",
            confirmLabel = "删除",
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                viewModel.deleteProvider(provider.id)
                deleteTarget = null
            }
        )
    }

    if (showAddProvider) {
        ProviderSetupDialog(
            onDismiss = { showAddProvider = false },
            onConfirm = { name, baseUrl, models, apiKey ->
                showAddProvider = false
                val id = viewModel.addProvider(name, baseUrl, models, apiKey)
                if (id == null) {
                    Toast.makeText(context, "请填写 Base URL 和至少一个模型", Toast.LENGTH_SHORT).show()
                } else {
                    expandedProviderId = id
                }
            }
        )
    }

    editingPreset?.let { preset ->
        PresetConfigSheet(
            preset = preset,
            locked = false,
            isNew = editingPresetIsNew,
            onDismiss = {
                editingPreset = null
                editingPresetIsNew = false
            },
            onSave = {
                if (editingPresetIsNew) viewModel.addPreset(it) else viewModel.updatePreset(it)
            },
            onReset = {
                if (!editingPresetIsNew) {
                    viewModel.resetPresetToDefault(preset.id)
                    editingPreset = null
                    editingPresetIsNew = false
                }
            },
            onDelete = if (!editingPresetIsNew && !preset.builtIn) {
                { viewModel.deletePreset(preset.id) }
            } else {
                null
            },
            drawingEnabled = settings.drawingAgentEnabled,
            calcEnabled = settings.calculatorAgentEnabled || settings.linearAlgebraAgentEnabled,
            leanEnabled = settings.leanAgentEnabled
        )
    }

    if (showLinalgSample) {
        LinalgSampleDialog(dark = dark, onDismiss = { showLinalgSample = false })
    }

    if (showLeanDocuments) {
        LeanDocumentsDialog(
            exportMode = leanDocumentsForExport,
            onDismiss = { showLeanDocuments = false }
        )
    }

    if (editingGlobalPrompt) {
        GlobalPromptDialog(
            initial = settings.globalPrompt,
            onDismiss = { editingGlobalPrompt = false },
            onSave = {
                viewModel.setGlobalPrompt(it)
                editingGlobalPrompt = false
            }
        )
    }
}

@Composable
private fun ProviderSetupDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, baseUrl: String, models: List<String>, apiKey: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var modelsText by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var showModelDiscovery by remember { mutableStateOf(false) }
    val models = parseModels(modelsText)
    val urlFilled = baseUrl.isNotBlank()
    val canSubmit = urlFilled && models.isNotEmpty()

    SmathDialog(
        title = "添加服务商",
        subtitle = "任何 OpenAI 兼容接口都可以接入",
        icon = Icons.Rounded.Add,
        onDismiss = onDismiss,
        footer = {
            OutlinedButton(onClick = onDismiss, shape = CircleShape) { Text("取消") }
            Button(
                onClick = { if (canSubmit) onConfirm(name, baseUrl, models, apiKey) },
                enabled = canSubmit,
                shape = CircleShape
            ) { Text("添加") }
        }
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("名称") },
            placeholder = { Text("例如：阿里云百炼") },
            shape = RoundedCornerShape(13.dp)
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Base URL") },
            placeholder = { Text("https://api.example.com/v1") },
            leadingIcon = {
                Icon(
                    Icons.Rounded.Language,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            supportingText = { Text("通常以 /v1 结尾，省略协议时自动补 https://") },
            shape = RoundedCornerShape(13.dp),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = modelsText,
            onValueChange = { modelsText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("模型") },
            placeholder = { Text("每行一个，例如 deepseek-v3") },
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(13.dp),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("API Key（可稍后再填）") },
            placeholder = { Text("sk-...") },
            leadingIcon = {
                Icon(
                    Icons.Rounded.Key,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            shape = RoundedCornerShape(13.dp)
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { showModelDiscovery = true },
            enabled = urlFilled,
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape
        ) { Text("一键获取模型") }
    }

    if (showModelDiscovery) {
        ModelDiscoveryDialog(
            baseUrl = baseUrl,
            apiKey = apiKey,
            existingModels = models,
            onDismiss = { showModelDiscovery = false },
            onMerge = { selected ->
                modelsText = ProviderModelsApi.mergeModels(models, selected).joinToString("\n")
                showModelDiscovery = false
            }
        )
    }
}

@Composable
private fun LeanDocumentsDialog(exportMode: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val recent by LeanClient.recentDocument.collectAsStateWithLifecycle()
    val snapshot = recent ?: LeanClient.exampleDocument()
    val snapshotText = snapshot.asMarkdown()
    val fullText = remember(recent) {
        LeanClient.interfaceDocumentation() + "\n\n---\n\n" + snapshotText
    }

    SmathDialog(
        title = if (exportMode) "输出请求文档" else "查看请求文档",
        subtitle = "接口约定与最近一次实际 ping/check；密钥均已脱敏",
        icon = Icons.Rounded.Science,
        onDismiss = onDismiss,
        footer = {
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(fullText))
                    Toast.makeText(context, "请求文档已复制（密钥已脱敏）", Toast.LENGTH_SHORT).show()
                }
            ) { Text("复制") }
            if (exportMode) {
                TextButton(
                    onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, fullText)
                        }
                        context.startActivity(Intent.createChooser(share, "输出 Lean 请求文档"))
                    }
                ) { Text("分享") }
            }
            Button(onClick = onDismiss, shape = CircleShape) { Text("关闭") }
        }
    ) {
        Text("接口约定", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        SelectionContainer {
            Text(
                LeanClient.interfaceDocumentation(),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            if (recent == null) "请求/输出示例（未执行，非真实输出）" else "最近一次真实请求/输出",
            style = MaterialTheme.typography.titleSmall,
            color = if (recent == null) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        SelectionContainer {
            Text(
                snapshotText,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun GlobalPromptCard(prompt: String, onEdit: () -> Unit) {
    SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "默认全局提示词",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        "新对话开始时注入一次，修改后只影响之后创建的新对话。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onEdit) { Text("查看/修改") }
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            ) {
                Text(
                    prompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun GlobalPromptDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var text by remember(initial) { mutableStateOf(initial) }
    SmathDialog(
        title = "全局提示词",
        subtitle = "会作为每个新对话系统提示词的第一部分；清空后恢复默认内容。",
        icon = Icons.Rounded.SettingsBrightness,
        onDismiss = onDismiss,
        footer = {
            TextButton(onClick = { text = BASE_AGENT_PROMPT }) { Text("恢复默认") }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onDismiss) { Text("取消") }
            Spacer(Modifier.width(10.dp))
            Button(onClick = { onSave(text) }) { Text("保存") }
        }
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 8,
            maxLines = 14,
            shape = RoundedCornerShape(16.dp),
            textStyle = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun ProviderCard(
    provider: ProviderConfig,
    active: Boolean,
    activeModel: String,
    expanded: Boolean,
    canDelete: Boolean,
    onToggle: () -> Unit,
    onUse: () -> Unit,
    onSelectModel: (String) -> Unit,
    onUpdate: (ProviderConfig) -> Unit,
    onDelete: () -> Unit
) {
    var revealKey by remember(provider.id) { mutableStateOf(false) }
    var modelsText by remember(provider.id) {
        mutableStateOf(provider.models.joinToString("\n"))
    }
    var showModelDiscovery by remember(provider.id) { mutableStateOf(false) }
    LaunchedEffect(provider.models) {
        modelsText = provider.models.joinToString("\n")
    }
    val color = providerKindColor(provider.kind)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            if (active) 1.5.dp else 1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 15.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(color.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            provider.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (active) {
                            Spacer(Modifier.width(7.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    "使用中",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = if (provider.hasKey) {
                            "${providerKindLabel(provider.kind)} · 已配置 Key"
                        } else {
                            "${providerKindLabel(provider.kind)} · 未配置 Key"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (provider.hasKey) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error
                    )
                }
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(if (expanded) 90f else 0f),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(modifier = Modifier.padding(15.dp)) {
                    if (!provider.hasKey) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.errorContainer,
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "填入 API Key 后即可使用此服务商。",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    OutlinedTextField(
                        value = provider.apiKey,
                        onValueChange = { onUpdate(provider.copy(apiKey = it.trim())) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("API Key") },
                        placeholder = { Text("sk-...") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Key,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            IconButton(onClick = { revealKey = !revealKey }) {
                                Icon(
                                    if (revealKey) Icons.Rounded.VisibilityOff
                                    else Icons.Rounded.Visibility,
                                    contentDescription = if (revealKey) "隐藏 Key" else "显示 Key",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        visualTransformation = if (revealKey) VisualTransformation.None
                        else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(13.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Key 仅保存在本机应用私有目录；发起请求时只会发送给你选择的模型服务商。",
                            style = MaterialTheme.typography.labelMedium,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = provider.baseUrl,
                        onValueChange = { onUpdate(provider.copy(baseUrl = it.trim())) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Base URL") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Language,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        shape = RoundedCornerShape(13.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    )

                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = modelsText,
                        onValueChange = { text ->
                            modelsText = text
                            val models = parseModels(text)
                            onUpdate(
                                provider.copy(
                                    models = models,
                                    defaultModel = when {
                                        models.isEmpty() -> ""
                                        models.contains(provider.defaultModel) -> provider.defaultModel
                                        else -> models.first()
                                    }
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("模型列表") },
                        placeholder = { Text("每行一个，或用逗号分隔") },
                        minLines = 2,
                        maxLines = 5,
                        shape = RoundedCornerShape(13.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showModelDiscovery = true },
                        enabled = provider.baseUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape
                    ) { Text("一键获取模型") }

                    val models = provider.models
                    if (models.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "选择模型与上下文长度",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "接近所选上下文长度（85%）时自动压缩（非分支对话）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                        Spacer(Modifier.height(4.dp))
                        models.forEach { model ->
                            val chosen = active && activeModel == model
                            val effectiveCtx = contextWindowFor(model, provider)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectModel(model) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(17.dp)
                                            .background(
                                                if (chosen) MaterialTheme.colorScheme.primary
                                                else Color.Transparent,
                                                CircleShape
                                            )
                                            .then(
                                                if (!chosen) Modifier.border(
                                                    1.5.dp,
                                                    MaterialTheme.colorScheme.outline,
                                                    CircleShape
                                                ) else Modifier
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (chosen) {
                                            Icon(
                                                Icons.Rounded.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(11.dp),
                                                tint = MaterialTheme.colorScheme.onPrimary
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(9.dp))
                                    Text(
                                        model,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (chosen) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        contextWindowLabel(effectiveCtx),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(
                                    modifier = Modifier.padding(start = 26.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "上下文",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    MODEL_CONTEXT_OPTIONS.forEach { (tokens, label) ->
                                        val selectedCtx = effectiveCtx == tokens
                                        Surface(
                                            onClick = {
                                                onUpdate(
                                                    provider.copy(
                                                        modelContextLengths = provider.contextLengths + (model to tokens)
                                                    )
                                                )
                                            },
                                            shape = CircleShape,
                                            color = if (selectedCtx) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                            },
                                            border = androidx.compose.foundation.BorderStroke(
                                                1.dp,
                                                if (selectedCtx) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.outlineVariant
                                                }
                                            )
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (selectedCtx) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (selectedCtx) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canDelete) {
                            TextButton(
                                onClick = onDelete,
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "删除",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (!active) {
                            Surface(
                                onClick = onUse,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    "使用此服务商",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showModelDiscovery) {
        ModelDiscoveryDialog(
            baseUrl = provider.baseUrl,
            apiKey = provider.apiKey,
            existingModels = provider.models,
            onDismiss = { showModelDiscovery = false },
            onMerge = { selected ->
                val merged = ProviderModelsApi.mergeModels(provider.models, selected)
                modelsText = merged.joinToString("\n")
                onUpdate(
                    provider.copy(
                        models = merged,
                        defaultModel = when {
                            merged.isEmpty() -> ""
                            provider.defaultModel in merged -> provider.defaultModel
                            else -> merged.first()
                        }
                    )
                )
                showModelDiscovery = false
            }
        )
    }
}

@Composable
private fun SettingsCategoryRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SearchSettingsCard(
    searchApiKey: String,
    searchCount: Int,
    webSearchByDefault: Boolean,
    showSearchCitations: Boolean,
    onSearchKeyChange: (String) -> Unit,
    onSearchCountChange: (Int) -> Unit,
    onToggleDefault: (Boolean) -> Unit,
    onToggleShowCitations: (Boolean) -> Unit
) {
    var reveal by remember { mutableStateOf(false) }
    SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            RoundedCornerShape(11.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Public,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "DeepSeek 官方联网搜索",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        "由 DeepSeek 的 /v1/tools/search 提供",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "搜索会先读取标题、摘要与链接，再把结果作为上下文交给当前模型；搜索结果被视为不可信内容。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = searchApiKey,
                onValueChange = onSearchKeyChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索 API Key（可选）") },
                placeholder = { Text("留空则复用 DeepSeek 官方 Key") },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Key,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    IconButton(onClick = { reveal = !reveal }) {
                        Icon(
                            if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                visualTransformation = if (reveal) VisualTransformation.None
                else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                shape = RoundedCornerShape(13.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp
                )
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "按 DeepSeek 官方搜索接口计费，仅成功请求计数；失败或无结果不产生费用。",
                style = MaterialTheme.typography.labelMedium,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("每次搜索返回条数", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "1 - 20 条",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { onSearchCountChange(searchCount - 1) },
                    enabled = searchCount > 1
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = "减少")
                }
                Text(
                    searchCount.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.width(28.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                IconButton(
                    onClick = { onSearchCountChange(searchCount + 1) },
                    enabled = searchCount < 20
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "增加")
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("新对话默认开启联网", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "可在输入框上方的「联网」按钮临时开关",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = webSearchByDefault, onCheckedChange = onToggleDefault)
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("显示搜索来源", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "关闭后不展示回答底部的参考来源卡片，也不要求模型在正文中标注来源编号",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = showSearchCitations, onCheckedChange = onToggleShowCitations)
            }
        }
    }
}

@Composable
private fun PresetRow(
    preset: AgentPreset,
    selecting: Boolean,
    selected: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(15.dp),
        color = if (selected && selecting) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected && selecting) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(start = if (selecting) 4.dp else 14.dp, end = 6.dp)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selecting) {
                Checkbox(checked = selected, onCheckedChange = { onClick() })
            }
            Column(Modifier.weight(1f)) {
                Text(
                    preset.name,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    preset.summary(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onMoveUp,
                enabled = canMoveUp,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "上移",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onMoveDown,
                enabled = canMoveDown,
                modifier = Modifier.size(30.dp)
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "下移",
                    modifier = Modifier.size(18.dp)
                )
            }
            if (!selecting) {
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DarkModeChip(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = {
            Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
        },
        label = { Text(text, fontSize = 12.sp) }
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        content()
    }
}

private fun providerKindLabel(kind: String): String = when (kind) {
    "deepseek" -> "DeepSeek 官方"
    "chatgpt" -> "OpenAI 官方"
    else -> "自定义 · OpenAI 兼容"
}

private fun parseModels(text: String): List<String> =
    text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

@Composable
private fun LinalgSampleDialog(dark: Boolean, onDismiss: () -> Unit) {
    val sample = remember { LinearAlgebraTool.sample() }
    val results = remember(sample) { LinearAlgebraTool.runBlock(sample) }
    val markdown = remember(results) {
        results.joinToString("\n\n") { item ->
            if (item.error.isNullOrBlank()) {
                val tex = item.latex?.takeIf { it.isNotBlank() }
                if (tex != null) {
                    "`${item.command}`\n\n\$\$$tex\$\$"
                } else {
                    "`${item.command}`\n\n`${item.plain}`"
                }
            } else {
                "`${item.command}`\n\n> ⚠️ ${item.error}"
            }
        }
    }
    SmathDialog(
        title = "线性代数工具示例",
        subtitle = "下面的结果都由本机符号引擎实时算出，不经过模型编造",
        icon = Icons.Rounded.Functions,
        onDismiss = onDismiss,
        footer = {
            Button(onClick = onDismiss, shape = CircleShape) { Text("知道了") }
        }
    ) {
        MarkdownView(markdown = markdown, dark = dark)
    }
}

/** 把 token 数换成「M」为单位的展示文本。 */
internal fun formatTokensM(value: Long): String {
    if (value <= 0) return "0"
    val millions = value / 1_000_000.0
    return when {
        millions >= 100 -> "${"%.0f".format(millions)} M"
        millions >= 1 -> "${"%.2f".format(millions)} M"
        millions >= 0.01 -> "${"%.3f".format(millions)} M"
        else -> "<0.01 M"
    }
}

@Composable
private fun TokenUsageCard(usage: List<TokenUsage>, onClear: () -> Unit) {
    val total = usage.sumOf { it.totalTokens }
    val totalPrompt = usage.sumOf { it.promptTokens }
    val totalCached = usage.sumOf { it.cachedTokens }
    val totalRequests = usage.sumOf { it.requests }
    val overallRate = if (totalPrompt <= 0) 0f else (totalCached.toFloat() / totalPrompt).coerceIn(0f, 1f)
    SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.DataUsage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "累计 ${formatTokensM(total)} token",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        if (usage.isEmpty()) {
                            "还没有统计数据，发起一次对话后自动记录。"
                        } else {
                            "输入 ${formatTokensM(totalPrompt)} · 缓存命中 ${"%.0f".format(overallRate * 100)}% · ${totalRequests} 次请求"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (usage.isNotEmpty()) {
                    TextButton(onClick = onClear) { Text("清空") }
                }
            }
            if (usage.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                usage.forEach { item ->
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.providerName.ifBlank { item.providerId },
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                item.model.ifBlank { "未指定模型" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                formatTokensM(item.totalTokens),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "输入 ${formatTokensM(item.promptTokens)} · 输出 ${formatTokensM(item.completionTokens)} · 缓存 ${"%.0f".format(item.cacheRate * 100)}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
