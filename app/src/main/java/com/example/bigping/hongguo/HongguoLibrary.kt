package com.example.bigping.hongguo

import android.content.Context
import com.hongguotv.core.Series
import org.json.JSONArray
import org.json.JSONObject

/**
 * 红果本地书架：看过（含看到第几集）+ 收藏。
 * SharedPreferences + JSON 持久化，纯本地、无网络；看过上限 50 条、收藏上限 100 条。
 */
object HongguoLibrary {

    private const val PREF = "hongguo_library"
    private const val KEY_WATCHED = "watched"
    private const val KEY_FAVS = "favs"
    private const val MAX_WATCHED = 50
    private const val MAX_FAVS = 100

    data class Watched(
        val id: String,
        val title: String,
        val cover: String,
        val badge: String,
        val episodeIndex: Int,
        val episodeCount: Int,
        val at: Long,
    ) {
        fun toSeries() =
            Series(id, title, cover, "", "看到第 ${episodeIndex + 1}/$episodeCount 集", badge)
    }

    data class Fav(
        val id: String,
        val title: String,
        val cover: String,
        val badge: String,
        val at: Long,
    ) {
        fun toSeries() = Series(id, title, cover, "", badge)
    }

    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
    }

    private val prefs get() = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    @Synchronized
    fun watched(): List<Watched> = decodeWatched(prefs.getString(KEY_WATCHED, "[]") ?: "[]")

    @Synchronized
    fun favorites(): List<Fav> = decodeFavs(prefs.getString(KEY_FAVS, "[]") ?: "[]")

    @Synchronized
    fun isFavorite(id: String) = favorites().any { it.id == id }

    /** 播放器每成功加载一集就记录：继续看时从该集直接续播 */
    @Synchronized
    fun recordWatched(series: Series, episodeIndex: Int, episodeCount: Int) {
        if (series.id.isBlank()) return
        val entry =
            Watched(
                series.id, series.title, series.cover, series.tags,
                episodeIndex.coerceIn(0, maxOf(episodeCount - 1, 0)),
                episodeCount, System.currentTimeMillis(),
            )
        saveWatched((listOf(entry) + watched().filterNot { it.id == entry.id }).take(MAX_WATCHED))
    }

    /** 切换收藏状态；返回切换后是否已收藏 */
    @Synchronized
    fun toggleFavorite(series: Series): Boolean {
        val rows = favorites()
        return if (rows.any { it.id == series.id }) {
            saveFavs(rows.filterNot { it.id == series.id })
            false
        } else {
            val entry = Fav(series.id, series.title, series.cover, series.badge, System.currentTimeMillis())
            saveFavs((listOf(entry) + rows).take(MAX_FAVS))
            true
        }
    }

    private fun saveWatched(rows: List<Watched>) {
        val arr = JSONArray()
        rows.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id).put("title", it.title).put("cover", it.cover)
                    .put("badge", it.badge).put("epIndex", it.episodeIndex)
                    .put("epCount", it.episodeCount).put("at", it.at)
            )
        }
        prefs.edit().putString(KEY_WATCHED, arr.toString()).apply()
    }

    private fun saveFavs(rows: List<Fav>) {
        val arr = JSONArray()
        rows.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id).put("title", it.title).put("cover", it.cover)
                    .put("badge", it.badge).put("at", it.at)
            )
        }
        prefs.edit().putString(KEY_FAVS, arr.toString()).apply()
    }

    private fun decodeWatched(raw: String): List<Watched> =
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val title = o.optString("title")
                if (id.isBlank() || title.isBlank()) return@mapNotNull null
                Watched(
                    id, title, o.optString("cover"), o.optString("badge"),
                    o.optInt("epIndex"), o.optInt("epCount"), o.optLong("at"),
                )
            }
        }.getOrDefault(emptyList())

    private fun decodeFavs(raw: String): List<Fav> =
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val title = o.optString("title")
                if (id.isBlank() || title.isBlank()) return@mapNotNull null
                Fav(id, title, o.optString("cover"), o.optString("badge"), o.optLong("at"))
            }
        }.getOrDefault(emptyList())
}
