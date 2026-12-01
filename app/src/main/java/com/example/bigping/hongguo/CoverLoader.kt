package com.example.bigping.hongguo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * 封面图加载器：内存 LruCache + 磁盘缓存，4 线程并发。
 * 不用 Glide 等三方库（保持依赖最小），列表滚动时同一张图只拉一次。
 */
object CoverLoader {

    // 按字节数计量（默认按条目数会等于不限制，列表长刷会撑爆内存）
    private val mem = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtLeast(8 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(4)
    private var diskDir: File? = null

    fun init(context: Context) {
        diskDir = File(context.cacheDir, "hongguo_covers")
    }

    fun bind(view: ImageView, url: String) {
        if (url.isBlank()) {
            view.setImageDrawable(null)
            return
        }
        view.tag = url
        mem.get(url)?.let {
            view.setImageBitmap(it)
            return
        }
        view.setImageDrawable(null)
        pool.execute {
            val bmp = mem.get(url) ?: load(url) ?: return@execute
            mem.put(url, bmp)
            view.post {
                // 列表复用：只有 tag 还对得上才贴图
                if (view.tag == url) view.setImageBitmap(bmp)
            }
        }
    }

    private fun load(url: String): Bitmap? {
        val key = md5(url)
        val disk = diskDir?.let { File(it, key) }
        try {
            if (disk != null && disk.isFile && disk.length() > 0) {
                return BitmapFactory.decodeFile(disk.absolutePath)
            }
            val req = Request.Builder().url(url).header("Referer", "https://hongguoduanju.com/").build()
            val bytes = Hongguo.repository.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.bytes() ?: return null
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            if (disk != null) {
                disk.parentFile?.mkdirs()
                runCatching { disk.writeBytes(bytes) }
            }
            return bmp
        } catch (_: Exception) {
            return null
        }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
