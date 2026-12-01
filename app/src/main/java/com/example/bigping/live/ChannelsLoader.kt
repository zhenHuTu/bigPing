package com.example.bigping.live

import android.content.Context
import android.util.Log
import com.example.bigping.settings.SettingsStore
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Channel(
    val name: String,
    val url: String,
    val group: String = "",
    /** m3u 里的 tvg-id：EPG 节目单按它匹配频道 */
    val tvgId: String = ""
)

/**
 * 电视直播频道清单加载：在线更新 > 外部存储覆盖 > assets 内置。
 *
 * 支持两种格式（按内容自动识别）：
 * 1. m3u 播放列表（TVBox 直播源标准格式）：
 *    #EXTM3U
 *    #EXTINF:-1 group-title="央视",CCTV-1
 *    http://.../index.m3u8
 * 2. JSON 数组：[{"name":"CCTV-1","url":"http://...","group":"央视"}]
 */
object ChannelsLoader {

    private const val TAG = "ChannelsLoader"
    private const val FILE_NAME = "channels.txt"   // 内容可以是 m3u 或 json

    /** 预置直播源（全部实测可达）；名称带 IPv6 的需要电视/路由器支持 IPv6 */
    val PRESETS = listOf(
        "内置中文清单（不在线更新）" to "",
        "饭太硬 IPv6（镜像，需IPv6）" to
            "https://fastly.jsdelivr.net/gh/fanmingming/live@main/tv/m3u/ipv6.m3u",
        "直播吧 IPv6（需IPv6）" to "https://live.zbds.top/tv/iptv6.m3u",
        "直播吧 IPv4" to "https://live.zbds.top/tv/iptv4.m3u",
        "iptv-org 中国频道" to "https://iptv-org.github.io/iptv/countries/cn.m3u",
        "iptv-org 中文频道（含海外台）" to
            "https://iptv-org.github.io/iptv/languages/zho.m3u",
        // ---- 以下为新增 IPv4 可选源（2026-11 实测可达）----
        "YanG-1989 综合清单" to
            "https://fastly.jsdelivr.net/gh/YanG-1989/m3u@main/Gather.m3u",
        "YueChan IPTV" to
            "https://fastly.jsdelivr.net/gh/YueChan/Live@main/IPTV.m3u",
        "YueChan GNTV（港澳台）" to
            "https://fastly.jsdelivr.net/gh/YueChan/Live@main/GNTV.m3u",
        "epg.pw 测试频道（海量）" to "https://epg.pw/test_channels.m3u",
        "饭太硬 ITV 镜像（IPv4）" to "https://m3u.ibert.me/fmml_itv.m3u",
        "饭太硬综合 镜像" to "https://m3u.ibert.me/fmml_index.m3u",
        "沧盐6 镜像" to "https://m3u.ibert.me/cymz6_lives.m3u",
        "BurningC4 中文 IPv4" to
            "https://fastly.jsdelivr.net/gh/BurningC4/Chinese-IPTV@master/TV-IPV4.m3u",
        "iptv-org 中国镜像（官网打不开时用）" to "https://m3u.ibert.me/o_cn.m3u",
        "iptv-org 全球全量（上万台，加载慢）" to "https://m3u.ibert.me/o_all.m3u",
    )

    private fun externalFile(context: Context): File =
        File(context.getExternalFilesDir(null), FILE_NAME)

    /** 删除外部覆盖清单，恢复使用 assets 内置清单 */
    fun resetToBuiltIn(context: Context) {
        externalFile(context).delete()
    }

    fun load(context: Context): List<Channel> {
        val ext = externalFile(context)
        val text = when {
            ext.exists() -> runCatching { ext.readText() }.getOrNull()
            else -> null
        } ?: runCatching {
            context.assets.open(FILE_NAME).bufferedReader().readText()
        }.getOrNull() ?: return emptyList()

        return parse(text)
    }

    /** 后台线程调用：仅在设置页配置了更新地址时才拉取（内置清单是中文精选快照，
     *  默认不自动更新避免被英文名大列表覆盖），成功则写入外部存储覆盖本地 */
    fun updateFromNetwork(context: Context): Boolean {
        val url = SettingsStore.getLiveUpdateUrl(context)
        if (url.isBlank()) return false

        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.connect()
            if (conn.responseCode != 200) return false
            val body = conn.inputStream.bufferedReader().readText()
            conn.disconnect()

            if (parse(body).isEmpty()) return false
            // m3u 头带 x-tvg-url（EPG 地址）就自动带上，省得手配
            extractEpgUrl(body)?.let { SettingsStore.setEpgUrl(context, it) }
            externalFile(context).writeText(body)
            Log.i(TAG, "channels updated from $url")
            true
        }.getOrElse {
            Log.w(TAG, "update failed", it)
            false
        }
    }

    /** 从 m3u 头提取 EPG 地址：#EXTM3U x-tvg-url="https://.../e.xml" */
    fun extractEpgUrl(text: String): String? {
        val header = text.lineSequence()
            .firstOrNull { it.trimStart { c -> c.code == 0xFEFF }.startsWith("#EXTM3U") }
            ?: return null
        return Regex("""(?:x-tvg-url|url-tvg)="([^"]+)"""")
            .find(header)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
    }

    fun parse(text: String): List<Channel> {
        // 有些源文件带 UTF-8 BOM，不去掉会认不出 #EXTM3U 头
        val trimmed = text.trim().trimStart { it.code == 0xFEFF }
        return when {
            trimmed.startsWith("[") -> parseJson(trimmed)
            trimmed.startsWith("#EXTM3U") -> parseM3u(trimmed)
            else -> emptyList()
        }
    }

    private fun parseJson(json: String): List<Channel> {
        val result = mutableListOf<Channel>()
        runCatching {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val name = obj.optString("name")
                val url = obj.optString("url")
                if (name.isNotBlank() && url.isNotBlank()) {
                    result.add(Channel(name, url, obj.optString("group")))
                }
            }
        }.onFailure { Log.w(TAG, "json parse failed", it) }
        return result
    }

    private fun parseM3u(text: String): List<Channel> {
        val result = mutableListOf<Channel>()
        var pendingName: String? = null
        var pendingGroup = ""
        var pendingTvgId = ""
        for (line in text.lines()) {
            val l = line.trim()
            when {
                l.startsWith("#EXTINF") -> {
                    // #EXTINF:-1 tvg-id="cctv1" tvg-logo="..." group-title="央视",CCTV-1
                    pendingGroup = Regex("""group-title="([^"]*)"""")
                        .find(l)?.groupValues?.get(1) ?: ""
                    pendingTvgId = Regex("""tvg-id="([^"]*)"""")
                        .find(l)?.groupValues?.get(1) ?: ""
                    pendingName = l.substringAfterLast(",", "").trim()
                        .ifBlank { null }
                }
                l.startsWith("#") -> { /* 其他指令忽略 */ }
                l.isNotBlank() -> {
                    val name = pendingName ?: l
                    if (l.startsWith("http", ignoreCase = true)) {
                        result.add(Channel(name, l, pendingGroup, pendingTvgId))
                    }
                    pendingName = null
                    pendingGroup = ""
                    pendingTvgId = ""
                }
            }
        }
        return result
    }
}
