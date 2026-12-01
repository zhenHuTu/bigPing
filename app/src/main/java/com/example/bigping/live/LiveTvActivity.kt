package com.example.bigping.live

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.bigping.R
import com.example.bigping.settings.SettingsStore
import kotlin.concurrent.thread

/**
 * 电视直播：左侧频道列表（按分组带标题行，收藏★排最前）+ 右侧播放画面。
 * - OK 选台，数字键 1-9/0 直达前 10 个频道，长按 OK 收藏
 * - → 全屏；全屏中 ↑/↓ 换台，←/OK/返回退出全屏
 * - 进页面自动续播上次频道；播放失败 2 秒后自动重试一次
 */
class LiveTvActivity : Activity() {

    private lateinit var playerView: PlayerView
    private lateinit var channelList: LinearLayout
    private lateinit var liveStatus: TextView
    private lateinit var leftPanel: View

    private val handler = Handler(Looper.getMainLooper())

    private var player: ExoPlayer? = null
    private var channels: List<Channel> = emptyList()
    private var favorites: Set<String> = emptySet()

    /** 体检标记失效的频道地址（标灰 ⚠，仍可尝试播放） */
    private var deadChannels: Set<String> = emptySet()
    private var playingUrl: String? = null
    private var isFullscreen = false
    private var autoResumed = false

    /** 频道地址 → 列表项视图：退出全屏时把焦点还给正在播的频道 */
    private val itemViews = mutableMapOf<String, View>()

    /** 失败自动重试：每个流地址只自动重试一次，防止死循环 */
    private var retriedUrl: String? = null

    companion object {
        /** 列表最多渲染的频道数：超出截断（电视内存有限，逐条建视图太贵） */
        private const val MAX_CHANNELS = 1000
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            updateStatus()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) retriedUrl = null  // 播起来了才允许下次自动重试
            updateStatus()
        }

        override fun onPlayerError(error: PlaybackException) {
            // 自动重试一次（2 秒后），再失败才提示
            val url = playingUrl
            if (url != null && url != retriedUrl) {
                retriedUrl = url
                liveStatus.text = "信号中断，2 秒后自动重试…"
                handler.postDelayed({
                    if (playingUrl == url) play(url)
                }, 2000)
                return
            }
            liveStatus.text = "播放失败，按 OK 重试或换台"
            liveStatus.setTextColor(
                ContextCompat.getColor(this@LiveTvActivity, R.color.status_error)
            )
            Toast.makeText(this@LiveTvActivity, "播放失败", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_livetv)

        playerView = findViewById(R.id.playerView)
        channelList = findViewById(R.id.channelList)
        liveStatus = findViewById(R.id.liveStatus)
        leftPanel = findViewById(R.id.leftPanel)

        buildPlayer()
        // 手机/触摸场景：点播放画面切换全屏；遥控器用 → 键
        playerView.setOnClickListener { setFullscreen(!isFullscreen) }

        // 一次性迁移：旧版本默认从 iptv-org 拉了英文清单并落盘覆盖；
        // 用户没配自定义地址时，清掉覆盖文件恢复中文内置清单
        if (SettingsStore.getLiveUpdateUrl(this).isBlank() &&
            !SettingsStore.getFlag(this, "channels_reset_v1")
        ) {
            ChannelsLoader.resetToBuiltIn(this)
            SettingsStore.setFlag(this, "channels_reset_v1")
        }

        loadChannels()

        // 后台拉取在线频道清单，成功则刷新列表
        thread {
            if (ChannelsLoader.updateFromNetwork(this)) {
                runOnUiThread { loadChannels() }
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun buildPlayer() {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        // 直播低延迟：收紧缓冲（换台快 1~2 秒），允许轻微加速追帧
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(4000, 12_000, 800, 1500)
            .build()
        player = ExoPlayer.Builder(this).setLoadControl(loadControl).build().apply {
            setAudioAttributes(attrs, /* handleAudioFocus= */ true)
            addListener(playerListener)
        }
        playerView.player = player
        playerView.useController = false  // 遥控器场景不用触摸控制条
    }

    private fun loadChannels() {
        favorites = SettingsStore.getFavorites(this, "live")
        deadChannels = SettingsStore.getDeadChannels(this)
        // 清单可能很大（全球全量源上万台），读文件+解析放后台，避免卡住界面
        thread {
            val loaded = ChannelsLoader.load(this)
                .sortedByDescending { it.url in favorites }
            runOnUiThread { if (!isDestroyed) applyChannels(loaded) }
        }
    }

    private fun applyChannels(loaded: List<Channel>) {
        // 电视内存有限：超大清单截断，避免逐条建视图把内存撑爆（收藏排最前，不受影响）
        channels = if (loaded.size > MAX_CHANNELS) {
            Toast.makeText(
                this, "清单共 ${loaded.size} 台，仅显示前 $MAX_CHANNELS 台", Toast.LENGTH_LONG
            ).show()
            loaded.take(MAX_CHANNELS)
        } else {
            loaded
        }
        channelList.removeAllViews()
        itemViews.clear()

        if (channels.isEmpty()) {
            liveStatus.text = "没有可用频道，请在设置页配置直播清单地址"
            return
        }

        val inflater = LayoutInflater.from(this)
        var lastGroup: String? = null
        var channelOrdinal = 0
        channels.forEach { channel ->
            // 分组标题行（不聚焦，方向键自动跳过）
            if (channel.group.isNotBlank() && channel.group != lastGroup) {
                lastGroup = channel.group
                channelList.addView(makeGroupHeader(channel.group))
            }
            channelOrdinal++
            val url = channel.url
            val item = inflater.inflate(R.layout.item_channel, channelList, false)
            val fav = if (url in favorites) "★ " else ""
            val num = if (channelOrdinal <= 9) "$channelOrdinal "
            else if (channelOrdinal == 10) "0 " else ""
            val dead = url in deadChannels
            item.findViewById<TextView>(R.id.channelName).apply {
                text = "$fav$num${channel.name}" + if (dead) " ⚠" else ""
                setTextColor(
                    ContextCompat.getColor(
                        this@LiveTvActivity,
                        if (dead) R.color.text_secondary else R.color.text_primary
                    )
                )
            }
            item.setOnClickListener { play(url) }
            item.setOnLongClickListener {
                toggleFavorite(url)
                true
            }
            itemViews[url] = item
            channelList.addView(item)
        }
        updateStatus()
        loadEpg()

        // 首次进页面自动续播上次频道（在线清单刷新回调不重复触发）
        if (!autoResumed) {
            autoResumed = true
            val last = SettingsStore.getLastLiveChannel(this)
            if (last != null && channels.any { it.url == last }) {
                play(last)
                Toast.makeText(this, "续播上次频道", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------- EPG 节目单 ----------

    /** 后台拉/读 EPG，按 tvg-id 匹配出每个频道"正在播/接下来"，填到列表副标题 */
    private fun loadEpg() {
        val ids = channels.map { it.tvgId }.filter { it.isNotBlank() }.toSet()
        if (ids.isEmpty() || SettingsStore.getEpgUrl(this).isBlank()) return
        thread {
            EpgLoader.updateFromNetwork(this)
            val map = EpgLoader.loadPrograms(this, ids)
            runOnUiThread { if (!isDestroyed) applyEpg(map) }
        }
    }

    private fun applyEpg(map: Map<String, List<EpgLoader.Program>>) {
        if (map.isEmpty()) return
        val now = System.currentTimeMillis()
        channels.forEach { ch ->
            if (ch.tvgId.isBlank()) return@forEach
            val progs = map[ch.tvgId] ?: return@forEach
            val item = itemViews[ch.url] ?: return@forEach
            val current = progs.firstOrNull { it.startMs <= now && now < it.endMs }
            val next = progs.firstOrNull { it.startMs >= now }
            val text = when {
                current != null && next != null ->
                    "现在：${current.title} · 接下来：${next.title}"
                current != null -> "现在：${current.title}"
                next != null -> "接下来：${next.title}"
                else -> ""
            }
            if (text.isNotEmpty()) {
                item.findViewById<TextView>(R.id.channelEpg).text = text
            }
        }
    }

    private fun makeGroupHeader(group: String): View {
        return TextView(this).apply {
            text = "── $group ──"
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@LiveTvActivity, R.color.text_secondary))
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 6)
        }
    }

    private fun toggleFavorite(url: String) {
        val channel = channels.firstOrNull { it.url == url } ?: return
        val added = SettingsStore.toggleFavorite(this, "live", url)
        Toast.makeText(
            this, if (added) "已收藏：${channel.name}" else "已取消收藏：${channel.name}",
            Toast.LENGTH_SHORT
        ).show()
        loadChannels()
    }

    private fun play(url: String) {
        val channel = channels.firstOrNull { it.url == url } ?: return
        playingUrl = url
        if (url in deadChannels) {
            Toast.makeText(this, "该频道体检标记失效，可能无法播放", Toast.LENGTH_SHORT).show()
        }
        // 注意：不能在这里清 retriedUrl——自动重试也是走 play() 进来的，
        // 清了会导致失败→重试→失败→重试的死循环。播成功时由 onIsPlayingChanged 清。
        SettingsStore.setLastLiveChannel(this, url)
        player?.apply {
            setMediaItem(
                MediaItem.Builder()
                    .setUri(url)
                    // 直播低延迟：允许最高 1.03 倍速追赶直播边缘
                    .setLiveConfiguration(
                        MediaItem.LiveConfiguration.Builder()
                            .setMaxPlaybackSpeed(1.03f)
                            .build()
                    )
                    .build()
            )
            prepare()
            playWhenReady = true
        }
        updateStatus()
    }

    private fun updateStatus() {
        val channel = channels.firstOrNull { it.url == playingUrl }
        val state = player?.playbackState ?: Player.STATE_IDLE
        liveStatus.setTextColor(
            ContextCompat.getColor(this, R.color.text_secondary)
        )
        liveStatus.text = when {
            channel == null -> "未在播放 · OK 选台 · → 全屏 · 长按OK收藏"
            state == Player.STATE_BUFFERING -> "缓冲中：${channel.name}…"
            state == Player.STATE_READY && player?.isPlaying == true ->
                "▶ ${channel.name} · → 全屏"
            else -> channel.name
        }
    }

    // ---------- 全屏 ----------

    private fun setFullscreen(full: Boolean) {
        isFullscreen = full
        leftPanel.visibility = if (full) View.GONE else View.VISIBLE
        if (!full) {
            // 焦点还给正在播的频道（全屏时列表面板隐藏，焦点会丢）
            handler.post {
                itemViews[playingUrl]?.requestFocus()
                    ?: channelList.getChildAt(0)?.requestFocus()
            }
        }
    }

    private fun switchChannel(offset: Int) {
        if (channels.isEmpty()) return
        val cur = channels.indexOfFirst { it.url == playingUrl }
        val next = if (cur < 0) 0
        else (cur + offset + channels.size) % channels.size
        play(channels[next].url)
        Toast.makeText(this, channels[next].name, Toast.LENGTH_SHORT).show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 输入框聚焦时不拦截数字键（防止将来加输入功能时按键被吃掉）
        if (currentFocus is android.widget.EditText) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                // 数字键 1-9/0 直达前 10 个频道
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                    val n = (event.keyCode - KeyEvent.KEYCODE_0 + 9) % 10
                    if (n < channels.size) {
                        play(channels[n].url)
                        return true
                    }
                }
                // 列表态：右键进入全屏
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (!isFullscreen) {
                    setFullscreen(true)
                    return true
                }
                // 全屏态：左键/OK/返回退出全屏，上下键换台
                KeyEvent.KEYCODE_DPAD_LEFT -> if (isFullscreen) {
                    setFullscreen(false)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (isFullscreen) {
                    setFullscreen(false)
                    return true
                }
                KeyEvent.KEYCODE_BACK -> if (isFullscreen) {
                    setFullscreen(false)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> if (isFullscreen) {
                    switchChannel(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (isFullscreen) {
                    switchChannel(1)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        if (player == null) {
            playingUrl = null
            buildPlayer()
            updateStatus()
        }
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacksAndMessages(null)
        playerView.player = null
        player?.stop()
        player?.removeListener(playerListener)
        player?.release()
        player = null
    }
}
