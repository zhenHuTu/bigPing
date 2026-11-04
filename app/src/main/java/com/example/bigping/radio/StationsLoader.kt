package com.example.bigping.radio

import android.content.Context
import android.util.Log
import com.example.bigping.settings.SettingsStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Station(val name: String, val url: String)

/**
 * 台单加载：在线更新 > 外部存储覆盖 > assets 内置。
 *
 * stations.json 格式：
 * { "updateUrl": "https://...(可选)", "stations": [{"name":"中国之声","url":"http://..."}] }
 * 也兼容纯数组格式：[{"name":"...","url":"..."}]
 */
object StationsLoader {

    private const val TAG = "StationsLoader"
    private const val FILE_NAME = "stations.json"

    private fun externalFile(context: Context): File =
        File(context.getExternalFilesDir(null), FILE_NAME)

    /** 删除外部覆盖台单，恢复使用 assets 内置台单 */
    fun resetToBuiltIn(context: Context) {
        externalFile(context).delete()
    }

    /** 同步加载当前有效台单（本地），IO 量小，主线程可用 */
    fun load(context: Context): List<Station> {
        val ext = externalFile(context)
        val json = when {
            ext.exists() -> runCatching { ext.readText() }.getOrNull()
            else -> null
        } ?: runCatching {
            context.assets.open(FILE_NAME).bufferedReader().readText()
        }.getOrNull() ?: return emptyList()

        return parse(json)
    }

    /**
     * 后台线程调用：从 SettingsStore 里的 updateUrl 拉取台单，成功则写入外部存储覆盖本地。
     * @return true 表示更新成功
     */
    fun updateFromNetwork(context: Context): Boolean {
        val url = SettingsStore.getStationsUpdateUrl(context)
        if (url.isBlank()) return false

        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.connect()
            if (conn.responseCode != 200) return false
            val body = conn.inputStream.bufferedReader().readText()
            conn.disconnect()

            // 先验证能解析再落盘
            if (parse(body).isEmpty()) return false
            externalFile(context).writeText(body)
            Log.i(TAG, "stations updated from $url")
            true
        }.getOrElse {
            Log.w(TAG, "update failed", it)
            false
        }
    }

    fun parse(json: String): List<Station> {
        val result = mutableListOf<Station>()
        runCatching {
            // 去 BOM：带 BOM 的台单文件会认不出 JSON 头
            val trimmed = json.trim().trimStart { it.code == 0xFEFF }
            val arr: JSONArray = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("stations") ?: JSONArray()
            }
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val name = obj.optString("name")
                val url = obj.optString("url")
                if (name.isNotBlank() && url.isNotBlank()) {
                    result.add(Station(name, url))
                }
            }
        }.onFailure { Log.w(TAG, "parse failed", it) }
        return result
    }
}
