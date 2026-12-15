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

    private fun page(tag: String, vararg rows: String, number: Int = 1) =
        Recommendations.parse("""{"items":[${rows.joinToString(",")}]}""", number, "tv", tag)

    @Test fun allHomeChartsUseDoubanAndStartWithTheProminentChoices() {
        val series = Recommendations.tags("tv")
        assertEquals(listOf("热门", "豆瓣高分", "9分佳作"), series.take(3))
        assertEquals(16, series.size)
        assertEquals((Recommendations.tvCategories + SeriesChart.tags).toSet(), series.toSet())
        assertEquals(listOf("热门", "最新", "豆瓣高分"), Recommendations.tags("movie").take(3))
        assertEquals(10, Recommendations.tags("movie").size)
        for (type in listOf("tv", "movie")) {
            val tags = Recommendations.tags(type)
            assertEquals(tags.distinct(), tags)
            for (tag in tags) {
                val url = Recommendations.url(type, tag, 1).toHttpUrl()
                assertTrue(url.isHttps)
                assertEquals("m.douban.com", url.host)
            }
        }
    }

    @Test fun highRatedSeriesUseScoreFiltersAndTheUnfilteredOffset() {
        for (chart in SeriesChart.entries) {
            val url = Recommendations.url("tv", chart.tag, 3).toHttpUrl()
            assertTrue(url.isHttps)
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
        val movie = Recommendations.url("movie", "豆瓣高分", 1).toHttpUrl()
        assertEquals("/rexxar/api/v2/subject/recent_hot/movie", movie.encodedPath)
        assertNull(movie.queryParameter("score_range"))
        assertFalse("9分佳作" in Recommendations.tags("movie"))
        assertThrows(IllegalArgumentException::class.java) { Recommendations.url("tv", "豆瓣高分", 11) }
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

    @Test fun recentChartsKeepDistinctMediaAndPaginationAndExpireWithoutExtendingOnRead() {
        val recent = RecentCharts()
        val first = page("热门", douban(1, "9.1")).copy(more = true, page = 3)
        val other = page("热门", douban(2, "8.2"))
        recent.put("tv", "热门", first, 7)
        recent.put("movie", "热门", other, 10)
        assertEquals(first, recent.get("tv", "热门", 50)?.page)
        assertEquals(other, recent.get("movie", "热门", 50)?.page)
        assertNull(recent.get("tv", "热门", 6))
        assertEquals(first, recent.get("tv", "热门", 300_007)?.page)
        assertNull(recent.get("tv", "热门", 300_008))
        recent.invalidate("movie", "热门")
        assertNull(recent.get("movie", "热门", 55))
    }

    @Test fun recentChartsEvictTheLeastRecentlyUsedFeedAndSkipEmptyResults() {
        val recent = RecentCharts()
        val result = page("热门", douban(1, "9.1"))
        val tags = Recommendations.tags("tv")
        for (tag in tags.take(4)) recent.put("tv", tag, result, 1)
        assertNotNull(recent.get("tv", tags.first(), 2))
        recent.put("tv", tags[4], result, 3)
        recent.put("tv", tags[5], page("热门"), 4)
        assertNull(recent.get("tv", tags[1], 5))
        assertNull(recent.get("tv", tags[5], 5))
        assertEquals(4, tags.count { recent.get("tv", it, 5) != null })
        recent.clear()
        assertTrue(tags.none { recent.get("tv", it, 6) != null })
    }

    @Test fun filteredPagingUsesRawRowsAndSkipsOneEmptyPageWithinTheExistingLimit() = runBlocking {
        val low = List(20) { douban(it + 1, "7.7") }
        val first = page("豆瓣高分", *(low.drop(1) + douban(30, "8.9")).toTypedArray())
        assertTrue(first.more)
        assertEquals("30", first.videos.single().id)
        val calls = mutableListOf<Int>()
        val next = Recommendations.load("tv", "豆瓣高分", 2) { n ->
            calls += n
            val rows = if (n == 2) low.joinToString(",") else douban(44, "8.5")
            """{"items":[$rows],"total":41}"""
        }
        assertEquals(listOf(2,3), calls)
        assertEquals(3, next.page)
        assertFalse(next.more)
        assertEquals("44", next.videos.single().id)
        calls.clear()
        val last = Recommendations.load("tv", "豆瓣高分", 10) { n ->
            calls += n
            """{"items":[${low.joinToString(",")}]}"""
        }
        assertEquals(listOf(10), calls)
        assertFalse(last.more)
        assertTrue(last.videos.isEmpty())
    }
}
