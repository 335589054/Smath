package com.smath.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.gson.Gson
import com.smath.app.data.AttachedFile
import com.smath.app.data.ChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

private const val CHAT_ORIGIN_HOST = "smath.local"
private const val CHAT_VIEWPORT_URL = "https://smath.local/assets/chat/chat_viewport.html"
private val BRIDGE_GSON = Gson()

/**
 * v4.0 聊天滚动与渲染控制器：通过常驻单 WebView 的 `window.SmathChat` 接口完成
 * 贴底、跳转、绘图命令更新与可滚动状态反馈，彻底消除 LazyColumn + 多 WebView 架构的高度补偿与池化开销。
 */
class ChatScrollController {
    internal val forwardState = mutableStateOf(false)
    internal var jsRunner: ((String) -> Unit)? = null

    /** 还能往更新的方向滚（＝没贴在对话结尾）。 */
    val canScrollForward: Boolean get() = forwardState.value

    /** 声明“接下来要贴底”：新对话、发送、重试、重新生成、分支跳转等。 */
    fun requestStick() {
        jsRunner?.invoke("window.SmathChat && window.SmathChat.requestStick();")
    }

    fun pinToBottom(@Suppress("UNUSED_PARAMETER") scope: CoroutineScope) {
        jsRunner?.invoke("window.SmathChat && window.SmathChat.pinToBottom(true);")
    }

    /** index 为可见消息列表下标；等于 messages.size 时跳到流式回答开头。 */
    fun jumpToMessage(index: Int) {
        if (index < 0) return
        jsRunner?.invoke("window.SmathChat && window.SmathChat.jumpToMessage($index);")
    }

    /** 绘图命令编辑弹窗点击“执行”后，直接更新对应画布的 PaintDocument。 */
    fun updatePaintBlock(paintKey: String, source: String, paintDocJson: String) {
        val keyJson = BRIDGE_GSON.toJson(paintKey)
        val srcJson = BRIDGE_GSON.toJson(source)
        jsRunner?.invoke("window.SmathChat && window.SmathChat.updatePaintBlock($keyJson, $srcJson, $paintDocJson);")
    }
}

@Composable
fun rememberChatScrollController(): ChatScrollController = remember { ChatScrollController() }

/**
 * v4.0 主对话内容区：常驻单 WebView 承载整条对话滚动流。
 *
 * - 滚动跟随状态机与增量 Markdown 分块渲染直接移植自 DeepSeek Harness 0.4.1；
 * - 超长历史采用尾部窗口首屏挂载 + 上滑无跳变分页预载 + CSS content-visibility；
 * - 欢迎页与会话懒加载占位以 Compose 叠层覆盖在已预热的 WebView 上，首条发送零冷启动延迟。
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun ChatScrollPane(
    activeId: String?,
    messages: List<ChatMessage>,
    streaming: StreamingMessage?,
    dark: Boolean,
    drawingCanvasSize: Int,
    fontScale: Float = 1f,
    autoFollowStreaming: Boolean,
    showSearchCitations: Boolean = true,
    compressedUpToMessageId: String? = null,
    loadingConversation: Boolean = false,
    onViewCompressedSummary: () -> Unit = {},
    controller: ChatScrollController,
    onEditMessage: (ChatMessage) -> Unit,
    onImageClick: (String) -> Unit,
    onFileClick: (AttachedFile) -> Unit = {},
    onEditPaint: (paintKey: String, source: String) -> Unit = { _, _ -> },
    onRetry: () -> Unit,
    onRegenerate: () -> Unit,
    welcome: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    val webViewRef = remember { arrayOfNulls<WebView>(1) }
    val bridgeRef = remember { arrayOfNulls<ChatViewportBridge>(1) }

    val latestMessages by rememberUpdatedState(messages)
    val latestOnEdit by rememberUpdatedState(onEditMessage)
    val latestOnImage by rememberUpdatedState(onImageClick)
    val latestOnFile by rememberUpdatedState(onFileClick)
    val latestOnSummary by rememberUpdatedState(onViewCompressedSummary)
    val latestOnEditPaint by rememberUpdatedState(onEditPaint)
    val latestOnRetry by rememberUpdatedState(onRetry)
    val latestOnRegenerate by rememberUpdatedState(onRegenerate)

    val live = streaming?.takeIf { s -> messages.none { it.id == s.messageId } }
    val streamingActive = live != null

    fun evalJs(script: String) {
        val view = webViewRef[0] ?: return
        if (!ready) return
        view.evaluateJavascript(script, null)
    }

    controller.jsRunner = ::evalJs

    // 1. 主题、字号、引用显隐、贴底偏好变化：纯 CSS 变量/标志位热切换，零重解析。
    LaunchedEffect(ready, dark, fontScale, autoFollowStreaming, showSearchCitations) {
        if (!ready) return@LaunchedEffect
        val cfgJson = ChatViewportSerializer.buildConfigJson(
            dark = dark,
            fontScale = fontScale,
            autoFollowStreaming = autoFollowStreaming,
            showSearchCitations = showSearchCitations
        )
        evalJs("window.SmathChat && window.SmathChat.setConfig($cfgJson);")
    }

    // 2. 已落库消息同步：在 Dispatchers.Default 后台构建载荷，JS 侧按消息 id + sig 增量 diff；
    // 会话懒加载期间跳过同步，避免切换会话时先发一次空列表清屏。
    LaunchedEffect(ready, loadingConversation, activeId, messages, compressedUpToMessageId, streamingActive, drawingCanvasSize) {
        if (!ready || loadingConversation) return@LaunchedEffect
        val payloadJson = withContext(Dispatchers.Default) {
            ChatViewportSerializer.buildMessagesPayloadJson(
                conversationId = activeId,
                messages = messages,
                compressedUpToMessageId = compressedUpToMessageId,
                streamingActive = streamingActive,
                drawingCanvasSize = drawingCanvasSize
            )
        }
        evalJs("window.SmathChat && window.SmathChat.syncMessages($payloadJson);")
    }

    // 3. 流式输出同步：只序列化单条流式消息，JS 侧 rAF 合并 + 增量冻结前缀。
    LaunchedEffect(ready, live, drawingCanvasSize) {
        if (!ready) return@LaunchedEffect
        val payloadJson = withContext(Dispatchers.Default) {
            ChatViewportSerializer.buildStreamingPayloadJson(live, drawingCanvasSize)
        }
        evalJs("window.SmathChat && window.SmathChat.updateStreaming($payloadJson);")
    }

    DisposableEffect(Unit) {
        onDispose {
            controller.jsRunner = null
            bridgeRef[0]?.clear()
            bridgeRef[0] = null
            webViewRef[0]?.let { view ->
                view.stopLoading()
                view.loadUrl("about:blank")
                view.destroy()
            }
            webViewRef[0] = null
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val bridge = ChatViewportBridge(
                    onReadySink = { ready = true },
                    onScrollStateSink = { canForward -> controller.forwardState.value = canForward },
                    onCopyTextSink = { text -> copyChatText(ctx, text) },
                    onEditMessageSink = { id ->
                        latestMessages.firstOrNull { it.id == id }?.let { latestOnEdit(it) }
                    },
                    onRetrySink = { latestOnRetry() },
                    onRegenerateSink = { latestOnRegenerate() },
                    onImageClickSink = { path -> latestOnImage(path) },
                    onFileClickSink = { msgId, fileId ->
                        val file = latestMessages
                            .firstOrNull { it.id == msgId }
                            ?.files
                            ?.firstOrNull { it.id == fileId }
                        if (file != null) latestOnFile(file)
                    },
                    onViewSummarySink = { latestOnSummary() },
                    onEditPaintSink = { paintKey, source -> latestOnEditPaint(paintKey, source) },
                    onOpenUrlSink = { url -> openExternalUrl(ctx, url) }
                )
                bridgeRef[0] = bridge
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(Color.TRANSPARENT)
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isVerticalScrollBarEnabled = true
                    isHorizontalScrollBarEnabled = false
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        allowFileAccessFromFileURLs = false
                        allowUniversalAccessFromFileURLs = false
                        loadsImagesAutomatically = true
                        // 外部网络请求全部由 shouldInterceptRequest 拦截阻断；
                        // 本地图片与离线资产通过虚拟同源 https://smath.local/ 安全提供。
                        blockNetworkImage = false
                        javaScriptCanOpenWindowsAutomatically = false
                        useWideViewPort = true
                        loadWithOverviewMode = false
                    }
                    addJavascriptInterface(bridge, "SmathChatBridge")
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                Log.e(
                                    "SmathChat",
                                    "JS ${consoleMessage.sourceId()}:${consoleMessage.lineNumber()} ${consoleMessage.message()}"
                                )
                            }
                            return super.onConsoleMessage(consoleMessage)
                        }
                    }
                    webViewClient = SmathChatWebViewClient(ctx) { ready = true }
                    loadUrl(CHAT_VIEWPORT_URL)
                    webViewRef[0] = this
                }
            },
            update = { view ->
                webViewRef[0] = view
            }
        )

        if (loadingConversation) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else if (welcome != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(modifier = Modifier.widthIn(max = 880.dp)) {
                    welcome()
                }
            }
        }
    }
}

private class SmathChatWebViewClient(
    private val context: Context,
    private val onLoaded: () -> Unit
) : WebViewClient() {
    private val allowedRoots: List<String> by lazy {
        listOfNotNull(
            runCatching { context.filesDir.canonicalPath }.getOrNull(),
            runCatching { context.cacheDir.canonicalPath }.getOrNull()
        )
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        onLoaded()
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?
    ) {
        super.onReceivedError(view, request, error)
        Log.e("SmathChat", "WebView error url=${request?.url} code=${error?.errorCode} desc=${error?.description}")
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? {
        val uri = request?.url ?: return blockedResponse()
        if (!uri.host.equals(CHAT_ORIGIN_HOST, ignoreCase = true)) {
            return blockedResponse()
        }
        val path = uri.path.orEmpty()
        if (path == "/favicon.ico") {
            return WebResourceResponse("image/x-icon", null, 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        if (path.startsWith("/assets/")) {
            val assetRel = path.removePrefix("/assets/")
            if (assetRel.isBlank() || ".." in assetRel) return blockedResponse()
            return try {
                val stream = context.assets.open(assetRel)
                WebResourceResponse(
                    mimeTypeFor(assetRel),
                    if (assetRel.endsWith(".html") || assetRel.endsWith(".css") || assetRel.endsWith(".js")) "utf-8" else null,
                    200,
                    "OK",
                    mapOf("Cache-Control" to "max-age=86400"),
                    stream
                )
            } catch (_: Throwable) {
                notFoundResponse()
            }
        }
        if (path == "/img") {
            val rawPath = uri.getQueryParameter("p").orEmpty()
            if (rawPath.isBlank()) return notFoundResponse()
            return try {
                val file = File(rawPath).canonicalFile
                val canonical = file.path
                val allowed = allowedRoots.any { root ->
                    canonical == root || canonical.startsWith(root + File.separator)
                }
                if (!allowed || !file.isFile) return blockedResponse()
                WebResourceResponse(
                    mimeTypeFor(file.name),
                    null,
                    200,
                    "OK",
                    mapOf("Cache-Control" to "max-age=3600"),
                    FileInputStream(file)
                )
            } catch (_: Throwable) {
                notFoundResponse()
            }
        }
        return notFoundResponse()
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val url = request?.url?.toString() ?: return false
        if (url.startsWith("http://") || url.startsWith("https://")) {
            if (request.url?.host.equals(CHAT_ORIGIN_HOST, ignoreCase = true)) return false
            openExternalUrl(context, url)
            return true
        }
        return true
    }

    private fun blockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0))
    )

    private fun notFoundResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))
    )

    private fun mimeTypeFor(name: String): String = when {
        name.endsWith(".html", true) -> "text/html"
        name.endsWith(".css", true) -> "text/css"
        name.endsWith(".js", true) -> "application/javascript"
        name.endsWith(".woff2", true) -> "font/woff2"
        name.endsWith(".woff", true) -> "font/woff"
        name.endsWith(".ttf", true) -> "font/ttf"
        name.endsWith(".svg", true) -> "image/svg+xml"
        name.endsWith(".png", true) -> "image/png"
        name.endsWith(".webp", true) -> "image/webp"
        name.endsWith(".gif", true) -> "image/gif"
        else -> "image/jpeg"
    }
}

private fun openExternalUrl(context: Context, url: String) {
    if (!url.startsWith("http://") && !url.startsWith("https://")) return
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

private class ChatViewportBridge(
    private var onReadySink: (() -> Unit)?,
    private var onScrollStateSink: ((Boolean) -> Unit)?,
    private var onCopyTextSink: ((String) -> Unit)?,
    private var onEditMessageSink: ((String) -> Unit)?,
    private var onRetrySink: (() -> Unit)?,
    private var onRegenerateSink: (() -> Unit)?,
    private var onImageClickSink: ((String) -> Unit)?,
    private var onFileClickSink: ((String, String) -> Unit)?,
    private var onViewSummarySink: (() -> Unit)?,
    private var onEditPaintSink: ((String, String) -> Unit)?,
    private var onOpenUrlSink: ((String) -> Unit)?
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun clear() {
        onReadySink = null
        onScrollStateSink = null
        onCopyTextSink = null
        onEditMessageSink = null
        onRetrySink = null
        onRegenerateSink = null
        onImageClickSink = null
        onFileClickSink = null
        onViewSummarySink = null
        onEditPaintSink = null
        onOpenUrlSink = null
    }

    @JavascriptInterface
    fun onReady() {
        mainHandler.post { onReadySink?.invoke() }
    }

    @JavascriptInterface
    fun onScrollState(canScrollForward: Boolean) {
        mainHandler.post { onScrollStateSink?.invoke(canScrollForward) }
    }

    @JavascriptInterface
    fun onCopyText(text: String) {
        mainHandler.post { onCopyTextSink?.invoke(text) }
    }

    @JavascriptInterface
    fun onEditMessage(messageId: String) {
        mainHandler.post { onEditMessageSink?.invoke(messageId) }
    }

    @JavascriptInterface
    fun onRetry() {
        mainHandler.post { onRetrySink?.invoke() }
    }

    @JavascriptInterface
    fun onRegenerate() {
        mainHandler.post { onRegenerateSink?.invoke() }
    }

    @JavascriptInterface
    fun onImageClick(path: String) {
        mainHandler.post { onImageClickSink?.invoke(path) }
    }

    @JavascriptInterface
    fun onFileClick(messageId: String, fileId: String) {
        mainHandler.post { onFileClickSink?.invoke(messageId, fileId) }
    }

    @JavascriptInterface
    fun onViewCompressedSummary() {
        mainHandler.post { onViewSummarySink?.invoke() }
    }

    @JavascriptInterface
    fun onEditPaint(paintKey: String, source: String) {
        mainHandler.post { onEditPaintSink?.invoke(paintKey, source) }
    }

    @JavascriptInterface
    fun onOpenUrl(url: String) {
        mainHandler.post { onOpenUrlSink?.invoke(url) }
    }
}
