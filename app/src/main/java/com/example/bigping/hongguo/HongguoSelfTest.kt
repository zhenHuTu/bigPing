package com.example.bigping.hongguo

/**
 * 红果原生链路自检：依次验证 首页列表 → 剧集详情 → 签名解析播放地址 → 读视频头（含解密）。
 * 走的正是播放器用的 Hongguo.openStream 路径。后台线程执行，每步结果通过 log 回调。
 */
object HongguoSelfTest {

    fun run(log: (String) -> Unit) {
        val repo = Hongguo.repository
        val home = repo.home(1)
        val first = home.items.firstOrNull() ?: error("首页列表为空")
        log("① 首页拉到 ${home.items.size} 部，首部《${first.title}》")

        val detail = repo.detail(first.id)
        val ep = detail.episodes.firstOrNull() ?: error("《${first.title}》没有分集")
        log("② 《${detail.series.title}》共 ${detail.episodes.size} 集，解析第 1 集…")

        val video = Hongguo.openStream(ep, 720)
        try {
            val t = video.trackInfo()
            log("③ 播放流就绪：${t?.width ?: "?"}x${t?.height ?: "?"} ${t?.fourcc ?: ""}，全长 ${video.total / 1024}KB")
        } finally {
            video.close()
        }
    }
}
