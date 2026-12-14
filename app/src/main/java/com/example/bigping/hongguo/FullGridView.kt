package com.example.bigping.hongguo

import android.content.Context
import android.util.AttributeSet
import android.widget.GridView

/**
 * 在 ScrollView 里展平全部行的 GridView。
 * 默认 wrap_content 在 UNSPECIFIED 高度下只量一行；这里改为按超大上限测量，
 * 让全部条目一次排开，滚动交给外层 ScrollView（红果页整页滚动用）。
 */
class FullGridView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : GridView(context, attrs, defStyleAttr) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val expanded = MeasureSpec.makeMeasureSpec(Int.MAX_VALUE shr 2, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, expanded)
    }
}
