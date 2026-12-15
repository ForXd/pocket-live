// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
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
    val window = windowSizeDp()
    val wide=close==null && window.width>=700.dp
    val short = window.height < 400.dp
    val bangumi = video.source == Bangumi.source
    val metadata = listOfNotNull(video.source.name.takeIf { it.isNotBlank() },
        video.ratingCount?.let { "$it 人评分" }, s.recommendMetadata?.takeIf { it.isNotBlank() }).joinToString(" · ")
    Surface(Modifier.fillMaxSize().testTag("recommendationPreview")) {
        Column(if(close==null) Modifier.safeDrawingPadding() else Modifier.fillMaxSize()) {
            if(wide) BackHeading("影片介绍","返回推荐",back)
            if(!wide) TitleCover(video,model,if(close==null) minOf(window.height*.32f,290.dp) else minOf(window.height*.26f,210.dp),back, label = "返回推荐")
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=PageGutter,vertical=if(short) 8.dp else 12.dp),
                verticalArrangement=Arrangement.spacedBy(if(short) 8.dp else 20.dp)) {
                if(wide) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(20.dp)) {
                    Box {
                        Poster(video,model,Modifier.width(180.dp).aspectRatio(.7f).posterDestination(),shape=MaterialTheme.shapes.large,contentScale=ContentScale.Crop,large=true)
                        RecommendationRating(video,Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(8.dp))
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(video.title,style=MaterialTheme.typography.headlineMedium)
                        if(video.subtitle.isNotBlank()) Text(video.subtitle,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(metadata.isNotBlank()) Text(metadata,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (metadata.isNotBlank()) {
                    Text(metadata, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("剧情简介", style = MaterialTheme.typography.titleMedium)
                    when {
                        s.recommendPreviewLoading -> LoadingStatus("正在获取简介…", Modifier.fillMaxWidth())
                        s.recommendSynopsis != null -> Text(s.recommendSynopsis, style = MaterialTheme.typography.bodyLarge)
                        bangumi -> Text("该条目暂未提供简介。", style = MaterialTheme.typography.bodyLarge)
                        else -> {
                            Text("暂未获取到简介。你可以重试，或继续搜索片源。", style = MaterialTheme.typography.bodyLarge)
                            GlassTextButton(onClick = { model.openRecommendation(video) }) { Text("重试简介") }
                        }
                    }
                }
                if (bangumi) BangumiCredit(video.id)
            }
            GlassButton(colors=ButtonDefaults.filledTonalButtonColors(containerColor=MaterialTheme.colorScheme.primary,contentColor=MaterialTheme.colorScheme.onPrimary),onClick={search(video.title)},modifier=Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=if(short) 8.dp else 16.dp).testTag("searchRecommendationSources")) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_search), null, Modifier.size(20.dp))
                Spacer(Modifier.width(ActionGap))
                Text("搜索片源")
            }
        }
    }
}

@Composable private fun BangumiCredit(id: String) {
    val links = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.tertiary,
        textDecoration = TextDecoration.Underline))
    Text(buildAnnotatedString {
        append("条目来自 ")
        withLink(LinkAnnotation.Url("https://bgm.tv/subject/$id", links)) { append("Bangumi 贡献者") }
        append(" · ")
        withLink(LinkAnnotation.Url("https://creativecommons.org/licenses/by-sa/3.0/", links)) { append("CC BY-SA 3.0") }
    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun recommendationApiSynopsis(json:String,id:String):String? {
    val subject=JsonData.parse(json).obj() ?: return null
    if(subject.scalar("id")!=id) return null
    return subject.scalar("intro").trim().take(6000).takeIf { it.isNotBlank() }
}
