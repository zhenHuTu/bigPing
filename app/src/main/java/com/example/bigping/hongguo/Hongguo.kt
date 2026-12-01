package com.example.bigping.hongguo

import com.hongguotv.core.ContentRepository
import com.hongguotv.core.RemoteVideo
import java.io.IOException

/**
 * 红果原生协议入口：全局共享一个 ContentRepository
 * （内部持有匿名设备身份、形态轮换记忆和连接池，反复新建会重复注册触发风控）。
 *
 * 协议代码在 com.hongguotv.core 包（移植自 hongguoTV 项目，GPL-3.0-only；
 * 2026-11-25 同步上游 0.1.40：播放改为「路径×签名」形态矩阵轮换）。
 */
object Hongguo {

    val repository: ContentRepository by lazy { ContentRepository() }

    /** 电视可解码的编码（bytevc1 即 HEVC，主流电视硬解；bytevc2 由 core 内部排除） */
    private val TV_CODECS = listOf("h264", "h265", "avc", "hevc", "bytevc1")

    /**
     * 解析一集并准备好可播流（含解密链路）。
     * 必须在后台线程调用；返回的 RemoteVideo 交给 VideoDataSource 播放，关闭由调用方负责。
     */
    fun openStream(episodeId: String, maxQuality: Int = 1080): RemoteVideo {
        val ladder = repository.streamLadder(episodeId)
        val order = ladder.playbackOrder(maxQuality) {
            it.codec.lowercase() in TV_CODECS
        }
        if (order.isEmpty()) throw IOException("没有电视可播放的清晰度，请换一集试试")
        var lastError: Exception? = null
        for (rendition in order.take(3)) {
            val video = RemoteVideo(repository.http, rendition.toStreamInfo())
            try {
                video.prepare()
                return video
            } catch (e: Exception) {
                lastError = e
                video.close()
            }
        }
        throw IOException("播放源连接失败：${lastError?.message ?: "未知原因"}")
    }
}
