// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private data class Destination(val id: Int, val title: String, val outline: Int, val solid: Int)

private val destinations = listOf(
    Destination(0, "首页", R.drawable.ic_home, R.drawable.ic_home_solid),
    Destination(2, "历史", R.drawable.ic_history, R.drawable.ic_history_solid),
    Destination(1, "订阅", R.drawable.ic_library, R.drawable.ic_library_solid),
    Destination(3, "设置", R.drawable.ic_settings, R.drawable.ic_settings_solid),
)

@Composable
private fun Destination.Glyph(selected: Boolean) {
    Icon(painterResource(if (selected) solid else outline), null, Modifier.size(24.dp))
}

@Composable
private fun PhoneDock(tab: Int, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val backdrop = remember(colors.background) {
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent,
            colors.background.copy(alpha = .75f), colors.background))
    }
    val pill = remember { RoundedCornerShape(50) }
    Box(Modifier.fillMaxWidth().background(backdrop).navigationBarsPadding().padding(horizontal = PageGutter, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Surface(modifier = Modifier.widthIn(max = 292.dp).fillMaxWidth().testTag("mainNavigation"), shape = pill,
            color = Color.Transparent, contentColor = colors.onSurface, shadowElevation = 5.dp) {
            DockDestinations(destinations.indexOfFirst { it.id == tab }, destinations.size,
                Modifier.background(colors.surfaceContainerLow.copy(alpha=.96f), pill).padding(horizontal = 8.dp, vertical = 2.dp)) {
                destinations.forEach { destination ->
                    val active = destination.id == tab
                    DockDestination(active, destination.title, { select(destination.id) },
                        Modifier.weight(1f).testTag("nav:${destination.id}")) { destination.Glyph(active) }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class MainActivity : ComponentActivity() {
    private companion object { var openedInProcess = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        val coldStart = !openedInProcess && savedInstanceState == null
        openedInProcess = true
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState); enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT))
        if (coldStart && android.os.Build.VERSION.SDK_INT >= 31) {
            // The app's first frame already contains the mark. Avoid a second system fade over it.
            splashScreen.setOnExitAnimationListener { it.remove() }
        }
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF)
        setContent {
            val model = viewModel<AppModel>()
            PocketTheme { Surface(Modifier.fillMaxSize()) { Pocket(model, coldStart) } }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable fun Pocket(model: AppModel, coldStart: Boolean = false) {
    val tv = isTelevision
    val browseSelection = remember { Array(destinations.size) { TvSelection() } }
    val s by model.state.collectAsStateWithLifecycle()
    val imeVisible=WindowInsets.isImeVisible
    val compact=windowSizeDp().height.value<500 || WindowInsets.ime.getBottom(LocalDensity.current)>0
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    DisposableEffect(app,model) {
        val callbacks = object : android.content.ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
            override fun onLowMemory() { model.trimMemory() }
            override fun onTrimMemory(level: Int) {
                // Hiding the window is routine. Keep the bounded poster cache warm for Back.
                if (level != android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) model.trimMemory()
            }
        }
        app.registerComponentCallbacks(callbacks)
        onDispose { app.unregisterComponentCallbacks(callbacks) }
    }
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle,model) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event ->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_START) model.refreshSourceAvailability()
            if(event==androidx.lifecycle.Lifecycle.Event.ON_START && !BuildConfig.DEBUG) model.checkUpdates()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val homeState=rememberSaveableStateHolder()
    val historyState=rememberSaveableStateHolder()
    var updatesOpen by rememberSaveable { mutableStateOf(false) }
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // Scope pending edits to the route, independently of the lazy list and bottom tabs.
    val accentDraft = if (settingsPage == SettingsPage.ACCENT) rememberAccentDraft() else null
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val historySearch=rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var focusSearch by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var liveOpen by rememberSaveable { mutableStateOf(false) }
    val liveSearch = rememberSaveable { mutableStateOf(false) }
    val recommendations=rememberSaveable { mutableStateOf(true) }
    var catalogQuery by rememberSaveable { mutableStateOf("") }
    var submittedQuery by rememberSaveable { mutableStateOf("") }
    val searchMode=searchOpen && submittedQuery.isNotEmpty()
    val resultSelection = remember(submittedQuery, searchOpen) { TvSelection() }
    val inCatalog=!recommendations.value && !searchMode
    val resultScroll=rememberSaveable(saver=HomeSearchScroll.Saver) { HomeSearchScroll() }
    val expansion = rememberSaveable(saver=PosterExpansion.Saver) { PosterExpansion() }
    fun search(text:String) {
        if(text.isBlank()) return
        resultScroll.reveal()
        query=text.take(100);submittedQuery=query;searchOpen=true;tab=0
        focusManager.clearFocus();keyboard?.hide();model.search(query)
    }
    fun searchAndRecord(title: String) {
        model.recordSearch(title)
        search(title)
    }
    fun submitSearch() = searchAndRecord(query)
    fun searchRecommendation(title:String) {
        if(title.isBlank()) return
        model.closeRecommendation()
        expansion.selected=null
        search(title)
    }
    var previousSourceQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceReturnTab by rememberSaveable { mutableIntStateOf(0) }
    fun searchDetailSources(title:String) {
        model.closeDetail()
        expansion.selected=null
        if (tab==0 && searchMode && submittedQuery==title) return
        if (previousSourceQuery==null) {
            previousSourceQuery=if(tab==0 && searchMode) submittedQuery else ""
            sourceReturnTab=tab
        }
        search(title)
    }
    fun closeSearch() {
        val previous=previousSourceQuery
        previousSourceQuery=null
        if (!previous.isNullOrEmpty()) {
            search(previous)
            return
        }
        if (previous!=null) tab=sourceReturnTab
        resultScroll.reveal()
        model.dismissSearch()
        homeState.removeState("search")
        if(inCatalog && s.catalogQuery.isNotEmpty()) {
            model.browseSources(s.catalogSourceKeys,s.catalogCategory,"",genres=s.catalogGenres)
        }
        searchOpen=false;focusSearch=false;query="";submittedQuery="";catalogQuery=""
        focusManager.clearFocus();keyboard?.hide()
    }
    fun openSearch() {
        resultScroll.reveal()
        focusSearch=true
        searchOpen=true
    }
    fun clearSubmittedSearch() {
        model.dismissSearch()
        query=""
        submittedQuery=""
        focusSearch=true
    }
    // Do not put token-bearing input into saved-instance-state or screen titles.
    var url by remember { mutableStateOf("") }
    var exportOpen by rememberSaveable { mutableStateOf(false) }
    var addingSubscription by remember { mutableStateOf(false) }
    var jsonDialog by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var returnToImport by rememberSaveable { mutableStateOf(false) }
    var newSubscription by remember { mutableStateOf<String?>(null) }
    var jsonText by remember { mutableStateOf("") }
    var fileTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    val jsonPicker=rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        val target=fileTargetId
        fileTargetId=null
        if(uri!=null) {
            val existing=target?.let { id -> model.state.value.saved.subscriptions.find { it.id==id } }
            if(target!=null && existing==null) model.message("订阅已删除") else model.importJsonFile(uri,existing)
        }
    }
    fun chooseJson(existing:Subscription?=null) {
        showLink=false
        fileTargetId=existing?.id
        try { jsonPicker.launch(arrayOf("*/*")) }
        catch(_:android.content.ActivityNotFoundException) { fileTargetId=null;model.reportImportError("未找到文件选择器，可使用粘贴 JSON",existing) }
    }
    if (addingSubscription && jsonDialog) GlassAlertDialog("粘贴 JSON", "导入",
        onDismissRequest = { model.cancelImport("new"); jsonDialog = false; model.clearImportFeedback() },
        onConfirm = { model.message(null); model.importJson(jsonText) },
        enabled = jsonText.isNotBlank() && "new" !in s.importing, editor = true) {
        Column(verticalArrangement=Arrangement.spacedBy(ActionGap)) {
            if (!WindowInsets.isImeVisible) Text("粘贴订阅配置，支持与链接导入相同的格式。最多 2 MiB。")
            OutlinedTextField(shape=MaterialTheme.shapes.medium,value=jsonText,onValueChange={ if(it.length<=JsonData.LIMIT) { jsonText=it;model.clearImportFeedback() } else model.reportImportError("JSON 内容超过 2 MiB 上限") },
                modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                    .testTag("subscriptionJsonInput"), label = { Text("JSON 内容") }, minLines = 5, maxLines = 10,
                enabled = "new" !in s.importing)
            if("new" in s.importing) LoadingStatus("正在导入…") else s.importError?.let { Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) }
        }
    }
    var deleteSubscriptionId by rememberSaveable { mutableStateOf<String?>(null) }
    var subscriptionId by rememberSaveable { mutableStateOf<String?>(null) }
    val activeSubscription by remember { derivedStateOf { s.saved.subscriptions.find { it.id == subscriptionId } } }
    val subscriptionListState = rememberLazyListState()
    val sourceListState = key(subscriptionId) { rememberLazyListState() }
    LaunchedEffect(s.loading, subscriptionId, activeSubscription == null) {
        if (!s.loading && activeSubscription == null) subscriptionId = null
    }
    fun openSubscriptions() {
        liveOpen = false
        liveSearch.value = false
        homeState.removeState("live")
        subscriptionId = null
        tab = 1
    }
    fun updateSubscription(sub: Subscription) {
        if (sub.isLocalJson) chooseJson(sub) else model.importSubscription(sub.url, sub)
    }
    var ruleSource by remember { mutableStateOf<Source?>(null) }
    var ruleText by remember { mutableStateOf("") }
    LaunchedEffect(tab,s.saved,s.playback?.sessionId) { if(tab == 3 && s.playback == null) model.refreshStorage() }
    LaunchedEffect(s.addedSubscriptionId) {
        s.addedSubscriptionId?.let { added ->
            newSubscription=added
            url=""; jsonText=""; showLink=false; addingSubscription=false; jsonDialog=false
            openSubscriptions()
            val index=s.saved.subscriptions.indexOfFirst { it.id==added }
            if(index>=0) subscriptionListState.scrollToItem(index+1)
            model.clearImportFeedback()
        }
    }
    fun openAddSubscription() {
        openSubscriptions()
        model.clearImportFeedback()
        addingSubscription=true
    }
    fun closeImport() {
        model.cancelImport("new")
        model.clearImportFeedback()
        showLink=false
        addingSubscription=false
    }
    fun backFromSettings() {
        if(returnToImport) {
            returnToImport=false
            settingsPage=null
            openAddSubscription()
        } else settingsPage=null
    }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(s.message) {
        s.message?.let { message ->
            snack.showSnackbar(message)
            if(model.state.value.message==message) model.message(null)
        }
    }
    LaunchedEffect(imeVisible) { if(imeVisible && searchOpen) resultScroll.reveal() }
    LaunchedEffect(tab) { if(tab==1) model.refreshSourceAvailability() }
    val selected = expansion.selected
    val recommendation = s.recommendPreview.takeUnless { searchMode }
    val cardVideo = recommendation ?: s.detailLoadingVideo ?: s.detail?.video
    val destinationKey = remember(cardVideo?.source?.key,cardVideo?.id) { cardVideo?.let { hash(it.probeKey()) } }
    val inline = selected != null && selected.destinationKey == destinationKey
    LaunchedEffect(cardVideo,s.playback) {
        if(cardVideo == null && s.playback == null) expansion.selected=null
    }
    val playback = s.playback
    val showingDiscovery = tab == 0 && playback == null && (inline || !s.detailLoading && s.detail == null) &&
        !searchMode && (!searchOpen || inCatalog)
    if (showingDiscovery && !s.loading && !s.loadFailed) {
        // Start the same request while the launch animation is still covering the screen.
        androidx.lifecycle.compose.LifecycleStartEffect(model) {
            model.discoveryForeground()
            onStopOrDispose {}
        }
    }
    val showingRecommendations = showingDiscovery && !inCatalog
    val awaitingRecommendations = showingRecommendations && !s.loadFailed && s.recommendPage == 0 && s.recommendError == null
    Box(Modifier.fillMaxSize().tvFocusRing()) {
    ColdLaunch(loading = s.loading, enabled = coldStart, waitingForFeed = awaitingRecommendations,
        waitForPosters = showingRecommendations && s.recommendations.isNotEmpty()) {
    // Read navigation state in this composition so the route host observes the visible page.
    val discoveryRoute = if (recommendations.value) "recommend" else "catalog"
    val routes = listOfNotNull(
        if (tab == 0) discoveryRoute else "tab:$tab",
        "search".takeIf { tab == 0 && searchOpen },
        "live".takeIf { tab == 1 && liveOpen },
        "live-search".takeIf { tab == 1 && liveOpen && liveSearch.value },
        "history-search".takeIf { tab == 2 && historySearch.value },
        activeSubscription?.takeIf { tab == 1 }?.let { "subscription:${it.id}" },
        settingsPage?.takeIf { tab == 3 }?.let { "settings:${it.name}" },
        "preview".takeIf { !inline && recommendation != null },
        "detail".takeIf { !inline && !s.directPlayback && (s.detail != null || s.detailLoading) },
        "playback".takeIf { playback != null }
    )
    CardRouteHost(routes, branch=tab, touchEnabled=!inline && !imeVisible, canCaptureParent=recommendation==null) {
    val motion=LocalCardReturn.current
    if(playback != null) {
        val playerState by remember { derivedStateOf(structuralEqualityPolicy()) { s.playerUiState() } }
        PlaybackScreen(playback, model,playerState)
        return@CardRouteHost
    }
    if(exportOpen) SourceExportSheet(model) { exportOpen=false }
    if(addingSubscription && !jsonDialog) HandleOnlySheet(onDismissRequest=::closeImport) {
        SheetFrame("添加订阅", ::closeImport) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(url,{url=it.take(4096);model.clearImportFeedback()},modifier=Modifier.fillMaxWidth().testTag("subscriptionInput"),label={Text("粘贴订阅链接")},singleLine=true,shape=MaterialTheme.shapes.medium,visualTransformation=if(showLink) androidx.compose.ui.text.input.VisualTransformation.None else MaskSubscriptionAddress,
                    isError=s.importError!=null, keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri))
                if(url.isNotEmpty()) GlassTextButton(onClick={showLink=!showLink}) { Text(if(showLink) "隐藏链接" else "显示链接") }
                s.importError?.let { problem ->
                    Text(problem, color=MaterialTheme.colorScheme.error)
                    if(url.trim().startsWith("http://",true) && !s.saved.allowHttp) GlassTextButton(onClick={
                        addingSubscription=false; showLink=false; returnToImport=true; tab=3; settingsPage=SettingsPage.NETWORK
                    }) { Text("前往播放与网络") }
                }
                GlassButton(colors=accentActionColors(),onClick={model.importSubscription(url)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),enabled=url.isNotBlank() && "new" !in s.importing) {
                    if("new" in s.importing) LoadingStatus("正在导入…") else {
                        Icon(painterResource(R.drawable.ic_add),null,Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("添加订阅")
                    }
                }
                if ("new" in s.importing) GlassTextButton(onClick = { model.cancelImport("new") }) { Text("取消导入") }
                SheetSection("从 JSON 导入", "文件上限 2 MiB")
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stack = maxWidth < 252.dp * LocalDensity.current.fontScale
                    FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (stack) 1 else 2,
                        horizontalArrangement = Arrangement.spacedBy(ActionGap), verticalArrangement = Arrangement.spacedBy(ActionGap)) {
                        GlassButton(onClick = { chooseJson() }, enabled = "new" !in s.importing, modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(8.dp)) { Text("选择 JSON 文件") }
                        GlassButton(onClick = { showLink = false; model.clearImportFeedback(); jsonDialog = true },
                            enabled = "new" !in s.importing, modifier = Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) { Text("粘贴 JSON") }
                    }
                }
            }
        }
    }
    if(updatesOpen) UpdateDialog(s,model) { updatesOpen=false }
    CardBackHandler(!inline && (s.detail != null || s.detailLoading || searchOpen || tab!=0)) {
        when {
            s.detail!=null || s.detailLoading -> model.closeDetail()
            tab==1 && liveOpen -> openSubscriptions()
            tab==1 && activeSubscription!=null -> subscriptionId=null
            tab==3 && settingsPage!=null -> backFromSettings()
            tab!=0 -> tab=0
            else -> closeSearch()
        }
    }
    val searchHeaderVisible=tab==0 && searchOpen && (inline || (s.detail==null && !s.detailLoading))
    val searchConnection=rememberSearchScrollConnection(resultScroll,!tv && searchHeaderVisible && !imeVisible && searchMode && s.results.isNotEmpty())
    val window = windowSizeDp()
    val splitDetail = window.width >= 840.dp && !tv
    val shortLandscape = window.width >= 580.dp && window.height < 480.dp
    val rail = tv || splitDetail || shortLandscape
    if(!inline && recommendation!=null) { RecommendationPreview(s,model,::searchRecommendation);return@CardRouteHost }
    fun selectDestination(index:Int) {
        if (!tv) focusManager.clearFocus()
        if (imeVisible) keyboard?.hide()
        if (returnToImport && index!=3) {
            returnToImport=false
            settingsPage=null
        }
        previousSourceQuery=null
        // Returning from another tab may restore a scrolled list with its search bar off screen.
        if (index == 0 && searchOpen) resultScroll.reveal()
        if (index == 1 && tab == 1 && liveOpen) openSubscriptions()
        tab=index
        model.closeDetail()
    }
    val showDock = !rail && !imeVisible && (inline || (s.detail==null && !s.detailLoading))
    val artworkGlow = remember { mutableStateOf<ArtworkGlow?>(null) }
    CompositionLocalProvider(LocalPosterExpansion provides expansion.takeUnless { tv }, LocalArtworkGlow provides artworkGlow,
        LocalTvSelection provides if (!tv) null else if (searchMode && tab == 0) resultSelection else browseSelection[tab]) {
    Box(if(inline) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
    if (showingRecommendations) ArtworkLight(artworkGlow, Modifier.matchParentSize())
    val shortcut = if (tv && showingDiscovery) Modifier.tvSearchShortcut(::openSearch) else Modifier
    Scaffold(modifier=Modifier.fillMaxSize().nestedScroll(searchConnection).then(shortcut),
        containerColor=if (showingRecommendations) Color.Transparent else MaterialTheme.colorScheme.background,
        contentColor=MaterialTheme.colorScheme.onBackground,
        topBar = {
            if(searchHeaderVisible || (tab==0 && splitDetail && searchMode)) {
                fun browseQuery(value:String) {
                    catalogQuery=value;focusManager.clearFocus();keyboard?.hide()
                    model.browseSources(s.catalogSourceKeys,s.catalogCategory,value.trim(),genres=s.catalogGenres)
                }
                CollapsingHomeSearch(resultScroll) {
                    Column {
                    if (inCatalog) Text("当前片库",
                        modifier=Modifier.padding(horizontal=PageGutter),style=MaterialTheme.typography.labelMedium,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    SearchHeader(back={ motion.commit { closeSearch() } },
                        backLabel=if (inCatalog) "返回分类" else "返回推荐") {
                        HomeSearchBar(
                            query=if (inCatalog) catalogQuery else query,
                            onQuery={ text ->
                                val value=text.take(100)
                                when {
                                    inCatalog -> catalogQuery=value
                                    value.isEmpty() && searchMode -> clearSubmittedSearch()
                                    else -> query=value
                                }
                            },
                            searchMode=searchMode,
                            submit={
                                when {
                                    inCatalog -> browseQuery(catalogQuery)
                                    else -> submitSearch()
                                }
                            },
                            clear={
                                when {
                                    inCatalog -> browseQuery("")
                                    else -> clearSubmittedSearch()
                                }
                            },
                            placeholder=when {
                                inCatalog -> if(s.catalogSourceKeys.isEmpty()) "搜索所有来源" else "搜索所选来源"
                                else -> "搜索影片、剧集或频道"
                            },
                            clearLabel=if (inCatalog) "清空分类关键词" else "清除输入",
                            allowEmpty=inCatalog,focusOnOpen=focusSearch,onFocused={focusSearch=false},
                            cancelSearch=if(searchMode && s.searching) model::cancelSearch else null)
                    }
                    }
                }
            }
            else Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars))
        },
        bottomBar = { if (showDock) PhoneDock(tab, ::selectDestination) },
        snackbarHost = { SnackbarHost(snack) }
    ) { padding ->
        val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
        val viewport = if(showDock) PaddingValues(start=padding.calculateStartPadding(direction),end=padding.calculateEndPadding(direction),top=padding.calculateTopPadding()) else padding
        androidx.compose.runtime.CompositionLocalProvider(LocalDockInset provides if(showDock) padding.calculateBottomPadding() else 0.dp) {
        Row(Modifier.padding(viewport).consumeWindowInsets(padding).fillMaxSize().imePadding()) {
        if(rail) NavigationRail(containerColor=MaterialTheme.colorScheme.background,windowInsets=WindowInsets(0,0,0,0),modifier=Modifier.testTag("mainNavigation")) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!shortLandscape) Spacer(Modifier.height(24.dp))
                destinations.forEach { destination ->
                    val active = tab == destination.id
                    PocketNavigationItem(active, destination.title, { selectDestination(destination.id) },
                        Modifier.padding(horizontal = 8.dp, vertical = if (shortLandscape) 0.dp else 4.dp).width(64.dp).testTag("nav:${destination.id}"), compact=shortLandscape) {
                        destination.Glyph(active)
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxSize()) {
            if(s.loadFailed) { Text("本地数据损坏，已停止读写以保留原文件。可在系统应用设置清除数据后重新导入。",Modifier.padding(24.dp)); return@Box }
            if(s.loading) { PageLoading("正在读取本地数据…", Modifier.padding(bottom=LocalDockInset.current)); return@Box }
            val detail = s.detail
            val loadingVideo = s.detailLoadingVideo
            if(!inline && (detail != null || loadingVideo != null)) {
                val detailPane: @Composable () -> Unit = {
                    if(detail != null) DetailScreen(detail,model,::searchDetailSources)
                    else if(loadingVideo != null) PendingDetail(loadingVideo,model) { motion.commit(model::closeDetail) }
                }
                if(splitDetail && searchMode) Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(.38f)) {
                        SearchResultsScreen(s, model, submittedQuery, compact, ::clearSubmittedSearch, ::openSubscriptions,
                            addSubscription = ::openAddSubscription, retrySearch = ::submitSearch)
                    }
                    Box(Modifier.weight(.62f)) { detailPane() }
                } else detailPane()
            } else when(tab) {
                0 -> homeState.SaveableStateProvider(if(searchOpen) "search" else "recommendations") {
                    when {
                        searchMode -> key(submittedQuery) {
                            SearchResultsScreen(s, model, submittedQuery, compact, ::clearSubmittedSearch, ::openSubscriptions,
                                addSubscription = ::openAddSubscription, searchBar = resultScroll, trialVisible = !inline,
                                searchSuggestion = ::searchAndRecord, retrySearch = ::submitSearch)
                        }
                        searchOpen && !inCatalog -> SearchLanding(s,query,model.posters,::searchAndRecord)
                        else -> DiscoverScreen(s,model,::openAddSubscription,::search,recommendations,catalogQuery,
                            manageSources=::openSubscriptions,onOpenSearch=::openSearch,showHeader=!searchOpen,trialVisible=!inline)
                    }
                }
                3 -> SettingsScreen(s,model,settingsPage,{if(it==null) backFromSettings() else settingsPage=it},{
                    updatesOpen = true
                    if (!model.updater.state.value.busy) model.checkUpdates(force = true)
                },
                    { source -> ruleSource=source;ruleText=s.saved.adRules[source.key].orEmpty().joinToString("\n") }, accentDraft)
                1 -> if (liveOpen) {
                    homeState.SaveableStateProvider("live") {
                        LiveDirectory(s, model, liveSearch, ::openSubscriptions, ::openAddSubscription) { term ->
                            previousSourceQuery = ""
                            sourceReturnTab = 1
                            search(term)
                        }
                    }
                } else if (activeSubscription == null) {
                    SubscriptionList(s, subscriptionListState, onOpen = { subscriptionId = it.id }, onLive = { liveOpen = true },
                        onAdd = ::openAddSubscription, addedId = newSubscription, onExport = { exportOpen = true }, canShare = model.verifiedSources().isNotEmpty(),
                        onUpdate = ::updateSubscription, onCancel = model::cancelImport, onDelete = { deleteSubscriptionId = it.id })
                } else key(subscriptionId) {
                    val subscription = checkNotNull(activeSubscription)
                    val returnMotion = LocalCardReturn.current
                    SubscriptionDetail(subscription, s, sourceListState,
                        onBack = { returnMotion.commit { subscriptionId = null } },
                        onUpdate = { updateSubscription(subscription) }, onCancel = { model.cancelImport(subscription.id) },
                        onDelete = { deleteSubscriptionId = subscription.id }, onToggle = model::toggle)
                }
                2 -> historyState.SaveableStateProvider("history") { HistoryScreen(s.saved.history,model::resume,model::removeHistoryGroup,model::clearHistory,model,historySearch) }
            }
        }
    }
    }
    } // Bounded content
    } // Browsing surface
    if(inline) key(selected) {
        val isRecommendation=recommendation!=null
        val detail=s.detail
        val loadingVideo=s.detailLoadingVideo
        ExpandedPosterCard(selected,onClose={
            if(isRecommendation) model.closeRecommendation() else model.closeDetail()
        }) {
            when {
                isRecommendation -> RecommendationPreview(s,model,::searchRecommendation)
                detail!=null -> DetailScreen(detail,model,::searchDetailSources)
                loadingVideo!=null -> PendingDetail(loadingVideo,model,checkNotNull(LocalPosterClose.current))
            }
        }
    }
    } // Poster expansion
    ruleSource?.let { source ->
        GlassAlertDialog("当前源的广告精确路径", "保存", { ruleSource = null }, {
            model.adPaths(source, ruleText)
            ruleSource = null
        }, editor = true) {
            if (!WindowInsets.isImeVisible) {
                Text("每行一个完整路径，不填域名或查询参数。补充自动识别规则，请仅添加你确认的广告路径。")
                Spacer(Modifier.height(12.dp))
            }
            OutlinedTextField(shape = MaterialTheme.shapes.medium, value = ruleText, onValueChange = { ruleText = it.take(16416) },
                label = { Text("广告路径") }, modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                minLines = 3, maxLines = 7)
        }
    }
    deleteSubscriptionId?.let { id ->
        val target = s.saved.subscriptions.find { it.id == id }
        if (target != null) {
            GlassAlertDialog("删除此订阅？", "删除", { deleteSubscriptionId = null },
                { model.delete(id); deleteSubscriptionId = null }, destructive = true) {
                Text("将移除「${target.name}」及其来源。")
            }
        } else if (!s.loading) {
            LaunchedEffect(id) { deleteSubscriptionId = null }
        }
    }
    } // CardRouteHost
    } // ColdLaunch
    }
}
