// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal fun recommendationSynopsis(html:String):String? {
    val full=Regex("""<span\b[^>]*class=["'][^"']*all\s+hidden[^"']*["'][^>]*>(.*?)</span>""",setOf(RegexOption.DOT_MATCHES_ALL,RegexOption.IGNORE_CASE)).find(html)?.groupValues?.get(1)
    val summary=full ?: Regex("""<span\b[^>]*property=["']v:summary["'][^>]*>(.*?)</span>""",setOf(RegexOption.DOT_MATCHES_ALL,RegexOption.IGNORE_CASE)).find(html)?.groupValues?.get(1)
    return summary?.replace(Regex("<br\\s*/?>",RegexOption.IGNORE_CASE),"\n")?.replace(Regex("<[^>]*>"),"")
        ?.replace("&nbsp;"," ")?.replace("&quot;","\"")?.replace("&#39;","'")?.replace("&lt;","<")?.replace("&gt;",">")?.replace("&amp;","&")
        ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString("\n\n")?.take(6000)?.takeIf { it.isNotBlank() }
}

internal fun recommendationMetadata(json:String):String? {
    val subject=JsonData.parse(json).obj()?.get("subject")?.obj() ?: return null
    val facts=listOf("release_year","region","duration").map { subject.scalar(it) }.filter { it.isNotBlank() }
    val genres=subject.arr("types").mapNotNull { it.takeIf { it.isJsonPrimitive }?.asString }.joinToString(" / ")
    val directors=subject.arr("directors").mapNotNull { it.takeIf { it.isJsonPrimitive }?.asString }.take(4).joinToString("、")
    val actors=subject.arr("actors").mapNotNull { it.takeIf { it.isJsonPrimitive }?.asString }.take(5).joinToString("、")
    return listOf(facts.joinToString(" · "),genres,if(directors.isNotBlank()) "导演：$directors" else "",if(actors.isNotBlank()) "主演：$actors" else "")
        .filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() }
}

@Composable internal fun RecommendationPreview(s:UiState,model:AppModel,search:(String)->Unit) {
    val video=s.recommendPreview ?: return
    val close=LocalPosterClose.current
    if(close==null) CardBackHandler(onBack=model::closeRecommendation)
    val motion=LocalCardReturn.current
    val back=close ?: { motion.commit(model::closeRecommendation) }
    val info = s.recommendMetadata.orEmpty().lines().filter { it.isNotBlank() }
    WorkPage(video, model, back, Modifier.testTag("recommendationPreview"), label = "返回推荐",
        detail = info.firstOrNull() ?: video.subtitle) {
        SourceSearch("搜索片源", Modifier.tvEntryFocus().testTag("searchRecommendationSources")) { search(video.title) }
        ContentDivider()
        Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("剧情简介", style=MaterialTheme.typography.titleLarge)
            when {
                s.recommendPreviewLoading -> LoadingStatus("正在获取简介…", Modifier.fillMaxWidth())
                s.recommendSynopsis != null -> Text(s.recommendSynopsis, style=MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.secondary)
                else -> {
                    Text("暂未获取到简介。你可以重试，或继续搜索片源。", style=MaterialTheme.typography.bodyLarge)
                    GlassTextButton(onClick={ model.openRecommendation(video) }) { Text("重试简介") }
                }
            }
            if (info.size > 1) Text(info.drop(1).joinToString("\n"),
                style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun recommendationApiSynopsis(json:String,id:String):String? {
    val subject=JsonData.parse(json).obj() ?: return null
    if(subject.scalar("id")!=id) return null
    return subject.scalar("intro").trim().take(6000).takeIf { it.isNotBlank() }
}
