package com.smath.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.smath.app.agent.PARAM_MAX_SAMPLES
import com.smath.app.agent.PARAM_MIN_SAMPLES
import com.smath.app.agent.PaintCommand
import com.smath.app.agent.PaintDocument
import com.smath.app.agent.evalMath
import com.smath.app.agent.parsePaint
import com.smath.app.data.AgentPreset
import com.smath.app.data.ApiErrorInfo
import com.smath.app.data.AttachedFile
import com.smath.app.data.ChatMessage
import com.smath.app.data.Citation
import com.smath.app.data.ContextReference
import com.smath.app.data.ToolCallRecord
import com.smath.app.data.TurnStatistics
import com.smath.app.util.FileAttachmentUtils
import com.smath.app.util.TimeUtils
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private val V3ContentWidth = 880.dp

@Composable
internal fun V3ChatTopBar(
    title: String,
    presetName: String,
    providerName: String,
    modelName: String,
    providerColor: Color,
    onMenu: () -> Unit,
    onNewChat: () -> Unit,
    onPickModel: () -> Unit,
    onOpenPresets: () -> Unit,
    showCompress: Boolean = true,
    compressing: Boolean = false,
    canCompress: Boolean = false,
    onCompress: () -> Unit = {}
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onMenu) {
                    Icon(Icons.Rounded.Menu, contentDescription = "会话列表")
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = title.ifBlank { "新对话" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Smath 工作台",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onNewChat) {
                    Icon(Icons.Rounded.Add, contentDescription = "新对话")
                }
                if (showCompress) {
                    IconButton(
                        onClick = onCompress,
                        enabled = canCompress && !compressing
                    ) {
                        if (compressing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Compress,
                                contentDescription = "压缩上下文"
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = onPickModel,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SmallDot(providerColor, size = 7)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = modelName.ifBlank { "选择模型" },
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                        if (providerName.isNotBlank()) {
                            Text(
                                text = " · $providerName",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    onClick = onOpenPresets,
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = presetName.ifBlank { "Agent 预设" },
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        }
    }
}

@Composable
internal fun V3Welcome(
    presets: List<AgentPreset>,
    selectedPreset: AgentPreset?,
    onSelectPreset: (String) -> Unit,
    onOpenPresets: () -> Unit,
    onAddPreset: () -> Unit,
    branchMode: Boolean,
    onToggleBranchMode: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 42.dp, bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SmathLogo(size = 48)
        Spacer(Modifier.height(18.dp))
        Text(
            text = "今天想解决什么问题？",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(7.dp))
        Text(
            text = "数学、英语、知识梳理，或任何值得弄清楚的事",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(30.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "工作方式",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpenPresets) { Text("管理预设") }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(presets, key = { it.id }) { preset ->
                Surface(
                    onClick = { onSelectPreset(preset.id) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (preset.id == selectedPreset?.id) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                    } else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (preset.id == selectedPreset?.id) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            v3PresetIcon(preset),
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                            tint = if (preset.id == selectedPreset?.id) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(preset.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
            item(key = "add-preset") {
                OutlinedButton(onClick = onAddPreset, shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建")
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onToggleBranchMode(!branchMode) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.CallSplit,
                contentDescription = null,
                tint = if (branchMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("复杂分支对话", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    "每轮问答形成节点，可对比和合并多条思路",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = branchMode, onCheckedChange = onToggleBranchMode)
        }
    }
}

@Composable
internal fun V3UserMessage(
    message: ChatMessage,
    canEdit: Boolean,
    onEdit: () -> Unit,
    onImageClick: (String) -> Unit,
    onFileClick: (AttachedFile) -> Unit = {},
    fontScale: Float = 1f
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Text(
            text = "你 · ${TimeUtils.formatRelative(message.createdAt)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 4.dp, bottom = 6.dp)
        )
        Column(
            modifier = Modifier.widthIn(max = 620.dp),
            horizontalAlignment = Alignment.End
        ) {
            if (message.contexts.isNotEmpty()) {
                Text(
                    text = message.contexts.joinToString("  ") { "@${it.title.ifBlank { "上下文" }}" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            if (message.imagePaths.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    reverseLayout = true,
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    itemsIndexed(message.imagePaths, key = { index, path -> "${message.id}-$index-$path" }) { _, path ->
                        AsyncImage(
                            model = File(path),
                            contentDescription = "上传的图片，点击预览",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(116.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onImageClick(path) }
                        )
                    }
                }
            }
            if (message.files.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    reverseLayout = true,
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    itemsIndexed(message.files, key = { index, file -> "${message.id}-file-$index-${file.id}" }) { _, file ->
                        V3FileChip(file = file, onClick = { onFileClick(file) })
                    }
                }
            }
            if (message.content.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.76f),
                    shape = RoundedCornerShape(18.dp, 18.dp, 5.dp, 18.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = message.content,
                            style = MaterialTheme.typography.bodyLarge.let {
                                it.copy(
                                    fontSize = it.fontSize * fontScale,
                                    lineHeight = it.lineHeight * fontScale
                                )
                            },
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp)
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (message.content.isNotBlank()) {
                    TextButton(onClick = { copyChatText(context, message.content) }) {
                        Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (canEdit) {
                    TextButton(onClick = onEdit) {
                        Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("修改", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun V3AssistantMessage(
    message: ChatMessage,
    dark: Boolean,
    drawingCanvasSize: Int,
    thinkingExpanded: Boolean,
    onToggleThinking: () -> Unit,
    heights: MutableMap<String, Int>,
    onSegmentHeight: (String, Int) -> Unit,
    showSearchCitations: Boolean = true,
    canRetry: Boolean,
    onRetry: () -> Unit,
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
    fontScale: Float = 1f
) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        V3AssistantHeader(TimeUtils.formatRelative(message.createdAt))
        if (message.reasoning.isNotBlank()) {
            V3ReasoningBlock(
                reasoning = message.reasoning,
                finishedMs = message.thinkingMs,
                active = false,
                startedAt = 0L,
                dark = dark,
                expanded = thinkingExpanded,
                onToggleExpanded = onToggleThinking,
                drawingCanvasSize = drawingCanvasSize,
                heightKey = message.id + ":reasoning",
                heights = heights,
                onSegmentHeight = onSegmentHeight,
                fontScale = fontScale
            )
        }
        if (message.toolTrace.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            V3ToolTraceList(
                traces = message.toolTrace.map { it.toV3Trace() },
                ownerKey = message.id,
                dark = dark,
                drawingCanvasSize = drawingCanvasSize
            )
        }
        message.notice?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(8.dp))
            V3Notice(it)
        }
        if (message.content.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            SpecialAgentContent(
                markdown = message.content,
                dark = dark,
                drawingCanvasSize = drawingCanvasSize,
                streaming = false,
                modifier = Modifier.fillMaxWidth(),
                heightKey = message.id,
                heights = heights,
                onSegmentHeight = onSegmentHeight,
                fontScale = fontScale
            )
        }
        if (showSearchCitations && message.citations.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            V3Citations(message.citations)
        }
        message.error?.let {
            Spacer(Modifier.height(10.dp))
            V3ApiError(it, canRetry, onRetry)
        }
        if (message.content.isNotBlank() || canRegenerate) {
            Row(
                modifier = Modifier.padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (message.content.isNotBlank()) {
                    TextButton(onClick = { copyChatText(context, message.content) }) {
                        Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (canRegenerate) {
                    TextButton(onClick = onRegenerate) {
                        Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重新生成", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun V3StreamingMessage(
    streaming: StreamingMessage,
    dark: Boolean,
    drawingCanvasSize: Int,
    thinkingExpanded: Boolean,
    onToggleThinking: () -> Unit,
    heights: MutableMap<String, Int>,
    onSegmentHeight: (String, Int) -> Unit,
    fontScale: Float = 1f
) {
    Column(Modifier.fillMaxWidth()) {
        V3AssistantHeader(streaming.phase, active = true)
        if (streaming.reasoning.isNotBlank()) {
            V3ReasoningBlock(
                reasoning = streaming.reasoning,
                finishedMs = streaming.stats.elapsedMs,
                active = true,
                startedAt = streaming.startedAt,
                dark = dark,
                expanded = thinkingExpanded,
                onToggleExpanded = onToggleThinking,
                drawingCanvasSize = drawingCanvasSize,
                heightKey = streaming.messageId + ":reasoning",
                heights = heights,
                onSegmentHeight = onSegmentHeight,
                fontScale = fontScale
            )
        }
        if (streaming.toolEvents.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            V3ToolTraceList(
                traces = streaming.toolEvents.map { it.toV3Trace() },
                ownerKey = streaming.messageId,
                dark = dark,
                drawingCanvasSize = drawingCanvasSize
            )
        }
        streaming.searchNotice?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(8.dp))
            V3Notice(it)
        }
        if (streaming.content.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            SpecialAgentContent(
                markdown = streaming.content,
                dark = dark,
                drawingCanvasSize = drawingCanvasSize,
                streaming = true,
                modifier = Modifier.fillMaxWidth(),
                heightKey = streaming.messageId,
                heights = heights,
                onSegmentHeight = onSegmentHeight,
                fontScale = fontScale
            )
        }
        Row(
            modifier = Modifier.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                strokeWidth = 1.7.dp,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = streaming.phase.ifBlank { "正在生成" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun V3AssistantHeader(subtitle: String, active: Boolean = false) {
    Row(
        modifier = Modifier.padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(25.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(8.dp))
        Text("Smath", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(7.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun V3ReasoningBlock(
    reasoning: String,
    finishedMs: Long,
    active: Boolean,
    startedAt: Long,
    dark: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    drawingCanvasSize: Int,
    heightKey: String? = null,
    heights: MutableMap<String, Int>? = null,
    onSegmentHeight: ((String, Int) -> Unit)? = null,
    fontScale: Float = 1f
) {
    var nowMs by remember(startedAt) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(active, startedAt) {
        if (active && startedAt > 0L) {
            while (true) {
                nowMs = SystemClock.elapsedRealtime()
                delay(500)
            }
        }
    }
    val elapsedMs = if (active && startedAt > 0L) (nowMs - startedAt).coerceAtLeast(0L) else finishedMs
    val lastLine = reasoning.lineSequence()
        .map { it.trim().trimStart('>', '#', '*', '-', ' ').trim() }
        .lastOrNull { it.isNotBlank() }
        .orEmpty()
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (active) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Icon(
                    Icons.Rounded.Psychology,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (active) "正在思考" else "思考过程",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (elapsedMs > 0L) {
                Spacer(Modifier.width(7.dp))
                Text(
                    text = v3Duration(elapsedMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                )
            }
            Spacer(Modifier.weight(1f))
            // 只有这块小区域响应点击：整行可点会在滑动收尾的误触里展开/收起思考，
            // 条目高度突变，用户看到的就是“界面瞬移”。
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起思考过程" else "展开思考过程",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!expanded && lastLine.isNotBlank()) {
            Text(
                text = lastLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 24.dp, bottom = 4.dp)
            )
        }
        if (expanded) {
            SpecialAgentContent(
                markdown = reasoning,
                dark = dark,
                drawingCanvasSize = drawingCanvasSize,
                streaming = active,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 5.dp, bottom = 4.dp),
                bodyFontSizeSp = MaterialTheme.typography.bodySmall.fontSize.value,
                heightKey = heightKey,
                heights = heights,
                onSegmentHeight = onSegmentHeight,
                fontScale = fontScale
            )
        }
    }
}

private data class V3ToolTrace(
    val id: String,
    val name: String,
    val label: String,
    val kind: String,
    val arguments: String,
    val result: String,
    val detail: String,
    val ok: Boolean,
    val elapsedMs: Long,
    val running: Boolean
)

private fun ToolCallRecord.toV3Trace() = V3ToolTrace(
    id = id,
    name = name,
    label = label,
    kind = kind,
    arguments = arguments,
    result = result,
    detail = result.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty(),
    ok = ok,
    elapsedMs = elapsedMs,
    running = false
)

private fun ToolEvent.toV3Trace() = V3ToolTrace(
    id = callId,
    name = label,
    label = label,
    kind = kind,
    arguments = arguments,
    result = result,
    detail = detail,
    ok = ok,
    elapsedMs = elapsedMs,
    running = running
)

@Composable
private fun V3ToolTraceList(
    traces: List<V3ToolTrace>,
    ownerKey: String,
    dark: Boolean,
    drawingCanvasSize: Int
) {
    val expandedStates = remember(ownerKey) { mutableStateMapOf<String, Boolean>() }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        traces.forEachIndexed { index, trace ->
            val key = trace.id.ifBlank { "${trace.name}-$index" }
            val expanded = expandedStates[key] == true
            V3ToolTraceCard(
                trace = trace,
                expanded = expanded,
                onToggle = { expandedStates[key] = !expanded },
                dark = dark,
                drawingCanvasSize = drawingCanvasSize
            )
        }
    }
}

@Composable
private fun V3ToolTraceCard(
    trace: V3ToolTrace,
    expanded: Boolean,
    onToggle: () -> Unit,
    dark: Boolean,
    drawingCanvasSize: Int
) {
    val title = trace.label.ifBlank { trace.name }.ifBlank { "工具调用" }
    val isLean = trace.kind.equals("lean", true) || trace.name.contains("lean", true)
    val isPaint = trace.kind.equals("paint", true) || trace.name.contains("paint", true) ||
        trace.name.contains("draw", true)
    val commands = remember(trace.arguments, isPaint) {
        if (isPaint) v3ArgumentField(trace.arguments, "commands") else null
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when {
                    trace.running -> CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 1.6.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    trace.ok -> Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = "成功",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    else -> Icon(
                        Icons.Rounded.ErrorOutline,
                        contentDescription = "失败",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!expanded && trace.detail.isNotBlank()) {
                        Text(
                            text = trace.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = when {
                        trace.running -> "运行中"
                        trace.elapsedMs > 0 -> v3Duration(trace.elapsedMs)
                        trace.ok -> "成功"
                        else -> "失败"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        trace.running -> MaterialTheme.colorScheme.primary
                        trace.ok -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.error
                    }
                )
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起工具详情" else "展开工具详情",
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggle)
                        .padding(3.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Column(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    if (isLean) {
                        V3ToolDocument(
                            title = "Lean 请求文档",
                            text = v3ArgumentField(trace.arguments, "code") ?: trace.arguments.ifBlank { "无代码参数" }
                        )
                        V3ToolDocument(
                            title = "Lean 输出文档",
                            text = trace.result.ifBlank { if (trace.running) "正在编译…" else "无输出" }
                        )
                    } else {
                        if (!commands.isNullOrBlank()) {
                            V3PaintToolPreview(
                                commands = commands,
                                running = trace.running,
                                dark = dark,
                                drawingCanvasSize = drawingCanvasSize
                            )
                        }
                        if (trace.arguments.isNotBlank()) {
                            V3ToolDocument(title = "参数", text = v3PrettyJson(trace.arguments))
                        }
                        V3ToolDocument(
                            title = "结果",
                            text = trace.result.ifBlank {
                                if (trace.running) "正在执行…" else trace.detail.ifBlank { "无文本输出" }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun V3ToolDocument(title: String, text: String) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { copyChatText(context, text) },
                enabled = text.isNotBlank(),
                modifier = Modifier.size(28.dp)
            ) {
                Icon(Icons.Rounded.ContentCopy, "复制$title", modifier = Modifier.size(14.dp))
            }
        }
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
        ) {
            SelectionContainer {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(9.dp)
                )
            }
        }
    }
}

private fun v3ArgumentField(arguments: String, field: String): String? {
    if (arguments.isBlank()) return null
    return runCatching {
        val element = JsonParser.parseString(arguments).asJsonObject.get(field)
        when {
            element == null || element.isJsonNull -> null
            element.isJsonPrimitive -> element.asString
            else -> element.toString()
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

private fun v3PrettyJson(arguments: String): String = runCatching {
    GsonBuilder().setPrettyPrinting().create().toJson(JsonParser.parseString(arguments))
}.getOrDefault(arguments)

@Composable
private fun V3PaintToolPreview(
    commands: String,
    running: Boolean,
    dark: Boolean,
    drawingCanvasSize: Int
) {
    val document = remember(commands, running, drawingCanvasSize) {
        parsePaint(commands, drawingCanvasSize, complete = !running)
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            "绘图预览",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 5.dp)
        )
        DrawingCanvas(
            document = document,
            dark = dark,
            modifier = Modifier.clip(RoundedCornerShape(10.dp))
        )
        document.errors.take(3).forEach { error ->
            Text(
                "第${error.line}行第${error.column}列：${error.message}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/**
 * 工具轨迹中的只读绘图画布。复用公开 parsePaint 和同一套 PaintCommand 语义；
 * SpecialAgentContent 的画布是文件私有实现，因此这里保留独立的手势包装，不修改 Agent。
 */
@Composable
private fun DrawingCanvas(
    document: PaintDocument,
    dark: Boolean,
    modifier: Modifier = Modifier
) {
    var zoom by remember(document) { mutableFloatStateOf(1f) }
    var pan by remember(document) { mutableStateOf(Offset.Zero) }
    val currentZoom by rememberUpdatedState(zoom)
    val currentPan by rememberUpdatedState(pan)
    val gridColor = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.10f)
    val axisColor = if (dark) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.55f)
    val textMeasurer = rememberTextMeasurer()
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(document.width.toFloat() / document.height.toFloat())
            .background(if (dark) Color(0xFF0B111B) else Color.White)
            .pointerInput(document.width, document.height) {
                detectTransformGestures { _, panChange, zoomChange, _ ->
                    val nextZoom = (currentZoom * zoomChange).coerceIn(0.25f, 8f)
                    if (nextZoom.isFinite()) {
                        zoom = nextZoom
                        pan = Offset(
                            (currentPan.x + panChange.x).coerceIn(-100000f, 100000f),
                            (currentPan.y + panChange.y).coerceIn(-100000f, 100000f)
                        )
                    }
                }
            }
    ) {
        val halfW = size.width / 2f
        val halfH = size.height / 2f
        val fit = min(size.width / document.width.coerceAtLeast(1), size.height / document.height.coerceAtLeast(1))
            .coerceAtLeast(0.0001f)
        val drawScale = (zoom * fit).coerceAtLeast(0.0001f)
        val docLeft = (-halfW - pan.x) / drawScale
        val docRight = (halfW - pan.x) / drawScale
        document.commands.forEach { command ->
            if (command is PaintCommand.Axes) {
                drawV3PaintGrid(
                    command.scale.toFloat(), command.gridStep.toFloat(), drawScale,
                    pan, size, gridColor, axisColor
                )
            }
        }
        clipRect {
            withTransform({
                translate(halfW + pan.x, halfH + pan.y)
                scale(drawScale, drawScale, pivot = Offset.Zero)
            }) {
                var currentColor = if (dark) Color.White else Color.Black
                var currentStroke = 2f
                document.commands.forEach { command ->
                    when (command) {
                        is PaintCommand.Axes -> Unit
                        is PaintCommand.Color -> currentColor = Color(command.red, command.green, command.blue)
                        is PaintCommand.StrokeWidth -> currentStroke = command.width.toFloat()
                        is PaintCommand.Text -> {
                            val layout = textMeasurer.measure(
                                AnnotatedString(command.text),
                                style = TextStyle(
                                    color = currentColor,
                                    fontSize = (10f * command.scale.toFloat()).sp
                                )
                            )
                            val baseline = if (layout.lineCount > 0) layout.getLineBaseline(0) else 0f
                            drawText(layout, topLeft = Offset(command.x.toFloat(), -command.y.toFloat() - baseline))
                        }
                        is PaintCommand.FunctionPlot -> {
                            val path = Path()
                            var started = false
                            var px = docLeft
                            val step = (2f / drawScale).coerceAtLeast(0.02f)
                            var guard = 0
                            while (px <= docRight && guard < 6000) {
                                val y = runCatching { evalMath(command.expression, px / command.scale) }.getOrNull()
                                if (y == null || !y.isReal() || !y.re.isFinite()) {
                                    started = false
                                } else {
                                    val sy = (-y.re * command.scale).toFloat()
                                    if (!sy.isFinite()) {
                                        started = false
                                    } else if (!started) {
                                        path.moveTo(px, sy)
                                        started = true
                                    } else path.lineTo(px, sy)
                                }
                                px += step
                                guard++
                            }
                            drawPath(path, currentColor, style = Stroke(width = currentStroke / drawScale))
                        }
                        is PaintCommand.Parametric -> {
                            val path = Path()
                            var started = false
                            val samples = command.samples.coerceIn(PARAM_MIN_SAMPLES, PARAM_MAX_SAMPLES)
                            for (index in 0..samples) {
                                val t = command.tStart + (command.tEnd - command.tStart) * index.toDouble() / samples
                                val xv = runCatching { evalMath(command.xExpression, t) }.getOrNull()
                                val yv = runCatching { evalMath(command.yExpression, t) }.getOrNull()
                                if (xv == null || yv == null || !xv.isReal() || !yv.isReal() ||
                                    !xv.re.isFinite() || !yv.re.isFinite()
                                ) {
                                    started = false
                                    continue
                                }
                                val sx = (xv.re * command.scale).toFloat()
                                val sy = (-yv.re * command.scale).toFloat()
                                if (!sx.isFinite() || !sy.isFinite()) {
                                    started = false
                                    continue
                                }
                                if (!started) {
                                    path.moveTo(sx, sy)
                                    started = true
                                } else path.lineTo(sx, sy)
                            }
                            drawPath(path, currentColor, style = Stroke(width = currentStroke / drawScale))
                        }
                        is PaintCommand.Line -> drawLine(
                            currentColor,
                            Offset(command.x1.toFloat(), -command.y1.toFloat()),
                            Offset(command.x2.toFloat(), -command.y2.toFloat()),
                            strokeWidth = currentStroke / drawScale
                        )
                        is PaintCommand.Point -> drawCircle(
                            currentColor,
                            radius = currentStroke * 1.8f / drawScale,
                            center = Offset(command.x.toFloat(), -command.y.toFloat())
                        )
                    }
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawV3PaintGrid(
    scale: Float,
    step: Float,
    zoomScale: Float,
    pan: Offset,
    viewport: androidx.compose.ui.geometry.Size,
    gridColor: Color,
    axisColor: Color
) {
    val unit = scale * step * zoomScale
    if (!unit.isFinite() || unit <= 0f || viewport.width <= 0f || viewport.height <= 0f) return
    val stride = max(1.0, ceil(max(viewport.width, viewport.height) / unit / 400.0))
    val stepPx = (unit * stride).toFloat()
    if (!stepPx.isFinite() || stepPx <= 0f) return
    val originX = viewport.width / 2f + pan.x
    val originY = viewport.height / 2f + pan.y
    var x = originX - floor(originX / stepPx) * stepPx
    if (x < 0f) x += stepPx
    var guard = 0
    while (x <= viewport.width && guard++ < 500) {
        drawLine(gridColor, Offset(x, 0f), Offset(x, viewport.height), strokeWidth = 1f)
        x += stepPx
    }
    var y = originY - floor(originY / stepPx) * stepPx
    if (y < 0f) y += stepPx
    guard = 0
    while (y <= viewport.height && guard++ < 500) {
        drawLine(gridColor, Offset(0f, y), Offset(viewport.width, y), strokeWidth = 1f)
        y += stepPx
    }
    if (originX in 0f..viewport.width) {
        drawLine(axisColor, Offset(originX, 0f), Offset(originX, viewport.height), strokeWidth = 1.6f)
    }
    if (originY in 0f..viewport.height) {
        drawLine(axisColor, Offset(0f, originY), Offset(viewport.width, originY), strokeWidth = 1.6f)
    }
}

@Composable
private fun V3Notice(notice: String) {
    val failure = notice.startsWith("联网搜索未完成")
    val search = notice.startsWith("已联网搜索")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    failure -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                    search -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                }
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            if (failure) Icons.Rounded.ErrorOutline else Icons.Rounded.Public,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = if (failure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(7.dp))
        Text(
            notice,
            style = MaterialTheme.typography.labelSmall,
            color = if (failure) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun V3Citations(citations: List<Citation>) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 8.dp)) {
            Text(
                "参考来源 · ${citations.size}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            citations.forEachIndexed { index, citation ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(citation.url)))
                            }
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(22.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            citation.title.ifBlank { citation.url },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            listOf(citation.site, citation.date).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        Icons.Rounded.OpenInNew,
                        contentDescription = "打开来源",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun V3ApiError(error: ApiErrorInfo, canRetry: Boolean, onRetry: () -> Unit) {
    var showRaw by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.22f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    error.label.ifBlank { "请求失败" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (error.code > 0) Text("HTTP ${error.code}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            if (error.summary.isNotBlank()) {
                Text(error.summary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
            if (error.detail.isNotBlank()) {
                Text(error.detail, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canRetry) {
                    TextButton(onClick = onRetry) {
                        Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重试")
                    }
                }
                if (error.raw.isNotBlank()) {
                    TextButton(onClick = { showRaw = !showRaw }) {
                        Text(if (showRaw) "收起原始错误" else "原始错误")
                    }
                }
            }
            if (showRaw) {
                SelectionContainer {
                    Text(
                        error.raw,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        }
    }
}

@Composable
internal fun V3PendingBranchBanner(
    count: Int,
    nodeLabel: String?,
    onCancel: (() -> Unit)?,
    onOpenGraph: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f)
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.CallSplit, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (nodeLabel != null) "从 $nodeLabel 继续" else "创建新分支 · 已选 $count 个父节点",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (nodeLabel != null) "下一条提问会形成新的下游分支" else "查看拓扑可调整选择",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onOpenGraph) { Text("拓扑") }
            if (onCancel != null) {
                IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, "取消新建分支", modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

@Composable
internal fun V3Composer(
    input: String,
    onInputChange: (String) -> Unit,
    images: List<String>,
    onRemoveImage: (String) -> Unit,
    onPreviewImage: (String) -> Unit,
    onAddImage: () -> Unit,
    files: List<AttachedFile> = emptyList(),
    onRemoveFile: (AttachedFile) -> Unit = {},
    onPreviewFile: (AttachedFile) -> Unit = {},
    pickingFiles: Boolean = false,
    contexts: List<ContextReference>,
    onRemoveContext: (ContextReference) -> Unit,
    onAddContext: () -> Unit,
    branchMode: Boolean,
    pendingBranchCount: Int,
    onOpenGraph: () -> Unit,
    webSearch: Boolean,
    onToggleSearch: (Boolean) -> Unit,
    canViewAnswer: Boolean,
    onViewAnswer: () -> Unit,
    canJump: Boolean,
    onOpenJump: () -> Unit,
    canJumpBottom: Boolean,
    onJumpBottom: () -> Unit,
    generating: Boolean,
    stats: TurnStatistics,
    contextTokens: Long,
    contextWindow: Long,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp)
            .padding(top = 4.dp, bottom = 8.dp)
    ) {
        V3TurnStatsBar(stats = stats, contextTokens = contextTokens, contextWindow = contextWindow)
        Spacer(Modifier.height(6.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                1.dp,
                if (generating) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outlineVariant
            ),
            shadowElevation = 1.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp)) {
                if (contexts.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 5.dp)
                    ) {
                        items(contexts, key = { it.id }) { ref ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.58f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp, end = 3.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "@${ref.title.ifBlank { "上下文" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 170.dp)
                                    )
                                    IconButton(onClick = { onRemoveContext(ref) }, modifier = Modifier.size(25.dp)) {
                                        Icon(Icons.Rounded.Close, "移除引用", modifier = Modifier.size(13.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                if (images.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        itemsIndexed(images, key = { index, path -> "$index-$path" }) { _, path ->
                            Box {
                                AsyncImage(
                                    model = File(path),
                                    contentDescription = "待发送图片，点击预览",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .clickable { onPreviewImage(path) }
                                )
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "移除图片",
                                    tint = Color.White,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(3.dp)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.58f))
                                        .clickable { onRemoveImage(path) }
                                        .padding(4.dp)
                                )
                            }
                        }
                    }
                }
                if (files.isNotEmpty() || pickingFiles) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        items(files, key = { it.id }) { file ->
                            V3FileChip(
                                file = file,
                                onClick = { onPreviewFile(file) },
                                onRemove = { onRemoveFile(file) }
                            )
                        }
                        if (pickingFiles) {
                            item(key = "picking-files") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.8.dp)
                                        Spacer(Modifier.width(7.dp))
                                        Text("正在读取文件…", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
                BasicTextField(
                    value = input,
                    onValueChange = onInputChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 5.dp)
                        .heightIn(min = 44.dp, max = 160.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Default
                    ),
                    decorationBox = { innerTextField ->
                        // 单行时文字要在输入框里垂直居中，否则会贴在 44dp 高度的顶部显得偏上。
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (input.isEmpty()) {
                                Text(
                                    "给 Smath 发送消息",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                                )
                            }
                            innerTextField()
                        }
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onAddImage, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.AddCircleOutline, "添加图片或文件", modifier = Modifier.size(21.dp))
                        }
                        IconButton(
                            onClick = if (branchMode) onOpenGraph else onAddContext,
                            modifier = Modifier.size(34.dp)
                        ) {
                            if (branchMode) {
                                Icon(
                                    Icons.Rounded.CallSplit,
                                    "对话拓扑",
                                    modifier = Modifier.size(20.dp),
                                    tint = if (pendingBranchCount > 0) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                )
                            } else {
                                Text(
                                    "@",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (contexts.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        V3ComposerAction(
                            icon = Icons.Rounded.Public,
                            label = "联网",
                            selected = webSearch,
                            onClick = { onToggleSearch(!webSearch) }
                        )
                        if (canViewAnswer) {
                            V3ComposerAction(icon = Icons.Rounded.Subtitles, label = "回答", onClick = onViewAnswer)
                        }
                        if (canJump) {
                            V3ComposerAction(icon = Icons.Rounded.FormatListBulleted, label = "跳转", onClick = onOpenJump)
                        }
                        if (canJumpBottom) {
                            V3ComposerAction(icon = Icons.Rounded.ArrowDownward, label = "底部", onClick = onJumpBottom)
                        }
                    }
                    Spacer(Modifier.width(7.dp))
                    val enabled = input.isNotBlank() || images.isNotEmpty() || files.isNotEmpty()
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (generating || enabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .clickable(enabled = generating || enabled, onClick = if (generating) onStop else onSend),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (generating) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                            contentDescription = if (generating) "停止生成" else "发送",
                            tint = if (generating || enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(if (generating) 17.dp else 20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun V3ComposerAction(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun V3TurnStatsBar(stats: TurnStatistics, contextTokens: Long, contextWindow: Long) {
    val speed = if (stats.completionTokens > 0L && stats.elapsedMs > 0L) {
        stats.completionTokens * 1000.0 / stats.elapsedMs
    } else null
    val contextRatio = if (contextWindow > 0L) contextTokens.toFloat() / contextWindow else 0f
    val tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = buildString {
                append("${if (stats.steps > 0) 1 else 0} 轮 · ${stats.steps} 步")
                if (speed != null && speed > 0.0) append(" · ${v3Speed(speed)} tok/s")
            },
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1
        )
        V3StatsDivider()
        Text(
            "总 tok ${if (stats.totalTokens > 0) compactV3Tokens(stats.totalTokens) else "—"}",
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1
        )
        V3StatsDivider()
        Text(
            "缓存命中 ${if (stats.promptTokens > 0) percentV3Text(stats.cacheRate) else "—"}",
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1
        )
        V3StatsDivider()
        Text(
            "上下文 ${if (contextWindow > 0) percentV3Text(contextRatio) else "—"}",
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1
        )
    }
}

@Composable
private fun V3StatsDivider() {
    Text(
        "·",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(horizontal = 8.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun V3PresetLibrarySheet(
    presets: List<AgentPreset>,
    selectedPresetId: String,
    selectionEnabled: Boolean,
    branchMode: Boolean,
    branchModeEnabled: Boolean,
    onToggleBranchMode: (Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onConfigure: (AgentPreset) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 18.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Agent 预设", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (selectionEnabled) "选择本次新对话的工作方式" else "当前会话沿用创建时的预设",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onAdd) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("新建")
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                items(presets, key = { it.id }) { preset ->
                    val selected = preset.id == selectedPresetId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent)
                            .clickable(enabled = selectionEnabled) { onSelect(preset.id) }
                            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            v3PresetIcon(preset), null, modifier = Modifier.size(20.dp),
                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(preset.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                preset.summary(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (selected) Icon(Icons.Rounded.Check, "已选择", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        IconButton(onClick = { onConfigure(preset) }) {
                            Icon(Icons.Rounded.Settings, "配置 ${preset.name}", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.CallSplit, null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text("复杂分支对话", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (branchModeEnabled) "仅影响接下来创建的新会话" else "当前会话的分支模式已固定",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = branchMode,
                    onCheckedChange = if (branchModeEnabled) onToggleBranchMode else null,
                    enabled = branchModeEnabled
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun V3ConversationJumpSheet(
    messages: List<ChatMessage>,
    streaming: StreamingMessage?,
    onDismiss: () -> Unit,
    onJump: (Int) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(
                "跳转到会话位置",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Text(
                "选择一条消息，滚动到它的开头",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp)
            ) {
                itemsIndexed(messages, key = { _, message -> "jump-${message.id}" }) { index, message ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onJump(index) }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (message.isUser) "你" else "AI",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (message.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(30.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                v3JumpSnippet(message),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "#${index + 1} · ${TimeUtils.formatRelative(message.createdAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (streaming != null) {
                    item(key = "jump-streaming") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onJump(messages.size) }
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text("AI", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(30.dp))
                            Text(
                                streaming.content.ifBlank { streaming.reasoning }.lineSequence()
                                    .firstOrNull { it.isNotBlank() }?.trim()?.take(100) ?: streaming.phase,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun V3AttachmentSheet(
    onDismiss: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 20.dp)
        ) {
            Text("添加附件", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "拍照、相册选图，或打开系统文件选择器上传文档",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp, bottom = 14.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                V3AttachmentTile(
                    icon = Icons.Rounded.PhotoCamera,
                    title = "拍照",
                    subtitle = "拍摄并裁剪",
                    modifier = Modifier.weight(1f),
                    onClick = onCamera
                )
                V3AttachmentTile(
                    icon = Icons.Rounded.Image,
                    title = "相册",
                    subtitle = "选择图片",
                    modifier = Modifier.weight(1f),
                    onClick = onGallery
                )
                V3AttachmentTile(
                    icon = Icons.Rounded.UploadFile,
                    title = "文件",
                    subtitle = "系统选择器",
                    modifier = Modifier.weight(1f),
                    onClick = onFile
                )
            }
        }
    }
}

@Composable
private fun V3AttachmentTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun V3FileChip(
    file: AttachedFile,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f))
    ) {
        Row(
            modifier = Modifier
                .widthIn(min = 128.dp, max = 230.dp)
                .padding(start = 8.dp, end = if (onRemove != null) 4.dp else 10.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(7.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = FileAttachmentUtils.badgeLabel(file.name),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = FileAttachmentUtils.formatSize(file.sizeBytes) +
                        if (file.truncated) " · 已截断" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Rounded.Close, "移除文件", modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

@Composable
internal fun V3FilePreviewDialog(file: AttachedFile, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 28.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = FileAttachmentUtils.badgeLabel(file.name),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${FileAttachmentUtils.formatSize(file.sizeBytes)} · ${file.content.length} 字符" +
                                if (file.truncated) "（已截断）" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { copyChatText(context, file.content) }) {
                        Icon(Icons.Rounded.ContentCopy, "复制文件内容", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, "关闭")
                    }
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
                ) {
                    SelectionContainer {
                        Text(
                            text = file.content,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 440.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun V3ImagePreviewDialog(path: String, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(
                model = File(path),
                contentDescription = "图片预览",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(12.dp)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
            ) {
                Icon(Icons.Rounded.Close, "关闭", tint = Color.White)
            }
        }
    }
}

@Composable
internal fun V3ExportProgressDialog() {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Row(Modifier.padding(horizontal = 22.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.width(14.dp))
                Text("正在导出，请稍候…", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun V3CompressionDivider(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant
        )
        Text(
            text = "以上历史已压缩 · 点击查看摘要",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 10.dp)
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant
        )
    }
}

@Composable
internal fun V3CompressedSummaryDialog(summary: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 28.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Compress,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "已压缩上下文摘要",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { copyChatText(context, summary) }) {
                        Icon(Icons.Rounded.ContentCopy, "复制摘要", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, "关闭")
                    }
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
                ) {
                    SelectionContainer {
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 100.dp, max = 440.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun v3JumpSnippet(message: ChatMessage): String {
    val raw = message.content.ifBlank {
        message.reasoning.ifBlank {
            when {
                message.files.isNotEmpty() -> "文件：${message.files.joinToString("、") { it.name }}"
                message.imagePaths.isNotEmpty() -> "图片消息"
                else -> "（无内容）"
            }
        }
    }
    return raw.lineSequence()
        .map { it.trim().trimStart('#', '>', '*', '-', ' ') }
        .firstOrNull { it.isNotBlank() }
        .orEmpty()
        .take(100)
}

internal fun copyChatText(context: Context, text: String) {
    if (text.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Smath", text))
    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
}

private fun compactV3Tokens(value: Long): String = when {
    value <= 0 -> "0"
    value >= 1_000_000 -> trimV3Zero(value / 1_000_000.0) + "M"
    value >= 1_000 -> trimV3Zero(value / 1_000.0) + "K"
    else -> value.toString()
}

private fun percentV3Text(ratio: Float): String {
    val percent = (ratio.coerceIn(0f, 1f) * 100f).toDouble()
    return if (percent >= 10 || percent == 0.0) "${percent.toInt()}%"
    else String.format(Locale.CHINA, "%.1f%%", percent)
}

private fun v3Speed(value: Double): String = when {
    value >= 100 -> String.format(Locale.CHINA, "%.0f", value)
    value >= 10 -> String.format(Locale.CHINA, "%.1f", value)
    else -> String.format(Locale.CHINA, "%.2f", value)
}

private fun trimV3Zero(value: Double): String =
    String.format(Locale.CHINA, if (value >= 100) "%.0f" else "%.1f", value)

private fun v3Duration(ms: Long): String = when {
    ms <= 0L -> "0s"
    ms < 1000L -> "${ms}ms"
    ms < 10_000L -> String.format(Locale.CHINA, "%.1fs", ms / 1000.0)
    else -> "${ms / 1000}s"
}

private fun v3PresetIcon(preset: AgentPreset): ImageVector = when (preset.icon) {
    "math" -> Icons.Rounded.Calculate
    "english" -> Icons.Rounded.Translate
    "knowledge" -> Icons.Rounded.MenuBook
    "socratic" -> Icons.Rounded.Lightbulb
    else -> Icons.Rounded.Tune
}
