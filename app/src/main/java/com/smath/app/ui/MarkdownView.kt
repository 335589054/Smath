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

// Lint 对匿名 JS bridge 的已标注方法存在误报；两个入口均已声明 @JavascriptInterface。
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun MarkdownView(
    markdown: String,
    dark: Boolean,
    modifier: Modifier = Modifier,
    fontSizeSp: Float? = null,
    cachedHeightPx: Int = 0,
    onHeightMeasured: ((Int) -> Unit)? = null
) {
    val context = LocalContext.current
    // 首帧就用已知高度，避免 LazyColumn 里条目被回收后重新量高导致的滚动跳变。
    var heightPx by remember { mutableIntStateOf(cachedHeightPx) }
    var ready by remember { mutableStateOf(false) }
    val webViewRef = remember { arrayOfNulls<WebView>(1) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val gson = remember { Gson() }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun onHeight(value: Int) {
                if (value > 0) {
                    mainHandler.post {
                        heightPx = value
                        onHeightMeasured?.invoke(value)
                    }
                }
            }

            @JavascriptInterface
            fun onFormulaLock(locked: Boolean) {
                mainHandler.post {
                    webViewRef[0]?.parent?.requestDisallowInterceptTouchEvent(locked)
                }
            }
        }
    }

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .height(max(20f, heightPx + 2f).dp),
        factory = { ctx ->
            // 惯性滑动经过条目开头时，旧实现现场 new WebView + loadUrl + KaTeX 重渲，
            // 主线程被占住几百毫秒，fling 丢帧后下一帧落点极远＝肉眼瞬移。
            // 现在优先复用池里已加载好 markdown.html 的暖 WebView。
            val pooled = MarkdownWebViewPool.acquire()
            (pooled ?: WebView(ctx)).apply {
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
                    settings.textZoom = ((resources.displayMetrics.scaledDensity /
                        resources.displayMetrics.density) * 100).roundToInt()
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isNestedScrollingEnabled = false
                }
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN ->
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                        // 公式横向滚动手势的锁必须在抬手/取消时立刻解除；只靠 JS 的
                        // touchend 在部分机型上会漏（手势被上层抢走时只发 cancel），
                        // 锁残留会让后续整段手势不被列表拦截，表现为滑动突然失效/跳变。
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                addJavascriptInterface(bridge, "SmathBridge")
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
                    // 暖池视图页面已加载完成：立即渲染当前内容，不等 onPageFinished。
                    ready = true
                    val md = gson.toJson(markdown)
                    val sizeScript = fontSizeSp?.let {
                        "var c=document.getElementById('content'); if(c){c.style.fontSize='${it}px';}"
                    }.orEmpty()
                    evaluateJavascript("$sizeScript window.renderMarkdown($md, $dark);", null)
                } else {
                    loadUrl("file:///android_asset/markdown.html")
                }
                webViewRef[0] = this
            }
        },
        update = { view ->
            webViewRef[0] = view
        }
    )

    LaunchedEffect(markdown, dark, ready, fontSizeSp) {
        if (!ready) return@LaunchedEffect
        val view = webViewRef[0] ?: return@LaunchedEffect
        delay(24)
        val md = gson.toJson(markdown)
        val sizeScript = fontSizeSp?.let {
            "var c=document.getElementById('content'); if(c){c.style.fontSize='${it}px';}"
        }.orEmpty()
        val script = "$sizeScript window.renderMarkdown($md, $dark);"
        view.evaluateJavascript(script, null)
    }

    DisposableEffect(Unit) {
        onDispose {
            val view = webViewRef[0]
            webViewRef[0] = null
            view?.let {
                it.removeJavascriptInterface("SmathBridge")
                if (ready) {
                    // 暖视图回池复用，不 destroy：回收/重进不再触发 WebView 初始化卡顿。
                    MarkdownWebViewPool.release(it)
                } else {
                    it.stopLoading()
                    it.loadUrl("about:blank")
                    it.destroy()
                }
            }
        }
    }
}

/** 暖 WebView 池：页面已加载 markdown.html，复用时只需 evaluateJavascript 重渲。 */
private object MarkdownWebViewPool {
    private const val MAX = 8
    private val pool = ArrayDeque<WebView>()

    fun acquire(): WebView? = synchronized(pool) { pool.removeFirstOrNull() }

    fun release(view: WebView) {
        synchronized(pool) {
            if (pool.size < MAX) pool.addLast(view) else view.destroy()
        }
    }
}