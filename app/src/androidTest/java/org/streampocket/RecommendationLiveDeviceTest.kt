package org.streampocket
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
class RecommendationLiveDeviceTest {
    @Test fun publishedHomeFeedsReturnTitlesAndAdvance() = runBlocking {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveHomeFeeds")=="true")
        val network=Network({false})
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val covers = PosterStore(java.io.File(context.cacheDir, "live-chart-covers"))
        val chartTitles = mutableSetOf<String>()
        try {
            for (type in listOf("tv","movie")) {
                for (tag in Recommendations.tags(type)) {
                    val chart = SeriesChart.find(type, tag)
                    suspend fun load(start: Int) = Recommendations.load(type, tag, start) {
                        network.text(Recommendations.url(type, tag, it))
                    }
                    val page = load(1)
                    assertTrue("$type/$tag has no titles",page.videos.isNotEmpty())
                    assertTrue("$type/$tag has no posters",page.videos.any { it.poster!=null })
                    if (chart != null) {
                        chartTitles += page.videos.map { it.title }
                        assertTrue("$tag has a below-threshold title", page.videos.all(chart::accepts))
                        assertNotNull("$tag poster did not decode", covers.load(page.videos.first { it.poster != null }.poster, network))
                        if (chart.fromBangumi) {
                            assertTrue(page.videos.all { it.source == Bangumi.source })
                            assertTrue(page.videos.any { !it.synopsis.isNullOrBlank() })
                        }
                    }
                    val ids=page.videos.map { it.id }.toSet()
                    var count = ids.size
                    if (page.more && (chart != null || tag in listOf("热门","美剧","经典"))) {
                        val next = load(page.page + 1)
                        if (chart != null) {
                            assertTrue(next.videos.all(chart::accepts))
                            chartTitles += next.videos.map { it.title }
                        }
                        count += next.videos.count { it.id !in ids }
                        assertTrue("$type/$tag repeats page one",count > ids.size)
                    }
                    InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply {
                        putString("stream","$type/$tag: ${page.videos.size} on first page, $count distinct checked\n")
                    })
                }
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply {
                putString("stream","High-rated charts: ${chartTitles.size} distinct titles across providers\n")
            })
        } finally { covers.clear(); network.close() }
    }

    @Test fun publicMovieAndSeriesIntroAreAvailable()=runBlocking {
        val address=InstrumentationRegistry.getArguments().getString("doubanAddress")
        val dns=if(address==null) PublicNetwork.dns else object:okhttp3.Dns { override fun lookup(hostname:String):List<java.net.InetAddress> {
            return if(hostname!="m.douban.com") PublicNetwork.dns.lookup(hostname) else listOf(java.net.InetAddress.getByName(address)).also { assertTrue(it.all(PublicNetwork::publicAddress)) }
        }
        }
        val network=Network({false},dns)
        try {
            for(id in listOf("1292052","30313969")) {
                val summary=recommendationApiSynopsis(network.text("https://m.douban.com/rexxar/api/v2/movie/$id"),id)
                assertTrue("Public synopsis missing for $id",summary!=null && summary.length>40)
                InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply { putString("synopsis","$id: ${summary!!.length} characters") })
            }
        } finally { network.client.dispatcher.cancelAll();network.client.connectionPool.evictAll() }
    }
}
