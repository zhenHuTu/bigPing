package com.example.bigping.live

import android.content.Context
import android.util.Log
import android.util.Xml
import com.example.bigping.settings.SettingsStore
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * EPG 节目单（XMLTV 格式）加载：在线更新 > 本地缓存。
 *
 * EPG 文件动辄几 MB 到几十 MB，用 XmlPullParser 流式解析，
 * 只保留"我们清单里的频道"且"时间窗内"的节目，控制老电视内存。
 *
 * XMLTV 片段：
 *   <programme start="20261116200000 +0800" stop="20261116210000 +0800" channel="cctv1">
 *     <title>新闻联播</title>
 *   </programme>
 */
object EpgLoader {

    private const val TAG = "EpgLoader"
    private const val FILE_NAME = "epg.xml"

    /** EPG 缓存超过 6 小时才重新下载（节目单一天变化不大） */
    private const val STALE_MS = 6 * 3600_000L

    /** 只保留时间窗内的节目：前 3 小时 ~ 后 24 小时 */
    private const val WINDOW_BEFORE_MS = 3 * 3600_000L
    private const val WINDOW_AFTER_MS = 24 * 3600_000L

    data class Program(val startMs: Long, val endMs: Long, val title: String)

    private fun externalFile(context: Context): File =
        File(context.getExternalFilesDir(null), FILE_NAME)

    /** 后台线程调用：EPG 过期就从设置里的地址拉新（支持 .gz），成功返回 true */
    fun updateFromNetwork(context: Context): Boolean {
        val url = SettingsStore.getEpgUrl(context)
        if (url.isBlank()) return false
        val file = externalFile(context)
        if (file.exists() &&
            System.currentTimeMillis() - file.lastModified() < STALE_MS
        ) {
            return true   // 缓存还新鲜
        }
        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000   // EPG 文件大，读超时放宽
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (conn.responseCode != 200) return false
            val stream = if (url.endsWith(".gz", ignoreCase = true))
                GZIPInputStream(conn.inputStream) else conn.inputStream
            // 直接落盘：整文件可能几十 MB，不进内存
            file.outputStream().use { out -> stream.copyTo(out) }
            conn.disconnect()
            Log.i(TAG, "epg updated from $url, size=${file.length()}")
            true
        }.getOrElse {
            Log.w(TAG, "epg update failed", it)
            false
        }
    }

    /**
     * 解析本地 EPG，返回 tvgId → 时间窗内节目列表（按开始时间升序）。
     * 文件不存在/解析失败返回空表。后台线程调用。
     */
    fun loadPrograms(
        context: Context,
        tvgIds: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, List<Program>> {
        val file = externalFile(context)
        if (!file.exists() || tvgIds.isEmpty()) return emptyMap()
        val minEnd = nowMs - WINDOW_BEFORE_MS
        val maxStart = nowMs + WINDOW_AFTER_MS
        val result = HashMap<String, MutableList<Program>>()

        runCatching {
            val parser = Xml.newPullParser()
            file.inputStream().buffered().use { input ->
                parser.setInput(input, null)
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "programme") {
                        val channel = parser.getAttributeValue(null, "channel")
                        val start = parseTime(parser.getAttributeValue(null, "start"))
                        val stop = parseTime(parser.getAttributeValue(null, "stop"))
                        if (channel in tvgIds && start > 0 &&
                            (stop == 0L || stop > minEnd) && start < maxStart
                        ) {
                            readProgramme(parser, channel, start, stop, result)
                        }
                    }
                    event = parser.next()
                }
            }
        }.onFailure { Log.w(TAG, "epg parse failed", it) }

        result.values.forEach { it.sortBy { p -> p.startMs } }
        return result
    }

    /** 读 <programme> 内部的 <title>，读完停在 </programme> */
    private fun readProgramme(
        parser: XmlPullParser,
        channel: String,
        start: Long,
        stop: Long,
        result: HashMap<String, MutableList<Program>>
    ) {
        var title = ""
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "programme")) {
            if (event == XmlPullParser.START_TAG && parser.name == "title" && title.isEmpty()) {
                title = parser.nextText()?.trim().orEmpty()
            }
            if (event == XmlPullParser.END_DOCUMENT) return
            event = parser.next()
        }
        if (title.isNotEmpty()) {
            result.getOrPut(channel) { mutableListOf() }
                .add(Program(start, stop, title))
        }
    }

    /** XMLTV 时间："20261116200000 +0800"，时区可省略（按本机时区） */
    private fun parseTime(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        val digits = trimmed.take(14).filter { it.isDigit() }
        if (digits.length < 14) return 0L
        return runCatching {
            val tzPart = trimmed.drop(14).trim()
            val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
            fmt.timeZone = if (tzPart.length >= 5) {
                TimeZone.getTimeZone("GMT$tzPart")
            } else {
                TimeZone.getDefault()
            }
            fmt.parse(digits)?.time ?: 0L
        }.getOrDefault(0L)
    }
}
