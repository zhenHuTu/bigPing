package com.example.bigping.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * SharedPreferences 统一存取：光标速度档位、台单更新地址、输入模式记忆。
 */
object SettingsStore {

    private const val PREFS = "bigping_prefs"

    private const val KEY_CURSOR_SPEED = "cursor_speed"           // 0 慢 / 1 中 / 2 快
    private const val KEY_INPUT_MODE = "input_mode"               // 0 键盘模式 / 1 光标模式
    private const val KEY_UPDATE_URL = "stations_update_url"      // 电台台单在线更新地址
    private const val KEY_LIVE_UPDATE_URL = "live_update_url"     // 电视直播频道清单更新地址
    private const val KEY_YSC_PACKAGE = "ysc_package"             // 影视仓/OK影视包名（拉起第三方App）
    private const val KEY_XSG_PACKAGE = "xsg_package"             // 鲜时光（抖音官方TV版）包名
    private const val KEY_DOUYIN_UA = "douyin_ua"                 // 0 桌面版 / 1 手机版
    private const val KEY_SHORT_SITE = "short_site"               // 网页短视频源：0 抖音 / 1 快手
    private const val KEY_REMOTE_STYLE = "remote_style"           // 0 标准(有节目+-键) / 1 简约(仅方向键)

    /** 光标速度档位参数：初速 px/tick、每 tick 加速度、上限 px/tick */
    data class CursorSpeed(val base: Float, val accel: Float, val max: Float)

    private val SPEED_LEVELS = arrayOf(
        // 点按一格走 1~2px（遥控微调到链接上），按住缓慢加速，长途移动靠加速段
        CursorSpeed(base = 0.8f, accel = 0.1f, max = 8f),    // 慢
        CursorSpeed(base = 1.2f, accel = 0.2f, max = 14f),   // 中（默认）
        CursorSpeed(base = 2f, accel = 0.35f, max = 22f),    // 快
    )

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getCursorSpeed(context: Context): CursorSpeed =
        SPEED_LEVELS[prefs(context).getInt(KEY_CURSOR_SPEED, 1).coerceIn(0, 2)]

    fun getCursorSpeedLevel(context: Context): Int =
        prefs(context).getInt(KEY_CURSOR_SPEED, 1).coerceIn(0, 2)

    fun setCursorSpeedLevel(context: Context, level: Int) {
        prefs(context).edit().putInt(KEY_CURSOR_SPEED, level.coerceIn(0, 2)).apply()
    }

    fun getInputMode(context: Context): Int =
        prefs(context).getInt(KEY_INPUT_MODE, 0)

    fun setInputMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_INPUT_MODE, mode).apply()
    }

    fun getStationsUpdateUrl(context: Context): String =
        prefs(context).getString(KEY_UPDATE_URL, "") ?: ""

    fun setStationsUpdateUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_UPDATE_URL, url.trim()).apply()
    }

    fun getLiveUpdateUrl(context: Context): String =
        prefs(context).getString(KEY_LIVE_UPDATE_URL, "") ?: ""

    fun setLiveUpdateUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_LIVE_UPDATE_URL, url.trim()).apply()
    }

    fun getYscPackage(context: Context): String =
        prefs(context).getString(KEY_YSC_PACKAGE, "") ?: ""

    fun setYscPackage(context: Context, pkg: String) {
        prefs(context).edit().putString(KEY_YSC_PACKAGE, pkg.trim()).apply()
    }

    fun getXsgPackage(context: Context): String =
        prefs(context).getString(KEY_XSG_PACKAGE, "") ?: ""

    fun setXsgPackage(context: Context, pkg: String) {
        prefs(context).edit().putString(KEY_XSG_PACKAGE, pkg.trim()).apply()
    }

    fun getDouyinUaMode(context: Context): Int =
        prefs(context).getInt(KEY_DOUYIN_UA, 0).coerceIn(0, 1)

    fun setDouyinUaMode(context: Context, mode: Int) {
        prefs(context).edit().putInt(KEY_DOUYIN_UA, mode.coerceIn(0, 1)).apply()
    }

    fun getShortSite(context: Context): Int =
        // 默认快手：抖音网页版有反爬验证，设备上基本必空白；快手实测可开
        prefs(context).getInt(KEY_SHORT_SITE, 1).coerceIn(0, 2)

    fun setShortSite(context: Context, site: Int) {
        prefs(context).edit().putInt(KEY_SHORT_SITE, site.coerceIn(0, 2)).apply()
    }

    /** 遥控器样式：0 标准（有节目+-键，菜单键两模式，节目键换集）；
     *  1 简约（仅方向键，菜单键三模式循环，换集模式 ←/→ 换集）。默认简约 */
    fun getRemoteStyle(context: Context): Int =
        prefs(context).getInt(KEY_REMOTE_STYLE, 1).coerceIn(0, 1)

    fun setRemoteStyle(context: Context, style: Int) {
        prefs(context).edit().putInt(KEY_REMOTE_STYLE, style.coerceIn(0, 1)).apply()
    }

    // ---------- 浏览器收藏夹（\n 分隔的 "名称|地址" 行） ----------

    private val DEFAULT_BOOKMARKS = listOf(
        "抖音" to "https://www.douyin.com/",
        "快手" to "https://www.kuaishou.com/new-reco",
        "红果短剧" to "https://hongguoduanju.com/",
        "百度" to "https://www.baidu.com/",
    )

    fun getBookmarks(context: Context): List<Pair<String, String>> {
        val raw = prefs(context).getString("browser_bookmarks", null)
            ?: return DEFAULT_BOOKMARKS
        return raw.split("\n").mapNotNull { line ->
            val i = line.indexOf('|')
            if (i > 0) line.substring(0, i) to line.substring(i + 1) else null
        }
    }

    fun saveBookmarks(context: Context, bookmarks: List<Pair<String, String>>) {
        prefs(context).edit()
            .putString("browser_bookmarks", joinBookmarks(bookmarks))
            .apply()
    }

    private fun joinBookmarks(list: List<Pair<String, String>>): String =
        list.joinToString("\n") { "${it.first}|${it.second}" }

    /** 一次性迁移标记（如清理旧版本遗留的覆盖文件） */
    fun getFlag(context: Context, key: String): Boolean =
        prefs(context).getBoolean("flag_$key", false)

    fun setFlag(context: Context, key: String, value: Boolean = true) {
        prefs(context).edit().putBoolean("flag_$key", value).apply()
    }

    // ---------- 收藏（key 用流地址，改名不丢） ----------

    fun getFavorites(context: Context, domain: String): Set<String> =
        prefs(context).getStringSet("fav_$domain", emptySet()) ?: emptySet()

    fun toggleFavorite(context: Context, domain: String, key: String): Boolean {
        val cur = getFavorites(context, domain).toMutableSet()
        val added = cur.add(key)
        if (!added) cur.remove(key)
        prefs(context).edit().putStringSet("fav_$domain", cur).apply()
        return added
    }

    // ---------- 上次播放（断点续播） ----------

    /** 电台：直播台存流地址，蜻蜓存 "qt:<cid>:<pid>" */
    fun setLastRadio(context: Context, mediaKey: String, title: String, positionMs: Long = 0L) {
        prefs(context).edit()
            .putString("last_radio_key", mediaKey)
            .putString("last_radio_title", title)
            .putLong("last_radio_pos", positionMs)
            .apply()
    }

    fun getLastRadio(context: Context): Triple<String, String, Long>? {
        val p = prefs(context)
        val key = p.getString("last_radio_key", null) ?: return null
        return Triple(key, p.getString("last_radio_title", "") ?: "", p.getLong("last_radio_pos", 0L))
    }

    fun setLastRadioPosition(context: Context, positionMs: Long) {
        prefs(context).edit().putLong("last_radio_pos", positionMs).apply()
    }

    /** 直播：存频道流地址（收藏重排后序号会变，地址不变） */
    fun setLastLiveChannel(context: Context, url: String) {
        prefs(context).edit().putString("last_live_channel", url).apply()
    }

    fun getLastLiveChannel(context: Context): String? =
        prefs(context).getString("last_live_channel", null)

    // ---------- 蜻蜓搜索历史（\n 分隔，最新在前，最多 8 条） ----------

    fun getSearchHistory(context: Context): List<String> =
        (prefs(context).getString("search_history", "") ?: "")
            .split("\n").filter { it.isNotBlank() }

    fun addSearchHistory(context: Context, keyword: String) {
        val cur = getSearchHistory(context).toMutableList()
        cur.remove(keyword)
        cur.add(0, keyword)
        prefs(context).edit()
            .putString("search_history", cur.take(8).joinToString("\n"))
            .apply()
    }

    // ---------- 浏览器历史（\n 分隔的 "标题|地址" 行，最新在前，最多 20 条） ----------

    fun getBrowserHistory(context: Context): List<Pair<String, String>> {
        val raw = prefs(context).getString("browser_history", "") ?: ""
        return raw.split("\n").mapNotNull { line ->
            val i = line.indexOf('|')
            if (i > 0) line.substring(0, i) to line.substring(i + 1) else null
        }
    }

    fun addBrowserHistory(context: Context, title: String, url: String) {
        if (url.isBlank() || url == "about:blank") return
        val cur = getBrowserHistory(context).toMutableList()
        cur.removeAll { it.second == url }   // 同地址去重，提到最前
        cur.add(0, (title.ifBlank { url }).replace("|", " ") to url)
        prefs(context).edit()
            .putString("browser_history", cur.take(20).joinToString("\n") { "${it.first}|${it.second}" })
            .apply()
    }

    fun clearBrowserHistory(context: Context) {
        prefs(context).edit().remove("browser_history").apply()
    }

    // ---------- 首页瓷砖（逗号分隔的 id 列表，按顺序显示；不在列表里的隐藏） ----------

    private const val DEFAULT_HOME_TILES = "douyin,hongguo,live,radio,browser"

    fun getHomeTiles(context: Context): List<String> {
        val raw = prefs(context).getString("home_tiles", DEFAULT_HOME_TILES)
            ?: DEFAULT_HOME_TILES
        val valid = raw.split(",").filter { it.isNotBlank() }.toMutableList()
        // 1.2 新增"短剧"瓷砖：老配置没有时一次性补到"视频"后面（用户之后仍可隐藏）
        if ("hongguo" !in valid && !prefs(context).getBoolean("home_tiles_hg_migrated", false)) {
            prefs(context).edit().putBoolean("home_tiles_hg_migrated", true).apply()
            val i = valid.indexOf("douyin")
            valid.add(if (i >= 0) i + 1 else 0, "hongguo")
            setHomeTiles(context, valid)
        }
        // 至少保留一块瓷砖，防止全隐藏后首页空掉
        return valid.ifEmpty { listOf("douyin") }
    }

    fun setHomeTiles(context: Context, tiles: List<String>) {
        prefs(context).edit()
            .putString("home_tiles", tiles.joinToString(","))
            // 用户一旦手动管过瓷砖，就视为已完成"短剧"瓷砖迁移（隐藏了也不再自动加回）
            .putBoolean("home_tiles_hg_migrated", true)
            .apply()
    }

    // ---------- EPG 节目单地址（XMLTV 格式，可从 m3u 头 url-tvg 自动带出） ----------

    fun getEpgUrl(context: Context): String =
        prefs(context).getString("epg_url", "") ?: ""

    fun setEpgUrl(context: Context, url: String) {
        prefs(context).edit().putString("epg_url", url.trim()).apply()
    }

    // ---------- 直播源体检：失效频道地址集合（内存外持久化，标灰用） ----------

    fun getDeadChannels(context: Context): Set<String> =
        prefs(context).getStringSet("live_dead", emptySet()) ?: emptySet()

    fun setDeadChannels(context: Context, dead: Set<String>) {
        prefs(context).edit().putStringSet("live_dead", dead).apply()
    }
}
