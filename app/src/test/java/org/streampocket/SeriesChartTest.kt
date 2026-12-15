// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class SeriesChartTest {
    private fun douban(id: Int, score: String, votes: Int = 321, name: String = "剧集$id",
        genres: String = "剧情 悬疑", type: String = "tv") =
        """{"id":"$id","title":"$name","type":"$type","card_subtitle":"2023 / 中国大陆 / $genres / 导演",
        "rating":{"value":$score,"count":$votes}}"""

    private fun bangumi(id: Int, score: String = "8.5", votes: Int = 100, title: String = "中文名$id",
        platform: String = "华语剧", type: Int = 6, eps: Int = 12, nsfw: Boolean = false) =
        """{"id":$id,"type":$type,"name_cn":"$title","name":"原名$id","platform":"$platform","date":"2022-03-01",
        "nsfw":$nsfw,"eps":$eps,"summary":" 剧情简介$id ","rating":{"score":$score,"total":$votes},
        "images":{"common":"https://lain.bgm.tv/r/400/$id.jpg","large":"https://lain.bgm.tv/$id.jpg"}}"""

    private fun page(tag: String, vararg rows: String, number: Int = 1): RecommendationPage {
        val key = if (tag in SeriesChart.bangumiTags) "data" else "items"
        return Recommendations.parse("""{"$key":[${rows.joinToString(",")}]}""", number, "tv", tag)
    }

    @Test fun eachTagRoutesToItsOwnProviderWithTheUnfilteredOffset() {
        assertEquals(Recommendations.tags("tv").size, Recommendations.tags("tv").distinct().size)
        for (chart in SeriesChart.entries) {
            val url = Recommendations.url("tv", chart.tag, 3).toHttpUrl()
            assertTrue(url.isHttps)
            if (chart.fromBangumi) {
                assertEquals("api.bgm.tv", url.host)
                assertEquals("/v0/subjects", url.encodedPath)
                assertEquals("40", url.queryParameter("offset"))
                assertEquals("20", url.queryParameter("limit"))
                assertEquals("rank", url.queryParameter("sort"))
                assertEquals(if (chart == SeriesChart.ANIME) "2" else "6", url.queryParameter("type"))
                assertEquals(if (chart == SeriesChart.ANIME) "1" else null, url.queryParameter("cat"))
            } else {
                assertEquals("m.douban.com", url.host)
                assertEquals("/rexxar/api/v2/tv/recommend", url.encodedPath)
                assertEquals("40", url.queryParameter("start"))
                assertEquals("20", url.queryParameter("count"))
                assertEquals(if (chart == SeriesChart.NINE) "9,10" else "8,10", url.queryParameter("score_range"))
                assertEquals(if (chart == SeriesChart.TRENDING) "U" else "T", url.queryParameter("sort"))
                val filter = JsonData.parse(url.queryParameter("selected_categories")!!).asJsonObject
                val expected = when (chart) {
                    SeriesChart.DOMESTIC -> "地区" to "中国大陆"
                    SeriesChart.MYSTERY -> "类型" to "悬疑"
                    SeriesChart.COMEDY -> "类型" to "喜剧"
                    else -> null
                }
                assertEquals("电视剧", filter.scalar("形式"))
                if (expected != null) assertEquals(expected.second, filter.scalar(expected.first))
                assertEquals(listOfNotNull("电视剧", expected?.second).joinToString(","), url.queryParameter("tags"))
            }
        }
        val movie = Recommendations.url("movie", "豆瓣高分", 1).toHttpUrl()
        assertEquals("/rexxar/api/v2/subject/recent_hot/movie", movie.encodedPath)
        assertNull(movie.queryParameter("score_range"))
        assertFalse("剧集榜" in Recommendations.tags("movie"))
        assertThrows(IllegalArgumentException::class.java) { Recommendations.url("tv", "剧集榜", 11) }
    }

    @Test fun popularPromotesThreeWellRatedSeriesWithoutLosingOtherSeasonsOrUnratedShows() {
        val rows = arrayOf(douban(1,"0"), douban(2,"9.9",99), douban(3,"8.1",100,"旧城 第一季"),
            douban(4,"9.0",name="旧城 第二季"), douban(5,"8.0"), douban(6,"7.9"), douban(7,"9.5"), douban(8,"9.6"))
        val hot = page("热门", *rows).videos
        assertEquals(listOf("3","5","7","1","2","4","6","8"), hot.map { it.id })
        assertNull(hot[3].rating)
        assertEquals((1..8).map { it.toString() }, page("热门", *rows, number = 2).videos.map { it.id })
        assertEquals((1..8).map { it.toString() }, page("美剧", *rows).videos.map { it.id })
    }

    @Test fun highScoresAreCheckedEvenWhenTheProviderIgnoresTheFilter() {
        val rows = arrayOf(douban(1,"7.99"), douban(2,"8.0",100), douban(3,"8.9"), douban(4,"9.0"),
            douban(5,"10",99), douban(6,"10.01"), douban(7,"null"), douban(8,"9.1",genres="音乐 真人秀"),
            douban(9,"9.2",type="movie"), douban(10,"9.9",genres="动画"), douban(11,"9.3",genres="纪录片"),
            douban(4,"9.0"), """{"id":12,"title":"无评分人数","rate":"9.9"}""")
        assertEquals(listOf("2","3","4"), page("豆瓣高分", *rows).videos.map { it.id })
        assertEquals("4", page("9分佳作", *rows).videos.single().id)
        val film = Recommendations.parse("""{"items":[${douban(13,"7.5",type="movie")}]}""",1,"movie","豆瓣高分")
        assertEquals("13", film.videos.single().id)
    }

    @Test fun rankingShowsFiveDifferentSeriesBeforeRepeatingSeasonsAndKeepsTheRestInOrder() {
        val rows = arrayOf(douban(1,"9.5",name="旧城 第三季"), douban(2,"9.4",name="旧城 第二季"),
            douban(3,"9.2"), douban(4,"9.3",name="旧城 第一季"), douban(5,"9.1"), douban(6,"9.0"),
            douban(7,"9.0"), douban(8,"9.0"))
        assertEquals(listOf("1","3","5","6","7","2","4","8"), page("9分佳作", *rows).videos.map { it.id })
        assertEquals((1..8).map { it.toString() }, page("9分佳作", *rows, number = 2).videos.map { it.id })
    }

    @Test fun bangumiKeepsOnlyRatedMultiEpisodeSeriesAndSuppliesItsOwnSynopsis() {
        val result = page("剧集榜", bangumi(1), bangumi(1), bangumi(2, title = "", platform = "日剧"),
            bangumi(3, platform = "电影"), bangumi(4, platform = "演出"), bangumi(5, type = 2, platform = "TV"),
            bangumi(6, eps = 1), bangumi(7, nsfw = true), bangumi(8, score = "7.9"), bangumi(9, votes = 99),
            bangumi(-1), bangumi(10, platform = "电视剧", eps = 0).replace("\"eps\":0","\"total_episodes\":3"),
            bangumi(11, platform = "欧美剧").replace("lain.bgm.tv", "lain.bgm.tv.example"),
            bangumi(12).replace("\"nsfw\":false", "\"locked\":true,\"nsfw\":false"))
        assertEquals(listOf("中文名1","原名2","中文名10","中文名11"), result.videos.map { it.title })
        val first = result.videos.first()
        assertEquals(Bangumi.source, first.source)
        assertEquals("2022 · 华语剧 · 12集", first.subtitle)
        assertEquals("剧情简介1", first.synopsis)
        assertEquals(100, first.ratingCount)
        assertEquals("https://lain.bgm.tv/r/400/1.jpg", first.poster)
        assertNull(result.videos.last().poster)
        assertFalse(result.more)
    }

    @Test fun animationChartRejectsFilmsAndDoesNotConfuseTheSubjectTypes() {
        val result = page("动画榜", bangumi(1, type=2, platform="TV"), bangumi(2, type=2, platform="剧场版"),
            bangumi(3, type=6, platform="TV"), bangumi(4, type=2, platform="TV", eps=1))
        assertEquals("1", result.videos.single().id)
        assertThrows(UserError::class.java) { Recommendations.parse("""{"items":[]}""",1,"tv","动画榜") }
        assertThrows(UserError::class.java) { Recommendations.parse("""{"data":[]}""",1,"tv","豆瓣高分") }
    }

    @Test fun filteredPagingUsesRawRowsAndSkipsOneEmptyPageWithinTheExistingLimit() = runBlocking {
        val low = List(20) { bangumi(it + 1, score = "7.7") }
        val first = page("剧集榜", *(low.drop(1) + bangumi(30)).toTypedArray())
        assertTrue(first.more)
        assertEquals("30", first.videos.single().id)
        val calls = mutableListOf<Int>()
        val next = Recommendations.load("tv", "剧集榜", 2) { n ->
            calls += n
            val rows = if (n == 2) low.joinToString(",") else bangumi(44)
            """{"data":[$rows],"total":41}"""
        }
        assertEquals(listOf(2,3), calls)
        assertEquals(3, next.page)
        assertFalse(next.more)
        assertEquals("44", next.videos.single().id)
        calls.clear()
        val last = Recommendations.load("tv", "剧集榜", 10) { n ->
            calls += n
            """{"data":[${low.joinToString(",")}]}"""
        }
        assertEquals(listOf(10), calls)
        assertFalse(last.more)
        assertTrue(last.videos.isEmpty())
    }
}
