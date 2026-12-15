// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

/** Resume only an exact source, title identity and still available episode URL. */
internal fun detailResume(detail:Detail,history:List<History>):History? {
    val episodes=detail.lines.flatMap { it.episodes }.associateBy { it.url }
    return history.filter { it.playback.video.source.key==detail.video.source.key &&
        it.playback.video.id==detail.video.id && it.playback.episode.url in episodes }
        .maxByOrNull { it.updated }?.let { entry ->
            val current = episodes.getValue(entry.playback.episode.url)
            val measured = entry.playback.episode.quality.takeIf { it.evidence == QualityEvidence.MEASURED }
            entry.copy(playback=entry.playback.copy(episode=current.copy(quality=measured ?: current.quality)))
        }
}

internal fun episodeAction(video: Video, episode: Episode, record: Playback?): String = when {
    video.source.kind == SourceKind.LIVE -> "打开直播"
    episode.name in listOf("正片", "电影", "播放") -> when {
        record?.watchedToEnd == true -> "重新播放"
        record?.canResume == true -> "继续播放"
        else -> "播放电影"
    }
    record?.watchedToEnd == true -> "重播${episode.name}"
    record != null && record.position > 0 -> "继续${episode.name}"
    else -> "播放${episode.name}"
}
