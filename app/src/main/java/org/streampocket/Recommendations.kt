// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

data class RecommendationPage(val videos: List<Video>, val more: Boolean, val page: Int)

/** Recently viewed feeds live only as long as this screen's model. No poster data is retained. */
internal class RecentCharts {
    data class Snapshot(val page: RecommendationPage, val fetchedAt: Long)
    private val feeds = LinkedHashMap<Pair<String, String>, Snapshot>(4, .75f, true)

    fun get(type: String, tag: String, now: Long): Snapshot? =
        feeds[type to tag]?.takeIf { now - it.fetchedAt in 0..FRESH_MS }

    fun put(type: String, tag: String, page: RecommendationPage, now: Long) {
        if (page.videos.isEmpty()) return
        feeds[type to tag] = Snapshot(page, now)
        if (feeds.size > 4) feeds.remove(feeds.keys.first())
    }

    fun invalidate(type: String, tag: String) { feeds.remove(type to tag) }
    fun clear() = feeds.clear()
    companion object { const val FRESH_MS = 300_000L }
}

object Recommendations {
    const val PAGE_SIZE = 20
    const val MAX_PAGES = 10
    // Keep the source identity of previously opened titles across feed migrations.
    val source = Source("豆瓣推荐", "https://movie.douban.com/j/search_subjects")
    private val movieTags = listOf("热门", "最新", "豆瓣高分", "经典", "冷门佳片", "华语", "欧美", "韩国", "日本", "动画")
    internal val tvCategories = listOf("热门", "美剧", "英剧", "韩剧", "日剧", "国产剧", "港剧", "日本动画", "综艺", "纪录片")
    private val tvTags = listOf("热门") + SeriesChart.tags + tvCategories.drop(1)
    fun tags(type: String) = if(type == "tv") tvTags else movieTags
    private const val API = "https://m.douban.com/rexxar/api/v2"
    private val tvCharts = mapOf("热门" to "tv", "国产剧" to "tv_domestic", "日剧" to "tv_japanese",
        "韩剧" to "tv_korean", "纪录片" to "tv_documentary", "综艺" to "show")
    private val movieRegions = setOf("华语","欧美","韩国","日本")

    fun url(type: String, tag: String, page: Int): String {
        require(type in listOf("movie", "tv") && tag in tags(type) && page in 1..MAX_PAGES)
        val start = ((page-1)*PAGE_SIZE).toString()
        val series = SeriesChart.find(type, tag)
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
        if (series != null) filters.addProperty("形式", "电视剧")
        series?.filter?.let { (key, value) -> filters.addProperty(key, value) }
        when (tag) {
            "美剧" -> filters.addProperty("地区","美国")
            "英剧" -> filters.addProperty("地区","英国")
            "港剧" -> filters.addProperty("地区","中国香港")
            "日本动画" -> { filters.addProperty("地区","日本"); filters.addProperty("类型","动画") }
            "动画" -> filters.addProperty("类型","动画")
        }
        val filterTags = filters.entrySet().joinToString(",") { it.value.asString }.ifEmpty { tag }
        val sort = if (tag == "经典" || (series != null && series != SeriesChart.TRENDING)) "T" else "U"
        return "$API/$type/recommend".toHttpUrl().newBuilder()
            .addQueryParameter("selected_categories",filters.toString()).addQueryParameter("tags",filterTags)
            .addQueryParameter("sort", sort)
            .apply { if (series != null) addQueryParameter("score_range", "${series.minimum},10") }
            .addQueryParameter("start",start).addQueryParameter("count",PAGE_SIZE.toString()).build().toString()
    }

    internal suspend fun load(type: String, tag: String, page: Int, fetch: suspend (Int) -> String): RecommendationPage {
        val result = parse(fetch(page), page, type, tag)
        // An entire page can fall below the rating or voter threshold.
        // Look ahead once, within the same timeout, without crawling the entire chart.
        if (result.videos.isNotEmpty() || !result.more) return result
        return parse(fetch(page + 1), page + 1, type, tag)
    }

    fun parse(text: String, page: Int, type: String = "", tag: String = ""): RecommendationPage {
        val root = JsonData.parse(text).obj() ?: throw UserError("推荐数据格式错误")
        val series = SeriesChart.find(type, tag)
        val rows = root.get("items") ?: root.get("subjects")
        val raw = rows?.takeIf { it.isJsonArray }?.asJsonArray ?: throw UserError("推荐来源暂不可用，请稍后重试")
        val videos = raw.take(PAGE_SIZE).mapNotNull { element ->
            val item = element.obj() ?: return@mapNotNull null
            doubanVideo(item, series != null)
        }.filter { series == null || series.accepts(it) }.distinctBy { it.id }
        if (raw.size() > 0 && videos.isEmpty() && series == null) throw UserError("推荐数据格式错误")
        // Filtered-out rows still occupy positions in the provider's offset.
        val total = root.scalar("total").toIntOrNull()
        val more = raw.size() >= PAGE_SIZE && page < MAX_PAGES && (total == null || page * PAGE_SIZE < total)
        val ordered = when {
            page != 1 || type != "tv" -> videos
            series != null -> spotlight(videos, 5) { true }
            tag == "热门" -> spotlight(videos, 3) { SeriesChart.POPULAR.accepts(it) }
            else -> videos
        }
        return RecommendationPage(ordered, more, page)
    }

    // Give different series a turn in the hero, without dropping any seasons from the grid.
    private fun spotlight(videos: List<Video>, count: Int, eligible: (Video) -> Boolean): List<Video> {
        val picks = videos.asSequence().filter(eligible).distinctBy { VideoGroups.identity(it).base }.take(count).toList()
        if (picks.isEmpty()) return videos
        return picks + videos.filterNot { it in picks }
    }

    private fun doubanVideo(item: JsonObject, seriesOnly: Boolean): Video? {
        val id = item.scalar("id").take(80)
        val title = item.scalar("title").trim().take(100)
        if (id.isBlank() || title.isBlank()) return null
        val caption = item.scalar("card_subtitle")
        if (seriesOnly) {
            if (item.str("type")?.let { it != "tv" } == true) return null
            val genres = caption.split('/', limit = 4).getOrNull(2).orEmpty().trim().split(' ')
            if (genres.any { it in nonDramaGenres }) return null
        }
        val scores = item.get("rating")?.obj()
        val rating = sourceRating(scores?.scalar("value") ?: item.scalar("rate"))
        val pic = item.get("pic")?.obj()
        val poster = validUrl(pic?.scalar("large").orEmpty()) ?: validUrl(pic?.scalar("normal").orEmpty())
            ?: validUrl(item.scalar("cover"))
        val subtitle = item.scalar("episodes_info").trim().take(80).ifEmpty { shortCaption(caption) }
        return Video(source, id, title, subtitle, poster = poster, rating = rating,
            ratingCount = scores?.scalar("count")?.toIntOrNull()?.takeIf { it > 0 })
    }

    private val nonDramaGenres = setOf("真人秀", "综艺", "脱口秀", "纪录片", "动画")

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
