package com.example.bigping.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.bigping.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 应用内自动更新：启动时拉取 gitee 仓库里的 version.json，发现新版本弹窗提示，
 * 确认后下载 APK（带进度）并调起系统安装器（签名校验由 Android 安装器负责）。
 *
 * version.json 格式：
 * {"versionCode":3,"versionName":"1.2","notes":"更新说明","url":"https://…/app-release.apk","size":3378047}
 */
object UpdateChecker {

    private const val VERSION_URL =
        "https://gitee.com/hutuxian/bigPing/raw/master/version.json"
    private const val TIMEOUT_MS = 8_000

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val notes: String,
        val url: String,
        val size: Long,
    )

    /** 后台线程调用；无更新或网络异常都返回 null（启动检查不该打扰用户） */
    fun check(): Info? = checkDetailed().first

    /**
     * 手动检查用：返回 (更新信息, 失败原因)。
     * info 非空 = 有新版本；info 为空且 error 为空 = 已是最新；error 非空 = 检查失败。
     */
    fun checkDetailed(): Pair<Info?, String?> {
        return try {
            val text = get(VERSION_URL, 256 * 1024)
                ?: return null to "无法读取版本信息（电视可能连不上 gitee）"
            val o = JSONObject(text)
            val info = Info(
                o.getInt("versionCode"),
                o.optString("versionName"),
                o.optString("notes"),
                o.getString("url"),
                o.optLong("size"),
            )
            if (info.versionCode > BuildConfig.VERSION_CODE) info to null else null to null
        } catch (e: Exception) {
            null to "${e.javaClass.simpleName}: ${e.message ?: "未知错误"}"
        }
    }

    /** 后台线程下载 APK 到缓存目录；onProgress 回调 0..100（主线程安全由调用方保证） */
    fun download(context: Context, info: Info, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        val out = File(dir, "update-${info.versionCode}.apk")
        val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = 60_000
            instanceFollowRedirects = true
        }
        conn.inputStream.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                var read: Int
                var total = 0L
                while (input.read(buf).also { read = it } != -1) {
                    output.write(buf, 0, read)
                    total += read
                    if (info.size > 0) onProgress((total * 100 / info.size).toInt())
                }
            }
        }
        if (info.size > 0 && out.length() != info.size) {
            out.delete()
            throw java.io.IOException("下载不完整，请重试")
        }
        return out
    }

    /** 调起系统安装器（Android 8+ 需用户允许"安装未知来源"，系统会引导） */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.update.provider", apk
        )
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    private fun get(url: String, maxBytes: Int): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes().take(maxBytes).toByteArray() }
                .toString(Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }
}
