package org.streampocket
import org.junit.Assert.*
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

class RecommendationsTest {
    @Test fun posterCaptionsPreferEpisodesThenShortChartFacts() {
        val page = Recommendations.parse("""{"items":[
            {"id":"1","title":"春潮","card_subtitle":"2026 / 中国大陆 / 剧情 悬疑 / 导演 / 演员"},
            {"id":"2","title":"山海","episodes_info":"  更新至第 6 集  ","card_subtitle":"2026 / 日本 / 剧情"},
            {"id":"3","title":"北方","card_subtitle":"2025 / 美国"},
            {"id":"4","title":"星空","card_subtitle":"未知 / 法国 / 演员"}
        ]}""", 1)
        assertEquals(listOf("2026 · 剧情 悬疑", "更新至第 6 集", "2025", ""), page.videos.map { it.subtitle })
    }

    @Test fun urlEncodesTypeTagAndOffset() {
        val url=Recommendations.url("movie","豆瓣高分",2).toHttpUrl()
        assertEquals("/rexxar/api/v2/subject/recent_hot/movie",url.encodedPath)
        assertEquals("豆瓣高分",url.queryParameter("category"))
        assertEquals("20",url.queryParameter("start"))
    }
    @Test fun tvDefaultAndFiltersUseTheirPublishedFeeds() {
        val hot=Recommendations.url("tv","热门",1).toHttpUrl()
        assertEquals("m.douban.com",hot.host)
        assertEquals("/rexxar/api/v2/subject/recent_hot/tv",hot.encodedPath)
        assertEquals("tv",hot.queryParameter("type"))
        val show=Recommendations.url("tv","综艺",1).toHttpUrl()
        assertEquals("show",show.queryParameter("category"))
        val anime=Recommendations.url("tv","日本动画",2).toHttpUrl()
        assertEquals("/rexxar/api/v2/tv/recommend",anime.encodedPath)
        val filters=JsonData.parse(anime.queryParameter("selected_categories")!!).asJsonObject
        assertEquals("日本",filters.scalar("地区"))
        assertEquals("动画",filters.scalar("类型"))
        assertEquals("20",anime.queryParameter("start"))
    }

    @Test fun readsCurrentItemsAndStopsAtReportedTotal() {
        val item="""{"id":"35235320","title":"两京十五日","pic":{"large":"https://img2.doubanio.com/poster.jpg"},"rating":{"value":8.2},"episodes_info":"26集全"}"""
        val rows=(1..20).joinToString(",") { item.replace("35235320",it.toString()) }
        val page=Recommendations.parse("""{"items":[$rows],"total":40}""",2)
        val first=page.videos.first()
        assertEquals(20,page.videos.size)
        assertEquals("两京十五日",first.title)
        assertEquals("26集全",first.subtitle)
        assertEquals("https://img2.doubanio.com/poster.jpg",first.poster)
        assertEquals(8.2,first.rating!!,0.0)
        assertFalse(page.more)
    }
    @Test fun parsesRatingsCoversWithoutInventingData() {
        val page=Recommendations.parse("""{"subjects":[{"id":"1","title":"剧集","cover":"https://img2.doubanio.com/test.jpg","rate":"8.5","episodes_info":"更新至第 6 集"},{"id":"2","title":"新剧","rate":"0","cover":"javascript:bad"},{"id":"1","title":"重复"}]}""",1)
        assertEquals(2,page.videos.size);assertEquals("更新至第 6 集",page.videos[0].subtitle);assertEquals(8.5,page.videos[0].rating!!,0.0)
        assertEquals("",page.videos[1].subtitle);assertNull(page.videos[1].poster);assertFalse(page.more)
    }
    @Test(expected=UserError::class) fun rejectsErrorResponses() { Recommendations.parse("""{"error":"denied"}""",1) }
    @Test fun separatesMovieAndTvCategories() {
        assertTrue("国产剧" in Recommendations.tags("tv"));assertFalse("最新" in Recommendations.tags("tv"))
        assertTrue(Recommendations.url("tv","国产剧",1).contains("type=tv"))
    }
    @Test fun capsPagination() {
        val items=(1..20).joinToString(",") { """{"id":"$it","title":"T$it"}""" }
        assertTrue(Recommendations.parse("""{"subjects":[$items]}""",1).more)
        assertFalse(Recommendations.parse("""{"subjects":[$items]}""",10).more)
    }
}
