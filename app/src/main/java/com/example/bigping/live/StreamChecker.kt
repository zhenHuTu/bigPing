package com.example.bigping.live

import android.content.Context
import android.util.Log
import com.example.bigping.settings.SettingsStore
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 直播源体检：并发拉取每个频道流地址，读不到内容判失效，
 * 结果落盘（设置页和直播列表用来把失效频道标灰）。
 */
object StreamChecker {

    private const val TAG = "StreamChecker"

    /** 体检频道数上限：超大清单（上万台）只查前 N 台，否则老电视要跑很久 */
    private const val MAX_CHECK = 300
    private const val THREADS = 8
    private const val TIMEOUT_MS = 5000
    private const val OVERALL_TIMEOUT_S = 90L

    data class Result(val total: Int, val dead: Set<String>)

    /** 后台线程调用：并发 GET 流地址，能读到数据判活。结果写入 SettingsStore */
    fun check(context: Context): Result {
        val channels = ChannelsLoader.load(context).take(MAX_CHECK)
        Log.i(TAG, "checking ${channels.size} channels")
        val dead = ConcurrentHashMap.newKeySet<String>()
        val pool = Executors.newFixedThreadPool(THREADS)
        val latch = CountDownLatch(channels.size)
        channels.forEach { ch ->
            pool.execute {
                try {
                    if (!isAlive(ch.url)) dead.add(ch.url)
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await(OVERALL_TIMEOUT_S, TimeUnit.SECONDS)
        pool.shutdownNow()
        Log.i(TAG, "check done: ${dead.size}/${channels.size} dead")
        SettingsStore.setDeadChannels(context, dead)
        return Result(channels.size, dead)
    }

    /** GET 流地址并读开头一点数据：2xx 且有内容判活（m3u8/flv/ts 都适用） */
    private fun isAlive(url: String): Boolean = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        // 只读开头一点数据就关流：2xx 且有内容判活。
        // 不加 Range 头——部分直播服务器不认会回 416，造成误报失效
        conn.inputStream.use { it.read(ByteArray(256)) > 0 }
    }.getOrDefault(false)
}
