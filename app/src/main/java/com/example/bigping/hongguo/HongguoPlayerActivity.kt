package com.example.bigping.hongguo

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.bigping.R
import com.hongguotv.core.RemoteVideo
import kotlin.concurrent.thread

/**
 * 红果短剧播放器：流来自 App 协议解析（RemoteVideo 分段拉流 + 内置解密），不经 WebView。
 *
 * 遥控：←/→ 快进快退 10 秒，↑/↓ 上一集/下一集，OK 播放/暂停，返回退出。播完自动下一集。
 */
@OptIn(UnstableApi::class)
class HongguoPlayerActivity : Activity() {

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_EPISODES = "extra_episodes"
        const val EXTRA_INDEX = "extra_index"
        // 可选：传入剧集信息后，每次成功加载一集自动写入"看过"（继续看用）
        const val EXTRA_SERIES_ID = "extra_series_id"
        const val EXTRA_COVER = "extra_cover"
        const val EXTRA_BADGE = "extra_badge"

        private const val SEEK_MS = 10_000L
    }

    private var player: ExoPlayer? = null
    private var video: RemoteVideo? = null
    private lateinit var playerView: PlayerView
    private lateinit var playerStatus: TextView

    private lateinit var title: String
    private lateinit var episodes: List<String>
    private var index = 0
    private var seriesId = ""
    private var cover = ""
    private var badge = ""

    /** 换集/退出时丢弃落后的加载结果 */
    @Volatile
    private var loadGeneration = 0

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            updateStatus()
            if (playbackState == Player.STATE_ENDED) switchEpisode(index + 1)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = updateStatus()

        override fun onPlayerError(error: PlaybackException) {
            playerStatus.setTextColor(
                ContextCompat.getColor(this@HongguoPlayerActivity, R.color.status_error)
            )
            playerStatus.text = "播放失败：${error.errorCodeName}\n按 OK 重试，或按 ↑/↓ 换集"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_hongguo_player)
        playerView = findViewById(R.id.playerView)
        playerStatus = findViewById(R.id.playerStatus)

        title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        episodes = intent.getStringArrayExtra(EXTRA_EPISODES)?.toList().orEmpty()
        index = intent.getIntExtra(EXTRA_INDEX, 0)
        seriesId = intent.getStringExtra(EXTRA_SERIES_ID).orEmpty()
        cover = intent.getStringExtra(EXTRA_COVER).orEmpty()
        badge = intent.getStringExtra(EXTRA_BADGE).orEmpty()
        if (episodes.isEmpty() || index !in episodes.indices) {
            Toast.makeText(this, "没有可播放的剧集", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        loadEpisode(index)
    }

    private fun episodeLabel() = "$title 第 ${index + 1}/${episodes.size} 集"

    private fun loadEpisode(target: Int) {
        val gen = ++loadGeneration
        releasePlayback()
        playerStatus.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        playerStatus.text = "正在解析：${episodeLabel()}"
        thread {
            try {
                val stream = Hongguo.openStream(episodes[target])
                runOnUiThread {
                    if (isDestroyed || gen != loadGeneration) {
                        stream.close()
                        return@runOnUiThread
                    }
                    video = stream
                    player = ExoPlayer.Builder(this)
                        .setMediaSourceFactory(hongguoMediaSourceFactory(stream))
                        .build()
                        .apply {
                            addListener(listener)
                            setMediaItem(MediaItem.fromUri(Uri.parse("hongguo://episode")))
                            prepare()
                            playWhenReady = true
                        }
                    playerView.player = player
                    playerStatus.text = "缓冲中：${episodeLabel()}"
                    // 成功加载一集即写入"看过"：自动连播也能记下最新进度
                    if (seriesId.isNotBlank()) {
                        HongguoLibrary.recordWatched(
                            com.hongguotv.core.Series(seriesId, title, cover, "", badge),
                            target, episodes.size
                        )
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isDestroyed || gen != loadGeneration) return@runOnUiThread
                    playerStatus.setTextColor(
                        ContextCompat.getColor(this, R.color.status_error)
                    )
                    playerStatus.text = "解析失败：${e.message ?: "网络异常"}\n按 OK 重试，按 ↑/↓ 换集，返回退出"
                }
            }
        }
    }

    private fun switchEpisode(target: Int) {
        if (target !in episodes.indices) {
            if (target >= episodes.size) {
                playerStatus.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
                playerStatus.text = "已是最后一集：$title"
            }
            return
        }
        index = target
        loadEpisode(target)
    }

    private fun updateStatus() {
        val p = player ?: return
        playerStatus.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        playerStatus.text = when {
            p.playbackState == Player.STATE_BUFFERING -> "缓冲中：${episodeLabel()}"
            p.isPlaying -> "▶ ${episodeLabel()}"
            p.playbackState == Player.STATE_ENDED -> "已播完：${episodeLabel()}"
            else -> "⏸ ${episodeLabel()}"
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    player?.seekTo((player?.currentPosition ?: 0) - SEEK_MS)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    player?.seekTo((player?.currentPosition ?: 0) + SEEK_MS)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    switchEpisode(index - 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    switchEpisode(index + 1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    val p = player
                    if (p == null || p.playbackState == Player.STATE_IDLE ||
                        p.playerError != null
                    ) {
                        // 解析/播放失败或还没建好：OK = 重试本集
                        loadEpisode(index)
                    } else {
                        if (p.isPlaying) p.pause() else p.play()
                    }
                    updateStatus()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun releasePlayback() {
        playerView.player = null
        player?.removeListener(listener)
        player?.release()
        player = null
        video?.close()
        video = null
    }

    override fun onStop() {
        super.onStop()
        loadGeneration++
        releasePlayback()
    }

    /** 退到后台（按了主页键）再回来：onStop 已释放播放器，回到当前集重新解析续播 */
    override fun onRestart() {
        super.onRestart()
        if (::episodes.isInitialized && episodes.isNotEmpty()) loadEpisode(index)
    }
}
