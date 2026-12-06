package com.smath.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smath.app.api.ProviderModelsApi
import kotlinx.coroutines.CancellationException

/**
 * 独立的模型发现弹窗。不会修改聊天模型选择器的单选语义，只有确认后才返回所选并集。
 */
@Composable
fun ModelDiscoveryDialog(
    baseUrl: String,
    apiKey: String,
    existingModels: List<String>,
    onDismiss: () -> Unit,
    onMerge: (List<String>) -> Unit
) {
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(baseUrl, apiKey, refresh) {
        loading = true
        loaded = false
        error = null
        try {
            val fetched = ProviderModelsApi.fetchModels(baseUrl, apiKey)
            models = fetched
            selected = fetched.filterNot { it in existingModels }.toSet()
            loaded = true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            error = t.message?.takeIf { it.isNotBlank() } ?: "获取模型失败，请重试"
        } finally {
            loading = false
        }
    }

    val filtered = models.filter { query.isBlank() || it.contains(query.trim(), ignoreCase = true) }
    val newCount = models.count { it !in existingModels }

    SmathDialog(
        title = "获取模型",
        subtitle = "GET ${runCatching { ProviderModelsApi.modelsEndpoint(baseUrl) }.getOrDefault("…")}",
        icon = Icons.Rounded.Download,
        onDismiss = onDismiss,
        footer = {
            OutlinedButton(onClick = onDismiss, shape = CircleShape) { Text("取消") }
            Button(
                onClick = { onMerge(models.filter { it in selected }) },
                enabled = loaded && selected.isNotEmpty(),
                shape = CircleShape
            ) { Text("合并所选（${selected.size}）") }
        }
    ) {
        when {
            loading -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(Modifier.size(30.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("正在从服务商获取模型…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            error != null -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = error.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { refresh++ }, shape = CircleShape) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("重试")
                    }
                }
            }
            models.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("接口成功返回，但模型列表为空", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "可以重试，或关闭弹窗继续手工填写模型。现有模型不会被清空。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = { refresh++ }) { Text("重新获取") }
                }
            }
            else -> {
                Text(
                    "发现 ${models.size} 个模型，其中 $newCount 个尚未添加。默认勾选新模型，合并不会删除现有模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("搜索模型") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    shape = RoundedCornerShape(13.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { selected = models.toSet() }) { Text("全选") }
                    TextButton(onClick = { selected = emptySet() }) { Text("取消全选") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("没有匹配“$query”的模型", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp)
                    ) {
                        items(filtered, key = { it }) { model ->
                            val alreadyAdded = model in existingModels
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected = if (model in selected) selected - model else selected + model
                                    }
                                    .padding(vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = model in selected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + model else selected - model
                                    }
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = model,
                                    modifier = Modifier.weight(1f),
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (alreadyAdded) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "已添加",
                                        style = MaterialTheme.typography.labelSmall,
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
}
