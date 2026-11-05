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

    private val speedNames = arrayOf("慢", "中", "快")
    private val uaModeNames = arrayOf("桌面版（默认）", "手机版（桌面版空白时用）")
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
                this, "抖音 UA：${uaModeNames[next]}（重进抖音生效）", Toast.LENGTH_LONG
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

        findViewById<View>(R.id.rowRestore).setOnClickListener {
            StationsLoader.resetToBuiltIn(this)
            ChannelsLoader.resetToBuiltIn(this)
            Toast.makeText(this, "已恢复内置台单和频道清单", Toast.LENGTH_LONG).show()
        }

        refreshAll()
        findViewById<View>(R.id.rowSpeed).requestFocus()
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
