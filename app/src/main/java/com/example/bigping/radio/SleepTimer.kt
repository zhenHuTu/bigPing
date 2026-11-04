package com.example.bigping.radio

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

/**
 * 电台定时关闭：单例 + 主线程 Handler，页面退出后计时依然有效。
 * 到点时临时连一次 MediaController 停止播放（服务随后自动退出）。
 */
object SleepTimer {

    private const val TAG = "SleepTimer"

    private val handler = Handler(Looper.getMainLooper())
    private var deadlineMs = 0L

    fun set(context: Context, minutes: Int) {
        cancel()
        val appContext = context.applicationContext
        deadlineMs = System.currentTimeMillis() + minutes * 60_000L
        handler.postDelayed({ fire(appContext) }, minutes * 60_000L)
        Log.i(TAG, "sleep timer set: ${minutes}min")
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
        Log.i(TAG, "sleep timer fired, stopping playback")
        val token = SessionToken(context, ComponentName(context, RadioPlayerService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull()
            c?.stop()
            c?.release()
        }, ContextCompat.getMainExecutor(context))
    }
}
