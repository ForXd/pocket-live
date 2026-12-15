package org.streampocket

internal class SearchPresentation(val rows:List<Video>,query:String,showOthers:Boolean) {
    private val matches = SearchRules.Query(query).let { matcher -> rows.filter { matcher.relevance(it) > 0 } }
    val matchCount=matches.size
    private val candidates=if(showOthers) rows else matches
    private val index = VideoGroups.SearchIndex(candidates)
    val groups = index.groups()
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
        else index.groups { category in genresOf(it) }
}

/** Suggestions come from the existing chart. Never mix them into the provider results. */
internal fun suggestedSearchTitles(chart: List<Video>, matches: List<Video>, query: String): List<Video> {
    val seen = matches.mapTo(mutableSetOf(SearchRules.normalized(query))) { SearchRules.normalized(it.title) }
    return chart.asSequence().filter { film ->
        film.title.isNotBlank() && !film.poster.isNullOrBlank() && seen.add(SearchRules.normalized(film.title))
    }.take(6).toList()
}
