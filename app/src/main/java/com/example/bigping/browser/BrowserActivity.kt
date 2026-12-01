package com.example.bigping.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.bigping.R
import com.example.bigping.cursor.CursorOverlayView
import com.example.bigping.cursor.VirtualCursorController
import com.example.bigping.settings.SettingsStore

/**
 * 简易多页签浏览器：
 * - 收藏夹主页（默认抖音/快手/红果/百度，可"收藏本页"扩充，长按删除）
 * - 页签最多 6 个，每页签独立 WebView（保页面状态），OK 切换、长按关闭
 * - 光标/键盘双模式与"视频"页完全共用（菜单键切换，步长同光标速度设置）
 * - 返回：网页历史 → 回收藏夹 → 关页签 → 退出
 */
class BrowserActivity : Activity() {

    companion object {
        private const val MAX_TABS = 6

        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    /** 一个页签 = 一个独立 WebView；loaded=false 表示该页签还停在收藏夹主页 */
    private inner class Tab(val webView: WebView) {
        var title: String = "收藏夹"
        var loaded: Boolean = false
    }

    private val tabs = mutableListOf<Tab>()
    private var current = -1

    private lateinit var contentFrame: FrameLayout
    private lateinit var tabsContainer: LinearLayout
    private lateinit var bookmarkPage: View
    private lateinit var bookmarkGrid: GridView
    private lateinit var historyGrid: GridView
    private lateinit var modeHint: TextView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var cursorOverlay: CursorOverlayView

    private var cursorController: VirtualCursorController? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var bookmarks = mutableListOf<Pair<String, String>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)

        contentFrame = findViewById(R.id.contentFrame)
        tabsContainer = findViewById(R.id.tabsContainer)
        bookmarkPage = findViewById(R.id.bookmarkPage)
        bookmarkGrid = findViewById(R.id.bookmarkGrid)
        historyGrid = findViewById(R.id.historyGrid)
        modeHint = findViewById(R.id.modeHint)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)

        cursorOverlay = CursorOverlayView(this)
        findViewById<FrameLayout>(R.id.root).addView(
            cursorOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        bookmarks = SettingsStore.getBookmarks(this).toMutableList()
        setupBookmarkGrid()
        setupHistoryGrid()

        findViewById<View>(R.id.btnNewTab).setOnClickListener { addTab() }
        findViewById<View>(R.id.btnUrl).setOnClickListener { showUrlInput() }
        findViewById<View>(R.id.btnAddFav).setOnClickListener { bookmarkCurrentPage() }
        // 顶栏"关页签"按钮：遥控器点按即可关当前页签（长按页签标题也能关）
        findViewById<View>(R.id.btnCloseTab).setOnClickListener {
            if (current >= 0) closeTab(current)
        }

        addTab()
    }

    // ---------- 收藏夹 ----------

    private fun setupBookmarkGrid() {
        bookmarkGrid.adapter = object : BaseAdapter() {
            override fun getCount() = bookmarks.size
            override fun getItem(position: Int) = bookmarks[position]
            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@BrowserActivity)
                    .inflate(R.layout.item_bookmark, parent, false)
                (view as TextView).text = bookmarks[position].first
                return view
            }
        }
        bookmarkGrid.setOnItemClickListener { _, _, position, _ ->
            openInCurrentTab(bookmarks[position].second)
        }
        bookmarkGrid.setOnItemLongClickListener { _, _, position, _ ->
            val bm = bookmarks[position]
            AlertDialog.Builder(this)
                .setTitle("删除收藏")
                .setMessage("${bm.first}\n${bm.second}")
                .setPositiveButton("删除") { _, _ ->
                    bookmarks.removeAt(position)
                    SettingsStore.saveBookmarks(this, bookmarks)
                    (bookmarkGrid.adapter as BaseAdapter).notifyDataSetChanged()
                }
                .setNegativeButton("取消", null)
                .show()
            true
        }
    }

    private fun bookmarkCurrentPage() {
        val tab = tabs.getOrNull(current) ?: return
        if (!tab.loaded) {
            Toast.makeText(this, "当前在收藏夹主页，先打开一个网页", Toast.LENGTH_SHORT).show()
            return
        }
        val url = tab.webView.url ?: return
        val title = tab.webView.title?.takeIf { it.isNotBlank() } ?: url
        bookmarks.add(title to url)
        SettingsStore.saveBookmarks(this, bookmarks)
        (bookmarkGrid.adapter as BaseAdapter).notifyDataSetChanged()
        Toast.makeText(this, "已收藏：$title", Toast.LENGTH_SHORT).show()
    }

    // ---------- 最近访问 ----------

    private fun setupHistoryGrid() {
        findViewById<View>(R.id.historyLabel).setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle("清空最近访问")
                .setPositiveButton("清空") { _, _ ->
                    SettingsStore.clearBrowserHistory(this)
                    refreshHistoryGrid()
                }
                .setNegativeButton("取消", null)
                .show()
            true
        }
        historyGrid.setOnItemClickListener { _, _, position, _ ->
            openInCurrentTab(SettingsStore.getBrowserHistory(this)[position].second)
        }
        refreshHistoryGrid()
    }

    private fun refreshHistoryGrid() {
        val history = SettingsStore.getBrowserHistory(this)
        historyGrid.adapter = object : BaseAdapter() {
            override fun getCount() = history.size
            override fun getItem(position: Int) = history[position]
            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@BrowserActivity)
                    .inflate(R.layout.item_bookmark, parent, false)
                (view as TextView).text = history[position].first
                return view
            }
        }
    }

    // ---------- 页签 ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun addTab(url: String? = null) {
        if (tabs.size >= MAX_TABS) {
            Toast.makeText(this, "最多开 $MAX_TABS 个页签（电视内存有限）", Toast.LENGTH_LONG).show()
            return
        }
        val webView = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                userAgentString = DESKTOP_UA
            }
            // 外层 apply 的接收者是 WebView，先存下来避免和内层 apply 混淆
            val wv = this
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(wv, true)
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView, request: WebResourceRequest
                ): Boolean {
                    // 吞掉唤起 App 的 scheme（snssdk:// 等），其余留在 WebView 内
                    return request.url.scheme !in listOf("http", "https")
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    tabOf(view)?.loaded = true
                    refreshTabVisibility()
                }

                override fun onPageFinished(view: WebView, url: String) {
                    val t = tabOf(view) ?: return
                    t.title = view.title?.takeIf { it.isNotBlank() } ?: url
                    rebuildTabStrip()
                    // 记录历史（about:blank 等已在 store 里过滤）
                    SettingsStore.addBrowserHistory(this@BrowserActivity, t.title, url)
                    refreshHistoryGrid()
                }

                override fun onReceivedError(
                    view: WebView, errorCode: Int, description: String, failingUrl: String
                ) {
                    // 只提示主框架失败，子资源（图片/广告）失败不打扰
                    if (failingUrl == view.url) {
                        Toast.makeText(
                            this@BrowserActivity, "页面加载失败：$description", Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    customView = view
                    customViewCallback = callback
                    fullscreenContainer.addView(view)
                    fullscreenContainer.visibility = View.VISIBLE
                    contentFrame.visibility = View.GONE
                }

                override fun onHideCustomView() {
                    fullscreenContainer.removeView(customView)
                    fullscreenContainer.visibility = View.GONE
                    contentFrame.visibility = View.VISIBLE
                    customViewCallback?.onCustomViewHidden()
                    customView = null
                    customViewCallback = null
                }
            }
            visibility = View.GONE
        }
        contentFrame.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val tab = Tab(webView)
        tabs.add(tab)
        switchTo(tabs.size - 1)
        if (url != null) openInCurrentTab(url)
    }

    private fun tabOf(webView: WebView): Tab? = tabs.firstOrNull { it.webView === webView }

    private fun switchTo(index: Int) {
        if (index !in tabs.indices) return
        current = index
        refreshTabVisibility()
        rebuildTabStrip()
        rebindCursor()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val tab = tabs.removeAt(index)
        contentFrame.removeView(tab.webView)
        tab.webView.destroy()
        if (tabs.isEmpty()) {
            finish()
            return
        }
        // 关的是当前页签之前的页签，当前下标要跟着前移
        if (index < current) current--
        switchTo(current.coerceIn(0, tabs.size - 1))
    }

    /** 当前页签显示网页还是收藏夹主页 */
    private fun refreshTabVisibility() {
        val tab = tabs.getOrNull(current)
        tabs.forEach { it.webView.visibility = View.GONE }
        if (tab == null || !tab.loaded) {
            bookmarkPage.visibility = View.VISIBLE
        } else {
            bookmarkPage.visibility = View.GONE
            tab.webView.visibility = View.VISIBLE
            tab.webView.requestFocus()
        }
    }

    private fun rebuildTabStrip() {
        tabsContainer.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val label = (if (index == current) "● " else "") + tab.title
            val item = TextView(this, null, 0, R.style.BrowserTab).apply {
                text = label
                setTextColor(
                    if (index == current)
                        getColorCompat(R.color.tile_border_focused)
                    else getColorCompat(R.color.text_secondary)
                )
                setOnClickListener { switchTo(index) }
                setOnLongClickListener {
                    closeTab(index)
                    true
                }
            }
            tabsContainer.addView(item)
        }
    }

    private fun getColorCompat(res: Int) =
        androidx.core.content.ContextCompat.getColor(this, res)

    // ---------- 光标（与"视频"页共用控制器，切页签时重新绑定） ----------

    private fun rebindCursor() {
        cursorController?.destroy()
        val tab = tabs.getOrNull(current) ?: return
        cursorController = VirtualCursorController(tab.webView, cursorOverlay) { mode ->
            modeHint.text = when (mode) {
                VirtualCursorController.MODE_CURSOR -> "光标模式 · 菜单键切换"
                VirtualCursorController.MODE_NAV -> "导航模式 · 菜单键切换"
                else -> "键盘模式 · 菜单键切换"
            }
        }
        cursorController?.restoreMode(SettingsStore.getInputMode(this))
    }

    // ---------- 导航 ----------

    private fun openInCurrentTab(url: String) {
        val tab = tabs.getOrNull(current) ?: return
        tab.loaded = true
        tab.webView.loadUrl(url)
        refreshTabVisibility()
    }

    private fun showUrlInput() {
        val input = EditText(this).apply { hint = "输入网址，如 www.example.com" }
        AlertDialog.Builder(this)
            .setTitle("打开网址")
            .setView(input)
            .setPositiveButton("打开") { _, _ ->
                var url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    if (!url.startsWith("http")) url = "https://$url"
                    openInCurrentTab(url)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK &&
            event.action == KeyEvent.ACTION_DOWN
        ) {
            val tab = tabs.getOrNull(current)
            when {
                customView != null -> {
                    fullscreenContainer.removeView(customView)
                    fullscreenContainer.visibility = View.GONE
                    contentFrame.visibility = View.VISIBLE
                    customViewCallback?.onCustomViewHidden()
                    customView = null
                    customViewCallback = null
                    return true
                }
                tab?.webView?.canGoBack() == true -> {
                    tab.webView.goBack()
                    return true
                }
                tab != null && tab.loaded -> {
                    // 回到收藏夹主页（页面状态保留，再点收藏继续看）
                    tab.loaded = false
                    tab.title = "收藏夹"
                    refreshTabVisibility()
                    rebuildTabStrip()
                    return true
                }
                tabs.size > 1 -> {
                    closeTab(current)
                    return true
                }
            }
        }
        // 收藏夹主页上按键走原生焦点体系；网页上交给光标控制器
        val tabLoaded = tabs.getOrNull(current)?.loaded == true
        if (tabLoaded && cursorController?.handleKeyEvent(event) == true) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        cursorController?.destroy()
        tabs.forEach {
            contentFrame.removeView(it.webView)
            it.webView.destroy()
        }
        tabs.clear()
        super.onDestroy()
    }
}
