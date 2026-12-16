import com.hongguotv.core.ContentRepository
import com.hongguotv.core.RankBoard
import com.hongguotv.core.RemoteVideo

/** PC 端验证红果链路：首页 → 详情 → 签名解析 → 解密；外加搜索（444 修复验证） */
fun main() {
    val repo = ContentRepository()
    try {
        val home = repo.home(1)
        val first = home.items.firstOrNull() ?: error("home empty")
        println("1. home items=${home.items.size} first=${first.title}")

        val detail = repo.detail(first.id)
        println("2. detail episodes=${detail.episodes.size}")

        val ep = detail.episodes.first()
        val ladder = repo.streamLadder(ep)
        val rendition = ladder.playbackOrder(720) {
            it.codec.lowercase() in listOf("h264", "h265", "avc", "hevc", "bytevc1")
        }.firstOrNull() ?: error("no rendition")
        RemoteVideo(repo.http, rendition.toStreamInfo()).use { v ->
            v.prepare()
            val head = v.read(0, minOf(v.total, 65536L).toInt())
            println("3. stream ${rendition.quality}P ${rendition.codec} total=${v.total} magic=${String(head, 4, 4)}")
        }

        val kw = "母凭子贵"
        val found = repo.searchCatalog(kw, 1)
        println("4. search '$kw' items=${found.items.size} first=${found.items.firstOrNull()?.title}")

        check(RankBoard.entries.size >= 4) { "榜单数量变化: ${RankBoard.entries.size}" }
        for (board in RankBoard.entries) {
            val rank = repo.rankPage(board, 1)
            println("5. rank ${board.label} items=${rank.items.size} hasMore=${rank.hasMore} first=${rank.items.firstOrNull()?.title}")
            check(rank.items.size >= 10) { "榜单 ${board.label} 条目过少: ${rank.items.size}" }
        }

        // 二级分类：整榜快照（100 部）→ 从标签聚合题材 → 本地过滤
        val snap = repo.rankSnapshot(RankBoard.ALL)
        println("6. snapshot 综合 items=${snap.items.size}")
        check(snap.items.size >= 50) { "榜单快照条目过少: ${snap.items.size}" }
        println("   topics=${snap.topics.take(12).joinToString(",")}")
        check(snap.topics.size >= 3) { "二级题材过少: ${snap.topics.size}" }
        val t = snap.topics.first()
        val filtered = snap.filtered(t)
        println("   filtered '$t' -> ${filtered.size} 部")
        check(filtered.isNotEmpty()) { "题材 '$t' 筛选结果为空" }
        println("PROBE-OK")
    } catch (e: Exception) {
        println("PROBE-FAIL ${e.javaClass.simpleName}: ${e.message?.take(100)}")
        kotlin.system.exitProcess(1)
    } finally {
        repo.http.connectionPool.evictAll()
        repo.http.dispatcher.executorService.shutdown()
    }
}
