// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

/** A chart requests a different set of titles. Sorting only reorders titles already loaded. */
internal enum class SeriesChart(val tag: String, val minimum: Int = 8, val filter: Pair<String, String>? = null) {
    POPULAR("豆瓣高分"),
    NINE("9分佳作", minimum = 9),
    TRENDING("近期高分"),
    DOMESTIC("高分国产", filter = "地区" to "中国大陆"),
    MYSTERY("高分悬疑", filter = "类型" to "悬疑"),
    COMEDY("高分喜剧", filter = "类型" to "喜剧");

    fun accepts(video: Video): Boolean =
        (video.rating ?: 0.0) >= minimum && (video.ratingCount ?: 0) >= MIN_VOTES

    companion object {
        const val MIN_VOTES = 100
        val tags = entries.map { it.tag }
        fun find(type: String, tag: String) = if (type == "tv") entries.find { it.tag == tag } else null
    }
}
