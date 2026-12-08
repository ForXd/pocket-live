// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

data class PlaybackAlternative(val video:Video,val line:String,val episode:Episode,val probeStatus:ProbeStatus=ProbeStatus.UNCHECKED,val resolution:String?=null)
object PlaybackAlternatives {
    const val MAX_SOURCES=12
    private val whitespace = Regex("\\s+")
    private val numberedLabel = Regex("^(?:第\\s*|ep(?:isode)?\\s*)?0*(\\d+)\\s*(?:集|话|期)?$")
    private fun number(label: String) = numberedLabel.matchEntire(label)?.groupValues?.get(1)?.toIntOrNull()
    fun from(detail:Detail,current:Playback):List<PlaybackAlternative> {
        if(!VideoGroups.playbackMatch(detail.video,current.video)) return emptyList()
        val currentLabel = current.episode.name.trim().lowercase()
        val title = currentLabel.replace(whitespace, "")
        val episodeNumber = number(currentLabel)
        return detail.lines.mapNotNull { line ->
            val match = line.episodes.firstOrNull { episode ->
                if (episode.url == current.episode.url) return@firstOrNull false
                val label = episode.name.trim().lowercase()
                label.replace(whitespace, "") == title || (episodeNumber != null && number(label) == episodeNumber)
            }
            match?.let { PlaybackAlternative(detail.video, line.name, it) }
        }.distinctBy { it.episode.url }
    }
    fun merge(old:List<PlaybackAlternative>,new:List<PlaybackAlternative>)=(old+new).distinctBy { it.episode.url }
}
