// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

/** Use the newest episode of each work. A finished episode must not resurrect an earlier one. */
internal fun Saved.resumableWorks(): List<History> {
    if (!showContinueWatching || history.isEmpty()) return emptyList()
    val enabled = enabledSources(SourceKind.VOD).filterNot { it.adult }.mapTo(mutableSetOf()) { it.key }
    val seen = mutableSetOf<String>()
    return history.sortedByDescending { it.updated }.filter { record ->
        val p = record.playback
        p.video.source.kind == SourceKind.VOD && !p.video.source.adult &&
            seen.add(VideoGroups.familyKey(p.video)) && p.video.source.key in enabled &&
            p.canResume
    }
}

internal data class Spotlight(val video: Video, val history: History? = null) {
    val key = video.probeKey()
}

/** Recommendations can fill empty slots, but must never inherit playback from a similar title. */
internal fun spotlightItems(saved: Saved, videos: List<Video>): List<Spotlight> = buildList {
    for (entry in saved.resumableWorks().take(5)) add(Spotlight(entry.playback.video, entry))
    for (video in videos) {
        if (size == 5) break
        if (none { VideoGroups.playbackMatch(it.video, video) }) add(Spotlight(video))
    }
}

internal fun Playback.timeLabel(): String = if (duration > 0)
    "${HistoryGroups.elapsed(position)}  /  ${HistoryGroups.elapsed(duration)}"
else HistoryGroups.breakpointLabel(position)
