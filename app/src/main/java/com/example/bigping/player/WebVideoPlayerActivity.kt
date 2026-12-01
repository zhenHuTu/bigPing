package com.example.bigping.player

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.example.bigping.R

/**
 * 内置视频播放器：播网页里抓到的真实视频地址（mp4/m3u8）。
 * 用于网页内置播放器在老 WebView 上起不来（"服务不可用/无法连接服务器"）时的兜底。
 *
 * 遥控：←/→ 快进快退 10 秒，OK 播放/暂停，返回退出。
 */
class WebVideoPlayerActivity : Activity() {

    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_REFERER = "extra_referer"

        private const val SEEK_MS = 10_000L

        // 与网页一致的桌面 UA：部分 CDN 校验 UA/Referer 才给流
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var playerStatus: TextView

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) = updateStatus()

        override fun onIsPlayingChanged(isPlaying: Boolean) = updateStatus()

        override fun onPlayerError(error: PlaybackException) {
            playerStatus.text = "播放失败：${error.errorCodeName}\n该地址可能已过期，回网页重进本集再试"
            playerStatus.setTextColor(
                ContextCompat.getColor(this@WebVideoPlayerActivity, R.color.status_error)
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_webvideo)
        playerView = findViewById(R.id.playerView)
        playerStatus = findViewById(R.id.playerStatus)

        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            Toast.makeText(this, "没有可播放的地址", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()

        val headers = buildMap<String, String> {
            if (referer.isNotBlank()) put("Referer", referer)
        }
        val dataSource = DefaultHttpDataSource.Factory()
            .setUserAgent(DESKTOP_UA)
            .setDefaultRequestProperties(headers)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)  // http→https 跳轉也算正常

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .build()
            .apply {
                addListener(listener)
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(url)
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
        playerView.player = player
        playerView.useController = false   // 遥控场景用自己的按键
        playerStatus.text = "缓冲中：$title"
    }

    private fun updateStatus() {
        val p = player ?: return
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        playerStatus.setTextColor(
            ContextCompat.getColor(this, R.color.text_primary)
        )
        playerStatus.text = when {
            p.playbackState == Player.STATE_BUFFERING -> "缓冲中：$title"
            p.isPlaying -> "▶ $title"
            p.playbackState == Player.STATE_ENDED -> "已播完：$title"
            else -> "⏸ $title"
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    player?.seekTo((player?.currentPosition ?: 0) - SEEK_MS)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    player?.seekTo((player?.currentPosition ?: 0) + SEEK_MS)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    player?.let { if (it.isPlaying) it.pause() else it.play() }
                    updateStatus()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        super.onStop()
        playerView.player = null
        player?.removeListener(listener)
        player?.release()
        player = null
    }
}
