package com.example.bigping.settings

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.example.bigping.R
import com.example.bigping.live.ChannelsLoader
import com.example.bigping.radio.StationsLoader
import com.example.bigping.utils.CacheCleaner
import kotlin.concurrent.thread

/**
 * 设置页：光标速度档位、清理缓存（含占用显示）、电台台单/直播清单更新地址、影视仓包名。
 */
class SettingsActivity : Activity() {

    private lateinit var speedValue: TextView
    private lateinit var cacheValue: TextView
    private lateinit var updateUrlValue: TextView
    private lateinit var liveUrlValue: TextView
    private lateinit var xsgPackageValue: TextView
    private lateinit var douyinUaValue: TextView
    private lateinit var shortSiteValue: TextView
    private lateinit var remoteStyleValue: TextView
    private lateinit var epgUrlValue: TextView

    private val speedNames = arrayOf("慢", "中", "快")
    private val uaModeNames = arrayOf("桌面版（默认）", "手机版（桌面版空白/播放失败时用）")
    private val siteNames = arrayOf("抖音（有反爬易空白）", "快手（实测可开）", "红果短剧")
    private val remoteStyleNames = arrayOf(
        "标准（有节目+-键，节目键换集）",
        "简约（仅方向键，菜单键三模式）"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        speedValue = findViewById(R.id.speedValue)
        cacheValue = findViewById(R.id.cacheValue)
        updateUrlValue = findViewById(R.id.updateUrlValue)
        liveUrlValue = findViewById(R.id.liveUrlValue)
        xsgPackageValue = findViewById(R.id.xsgPackageValue)
        douyinUaValue = findViewById(R.id.douyinUaValue)
        shortSiteValue = findViewById(R.id.shortSiteValue)
        remoteStyleValue = findViewById(R.id.remoteStyleValue)
        epgUrlValue = findViewById(R.id.epgUrlValue)

        findViewById<View>(R.id.rowSpeed).setOnClickListener {
            val next = (SettingsStore.getCursorSpeedLevel(this) + 1) % 3
            SettingsStore.setCursorSpeedLevel(this, next)
            refreshSpeed()
            Toast.makeText(this, "光标速度：${speedNames[next]}", Toast.LENGTH_SHORT).show()
        }

        findViewById<View>(R.id.rowDouyinUa).setOnClickListener {
            val next = (SettingsStore.getDouyinUaMode(this) + 1) % 2
            SettingsStore.setDouyinUaMode(this, next)
            refreshDouyinUa()
            Toast.makeText(
                this, "UA 模式：${uaModeNames[next]}（重进视频生效）", Toast.LENGTH_LONG
            ).show()
        }

        findViewById<View>(R.id.rowShortSite).setOnClickListener {
            val next = (SettingsStore.getShortSite(this) + 1) % 3
            SettingsStore.setShortSite(this, next)
            refreshShortSite()
            Toast.makeText(
                this, "短视频源：${siteNames[next]}（重进视频生效）", Toast.LENGTH_LONG
            ).show()
        }

        findViewById<View>(R.id.rowRemoteStyle).setOnClickListener {
            val next = (SettingsStore.getRemoteStyle(this) + 1) % 2
            SettingsStore.setRemoteStyle(this, next)
            refreshRemoteStyle()
            Toast.makeText(
                this, "遥控器样式：${remoteStyleNames[next]}（重进视频/浏览器生效）",
                Toast.LENGTH_LONG
            ).show()
        }

        findViewById<View>(R.id.rowHomeTiles).setOnClickListener { showTileManager() }

        findViewById<View>(R.id.rowClearCache).setOnClickListener {
            Toast.makeText(this, "正在清理缓存…", Toast.LENGTH_SHORT).show()
            // 老电视删几百 MB 缓存要好几秒，放后台线程防界面卡死
            thread {
                val freed = CacheCleaner.clearAll(this)
                runOnUiThread {
                    refreshCacheSize()
                    Toast.makeText(
                        this, "已清理，释放 ${CacheCleaner.formatSize(freed)}", Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        findViewById<View>(R.id.rowUpdateUrl).setOnClickListener {
            showInputDialog(
                title = "台单更新地址",
                current = SettingsStore.getStationsUpdateUrl(this),
                hint = "https://…/stations.json"
            ) { url ->
                SettingsStore.setStationsUpdateUrl(this, url)
                refreshUpdateUrl()
            }
        }

        findViewById<View>(R.id.rowUpdateNow).setOnClickListener {
            Toast.makeText(this, "正在更新台单…", Toast.LENGTH_SHORT).show()
            thread {
                val ok = StationsLoader.updateFromNetwork(this)
                runOnUiThread {
                    Toast.makeText(
                        this,
                        if (ok) "台单已更新" else "更新失败（未配置地址或网络异常）",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        findViewById<View>(R.id.rowLiveUrl).setOnClickListener {
            // 预置源选择 + 最后一项手动输入
            val presets = ChannelsLoader.PRESETS
            val items = (presets.map { it.first } + "手动输入地址…").toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("选择直播清单来源")
                .setItems(items) { _, which ->
                    if (which < presets.size) {
                        SettingsStore.setLiveUpdateUrl(this, presets[which].second)
                        // 切源后立刻拉取一次，马上生效
                        if (presets[which].second.isNotBlank()) {
                            Toast.makeText(this, "正在拉取清单…", Toast.LENGTH_SHORT).show()
                            thread {
                                val ok = ChannelsLoader.updateFromNetwork(this)
                                runOnUiThread {
                                    Toast.makeText(
                                        this,
                                        if (ok) "直播清单已更新" else "拉取失败，进直播页会重试",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        } else {
                            ChannelsLoader.resetToBuiltIn(this)
                            Toast.makeText(this, "已恢复内置清单", Toast.LENGTH_SHORT).show()
                        }
                        refreshLiveUrl()
                    } else {
                        showInputDialog(
                            title = "直播清单地址（m3u 或 json）",
                            current = SettingsStore.getLiveUpdateUrl(this),
                            hint = "https://…/channels.m3u"
                        ) { url ->
                            SettingsStore.setLiveUpdateUrl(this, url)
                            refreshLiveUrl()
                        }
                    }
                }
                .show()
        }

        findViewById<View>(R.id.rowLiveUpdateNow).setOnClickListener {
            Toast.makeText(this, "正在更新直播清单…", Toast.LENGTH_SHORT).show()
            thread {
                val ok = ChannelsLoader.updateFromNetwork(this)
                runOnUiThread {
                    Toast.makeText(
                        this,
                        if (ok) "直播清单已更新" else "更新失败（未配置地址或网络异常）",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        findViewById<View>(R.id.rowCheckLive).setOnClickListener {
            Toast.makeText(this, "正在体检（8 线程并发，最多约 1 分钟）…", Toast.LENGTH_LONG).show()
            thread {
                val r = com.example.bigping.live.StreamChecker.check(this)
                runOnUiThread {
                    if (!isDestroyed) Toast.makeText(
                        this,
                        "体检完成：共 ${r.total} 台，失效 ${r.dead.size} 台（列表里已标灰 ⚠）",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        findViewById<View>(R.id.rowEpgUrl).setOnClickListener {
            showInputDialog(
                title = "EPG 节目单地址（XMLTV，可留空）",
                current = SettingsStore.getEpgUrl(this),
                hint = "https://…/e.xml（支持 .gz）"
            ) { url ->
                SettingsStore.setEpgUrl(this, url)
                refreshEpgUrl()
            }
        }

        findViewById<View>(R.id.rowXsgPackage).setOnClickListener {
            showInputDialog(
                title = "鲜时光包名（抖音官方TV版）",
                current = SettingsStore.getXsgPackage(this),
                hint = "如 com.ixigua.android.tv.wasu"
            ) { pkg ->
                SettingsStore.setXsgPackage(this, pkg)
                refreshXsgPackage()
            }
        }

        findViewById<View>(R.id.rowHongguoTest).setOnClickListener {
            Toast.makeText(this, "正在自检红果原生链路（约 10 秒）…", Toast.LENGTH_LONG).show()
            thread {
                val sb = StringBuilder()
                try {
                    com.example.bigping.hongguo.HongguoSelfTest.run { line ->
                        sb.append(line).append('\n')
                    }
                    runOnUiThread {
                        if (!isDestroyed) AlertDialog.Builder(this)
                            .setTitle("自检通过 ✓")
                            .setMessage(sb.toString().trim())
                            .setPositiveButton("好", null)
                            .show()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        if (!isDestroyed) AlertDialog.Builder(this)
                            .setTitle("自检失败 ✗")
                            .setMessage(
                                sb.toString().trim() +
                                    "\n失败点：${e.javaClass.simpleName}: ${e.message}"
                            )
                            .setPositiveButton("好", null)
                            .show()
                    }
                }
            }
        }

        findViewById<View>(R.id.rowCheckUpdate).setOnClickListener {
            com.example.bigping.update.UpdatePrompt.checkManually(this)
        }
        findViewById<TextView>(R.id.checkUpdateValue).text =
            "当前 v${com.example.bigping.BuildConfig.VERSION_NAME}"

        findViewById<View>(R.id.rowRestore).setOnClickListener {
            StationsLoader.resetToBuiltIn(this)
            ChannelsLoader.resetToBuiltIn(this)
            Toast.makeText(this, "已恢复内置台单和频道清单", Toast.LENGTH_LONG).show()
        }

        refreshAll()
        findViewById<View>(R.id.rowSpeed).requestFocus()
    }

    // ---------- 首页瓷砖管理（排序 + 显隐，设置瓷砖固定最后不参与） ----------

    private val tileIds = listOf("douyin", "hongguo", "live", "radio", "browser")
    private val tileNames = mapOf(
        "douyin" to "视频", "hongguo" to "短剧（红果原生）",
        "live" to "直播", "radio" to "电台", "browser" to "浏览器"
    )

    private fun showTileManager() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("首页瓷砖管理（至少保留一块）")
            .setPositiveButton("完成", null)
            .create()
        dialog.setView(buildTileManagerContent(dialog))
        dialog.show()
    }

    /** 每次操作后关闭重开对话框刷新（AlertDialog.show 之后 setView 不会重渲染）；
     *  遥控焦点落在按钮上（名称不可聚焦） */
    private fun buildTileManagerContent(dialog: AlertDialog): View {
        val visible = SettingsStore.getHomeTiles(this).toMutableList()
        // 可见的按配置顺序在前，隐藏的在后（便于重新打开）
        val ordered = visible + tileIds.filter { it !in visible }

        val col = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        ordered.forEach { id ->
            val isVisible = id in visible
            val row = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = (if (isVisible) "✓ " else "✗ ") + tileNames[id]
                textSize = 22f
                setTextColor(
                    androidx.core.content.ContextCompat.getColor(
                        this@SettingsActivity,
                        if (isVisible) R.color.text_primary else R.color.text_secondary
                    )
                )
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            row.addView(makeTileActionButton("上移") {
                val cur = SettingsStore.getHomeTiles(this).toMutableList()
                val i = cur.indexOf(id)
                if (i > 0) {
                    cur.removeAt(i)
                    cur.add(i - 1, id)
                    SettingsStore.setHomeTiles(this, cur)
                }
                dialog.dismiss()
                showTileManager()
            })
            row.addView(makeTileActionButton(if (isVisible) "隐藏" else "显示") {
                val cur = SettingsStore.getHomeTiles(this).toMutableList()
                if (id in cur) {
                    if (cur.size > 1) cur.remove(id)   // 至少保留一块
                } else {
                    cur.add(id)
                }
                SettingsStore.setHomeTiles(this, cur)
                dialog.dismiss()
                showTileManager()
            })
            col.addView(row)
        }
        return col
    }

    private fun makeTileActionButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 20f
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.tile_bg)
            setTextColor(
                androidx.core.content.ContextCompat.getColor(
                    this@SettingsActivity, R.color.text_primary
                )
            )
            val lp = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.marginStart = 24
            lp.topMargin = 8
            lp.bottomMargin = 8
            layoutParams = lp
            setPadding(32, 12, 32, 12)
            setOnClickListener { onClick() }
        }
    }

    private fun showInputDialog(
        title: String,
        current: String,
        hint: String,
        onSave: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            setText(current)
            this.hint = hint
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("保存") { _, _ -> onSave(input.text.toString()) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshAll() {
        refreshSpeed()
        refreshCacheSize()
        refreshUpdateUrl()
        refreshLiveUrl()
        refreshXsgPackage()
        refreshDouyinUa()
        refreshShortSite()
        refreshRemoteStyle()
        refreshEpgUrl()
    }

    private fun refreshEpgUrl() {
        epgUrlValue.text = SettingsStore.getEpgUrl(this).ifBlank { "未配置（部分源自动带出）" }
    }

    private fun refreshRemoteStyle() {
        remoteStyleValue.text = remoteStyleNames[SettingsStore.getRemoteStyle(this)]
    }

    private fun refreshShortSite() {
        shortSiteValue.text = siteNames[SettingsStore.getShortSite(this)]
    }

    private fun refreshXsgPackage() {
        val pkg = SettingsStore.getXsgPackage(this)
        xsgPackageValue.text = pkg.ifBlank { "自动检测" }
    }

    private fun refreshDouyinUa() {
        douyinUaValue.text = uaModeNames[SettingsStore.getDouyinUaMode(this)]
    }

    private fun refreshSpeed() {
        speedValue.text = speedNames[SettingsStore.getCursorSpeedLevel(this)]
    }

    private fun refreshCacheSize() {
        // 目录遍历是磁盘 IO，放后台统计
        cacheValue.text = "统计中…"
        thread {
            val size = CacheCleaner.getCacheSizeBytes(this)
            runOnUiThread {
                if (!isDestroyed) cacheValue.text = CacheCleaner.formatSize(size)
            }
        }
    }

    private fun refreshUpdateUrl() {
        val url = SettingsStore.getStationsUpdateUrl(this)
        updateUrlValue.text = url.ifBlank { "未配置" }
    }

    private fun refreshLiveUrl() {
        val url = SettingsStore.getLiveUpdateUrl(this)
        // 命中预置源时显示源名称，否则显示原始地址
        liveUrlValue.text = when {
            url.isBlank() -> "内置清单（不在线更新）"
            else -> ChannelsLoader.PRESETS.firstOrNull { it.second == url }?.first ?: url
        }
    }
}
