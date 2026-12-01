package com.example.bigping.radio

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.bigping.settings.SettingsStore

/**
 * 定时开启：到点自动播放"上次听到的内容"（直播电台或蜻蜓点播带进度续播）。
 * 与 SleepTimer 同为进程内 Handler 实现——电视场景 App 退到后台后进程通常存活；
 * 进程被系统杀掉则不触发（电视内存充裕时极少发生，可接受的取舍）。
 */
object WakeTimer {

    private const val TAG = "WakeTimer"

    private val handler = Handler(Looper.getMainLooper())
    private var deadlineMs = 0L

    fun set(context: Context, minutes: Int) {
        cancel()
        val appContext = context.applicationContext
        deadlineMs = System.currentTimeMillis() + minutes * 60_000L
        handler.postDelayed({ fire(appContext) }, minutes * 60_000L)
        Log.i(TAG, "wake timer set: ${minutes}min")
    }

    fun cancel() {
        handler.removeCallbacksAndMessages(null)
        deadlineMs = 0L
    }

    /** 剩余分钟数；未设置返回 -1 */
    fun remainingMinutes(): Int {
        if (deadlineMs == 0L) return -1
        val left = deadlineMs - System.currentTimeMillis()
        return if (left <= 0) -1 else (left / 60_000L).toInt() + 1
    }

    private fun fire(context: Context) {
        deadlineMs = 0L
        val (key, title, pos) = SettingsStore.getLastRadio(context) ?: run {
            Log.w(TAG, "wake timer fired but no last radio, skip")
            return
        }
        Log.i(TAG, "wake timer fired, playing last: $title")
        // 连 MediaController（服务没在跑会自动拉起），按上次内容起播
        val token = SessionToken(context, ComponentName(context, RadioPlayerService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            val item = if (key.startsWith("qt:")) {
                // 蜻蜓点播：qt:<cid>:<pid>，带进度续播
                val parts = key.split(":")
                if (parts.size < 3) return@addListener
                MediaItem.Builder()
                    .setUri(QingtingApi.playUrl(parts[1], parts[2]))
                    .setMediaId(key)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                    .build() to pos
            } else {
                MediaItem.Builder()
                    .setUri(key)
                    .setMediaId(key)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                    .build() to 0L
            }
            c.setMediaItem(item.first, item.second)
            c.prepare()
            c.playWhenReady = true
            c.release()
        }, ContextCompat.getMainExecutor(context))
    }
}
