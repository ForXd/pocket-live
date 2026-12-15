// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

data class UiState(val recommendPreview:Video?=null,val recommendSynopsis:String?=null,val recommendMetadata:String?=null,val recommendPreviewLoading:Boolean=false, val liveSourceKey:String?=null,val liveChannels:List<Video> = emptyList(),val liveLoading:Boolean=false,val liveError:String?=null, val loading: Boolean = true, val loadFailed: Boolean = false, val saved: Saved = Saved(), val results: List<Video> = emptyList(),
    val directPlayback:Boolean=false,
    val probeWork:String?=null,val lineTrials:Map<String,Map<String,ProbeResult>> = emptyMap(),val probeEpisodes:Map<String,Episode> = emptyMap(),val probeLines:Map<String,String> = emptyMap(),
    val sourceAvailability:Map<String,Boolean> = emptyMap(), val probes:Map<String,ProbeStatus> = emptyMap(), val probeRunning:Boolean=false, val probeResolutions:Map<String,String> = emptyMap(),
    val freshSearchTrials: Set<String> = emptySet(),
    val searchQuery: String = "", val searchOrder: SearchOrder = SearchOrder.RELEVANCE,
    val searching: Boolean = false, val completed: Int = 0, val total: Int = 0, val failures: Int = 0, val nonPublicDnsFailures:Int=0,
    val relatedVideos:List<Video> = emptyList(), val relatedLoading:Boolean=false, val relatedError:String?=null,
    val detail: Detail? = null, val detailLoadingVideo: Video? = null, val detailError:String? = null, val playback: Playback? = null,
    val catalogSource: Source? = null, val categories: List<Category> = emptyList(), val catalogVideos: List<Video> = emptyList(),
    val catalogSourceKeys: Set<String> = emptySet(), val catalogCompleted:Int=0, val catalogTotal:Int=0, val catalogGenres: Set<Genre> = emptySet(), val catalogScanned: Int = 0, val catalogCategory: String? = null, val catalogQuery: String = "", val catalogMore: Boolean = false, val catalogLoading: Boolean = false, val catalogError: String? = null,
    val recommendations: List<Video> = emptyList(), val recommendType: String = "tv", val recommendTag: String = "热门",
    val recommendAppending:Boolean=false, val recommendPage: Int = 0, val recommendLoading: Boolean = false, val recommendMore: Boolean = false, val recommendError: String? = null,
    val appRelease:AppRelease? = null, val updateChecking:Boolean = false, val updateChecked:Boolean = false, val updateError:String? = null,
    val posterRefresh:Long = 0, val alternativeSession: String? = null, val alternatives: List<PlaybackAlternative> = emptyList(),
    val alternativesLoading: Boolean = false, val alternativesError: String? = null, val smoothPlayback: Boolean = false,
    val importError:String? = null, val addedSubscriptionId:String? = null, val importing: Set<String> = emptySet(), val storageUsage: StorageUsage? = null, val message: String? = null) {
    val detailLoading: Boolean get() = detailLoadingVideo != null
    fun readySourceCount(sources: List<Video>) = sources.count { probes[it.probeKey()] == ProbeStatus.READY }
}
class AppModel @JvmOverloads constructor(application: Application, dns: okhttp3.Dns = PublicNetwork.dns,
    private val recommendationUrl: (String,String,Int)->String = Recommendations::url,
    private val updateDocument:(suspend (Network)->String)? = null,
    private val synopsisUrl:(String)->String={ "https://movie.douban.com/subject/$it/" }) : AndroidViewModel(application) {
    private val responseCache = ResponseCache(java.io.File(application.cacheDir,"responses-v1"))
    val posters = PosterStore(java.io.File(application.cacheDir,"posters-v1"))
    private val store = Storage(application, purgeCache={ responseCache.clear(); posters.clear() })
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    internal val posterRefresh = state.map { it.posterRefresh }
        .stateIn(viewModelScope, SharingStarted.Eagerly, state.value.posterRefresh)
    private val lock = Mutex()
    val network = Network({ _state.value.saved.allowHttp }, dns=dns, cache = responseCache)
    private val searchRepository = SearchRepository(network)
    private val sourceHealth=SourceHealth(java.io.File(application.cacheDir,"source-health-v1"),viewModelScope)
    private val updateNetwork=UpdateNetwork()
    val updater=ApkUpdater(application,updateNetwork.client,viewModelScope)
    private var updateJob:Job?=null
    private var updateAttemptAt:Long?=null
    fun checkUpdates(force:Boolean=false) {
        val now=android.os.SystemClock.elapsedRealtime()
        if(updateJob?.isActive==true || (!force && updateAttemptAt?.let { now-it<86_400_000 }==true)) return
        updateAttemptAt=now
        _state.update { it.copy(updateChecking=true,updateError=null) }
        updateJob=viewModelScope.launch {
            try {
                val release=withTimeout(45_000) { withContext(Dispatchers.Default) { AppUpdates.parse(updateDocument?.invoke(network) ?: updateNetwork.latest(),BuildConfig.VERSION_NAME) } }
                _state.update { it.copy(appRelease=release,updateChecking=false,updateChecked=true) }
            } catch(e:TimeoutCancellationException) { _state.update { it.copy(updateChecking=false,updateError="请求超时，请稍后重试") } }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { _state.update { it.copy(updateChecking=false,updateError=UpdateNetwork.error(e)) } }
        }
    }
    private var storageRefreshJob: Job?=null
    private var cacheClearJob: Job?=null
    private var memoryTrimJob: Job?=null
    private val historyOwners=LinkedHashMap<String,String>()
    private val measuredSessions=MeasuredQualityBuffer()
    private var qualityFlushJob:Job?=null
    private var qualityCatalogJob:Job?=null
    private fun own(p: Playback) {
        refreshMeasuredCatalog(state.value.playback)
        qualityFlushJob?.cancel()
        historyOwners.remove(p.key);historyOwners[p.key]=p.sessionId
        while(historyOwners.size>100) historyOwners.remove(historyOwners.keys.first())
    }
    private var alternativesJob: Job? = null
    private var alternativesOwner=0L
    private val alternativeTrialLane = Mutex()
    private var recommendJob: Job? = null
    private var recommendSuccessAt=0L
    private val recentCharts = RecentCharts()
    private val lastChartTags = mutableMapOf<String, String>()
    fun discoveryForeground() {
        val s=state.value
        if(!s.recommendLoading && (s.recommendations.isEmpty() || s.recommendError!=null || android.os.SystemClock.elapsedRealtime()-recommendSuccessAt>RecentCharts.FRESH_MS)) recommend()
    }
    private var recommendOwner = 0L
    private var catalogJob: Job? = null
    private var catalogOwner=0L
    private val catalogCursors=mutableMapOf<String,CatalogCursor?>()
    private val catalogClasses=mutableMapOf<String,List<Category>>()
    private val catalogBrowser=CatalogBrowser { network.text(it,true) }
    private var liveJob:Job?=null
    private var liveOwner=0L
    fun cancelLive() { liveOwner++;liveJob?.cancel();liveJob=null;_state.update { it.copy(liveLoading=false) } }
    fun loadLive(key:String?=state.value.liveSourceKey,refresh:Boolean=false) {
        val source=state.value.saved.enabledSources(SourceKind.LIVE).firstOrNull { it.key==key }
            ?: state.value.saved.enabledSources(SourceKind.LIVE).firstOrNull()
        if(source==null) { cancelLive();_state.update { it.copy(liveSourceKey=null,liveChannels=emptyList(),liveError=null) };return }
        if(!refresh && source.key==state.value.liveSourceKey && (state.value.liveLoading || state.value.liveChannels.isNotEmpty())) return
        cancelLive();val owner=++liveOwner
        _state.update { it.copy(liveSourceKey=source.key,liveChannels=if(it.liveSourceKey==source.key) it.liveChannels else emptyList(),liveLoading=true,liveError=null) }
        liveJob=viewModelScope.launch {
            try {
                val channels=withTimeout(22_000) { withContext(Dispatchers.Default) { CmsParser.playlist(network.text(source.url),source).distinctBy { it.id } } }
                ensureActive();if(owner==liveOwner) { sourceHealth.record(source.key,QueryKind.CATALOG,channels.isNotEmpty());_state.update { it.copy(liveChannels=channels,liveLoading=false) } }
            } catch(e:TimeoutCancellationException) { if(owner==liveOwner) _state.update { it.copy(liveLoading=false,liveError="频道加载超时，请重试") } }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { if(owner==liveOwner) _state.update { it.copy(liveLoading=false,liveError=safeError(e)) } }
        }
    }
    fun playLive(video:Video, autoPlay:Boolean = true) {
        if(video.source.kind!=SourceKind.LIVE || state.value.saved.enabledSources(SourceKind.LIVE).none { it.key==video.source.key }) return
        closeDetail();play(video,Episode(video.title,video.id),autoPlay)
    }
    private var searchJob: Job? = null
    private var searchOrderPinned=false
    fun pinSearchOrder() { searchOrderPinned=true }
    fun sortByQuality() = sortSearch(SearchOrder.QUALITY)
    fun sortSearch(order: SearchOrder) {
        searchOrderPinned = false
        _state.update { it.copy(searchOrder = order, results = SearchRules.sorted(it.results, it.searchQuery, order)) }
    }
    internal fun verifiedSources():List<Source> {
        val keys=sourceHealth.verifiedKeys()
        return state.value.saved.enabledSources().filter { it.key in keys }.distinctBy { it.key }
    }
    fun refreshSourceAvailability() { _state.update { it.copy(sourceAvailability=sourceHealth.snapshot()) } }
    private var probeJob:Job?=null
    private var sourceProbeWork:String?=null
    private var probeActive=false
    private var probeCatalog=false
    private var probeGeneration=0L
    private val probeNetwork=Network({ _state.value.saved.allowHttp },dns=dns,requestLimit=ProbePolicy.CONCURRENCY)
    private val trialSlot=Mutex()
    private val decoderPreferences = DecoderPreferences()

    internal fun recoveredDecoder(playback: Playback) =
        decoderPreferences.forPlayback(playback, state.value.smoothPlayback)

    private suspend fun trialEpisode(video:Video, episode:Episode):ProbeResult = trialSlot.withLock {
        val snapshot=state.value
        val rules=if(snapshot.saved.adFilter) snapshot.saved.adRules[video.source.key].orEmpty().toSet() else emptySet()
        val result = runPlaybackTrial(getApplication(),probeNetwork,episode,snapshot.saved.adFilter,rules,snapshot.smoothPlayback)
        currentCoroutineContext().ensureActive()
        if (video.source.kind == SourceKind.VOD && result.status == ProbeStatus.READY) {
            decoderPreferences.record(video.playbackKey(episode), result.decoder)
        }
        result
    }
    private val sourceTrials=java.util.concurrent.atomic.AtomicInteger()
    private val alternativeTrials=java.util.concurrent.atomic.AtomicInteger()
    internal fun activeAlternativeProbeCalls()=alternativeTrials.get()
    internal fun activeSearchCalls()=network.client.dispatcher.runningCallsCount()+network.client.dispatcher.queuedCallsCount()
    internal fun activeProbeCalls()=sourceTrials.get()
    private val probeCache=linkedMapOf<Pair<String,String>,Pair<Long,ProbeResult>>()
    private val completedTrials=mutableSetOf<String>()
    private fun UiState.withoutSourceTrials()=copy(lineTrials=emptyMap(),probes=emptyMap(),freshSearchTrials=emptySet(),
        probeResolutions=emptyMap(),probeEpisodes=emptyMap(),probeLines=emptyMap())
    fun requestSourceProbe(work:String?,retry:Boolean=false) {
        if(sourceProbeWork==work && !retry) return
        cancelProbes();sourceProbeWork=work
        if(retry && work!=null) {
            val current=state.value
            val sources=VideoGroups.searchSources(work,current.results)
            if(current.readySourceCount(sources) < ProbePolicy.SEARCH_READY_LIMIT) {
                val keys=sources.map { it.probeKey() }.filter { current.probes[it]==ProbeStatus.FAILED }.toSet()
                probeCache.keys.removeAll { it.first in keys };completedTrials.removeAll(keys)
                _state.update { it.copy(lineTrials=it.lineTrials-keys,probes=it.probes-keys,probeEpisodes=it.probeEpisodes-keys,probeLines=it.probeLines-keys,probeResolutions=it.probeResolutions-keys) }
            }
        }
        _state.update { it.copy(probeWork=work) }
        if(work!=null) startProbes()
    }
    fun setSearchProbeActive(active:Boolean,catalog:Boolean=false) {
        if(!active && catalog!=probeCatalog) return
        if(active && catalog!=probeCatalog) {
            cancelProbes();completedTrials.clear()
            _state.update { it.withoutSourceTrials() }
        }
        probeCatalog=catalog;probeActive=active
        if(active) startProbes() else cancelProbes()
    }
    private fun cancelProbes() {
        probeGeneration++;probeJob?.cancel();probeJob=null
        _state.update { it.copy(probeRunning=false,freshSearchTrials=emptySet(),probes=it.probes.filterValues { status->status!=ProbeStatus.CHECKING }) }
    }
    private fun probeSorted(rows:List<Video>,statuses:Map<String,ProbeStatus>)=rows.partition { statuses[it.probeKey()]==ProbeStatus.READY }.let { (ready,remaining) -> ready+remaining }
    /** Returns false if reaching the search limit left some lines untested. */
    private suspend fun trialSource(video:Video, stopOnReady:Boolean):Boolean {
        val key=video.probeKey()
        val detail=withContext(Dispatchers.Default) {
            CmsParser.detail(probeNetwork.text(probeNetwork.api(video.source,"ids",video.id)),video)
        }
        reconcileTrialUrls(detail)
        val recent = detailResume(detail, state.value.saved.history)?.playback?.episode
        val resumeLine = recent?.let { ep -> detail.lines.find { line -> line.episodes.any { it.url == ep.url } } }
        val candidates = buildList {
            if (recent != null && resumeLine != null) add(resumeLine.name to recent)
            detail.lines.forEach { line -> line.episodes.firstOrNull()?.let { add(line.name to it) } }
        }.distinctBy { it.second.url }
        for((index,candidate) in candidates.withIndex()) {
            val (lineName,episode)=candidate
            val id=key to episode.url
            val prior=state.value.lineTrials[key]?.get(episode.url) ?: recentTrial(id)
            val result=prior ?: try {
                trialEpisode(video,episode)
            } catch(e:CancellationException) {
                throw e
            } catch(_:Exception) {
                currentCoroutineContext().ensureActive()
                ProbeResult(ProbeStatus.FAILED)
            }
            currentCoroutineContext().ensureActive()
            val checked=result.copy(lineName=lineName,episode=result.episode ?: episode)
            if(prior==null && checked.status==ProbeStatus.READY) rememberTrial(key,checked)
            _state.update { old ->
                val known=old.lineTrials[key].orEmpty()+(episode.url to checked)
                val next=old.copy(lineTrials=old.lineTrials+(key to known))
                if(checked.status==ProbeStatus.READY && (old.probes[key]!=ProbeStatus.READY || episode.url==recent?.url)) {
                    val ready=next.withTrial(key,checked,freshSearchTrial=!probeCatalog && prior==null)
                    if(probeCatalog) ready.copy(catalogVideos=probeSorted(ready.catalogVideos,ready.probes)) else ready
                } else next
            }
            if(stopOnReady && checked.status==ProbeStatus.READY) return index==candidates.lastIndex
        }
        return true
    }
    private fun recentTrial(id: Pair<String, String>) = probeCache[id]
        ?.takeIf { System.currentTimeMillis() - it.first in 0..ProbePolicy.CACHE_MS }?.second

    private fun rememberTrial(key:String,result:ProbeResult) {
        val url=result.episode?.url ?: return
        val id=key to url
        probeCache.remove(id)
        probeCache[id]=System.currentTimeMillis() to result
        while(probeCache.size>100) probeCache.remove(probeCache.keys.first())
    }
    private fun UiState.withTrial(key:String,result:ProbeResult,freshSearchTrial:Boolean=false)=copy(
        freshSearchTrials=if(freshSearchTrial && result.status==ProbeStatus.READY) freshSearchTrials+key else freshSearchTrials-key,
        probes=probes+(key to result.status),
        probeLines=result.lineName?.let { probeLines+(key to it) } ?: (probeLines-key),
        probeEpisodes=result.episode?.let { probeEpisodes+(key to it) } ?: (probeEpisodes-key),
        probeResolutions=result.resolution?.let { probeResolutions+(key to it) } ?: (probeResolutions-key))
    private fun reconcileTrialUrls(detail:Detail) {
        val key=detail.video.probeKey()
        val snapshot=state.value
        val previous=snapshot.lineTrials[key].orEmpty()
        val pinned=snapshot.probeEpisodes[key]?.url
        if(previous.isEmpty() && pinned==null) return
        val removed=previous.keys.toMutableSet()
        if(pinned!=null) removed.add(pinned)
        for(line in detail.lines) {
            for(episode in line.episodes) removed.remove(episode.url)
            if(removed.isEmpty()) break
        }
        if(detail.lines.any { it.episodes.firstOrNull()?.url !in previous }) completedTrials.remove(key)
        if(removed.isEmpty()) return
        removed.forEach { probeCache.remove(key to it) }
        completedTrials.remove(key)
        _state.update { old ->
            val remaining=old.lineTrials[key].orEmpty()-removed
            val next=old.copy(lineTrials=old.lineTrials+(key to remaining))
            if(pinned!=null && pinned !in removed) next
            else remaining.values.firstOrNull { it.status==ProbeStatus.READY }?.let { next.withTrial(key,it) }
                // A refreshed token invalidates the stream verdict, while a surviving line remains a navigation hint.
                ?: next.copy(probes=next.probes-key,probeEpisodes=next.probeEpisodes-key,freshSearchTrials=next.freshSearchTrials-key,
                    probeLines=if(detail.lines.any { it.name==next.probeLines[key] && it.episodes.isNotEmpty() }) next.probeLines else next.probeLines-key,
                    probeResolutions=next.probeResolutions-key)
        }
    }
    private fun startProbes() {
        val catalog=probeCatalog
        val work=sourceProbeWork
        val snapshot=state.value
        val query=if(catalog) snapshot.catalogQuery else snapshot.searchQuery
        if(!probeActive || probeJob?.isActive==true || query.isBlank() || (!catalog && work==null)) return
        if(!catalog && snapshot.readySourceCount(VideoGroups.searchSources(work,snapshot.results)) >= ProbePolicy.SEARCH_READY_LIMIT) return
        val owner=++probeGeneration
        probeJob=viewModelScope.launch {
            _state.update { it.copy(probeRunning=true) }
            try {
                // Conflation naturally picks up later search pages after these bounded batches.
                state.map { if(catalog) it.catalogVideos to it.catalogLoading else it.results to it.searching }
                    .distinctUntilChanged().first { (rows,loading) ->
                        val candidates=if(catalog) rows else VideoGroups.searchSources(work,rows)
                        var readyCount=if(catalog) 0 else state.value.readySourceCount(candidates)
                        for(video in candidates) {
                            if(!catalog && readyCount >= ProbePolicy.SEARCH_READY_LIMIT) break
                            val key=video.probeKey()
                            if(key in completedTrials) continue
                            currentCoroutineContext().ensureActive()
                            val wasReady=state.value.probes[key]==ProbeStatus.READY
                            if(!wasReady)
                                _state.update { it.copy(probes=it.probes+(key to ProbeStatus.CHECKING)) }
                            sourceTrials.incrementAndGet()
                            var allLinesChecked=true
                            try {
                                if(video.source.kind==SourceKind.LIVE) {
                                    val ep=Episode(video.title,video.id)
                                    val result=trialEpisode(video,ep)
                                    currentCoroutineContext().ensureActive()
                                    _state.update { it.withTrial(key,result,freshSearchTrial=!catalog) }
                                } else allLinesChecked=trialSource(video,
                                    stopOnReady=!catalog && !wasReady && readyCount+1>=ProbePolicy.SEARCH_READY_LIMIT)
                            } catch(e:CancellationException) { throw e }
                            catch(_:Exception) { /* The source detail or its initial stream failed. */ }
                            finally { sourceTrials.decrementAndGet() }
                            currentCoroutineContext().ensureActive()
                            if(allLinesChecked) completedTrials.add(key)
                            if(state.value.probes[key]==ProbeStatus.READY) {
                                if(!wasReady) readyCount++
                                sourceHealth.record(video.source.key,QueryKind.MEDIA,true)
                            } else {
                                if(wasReady) readyCount--
                                _state.update { it.withTrial(key,ProbeResult(ProbeStatus.FAILED)) }
                            }
                        }
                        !loading || (!catalog && readyCount>=ProbePolicy.SEARCH_READY_LIMIT)
                    }
            } finally {
                if(owner==probeGeneration) _state.update { it.copy(probeRunning=false,
                    probes=it.probes.filterValues { status->status!=ProbeStatus.CHECKING }) }
            }
        }
    }
    private var detailJob: Job? = null
    private var detailOwner:String?=null
    private var detailSession:String?=null
    private val importJobs = mutableMapOf<String, Job>()
    private val importOwners = mutableMapOf<String, String>()
    private val historyWriter=LatestByKeyWriter<Playback>(viewModelScope,100,
        write={ playback ->
            lock.withLock {
                if(historyOwners[playback.key]?.let { it!=playback.sessionId } == true) return@withLock
                val saved=_state.value.saved
                val old=saved.history.firstOrNull { it.playback.key==playback.key }
                if(old == null || old.playback.position != playback.position || old.playback.video.quality != playback.video.quality || old.playback.episode.quality != playback.episode.quality) {
                    val next=StateRules.checkpoint(saved,playback,System.currentTimeMillis())
                    withContext(NonCancellable) { store.writeHistory(next); _state.update { it.copy(saved=next) } }
                }
            }
        }, failed={ message(safeError(it)) })
    init { viewModelScope.launch {
        try {
            val saved = store.read(); sourceHealth.load();sourceHealth.retain(saved.enabledSources().map { it.key }.toSet()); _state.update { it.copy(loading = false, saved = saved,sourceAvailability=sourceHealth.snapshot()) }
            refreshStorage()
        }
        catch(e: CancellationException) { throw e }
        catch(e: Exception) { _state.update { it.copy(loading = false, loadFailed = true, message = safeError(e)) } }
    } }
    fun message(value: String?) { _state.update { it.copy(message = value) } }
    private suspend fun mutate(block: (Saved) -> Saved) = lock.withLock {
        currentCoroutineContext().ensureActive()
        val next = block(_state.value.saved)
        // Complete disk+memory transaction even if screen/navigation cancellation arrives during write.
        withContext(NonCancellable) { store.write(next); _state.update { it.copy(saved = next) } }
    }
    private fun change(clearSourceResults: Boolean = false, block: (Saved) -> Saved) {
        if(state.value.loading || state.value.loadFailed) return
        viewModelScope.launch { try { mutate(block); if(clearSourceResults) invalidateSources() } catch(e: CancellationException) { throw e } catch(e: Exception) { message(safeError(e)) } }
    }
    private fun invalidateSources() {
        probeCache.clear()
        completedTrials.clear()
        sourceHealth.retain(state.value.saved.enabledSources().map { it.key }.toSet())
        catalogClasses.keys.retainAll(state.value.saved.enabledSources(SourceKind.VOD).map { it.key }.toSet())
        cancelLive();_state.update { it.copy(liveSourceKey=null,liveChannels=emptyList(),liveError=null) }
        closeAlternatives(); cancelSearch(); cancelCatalog(); closeDetail(); clearCache(silent = true)
        _state.update { it.copy(catalogSource=null,catalogVideos=emptyList(),categories=emptyList(),catalogMore=false,catalogError=null) }
        _state.update { it.withoutSourceTrials().copy(results=emptyList(),completed=0,total=0,failures=0,nonPublicDnsFailures=0) }
    }
    fun setContinueWatching(enabled: Boolean) = change { it.copy(showContinueWatching=enabled) }
    fun setSearchHistory(enabled: Boolean) = change { saved ->
        saved.copy(searchHistoryEnabled=enabled, recentSearches=if(enabled) saved.recentSearches else emptyList())
    }
    fun clearSearchHistory() = change { it.copy(recentSearches=emptyList()) }
    fun recordSearch(text: String) {
        val term = text.trim().take(100)
        if (term.isEmpty() || !state.value.saved.searchHistoryEnabled) return
        change { saved ->
            if (saved.searchHistoryEnabled) saved.copy(recentSearches=(listOf(term) + saved.recentSearches.filterNot { it.equals(term, ignoreCase=true) }).take(12)) else saved
        }
    }

    fun allowHttp(enabled: Boolean) {
        if(!enabled) { network.cancelAll(); invalidateSources(); stopPlayback() }
        change(clearSourceResults = true) { it.copy(allowHttp = enabled) }
    }
    fun toggle(source: Source) {
        change(clearSourceResults = true) { StateRules.toggle(it, source) }
    }
    fun clearHistory() {
        historyWriter.clear()
        historyOwners.keys.toList().forEach { historyOwners[it]="deleted" }
        change { it.copy(history = emptyList()) }
    }
    fun removeHistoryGroup(key:HistoryGroupKey) {
        val keys=state.value.saved.history.filter { HistoryGroups.key(it.playback.video)==key }.map { it.playback.key }.toMutableSet()
        state.value.playback?.takeIf { HistoryGroups.key(it.video)==key }?.let { keys.add(it.key) }
        historyWriter.remove(keys)
        keys.filter { it in historyOwners }.forEach { historyOwners[it]="deleted" }
        change { HistoryGroups.remove(it,key) }
    }
    fun delete(id: String) {
        cancelImport(id)
        change(clearSourceResults = true) { StateRules.remove(it, id) }
    }
    fun clearImportFeedback() {
        _state.update { it.copy(importError=null, addedSubscriptionId=null) }
    }

    fun reportImportError(text: String, existing: Subscription? = null) {
        if (existing == null) _state.update { it.copy(importError=text) }
        else message(text)
    }

    fun importSubscription(url: String, existing: Subscription? = null) {
        if(state.value.loading || state.value.loadFailed) return
        val normalized = validUrl(url, true) ?: return reportImportError("请输入有效的 HTTP(S) 订阅链接",existing)
        if(!normalized.startsWith("https://", true) && !state.value.saved.allowHttp) return reportImportError("此链接使用未加密的 HTTP。请在设置的“播放与网络”中允许 HTTP，或使用 HTTPS 链接。",existing)
        if(existing == null && state.value.saved.subscriptions.any { it.url == normalized }) return reportImportError("订阅已存在，可在订阅详情中更新。",existing)
        importDocument(existing) {
            val parsed=withContext(Dispatchers.Default) { SubscriptionParser.parse(network.text(normalized)) }
            parsed to Subscription(existing?.id ?: UUID.randomUUID().toString(),parsed.name ?: existing?.name ?: "我的订阅",normalized,System.currentTimeMillis(),parsed.sources)
        }
    }
    fun importJson(text:String,existing:Subscription?=null,onImported:()->Unit={}) {
        importDocument(existing,onImported) {
            withContext(Dispatchers.Default) {
                val parsed=SubscriptionParser.parse(text)
                parsed to localSubscription(parsed,text,"粘贴的 JSON",existing)
            }
        }
    }
    fun importJsonFile(uri:android.net.Uri,existing:Subscription?=null) {
        importDocument(existing) {
            val (text,name)=runInterruptible(Dispatchers.IO) {
                try {
                    val resolver=getApplication<Application>().contentResolver
                    val name=resolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                        if(it.moveToFirst()) it.getString(0) else null
                    } ?: "本地 JSON"
                    val text=resolver.openInputStream(uri)?.use(::readSubscriptionJson) ?: throw UserError("无法打开 JSON 文件，请重新选择")
                    text to name
                } catch(e:java.io.IOException) { throw UserError("无法读取 JSON 文件，请重新选择") }
                catch(e:SecurityException) { throw UserError("无法访问 JSON 文件，请重新选择") }
            }
            withContext(Dispatchers.Default) {
                val parsed=SubscriptionParser.parse(text)
                parsed to localSubscription(parsed,text,name,existing)
            }
        }
    }
    private fun importDocument(existing:Subscription?,onImported:()->Unit={},load:suspend ()->Pair<ImportResult,Subscription>) {
        if(state.value.loading || state.value.loadFailed) return
        if (existing == null) clearImportFeedback()
        val key = existing?.id ?: "new"
        val owner = UUID.randomUUID().toString()
        importOwners[key] = owner
        val previous = importJobs[key]
        previous?.cancel()
        importJobs[key] = viewModelScope.launch {
            try {
                previous?.join()
                _state.update { it.copy(importing = it.importing + key) }
                val (parsed,sub) = load()
                ensureActive()
                mutate { saved ->
                    StateRules.importSubscription(saved, sub, replacing = existing != null)
                }
                ensureActive()
                invalidateSources()
                message("${parsed.format}：导入 ${parsed.sources.size} 条，跳过 ${parsed.skipped}，超限 ${parsed.truncated}；${parsed.skippedByReason.entries.joinToString { it.key + ":" + it.value }}")
                if (existing == null) _state.update { it.copy(addedSubscriptionId=sub.id) }
                onImported()
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { reportImportError(safeError(e),existing) }
            finally {
                if(importOwners[key] == owner) {
                    importOwners.remove(key)
                    if(importJobs[key] === currentCoroutineContext()[Job]) importJobs.remove(key)
                    _state.update { it.copy(importing = it.importing - key) }
                }
            }
        }
    }
    fun cancelImport(key: String) { importJobs[key]?.cancel() }
    fun cancelSearch() { sourceProbeWork=null;_state.update { it.copy(probeWork=null) };cancelProbes();searchJob?.cancel(); searchJob = null; _state.update { it.copy(searching = false) } }
    fun dismissSearch() {
        cancelSearch()
        probeActive=false
        probeCatalog=false
        probeCache.clear()
        completedTrials.clear()
        _state.update { it.withoutSourceTrials().copy(results=emptyList(),searchQuery="",completed=0,total=0,
            failures=0,nonPublicDnsFailures=0) }
    }
    fun search(query: String) {
        cancelSearch();probeCatalog=false
        searchOrderPinned=false
        val q = query.trim().take(100); if(q.isEmpty()) return
        val sources = distinctSearchEndpoints(sourceHealth.ordered(state.value.saved.enabledSources(),QueryKind.SEARCH),network::actualSearchEndpoint)
        completedTrials.clear()
        _state.update { it.withoutSourceTrials().copy(searchQuery = q, searchOrder = SearchOrder.RELEVANCE, results = emptyList(), searching = sources.isNotEmpty(), completed = 0, total = sources.size, failures = 0, nonPublicDnsFailures=0) }
        if (sources.isEmpty()) return message("请先添加订阅并启用至少一个源")
        searchJob = viewModelScope.launch {
            val merger = SearchResultMerger()
            val mergeLock = Mutex()
            val ranking = QueryRanking(q)
            val semaphore = Semaphore(4)
            try { supervisorScope { sources.forEach { source -> launch {
                semaphore.withPermit {
                    var failed = false
                    var nonPublicDns=false
                    try {
                        val list = withTimeout(22_000) { searchRepository.search(source, q) }
                        ensureActive()
                        sourceHealth.record(source.key,QueryKind.SEARCH,true)
                        mergeLock.withLock {
                            while(true) {
                                val before=state.value
                                val pinned=searchOrderPinned
                                val rows=withContext(Dispatchers.Default) {
                                    merger.append(before.results,list,before.saved.history) { combined ->
                                        ranking.merge(combined,before.results,before.searchOrder,pinned)
                                    }
                                }
                                val latest=state.value
                                if(latest.results !== before.results || latest.searchOrder!=before.searchOrder ||
                                    latest.saved.history !== before.saved.history || pinned!=searchOrderPinned) continue
                                _state.update { it.copy(results=rows,completed=it.completed+1,sourceAvailability=sourceHealth.snapshot()) }
                                break
                            }
                        }
                    } catch(e: TimeoutCancellationException) { ensureActive();failed = true }
                    catch(e: CancellationException) { throw e }
                    catch(e: Exception) { failed = true;nonPublicDns=e is NonPublicDnsException }
                    ensureActive()
                    if (failed) { sourceHealth.record(source.key,QueryKind.SEARCH,false);_state.update { it.copy(completed = it.completed + 1, failures = it.failures + 1,nonPublicDnsFailures=it.nonPublicDnsFailures+if(nonPublicDns) 1 else 0,sourceAvailability=sourceHealth.snapshot()) } }
                }
            } } } } finally { if(currentCoroutineContext().isActive) _state.update { it.copy(searching = false) } }
        }
        startProbes()
    }
        // Probe job is independent from result retrieval and is cancelled by the screen lifecycle.
    fun filterAds(enabled: Boolean) = change { it.copy(adFilter=enabled) }
    fun adPaths(source: Source, text: String) {
        val paths=text.lines().map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if(paths.size>32 || paths.any { !it.startsWith("/") || it.length>512 || '?' in it || '#' in it || '*' in it }) {
            message("每行填写一个精确路径，最多32条；不接受域名、查询参数或通配符");return
        }
        change { it.copy(adRules=it.adRules + (source.key to paths)) }
    }
    fun cancelCatalog() {
        if(probeCatalog) cancelProbes()
        catalogOwner++;catalogJob?.cancel();catalogJob=null
        _state.update { it.copy(catalogLoading=false,catalogMore=catalogCursors.isNotEmpty(),catalogError=if(it.catalogLoading) "查找已取消" else it.catalogError) }
    }
    fun browse(source:Source,category:String?=null,query:String="",more:Boolean=false,genres:Set<Genre> = emptySet()) =
        browseSources(setOf(source.key),category,query,more,genres)

    /** Empty source selection means all enabled VOD sources, including sources added later. */
    fun browseSources(sourceKeys:Set<String> = state.value.catalogSourceKeys, category:String?=null,query:String="",more:Boolean=false,genres:Set<Genre> = emptySet()) {
        val before=state.value
        val enabled=before.saved.enabledSources(SourceKind.VOD)
        val sources=sourceHealth.ordered(enabled.filter { sourceKeys.isEmpty() || it.key in sourceKeys },QueryKind.CATALOG)
        if(sources.isEmpty()) return
        val rawCategory=category.takeIf { sources.size==1 }
        if(more && (before.catalogLoading || !before.catalogMore || before.catalogSourceKeys!=sourceKeys || before.catalogCategory!=rawCategory || before.catalogQuery!=query || before.catalogGenres!=genres)) return
        cancelCatalog();val owner=catalogOwner
        if(probeCatalog && !more) { completedTrials.clear();_state.update { it.withoutSourceTrials() } }
        if(!more) { catalogCursors.clear();sources.forEach { catalogCursors[it.key]=null } }
        val tasks=sources.filter { it.key in catalogCursors }.map { it to catalogCursors[it.key] }
        _state.update { it.copy(catalogSource=sources.first(),catalogSourceKeys=sourceKeys.toSet(),catalogCategory=rawCategory,catalogGenres=genres.toSet(),catalogQuery=query,
            catalogLoading=true,catalogError=null,catalogCompleted=0,catalogTotal=tasks.size,
            catalogVideos=if(more) it.catalogVideos else emptyList(),catalogScanned=if(more) it.catalogScanned else 0,
            categories=if(sources.size==1) catalogClasses[sources.first().key].orEmpty() else emptyList(),catalogMore=false) }
        catalogJob=viewModelScope.launch {
            var failures=0
            var timedOut=false
            val semaphore=Semaphore(4)
            try { withTimeout(45_000) { supervisorScope {
                tasks.forEach { (source,cursor) -> launch {
                    semaphore.withPermit {
                        try {
                            val known=catalogClasses[source.key].orEmpty()
                            val result=withTimeout(25_000) { withContext(Dispatchers.Default) {
                                catalogBrowser.load(source,rawCategory,genres,query,known,cursor)
                            } }
                            ensureActive()
                            if(owner==catalogOwner) {
                                sourceHealth.record(source.key,QueryKind.CATALOG,true)
                                catalogClasses[source.key]=result.categories
                                if(result.next==null) catalogCursors.remove(source.key) else catalogCursors[source.key]=result.next
                                _state.update {
                                    val merged=(it.catalogVideos+result.videos).distinctBy { v -> v.source.key+":"+v.id }.take(1000)
                                    it.copy(catalogVideos=merged,categories=if(sources.size==1) result.categories else emptyList(),
                                        catalogScanned=it.catalogScanned+result.pages,catalogCompleted=it.catalogCompleted+1)
                                }
                            }
                        } catch(e:TimeoutCancellationException) { ensureActive();sourceHealth.record(source.key,QueryKind.CATALOG,false);failures++;if(owner==catalogOwner) _state.update { it.copy(catalogCompleted=it.catalogCompleted+1) } }
                        catch(e:CancellationException) { throw e }
                        catch(e:Exception) { sourceHealth.record(source.key,QueryKind.CATALOG,false);failures++;if(owner==catalogOwner) _state.update { it.copy(catalogCompleted=it.catalogCompleted+1) } }
                    }
                } }
            } } } catch(_:TimeoutCancellationException) { timedOut=true }
            finally {
                if(owner==catalogOwner) _state.update { it.copy(catalogLoading=false,catalogMore=catalogCursors.isNotEmpty() && it.catalogVideos.size<1000,
                    catalogError=if(timedOut) "查找超时，已保留返回结果，可继续查找" else if(failures>0) "$failures 个来源未完成，已保留返回结果" else null) }
            }
        }
        if(probeCatalog) startProbes()
    }
    fun shuffleCatalog() {
        val before=state.value
        if(before.catalogLoading) return
        val sources=before.saved.enabledSources(SourceKind.VOD).filter { before.catalogSourceKeys.isEmpty() || it.key in before.catalogSourceKeys }
        if(sources.isEmpty()) return
        cancelCatalog();val owner=catalogOwner
        _state.update { it.copy(catalogLoading=true,catalogError=null,catalogCompleted=0,catalogTotal=sources.size) }
        catalogJob=viewModelScope.launch {
            val rows=mutableListOf<Video>();val previousCursors=catalogCursors.toMap();val next=mutableMapOf<String,CatalogCursor?>();var failures=0
            try { withTimeout(30_000) { val limit=Semaphore(4);supervisorScope { sources.map { source -> async {
                limit.withPermit {
                    try {
                        val known=catalogClasses[source.key].orEmpty()
                        val result=withTimeout(10_000) { withContext(Dispatchers.Default) { catalogBrowser.random(source,before.catalogCategory,before.catalogGenres,before.catalogQuery,known) } }
                        ensureActive();rows+=result.videos.take((1000-rows.size).coerceAtLeast(0))
                        if(result.next!=null) next[source.key]=result.next
                        catalogClasses[source.key]=result.categories
                        if(owner==catalogOwner) _state.update { it.copy(catalogCompleted=it.catalogCompleted+1) }
                    } catch(e:TimeoutCancellationException) { ensureActive();failures++ }
                    catch(e:CancellationException) { throw e }
                    catch(_:Exception) { failures++ }
                }
            } }.awaitAll() } } }
            catch(_:TimeoutCancellationException) { failures++ }
            finally { if(owner==catalogOwner) {
                if(rows.isEmpty() && failures>0) { next.clear();next.putAll(previousCursors) }
                catalogCursors.clear();catalogCursors.putAll(next)
                _state.update { it.copy(catalogLoading=false,catalogVideos=if(rows.isEmpty()) it.catalogVideos.shuffled() else rows.distinctBy { v->v.probeKey() }.shuffled().take(1000),
                    catalogMore=next.isNotEmpty(),catalogError=if(failures>0) "部分来源未响应，已保留可用推荐" else if(rows.isEmpty()) "没有新的匹配，已随机排列当前结果" else null) }
            } }
        }
        if(probeCatalog) startProbes()
    }
    private var synopsisJob:Job?=null
    private var synopsisOwner=0L
    fun closeRecommendation() {
        synopsisOwner++;synopsisJob?.cancel();synopsisJob=null
        _state.update { it.copy(recommendPreview=null,recommendSynopsis=null,recommendMetadata=null,recommendPreviewLoading=false) }
    }
    fun openRecommendation(video:Video) {
        closeRecommendation()
        val owner=synopsisOwner
        _state.update { it.copy(recommendPreview=video,recommendPreviewLoading=true) }
        synopsisJob=viewModelScope.launch {
            supervisorScope {
                val url=synopsisUrl(video.id)
                val metadata=async {
                    try { withTimeout(8_000) {
                        val endpoint=if(url.startsWith("https://movie.douban.com/subject/")) "https://movie.douban.com/j/subject_abstract?subject_id=${video.id}" else "$url?abstract=true"
                        withContext(Dispatchers.Default) { recommendationMetadata(network.text(endpoint)) }
                    } } catch(e:TimeoutCancellationException) { null } catch(e:CancellationException) { throw e } catch(_:Exception) { null }
                }
                val summary=try { withTimeout(10_000) { withContext(Dispatchers.Default) {
                    if(url.startsWith("https://movie.douban.com/subject/") && video.id.matches(Regex("[0-9]{1,20}"))) {
                        val api=try { recommendationApiSynopsis(network.text("https://m.douban.com/rexxar/api/v2/movie/${video.id}"),video.id) }
                            catch(e:CancellationException) { throw e } catch(_:Exception) { null }
                        api ?: recommendationSynopsis(network.text(url))
                    } else recommendationSynopsis(network.text(url))
                } } }
                    catch(e:TimeoutCancellationException) { null }
                    catch(e:CancellationException) { throw e }
                    catch(_:Exception) { null }
                val info=metadata.await()
                if(owner==synopsisOwner) _state.update { it.copy(recommendSynopsis=summary,recommendMetadata=info,recommendPreviewLoading=false) }
            }
        }
    }
    fun selectChart(type: String, tag: String = lastChartTags[type] ?: "热门") {
        val current = state.value
        if (current.recommendType != type || current.recommendTag != tag) recommend(type, tag)
    }

    fun recommend(type: String = state.value.recommendType, tag: String = if(type == state.value.recommendType) state.value.recommendTag else "热门", more: Boolean = false) {
        val before = state.value
        if(type !in listOf("tv", "movie") || tag !in Recommendations.tags(type)) return
        if(more && (before.recommendLoading || !before.recommendMore || type != before.recommendType || tag != before.recommendTag)) return
        val page = if(more) before.recommendPage + 1 else 1
        if(page > Recommendations.MAX_PAGES) return
        recommendJob?.cancel(); val owner = ++recommendOwner
        val sameFeed = type == before.recommendType && tag == before.recommendTag
        lastChartTags[type] = tag
        if (!sameFeed) {
            recentCharts.get(type, tag, android.os.SystemClock.elapsedRealtime())?.let { cached ->
                recommendSuccessAt = cached.fetchedAt
                _state.update { it.copy(recommendType = type, recommendTag = tag, recommendations = cached.page.videos,
                    recommendLoading = false, recommendAppending = false, recommendError = null,
                    recommendPage = cached.page.page, recommendMore = cached.page.more) }
                return
            }
        } else if (!more) recentCharts.invalidate(type, tag)
        _state.update { it.copy(recommendType=type, recommendTag=tag, recommendLoading=true, recommendAppending=more,recommendError=null,
            recommendations=if(sameFeed) it.recommendations else emptyList(),
            recommendPage=if(sameFeed) it.recommendPage else 0, recommendMore=sameFeed && it.recommendMore,
            posterRefresh=it.posterRefresh+if(more) 0 else 1) }
        val previous = if (more) before.recommendations else emptyList()
        recommendJob = viewModelScope.launch {
            try {
                val result = withTimeout(22_000) { withContext(Dispatchers.Default) {
                    Recommendations.load(type, tag, page) { network.text(recommendationUrl(type, tag, it)) }
                } }
                ensureActive()
                if(owner != recommendOwner) return@launch
                recommendSuccessAt=android.os.SystemClock.elapsedRealtime()
                val videos = (previous + result.videos).distinctBy { video -> video.id }
                val hasMore = result.more && videos.size > previous.size
                recentCharts.put(type, tag, RecommendationPage(videos, hasMore, result.page), recommendSuccessAt)
                _state.update { it.copy(recommendations=videos, recommendLoading=false, recommendPage=result.page,
                    recommendMore=hasMore, recommendAppending=false) }
            } catch(e: TimeoutCancellationException) { if(owner==recommendOwner) _state.update { it.copy(recommendLoading=false,recommendError="请求超时，请重试") } }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { if(owner == recommendOwner) _state.update { it.copy(recommendLoading=false, recommendError=safeError(e)) } }
        }
    }
    private var relatedJob:Job?=null
    private var relatedFamily:String?=null
    private var relatedGeneration=0L
    fun related(video:Video,refresh:Boolean=false) {
        if(video.source.kind!=SourceKind.VOD) return
        val family=VideoGroups.familyKey(video)
        val snapshot=state.value
        val known=VideoGroups.options(video,snapshot.results+snapshot.saved.history.map { it.playback.video }+snapshot.relatedVideos).take(200)
        if(relatedFamily==family && !refresh) {
            _state.update { it.copy(relatedVideos=VideoGroups.options(video,it.relatedVideos+known).take(200)) };return
        }
        relatedJob?.cancel();relatedFamily=family;val owner=++relatedGeneration
        _state.update { it.copy(relatedVideos=known,relatedLoading=true,relatedError=null) }
        relatedJob=viewModelScope.launch {
            var failures=0
            try {
                withTimeout(20_000) {
                    val slots=Semaphore(3)
                    supervisorScope {
                        distinctSearchEndpoints(sourceHealth.ordered(snapshot.saved.enabledSources(SourceKind.VOD),QueryKind.SEARCH),network::actualSearchEndpoint)
                            .take(12).forEach { source -> launch {
                                slots.withPermit {
                                    try {
                                        val found=withTimeout(8_000) { searchRepository.search(source,VideoGroups.familyTitle(video)) }
                                        ensureActive()
                                        if(owner==relatedGeneration) _state.update { it.copy(relatedVideos=VideoGroups.options(video,it.relatedVideos+found).take(200)) }
                                    } catch(e:TimeoutCancellationException) { ensureActive();failures++ }
                                    catch(e:CancellationException) { throw e }
                                    catch(_:Exception) { failures++ }
                                }
                            } }
                    }
                }
            } catch(_:TimeoutCancellationException) { failures++ }
            finally {
                if(owner==relatedGeneration) _state.update { it.copy(relatedLoading=false,relatedError=if(failures>0) "部分来源未响应，可重试查找" else null) }
            }
        }
    }
    fun pauseRelatedDiscovery() {
        if(relatedJob?.isActive!=true) return
        relatedGeneration++;relatedJob?.cancel();relatedJob=null;relatedFamily=null
        _state.update { it.copy(relatedLoading=false) }
    }
    private fun cancelRelated() {
        relatedGeneration++;relatedJob?.cancel();relatedJob=null;relatedFamily=null
        _state.update { it.copy(relatedVideos=emptyList(),relatedLoading=false,relatedError=null) }
    }
    suspend fun browseDetail(video:Video):Detail = withTimeout(15_000) {
        withContext(Dispatchers.Default) { CmsParser.detail(network.text(network.api(video.source,"ids",video.id)),video) }
    }
    fun playDetail(detail:Detail,episode:Episode) {
        cancelDetailRequest()
        _state.update { it.copy(detail=detail,detailLoadingVideo=null,detailError=null) }
        play(detail.video,episode)
    }
    fun open(video: Video) { related(video);loadDetail(video) }
    private fun cancelDetailRequest() {
        detailOwner=null;detailSession=null;detailJob?.cancel();detailJob=null
    }
    private fun loadDetail(video:Video,sessionId:String?=null) {
        cancelDetailRequest()
        val owner=UUID.randomUUID().toString();detailOwner=owner;detailSession=sessionId
        _state.update { it.copy(detail=null,detailLoadingVideo=video,detailError=null) }
        fun isCurrent()=detailOwner==owner && (sessionId==null || state.value.playback?.sessionId==sessionId)
        detailJob=viewModelScope.launch {
            try {
                val detail=if(video.source.kind==SourceKind.LIVE) Detail(video,"直播频道",listOf(Line("直播",listOf(Episode(video.title,video.id)))))
                else withContext(Dispatchers.Default) { CmsParser.detail(network.text(network.api(video.source,"ids",video.id)),video) }
                ensureActive()
                if(isCurrent()) {
                    reconcileTrialUrls(detail)
                    _state.update { it.copy(detail=detail,detailLoadingVideo=null,detailError=null) }
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if(isCurrent()) _state.update { it.copy(detailLoadingVideo=null,detailError=safeError(e),message=if(sessionId==null) safeError(e) else it.message) }
            }
        }
    }
    private fun UiState.tracksTrial(key:String):Boolean {
        if(key in probes || key in lineTrials) return true
        return if(probeCatalog) catalogQuery.isNotBlank() && catalogVideos.any { it.probeKey()==key }
            else searchQuery.isNotBlank() && results.any { it.probeKey()==key }
    }
    fun playbackConfirmed(sessionId:String, decoder: RecoveredVideoDecoder? = null) {
        val snapshot=state.value
        val playing=snapshot.playback?.takeIf { it.sessionId==sessionId && it.video.source.kind==SourceKind.VOD } ?: return
        decoderPreferences.record(playing.key, decoder)
        val key=playing.video.probeKey()
        if(!snapshot.tracksTrial(key)) return
        val previous=snapshot.lineTrials[key]?.get(playing.episode.url)
        val detail=snapshot.detail?.takeIf { it.video.probeKey()==key }
        val line=detail?.lines?.firstOrNull { line ->
            line.episodes.any { it.url==playing.episode.url }
        }
        if(detail!=null && line==null) return
        val result=ProbeResult(ProbeStatus.READY,previous?.resolution,playing.episode,lineName=line?.name ?: previous?.lineName)
        rememberTrial(key,result)
        _state.update { old ->
            val next=old.copy(lineTrials=old.lineTrials+(key to (old.lineTrials[key].orEmpty()+(playing.episode.url to result))))
            if(old.probes[key]==ProbeStatus.READY && old.probeEpisodes[key]?.url!=playing.episode.url) next
            else next.withTrial(key,result)
        }
    }
    fun playbackFailed(sessionId:String) {
        val snapshot=state.value
        val failed=snapshot.playback?.takeIf { it.sessionId==sessionId && it.video.source.kind==SourceKind.VOD } ?: return
        decoderPreferences.record(failed.key, null)
        val key=failed.video.probeKey()
        val url=failed.episode.url
        probeCache.remove(key to url)
        if(!snapshot.tracksTrial(key)) return
        val detail=snapshot.detail?.takeIf { it.video.probeKey()==key }
        if(detail!=null && detail.lines.none { line -> line.episodes.any { it.url==url } }) return
        _state.update { old ->
            val known=old.lineTrials[key].orEmpty()+(url to ProbeResult(ProbeStatus.FAILED,episode=failed.episode))
            val next=old.copy(lineTrials=old.lineTrials+(key to known))
            val chosen=old.probeEpisodes[key]
            if(chosen!=null && chosen.url!=url) next
            else next.withTrial(key,known.values.firstOrNull { it.status==ProbeStatus.READY } ?: ProbeResult(ProbeStatus.FAILED))
        }
    }
    fun smoothPlayback(enabled:Boolean) { _state.update { it.copy(smoothPlayback=enabled) } }
    fun closeAlternatives(sessionId: String? = null) {
        if (sessionId != null && state.value.alternativeSession != sessionId) return
        alternativesOwner++
        alternativesJob?.cancel()
        alternativesJob = null
        _state.update { it.copy(alternativeSession=null, alternatives=emptyList(), alternativesLoading=false, alternativesError=null) }
    }

    fun openAlternatives(sessionId: String) {
        val snapshot = state.value
        val current = snapshot.playback?.takeIf { it.sessionId == sessionId && it.video.source.kind == SourceKind.VOD } ?: return
        if (snapshot.alternativeSession == sessionId && snapshot.alternativesLoading) return
        pauseRelatedDiscovery()
        closeAlternatives()
        val owner = alternativesOwner
        _state.update { it.copy(alternativeSession=sessionId, alternativesLoading=true) }
        fun active() = alternativesOwner == owner && state.value.playback?.sessionId == sessionId
        fun updateProbe(option: PlaybackAlternative, result: ProbeResult) {
            if (!active()) return
            _state.update { s -> s.copy(alternatives=s.alternatives.map {
                if (it.episode.url == option.episode.url) it.copy(probeStatus=result.status, resolution=result.resolution,
                    episode=result.episode ?: it.episode) else it
            }.sortedBy { if (it.probeStatus == ProbeStatus.READY) 0 else 1 }) }
        }

        alternativesJob = viewModelScope.launch {
            // The panel owns one consumer. Pending URLs never allocate a coroutine or a decoder.
            val queue = Channel<PlaybackAlternative>(Channel.UNLIMITED)
            val seen = mutableSetOf<String>()
            var partial = false
            try {
                coroutineScope {
                    launch {
                        // A rapidly reopened panel waits for the old worker's codec cleanup.
                        alternativeTrialLane.withLock {
                            for (option in queue) {
                                ensureActive()
                                updateProbe(option, ProbeResult(ProbeStatus.CHECKING))
                                alternativeTrials.incrementAndGet()
                                val result = try { trialEpisode(option.video, option.episode) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { ProbeResult(ProbeStatus.FAILED) }
                                finally { alternativeTrials.decrementAndGet() }
                                ensureActive()
                                updateProbe(option, result)
                            }
                        }
                    }
                    try {
                        partial = discoverAlternatives(snapshot, current) { options ->
                            if (!active()) return@discoverAlternatives
                            val additions = options.filter { seen.add(it.episode.url) }
                            if (additions.isNotEmpty()) {
                                _state.update { it.copy(alternatives=PlaybackAlternatives.merge(it.alternatives, additions)) }
                                additions.forEach { queue.trySend(it) }
                            }
                        }
                    } finally { queue.close() }
                }
            } finally {
                queue.cancel()
                if (active()) _state.update { it.copy(alternativesLoading=false,
                    alternativesError=if (partial) "部分来源暂不可用，已保留可用结果" else null) }
            }
        }
    }

    private suspend fun discoverAlternatives(snapshot: UiState, current: Playback, publish: (List<PlaybackAlternative>) -> Unit): Boolean {
        var partial = false
        supervisorScope {
            suspend fun fetchDetail(video: Video): Detail = withContext(Dispatchers.Default) {
                CmsParser.detail(network.text(network.api(video.source,"ids",video.id)),video)
            }
            val detail = snapshot.detail?.takeIf { it.video.probeKey() == current.video.probeKey() }
            if (detail != null) publish(PlaybackAlternatives.from(detail, current))
            else launch {
                try { publish(PlaybackAlternatives.from(fetchDetail(current.video), current)) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { partial = true }
            }
            val slots = Semaphore(3)
            val sources = distinctSearchEndpoints(sourceHealth.ordered(snapshot.saved.enabledSources(SourceKind.VOD), QueryKind.SEARCH),
                network::actualSearchEndpoint).take(PlaybackAlternatives.MAX_SOURCES)
            sources.forEach { source -> launch {
                slots.withPermit {
                    try {
                        withTimeout(12_000) {
                            val known = snapshot.results.filter { it.source.key == source.key && VideoGroups.playbackMatch(it, current.video) }
                            val videos = known.ifEmpty { searchRepository.search(source, current.video.title) }
                            for (video in videos.filter { VideoGroups.playbackMatch(it, current.video) }
                                .filterNot { it.probeKey() == current.video.probeKey() }.take(2)) {
                                publish(PlaybackAlternatives.from(fetchDetail(video), current))
                            }
                        }
                    } catch (e: TimeoutCancellationException) { ensureActive(); partial = true }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { partial = true }
                }
            } }
        }
        return partial
    }

    fun chooseAlternative(option:PlaybackAlternative,keepPosition:Boolean) {
        val snapshot=state.value
        val current=snapshot.playback ?: return
        if(snapshot.alternativeSession!=current.sessionId) return
        val verified=snapshot.alternatives.firstOrNull { it.probeStatus==ProbeStatus.READY &&
            it.video.probeKey()==option.video.probeKey() && it.episode.url==option.episode.url } ?: return
        val matching=snapshot.detail?.takeIf { it.video.probeKey()==verified.video.probeKey() }
        closeAlternatives();cancelDetailRequest()
        val next=Playback(verified.video,verified.episode,if(keepPosition) current.position else 0)
        own(next)
        _state.update { it.copy(playback=next,detail=matching,detailLoadingVideo=null,detailError=null) }
        if(matching==null) loadDetail(next.video,next.sessionId)
    }
    fun retryPlaybackDetail() { state.value.playback?.let { loadDetail(it.video,it.sessionId) } }
    fun playVerifiedSource(video:Video):Boolean {
        val snapshot=state.value
        val key=video.probeKey()
        if(snapshot.probes[key]!=ProbeStatus.READY) return false
        val episode=snapshot.probeEpisodes[key] ?: return false
        play(video,episode)
        _state.update { it.copy(directPlayback=true) }
        retryPlaybackDetail()
        return true
    }
    fun closeDetail() {
        // Switching root tabs also calls closeDetail. Leave a clean session alone.
        val current = state.value
        if (detailOwner == null && relatedJob == null && relatedFamily == null &&
            current.detail == null && current.detailLoadingVideo == null && current.detailError == null &&
            current.relatedVideos.isEmpty() && !current.relatedLoading && current.relatedError == null) return
        cancelRelated()
        cancelDetailRequest()
        _state.update { it.copy(detail = null, detailLoadingVideo = null, detailError = null) }
    }
    fun play(video: Video, episode: Episode, autoPlay: Boolean = true) {
        pauseRelatedDiscovery()
        closeAlternatives()
        if(detailSession!=null) { cancelDetailRequest();_state.update { it.copy(detailLoadingVideo=null) } }
        val verified=state.value.lineTrials[video.probeKey()]?.get(episode.url)?.takeIf { it.status==ProbeStatus.READY }?.episode
            ?: state.value.probeEpisodes[video.probeKey()]?.takeIf { it.url==episode.url }
        val p = Playback(video,if(verified?.mimeType!=null) episode.copy(mimeType=verified.mimeType) else episode,autoPlay=autoPlay)
        own(p)
        val old = state.value.saved.history.firstOrNull { it.playback.key == p.key }
        _state.update { it.copy(playback = p.copy(position = old?.let { HistoryGroups.resume(it).position } ?: 0, duration=old?.playback?.duration ?: 0)) }
    }
    fun resume(history: History) {
        pauseRelatedDiscovery()
        closeAlternatives()
        val p=HistoryGroups.resume(history);own(p)
        _state.update { it.copy(playback=p) } // Playback never waits for the catalog request.
        loadDetail(p.video,p.sessionId)
    }
    fun checkpoint(p: Playback, position: Long, autoPlay: Boolean = false, duration:Long = 0) {
        if(historyOwners[p.key]?.let { it != p.sessionId } == true) return
        val currentSession=state.value.playback?.takeIf { it.sessionId==p.sessionId } ?: p
        val measured=measuredSessions[p.sessionId]
        val current=if(measured==null) currentSession else currentSession.copy(video=currentSession.video.copy(quality=measured),episode=currentSession.episode.copy(quality=measured))
        val next = current.copy(duration=if(duration>0) duration else current.duration, position = if(p.video.source.kind == SourceKind.LIVE) 0 else position.coerceAtLeast(0), autoPlay = autoPlay)
        if(state.value.playback?.sessionId == p.sessionId) _state.update { it.copy(playback = next) }
        historyWriter.submit(next.key,next)
    }
    fun measuredQuality(sessionId:String,width:Int,height:Int) {
        val p=state.value.playback?.takeIf { it.sessionId==sessionId } ?: return
        val q=QualityRules.measured(width,height)
        if(!measuredSessions.offer(sessionId,q)) return
        // Sample bursts at most once per 750ms. Final checkpoints read the latest
        // buffered size immediately, even when this UI update has not run yet.
        if(qualityFlushJob?.isActive==true) return
        qualityFlushJob=viewModelScope.launch {
            delay(750)
            val current=state.value.playback?.takeIf { it.sessionId==p.sessionId } ?: return@launch
            val latest=measuredSessions[p.sessionId] ?: return@launch
            if(current.episode.quality==latest) return@launch
            val next=current.copy(video=current.video.copy(quality=latest),episode=current.episode.copy(quality=latest))
            _state.update { it.copy(playback=next) }
            historyWriter.submit(next.key,next)
        }
    }
    private fun refreshMeasuredCatalog(p:Playback?) {
        if(p==null) return
        val q=measuredSessions[p.sessionId] ?: return
        qualityCatalogJob?.cancel()
        val snapshot=state.value
        qualityCatalogJob=viewModelScope.launch {
            // Results and potentially large episode lists are copied once when
            // leaving a session, off the main thread, never for each ABR event.
            val refreshed=withContext(Dispatchers.Default) {
                val results=snapshot.results.map { if(it.source.key==p.video.source.key && it.id==p.video.id) it.copy(quality=q) else it }
                val detail=snapshot.detail?.let { d -> if(d.video.source.key==p.video.source.key && d.video.id==p.video.id)
                    d.copy(video=d.video.copy(quality=q),lines=d.lines.map { line -> line.copy(episodes=line.episodes.map { if(it.url==p.episode.url) it.copy(quality=q) else it }) }) else d }
                results to detail
            }
            _state.update { current -> current.copy(
                results=if(current.results===snapshot.results) refreshed.first else current.results,
                detail=if(current.detail===snapshot.detail) refreshed.second else current.detail) }
        }
    }
    fun playbackIntent(sessionId: String, play: Boolean) {
        _state.update { s -> s.copy(playback = s.playback?.let { if(it.sessionId == sessionId) it.copy(autoPlay = play) else it }) }
    }
    fun stopPlayback() {
        pauseRelatedDiscovery()
        closeAlternatives()
        refreshMeasuredCatalog(state.value.playback);qualityFlushJob?.cancel()
        if(detailSession!=null) cancelDetailRequest()
        _state.update { it.copy(playback=null,detailLoadingVideo=null,detail=if(it.directPlayback) null else it.detail,
            detailError=if(it.directPlayback) null else it.detailError,directPlayback=false) }
    }
    fun refreshStorage() {
        if(storageRefreshJob?.isActive == true) return
        storageRefreshJob=viewModelScope.launch {
            try {
                val cache = withContext(Dispatchers.IO) { responseCache.usage() }
                val posterBytes=withContext(Dispatchers.IO) { posters.usage() }
                val stateBytes = lock.withLock { store.usage() }
                _state.update { it.copy(storageUsage = StorageUsage(cache.memoryBytes,cache.diskBytes,cache.entries,stateBytes,posterBytes)) }
            } catch(e: CancellationException) { throw e } catch(_: Exception) { message("无法读取存储用量") }
        }
    }
    fun clearCache(silent: Boolean = false) {
        recentCharts.clear()
        decoderPreferences.clear()
        responseCache.invalidate(); posters.invalidate()
        if(cacheClearJob?.isActive == true) return
        cacheClearJob=viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { responseCache.clear(); posters.clear() }
                if(!silent) message("响应与封面缓存已清除；订阅、源开关及历史保留")
                refreshStorage()
            } catch(e: CancellationException) { throw e } catch(_: Exception) { message("缓存清理失败，请检查存储") }
        }
    }
    fun trimMemory() {
        recentCharts.clear()
        decoderPreferences.clear()
        probeCache.clear()
        if(memoryTrimJob?.isActive != true) memoryTrimJob=viewModelScope.launch(Dispatchers.IO) { responseCache.trimMemory();posters.trimMemory() }
    }
    override fun onCleared() {
        // TLS close_notify may write to the network. The ViewModel scope is already cancelled here.
        CoroutineScope(Dispatchers.IO).launch {
            try { updateNetwork.close() } finally { probeNetwork.close();network.close() }
        }
        super.onCleared()
    }
}
