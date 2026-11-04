package com.example.bigping.cursor

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import com.example.bigping.BuildConfig
import com.example.bigping.settings.SettingsStore

/**
 * 虚拟光标控制器：键盘/光标双模式。
 *
 * 键盘模式（默认，刷视频用）：方向键/OK 不拦截，作为键盘事件发给 WebView，
 *   抖音网页版原生支持方向键切换视频、回车播放。
 * 光标模式（点按钮/链接用）：方向键移动光标（长按加速），OK 在光标处合成触摸点击，
 *   按住 OK + 方向键 = 拖拽滚动网页。
 *
 * 菜单键（MENU）在两种模式间切换。
 */
class VirtualCursorController(
    private val webView: WebView,
    private val overlay: CursorOverlayView,
    private val onModeChanged: (mode: Int) -> Unit,
) {
    companion object {
        const val MODE_KEYBOARD = 0
        const val MODE_CURSOR = 1

        private const val TAG = "VirtualCursor"
        private const val TICK_MS = 16L

        // 开发期键值摸底：实机按一遍所有键，从 logcat 确认海信遥控键值映射（仅 debug 包）
        private val LOG_ALL_KEYS = BuildConfig.DEBUG
    }

    var mode = MODE_KEYBOARD
        private set

    private val handler = Handler(Looper.getMainLooper())

    // 当前按下的方向集合（支持斜向）
    private val pressedDirs = mutableSetOf<Int>()
    private var ticks = 0

    // OK 按住状态（用于拖拽）
    private var okDownTime = 0L
    private var okDragging = false
    private var okMoved = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (pressedDirs.isEmpty()) return
            val speed = SettingsStore.getCursorSpeed(webView.context)
            val v = (speed.base + speed.accel * ticks).coerceAtMost(speed.max)
            ticks++

            var dx = 0f
            var dy = 0f
            if (KeyEvent.KEYCODE_DPAD_LEFT in pressedDirs) dx -= v
            if (KeyEvent.KEYCODE_DPAD_RIGHT in pressedDirs) dx += v
            if (KeyEvent.KEYCODE_DPAD_UP in pressedDirs) dy -= v
            if (KeyEvent.KEYCODE_DPAD_DOWN in pressedDirs) dy += v

            overlay.moveBy(dx, dy)
            if (okDragging) {
                okMoved = true
                dispatchTouch(MotionEvent.ACTION_MOVE, overlay.cursorX, overlay.cursorY)
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    fun setMode(newMode: Int) {
        if (mode == newMode) return
        mode = newMode
        SettingsStore.setInputMode(webView.context, newMode)
        overlay.visible = (newMode == MODE_CURSOR)
        stopAll()
        onModeChanged(newMode)
    }

    fun restoreMode(savedMode: Int) {
        mode = savedMode
        overlay.visible = (savedMode == MODE_CURSOR)
        onModeChanged(mode)
    }

    /**
     * @return true 表示事件已被消费，Activity 不再往下传
     */
    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (LOG_ALL_KEYS) {
            Log.d(TAG, "key=${event.keyCode} action=${event.action} mode=$mode")
        }

        // 菜单键：切换模式（两种模式下都拦截）
        if (event.keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_DOWN
            && event.repeatCount == 0
        ) {
            setMode(if (mode == MODE_KEYBOARD) MODE_CURSOR else MODE_KEYBOARD)
            return true
        }

        if (mode == MODE_KEYBOARD) {
            // 键盘模式：方向键/OK 全部放行给 WebView（网页版抖音原生支持键盘操作）
            return false
        }

        // ---- 光标模式 ----
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                handleDpad(event)
                true
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                handleOk(event)
                true
            }

            else -> false
        }
    }

    private fun handleDpad(event: KeyEvent) {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (pressedDirs.isEmpty()) {
                    ticks = 0
                    handler.post(tickRunnable)
                }
                pressedDirs.add(event.keyCode)
                if (okDownTime > 0L && !okDragging) {
                    // 按住 OK 后移动方向键 = 进入拖拽
                    okDragging = true
                }
            }

            KeyEvent.ACTION_UP -> {
                pressedDirs.remove(event.keyCode)
            }
        }
    }

    private fun handleOk(event: KeyEvent) {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    okDownTime = SystemClock.uptimeMillis()
                    okDragging = false
                    okMoved = false
                    dispatchTouch(MotionEvent.ACTION_DOWN, overlay.cursorX, overlay.cursorY)
                }
            }

            KeyEvent.ACTION_UP -> {
                if (okDownTime > 0L) {
                    dispatchTouch(MotionEvent.ACTION_UP, overlay.cursorX, overlay.cursorY)
                    okDownTime = 0L
                    okDragging = false
                    okMoved = false
                }
            }
        }
    }

    private fun dispatchTouch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val downTime = if (okDownTime > 0L) okDownTime else now
        val ev = MotionEvent.obtain(
            downTime, now, action, x, y, 0
        ).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.dispatchTouchEvent(ev)
        ev.recycle()
    }

    /** 停止一切进行中的移动/拖拽（切模式、页面销毁时调用） */
    fun stopAll() {
        pressedDirs.clear()
        handler.removeCallbacks(tickRunnable)
        if (okDownTime > 0L) {
            dispatchTouch(MotionEvent.ACTION_UP, overlay.cursorX, overlay.cursorY)
            okDownTime = 0L
            okDragging = false
        }
    }

    fun destroy() {
        stopAll()
        handler.removeCallbacksAndMessages(null)
    }

    /** 供外部读取光标坐标（备用） */
    fun cursorPosition(): Pair<Float, Float> = overlay.cursorX to overlay.cursorY
}
