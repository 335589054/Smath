package com.smath.app.ui

/**
 * 拉取远端模型列表的结果。
 * error 非空表示这次没拿到（Key 没填、地址错、服务商不提供 /models），
 * 界面上要如实告诉用户，并保留手动填写的入口。
 */
data class RemoteModelsResult(
    val models: List<String> = emptyList(),
    /** 一句话结论，显示在标题附近。 */
    val error: String? = null,
    /** 详细诊断：试过哪些地址、各自返回什么，展开后显示。 */
    val detail: String? = null
)

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smath.app.api.ApiCallException
import com.smath.app.api.ChatApi
import com.smath.app.data.ProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 从服务商拉取模型列表后勾选（参考 RikkaHub 的 ModelPicker）。
 *
 * 以前用户得自己记住 "deepseek-chat" "gpt-4o-mini" 这些名字再手打进去，拼错就 404。
 * 现在点一下「从服务商获取」，App 直接问 GET {baseUrl}/models，列表里勾就行。
 * 万一服务商不提供这个接口（或 Key 还没填），弹窗里会保留「手动输入」的入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelFetchSheet(
    /** 拉取用：有 Base URL 和 Key 即可，不要求已经是已保存的服务商。 */
    baseUrl: String,
    apiKey: String,
    kind: String,
    /** 已经选中的模型（打开时勾上）。 */
    selected: List<String>,
    /**
     * 真正去拉列表的函数。默认走 ChatApi，
     * 由调用方注入是为了避免在 Dialog/BottomSheet 里再取一次 ViewModel——
     * 那里的 ViewModelStoreOwner 不可靠，AndroidViewModel 会拿不到 Application。
     */
    fetcher: suspend (baseUrl: String, apiKey: String, kind: String) -> RemoteModelsResult =
        { u, k, kd -> defaultModelFetcher(u, k, kd) },
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
    onManualInput: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var errorDetail by remember { mutableStateOf<String?>(null) }
    var showDetail by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf<List<String>>(emptyList()) }
    var refreshKey by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(selected.distinct()) }

    // 只有地址 / Key / 重试次数变化时才重新请求，勾选和搜索不触发网络。
    LaunchedEffect(baseUrl, apiKey, kind, refreshKey) {
        loading = true
        error = null
        errorDetail = null
        showDetail = false
        val result = fetcher(baseUrl, apiKey, kind)
        remote = result.models
        error = result.error
        errorDetail = result.detail
        loading = false
    }

    val filtered = remember(remote, query) {
        val q = query.trim()
        if (q.isEmpty()) remote else remote.filter { it.contains(q, ignoreCase = true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "选择模型",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        when {
                            loading -> "正在向服务商请求模型列表…"
                            remote.isNotEmpty() -> "共 ${remote.size} 个可用模型 · 已选 ${picked.size} 个"
                            else -> "勾选需要的模型，也可以手动输入"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = { refreshKey++ }, enabled = !loading) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "重新获取")
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                singleLine = true,
                label = { Text("搜索模型") },
                placeholder = { Text("例如 deepseek、gpt、claude") },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search
                ),
                shape = RoundedCornerShape(13.dp)
            )

            if (loading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "正在获取…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            error?.let { message ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "没能自动获取模型列表",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!errorDetail.isNullOrBlank()) {
                            TextButton(
                                onClick = { showDetail = !showDetail },
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(
                                    if (showDetail) "收起诊断信息" else "查看诊断信息",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            if (showDetail) {
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        errorDetail.orEmpty(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.22f).dp)
                                            .verticalScroll(rememberScrollState())
                                            .padding(9.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            "常见原因：Base URL 少了或多了 /v1、Key 不对、这个服务商不提供 /models 接口。可以直接手动输入模型名。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { refreshKey++ },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp)
                            ) { Text("重试") }
                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    onManualInput()
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp)
                            ) { Text("手动输入") }
                        }
                    }
                }
            }

            if (remote.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val visibleUnpicked = filtered.count { it !in picked }
                    TextButton(
                        onClick = {
                            picked = if (visibleUnpicked > 0) {
                                (picked + filtered).distinct()
                            } else {
                                picked.filterNot { it in filtered }
                            }
                        }
                    ) {
                        Text(
                            if (visibleUnpicked > 0) {
                                "全选（$visibleUnpicked）"
                            } else {
                                "取消选择"
                            }
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (picked.isNotEmpty()) {
                        TextButton(onClick = { picked = emptyList() }) { Text("清空已选") }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }

            val listMaxHeight = (LocalConfiguration.current.screenHeightDp * 0.45f).dp
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp, max = listMaxHeight),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(filtered, key = { it }) { model ->
                    val checked = model in picked
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                picked = if (checked) picked - model else picked + model
                            }
                            .padding(horizontal = 22.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .background(
                                    if (checked) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(6.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (checked) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = model,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            color = if (checked) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (filtered.isEmpty() && !loading) {
                    item {
                        Text(
                            "没有匹配「$query」的模型",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f, fill = false))

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        onDismiss()
                        onManualInput()
                    }
                ) {
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("手动输入")
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onDismiss, shape = CircleShape) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        // 保持原有已选模型的顺序，新勾的排在后面。
                        val ordered = (selected.filter { it in picked } +
                            picked.filterNot { it in selected }).distinct()
                        onConfirm(ordered)
                    },
                    enabled = picked.isNotEmpty(),
                    shape = CircleShape
                ) {
                    Text("确定" + if (picked.isEmpty()) "" else "（${picked.size}）")
                }
            }
        }
    }
}

/** 便捷重载：直接用已保存的服务商配置拉取。 */
@Composable
fun ModelFetchSheet(
    provider: ProviderConfig,
    selected: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
    onManualInput: () -> Unit
) {
    ModelFetchSheet(
        baseUrl = provider.baseUrl,
        apiKey = provider.apiKey,
        kind = provider.kind,
        selected = selected,
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        onManualInput = onManualInput
    )
}

/**
 * 默认的模型列表拉取实现：不依赖 ViewModel，直接调 ChatApi。
 * Base URL 缺协议时自动补 https://（和设置里添加服务商的行为一致）。
 */
suspend fun defaultModelFetcher(
    baseUrl: String,
    apiKey: String,
    kind: String
): RemoteModelsResult = withContext(Dispatchers.IO) {
    val raw = baseUrl.trim()
    if (raw.isEmpty()) {
        return@withContext RemoteModelsResult(error = "请先填写 Base URL")
    }
    val url = when {
        raw.startsWith("http://", ignoreCase = true) -> raw
        raw.startsWith("https://", ignoreCase = true) -> raw
        else -> "https://$raw"
    }
    try {
        val models = ChatApi().listModels(
            ProviderConfig(
                id = "probe",
                name = "probe",
                baseUrl = url,
                apiKey = apiKey.trim(),
                kind = kind
            )
        )
        if (models.isEmpty()) {
            RemoteModelsResult(error = "服务商没有返回任何模型，可以手动填写")
        } else {
            RemoteModelsResult(models = models)
        }
    } catch (e: ApiCallException) {
        RemoteModelsResult(
            error = e.info.summary.ifBlank { e.info.label },
            detail = e.info.detail.ifBlank { e.info.raw }.ifBlank { null }
        )
    } catch (e: Throwable) {
        RemoteModelsResult(error = "获取模型列表失败", detail = e.message)
    }
}
