package app.anashot.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.anashot.*
import app.anashot.api.ChannelProvider
import app.anashot.api.ChannelsOnly
import app.anashot.api.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class DesktopTab { MATCHES, CHANNELS, EXPLORE, REPLAYS, SETTINGS }

private const val DRAMA_LIVE_ID = "dramalive"

internal fun providerSortRank(id: String): Int = when (id) {
    "yacine" -> 0
    "oscar" -> 1
    "genraltv" -> 2
    else -> 3
}

private data class DesktopLastPlayed(
    val title: String,
    val subtitle: String,
    val broadcasts: List<Broadcast>,
    val preferred: Broadcast
)

@Composable
internal fun DesktopApp(
    ownerWindow: java.awt.Window,
    settingsStore: DesktopSettingsStore,
    runtime: DesktopProviderRuntime,
    player: DesktopMpvPlayer,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onPlaybackActiveChanged: (Boolean) -> Unit,
    onRequestExit: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val feedCache = remember { LocalFeedCache(DesktopPaths.cacheDir) }
    val appUpdateState by DesktopAppUpdater.state.collectAsState()

    var settings by remember { mutableStateOf(settingsStore.load()) }
    var tab by remember { mutableStateOf(DesktopTab.MATCHES) }
    var report by remember { mutableStateOf(DesktopProviderReport("Loading...", emptyList())) }
    var scheduleState by remember { mutableStateOf(ScheduleState()) }
    var stations by remember { mutableStateOf<List<Station>>(emptyList()) }
    var channelsLoading by remember { mutableStateOf(false) }
    var sofaEvents by remember { mutableStateOf<List<SofascoreEvent>>(emptyList()) }
    var espnEvents by remember { mutableStateOf<List<EspnScoreboardEvent>>(emptyList()) }
    var matchFilter by remember { mutableStateOf(FeedFilter.ALL) }
    var dayOffset by remember { mutableStateOf(0) }
    var channelFilter by remember { mutableStateOf<ChannelFilter>(ChannelFilter.BeinSports) }
    var searchQuery by remember { mutableStateOf("") }
    var replayRefreshNonce by remember { mutableStateOf(0) }
    var checkingUpdates by remember { mutableStateOf(false) }

    var matchCenterTarget by remember {
        mutableStateOf<Triple<Fixture, SofascoreEvent?, EspnScoreboardEvent?>?>(null)
    }
    var exploreStack by remember { mutableStateOf<List<ExploreDestination>>(emptyList()) }
    var activePlayback by remember { mutableStateOf<ActivePlaybackSession?>(null) }
    var lastPlayed by remember { mutableStateOf<DesktopLastPlayed?>(null) }
    var activeQueue by remember { mutableStateOf<PlaybackQueue?>(null) }
    var resolveJob by remember { mutableStateOf<Job?>(null) }

    fun updateSettings(transform: (DesktopSettings) -> DesktopSettings) {
        val next = transform(settings)
        settings = next
        settingsStore.save(next)
    }

    val activeSources = remember(report.installed, settings.disabledProviders) {
        report.installed
            .filterNot { it.entry.id in settings.disabledProviders }
            .sortedWith(compareBy<Installed> { providerSortRank(it.entry.id) }.thenBy { it.entry.name.lowercase() })
    }

    val scheduleSources = remember(activeSources, settings.scheduleSource) {
        if (settings.scheduleSource == "all" || settings.scheduleSource == SOFASCORE_SCHEDULE_ID) activeSources
        else activeSources.filter { it.entry.id == settings.scheduleSource }.ifEmpty { activeSources }
    }

    fun loadFeeds() {
        val currentSources = activeSources
        val currentSched = scheduleSources
        if (currentSources.isEmpty()) return
        scope.launch {
            refreshMatches(currentSched, cache = feedCache) { state ->
                scheduleState = state
            }
        }
        scope.launch {
            channelsLoading = true
            val now = System.currentTimeMillis()
            val channelProviders = currentSources.filter { it.provider is ChannelProvider }
            val byProvider = linkedMapOf<String, List<Station>>()

            // 1. Immediately publish cached channels (<50ms) so the Channels screen is never blank on startup
            val cachedMap = withContext(Dispatchers.IO) {
                val m = linkedMapOf<String, List<Station>>()
                for (src in channelProviders) {
                    val cached = feedCache.loadChannels(src.entry.id, src.entry.version, now)
                    if (!cached.isNullOrEmpty()) {
                        m[src.entry.id] = cached.map { ch -> Station(src, ch, matchChannelKey(ch.name)) }
                    }
                }
                m
            }
            if (cachedMap.isNotEmpty()) {
                byProvider.putAll(cachedMap)
                stations = channelProviders.flatMap { byProvider[it.entry.id].orEmpty() }
            }

            // 2. Refresh all providers in parallel and update UI incrementally as each finishes
            val jobs = channelProviders.map { src ->
                launch {
                    val chProvider = src.provider as ChannelProvider
                    val liveList = withContext(Dispatchers.IO) {
                        runCatching { chProvider.listChannels() }.getOrNull()
                    }
                    if (!liveList.isNullOrEmpty()) {
                        if (src.entry.id != DRAMA_LIVE_ID) {
                            withContext(Dispatchers.IO) {
                                feedCache.saveChannels(src.entry.id, src.entry.version, liveList, System.currentTimeMillis())
                            }
                        }
                        val builtStations = withContext(Dispatchers.Default) {
                            liveList.map { ch -> Station(src, ch, matchChannelKey(ch.name)) }
                        }
                        byProvider[src.entry.id] = builtStations
                        stations = channelProviders.flatMap { byProvider[it.entry.id].orEmpty() }
                    }
                }
            }
            jobs.forEach { it.join() }
            channelsLoading = false
        }
        scope.launch {
            val win = dayWindowOffset(System.currentTimeMillis(), dayOffset)
            val freshSofa = SofascoreClient.getTodayEvents(window = win, force = false)
            if (freshSofa.isNotEmpty()) {
                sofaEvents = freshSofa
                val chs = SofascoreClient.prefetchBroadcastChannels(freshSofa)
                if (chs.isNotEmpty()) {
                    sofaEvents = freshSofa.map { ev ->
                        val ch = chs[ev.eventId]
                        if (ch != null && ev.broadcastChannel == null) ev.copy(broadcastChannel = ch) else ev
                    }
                }
            } else if (dayOffset == 0) {
                espnEvents = EspnClient.getTodayScoreboard(force = false)
            }
        }
    }

    LaunchedEffect(dayOffset) {
        if (dayOffset != 0) sofaEvents = emptyList()
        val win = dayWindowOffset(System.currentTimeMillis(), dayOffset)
        val freshSofa = SofascoreClient.getTodayEvents(window = win, force = false)
        if (freshSofa.isNotEmpty()) {
            sofaEvents = freshSofa
            val chs = SofascoreClient.prefetchBroadcastChannels(freshSofa)
            if (chs.isNotEmpty()) {
                sofaEvents = freshSofa.map { ev ->
                    val ch = chs[ev.eventId]
                    if (ch != null && ev.broadcastChannel == null) ev.copy(broadcastChannel = ch) else ev
                }
            }
        }
    }

    fun runCatalogCheck(manual: Boolean) {
        if (checkingUpdates) return
        checkingUpdates = true
        scope.launch {
            val res = withContext(Dispatchers.IO) { runtime.refresh() }
            report = res
            updateSettings { it.copy(lastCatalogCheckMs = System.currentTimeMillis()) }
            if (manual) {
                DesktopAppUpdater.checkForUpdate(manual = true)
                updateSettings { it.copy(lastAppUpdateCheckMs = System.currentTimeMillis()) }
            }
            checkingUpdates = false
            if (res.updated || manual) loadFeeds()
        }
    }

    // Cold startup: restore providers + check catalog & desktop app updates on startup / every 6h
    LaunchedEffect(Unit) {
        val restored = withContext(Dispatchers.IO) { runtime.restore() }
        report = restored
        val now = System.currentTimeMillis()
        if (restored.installed.isEmpty() || now - settings.lastCatalogCheckMs >= DesktopProviderRuntime.REFRESH_INTERVAL_MS) {
            runCatalogCheck(manual = false)
        }
        if (now - settings.lastAppUpdateCheckMs >= DesktopAppUpdater.CHECK_INTERVAL_MS) {
            DesktopAppUpdater.checkForUpdate(manual = false)
            updateSettings { it.copy(lastAppUpdateCheckMs = System.currentTimeMillis()) }
        }
    }

    LaunchedEffect(activeSources, settings.scheduleSource) {
        if (activeSources.isNotEmpty()) {
            loadFeeds()
        }
    }

    // Smart state-based diff-only match refresh:
    // - Live match or kickoff within 10 min -> poll every 60s
    // - No live matches -> sleep until 10 min before next kickoff (max 15 min)
    // - Never overwrite screen with empty/cache states; only update when fixtures actually changed
    LaunchedEffect(activeSources, settings.scheduleSource) {
        while (true) {
            val now = System.currentTimeMillis()
            val curFixtures = scheduleState.fixtures
            val hasLive = curFixtures.any { it.live }
            val nextKickoff = curFixtures
                .mapNotNull { it.match.kickoffUtc }
                .filter { it > now }
                .minOrNull()
            val waitMs = when {
                hasLive -> 60_000L
                nextKickoff != null -> (nextKickoff - now - 10 * 60_000L).coerceIn(60_000L, 15 * 60_000L)
                else -> 15 * 60_000L
            }
            delay(waitMs)
            if (activeSources.isNotEmpty() && activePlayback == null) {
                refreshMatches(scheduleSources, cache = null) { next ->
                    if (next.complete && next.fixtures.isNotEmpty() && next.fixtures != scheduleState.fixtures) {
                        scheduleState = next
                    }
                }
            }
        }
    }

    LaunchedEffect(scheduleState.fixtures, sofaEvents.isNotEmpty()) {
        while (true) {
            delay(60_000L)
            val hasLive = scheduleState.fixtures.any { it.live } || sofaEvents.any { it.live }
            if (hasLive && activePlayback == null) {
                val liveSofa = SofascoreClient.getLiveEvents(force = true)
                if (liveSofa.isNotEmpty()) {
                    val liveById = liveSofa.associateBy { it.eventId }
                    val updated = sofaEvents.map { prev ->
                        val fresh = liveById[prev.eventId] ?: return@map prev
                        fresh.copy(
                            venueName = fresh.venueName ?: prev.venueName,
                            venueNameAr = fresh.venueNameAr ?: prev.venueNameAr,
                            cityName = fresh.cityName ?: prev.cityName,
                            broadcastChannel = fresh.broadcastChannel ?: prev.broadcastChannel
                        )
                    }
                    val seen = updated.map { it.eventId }.toSet()
                    sofaEvents = updated + liveSofa.filterNot { it.eventId in seen }
                } else if (sofaEvents.isEmpty()) {
                    espnEvents = EspnClient.getTodayScoreboard(force = false)
                }
            }
        }
    }

    fun startStreamFromQueue(queue: PlaybackQueue, title: String, subtitle: String, allBroadcasts: List<Broadcast>, failure: Failure?) {
        resolveJob?.cancel()
        resolveJob = scope.launch {
            var lastResolved = emptyList<app.anashot.api.Stream>()
            val sel = queue.next(failure) { b ->
                val list = providerCall(15_000L) { b.source.provider.resolve(b.ref) }.orEmpty()
                if (list.isNotEmpty()) lastResolved = list
                list
            }
            if (sel == null) {
                activePlayback = activePlayback?.copy(
                    statusText = if (settings.arabic) "تعذر تشغيل جميع المصادر" else "All stream mirrors failed"
                )
                return@launch
            }
            val streamsForSession = if (lastResolved.isNotEmpty()) lastResolved else activePlayback?.resolvedStreams.orEmpty()
            activePlayback = ActivePlaybackSession(
                title = title,
                subtitle = "$subtitle · ${sel.broadcast.source.entry.name}",
                broadcasts = allBroadcasts,
                activeBroadcast = sel.broadcast,
                resolvedStreams = streamsForSession,
                activeStream = sel.stream,
                statusText = null
            )
            onPlaybackActiveChanged(true)
            player.playStream(sel.stream.url, sel.stream.headers, sel.stream.format)
        }
    }

    // Wire automatic PlaybackQueue mirror failover when a stream stalls or fails
    DisposableEffect(player) {
        player.onStreamFailed = { reason ->
            scope.launch {
                val q = activeQueue ?: return@launch
                val cur = activePlayback ?: return@launch
                activePlayback = cur.copy(
                    statusText = if (settings.arabic) "جاري تجربة مصدر بديل..." else "Switching stream mirror ($reason)..."
                )
                startStreamFromQueue(
                    q,
                    cur.title,
                    cur.subtitle.substringBefore(" ·"),
                    cur.broadcasts,
                    Failure.TEMPORARY
                )
            }
        }
        onDispose { player.onStreamFailed = null }
    }

    fun openBroadcasts(title: String, subtitle: String, broadcasts: List<Broadcast>, preferred: Broadcast = broadcasts.first()) {
        if (broadcasts.isEmpty()) return
        lastPlayed = DesktopLastPlayed(title, subtitle, broadcasts, preferred)
        val q = PlaybackQueue(broadcasts, preferred, Variant(null, null))
        activeQueue = q
        activePlayback = ActivePlaybackSession(
            title = title,
            subtitle = subtitle,
            broadcasts = broadcasts,
            activeBroadcast = preferred,
            statusText = if (settings.arabic) "جاري تحميل البث..." else "Resolving stream..."
        )
        onPlaybackActiveChanged(true)
        startStreamFromQueue(q, title, subtitle, broadcasts, null)
    }

    fun closePlayer() {
        resolveJob?.cancel()
        player.stop()
        activePlayback = null
        activeQueue = null
        onPlaybackActiveChanged(false)
    }

    val stationsByKey by produceState<Map<String, List<Station>>>(emptyMap(), stations) {
        value = withContext(Dispatchers.Default) { indexStationsByKey(stations) }
    }

    // Enrich fixtures off-main-thread with Sofascore + O(1) station index + ESPN fallback
    val enrichedFixtures by produceState<List<Triple<Fixture, SofascoreEvent?, EspnScoreboardEvent?>>>(
        initialValue = emptyList(),
        scheduleState.fixtures,
        stationsByKey,
        sofaEvents,
        espnEvents,
        settings.scheduleSource,
        dayOffset,
        matchFilter
    ) {
        value = withContext(Dispatchers.Default) {
            val nowMs = System.currentTimeMillis()
            val providerBase = if (dayOffset == 0) scheduleState.fixtures else emptyList()
            val providerEnriched = providerBase.map { fx ->
                val sofa = SofascoreMatcher.matchFixture(fx, sofaEvents)
                if (sofa != null) {
                    SofascoreMatcher.enrichFixtureWithSofascore(fx, sofa, nowMs)
                } else {
                    val espn = EspnMatchMatcher.matchFixture(fx, espnEvents)
                    EspnMatchMatcher.enrichFixtureWithEspn(fx, espn)
                }
            }
            val includeFinished = dayOffset < 0 || matchFilter == FeedFilter.FINISHED
            val selected = SofascoreMatcher.resolveScheduleWithSofascore(
                enrichedProviderFixtures = providerEnriched,
                sofascoreEvents = sofaEvents,
                preferredSourceId = if (dayOffset != 0) SOFASCORE_SCHEDULE_ID else settings.scheduleSource,
                window = dayWindowOffset(nowMs, dayOffset),
                nowMs = nowMs,
                includeFinished = includeFinished
            ).fixtures
            selected.map { fx ->
                val withCh = if (stationsByKey.isNotEmpty()) enrichFixtureWithStationIndex(fx, stationsByKey) else fx
                val sofa = SofascoreMatcher.matchFixture(withCh, sofaEvents)
                val espn = if (sofa == null) EspnMatchMatcher.matchFixture(withCh, espnEvents) else null
                Triple(withCh, sofa, espn)
            }
        }
    }

    val liveCount = remember(enrichedFixtures) { enrichedFixtures.count { it.first.live } }
    val layoutDir = if (settings.arabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
        Box(Modifier.fillMaxSize().background(Navy)) {
            Row(Modifier.fillMaxSize()) {
                // Left Navigation Rail
                Column(
                    Modifier
                        .width(220.dp)
                        .fillMaxHeight()
                        .background(Panel)
                        .border(BorderStroke(1.dp, White.copy(alpha = 0.06f)))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DesktopBrand()
                        Spacer(Modifier.height(14.dp))
                        NavRailItem(
                            icon = DesktopIcons.Matches,
                            label = if (settings.arabic) "المباريات" else "Matches",
                            badge = if (liveCount > 0) "$liveCount" else null,
                            selected = tab == DesktopTab.MATCHES,
                            onClick = { tab = DesktopTab.MATCHES }
                        )
                        NavRailItem(
                            icon = DesktopIcons.Tv,
                            label = if (settings.arabic) "القنوات" else "Channels",
                            badge = null,
                            selected = tab == DesktopTab.CHANNELS,
                            onClick = { tab = DesktopTab.CHANNELS }
                        )
                        NavRailItem(
                            icon = DesktopIcons.Explore,
                            label = if (settings.arabic) "استكشف" else "Explore",
                            badge = null,
                            selected = tab == DesktopTab.EXPLORE,
                            onClick = { tab = DesktopTab.EXPLORE }
                        )
                        NavRailItem(
                            icon = DesktopIcons.Replays,
                            label = if (settings.arabic) "الأرشيف" else "Replays",
                            badge = null,
                            selected = tab == DesktopTab.REPLAYS,
                            onClick = { tab = DesktopTab.REPLAYS }
                        )
                        NavRailItem(
                            icon = Icons.Rounded.Settings,
                            label = if (settings.arabic) "الإعدادات" else "Settings",
                            badge = if (appUpdateState is DesktopAppUpdateState.Available) "NEW" else null,
                            selected = tab == DesktopTab.SETTINGS,
                            onClick = { tab = DesktopTab.SETTINGS }
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = White.copy(alpha = 0.06f),
                            modifier = Modifier.fillMaxWidth().clickable {
                                replayRefreshNonce++
                                loadFeeds()
                            }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Lime, modifier = Modifier.size(18.dp))
                                DesktopLabel(if (settings.arabic) "تحديث البث" else "Refresh Feeds", 13, White, FontWeight.SemiBold)
                            }
                        }
                        DesktopLabel(
                            "AnaShot Desktop v${DesktopBuildConfig.VERSION_NAME}",
                            11,
                            Dim
                        )
                    }
                }

                // Main Content Area
                Box(Modifier.weight(1f).fillMaxHeight().padding(22.dp)) {
                    when (tab) {
                        DesktopTab.MATCHES -> DesktopMatchesView(
                            items = enrichedFixtures,
                            lastPlayed = lastPlayed,
                            filter = matchFilter,
                            dayOffset = dayOffset,
                            search = searchQuery,
                            arabic = settings.arabic,
                            loading = scheduleState.waiting && enrichedFixtures.isEmpty() && sofaEvents.isEmpty(),
                            onFilterChange = { matchFilter = it },
                            onDayOffsetChange = { nextDay ->
                                dayOffset = nextDay
                                matchFilter = if (nextDay < 0) FeedFilter.FINISHED else FeedFilter.ALL
                            },
                            onSearchChange = { searchQuery = it },
                            onResumeLast = { lp -> openBroadcasts(lp.title, lp.subtitle, lp.broadcasts, lp.preferred) },
                            onWatch = { fx ->
                                if (fx.broadcasts.isNotEmpty()) {
                                    openBroadcasts(
                                        title = "${fx.home(settings.arabic)} vs ${fx.away(settings.arabic)}",
                                        subtitle = fx.league(settings.arabic),
                                        broadcasts = fx.broadcasts
                                    )
                                }
                            },
                            onStats = { fx, sofa, espn -> matchCenterTarget = Triple(fx, sofa, espn) }
                        )

                        DesktopTab.CHANNELS -> DesktopChannelsView(
                            stations = stations,
                            stationsByKey = stationsByKey,
                            loading = channelsLoading && stations.isEmpty(),
                            fixtures = enrichedFixtures.map { it.first },
                            providers = activeSources,
                            filter = channelFilter,
                            search = searchQuery,
                            pinnedKeys = settings.pinnedChannels,
                            arabic = settings.arabic,
                            onFilterChange = { channelFilter = it },
                            onSearchChange = { searchQuery = it },
                            onTogglePin = { key ->
                                updateSettings { cur ->
                                    val next = cur.pinnedChannels.toMutableSet()
                                    if (!next.add(key)) next.remove(key)
                                    cur.copy(pinnedChannels = next)
                                }
                            },
                            onWatch = { ch ->
                                val orderedStations = if (ch.preferredProviderId != null) {
                                    val primary = ch.stations.filter { it.source.entry.id == ch.preferredProviderId }
                                    val others = ch.stations.filter { it.source.entry.id != ch.preferredProviderId }
                                    primary + others
                                } else {
                                    ch.stations
                                }
                                val broadcasts = orderedStations.map { st ->
                                    Broadcast(st.source, st.channel.ref, st.channel.name, st.qualityLabel, st.qualityRank)
                                }
                                if (broadcasts.isNotEmpty()) {
                                    openBroadcasts(
                                        title = ch.name,
                                        subtitle = ch.group,
                                        broadcasts = broadcasts
                                    )
                                }
                            }
                        )

                        DesktopTab.EXPLORE -> DesktopExploreView(
                            externalSearch = "",
                            stations = stations,
                            stationsByKey = stationsByKey,
                            arabic = settings.arabic,
                            onOpenDestination = { dest -> exploreStack = (exploreStack + dest).takeLast(12) },
                            onWatchChannel = { ch ->
                                val broadcasts = ch.stations.map { st ->
                                    Broadcast(st.source, st.channel.ref, st.channel.name, st.qualityLabel, st.qualityRank)
                                }
                                if (broadcasts.isNotEmpty()) {
                                    openBroadcasts(ch.name, ch.group, broadcasts)
                                }
                            },
                            onSearchReplays = { q ->
                                searchQuery = FootArchivesParser.toFootArchivesSearchQuery(q).ifBlank { q }
                                tab = DesktopTab.REPLAYS
                            }
                        )

                        DesktopTab.REPLAYS -> DesktopReplaysView(
                            search = searchQuery,
                            sofaEvents = sofaEvents,
                            arabic = settings.arabic,
                            refreshNonce = replayRefreshNonce,
                            onSearchChange = { searchQuery = it },
                            onPlayDirect = { title, subtitle, broadcasts, preferred ->
                                openBroadcasts(
                                    title = title,
                                    subtitle = subtitle,
                                    broadcasts = broadcasts,
                                    preferred = preferred
                                )
                            }
                        )

                        DesktopTab.SETTINGS -> DesktopSettingsView(
                            settings = settings,
                            report = report,
                            playerState = player.state.collectAsState().value,
                            appUpdateState = appUpdateState,
                            checkingUpdates = checkingUpdates,
                            onToggleArabic = { ar -> updateSettings { it.copy(arabic = ar) } },
                            onScheduleSourceChange = { src -> updateSettings { it.copy(scheduleSource = src) } },
                            onToggleProvider = { id, enabled ->
                                updateSettings { cur ->
                                    val next = cur.disabledProviders.toMutableSet()
                                    if (enabled) next.remove(id) else next.add(id)
                                    cur.copy(disabledProviders = next)
                                }
                            },
                            onCheckUpdates = { runCatalogCheck(manual = true) },
                            onInstallAppUpdate = { rel ->
                                scope.launch {
                                    DesktopAppUpdater.downloadAndLaunch(rel, onExitApp = onRequestExit)
                                }
                            }
                        )
                    }
                }
            }

            if (exploreStack.isNotEmpty() && matchCenterTarget == null) {
                DesktopExploreModal(
                    stack = exploreStack,
                    arabic = settings.arabic,
                    onPush = { dest -> exploreStack = (exploreStack + dest).takeLast(12) },
                    onReplaceTop = { dest -> exploreStack = exploreStack.dropLast(1) + dest },
                    onPop = { exploreStack = exploreStack.dropLast(1) },
                    onCloseAll = { exploreStack = emptyList() },
                    onInspectMatch = { ev ->
                        val standalone = enrichFixtureWithStationIndex(ev.toStandaloneFixture(), stationsByKey)
                        matchCenterTarget = Triple(standalone, ev, null)
                    },
                    onFindReplays = { q ->
                        exploreStack = emptyList()
                        searchQuery = FootArchivesParser.toFootArchivesSearchQuery(q).ifBlank { q }
                        tab = DesktopTab.REPLAYS
                    }
                )
            }

            // Sofascore Match Center Modal (with ESPN fallback)
            matchCenterTarget?.let { (fx, sofa, espn) ->
                DesktopEspnDialog(
                    fixture = fx,
                    sofascoreEvent = sofa,
                    matchedEvent = espn,
                    arabic = settings.arabic,
                    onFindReplay = {
                        val candidateTeam = fx.homeArabic.takeIf { it.isNotBlank() } ?: fx.match.home.name
                        searchQuery = FootArchivesParser.toFootArchivesSearchQuery(candidateTeam)
                        matchCenterTarget = null
                        exploreStack = emptyList()
                        tab = DesktopTab.REPLAYS
                    },
                    onExplore = { dest ->
                        matchCenterTarget = null
                        exploreStack = (exploreStack + dest).takeLast(12)
                    },
                    onDismiss = { matchCenterTarget = null }
                )
            }

            // Embedded native JWindow libmpv Video Player Overlay
            activePlayback?.let { session ->
                DesktopPlayerOverlay(
                    ownerWindow = ownerWindow,
                    session = session,
                    player = player,
                    fullscreen = fullscreen,
                    arabic = settings.arabic,
                    onSelectBroadcast = { chosen ->
                        openBroadcasts(session.title, session.subtitle.substringBefore(" ·"), session.broadcasts, chosen)
                    },
                    onSelectStream = { chosenStream ->
                        activePlayback = session.copy(activeStream = chosenStream, statusText = null)
                        player.playStream(chosenStream.url, chosenStream.headers, chosenStream.format)
                    },
                    onAspectModeChanged = { mode ->
                        updateSettings { it.copy(aspectMode = mode) }
                    },
                    onRetry = {
                        val q = activeQueue
                        if (q != null) {
                            startStreamFromQueue(q, session.title, session.subtitle.substringBefore(" ·"), session.broadcasts, Failure.TEMPORARY)
                        } else {
                            player.reload()
                        }
                    },
                    onToggleFullscreen = onToggleFullscreen,
                    onVolumeChanged = { vol -> updateSettings { it.copy(volume = vol) } },
                    onClose = { closePlayer() }
                )
            }
        }
    }
}

@Composable
private fun NavRailItem(
    icon: ImageVector,
    label: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Lime.copy(alpha = 0.14f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) Lime.copy(alpha = 0.35f) else Color.Transparent,
                RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, contentDescription = null, tint = if (selected) Lime else Muted, modifier = Modifier.size(20.dp))
            DesktopLabel(label, 14, if (selected) White else Muted, if (selected) FontWeight.Bold else FontWeight.Medium)
        }
        if (badge != null) {
            Box(
                Modifier
                    .clip(Pill)
                    .background(Coral)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(badge, color = White, fontSize = 10.sp, fontWeight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun SearchInput(value: String, placeholder: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(40.dp)
            .clip(Pill)
            .background(Panel)
            .border(1.dp, White.copy(alpha = 0.10f), Pill)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = Dim, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) DesktopLabel(placeholder, 13, Dim)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = White, fontSize = 13.sp),
                cursorBrush = SolidColor(Lime),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "Clear",
                tint = Muted,
                modifier = Modifier.size(16.dp).clickable { onValueChange("") }
            )
        }
    }
}

@Composable
private fun DesktopMatchesView(
    items: List<Triple<Fixture, SofascoreEvent?, EspnScoreboardEvent?>>,
    lastPlayed: DesktopLastPlayed?,
    filter: FeedFilter,
    dayOffset: Int,
    search: String,
    arabic: Boolean,
    loading: Boolean,
    onFilterChange: (FeedFilter) -> Unit,
    onDayOffsetChange: (Int) -> Unit,
    onSearchChange: (String) -> Unit,
    onResumeLast: (DesktopLastPlayed) -> Unit,
    onWatch: (Fixture) -> Unit,
    onStats: (Fixture, SofascoreEvent?, EspnScoreboardEvent?) -> Unit
) {
    val effectiveFilter = if (dayOffset < 0 && filter != FeedFilter.FINISHED) FeedFilter.FINISHED else filter
    val q = search.trim().lowercase()
    val filtered = remember(items, effectiveFilter, q, arabic) {
        val visibleSet = items.map { it.first }.visible(effectiveFilter).map { it.key }.toSet()
        items.filter { (fx, _, _) ->
            fx.key in visibleSet && (q.isEmpty() ||
                fx.home(arabic).lowercase().contains(q) ||
                fx.away(arabic).lowercase().contains(q) ||
                fx.league(arabic).lowercase().contains(q))
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Top bar: Date Switcher (Yesterday · Today · Tomorrow) + Filter pills + Search
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(
                    -1 to (if (arabic) "أمس" else "Yesterday"),
                    0 to (if (arabic) "اليوم" else "Today"),
                    1 to (if (arabic) "غداً" else "Tomorrow")
                ).forEach { (d, label) ->
                    val sel = dayOffset == d
                    Surface(
                        shape = Pill,
                        color = if (sel) Lime.copy(alpha = 0.2f) else Panel,
                        border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.1f)),
                        modifier = Modifier.clickable { onDayOffsetChange(d) }
                    ) {
                        Text(
                            label,
                            color = if (sel) Lime else Muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                        )
                    }
                }

                if (dayOffset == 0) {
                    Box(Modifier.width(1.dp).height(18.dp).background(White.copy(alpha = 0.12f)))
                    listOf(
                        FeedFilter.ALL to (if (arabic) "الكل" else "All"),
                        FeedFilter.LIVE to (if (arabic) "مباشر" else "Live"),
                        FeedFilter.UPCOMING to (if (arabic) "القادمة" else "Upcoming"),
                        FeedFilter.FINISHED to (if (arabic) "انتهت" else "Finished")
                    ).forEach { (f, label) ->
                        val sel = filter == f
                        Surface(
                            shape = Pill,
                            color = if (sel) Lime else Panel,
                            border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.1f)),
                            modifier = Modifier.clickable { onFilterChange(f) }
                        ) {
                            Text(
                                label,
                                color = if (sel) Navy else Muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
            SearchInput(
                value = search,
                placeholder = if (arabic) "ابحث عن فريق أو دوري..." else "Search team or league...",
                onValueChange = onSearchChange,
                modifier = Modifier.width(260.dp)
            )
        }

        Spacer(Modifier.height(16.dp))

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Lime)
            }
            return
        }

        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                DesktopLabel(if (arabic) "لا توجد مباريات مطابقة حالياً" else "No matching fixtures right now", 15, Muted)
            }
            return
        }

        val hero = filtered.firstOrNull { it.first.live && it.first.broadcasts.isNotEmpty() } ?: filtered.first()
        val grouped = filtered.groupBy { it.first.league(arabic).ifBlank { if (arabic) "مباريات أخرى" else "Other Matches" } }

        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            // Continue Watching banner (matching Mobile)
            if (lastPlayed != null && q.isEmpty()) {
                item(key = "continue_watching") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Panel,
                        border = BorderStroke(1.dp, Lime.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth().clickable { onResumeLast(lastPlayed) }
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape).background(Lime),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Navy, modifier = Modifier.size(20.dp))
                                }
                                Column {
                                    DesktopLabel(if (arabic) "متابعة المشاهدة" else "Continue Watching", 11, Lime, FontWeight.Bold)
                                    DesktopLabel(lastPlayed.title, 14, White, FontWeight.Bold)
                                }
                            }
                            DesktopBadgePill(lastPlayed.preferred.source.entry.name, highlighted = true)
                        }
                    }
                }
            }

            if (q.isEmpty()) {
                item(key = "hero_${hero.first.key}") {
                    HeroMatchCard(hero.first, hero.second, hero.third, arabic, onWatch, onStats)
                }
            }

            grouped.forEach { (league, leagueItems) ->
                item(key = "hdr_$league") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(4.dp).height(16.dp).clip(Pill).background(Lime))
                        DesktopLabel(league, 14, White, FontWeight.Bold)
                        DesktopBadgePill("${leagueItems.size}")
                    }
                }
                items(leagueItems.chunked(2), key = { row -> row.joinToString("_") { it.first.key } }) { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        pair.forEach { (fx, sofa, espn) ->
                            MatchCardDesktop(fx, sofa, espn, arabic, onWatch, onStats, Modifier.weight(1f))
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun WebWatchButtons(fx: Fixture, arabic: Boolean) {
    val handler = androidx.compose.ui.platform.LocalUriHandler.current
    for (link in fx.webBroadcasts) {
        var failed by remember(link) { mutableStateOf(false) }
        TextButton(onClick = { failed = runCatching { handler.openUri(link.url) }.isFailure }) {
            val label = when {
                failed -> if (arabic) "تعذر فتح المتصفح" else "Could not open browser"
                arabic -> "شاهد على ${link.providerName} ↗"
                else -> "Watch on ${link.providerName} ↗"
            }
            DesktopLabel(label, 12, Lime, FontWeight.Bold)
        }
    }
}

@Composable
private fun HeroMatchCard(
    fx: Fixture,
    sofa: SofascoreEvent?,
    espn: EspnScoreboardEvent?,
    arabic: Boolean,
    onWatch: (Fixture) -> Unit,
    onStats: (Fixture, SofascoreEvent?, EspnScoreboardEvent?) -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .border(1.dp, White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
            .clickable(enabled = fx.broadcasts.isNotEmpty()) { onWatch(fx) }
    ) {
        DesktopMatchBackdrop()
        Row(
            Modifier.fillMaxWidth().padding(22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (fx.live) {
                        Row(
                            Modifier.clip(Pill).background(Coral.copy(alpha = 0.22f)).padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DesktopPulsingDot(Coral, 7.dp)
                            val min = fx.match.minute?.let { "$it'" } ?: (if (arabic) "مباشر" else "LIVE")
                            DesktopLabel(min, 11, Coral, FontWeight.Bold)
                        }
                    } else {
                        val ko = fx.match.kickoffUtc?.let { timeFmt.format(Date(it)) } ?: "--:--"
                        DesktopBadgePill(ko, highlighted = true)
                    }
                    DesktopLabel(fx.league(arabic), 12, Muted, FontWeight.SemiBold)
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DesktopTeamCrest(fx.homeLogo, fx.homeMark, fx.home(arabic), 44.dp)
                        DesktopLabel(fx.home(arabic), 18, White, FontWeight.Black)
                    }
                    DesktopLabel(fx.score(arabic), 22, Lime, FontWeight.Black)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DesktopLabel(fx.away(arabic), 18, White, FontWeight.Black)
                        DesktopTeamCrest(fx.awayLogo, fx.awayMark, fx.away(arabic), 44.dp)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = Pill,
                    color = White.copy(alpha = 0.12f),
                    modifier = Modifier.clickable { onStats(fx, sofa, espn) }
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(DesktopIcons.BarChart, contentDescription = null, tint = White, modifier = Modifier.size(18.dp))
                        DesktopLabel(if (arabic) "إحصائيات" else "Stats", 13, White, FontWeight.Bold)
                    }
                }
                WebWatchButtons(fx, arabic)
                if (fx.broadcasts.isNotEmpty()) {
                    Surface(
                        shape = Pill,
                        color = Lime,
                        modifier = Modifier.clickable { onWatch(fx) }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Navy, modifier = Modifier.size(20.dp))
                            DesktopLabel(if (arabic) "مشاهدة الآن" else "Watch Live", 13, Navy, FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchCardDesktop(
    fx: Fixture,
    sofa: SofascoreEvent?,
    espn: EspnScoreboardEvent?,
    arabic: Boolean,
    onWatch: (Fixture) -> Unit,
    onStats: (Fixture, SofascoreEvent?, EspnScoreboardEvent?) -> Unit,
    modifier: Modifier = Modifier
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Surface(
        modifier = modifier.clickable(enabled = fx.broadcasts.isNotEmpty()) { onWatch(fx) },
        shape = RoundedCornerShape(16.dp),
        color = Panel,
        border = BorderStroke(1.dp, if (fx.live) Coral.copy(alpha = 0.35f) else White.copy(alpha = 0.08f))
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (fx.live) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DesktopPulsingDot(Coral, 6.dp)
                        DesktopLabel(fx.match.minute?.let { "$it'" } ?: (if (arabic) "مباشر" else "LIVE"), 11, Coral, FontWeight.Bold)
                    }
                } else if (fx.match.status == Status.FINISHED) {
                    DesktopBadgePill(if (arabic) "انتهت" else "FT")
                } else {
                    val ko = fx.match.kickoffUtc?.let { timeFmt.format(Date(it)) } ?: "--:--"
                    DesktopLabel(ko, 11, Muted, FontWeight.SemiBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    WebWatchButtons(fx, arabic)
                    fx.broadcastChannel?.let { DesktopBadgePill(it) }
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(White.copy(alpha = 0.08f))
                            .clickable { onStats(fx, sofa, espn) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(DesktopIcons.BarChart, contentDescription = "Stats", tint = Lime, modifier = Modifier.size(16.dp))
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopTeamCrest(fx.homeLogo, fx.homeMark, fx.home(arabic), 32.dp)
                    DesktopLabel(fx.home(arabic), 13, White, FontWeight.Bold, lines = 2)
                }
                DesktopLabel(fx.score(arabic), 16, if (fx.live) Lime else White, FontWeight.Black, modifier = Modifier.padding(horizontal = 10.dp))
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    DesktopLabel(fx.away(arabic), 13, White, FontWeight.Bold, lines = 2, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    DesktopTeamCrest(fx.awayLogo, fx.awayMark, fx.away(arabic), 32.dp)
                }
            }
        }
    }
}

@Composable
private fun DesktopChannelsView(
    stations: List<Station>,
    stationsByKey: Map<String, List<Station>>,
    loading: Boolean,
    fixtures: List<Fixture>,
    providers: List<Installed>,
    filter: ChannelFilter,
    search: String,
    pinnedKeys: Set<String>,
    arabic: Boolean,
    onFilterChange: (ChannelFilter) -> Unit,
    onSearchChange: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onWatch: (AggregatedChannel) -> Unit
) {
    val channelSources = remember(providers) {
        providers
            .filter { it.provider is ChannelProvider }
            .sortedWith(compareBy<Installed> { providerSortRank(it.entry.id) }.thenBy { it.entry.name.lowercase() })
    }
    val effectiveFilter = when (filter) {
        is ChannelFilter.Provider -> if (channelSources.any { it.entry.id == filter.id }) filter else ChannelFilter.BeinSports
        else -> filter
    }
    var selectedCategory by remember(effectiveFilter) { mutableStateOf<String?>(null) }
    var debouncedSearch by remember { mutableStateOf("") }
    LaunchedEffect(search) {
        if (search.isBlank()) debouncedSearch = ""
        else {
            delay(130L)
            debouncedSearch = search
        }
    }
    val searching = debouncedSearch.isNotBlank()
    val liveKeys = remember(fixtures) { liveChannelKeySet(fixtures) }

    data class DesktopChannelsState(
        val onAir: List<OnAirChannel> = emptyList(),
        val pinned: List<AggregatedChannel> = emptyList(),
        val beinRails: List<ProviderChannelRail> = emptyList(),
        val algeriaRails: List<ProviderChannelRail> = emptyList(),
        val groupedSections: List<Pair<String, List<AggregatedChannel>>> = emptyList()
    )

    val computed by produceState(
        initialValue = DesktopChannelsState(),
        stations,
        stationsByKey,
        fixtures,
        channelSources,
        effectiveFilter,
        pinnedKeys,
        liveKeys,
        debouncedSearch
    ) {
        value = withContext(Dispatchers.Default) {
            val allSportsStations = stations.filter { it.isSports }
            val onAirItems = buildOnAirItems(fixtures, stations, effectiveFilter, debouncedSearch)
            val pinnedList = if (searching || pinnedKeys.isEmpty()) emptyList() else {
                val matching = stations.filter { it.normalizedKey in pinnedKeys }
                if (matching.isEmpty()) emptyList()
                else aggregateChannels(matching, stations, liveKeys, allByKeyOverride = stationsByKey)
            }
            val bRails = if (!searching && effectiveFilter == ChannelFilter.BeinSports) {
                buildBeinProviderRails(channelSources, allSportsStations, liveKeys, "")
            } else emptyList()
            val aRails = if (!searching && effectiveFilter == ChannelFilter.Algeria) {
                buildAlgeriaProviderRails(channelSources, stations, liveKeys, "")
            } else emptyList()

            val base = if (searching) {
                val qNorm = normalizedToken(debouncedSearch)
                val pool = when (effectiveFilter) {
                    is ChannelFilter.Provider -> {
                        val ownAll = stations.filter { it.source.entry.id == effectiveFilter.id }
                        aggregateChannels(
                            ownAll,
                            stations,
                            liveKeys,
                            preferredProviderId = effectiveFilter.id,
                            allByKeyOverride = stationsByKey,
                            preserveNativeNonSportsGroups = true
                        )
                    }
                    ChannelFilter.BeinSports -> {
                        val bein = allSportsStations.filter { it.isBein }
                        aggregateChannels(bein, allSportsStations, liveKeys)
                    }
                    ChannelFilter.Algeria -> {
                        val dz = stations.filter { it.isAlgeria }
                        aggregateChannels(dz, stations, liveKeys, allByKeyOverride = stationsByKey)
                    }
                }
                pool.filter { ch -> qNorm.isEmpty() || ch.searchTokens.contains(qNorm) }
            } else when (effectiveFilter) {
                ChannelFilter.BeinSports, ChannelFilter.Algeria -> emptyList()
                is ChannelFilter.Provider -> {
                    val providerInstalled = channelSources.firstOrNull { it.entry.id == effectiveFilter.id }
                    val isMultiCategoryIptv = effectiveFilter.id == DRAMA_LIVE_ID || providerInstalled?.provider is ChannelsOnly
                    val own = if (isMultiCategoryIptv) {
                        stations.filter { it.source.entry.id == effectiveFilter.id }
                    } else {
                        allSportsStations.filter { it.source.entry.id == effectiveFilter.id }
                    }
                    aggregateChannels(
                        visibleStations = own,
                        allStations = if (isMultiCategoryIptv) stations else allSportsStations,
                        liveChannelKeys = liveKeys,
                        preferredProviderId = effectiveFilter.id,
                        allByKeyOverride = if (isMultiCategoryIptv) stationsByKey else null,
                        preserveNativeNonSportsGroups = isMultiCategoryIptv
                    )
                }
            }
            val sections = base.groupBy { it.group }.entries
                .sortedWith(compareBy<Map.Entry<String, List<AggregatedChannel>>> { groupPriority(it.key) }.thenBy { it.key.lowercase() })
                .map { it.key to it.value }
            DesktopChannelsState(onAirItems, pinnedList, bRails, aRails, sections)
        }
    }

    val onAir = computed.onAir
    val pinnedChannels = computed.pinned
    val beinRails = computed.beinRails
    val algeriaRails = computed.algeriaRails
    val allGroupedSections = computed.groupedSections
    val groupedSections = remember(allGroupedSections, selectedCategory) {
        if (selectedCategory == null) allGroupedSections
        else allGroupedSections.filter { it.first == selectedCategory }
    }

    Column(Modifier.fillMaxSize()) {
        // Filter bar: beIN SPORTS · YacineTV · OS TV · GENRAL TV · Algeria (exact Mobile order)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChipDesktop("beIN SPORTS", effectiveFilter == ChannelFilter.BeinSports) {
                        onFilterChange(ChannelFilter.BeinSports)
                    }
                }
                items(channelSources, key = { it.entry.id }) { p ->
                    val f = ChannelFilter.Provider(p.entry.id)
                    FilterChipDesktop(p.entry.name, effectiveFilter == f) { onFilterChange(f) }
                }
                item {
                    FilterChipDesktop(if (arabic) "الجزائر" else "Algeria", effectiveFilter == ChannelFilter.Algeria) {
                        onFilterChange(ChannelFilter.Algeria)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            SearchInput(
                value = search,
                placeholder = if (arabic) "ابحث في جميع القنوات..." else "Search all channels...",
                onValueChange = onSearchChange,
                modifier = Modifier.width(250.dp)
            )
        }

        if (!searching && allGroupedSections.size >= 2) {
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item(key = "cat_all") {
                    FilterChipDesktop(
                        label = if (arabic) "كل الفئات (${allGroupedSections.sumOf { it.second.size }})"
                        else "All Categories (${allGroupedSections.sumOf { it.second.size }})",
                        selected = selectedCategory == null
                    ) { selectedCategory = null }
                }
                items(allGroupedSections, key = { "cat_${it.first}" }) { (catName, catList) ->
                    val chosen = selectedCategory == catName
                    FilterChipDesktop(
                        label = "$catName (${catList.size})",
                        selected = chosen
                    ) { selectedCategory = if (chosen) null else catName }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Lime)
            }
            return
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            // 1. Pinned Favorite Channels rail
            if (pinnedChannels.isNotEmpty()) {
                item(key = "pinned_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Star, contentDescription = null, tint = Gold, modifier = Modifier.size(16.dp))
                            DesktopLabel(if (arabic) "القنوات المثبتة" else "Pinned Channels", 14, White, FontWeight.Bold)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(pinnedChannels, key = { "pin_${it.key}" }) { ch ->
                                ChannelCardDesktop(ch, pinned = true, onTogglePin = onTogglePin, onWatch = onWatch, modifier = Modifier.width(228.dp))
                            }
                        }
                    }
                }
            }

            // 2. On Air Right Now rail
            if (onAir.isNotEmpty() && !searching) {
                item(key = "on_air_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DesktopPulsingDot(Coral, 7.dp)
                            DesktopLabel(if (arabic) "على الهواء الآن" else "On Air Right Now", 14, White, FontWeight.Bold)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(onAir.take(12), key = { it.key }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Panel,
                                    border = BorderStroke(1.dp, Coral.copy(alpha = 0.35f)),
                                    modifier = Modifier.width(235.dp).clickable {
                                        if (item.fixture.broadcasts.isNotEmpty()) {
                                            val agg = AggregatedChannel(
                                                key = item.key,
                                                matchKey = item.matchKey,
                                                name = item.channelName,
                                                group = item.group,
                                                logoUrl = item.logoUrl,
                                                stations = item.fixture.broadcasts.map { b ->
                                                    Station(b.source, app.anashot.api.Channel(b.ref, item.channelName, item.group, item.logoUrl), item.matchKey)
                                                },
                                                isLive = true
                                            )
                                            onWatch(agg)
                                        }
                                    }
                                ) {
                                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        DesktopChannelLogo(item.logoUrl, item.channelName, 44.dp)
                                        Column(Modifier.weight(1f)) {
                                            DesktopLabel(item.channelName, 13, White, FontWeight.Bold)
                                            DesktopLabel(item.group, 11, Coral, FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Per-provider rails for beIN SPORTS and Algeria tabs (exact Mobile behavior!)
            val activeRails = when {
                searching -> emptyList()
                effectiveFilter == ChannelFilter.BeinSports -> beinRails
                effectiveFilter == ChannelFilter.Algeria -> algeriaRails
                else -> emptyList()
            }
            activeRails.forEach { rail ->
                item(key = "rail_${rail.provider.entry.id}") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.width(4.dp).height(16.dp).clip(Pill).background(Lime))
                            DesktopLabel(rail.provider.entry.name, 14, White, FontWeight.Bold)
                            DesktopBadgePill("${rail.channels.size}")
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(rail.channels, key = { it.key }) { ch ->
                                ChannelCardDesktop(
                                    ch = ch,
                                    pinned = ch.matchKey in pinnedKeys,
                                    onTogglePin = onTogglePin,
                                    onWatch = onWatch,
                                    modifier = Modifier.width(228.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 4. Category-grouped sections for Provider tabs & Global Search
            groupedSections.forEach { (sectionName, sectionChannels) ->
                item(key = "sec_$sectionName") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.width(4.dp).height(16.dp).clip(Pill).background(Lime))
                        DesktopLabel(sectionName, 14, White, FontWeight.Bold)
                        DesktopBadgePill("${sectionChannels.size}")
                    }
                }
                items(sectionChannels.chunked(4), key = { row -> row.joinToString("_") { it.key } }) { rowItems ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        rowItems.forEach { ch ->
                            ChannelCardDesktop(
                                ch = ch,
                                pinned = ch.matchKey in pinnedKeys,
                                onTogglePin = onTogglePin,
                                onWatch = onWatch,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelCardDesktop(
    ch: AggregatedChannel,
    pinned: Boolean,
    onTogglePin: (String) -> Unit,
    onWatch: (AggregatedChannel) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Panel,
        border = BorderStroke(
            1.dp,
            when {
                pinned -> Gold.copy(alpha = 0.42f)
                ch.isLive -> Coral.copy(alpha = 0.32f)
                else -> White.copy(alpha = 0.08f)
            }
        ),
        modifier = modifier.clickable { onWatch(ch) }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            DesktopChannelLogo(ch.logoUrl, ch.name, 52.dp)
            Column(Modifier.weight(1f)) {
                DesktopLabel(ch.name, 13, White, FontWeight.Bold, lines = 2)
                if (ch.isLive) {
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DesktopPulsingDot(Coral, 5.dp)
                        DesktopLabel("LIVE", 10, Coral, FontWeight.Bold)
                    }
                }
            }
            Icon(
                if (pinned) Icons.Rounded.Star else DesktopIcons.StarOutline,
                contentDescription = "Pin",
                tint = if (pinned) Gold else Dim,
                modifier = Modifier.size(19.dp).clickable { onTogglePin(ch.matchKey) }
            )
        }
    }
}

@Composable
private fun FilterChipDesktop(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = Pill,
        color = if (selected) Lime else Panel,
        border = BorderStroke(1.dp, if (selected) Lime else White.copy(alpha = 0.1f)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            label,
            color = if (selected) Navy else Muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun DesktopSettingsView(
    settings: DesktopSettings,
    report: DesktopProviderReport,
    playerState: DesktopPlayerState,
    appUpdateState: DesktopAppUpdateState,
    checkingUpdates: Boolean,
    onToggleArabic: (Boolean) -> Unit,
    onScheduleSourceChange: (String) -> Unit,
    onToggleProvider: (String, Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallAppUpdate: (DesktopAppRelease) -> Unit
) {
    val ar = settings.arabic
    LazyColumn(
        Modifier.fillMaxSize().widthIn(max = 760.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item {
            DesktopLabel(if (ar) "الإعدادات" else "Settings", 22, White, FontWeight.Black)
        }

        // Language
        item {
            SettingsCard(if (ar) "اللغة" else "Language") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChipDesktop("English", !ar) { onToggleArabic(false) }
                    FilterChipDesktop("العربية", ar) { onToggleArabic(true) }
                }
            }
        }

        // Match Schedule source
        item {
            SettingsCard(if (ar) "مصدر جدول المباريات" else "Match Schedule") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChipDesktop(if (ar) "الكل" else "All", settings.scheduleSource == "all") {
                        onScheduleSourceChange("all")
                    }
                    FilterChipDesktop("Sofascore", settings.scheduleSource == SOFASCORE_SCHEDULE_ID) {
                        onScheduleSourceChange(SOFASCORE_SCHEDULE_ID)
                    }
                    report.installed.forEach { p ->
                        FilterChipDesktop(p.entry.name, settings.scheduleSource == p.entry.id) {
                            onScheduleSourceChange(p.entry.id)
                        }
                    }
                }
            }
        }

        // Providers (only provider name + On/Off switch, no custom link input)
        item {
            SettingsCard(if (ar) "المزودون" else "Providers") {
                if (report.installed.isEmpty()) {
                    DesktopLabel(if (ar) "لا يوجد مزودون مثبتون حالياً" else "No providers loaded", 13, Muted)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        report.installed.forEach { p ->
                            val enabled = p.entry.id !in settings.disabledProviders
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(PanelAlt)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    DesktopLabel(p.entry.name, 14, White, FontWeight.Bold)
                                    DesktopBadgePill("v${p.entry.version}")
                                }
                                Switch(
                                    checked = enabled,
                                    onCheckedChange = { onToggleProvider(p.entry.id, it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Navy,
                                        checkedTrackColor = Lime
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // Updates & Engine Status
        item {
            SettingsCard(if (ar) "التحديثات والمشغل" else "Updates & Player Engine") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DesktopLabel(
                        (if (ar) "محرك الفيديو: " else "Video Engine: ") + playerState.engineLabel,
                        13,
                        if (playerState.engineAvailable) Lime else Coral,
                        FontWeight.SemiBold
                    )
                    DesktopLabel(
                        (if (ar) "حالة المزودين: " else "Catalog Status: ") + report.message,
                        13,
                        Muted
                    )
                    when (appUpdateState) {
                        is DesktopAppUpdateState.Available -> {
                            val rel = appUpdateState.release
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Lime.copy(alpha = 0.12f))
                                    .border(1.dp, Lime.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DesktopLabel(
                                    if (ar) "تحديث جديد متاح: v${rel.versionName}" else "Desktop update available: v${rel.versionName}",
                                    14,
                                    Lime,
                                    FontWeight.Bold
                                )
                                val notes = if (ar) rel.notesAr.ifBlank { rel.notesEn } else rel.notesEn
                                if (notes.isNotBlank()) {
                                    DesktopLabel(notes, 12, White, lines = 4)
                                }
                                Surface(
                                    shape = Pill,
                                    color = Lime,
                                    modifier = Modifier.clickable { onInstallAppUpdate(rel) }
                                ) {
                                    val sizeBytes = rel.effectiveDownloadBytes()
                                    val sizeLabel = if (sizeBytes > 0L) {
                                        if (sizeBytes < 1024L * 1024L) {
                                            " (${(sizeBytes / 1024L).coerceAtLeast(1L)} KB)"
                                        } else {
                                            " (${String.format("%.1f MB", sizeBytes / (1024.0 * 1024.0))})"
                                        }
                                    } else {
                                        ""
                                    }
                                    val actionText = if (rel.canApplyPatch()) {
                                        if (ar) "تحديث سريع وإعادة التشغيل$sizeLabel" else "Quick Update & Restart$sizeLabel"
                                    } else {
                                        if (ar) "تحميل وتثبيت الآن$sizeLabel" else "Download & Install$sizeLabel"
                                    }
                                    Text(
                                        actionText,
                                        color = Navy,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                                    )
                                }
                            }
                        }
                        is DesktopAppUpdateState.Downloading -> {
                            val pct = (appUpdateState.progress * 100).toInt()
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                DesktopLabel(
                                    if (ar) "جاري تحميل v${appUpdateState.release.versionName}... $pct%" else "Downloading v${appUpdateState.release.versionName}... $pct%",
                                    13,
                                    Lime,
                                    FontWeight.SemiBold
                                )
                                LinearProgressIndicator(
                                    progress = { appUpdateState.progress },
                                    color = Lime,
                                    trackColor = White.copy(alpha = 0.14f),
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(Pill)
                                )
                            }
                        }
                        is DesktopAppUpdateState.UpToDate -> {
                            DesktopLabel(
                                if (ar) "أنت تستخدم أحدث إصدار من التطبيق (v${DesktopBuildConfig.VERSION_NAME})"
                                else "App is up to date (v${DesktopBuildConfig.VERSION_NAME})",
                                12,
                                Lime
                            )
                        }
                        is DesktopAppUpdateState.Error -> {
                            DesktopLabel(appUpdateState.message, 12, Coral, lines = 2)
                        }
                        else -> Unit
                    }
                    Spacer(Modifier.height(4.dp))
                    Surface(
                        shape = Pill,
                        color = Lime,
                        modifier = Modifier.clickable(enabled = !checkingUpdates && appUpdateState !is DesktopAppUpdateState.Downloading, onClick = onCheckUpdates)
                    ) {
                        Text(
                            if (checkingUpdates || appUpdateState is DesktopAppUpdateState.Checking) (if (ar) "جاري التحقق..." else "Checking...")
                            else (if (ar) "التحقق من التحديثات" else "Check for updates"),
                            color = Navy,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Panel,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DesktopLabel(title, 15, White, FontWeight.Bold)
            content()
        }
    }
}
