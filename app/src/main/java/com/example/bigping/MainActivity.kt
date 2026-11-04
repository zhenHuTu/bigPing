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
        setupTile(findViewById(R.id.tileLive), LiveTvActivity::class.java)
        setupTile(findViewById(R.id.tileRadio), RadioActivity::class.java)
        setupTile(findViewById(R.id.tileSettings), SettingsActivity::class.java)
        setupTile(findViewById(R.id.tileYsc), BrowserActivity::class.java)

        // 一进首页就有焦点，遥控器直接可操作
        findViewById<View>(R.id.tileDouyin).requestFocus()
    }

    override fun onResume() {
        super.onResume()
        // 瓷砖副标题动态显示鲜时光安装状态
        tileDouyinSub.text = if (findLaunchIntent(
                SettingsStore.getXsgPackage(this), XSG_PACKAGE_CANDIDATES
            ) != null
        ) "官方TV版" else "网页版"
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
