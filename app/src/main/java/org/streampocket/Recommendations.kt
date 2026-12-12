// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

data class RecommendationPage(val videos: List<Video>, val more: Boolean)
object Recommendations {
    const val PAGE_SIZE = 20
    const val MAX_PAGES = 10
    // Keep the source identity of previously opened titles across feed migrations.
    val source = Source("豆瓣推荐", "https://movie.douban.com/j/search_subjects")
    private val movieTags = listOf("热门", "最新", "经典", "豆瓣高分", "冷门佳片", "华语", "欧美", "韩国", "日本", "动画")
    private val tvTags = listOf("热门", "美剧", "英剧", "韩剧", "日剧", "国产剧", "港剧", "日本动画", "综艺", "纪录片")
    fun tags(type: String) = if(type == "tv") tvTags else movieTags
    private const val API = "https://m.douban.com/rexxar/api/v2"
    private val tvCharts = mapOf("热门" to "tv", "国产剧" to "tv_domestic", "日剧" to "tv_japanese",
        "韩剧" to "tv_korean", "纪录片" to "tv_documentary", "综艺" to "show")
    private val movieRegions = setOf("华语","欧美","韩国","日本")

    fun url(type: String, tag: String, page: Int): String {
        require(type in listOf("movie", "tv") && tag in tags(type) && page in 1..MAX_PAGES)
        val start = ((page-1)*PAGE_SIZE).toString()
        val tvChart = tvCharts[tag]
        if ((type == "tv" && tvChart != null) || (type == "movie" && tag !in listOf("经典","动画"))) {
            val (category, chart) = when {
                type == "tv" -> (if (tvChart == "show") "show" else "tv") to requireNotNull(tvChart)
                tag in movieRegions -> "热门" to tag
                else -> tag to "全部"
            }
            return "$API/subject/recent_hot/$type".toHttpUrl().newBuilder()
                .addQueryParameter("category",category).addQueryParameter("type",chart)
                .addQueryParameter("start",start).addQueryParameter("limit",PAGE_SIZE.toString()).build().toString()
        }

        // The regional charts combine countries. Use the site's filters for more specific labels.
        val filters = JsonObject()
        when (tag) {
            "美剧" -> filters.addProperty("地区","美国")
            "英剧" -> filters.addProperty("地区","英国")
            "港剧" -> filters.addProperty("地区","中国香港")
            "日本动画" -> { filters.addProperty("地区","日本"); filters.addProperty("类型","动画") }
            "动画" -> filters.addProperty("类型","动画")
        }
        val filterTags = filters.entrySet().joinToString(",") { it.value.asString }.ifEmpty { tag }
        return "$API/$type/recommend".toHttpUrl().newBuilder()
            .addQueryParameter("selected_categories",filters.toString()).addQueryParameter("tags",filterTags)
            .addQueryParameter("sort",if (tag == "经典") "T" else "U")
            .addQueryParameter("start",start).addQueryParameter("count",PAGE_SIZE.toString()).build().toString()
    }
    fun parse(text: String, page: Int): RecommendationPage {
        val root = JsonData.parse(text).obj() ?: throw UserError("推荐数据格式错误")
        val raw = (root.get("items") ?: root.get("subjects"))?.takeIf { it.isJsonArray }?.asJsonArray ?: throw UserError("推荐来源暂不可用，请稍后重试")
        val videos = raw.take(PAGE_SIZE).mapNotNull { element ->
            val item = element.obj() ?: return@mapNotNull null
            val id = item.scalar("id").take(80)
            val title = item.scalar("title").trim().take(100)
            if(id.isBlank() || title.isBlank()) return@mapNotNull null
            val rating = sourceRating(item.get("rating")?.obj()?.scalar("value") ?: item.scalar("rate"))
            val pic = item.get("pic")?.obj()
            val poster = validUrl(pic?.scalar("large").orEmpty()) ?: validUrl(pic?.scalar("normal").orEmpty())
                ?: validUrl(item.scalar("cover"))
            val subtitle = item.scalar("episodes_info").trim().take(80).ifEmpty {
                shortCaption(item.scalar("card_subtitle"))
            }
            Video(source, id, title, subtitle, poster=poster, rating=rating)
        }.distinctBy { it.id }
        if (raw.size() > 0 && videos.isEmpty()) throw UserError("推荐数据格式错误")
        val total = root.scalar("total").toIntOrNull()
        return RecommendationPage(videos, raw.size() >= PAGE_SIZE && page < MAX_PAGES && (total == null || page * PAGE_SIZE < total))
    }

    // A chart caption usually contains year / region / genres / director / cast.
    // Keep only the short, supplied facts that fit a poster card.
    private fun shortCaption(caption: String): String {
        val fields = caption.take(200).split('/', limit = 4)
        val year = fields.first().trim()
        if (year.length != 4 || year.toIntOrNull() !in 1800..2999) return ""
        val genres = fields.getOrNull(2)?.trim().orEmpty()
        return if (genres.isEmpty() || genres.length > 24) year else "$year · $genres"
    }
}
