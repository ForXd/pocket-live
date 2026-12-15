// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

/** A chart requests a different set of titles. Sorting only reorders titles already loaded. */
internal enum class SeriesChart(val tag: String, val minimum: Int = 8, val filter: Pair<String, String>? = null) {
    POPULAR("豆瓣高分"),
    TRENDING("近期高分"),
    NINE("9分佳作", minimum = 9),
    DOMESTIC("高分国产", filter = "地区" to "中国大陆"),
    MYSTERY("高分悬疑", filter = "类型" to "悬疑"),
    COMEDY("高分喜剧", filter = "类型" to "喜剧"),
    DRAMA("剧集榜"),
    ANIME("动画榜");

    val fromBangumi get() = this == DRAMA || this == ANIME

    fun accepts(video: Video): Boolean =
        (video.rating ?: 0.0) >= minimum && (video.ratingCount ?: 0) >= MIN_VOTES

    companion object {
        const val MIN_VOTES = 100
        val doubanTags = entries.filterNot { it.fromBangumi }.map { it.tag }
        val bangumiTags = entries.filter { it.fromBangumi }.map { it.tag }
        fun find(type: String, tag: String) = if (type == "tv") entries.find { it.tag == tag } else null
    }
}

internal object Bangumi {
    val source = Source("Bangumi 番组计划", "https://api.bgm.tv/v0/subjects")
    private val dramaPlatforms = setOf("华语剧", "欧美剧", "日剧", "电视剧")

    fun url(chart: SeriesChart, start: String): String {
        val anime = chart == SeriesChart.ANIME
        return source.url.toHttpUrl().newBuilder()
            .addQueryParameter("type", if (anime) "2" else "6")
            .apply { if (anime) addQueryParameter("cat", "1") }
            .addQueryParameter("sort", "rank")
            .addQueryParameter("limit", Recommendations.PAGE_SIZE.toString())
            .addQueryParameter("offset", start).build().toString()
    }

    fun video(item: JsonObject, chart: SeriesChart): Video? {
        if (item.bool("nsfw") != false || item.bool("locked") == true) return null
        val platform = item.str("platform") ?: return null
        val anime = chart == SeriesChart.ANIME
        // Type 6 also contains movies and live performances. Category 6001 alone
        // would omit the regional TV categories, so select them by platform here.
        if (anime) {
            if (item.scalar("type") != "2" || platform != "TV") return null
        } else if (item.scalar("type") != "6" || platform !in dramaPlatforms) return null
        val episodes = maxOf(item.scalar("eps").toIntOrNull() ?: 0, item.scalar("total_episodes").toIntOrNull() ?: 0)
        if (episodes < 2) return null
        val id = item.scalar("id").toLongOrNull()?.takeIf { it > 0 } ?: return null
        val title = item.str("name_cn") ?: item.str("name") ?: return null
        val rating = item.get("rating")?.obj() ?: return null
        val images = item.get("images")?.obj()
        val poster = listOf("medium", "common", "large").firstNotNullOfOrNull { key ->
            validUrl(images?.str(key))?.takeIf { it.startsWith("https://lain.bgm.tv/") }
        }
        val year = item.str("date")?.substringBefore('-')?.toIntOrNull()?.takeIf { it in 1800..2999 }
        val subtitle = listOfNotNull(year, if (anime) "动画" else platform, "${episodes}集").joinToString(" · ")
        return Video(source, id.toString(), title.take(100), subtitle, poster = poster,
            rating = sourceRating(rating.scalar("score")), ratingCount = rating.scalar("total").toIntOrNull(),
            synopsis = item.str("summary")?.take(6000))
    }
}
