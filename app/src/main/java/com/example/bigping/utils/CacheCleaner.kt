package com.example.bigping.utils

import android.content.Context
import android.webkit.WebView
import java.io.File

/**
 * 缓存统计与清理。
 * 注意：绝不清理 CookieManager 和 WebStorage —— 抖音扫码登录态同时存在
 * cookie 和 localStorage 里，清了任何一个都可能要重新扫码。
 */
object CacheCleaner {

    /** 统计应用缓存占用（cacheDir + code_cache + 外部 cacheDir），单位字节 */
    fun getCacheSizeBytes(context: Context): Long {
        var total = 0L
        total += dirSize(context.cacheDir)
        context.codeCacheDir?.let { total += dirSize(it) }
        context.externalCacheDir?.let { total += dirSize(it) }
        return total
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes.toDouble() / (1L shl 30))
        bytes >= 1L shl 20 -> "%.1f MB".format(bytes.toDouble() / (1L shl 20))
        bytes >= 1L shl 10 -> "%.1f KB".format(bytes.toDouble() / (1L shl 10))
        else -> "$bytes B"
    }

    /**
     * 手动清理：删除缓存目录内容 + WebView 缓存。
     * 返回释放的字节数。不动 Cookie，也不动 WebStorage（localStorage 里有登录相关状态，
     * 清了要重新扫码）——真正占空间的是视频/图片缓存文件，清这些已足够。
     */
    fun clearAll(context: Context, webView: WebView? = null): Long {
        val freed = getCacheSizeBytes(context)

        webView?.clearCache(true)

        deleteChildren(context.cacheDir)
        context.codeCacheDir?.let { deleteChildren(it) }
        context.externalCacheDir?.let { deleteChildren(it) }

        Runtime.getRuntime().gc()
        return freed
    }

    /**
     * 退出抖音时的自动清理：只清 WebView 缓存。
     * 不清 WebStorage（localStorage）——抖音网页部分登录/设置状态存在里面，
     * 每次退出都清有掉登录风险。DOM 存储只在用户手动清理时删除。
     */
    fun clearWebViewSession(webView: WebView) {
        webView.clearCache(true)
        Runtime.getRuntime().gc()
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var size = 0L
        dir.listFiles()?.forEach { f ->
            size += if (f.isDirectory) dirSize(f) else f.length()
        }
        return size
    }

    private fun deleteChildren(dir: File?) {
        dir?.listFiles()?.forEach { it.deleteRecursively() }
    }
}
