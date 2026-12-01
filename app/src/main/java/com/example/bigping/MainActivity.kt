package com.example.bigping

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import com.example.bigping.browser.BrowserActivity
import com.example.bigping.douyin.DouyinActivity
import com.example.bigping.live.LiveTvActivity
import com.example.bigping.radio.RadioActivity
import com.example.bigping.settings.SettingsActivity
import com.example.bigping.settings.SettingsStore
import com.example.bigping.update.UpdatePrompt

/**
 * 首页：视频 / 直播 / 电台 / 浏览器 / 设置 五个瓷砖，方向键切换焦点，OK 进入。
 */
class MainActivity : Activity() {

    companion object {
        private const val TAG = "MainActivity"

        // 鲜时光（抖音官方 TV 版）包名候选：华数版 / 百视通版
        private val XSG_PACKAGE_CANDIDATES = listOf(
            "com.ixigua.android.tv.wasu",   // 华数鲜时光
            "com.ixigua.android.tv.bestv",  // 百视通鲜时光
        )
    }

    private lateinit var tileDouyinSub: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tileDouyinSub = findViewById(R.id.tileDouyinSub)

        setupTile(findViewById(R.id.tileDouyin), null) // 视频：优先鲜时光，其次网页版
        setupTile(findViewById(R.id.tileHongguo), com.example.bigping.hongguo.HongguoActivity::class.java)
        setupTile(findViewById(R.id.tileLive), LiveTvActivity::class.java)
        setupTile(findViewById(R.id.tileRadio), RadioActivity::class.java)
        setupTile(findViewById(R.id.tileSettings), SettingsActivity::class.java)
        setupTile(findViewById(R.id.tileYsc), BrowserActivity::class.java)

        // 按设置页的瓷砖管理排序/显隐，焦点给第一块可见瓷砖
        applyTileConfig()
        firstVisibleTile()?.requestFocus()

        // 应用内更新：后台检查，有新版才弹窗（每次启动最多弹一次）
        UpdatePrompt.checkOnLaunch(this)
    }

    override fun onResume() {
        super.onResume()
        // 设置页可能改了瓷砖配置，回来重排
        applyTileConfig()
        // 重排是 removeView/addView，焦点可能丢；丢了就还给第一块可见瓷砖
        if (currentFocus == null) firstVisibleTile()?.requestFocus()
        // 瓷砖副标题动态显示鲜时光安装状态
        tileDouyinSub.text = if (findLaunchIntent(
                SettingsStore.getXsgPackage(this), XSG_PACKAGE_CANDIDATES
            ) != null
        ) "官方TV版" else "网页版"
    }

    private fun tileViews(): Map<String, View> = mapOf(
        "douyin" to findViewById(R.id.tileDouyin),
        "hongguo" to findViewById(R.id.tileHongguo),
        "live" to findViewById(R.id.tileLive),
        "radio" to findViewById(R.id.tileRadio),
        "browser" to findViewById(R.id.tileYsc),
    )

    private fun firstVisibleTile(): View? {
        val order = SettingsStore.getHomeTiles(this)
        return tileViews()[order.first()]
    }

    /** 按"首页瓷砖管理"配置重排/隐藏瓷砖（设置瓷砖固定在最后，始终可见） */
    private fun applyTileConfig() {
        val row = findViewById<android.widget.LinearLayout>(R.id.tileRow)
        val settings = findViewById<View>(R.id.tileSettings)
        val order = SettingsStore.getHomeTiles(this)
        val byId = tileViews()
        // 可见的严格按配置顺序重新挂载
        order.forEach { id ->
            val v = byId[id] ?: return@forEach
            row.removeView(v)
            v.visibility = View.VISIBLE
            row.addView(v)
        }
        // 不在配置里的隐藏
        byId.forEach { (id, v) ->
            if (id !in order) {
                row.removeView(v)
                v.visibility = View.GONE
            }
        }
        row.removeView(settings)
        row.addView(settings)
    }

    private fun setupTile(tile: View, target: Class<*>?) {
        tile.setOnClickListener {
            when (tile.id) {
                R.id.tileDouyin -> launchDouyin()
                else -> if (target != null) startActivity(Intent(this, target))
            }
        }
        tile.setOnFocusChangeListener { v, hasFocus ->
            v.animate()
                .scaleX(if (hasFocus) 1.05f else 1f)
                .scaleY(if (hasFocus) 1.05f else 1f)
                .setDuration(150)
                .start()
        }
    }

    /** 视频：装了鲜时光（官方 TV 版）就拉起；没装用内置网页版 */
    private fun launchDouyin() {
        val intent = findLaunchIntent(
            SettingsStore.getXsgPackage(this), XSG_PACKAGE_CANDIDATES
        )
        if (intent != null) {
            startActivity(intent)
        } else {
            startActivity(Intent(this, DouyinActivity::class.java))
        }
    }

    private fun findLaunchIntent(userPkg: String, candidates: List<String>): Intent? {
        return (listOf(userPkg) + candidates).filter { it.isNotBlank() }
            .firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 开发期键值摸底：实机按一遍所有键，从 logcat 确认海信遥控键值映射（仅 debug 包）
        if (BuildConfig.DEBUG && event.action == KeyEvent.ACTION_DOWN) {
            Log.d(TAG, "key=${event.keyCode}")
        }
        return super.dispatchKeyEvent(event)
    }
}
