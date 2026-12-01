package com.example.bigping.radio

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.bigping.R
import com.example.bigping.douyin.DouyinActivity
import com.example.bigping.settings.SettingsStore
import kotlin.concurrent.thread

/**
 * 电台：三列网格 + 后台服务播放。
 * - 长按 OK 收藏（★ 排最前）；数字键 1-9/0 直达前 10 个台
 * - 断点续播：底部"上次听到"栏可点击续播（蜻蜓点播带进度）
 * - 播放失败自动换同名备用流（如"中国之声"有多条线路）
 * - 定时关闭：退出页面后依然生效
 */
class RadioActivity : Activity() {

    private lateinit var stationGrid: GridView
    private lateinit var nowPlaying: TextView

    private var gridAdapter: StationAdapter? = null
    private var controller: MediaController? = null
    private var stations: List<Station> = emptyList()
    private var favorites: Set<String> = emptySet()

    /** 当前播放的直播台 url（收藏重排后靠它找回位置） */
    private var playingUrl: String? = null
    private var playingIndex = -1

    /** 正在播放的蜻蜓点播节目标题（mediaId 为 "qt:<cid>:<pid>" 时使用） */
    private var onDemandTitle: String? = null

    /** 播放失败已自动换过的流地址，防止无限循环 */
    private val retriedUrls = mutableSetOf<String>()

    /** 正在显示的对话框数：有对话框时数字键不拦截（搜索框要能输数字） */
    private var openDialogs = 0

    private fun AlertDialog.Builder.showTracked(): AlertDialog {
        val d = show()
        openDialogs++
        d.setOnDismissListener { openDialogs-- }
        return d
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            updateStatuses()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) retriedUrls.clear()  // 播起来了才清零换源记录
            updateStatuses()
        }

        // 点播队列自动连播下一集时，标题跟着当前集走
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem?.mediaId?.startsWith("qt:") == true) {
                onDemandTitle = mediaItem.mediaMetadata.title?.toString()
                playingUrl = null
                playingIndex = -1
                SettingsStore.setLastRadio(
                    this@RadioActivity, mediaItem.mediaId, onDemandTitle ?: "", 0L
                )
                updateStatuses()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // 直播台失败：自动换同名备用流（如"中国之声（央广）"→"中国之声·蜻蜓流"）
            if (tryFallbackStream()) return
            updateStatuses("播放失败")
            Toast.makeText(this@RadioActivity, "播放失败，按 OK 重试", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_radio)

        stationGrid = findViewById(R.id.stationGrid)
        nowPlaying = findViewById(R.id.nowPlaying)

        // 列表最前面的入口
        findViewById<TextView>(R.id.entryQingting).setOnClickListener { showSearchDialog() }
        findViewById<TextView>(R.id.entryXimalaya).setOnClickListener {
            // 喜马拉雅接口有风控签名，原生搜索做不了，走内置浏览器网页版
            startActivity(
                Intent(this, DouyinActivity::class.java)
                    .putExtra(DouyinActivity.EXTRA_URL, "https://m.ximalaya.com/")
            )
        }
        findViewById<TextView>(R.id.entrySleepTimer).setOnClickListener { showSleepTimerDialog() }
        findViewById<TextView>(R.id.entryWakeTimer).setOnClickListener { showWakeTimerDialog() }
        // 底部栏：空闲时点击 = 续播上次内容
        nowPlaying.setOnClickListener { resumeLastIfIdle() }

        // 初始焦点给搜索入口（列表最前面），而不是第一个台
        findViewById<TextView>(R.id.entryQingting).requestFocus()

        // Android 13+ 手机需要运行时通知权限，否则后台播放通知不显示（不影响播放本身）
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        loadStations()
        connectController()

        // 后台拉取在线台单，成功则刷新列表
        thread {
            if (StationsLoader.updateFromNetwork(this)) {
                runOnUiThread { loadStations() }
            }
        }
    }

    /** 连接后台播放服务（未运行会自动以 foreground 方式拉起） */
    private fun connectController() {
        val token = SessionToken(this, ComponentName(this, RadioPlayerService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            // 页面已退出/销毁后才连上服务：直接释放，避免挂着监听器泄漏
            if (isFinishing || isDestroyed) {
                c.release()
                return@addListener
            }
            controller = c
            c.addListener(playerListener)
            // 恢复播放状态：直播台 mediaId 存流地址；点播是 "qt:<cid>:<pid>"
            val mediaId = c.currentMediaItem?.mediaId
            if (mediaId?.startsWith("qt:") == true) {
                playingUrl = null
                onDemandTitle = c.currentMediaItem?.mediaMetadata?.title?.toString()
            } else {
                playingUrl = mediaId
                onDemandTitle = null
            }
            playingIndex = stations.indexOfFirst { it.url == playingUrl }
            updateStatuses()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun loadStations() {
        favorites = SettingsStore.getFavorites(this, "radio")
        // 收藏的排最前（各自保持原有相对顺序）
        stations = StationsLoader.load(this)
            .sortedByDescending { it.url in favorites }

        if (stations.isEmpty()) {
            nowPlaying.text = "没有可用电台，请检查台单配置"
            return
        }

        // 收藏重排后，按 url 找回正在播放的位置
        playingIndex = stations.indexOfFirst { it.url == playingUrl }

        val adapter = StationAdapter(stations)
        gridAdapter = adapter
        stationGrid.adapter = adapter
        stationGrid.onItemClickListener =
            AdapterView.OnItemClickListener { _, _, position, _ -> play(position) }
        stationGrid.onItemLongClickListener =
            AdapterView.OnItemLongClickListener { _, _, position, _ ->
                toggleFavorite(position)
                true
            }
        updateStatuses()
    }

    private fun toggleFavorite(position: Int) {
        val station = stations.getOrNull(position) ?: return
        val added = SettingsStore.toggleFavorite(this, "radio", station.url)
        Toast.makeText(
            this, if (added) "已收藏：${station.name}" else "已取消收藏：${station.name}",
            Toast.LENGTH_SHORT
        ).show()
        loadStations()
    }

    private fun play(index: Int) {
        val station = stations.getOrNull(index) ?: return
        val c = controller ?: return

        // 再按正在播放的台 = 停止（服务随后自动退出）
        if (station.url == playingUrl &&
            (c.isPlaying || c.playbackState == Player.STATE_BUFFERING)
        ) {
            c.stop()
            playingUrl = null
            playingIndex = -1
            updateStatuses()
            return
        }

        playingUrl = station.url
        playingIndex = index
        onDemandTitle = null
        // 注意：不能在这里清 retriedUrls——自动换源也是走 play() 进来的，
        // 清了会导致两条坏线路之间无限乒乓。播成功时由 onIsPlayingChanged 清。
        SettingsStore.setLastRadio(this, station.url, station.name, 0L)
        c.setMediaItem(
            MediaItem.Builder()
                .setUri(station.url)
                .setMediaId(station.url)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(station.name).build())
                .build()
        )
        c.prepare()
        c.playWhenReady = true
        updateStatuses()
    }

    /** 播放失败时换同名备用流；没有可换的返回 false */
    private fun tryFallbackStream(): Boolean {
        val currentUrl = playingUrl ?: return false
        retriedUrls.add(currentUrl)
        val base = stations.getOrNull(playingIndex)?.name ?: return false
        val prefix = base.substringBefore("·").substringBefore("（")
        val altIndex = stations.indexOfFirst {
            it.url != currentUrl && it.url !in retriedUrls &&
                it.name.substringBefore("·").substringBefore("（") == prefix
        }
        if (altIndex < 0) return false
        Toast.makeText(
            this, "线路失败，自动切换：${stations[altIndex].name}", Toast.LENGTH_LONG
        ).show()
        play(altIndex)
        return true
    }

    // ---------- 断点续播 ----------

    private fun resumeLastIfIdle() {
        val c = controller ?: return
        if (c.playbackState != Player.STATE_IDLE &&
            c.playbackState != Player.STATE_ENDED
        ) return
        val (key, title, pos) = SettingsStore.getLastRadio(this) ?: return

        if (key.startsWith("qt:")) {
            // 蜻蜓点播：qt:<cid>:<pid>，带进度续播
            val parts = key.split(":")
            if (parts.size < 3) return
            onDemandTitle = title
            playingUrl = null
            playingIndex = -1
            c.setMediaItem(
                MediaItem.Builder()
                    .setUri(QingtingApi.playUrl(parts[1], parts[2]))
                    .setMediaId(key)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                    .build(),
                pos
            )
            c.prepare()
            c.playWhenReady = true
        } else {
            val index = stations.indexOfFirst { it.url == key }
            if (index < 0) return
            play(index)
            return
        }
        updateStatuses()
        Toast.makeText(this, "续播：$title", Toast.LENGTH_SHORT).show()
    }

    // ---------- 定时关闭 ----------

    private fun showSleepTimerDialog() {
        val remaining = SleepTimer.remainingMinutes()
        val options = mutableListOf("15 分钟后", "30 分钟后", "60 分钟后", "90 分钟后")
        if (remaining > 0) options.add("取消定时（剩 ${remaining} 分钟）")
        val minutes = listOf(15, 30, 60, 90)
        AlertDialog.Builder(this)
            .setTitle(if (remaining > 0) "定时关闭（已设：剩 $remaining 分钟）" else "定时关闭")
            .setItems(options.toTypedArray()) { _, which ->
                if (which < minutes.size) {
                    SleepTimer.set(this, minutes[which])
                    Toast.makeText(
                        this, "${minutes[which]} 分钟后自动停止播放", Toast.LENGTH_LONG
                    ).show()
                } else {
                    SleepTimer.cancel()
                    Toast.makeText(this, "已取消定时", Toast.LENGTH_SHORT).show()
                }
                updateStatuses()
            }
            .showTracked()
    }

    // ---------- 定时开启 ----------

    private fun showWakeTimerDialog() {
        val remaining = WakeTimer.remainingMinutes()
        val options = mutableListOf("15 分钟后", "30 分钟后", "60 分钟后", "90 分钟后")
        if (remaining > 0) options.add("取消定时（剩 ${remaining} 分钟）")
        val minutes = listOf(15, 30, 60, 90)
        AlertDialog.Builder(this)
            .setTitle(
                if (remaining > 0) "定时开启（已设：剩 $remaining 分钟）"
                else "定时开启（到点播放上次内容）"
            )
            .setItems(options.toTypedArray()) { _, which ->
                if (which < minutes.size) {
                    WakeTimer.set(this, minutes[which])
                    Toast.makeText(
                        this, "${minutes[which]} 分钟后自动播放上次听到的内容",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    WakeTimer.cancel()
                    Toast.makeText(this, "已取消定时", Toast.LENGTH_SHORT).show()
                }
                updateStatuses()
            }
            .showTracked()
    }

    // ---------- 蜻蜓FM 节目搜索 ----------

    /** 第一步：有搜索历史先给历史，否则直接弹输入框 */
    private fun showSearchDialog() {
        val history = SettingsStore.getSearchHistory(this)
        if (history.isNotEmpty()) {
            val items = (history + "输入新关键词…").toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("蜻蜓FM 节目搜索")
                .setItems(items) { _, which ->
                    if (which < history.size) {
                        searchChannels(history[which])
                    } else {
                        showKeywordInput()
                    }
                }
                .showTracked()
        } else {
            showKeywordInput()
        }
    }

    private fun showKeywordInput() {
        val input = EditText(this).apply { hint = "输入节目名，如：相声 / 三国 / 故事" }
        AlertDialog.Builder(this)
            .setTitle("蜻蜓FM 节目搜索")
            .setView(input)
            .setPositiveButton("搜索") { _, _ ->
                val kw = input.text.toString().trim()
                if (kw.isNotEmpty()) {
                    SettingsStore.addSearchHistory(this, kw)
                    searchChannels(kw)
                }
            }
            .setNegativeButton("取消", null)
            .showTracked()
    }

    /** 第二步：展示搜到的专辑列表 */
    private fun searchChannels(keyword: String) {
        Toast.makeText(this, "正在搜索「$keyword」…", Toast.LENGTH_SHORT).show()
        thread {
            val channels = QingtingApi.search(keyword)
            runOnUiThread {
                if (channels.isEmpty()) {
                    Toast.makeText(this, "没搜到相关节目，换个词试试", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val names = channels.map { c ->
                    val count = if (c.programCount > 0) " · ${c.programCount}集" else ""
                    val pc = if (c.playCount.isNotBlank()) " · 播放${c.playCount}" else ""
                    "${c.title}$count$pc"
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("「$keyword」搜索结果")
                    .setItems(names) { _, which -> loadPrograms(channels[which]) }
                    .setNegativeButton("取消", null)
                    .showTracked()
            }
        }
    }

    /** 第三步：展示专辑的节目单（最新在前） */
    private fun loadPrograms(channel: QingtingApi.QtChannel) {
        Toast.makeText(this, "正在读取《${channel.title}》节目单…", Toast.LENGTH_SHORT).show()
        thread {
            val programs = QingtingApi.programs(channel.id)
            runOnUiThread {
                if (programs.isEmpty()) {
                    Toast.makeText(this, "节目单读取失败", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val names = programs.map { p ->
                    val min = p.durationSec / 60
                    if (min > 0) "${p.title}（${min}分钟）" else p.title
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(channel.title)
                    .setItems(names) { _, which ->
                        playOnDemand(channel, programs, which)
                    }
                    .setNegativeButton("取消", null)
                    .showTracked()
            }
        }
    }

    /**
     * 播放蜻蜓点播：把整张专辑排成播放队列（由旧到新），从选中的那集开始，
     * 播完自动顺序连播下一集，直到专辑播完才停。
     */
    private fun playOnDemand(
        channel: QingtingApi.QtChannel,
        programs: List<QingtingApi.QtProgram>,
        pickedIndex: Int
    ) {
        val c = controller ?: return
        playingUrl = null
        playingIndex = -1

        // programs 是最新在前（desc），反转为正序队列，从选中的集往后播
        val queue = programs.asReversed()
        val startIndex = (queue.size - 1 - pickedIndex).coerceIn(0, queue.size - 1)
        val items = queue.map { p ->
            MediaItem.Builder()
                .setUri(QingtingApi.playUrl(channel.id, p.id))
                .setMediaId("qt:${channel.id}:${p.id}")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("${channel.title} · ${p.title}")
                        .build()
                )
                .build()
        }
        onDemandTitle = "${channel.title} · ${queue[startIndex].title}"
        SettingsStore.setLastRadio(
            this, "qt:${channel.id}:${queue[startIndex].id}", onDemandTitle ?: "", 0L
        )
        c.setMediaItems(items, startIndex, 0L)
        c.prepare()
        c.playWhenReady = true
        updateStatuses()
        Toast.makeText(
            this, "从第 ${startIndex + 1} 集开始连播，共 ${queue.size} 集",
            Toast.LENGTH_LONG
        ).show()
    }

    /** 三列网格适配器：播放状态（文字+颜色）整体刷新，只标在 playingIndex 那一格 */
    private inner class StationAdapter(
        private val data: List<Station>
    ) : BaseAdapter() {
        var playingIndex = -1
        var statusText = ""
        var statusColorRes = R.color.text_secondary

        override fun getCount() = data.size
        override fun getItem(position: Int) = data[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(this@RadioActivity)
                .inflate(R.layout.item_station, parent, false)
            val station = data[position]
            // ★ 收藏标记；前 10 个台带数字键直达序号
            val fav = if (station.url in favorites) "★ " else ""
            val num = if (position < 9) "${position + 1} "
            else if (position == 9) "0 " else ""
            view.findViewById<TextView>(R.id.stationName).text = "$fav$num${station.name}"
            val status = view.findViewById<TextView>(R.id.stationStatus)
            if (position == playingIndex && statusText.isNotEmpty()) {
                status.text = statusText
                status.setTextColor(
                    ContextCompat.getColor(this@RadioActivity, statusColorRes)
                )
            } else {
                status.text = ""
            }
            return view
        }
    }

    private fun updateStatuses(errorText: String? = null) {
        val c = controller
        val state = c?.playbackState ?: Player.STATE_IDLE
        gridAdapter?.let { adapter ->
            adapter.playingIndex = playingIndex
            val (text, colorRes) = when {
                playingIndex < 0 -> "" to R.color.text_secondary
                errorText != null -> errorText to R.color.status_error
                state == Player.STATE_BUFFERING -> "缓冲中…" to R.color.text_secondary
                state == Player.STATE_READY && c?.isPlaying == true ->
                    "▶ 播放中" to R.color.status_ok
                state == Player.STATE_ENDED || state == Player.STATE_IDLE ->
                    "已停止" to R.color.text_secondary
                else -> "" to R.color.text_secondary
            }
            adapter.statusText = text
            adapter.statusColorRes = colorRes
            adapter.notifyDataSetChanged()
        }

        val timer = SleepTimer.remainingMinutes().let { if (it > 0) " · ⏲${it}分钟后停" else "" }
        val wake = WakeTimer.remainingMinutes().let { if (it > 0) " · ⏰${it}分钟后播" else "" }
        val current = stations.getOrNull(playingIndex)
        nowPlaying.text = when {
            // 播放失败要体现在底部提示里（点播没有列表行可标红）
            errorText != null ->
                "播放失败：${onDemandTitle ?: current?.name ?: ""} · 重新选择播放$wake"
            // 蜻蜓点播节目正在播放
            onDemandTitle != null &&
                state != Player.STATE_IDLE && state != Player.STATE_ENDED ->
                "正在播放：$onDemandTitle$timer · 可退出页面/熄屏继续听"
            current != null
                && state != Player.STATE_IDLE && state != Player.STATE_ENDED ->
                "正在播放：${current.name}$timer · 再按一次停止"
            else -> {
                val last = SettingsStore.getLastRadio(this)
                if (last != null) "未在播放 · 上次听到：${last.second} · 点这里续播$wake"
                else "未在播放 · OK 播放/切换，返回退出$wake"
            }
        }
    }

    /** 数字键 1-9/0 直达前 10 个台（对话框打开时不拦截，搜索框要能输数字） */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (openDialogs > 0 || currentFocus is EditText) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            event.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9
        ) {
            val n = (event.keyCode - KeyEvent.KEYCODE_0 + 9) % 10
            if (n < stations.size) {
                play(n)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        // 回到页面时如果控制器已断开（服务一直在播），重连恢复状态
        if (controller == null) {
            connectController()
        }
    }

    override fun onStop() {
        super.onStop()
        // 记住蜻蜓点播进度，供下次续播
        val c = controller
        if (c?.currentMediaItem?.mediaId?.startsWith("qt:") == true) {
            SettingsStore.setLastRadioPosition(this, c.currentPosition)
        }
        // 不停播：只断开 UI 控制器，服务继续后台播放
        controller?.removeListener(playerListener)
        controller?.release()
        controller = null
    }
}
