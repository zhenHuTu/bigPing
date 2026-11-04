package com.example.bigping.radio

import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 蜻蜓FM 网页版公开接口（从其官网 JS 逆向而来，无需登录）：
 *  搜索专辑:  search.qingting.fm/v3/search
 *  专辑信息:  i.qingting.fm/capi/channel/{cid}          （拿版本号 v）
 *  节目单:    i.qingting.fm/capi/channel/{cid}/programs/{v}
 *  播放地址:  audio.qtfm.cn/audiostream/redirect/{cid}/{pid}（HMAC-MD5 签名）
 */
object QingtingApi {

    private const val TAG = "QingtingApi"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    // 官网 JS 里的签名密钥（web 端公开使用）
    private const val SIGN_KEY = "7l8CZ)SgZgM_bkrw"

    data class QtChannel(
        val id: String,
        val title: String,
        val podcaster: String,
        val programCount: Int,
        val playCount: String
    )

    data class QtProgram(
        val id: String,
        val title: String,
        val durationSec: Int
    )

    /** 搜索点播专辑；失败返回空列表 */
    fun search(keyword: String, pageSize: Int = 20): List<QtChannel> {
        val kw = URLEncoder.encode(keyword, "UTF-8")
        val body = get(
            "https://search.qingting.fm/v3/search?categoryid=0&k=$kw" +
                "&page=1&pagesize=$pageSize&include=channel_ondemand"
        ) ?: return emptyList()
        return runCatching {
            val docs = JSONObject(body)
                .getJSONObject("data").getJSONObject("data").getJSONArray("docs")
            (0 until docs.length()).map { i ->
                val d = docs.getJSONObject(i)
                QtChannel(
                    id = d.optString("id_str").ifBlank { d.optString("id") },
                    title = d.optString("title"),
                    podcaster = d.optString("podcaster"),
                    programCount = d.optString("program_count").toIntOrNull() ?: 0,
                    playCount = d.optString("playcount")
                )
            }.filter { it.id.isNotBlank() && it.title.isNotBlank() }
        }.getOrElse {
            Log.w(TAG, "search parse failed", it)
            emptyList()
        }
    }

    /** 专辑的节目单（最新在前） */
    fun programs(channelId: String, pageSize: Int = 30): List<QtProgram> {
        // 先拿专辑版本号（节目单接口路径参数）
        val info = get("https://i.qingting.fm/capi/channel/$channelId?user_id=")
            ?: return emptyList()
        val version = runCatching {
            JSONObject(info).getJSONObject("data").getString("v")
        }.getOrNull() ?: return emptyList()

        val body = get(
            "https://i.qingting.fm/capi/channel/$channelId/programs/$version" +
                "?curpage=1&pagesize=$pageSize&order=desc"
        ) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(body).getJSONObject("data").getJSONArray("programs")
            (0 until arr.length()).map { i ->
                val p = arr.getJSONObject(i)
                QtProgram(
                    id = p.optString("id"),
                    title = p.optString("title"),
                    durationSec = p.optInt("duration")
                )
            }.filter { it.id.isNotBlank() }
        }.getOrElse {
            Log.w(TAG, "programs parse failed", it)
            emptyList()
        }
    }

    /** 生成签名播放地址（302 跳转到真实音频，ExoPlayer 会自动跟随） */
    fun playUrl(channelId: String, programId: String): String {
        val query = "access_token=&device_id=MOBILESITE&qingting_id=&t=${System.currentTimeMillis()}"
        val path = "/audiostream/redirect/$channelId/$programId?$query"
        val mac = Mac.getInstance("HmacMD5")
        mac.init(SecretKeySpec(SIGN_KEY.toByteArray(), "HmacMD5"))
        val sign = mac.doFinal(path.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "https://audio.qtfm.cn$path&sign=$sign"
    }

    private fun get(url: String): String? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("User-Agent", UA)
        conn.inputStream.bufferedReader().use { it.readText() }
    }.onFailure { Log.w(TAG, "GET $url failed", it) }.getOrNull()
}
