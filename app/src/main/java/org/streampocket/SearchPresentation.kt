package org.streampocket

internal class SearchPresentation(val rows:List<Video>,query:String,showOthers:Boolean) {
    private val matches=rows.filter { SearchRules.relevance(it,query)>0 }
    val matchCount=matches.size
    private val candidates=if(showOthers) rows else matches
    val groups=VideoGroups.searchGroups(candidates)
    private val genresByMetadata = buildMap<Pair<String, String>, Set<Genre>> {
        for (video in candidates) getOrPut(video.genreText to video.typeName) { Genres.of(video) }
    }
    private fun genresOf(video: Video) = genresByMetadata.getValue(video.genreText to video.typeName)

    val counts = buildMap<Genre, Int> {
        for (group in groups) {
            for (genre in group.flatMapTo(mutableSetOf(), ::genresOf)) {
                put(genre, (get(genre) ?: 0) + 1)
            }
        }
    }
    fun groupsFor(category:Genre)=if(category==Genre.ALL) groups
        else VideoGroups.searchGroups(candidates.filter { category in genresOf(it) })
}
