package com.example.bigping.douyin

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import com.example.bigping.R
import com.example.bigping.cursor.CursorOverlayView
import com.example.bigping.cursor.VirtualCursorController
import com.example.bigping.settings.SettingsStore
import com.example.bigping.utils.CacheCleaner

/**
 * 抖音网页版：桌面 UA + 虚拟光标双模式 + 扫码登录支持。
 *
 * 已知限制：风控滑块遥控器无法完成；部分内容需登录。
 */
class DouyinActivity : Activity() {

    companion object {
        private const val TAG = "DouyinActivity"

        /** 可选：传入后加载指定网页（如喜马拉雅网页版），忽略站点设置 */
        const val EXTRA_URL = "extra_url"

        private const val DOUYIN_HOME = "https://www.douyin.com/"

        // 快手网页版：实测无空 body 反爬挑战，WebView 可正常打开
        private const val KUAISHOU_HOME = "https://www.kuaishou.com/new-reco"

        // 红果短剧网页版（字节旗下，实测 200 真实页面）
        private const val HONGGUO_HOME = "https://hongguoduanju.com/"

        // 桌面 Chrome UA：去掉 "; wv)" 特征，让站点下发桌面网页版
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        // 手机 Chrome UA：桌面版空白（老 WebView 渲染不了新 JS）时的降级方案
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; 2106118C) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        // 空白看门狗：加载 15 秒后页面仍无内容则提示
        private const val BLANK_WATCHDOG_MS = 15_000L
    }

    private val watchdog = Handler(Looper.getMainLooper())

    /** 当前站点：0 抖音（有反爬，常被拦）/ 1 快手 / 2 红果短剧；customUrl 非空时忽略 */
    private var site = 0

    /** 电台"喜马拉雅网页版"等入口传入的自定义地址 */
    private var customUrl: String? = null

    private lateinit var webView: WebView
    private lateinit var cursorOverlay: CursorOverlayView
    private lateinit var cursorController: VirtualCursorController
    private lateinit var errorPage: View
    private lateinit var modeHint: TextView
    private lateinit var fullscreenContainer: FrameLayout

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    /** 网页请求里抓到的真实视频地址（mp4/m3u8），内置播放器兜底用 */
    private var capturedVideoUrl: String? = null

    /** 持有引用：WebView.getWebChromeClient() 是 API 26+ 方法，minSdk 24 不能用 */
    private val chromeClient = object : WebChromeClient() {
        // 视频全屏支持
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            customView = view
            customViewCallback = callback
            fullscreenContainer.addView(view)
            fullscreenContainer.visibility = View.VISIBLE
            webView.visibility = View.GONE
        }

        override fun onHideCustomView() {
            fullscreenContainer.removeView(customView)
            fullscreenContainer.visibility = View.GONE
            webView.visibility = View.VISIBLE
            customViewCallback?.onCustomViewHidden()
            customView = null
            customViewCallback = null
        }

        // JS 控制台输出转 logcat：实机排查页面空白/报错用
        override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
            Log.d(
                TAG, "JS[${message.messageLevel()}] ${message.message()} " +
                    "@${message.sourceId()}:${message.lineNumber()}"
            )
            return true
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_douyin)

        errorPage = findViewById(R.id.errorPage)
        modeHint = findViewById(R.id.modeHint)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        customUrl = intent.getStringExtra(EXTRA_URL)?.takeIf { it.startsWith("http") }

        // 每次进入新建 WebView，长会话内存增长兜底
        webView = WebView(this)
        val root = findViewById<FrameLayout>(R.id.root)
        root.addView(
            webView, 0,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        cursorOverlay = CursorOverlayView(this)
        root.addView(
            cursorOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        setupWebView()

        cursorController = VirtualCursorController(webView, cursorOverlay) { mode ->
            // 前缀带站点名：一眼确认当前加载的是抖音还是快手（排查"旧包还是空白"用）
            val siteName = if (customUrl != null) "网页"
            else if (site == 1) "快手" else if (site == 2) "红果" else "抖音"
            // 标准遥控（有节目+-键）提示节目键换集；简约遥控提示 ←/→（换集模式/键盘模式）
            val hasChannelKeys = SettingsStore.getRemoteStyle(this) == 0
            val hongguo = site == 2 && customUrl == null
            modeHint.text = when (mode) {
                VirtualCursorController.MODE_CURSOR ->
                    if (hongguo && hasChannelKeys)
                        "$siteName · 光标模式 · 节目+-换集"
                    else "$siteName · 光标模式 · 菜单键切换"
                VirtualCursorController.MODE_NAV ->
                    if (hongguo) "$siteName · 换集模式 · ←→换集 · 菜单键切换"
                    else if (customUrl == null)
                        "$siteName · 换视频模式 · ←→上/下一条 · 菜单键切换"
                    else "$siteName · 导航模式 · 菜单键切换"
                else ->
                    if (hongguo) "$siteName · 键盘模式 · " +
                        (if (hasChannelKeys) "节目+-或←→换集" else "←→换集") +
                        " · 菜单键切换"
                    else "$siteName · 键盘模式 · 菜单键切换"
            }
        }
        cursorController.restoreMode(SettingsStore.getInputMode(this))

        findViewById<View>(R.id.btnRetry).setOnClickListener {
            errorPage.visibility = View.GONE
            webView.reload()
        }

        // 内置播放器兜底：网页播放器起不来时，用抓到的真实视频地址播
        findViewById<View>(R.id.btnNativePlay).setOnClickListener {
            val videoUrl = capturedVideoUrl ?: return@setOnClickListener
            startActivity(
                android.content.Intent(this, com.example.bigping.player.WebVideoPlayerActivity::class.java)
                    .putExtra(com.example.bigping.player.WebVideoPlayerActivity.EXTRA_URL, videoUrl)
                    .putExtra(
                        com.example.bigping.player.WebVideoPlayerActivity.EXTRA_TITLE,
                        webView.title ?: ""
                    )
                    .putExtra(
                        com.example.bigping.player.WebVideoPlayerActivity.EXTRA_REFERER,
                        webView.url ?: ""
                    )
            )
        }

        webView.loadUrl(
            customUrl ?: when (site) {
                1 -> KUAISHOU_HOME
                2 -> HONGGUO_HOME
                else -> DOUYIN_HOME
            }
        )
        // 电视焦点体系下必须主动聚焦，否则键盘模式的方向键到不了网页
        webView.requestFocus()

        // 空白看门狗：反爬挑战页 body 为空。contentHeight 可能虚报，加查 body 内容长度
        watchdog.postDelayed({
            if (!isDestroyed && errorPage.visibility != View.VISIBLE) {
                webView.evaluateJavascript(
                    "document.body ? document.body.innerHTML.length : -1"
                ) { result ->
                    val bodyLen = result?.trim()?.trim('"')?.toIntOrNull() ?: -1
                    Log.i(TAG, "watchdog: bodyLen=$bodyLen contentHeight=${webView.contentHeight}")
                    if (!isDestroyed && bodyLen < 200 &&
                        errorPage.visibility != View.VISIBLE
                    ) {
                        showErrorPage("页面空白")
                    }
                }
            }
        }, BLANK_WATCHDOG_MS)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        // 站点：0 抖音 / 1 快手 / 2 红果；UA 模式：0 桌面版（默认）/ 1 手机版
        site = SettingsStore.getShortSite(this)
        val uaMode = SettingsStore.getDouyinUaMode(this)
        // 自定义入口（喜马拉雅移动版等）用手机 UA；快手始终桌面 UA；
        // 抖音/红果按"UA 模式"设置走——红果桌面 UA 是完整站点（手机 UA 是下载App落地页），
        // 但老电视 WebView 跑不动 PC 播放器时可切手机版试 H5 播放器
        val ua = if (customUrl != null) MOBILE_UA
        else if (site == 1) DESKTOP_UA
        else if (uaMode == 1) MOBILE_UA else DESKTOP_UA
        Log.i(TAG, "site=$site uaMode=$uaMode ua=$ua")
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = ua
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        // Cookie 持久化：扫码登录态保在这里，清理缓存时绝不动它
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                val uri = request.url
                // 吞掉唤起 App 的 scheme（snssdk:// 等），其余全部留在 WebView 内
                if (uri.scheme !in listOf("http", "https")) {
                    Log.d(TAG, "blocked scheme: $uri")
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): android.webkit.WebResourceResponse? {
                // 抓真实视频地址：网页播放器起不来时用内置 ExoPlayer 播
                val u = request.url.toString().lowercase()
                if (u.contains(".mp4") || u.contains(".m3u8")) {
                    Log.i(TAG, "video url captured: ${request.url}")
                    view.post { onVideoUrlCaptured(request.url.toString()) }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                errorPage.visibility = View.GONE
            }

            override fun onPageFinished(view: WebView, url: String) {
                // 诊断：页面"加载完成"不代表有内容，查 title 和 body 长度区分
                // "真空白"(body≈0，反爬挑战页) 和 "渲染空白"(有内容但没画出来，WebView 兼容问题)
                view.evaluateJavascript(
                    "(document.title||'') + '|' + (document.body ? document.body.innerHTML.length : -1)"
                ) { result ->
                    Log.i(TAG, "pageFinished url=$url title|bodyLen=$result contentHeight=${view.contentHeight}")
                }
            }

            override fun onReceivedError(
                view: WebView,
                errorCode: Int,
                description: String,
                failingUrl: String
            ) {
                // 只处理主框架错误，子资源失败不弹错误页
                if (failingUrl == view.url || view.url.isNullOrEmpty()) {
                    showErrorPage("网络异常：$description")
                } else {
                    // 子资源失败也记录：媒体/接口请求失败（SSL、DNS、重置）在这里现形
                    Log.w(TAG, "subresource error $errorCode $description url=$failingUrl")
                }
            }

            // 主框架 HTTP 错误（如抖音反爬返回 412/验证码中间页）也会白屏，兜底提示
            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: android.webkit.WebResourceResponse
            ) {
                if (request.isForMainFrame) {
                    Log.w(TAG, "HTTP ${errorResponse.statusCode} for ${request.url}")
                    val siteName = if (customUrl != null) "网页"
                    else if (site == 1) "快手" else if (site == 2) "红果短剧" else "抖音"
                    showErrorPage("${siteName}网页版拒绝了访问（HTTP ${errorResponse.statusCode}）")
                } else if (errorResponse.statusCode >= 400) {
                    // 子资源失败也记录：播放器拉流 403/404 是"服务不可用"的头号嫌疑
                    // （签名 URL 过期、CDN 拒绝、时钟不准都会在这里现形）
                    Log.w(
                        TAG, "HTTP ${errorResponse.statusCode} subresource: ${request.url}"
                    )
                }
            }
        }

        webView.webChromeClient = chromeClient

        // 实机排查用：记录电视 WebView 版本，太老可能白屏（API 26 以下没有此接口）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val pkg = WebView.getCurrentWebViewPackage()
                Log.i(TAG, "WebView package: ${pkg?.packageName} version=${pkg?.versionName}")
            } catch (t: Throwable) {
                Log.w(TAG, "getCurrentWebViewPackage failed", t)
            }
        } else {
            Log.i(TAG, "WebView version query unavailable, SDK=${Build.VERSION.SDK_INT}")
        }
    }

    /** 抓到视频地址：亮出"内置播放器"入口（网页播放器失败时的救命按钮） */
    private fun onVideoUrlCaptured(url: String) {
        if (url == capturedVideoUrl) return
        capturedVideoUrl = url
        val btn = findViewById<View>(R.id.btnNativePlay)
        if (btn.visibility != View.VISIBLE) {
            btn.visibility = View.VISIBLE
            Log.i(TAG, "native play button shown for $url")
        }
    }

    private fun showErrorPage(hint: String) {
        val advice = when {
            customUrl != null -> "网页加载失败，按 OK 重试"
            site == 1 -> "快手网页版加载失败，按 OK 重试"
            site == 2 -> "红果短剧加载失败，按 OK 重试"
            else -> "抖音网页版有反爬验证（滑块），设备上常被拦；\n建议：① 装「鲜时光」（抖音官方TV版，首页抖音瓷砖会自动拉起）\n② 到「设置 → 网页短视频源」切换为快手（实测可正常打开）"
        }
        // 带上实际加载的 URL：排查"到底加载了哪个站"用
        findViewById<TextView>(R.id.errorHint).text =
            "$hint\n当前地址：${webView.url ?: "(无)"}\n$advice"
        errorPage.visibility = View.VISIBLE
        findViewById<View>(R.id.btnRetry).requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 错误页可见时：按键走原生焦点体系（方向键聚焦、OK 触发重试），光标不拦截
        if (errorPage.visibility == View.VISIBLE) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK &&
                event.action == KeyEvent.ACTION_DOWN
            ) {
                finish()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        // 返回键最先处理：全屏视频 > 网页历史 > 退出
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN) {
            when {
                customView != null -> {
                    chromeClient.onHideCustomView()
                    return true
                }
                webView.canGoBack() -> {
                    webView.goBack()
                    return true
                }
            }
        }

        // 红果网页端换集：键盘/换集模式下 ←/→ 换集（光标模式下 ←/→ 留给光标移动）；
        // 遥控「节目+/-」键（如有）任何模式都生效。
        // 注意要拦截整条按键序列（含长按重复事件），不能只拦 repeatCount==0 的首次按下，
        // 否则长按时后续重复事件漏给 WebView，页面一边换集一边横向滚动
        if (::cursorController.isInitialized && customUrl == null && site == 2) {
            val notCursor = cursorController.mode != VirtualCursorController.MODE_CURSOR
            val next = when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_DOWN -> true
                KeyEvent.KEYCODE_CHANNEL_UP -> false
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (notCursor) true else null
                KeyEvent.KEYCODE_DPAD_LEFT -> if (notCursor) false else null
                else -> null
            }
            if (next != null && event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) clickHongguoNav(next)
                return true
            }
            if (next != null) return true  // 吃掉对应的 ACTION_UP
        }

        // 抖音/快手换视频：遥控「节目+/-」键任意模式都当 ↓/↑ 用；
        // 换集模式下 ←/→ = 上/下一条视频（转成 ↑/↓ 键盘事件发给网页，
        // 抖音网页版原生支持 ↑/↓ 切视频；快手按页面滚动到下一条）
        if (::cursorController.isInitialized && customUrl == null && site != 2) {
            val nav = cursorController.mode == VirtualCursorController.MODE_NAV
            val mapped = when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
                KeyEvent.KEYCODE_CHANNEL_UP -> KeyEvent.KEYCODE_DPAD_UP
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (nav) KeyEvent.KEYCODE_DPAD_DOWN else 0
                KeyEvent.KEYCODE_DPAD_LEFT -> if (nav) KeyEvent.KEYCODE_DPAD_UP else 0
                else -> 0
            }
            if (mapped != 0) {
                webView.dispatchKeyEvent(KeyEvent(event.action, mapped))
                return true
            }
        }
        if (::cursorController.isInitialized && cursorController.handleKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** 红果换集：在页面里找文字为「上一集/下一集」的可点元素并点击 */
    private fun clickHongguoNav(next: Boolean) {
        val label = if (next) "下一集" else "上一集"
        val js = """
            (function(){
              var els = document.querySelectorAll('a,button,div,span,li');
              var fuzzy = null;
              for (var i = 0; i < els.length; i++) {
                var t = (els[i].innerText || '').trim();
                if (t === '$label') { els[i].click(); return 'clicked-exact'; }
                if (!fuzzy && t.indexOf('$label') === 0 && t.length <= 8) fuzzy = els[i];
              }
              if (fuzzy) { fuzzy.click(); return 'clicked-fuzzy'; }
              return 'none';
            })()
        """.trimIndent()
        webView.evaluateJavascript(js) { result ->
            Log.i(TAG, "hongguo nav[$label] -> $result")
            if (result?.contains("none") == true) {
                android.widget.Toast.makeText(
                    this, "页面没找到「$label」按钮，先用光标点进一部剧",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        watchdog.removeCallbacksAndMessages(null)
        cursorController.destroy()
        // 自动清理：WebView 缓存 + DOM 存储（保留 Cookie 登录态）
        CacheCleaner.clearWebViewSession(webView)
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }
}
