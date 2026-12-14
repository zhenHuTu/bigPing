package com.example.bigping.hongguo

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.bigping.R
import com.hongguotv.core.CatalogPage
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RankSnapshot
import com.hongguotv.core.Series
import kotlin.concurrent.thread

/**
 * 红果短剧原生页：推荐列表 / 搜索 → 选集 → 内置播放器。
 * 数据走移植的 App 协议（com.hongguotv.core），不经 WebView。
 * 网页版红果仍保留在"视频"瓷砖里作后备。
 */
class HongguoActivity : Activity() {

    private lateinit var grid: GridView
    private lateinit var searchInput: EditText
    private lateinit var statusText: TextView
    private lateinit var topicsRow: LinearLayout

    private val items = mutableListOf<Series>()
    private var hasMore = false
    private var page = 1
    private var keyword: String? = null   // null = 首页推荐模式
    private var rankBoard: RankBoard? = null  // 非 null = 榜单模式（与 keyword 互斥）
    private var snapshot: RankSnapshot? = null  // 榜单快照（整榜 100 部）
    private var topic = ""                    // 榜单内选中的二级题材，空 = 全部
    private var loading = false

    private val adapter = object : BaseAdapter() {
        // 末尾多一个"加载更多"格子
        override fun getCount() = items.size + if (hasMore) 1 else 0
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_hongguo_series, parent, false)
            val cover = view.findViewById<ImageView>(R.id.seriesCover)
            val title = view.findViewById<TextView>(R.id.seriesTitle)
            val badge = view.findViewById<TextView>(R.id.seriesBadge)
            if (position >= items.size) {
                cover.setImageDrawable(null)
                cover.tag = null
                title.text = "加载更多 ▼"
                badge.text = "第 ${page + 1} 页"
            } else {
                val s = items[position]
                title.text = s.title
                badge.text = listOf(s.badge, s.tags).filter { it.isNotBlank() }.joinToString(" · ")
                CoverLoader.bind(cover, s.cover)
            }
            return view
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hongguo)
        CoverLoader.init(this)

        grid = findViewById(R.id.seriesGrid)
        searchInput = findViewById(R.id.searchInput)
        statusText = findViewById(R.id.statusText)
        topicsRow = findViewById(R.id.topicsRow)
        grid.adapter = adapter

        findViewById<View>(R.id.btnSearch).setOnClickListener { doSearch() }
        findViewById<View>(R.id.btnHome).setOnClickListener {
            keyword = null
            rankBoard = null
            searchInput.setText("")
            reload()
        }
        // 官网公开热剧榜：综合 / 真人剧 / 漫剧 / AI 剧，按热度排序
        mapOf(
            R.id.btnRankAll to RankBoard.ALL,
            R.id.btnRankReal to RankBoard.REAL,
            R.id.btnRankComic to RankBoard.COMIC,
            R.id.btnRankAi to RankBoard.AI,
        ).forEach { (id, board) ->
            findViewById<View>(id).setOnClickListener { loadBoard(board) }
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                doSearch()
                true
            } else false
        }

        grid.setOnItemClickListener { _, _, position, _ ->
            if (position >= items.size) {
                loadPage(page + 1)
            } else {
                openDetail(items[position])
            }
        }

        reload()
    }

    private fun doSearch() {
        val kw = searchInput.text.toString().trim()
        if (kw.isEmpty()) {
            Toast.makeText(this, "先输入剧名", Toast.LENGTH_SHORT).show()
            return
        }
        keyword = kw
        rankBoard = null
        reload()
    }

    private fun reload() {
        rankBoard = null
        snapshot = null
        topic = ""
        buildTopicChips(emptyList())
        items.clear()
        adapter.notifyDataSetChanged()
        loadPage(1)
    }

    /** 榜单模式：整榜快照（约 100 部）一次拉全，二级题材在本地即时筛选 */
    private fun loadBoard(board: RankBoard) {
        if (loading) return
        keyword = null
        rankBoard = board
        searchInput.setText("")
        snapshot = null
        topic = ""
        buildTopicChips(emptyList())
        items.clear()
        adapter.notifyDataSetChanged()
        loading = true
        statusText.text = "正在加载${board.label}榜…"
        thread {
            try {
                val snap = Hongguo.repository.rankSnapshot(board)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    loading = false
                    snapshot = snap
                    hasMore = false
                    page = 1
                    items.addAll(snap.items)
                    adapter.notifyDataSetChanged()
                    buildTopicChips(snap.topics.take(10))
                    statusText.text = "${board.label}榜 · 全部 · ${items.size} 部"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    loading = false
                    statusText.text = "加载失败：${e.message ?: "网络异常"}"
                }
            }
        }
    }

    /** 二级题材筛选：纯本地过滤，无网络请求 */
    private fun applyTopic(next: String) {
        val snap = snapshot ?: return
        topic = next
        items.clear()
        items.addAll(snap.filtered(next))
        hasMore = false
        adapter.notifyDataSetChanged()
        buildTopicChips(snap.topics.take(10))
        statusText.text = "${snap.board.label}榜 · ${next.ifEmpty { "全部" }} · ${items.size} 部"
    }

    private fun buildTopicChips(topics: List<String>) {
        topicsRow.removeAllViews()
        if (topics.isEmpty()) {
            topicsRow.visibility = View.GONE
            return
        }
        topicsRow.visibility = View.VISIBLE
        val density = resources.displayMetrics.density
        fun chip(id: String, label: String): TextView =
            TextView(this).apply {
                text = label
                textSize = 20f
                setTextColor(
                    androidx.core.content.ContextCompat.getColor(
                        this@HongguoActivity,
                        if (id == topic) R.color.accent else R.color.text_primary
                    )
                )
                setBackgroundResource(R.drawable.tile_bg)
                val h = (20 * density).toInt()
                val v = (10 * density).toInt()
                setPadding(h, v, h, v)
                isClickable = true
                isFocusable = true
                setOnClickListener { applyTopic(id) }
            }
        val margin = (12 * density).toInt()
        topicsRow.addView(
            chip("", "全部"),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        for (t in topics) {
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = margin }
            topicsRow.addView(chip(t, t), lp)
        }
    }

    private fun loadPage(target: Int) {
        if (loading) return
        loading = true
        statusText.text = "正在加载…"
        val kw = keyword
        val board = rankBoard
        thread {
            try {
                val result: CatalogPage =
                    if (kw != null)
                    // searchCatalog：官网完整搜索被反爬（403/444）时自动降级为联想剧集结果
                        Hongguo.repository.searchCatalog(kw, target)
                    else if (board != null) Hongguo.repository.rankPage(board, target)
                    else Hongguo.repository.home(target)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    loading = false
                    // 翻页失败不丢旧数据；搜索换词时 reload 已清空
                    if (target == 1) items.clear()
                    items.addAll(result.items)
                    hasMore = result.hasMore
                    page = target
                    adapter.notifyDataSetChanged()
                    statusText.text = if (items.isEmpty()) "没有找到内容，换个关键词试试"
                    else when {
                        kw != null -> "「$kw」· 第 $page 页"
                        board != null -> "${board.label}榜 · 第 $page 页"
                        else -> "推荐 · 第 $page 页"
                    } + " · ${items.size} 部"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    loading = false
                    statusText.text = "加载失败：${e.message ?: "网络异常"}"
                }
            }
        }
    }

    /** 点剧 → 拉详情 → 弹选集（几十集的剧一屏放完，方向键直接选） */
    private fun openDetail(series: Series) {
        Toast.makeText(this, "正在打开《${s(series.title)}》…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val detail = Hongguo.repository.detail(series.id)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    showEpisodeDialog(detail.series.title, detail.episodes)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isDestroyed) Toast.makeText(
                        this, "详情加载失败：${e.message ?: "网络异常"}", Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun showEpisodeDialog(title: String, episodes: List<String>) {
        val episodeGrid = GridView(this).apply {
            numColumns = 8
            verticalSpacing = 16
            horizontalSpacing = 16
            setPadding(40, 24, 40, 24)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("$title（共 ${episodes.size} 集）")
            .setView(episodeGrid)
            .setNegativeButton("返回", null)
            .show()
        episodeGrid.adapter = object : BaseAdapter() {
            override fun getCount() = episodes.size
            override fun getItem(position: Int) = episodes[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (convertView as? TextView) ?: TextView(this@HongguoActivity).apply {
                    setBackgroundResource(R.drawable.tile_bg)
                    setTextColor(androidx.core.content.ContextCompat.getColor(
                        this@HongguoActivity, R.color.text_primary))
                    textSize = 22f
                    gravity = android.view.Gravity.CENTER
                    setPadding(8, 20, 8, 20)
                    // GridView 格子本身不可聚焦：焦点和点击都交给 GridView 的选中项
                }
                tv.text = "${position + 1}"
                return tv
            }
        }
        episodeGrid.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            startActivity(
                Intent(this, HongguoPlayerActivity::class.java)
                    .putExtra(HongguoPlayerActivity.EXTRA_TITLE, title)
                    .putExtra(HongguoPlayerActivity.EXTRA_EPISODES, episodes.toTypedArray())
                    .putExtra(HongguoPlayerActivity.EXTRA_INDEX, position)
            )
        }
        episodeGrid.post { episodeGrid.requestFocus() }
    }

    /** 剧名太长时 toast 截断 */
    private fun s(t: String) = if (t.length > 12) t.take(12) + "…" else t
}
