package org.streampocket
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
class RecommendationLiveDeviceTest {
    @Test fun publishedHomeFeedsReturnTitlesAndAdvance() = runBlocking {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveHomeFeeds")=="true")
        val network=Network({false})
        try {
            for (type in listOf("tv","movie")) {
                for (tag in Recommendations.tags(type)) {
                    val page=Recommendations.parse(network.text(Recommendations.url(type,tag,1)),1)
                    assertTrue("$type/$tag has no titles",page.videos.isNotEmpty())
                    assertTrue("$type/$tag has no posters",page.videos.any { it.poster!=null })
                    val ids=page.videos.map { it.id }.toSet()
                    if (page.more && tag in listOf("热门","美剧","经典")) {
                        val next=Recommendations.parse(network.text(Recommendations.url(type,tag,2)),2)
                        assertTrue("$type/$tag repeats page one",next.videos.any { it.id !in ids })
                    }
                    InstrumentationRegistry.getInstrumentation().sendStatus(0,android.os.Bundle().apply {
                        putString("home_feed","$type/$tag: ${page.videos.size} titles")
                    })
                }
            }
        } finally { network.client.dispatcher.cancelAll(); network.client.connectionPool.evictAll() }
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
