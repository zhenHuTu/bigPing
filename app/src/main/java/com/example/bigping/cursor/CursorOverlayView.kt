package com.example.bigping.cursor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * 虚拟光标绘制层：置于 WebView 之上的透明 View，画一个带光圈的箭头光标。
 * 不接收任何焦点/触摸事件（按键在 Activity 层拦截）。
 */
class CursorOverlayView(context: Context) : View(context) {

    var cursorX = 0f
        private set
    var cursorY = 0f
        private set

    var visible = true
        set(value) {
            field = value
            invalidate()
        }

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 255, 213, 79) // 半透明光圈
        style = Paint.Style.FILL
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // 与 colors.xml 的 cursor_color 一致（柔和琥珀色，比纯黄在电视上耐看）
        color = Color.parseColor("#FFD54F")
        style = Paint.Style.FILL
    }
    private val arrowStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val arrowPath = Path()

    init {
        // 经典鼠标箭头形状（以光标点为箭头尖端）
        arrowPath.moveTo(0f, 0f)
        arrowPath.lineTo(0f, 48f)
        arrowPath.lineTo(13f, 37f)
        arrowPath.lineTo(22f, 58f)
        arrowPath.lineTo(30f, 54f)
        arrowPath.lineTo(21f, 34f)
        arrowPath.lineTo(36f, 34f)
        arrowPath.close()
    }

    fun moveTo(x: Float, y: Float) {
        cursorX = x
        cursorY = y
        invalidate()
    }

    fun moveBy(dx: Float, dy: Float) {
        moveTo(
            (cursorX + dx).coerceIn(0f, width.toFloat()),
            (cursorY + dy).coerceIn(0f, height.toFloat())
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (cursorX == 0f && cursorY == 0f) {
            moveTo(w / 2f, h / 2f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!visible) return
        canvas.drawCircle(cursorX, cursorY, 34f, haloPaint)
        canvas.save()
        canvas.translate(cursorX, cursorY)
        canvas.drawPath(arrowPath, arrowPaint)
        canvas.drawPath(arrowPath, arrowStroke)
        canvas.restore()
    }
}
