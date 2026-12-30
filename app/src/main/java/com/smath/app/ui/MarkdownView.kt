package com.smath.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.gson.Gson
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.roundToInt

private val SHARED_MARKDOWN_GSON = Gson()

// Lint 对匿名 JS bridge 的已标注方法存在误报；两个入口均已声明 @JavascriptInterface。
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun MarkdownView(
    markdown: String,
    dark: Boolean,
    modifier: Modifier = Modifier,
    fontSizeSp: Float? = null,
    /** 字号缩放倍率（1 为标准）：作用在 textZoom 上，标题/代码/KaTeX 公式随正文一起缩放。 */
    fontScale: Float = 1f,
    cachedHeightPx: Int = 0,
    onHeightMeasured: ((Int) -> Unit)? = null
) {
    val context = LocalContext.current
    fun zoomOf(view: WebView): Int =
        ((view.resources.displayMetrics.scaledDensity /
            view.resources.displayMetrics.density) * 100 * fontScale).roundToInt()
    var heightPx by remember { mutableIntStateOf(cachedHeightPx) }
    var ready by remember { mutableStateOf(false) }
    val webViewRef = remember { arrayOfNulls<WebView>(1) }
    val bridgeRef = remember { arrayOfNulls<MarkdownBridge>(1) }
    val lastRenderedRef = remember { arrayOfNulls<String>(1) }

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .height(max(20f, heightPx + 2f).dp),
        factory = { ctx ->
            // 惯性滑动经过条目开头时，旧实现现场 new WebView + loadUrl + KaTeX 重渲，
            // 主线程被占住几百毫秒，fling 丢帧后下一帧落点极远＝肉眼瞬移。
            // 现在优先复用池里已加载好 markdown.html 的暖 WebView。
            val pooled = MarkdownWebViewPool.acquire()
            val view = pooled?.first ?: WebView(ctx)
            // bridge 与 WebView 同生命周期、只注入一次：addJavascriptInterface 注入的
            // 对象在已加载页面里不会因 remove+re-add 而刷新，旧做法（回收时 remove、
            // 复用时 re-add）会让暖视图的 window.SmathBridge 失效＝高度永不上报＝
            // 盒子停在初值（空白/截断）。改为桥常驻、只换回调指向。
            val bridge = pooled?.second ?: MarkdownBridge().also {
                view.addJavascriptInterface(it, "SmathBridge")
            }
            bridge.view = view
            bridge.heightSink = { value ->
                heightPx = value
                onHeightMeasured?.invoke(value)
            }
            bridge.lockSink = { locked ->
                view.parent?.requestDisallowInterceptTouchEvent(locked)
            }
            bridgeRef[0] = bridge
            view.apply {
                if (pooled == null) {
                    setBackgroundColor(Color.TRANSPARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = true
                    settings.allowContentAccess = false
                    settings.allowFileAccessFromFileURLs = false
                    settings.allowUniversalAccessFromFileURLs = false
                    settings.loadsImagesAutomatically = true
                    settings.blockNetworkImage = true
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isNestedScrollingEnabled = false
                }
                settings.textZoom = zoomOf(this)
                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                        // 公式横向滚动手势的锁必须在抬手/取消时立刻解除；只靠 JS 的
                        // touchend 在部分机型上会漏（手势被上层抢走时只发 cancel），
                        // 锁残留会让后续整段手势不被列表拦截，表现为滑动突然失效/跳变。
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        ready = true
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString() ?: return false
                        if (url.startsWith("http://") || url.startsWith("https://")) {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            } catch (_: Throwable) {
                            }
                            return true
                        }
                        return !url.startsWith("file:///android_asset/")
                    }
                }
                if (pooled != null) {
                    // 暖池视图页面已加载完成：立即渲染当前内容，并记下签名避免 LaunchedEffect 二次重渲。
                    ready = true
                    val renderKey = "$markdown|$dark|$fontSizeSp|$fontScale"
                    lastRenderedRef[0] = renderKey
                    val md = SHARED_MARKDOWN_GSON.toJson(markdown)
                    val sizeScript = fontSizeSp?.let {
                        "var c=document.getElementById('content'); if(c){c.style.fontSize='${it}px';}"
                    }.orEmpty()
                    evaluateJavascript("$sizeScript window.renderMarkdown($md, $dark);", null)
                } else {
                    loadUrl("file:///android_asset/markdown.html")
                }
                webViewRef[0] = this
            }
            view
        },
        update = { view ->
            webViewRef[0] = view
        }
    )

    LaunchedEffect(markdown, dark, ready, fontSizeSp, fontScale) {
        if (!ready) return@LaunchedEffect
        val view = webViewRef[0] ?: return@LaunchedEffect
        val renderKey = "$markdown|$dark|$fontSizeSp|$fontScale"
        if (lastRenderedRef[0] == renderKey) return@LaunchedEffect
        delay(24)
        lastRenderedRef[0] = renderKey
        val targetZoom = zoomOf(view)
        if (view.settings.textZoom != targetZoom) {
            view.settings.textZoom = targetZoom
        }
        val md = SHARED_MARKDOWN_GSON.toJson(markdown)
        val sizeScript = fontSizeSp?.let {
            "var c=document.getElementById('content'); if(c){c.style.fontSize='${it}px';}"
        }.orEmpty()
        val script = "$sizeScript window.renderMarkdown($md, $dark);"
        view.evaluateJavascript(script, null)
    }

    DisposableEffect(Unit) {
        onDispose {
            val view = webViewRef[0]
            val bridge = bridgeRef[0]
            webViewRef[0] = null
            bridgeRef[0] = null
            // 只断回调指向，不 removeJavascriptInterface：桥随视图常驻，暖视图复用后
            // window.SmathBridge 仍然有效，高度上报不会断。
            bridge?.heightSink = null
            bridge?.lockSink = null
            bridge?.view = null
            view?.let {
                if (ready && bridge != null) {
                    it.evaluateJavascript("var c=document.getElementById('content');if(c)c.innerHTML='';", null)
                    MarkdownWebViewPool.release(it, bridge)
                } else {
                    it.stopLoading()
                    it.loadUrl("about:blank")
                    it.destroy()
                }
            }
        }
    }
}

/**
 * 与 WebView 同生命周期的常驻 JS 桥：注入一次，复用时只换回调指向。
 * addJavascriptInterface 的对象在已加载页面里不会因 remove+re-add 刷新，
 * 所以桥必须常驻，否则暖视图的高度上报会永久失效。
 */
private class MarkdownBridge {
    private val mainHandler = Handler(Looper.getMainLooper())
    var view: WebView? = null
    var heightSink: ((Int) -> Unit)? = null
    var lockSink: ((Boolean) -> Unit)? = null

    @JavascriptInterface
    fun onHeight(value: Int) {
        if (value > 0) {
            mainHandler.post { heightSink?.invoke(value) }
        }
    }

    @JavascriptInterface
    fun onFormulaLock(locked: Boolean) {
        mainHandler.post { lockSink?.invoke(locked) }
    }
}

/** 暖 WebView 池：页面已加载 markdown.html，复用时只需 evaluateJavascript 重渲。 */
private object MarkdownWebViewPool {
    private const val MAX = 8
    private val pool = ArrayDeque<Pair<WebView, MarkdownBridge>>()

    fun acquire(): Pair<WebView, MarkdownBridge>? = synchronized(pool) { pool.removeFirstOrNull() }

    fun release(view: WebView, bridge: MarkdownBridge) {
        synchronized(pool) {
            if (pool.size < MAX) pool.addLast(view to bridge) else view.destroy()
        }
    }
}
