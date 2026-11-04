package com.example.bigping.radio

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 电台播放服务：前台 Service + MediaSession。
 * - 退出电台页/回首页：继续播放（后台）
 * - 电视熄屏（遥控关机键关屏）：WAKE_MODE_LOCAL 保持 CPU，继续出声
 * - 停播后服务自动退出
 */
class RadioPlayerService : MediaSessionService() {

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(attrs, /* handleAudioFocus= */ true)
            // 熄屏后保持 CPU 唤醒，音频不中断
            setWakeMode(C.WAKE_MODE_LOCAL)
            // 来电/其他音频抢占时自动暂停
            setHandleAudioBecomingNoisy(true)
        }
        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 最近任务被划掉：没在播就停掉服务；在播就继续
        val player = session?.player
        if (player == null || !player.playWhenReady) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
