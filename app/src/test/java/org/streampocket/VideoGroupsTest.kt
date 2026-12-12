package org.streampocket

import org.junit.Assert.*
import org.junit.Test

class VideoGroupsTest {
    private val source=Source("A","https://a.example/api")
    private fun video(title:String,year:String="")=Video(source,title,title,subtitle=year)
    @Test fun sourceIdsMergeButSeasonAndYearDoNot() {
        val one=video("风骚律师 第一季","2015")
        val same=one.copy(source=source.copy(url="https://b.example/api"),id="2",title="风骚律师 第1季")
        val two=video("风骚律师 第二季","2016")
        assertTrue(VideoGroups.sameWork(one,same))
        assertEquals(1,VideoGroups.group(listOf(one,same,two)).size)
        assertEquals(listOf(2,1),VideoGroups.seasons(listOf(one,same,two)).map { it.size })
        assertFalse(VideoGroups.sameWork(one,two))
        assertFalse(VideoGroups.sameWork(one,one.copy(subtitle="2026")))
        assertFalse(VideoGroups.sameWork(video("沙丘","1984"),video("沙丘","2021")))
    }
    @Test fun missingSeasonAndEditionRemainDistinctAndRomanNumeralsAreNotGuessed() {
        val one=video("风骚律师 第一季")
        for(other in listOf("风骚律师","风骚律师 第一季 国语","风骚律师 特别篇","风骚律师 I","风骚律师 第一季第二季")) {
            assertNotEquals(VideoGroups.familyKey(one),VideoGroups.familyKey(video(other)))
        }
        assertNotEquals(VideoGroups.workKey(one),VideoGroups.workKey(one.copy(source=source.copy(kind=SourceKind.LIVE))))
    }
    @Test fun englishChineseAndWideNumbersAndNumericSorting() {
        val values=listOf("Show Season 10","Show S02","Show 第一季","Show 第十二季","Show 第１００季")
        assertEquals(listOf(1,2,10,12,100),VideoGroups.seasons(values.map { video(it) }).map { VideoGroups.identity(it.first()).season })
        assertTrue(VideoGroups.sameWork(video("Show Season 1"),video("Show S01")))
        assertEquals("Show",VideoGroups.familyTitle(video("Show Season 1")))
    }
    @Test fun playbackCandidatesTolerateLegacyMetadataButRejectConflicts() {
        val legacy=video("Show 第一季")
        val enriched=legacy.copy(title="Show Season 1",subtitle="2015",typeName="欧美剧")
        assertTrue(VideoGroups.playbackMatch(legacy,enriched))
        assertFalse(VideoGroups.sameWork(legacy,enriched))
        assertFalse(VideoGroups.playbackMatch(enriched,enriched.copy(subtitle="2025")))
        assertFalse(VideoGroups.playbackMatch(enriched,enriched.copy(title="Show Season 2")))
    }
    @Test fun searchMergesOnlyUnambiguousMissingMetadata() {
        val known=video("后会友期","2026").copy(typeName="电影")
        val unknown=video("后会友期").copy(id="unknown")
        assertEquals(1,VideoGroups.searchGroups(listOf(unknown,known)).size)
        assertEquals(2,VideoGroups.searchSources(VideoGroups.workKey(known),listOf(unknown,known)).size)
        val remake=known.copy(id="remake",subtitle="2020")
        assertEquals(3,VideoGroups.searchGroups(listOf(unknown,known,remake)).size)
        val seasons=listOf(video("Show Season 1","2015"),video("Show 第1季").copy(id="unknown"),video("Show Season 2","2016"))
        assertEquals(1,VideoGroups.searchGroups(seasons).size)
        assertEquals(listOf(2,1),VideoGroups.searchSeasons(seasons).map { it.size })
    }
    @Test fun filteringResolvesOnlyVisibleRemakesAndRestoresAmbiguity() {
        val unknown = video("海岸").copy(id = "missing", genreText = "爱情,剧情")
        val older = unknown.copy(id = "older", subtitle = "1997", typeName = "电影", genreText = "爱情")
        val newer = older.copy(id = "newer", subtitle = "2026", genreText = "剧情")
        val results = SearchPresentation(listOf(unknown, newer, older), "海岸", false)
        assertEquals(listOf(listOf(older, unknown)), results.groupsFor(Genre.ROMANCE))
        assertEquals(listOf(listOf(newer, unknown)), results.groupsFor(Genre.DRAMA))
        assertEquals(listOf(listOf(unknown), listOf(newer), listOf(older)), results.groupsFor(Genre.ALL))
        assertTrue(results.groupsFor(Genre.MYSTERY).isEmpty())
    }
    @Test fun earliestSourceRanksAFamilyWhileSeasonsStayOrderedAndLiveChannelsSeparate() {
        val second = video("海岸 第二季", "2026")
        val first = video("海岸 第一季", "2024")
        val movie = video("海岸", "2000")
        val live = second.copy(source = source.copy(kind = SourceKind.LIVE))
        val rows = listOf(second, movie, live, first, first.copy(title = "重复来源"))
        assertEquals(listOf(listOf(first, second), listOf(movie), listOf(live)), VideoGroups.searchGroups(rows))
    }
    @Test fun historiesAcrossSeasonsShareCardButNeverShareEpisodeProgress() {
        val a=History(Playback(video("风骚律师 第1季"),Episode("第1集","https://a/1"),1000,duration=10000),1)
        val b=History(Playback(video("风骚律师 第2季"),Episode("第1集","https://a/2"),9000,duration=10000),2)
        val group=HistoryGroups.group(listOf(a,b)).single()
        assertEquals(2,group.episodes.size)
        assertEquals(listOf(9000L,1000L),group.episodes.map { it.latest.playback.position })
    }
}
