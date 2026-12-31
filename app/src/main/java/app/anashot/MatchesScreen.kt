package app.anashot

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.anashot.api.ChannelProvider
import app.anashot.api.ChannelsOnly
import app.anashot.api.ConfigurableFeed
import app.anashot.api.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

private data class ResolvedScheduleBundle(
    val sofaByKey: Map<String, SofascoreEvent> = emptyMap(),
    val espnByKey: Map<String, EspnScoreboardEvent> = emptyMap(),
    val enrichedProviderFixtures: List<Fixture> = emptyList(),
    val selection: ScheduleSelection = ScheduleSelection(emptyList(), "yacine", false),
    val computed: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun MatchesScreen(
    report: Report,
    busy: Boolean,
    diagnostics: Boolean,
    appUpdateState: AppUpdateState = AppUpdateState.Idle,
    onRefresh: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onStartAppUpdate: (AppRelease) -> Unit = {},
    onCancelAppUpdate: () -> Unit = {},
    onOpenInstallPermission: () -> Unit = {},
    changeLanguage: () -> Unit
) {
    val context = LocalContext.current
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    if (diagnostics) {
        ProviderPage(report, busy, onRefresh)
        return
    }
    var urls by remember(report.installed) {
        mutableStateOf(report.installed.associate {
            it.entry.id to context.preferences.getString("url:" + it.entry.id, "").orEmpty()
        })
    }
    var disabled by remember { mutableStateOf(context.preferences.getStringSet("disabled", emptySet()).orEmpty()) }
    var scheduleSource by remember {
        mutableStateOf(context.preferences.getString("schedule_source", "yacine") ?: "yacine")
    }
    val active by produceState<List<Installed>>(emptyList(), report.installed, disabled, urls) {
        value = report.installed.filterNot { it.entry.id in disabled }.mapNotNull { source ->
            val adapter = source.provider as? ConfigurableFeed ?: return@mapNotNull source
            val url = urls[source.entry.id].orEmpty()
            providerCall {
                if (url.isBlank()) source.takeIf { adapter.configured || it.entry.id == DRAMA_LIVE }
                else source.copy(provider = adapter.withEndpoint(url).also { it.selfTest() })
            }
        }
    }
    val sources = active.filterNot { it.provider is ChannelsOnly }
    val channelSources = active.filter { it.provider is ChannelProvider }
    val feedCache = remember(context) { LocalFeedCache(context.applicationContext.cacheDir) }
    var retry by remember { mutableIntStateOf(0) }
    var feed by remember(sources) { mutableStateOf(ScheduleState(waiting = sources.isNotEmpty())) }
    var sofaEvents by remember { mutableStateOf<List<SofascoreEvent>>(emptyList()) }
    var sofaLoading by remember { mutableStateOf(true) }
    var espnEvents by remember { mutableStateOf<List<EspnScoreboardEvent>>(emptyList()) }
    var matchCenterTarget by remember {
        mutableStateOf<Triple<Fixture, SofascoreEvent?, EspnScoreboardEvent?>?>(null)
    }
    var exploreStack by remember { mutableStateOf<List<ExploreDestination>>(emptyList()) }
    var matchRefreshing by remember { mutableStateOf(false) }

    // Quiet auto-refresh when network reconnects or switches (e.g. WiFi <-> 4G)
    DisposableEffect(context) {
        val cm = runCatching {
            context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull()
        var sawInitialNetwork = false
        var lastKickAt = 0L
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val nowMs = System.currentTimeMillis()
                if (!sawInitialNetwork) {
                    sawInitialNetwork = true
                    return
                }
                if (nowMs - lastKickAt >= 3_000L) {
                    lastKickAt = nowMs
                    (context as? MainActivity)?.runOnUiThread { retry++ }
                }
            }
        }
        val registered = if (cm != null) {
            runCatching {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(req, callback)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        onDispose {
            if (registered && cm != null) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }

    LaunchedEffect(sources, retry) {
        if (sources.isEmpty()) return@LaunchedEffect
        (context as MainActivity).lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                matchRefreshing = true
                refreshMatches(sources, cache = feedCache) { result ->
                    if (result.complete || !feed.complete || feed.fixtures.isEmpty()) feed = result
                    if (result.complete) matchRefreshing = false
                }
                matchRefreshing = false
                delay(60_000)
            }
        }
    }

    // Shared background channel cache: hydrate from disk cache immediately, then refresh live on background threads.
    val channelResults = remember(channelSources) { mutableStateMapOf<String, List<Station>?>() }
    var channelRefreshDone by remember(channelSources, retry) { mutableIntStateOf(0) }
    LaunchedEffect(channelSources, retry) {
        channelResults.remove(DRAMA_LIVE)
        withContext(Dispatchers.IO) {
            channelSources.mapNotNull { source ->
                if (source.entry.id == DRAMA_LIVE || channelResults.containsKey(source.entry.id)) return@mapNotNull null
                val cached = feedCache.loadChannels(source.entry.id, source.entry.version) ?: return@mapNotNull null
                if (cached.isEmpty()) return@mapNotNull null
                source.entry.id to cached.map { Station(source, it, matchChannelKey(it.name)) }
            }
        }.forEach { (id, stations) ->
            if (!channelResults.containsKey(id)) channelResults[id] = stations
        }
        coroutineScope {
            for (source in channelSources) launch {
                val freshChannels = providerCall(25_000) {
                    (source.provider as ChannelProvider).listChannels().asSequence()
                        .filter { it.ref.isNotBlank() && it.name.isNotBlank() }
                        .distinctBy { it.ref }
                        .take(2500)
                        .toList()
                }
                if (source.entry.id != DRAMA_LIVE && !freshChannels.isNullOrEmpty()) {
                    withContext(Dispatchers.IO) {
                        feedCache.saveChannels(source.entry.id, source.entry.version, freshChannels)
                    }
                }
                // Offload 2,000+ Station construction & regex tokenization off Dispatchers.Main
                val fresh = withContext(Dispatchers.Default) {
                    freshChannels?.map { Station(source, it, matchChannelKey(it.name)) }
                }
                val existing = channelResults[source.entry.id]
                if (source.entry.id == DRAMA_LIVE || !fresh.isNullOrEmpty() || existing.isNullOrEmpty()) {
                    channelResults[source.entry.id] = fresh
                }
                channelRefreshDone++
            }
        }
    }
    val channelSnapshot = channelResults.toMap()
    val channelsLoading = (channelSources.isNotEmpty() && channelRefreshDone < channelSources.size) || (busy && channelSources.isEmpty())

    // Off-main-thread flat station list + O(1) normalized channel index
    val stationIndexPair by produceState<Pair<List<Station>, Map<String, List<Station>>>>(
        initialValue = emptyList<Station>() to emptyMap(),
        channelSnapshot,
        channelSources
    ) {
        value = withContext(Dispatchers.Default) {
            val flat = channelSources.flatMap { channelSnapshot[it.entry.id].orEmpty() }
            flat to indexStationsByKey(flat)
        }
    }
    val allStations = stationIndexPair.first
    val stationsByKey = stationIndexPair.second

    val ar = LocalArabic.current
    var filter by rememberSaveable { mutableStateOf(FeedFilter.ALL) }
    var dayOffset by rememberSaveable { mutableIntStateOf(0) }
    var selectedLeague by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var channelSheet by remember { mutableStateOf<Fixture?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var debouncedSearchQuery by remember { mutableStateOf("") }
    LaunchedEffect(searchQuery) {
        if (searchQuery.isBlank()) {
            debouncedSearchQuery = ""
        } else {
            delay(130L)
            debouncedSearchQuery = searchQuery
        }
    }

    var channelFilterKey by rememberSaveable { mutableStateOf("bein") }
    var pinnedChannels by remember {
        mutableStateOf(context.preferences.getStringSet("pinned_channels", emptySet()).orEmpty())
    }
    var dismissResume by remember { mutableStateOf<LastPlayed?>(null) }
    var deferredUpdate by rememberSaveable { mutableLongStateOf(0L) }

    val channelFilter = remember(channelFilterKey) {
        when {
            channelFilterKey == "bein" -> ChannelFilter.BeinSports
            channelFilterKey == "algeria" -> ChannelFilter.Algeria
            channelFilterKey.startsWith("provider:") -> ChannelFilter.Provider(channelFilterKey.removePrefix("provider:"))
            else -> ChannelFilter.BeinSports
        }
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val activeWindow = remember(now, dayOffset) { dayWindowOffset(now, dayOffset) }
    val includeFinished = dayOffset < 0 || filter == FeedFilter.FINISHED

    // Off-main-thread Sofascore/ESPN cross-feed matching and schedule resolution
    val providerFixturesForDay = remember(feed.fixtures, dayOffset) {
        if (dayOffset == 0) feed.fixtures else emptyList()
    }
    val effectiveScheduleSource = if (dayOffset != 0) SOFASCORE_SCHEDULE_ID else scheduleSource

    val resolvedBundle by produceState(
        initialValue = ResolvedScheduleBundle(),
        providerFixturesForDay,
        sofaEvents,
        espnEvents,
        effectiveScheduleSource,
        activeWindow,
        includeFinished,
        now
    ) {
        if (providerFixturesForDay.isEmpty() && sofaEvents.isEmpty()) {
            value = ResolvedScheduleBundle(
                selection = ScheduleSelection(emptyList(), effectiveScheduleSource, false),
                computed = true
            )
        } else {
            value = withContext(Dispatchers.Default) {
                val sByKey = if (sofaEvents.isEmpty() || providerFixturesForDay.isEmpty()) emptyMap()
                else providerFixturesForDay.mapNotNull { fx ->
                    SofascoreMatcher.matchFixture(fx, sofaEvents)?.let { fx.key to it }
                }.toMap()

                val eByKey = if (espnEvents.isEmpty() || providerFixturesForDay.isEmpty()) emptyMap()
                else providerFixturesForDay.mapNotNull { fx ->
                    EspnMatchMatcher.matchFixture(fx, espnEvents)?.let { fx.key to it }
                }.toMap()

                val enriched = providerFixturesForDay.map { fx ->
                    val sofa = sByKey[fx.key]
                    if (sofa != null) {
                        SofascoreMatcher.enrichFixtureWithSofascore(fx, sofa, now)
                    } else {
                        EspnMatchMatcher.enrichFixtureWithEspn(fx, eByKey[fx.key])
                    }
                }

                val sel = SofascoreMatcher.resolveScheduleWithSofascore(
                    enrichedProviderFixtures = enriched,
                    sofascoreEvents = sofaEvents,
                    preferredSourceId = effectiveScheduleSource,
                    window = activeWindow,
                    nowMs = now,
                    includeFinished = includeFinished
                )
                ResolvedScheduleBundle(
                    sofaByKey = sByKey,
                    espnByKey = eByKey,
                    enrichedProviderFixtures = enriched,
                    selection = sel,
                    computed = true
                )
            }
        }
    }

    val sofaByFixtureKey = resolvedBundle.sofaByKey
    val espnByFixtureKey = resolvedBundle.espnByKey
    val enrichedFeedFixtures = resolvedBundle.enrichedProviderFixtures
    val scheduleSelection = resolvedBundle.selection
    val schedule = scheduleSelection.fixtures
    val liveFixtures = remember(schedule) { schedule.filter { it.live } }
    val liveCount = liveFixtures.size

    val loading = (!resolvedBundle.computed && (providerFixturesForDay.isNotEmpty() || sofaEvents.isNotEmpty())) ||
        (effectiveScheduleSource == SOFASCORE_SCHEDULE_ID && sofaLoading && sofaEvents.isEmpty() && providerFixturesForDay.isEmpty()) ||
        (effectiveScheduleSource != SOFASCORE_SCHEDULE_ID && ((feed.waiting && providerFixturesForDay.isEmpty()) || (report.message.isEmpty() && busy)))
    val allFailed = dayOffset == 0 && sources.isNotEmpty() && feed.failures.size == sources.size && sofaEvents.isEmpty()

    fun findSofaFor(fx: Fixture): SofascoreEvent? =
        sofaByFixtureKey[fx.key] ?: SofascoreMatcher.matchFixture(fx, sofaEvents)

    fun findEspnFor(fx: Fixture): EspnScoreboardEvent? =
        espnByFixtureKey[fx.key] ?: EspnMatchMatcher.matchFixture(fx, espnEvents)

    fun openMatchCenter(fx: Fixture) {
        matchCenterTarget = Triple(fx, findSofaFor(fx), findEspnFor(fx))
    }

    fun hasMatchCenterFor(fx: Fixture): Boolean =
        findSofaFor(fx) != null || findEspnFor(fx) != null

    fun pushExplore(dest: ExploreDestination) {
        matchCenterTarget = null
        selected = null
        channelSheet = null
        exploreStack = (exploreStack + dest).takeLast(12)
    }

    val hasLiveOrImminent = remember(schedule, now, dayOffset) {
        dayOffset == 0 && schedule.any { fx ->
            fx.live || (fx.match.kickoffUtc != null && fx.match.kickoffUtc!! - now in -5 * 60_000L..10 * 60_000L)
        }
    }
    LaunchedEffect(retry, dayOffset) {
        sofaLoading = true
        if (dayOffset != 0) sofaEvents = emptyList()
        val window = dayWindowOffset(System.currentTimeMillis(), dayOffset)
        val freshSofa = SofascoreClient.getTodayEvents(window = window, force = retry > 0)
        if (freshSofa.isNotEmpty()) {
            sofaEvents = freshSofa
            sofaLoading = false
            val tvChannels = SofascoreClient.prefetchBroadcastChannels(freshSofa)
            if (tvChannels.isNotEmpty()) {
                sofaEvents = freshSofa.map { ev ->
                    val ch = tvChannels[ev.eventId]
                    if (ch != null && ev.broadcastChannel == null) ev.copy(broadcastChannel = ch) else ev
                }
            }
        } else {
            sofaLoading = false
            if (dayOffset == 0) {
                val freshEspn = EspnClient.getTodayScoreboard(force = retry > 0)
                if (freshEspn.isNotEmpty()) espnEvents = freshEspn
            }
        }
    }
    LaunchedEffect(
        filter != FeedFilter.CHANNELS && filter != FeedFilter.REPLAYS && filter != FeedFilter.EXPLORE,
        hasLiveOrImminent,
        dayOffset
    ) {
        if (dayOffset != 0 || filter == FeedFilter.CHANNELS || filter == FeedFilter.REPLAYS || filter == FeedFilter.EXPLORE || !hasLiveOrImminent) {
            return@LaunchedEffect
        }
        (context as MainActivity).lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(45_000)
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
                    val existingIds = updated.map { it.eventId }.toSet()
                    sofaEvents = updated + liveSofa.filterNot { it.eventId in existingIds }
                } else if (sofaEvents.isEmpty()) {
                    val freshEspn = EspnClient.getTodayScoreboard(force = false)
                    if (freshEspn.isNotEmpty()) espnEvents = freshEspn
                }
            }
        }
    }

    val effectiveMatchFilter = if (dayOffset < 0 && (filter == FeedFilter.ALL || filter == FeedFilter.LIVE || filter == FeedFilter.UPCOMING)) {
        FeedFilter.FINISHED
    } else {
        filter
    }

    // Off-main-thread search & visibility filtering
    val baseGames by produceState<List<Fixture>>(
        initialValue = emptyList(),
        effectiveMatchFilter,
        schedule,
        enrichedFeedFixtures,
        sofaEvents,
        activeWindow,
        includeFinished,
        now,
        debouncedSearchQuery,
        ar
    ) {
        value = withContext(Dispatchers.Default) {
            val q = normalizedToken(debouncedSearchQuery)
            val pool = if (q.isNotEmpty()) {
                SofascoreMatcher.resolveScheduleWithSofascore(
                    enrichedProviderFixtures = enrichedFeedFixtures,
                    sofascoreEvents = sofaEvents,
                    preferredSourceId = "all",
                    window = activeWindow,
                    nowMs = now,
                    includeFinished = includeFinished || effectiveMatchFilter == FeedFilter.FINISHED
                ).fixtures.visible(effectiveMatchFilter)
            } else {
                schedule.visible(effectiveMatchFilter)
            }
            if (q.isEmpty()) {
                pool
            } else {
                pool.filter { fx ->
                    normalizedToken(fx.home(ar)).contains(q) ||
                        normalizedToken(fx.away(ar)).contains(q) ||
                        normalizedToken(fx.league(ar)).contains(q) ||
                        normalizedToken(fx.broadcastChannel).contains(q) ||
                        normalizedToken(fx.commentary).contains(q)
                }
            }
        }
    }

    val availableLeagues = remember(baseGames, ar) {
        baseGames
            .map { canonicalLeagueTitle(it.league(ar), ar) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }
    }

    LaunchedEffect(availableLeagues, selectedLeague) {
        if (selectedLeague != null && availableLeagues.none { it.first == selectedLeague }) {
            selectedLeague = null
        }
    }

    val games = remember(baseGames, selectedLeague, ar) {
        if (selectedLeague == null) baseGames
        else baseGames.filter { canonicalLeagueTitle(it.league(ar), ar) == selectedLeague }
    }

    val lastPlayed = PlayerActivity.lastPlayed?.takeIf { lp ->
        lp != dismissResume && (
            lp.providerId.startsWith(FOOTARCHIVES_PROVIDER_ID) ||
                active.any { it.entry.id == lp.providerId }
            )
    }
    val contentBottomPadding = when {
        metrics.isTv -> 36.dp
        metrics.useNavigationRail -> if (lastPlayed != null) 96.dp else 28.dp
        lastPlayed != null -> 164.dp
        else -> 100.dp
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val channelsFilterFocus = remember { FocusRequester() }
    val exploreFilterFocus = remember { FocusRequester() }
    val replaysFilterFocus = remember { FocusRequester() }
    val endTabFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val refreshFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val available = games.isNotEmpty()
    val sidePad = metrics.horizontalPadding

    fun watch(item: Fixture, source: Broadcast? = null) {
        selected = null
        channelSheet = null
        if (item.broadcasts.isEmpty()) {
            selected = item.key
            return
        }
        val preferredBroadcast = source ?: item.broadcasts.maxByOrNull { it.qualityRank } ?: item.broadcasts.first()
        val preferred = preferredBroadcast.source.entry.id
        val preferredRef = preferredBroadcast.ref
        PlayerActivity.pending = item
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra("provider", preferred)
                .putExtra("ref", preferredRef)
                .putExtra("event", item.key)
        )
    }

    fun openMatch(item: Fixture) {
        when {
            item.distinctProviderCount() == 1 -> watch(item)
            else -> selected = item.key
        }
    }

    fun jumpToReplayQuery(rawQuery: String) {
        selected = null
        channelSheet = null
        matchCenterTarget = null
        exploreStack = emptyList()
        selectedLeague = null
        searchQuery = FootArchivesParser.toFootArchivesSearchQuery(rawQuery).ifBlank { rawQuery }
        searchOpen = searchQuery.isNotBlank()
        filter = FeedFilter.REPLAYS
    }

    fun jumpToReplayFor(item: Fixture) {
        val candidateTeam = item.homeArabic.takeIf { it.isNotBlank() } ?: item.match.home.name
        jumpToReplayQuery(candidateTeam)
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
        }
    }
    LaunchedEffect(loading, filter, available) {
        if (tv && !settings && exploreStack.isEmpty() && matchCenterTarget == null) {
            when {
                filter == FeedFilter.REPLAYS -> runCatching { replaysFilterFocus.requestFocus() }
                filter == FeedFilter.EXPLORE -> runCatching { exploreFilterFocus.requestFocus() }
                !loading && filter != FeedFilter.CHANNELS -> runCatching { focus.requestFocus() }
            }
        }
    }
    LaunchedEffect(schedule, enrichedFeedFixtures) {
        if (!loading && schedule.none { it.key == selected } && enrichedFeedFixtures.none { it.key == selected }) {
            selected = null
        }
    }

    val noOverlayOpen = exploreStack.isEmpty() && matchCenterTarget == null && !settings && selected == null && channelSheet == null
    BackHandler(searchOpen && noOverlayOpen) {
        searchOpen = false
        searchQuery = ""
    }
    BackHandler(!searchOpen && selectedLeague != null && noOverlayOpen) {
        selectedLeague = null
    }
    BackHandler(!searchOpen && selectedLeague == null && dayOffset != 0 && noOverlayOpen) {
        dayOffset = 0
        if (filter == FeedFilter.FINISHED) filter = FeedFilter.ALL
    }
    BackHandler(!searchOpen && selectedLeague == null && dayOffset == 0 && filter != FeedFilter.ALL && noOverlayOpen) {
        filter = FeedFilter.ALL
    }

    val hasUpdateDot = appUpdateState is AppUpdateState.Available

    Box(Modifier.fillMaxSize().background(Navy)) {
        AmbientStadiumBackground()

        Row(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    if (tv) WindowInsets.safeDrawing
                    else WindowInsets.statusBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
        ) {
            // Persistent Start Navigation Rail / Expanded Sidebar for Foldables, Landscape Phones & Tablets
            if (metrics.useNavigationRail) {
                AdaptiveNavigationRail(
                    expanded = metrics.useExpandedSidebar,
                    filter = filter,
                    liveCount = liveCount,
                    searchOpen = searchOpen,
                    matchRefreshing = matchRefreshing && feed.fixtures.isNotEmpty(),
                    hasUpdateDot = hasUpdateDot,
                    catalogRevision = report.revision,
                    onSelectFilter = { next ->
                        if (next == FeedFilter.LIVE || next == FeedFilter.UPCOMING) dayOffset = 0
                        filter = next
                        selectedLeague = null
                    },
                    onToggleSearch = {
                        searchOpen = !searchOpen
                        if (!searchOpen) searchQuery = ""
                    },
                    onRefresh = {
                        retry++
                        onRefresh()
                    },
                    onToggleLanguage = changeLanguage,
                    onOpenSettings = { settings = true }
                )
            }

            // Main Content Column
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (tv) {
                    TvCommandTopBar(
                        filter = filter,
                        liveCount = liveCount,
                        now = now,
                        ar = ar,
                        searchOpen = searchOpen,
                        matchRefreshing = matchRefreshing && feed.fixtures.isNotEmpty(),
                        hasUpdateDot = hasUpdateDot,
                        loading = loading,
                        available = available,
                        sidePad = sidePad,
                        contentFocus = focus,
                        channelsFilterFocus = channelsFilterFocus,
                        exploreFilterFocus = exploreFilterFocus,
                        replaysFilterFocus = replaysFilterFocus,
                        endTabFocus = endTabFocus,
                        searchFocus = searchFocus,
                        refreshFocus = refreshFocus,
                        settingsFocus = settingsFocus,
                        onSelectFilter = { next ->
                            if (next == FeedFilter.LIVE) dayOffset = 0
                            filter = next
                            selectedLeague = null
                        },
                        onToggleSearch = {
                            searchOpen = !searchOpen
                            if (!searchOpen) searchQuery = ""
                        },
                        onRefresh = {
                            retry++
                            onRefresh()
                        },
                        onOpenSettings = { settings = true }
                    )
                } else if (metrics.useNavigationRail) {
                    WideTopHeader(
                        filter = filter,
                        dayOffset = dayOffset,
                        liveCount = liveCount,
                        now = now,
                        ar = ar,
                        activeProviderLabel = when (scheduleSelection.activeProviderId) {
                            SOFASCORE_SCHEDULE_ID -> "Sofascore"
                            "all" -> tr("All", "الكل")
                            else -> active.firstOrNull { it.entry.id == scheduleSelection.activeProviderId }?.entry?.name
                        },
                        searchOpen = searchOpen,
                        searchQuery = searchQuery,
                        sidePad = sidePad,
                        onSearchChange = { searchQuery = it },
                        onToggleSearch = {
                            searchOpen = !searchOpen
                            if (!searchOpen) searchQuery = ""
                        },
                        onOpenSettings = { settings = true }
                    )
                } else {
                    CompactTopBar(
                        liveCount = liveCount,
                        searchOpen = searchOpen,
                        matchRefreshing = matchRefreshing && feed.fixtures.isNotEmpty(),
                        hasUpdateDot = hasUpdateDot,
                        sidePad = sidePad,
                        onJumpLive = {
                            dayOffset = 0
                            filter = if (filter == FeedFilter.LIVE) FeedFilter.ALL else FeedFilter.LIVE
                            selectedLeague = null
                        },
                        onToggleSearch = {
                            searchOpen = !searchOpen
                            if (!searchOpen) searchQuery = ""
                        },
                        onRefresh = {
                            retry++
                            onRefresh()
                        },
                        onOpenSettings = { settings = true }
                    )
                }

                AnimatedVisibility(visible = searchOpen && !metrics.useNavigationRail && filter != FeedFilter.EXPLORE) {
                    SearchFieldBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        isReplays = filter == FeedFilter.REPLAYS,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 6.dp)
                    )
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (filter) {
                        FeedFilter.CHANNELS -> {
                            Channels(
                                active = active,
                                channelResults = channelSnapshot,
                                channelsLoading = channelsLoading,
                                liveFixtures = liveFixtures,
                                searchQuery = debouncedSearchQuery,
                                selectedFilter = channelFilter,
                                pinnedKeys = pinnedChannels,
                                onTogglePin = { key ->
                                    val next = if (key in pinnedChannels) pinnedChannels - key else pinnedChannels + key
                                    pinnedChannels = next
                                    context.preferences.edit().putStringSet("pinned_channels", next).apply()
                                },
                                filterFocus = channelsFilterFocus,
                                onSelectFilter = { chosen ->
                                    channelFilterKey = when (chosen) {
                                        ChannelFilter.BeinSports -> "bein"
                                        ChannelFilter.Algeria -> "algeria"
                                        is ChannelFilter.Provider -> "provider:${chosen.id}"
                                    }
                                },
                                bottomPadding = contentBottomPadding,
                                settings = { settings = true },
                                refresh = { retry++; onRefresh() },
                                play = { fixture, chosenBroadcast -> watch(fixture, chosenBroadcast) },
                                pickSource = { fixture -> channelSheet = fixture }
                            )
                        }

                        FeedFilter.EXPLORE -> {
                            ExploreScreen(
                                externalSearchQuery = searchQuery,
                                allStations = allStations,
                                stationsByKey = stationsByKey,
                                scheduleFixtures = schedule,
                                filterFocus = exploreFilterFocus,
                                bottomPadding = contentBottomPadding,
                                onOpenDestination = { dest -> pushExplore(dest) },
                                onOpenMatchCenter = { fx, sofa ->
                                    matchCenterTarget = Triple(fx, sofa ?: findSofaFor(fx), findEspnFor(fx))
                                },
                                onPlayChannel = { fixture, chosenBroadcast ->
                                    if (chosenBroadcast != null || fixture.distinctProviderCount() <= 1) {
                                        watch(fixture, chosenBroadcast)
                                    } else {
                                        channelSheet = fixture
                                    }
                                },
                                onSearchReplays = { q -> jumpToReplayQuery(q) }
                            )
                        }

                        FeedFilter.REPLAYS -> {
                            ReplaysScreen(
                                searchQuery = debouncedSearchQuery,
                                sofaEvents = sofaEvents,
                                filterFocus = replaysFilterFocus,
                                bottomPadding = contentBottomPadding,
                                refreshNonce = retry,
                                onPlayDirect = { fixture, chosenBroadcast -> watch(fixture, chosenBroadcast) }
                            )
                        }

                        else -> {
                            val matchesContent: @Composable () -> Unit = {
                                Column(Modifier.fillMaxSize()) {
                                    // Date Switcher (Yesterday · Today · Tomorrow) + Status Pills + Competition Chips
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = sidePad, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Quick Date Window Pills
                                        FilterChipPill(
                                            label = tr("Yesterday", "أمس"),
                                            selected = dayOffset == -1,
                                            compact = true
                                        ) {
                                            dayOffset = -1
                                            filter = FeedFilter.FINISHED
                                            selectedLeague = null
                                        }
                                        FilterChipPill(
                                            label = tr("Today", "اليوم"),
                                            selected = dayOffset == 0,
                                            compact = true
                                        ) {
                                            if (dayOffset != 0) {
                                                dayOffset = 0
                                                if (filter == FeedFilter.FINISHED) filter = FeedFilter.ALL
                                                selectedLeague = null
                                            }
                                        }
                                        FilterChipPill(
                                            label = tr("Tomorrow", "غداً"),
                                            selected = dayOffset == 1,
                                            compact = true
                                        ) {
                                            dayOffset = 1
                                            filter = FeedFilter.ALL
                                            selectedLeague = null
                                        }

                                        if (dayOffset == 0) {
                                            Box(
                                                Modifier
                                                    .width(1.dp)
                                                    .height(18.dp)
                                                    .background(White.copy(alpha = 0.12f))
                                            )
                                            FilterChipPill(
                                                label = tr("All", "الكل"),
                                                selected = filter == FeedFilter.ALL && selectedLeague == null,
                                                compact = true
                                            ) {
                                                filter = FeedFilter.ALL
                                                selectedLeague = null
                                            }
                                            FilterChipPill(
                                                label = if (liveCount > 0) tr("Live ($liveCount)", "مباشر ($liveCount)") else tr("Live", "مباشر"),
                                                selected = filter == FeedFilter.LIVE,
                                                compact = true
                                            ) { filter = FeedFilter.LIVE }
                                            FilterChipPill(
                                                label = tr("Upcoming", "القادمة"),
                                                selected = filter == FeedFilter.UPCOMING,
                                                compact = true
                                            ) { filter = FeedFilter.UPCOMING }
                                            FilterChipPill(
                                                label = tr("Finished", "انتهت"),
                                                selected = filter == FeedFilter.FINISHED,
                                                compact = true
                                            ) { filter = FeedFilter.FINISHED }
                                        }

                                        if (availableLeagues.size >= 2) {
                                            Box(
                                                Modifier
                                                    .width(1.dp)
                                                    .height(18.dp)
                                                    .background(White.copy(alpha = 0.12f))
                                            )
                                            availableLeagues.take(8).forEach { (leagueName, count) ->
                                                val isChosen = selectedLeague == leagueName
                                                FilterChipPill(
                                                    label = "$leagueName ($count)",
                                                    selected = isChosen,
                                                    compact = true
                                                ) {
                                                    selectedLeague = if (isChosen) null else leagueName
                                                }
                                            }
                                        }
                                    }

                                    if (!loading && !allFailed && dayOffset == 0 && feed.failures.isNotEmpty()) {
                                        Label(
                                            tr("Unavailable · ", "غير متاح · ") + feed.failures.joinToString(),
                                            12,
                                            Coral,
                                            modifier = Modifier.padding(horizontal = sidePad, vertical = 4.dp)
                                        )
                                    }

                                    LaunchedEffect(filter, selectedLeague, dayOffset) {
                                        listState.scrollToItem(0)
                                    }

                                    when {
                                        loading -> {
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .padding(horizontal = sidePad, vertical = 8.dp)
                                            ) {
                                                MatchesShimmer(metrics)
                                            }
                                        }

                                        !available -> {
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .padding(horizontal = sidePad, vertical = 8.dp)
                                                    .padding(bottom = contentBottomPadding),
                                                contentAlignment = Alignment.TopCenter
                                            ) {
                                                EmptyMatchesState(
                                                    sourcesEmpty = dayOffset == 0 && sources.isEmpty(),
                                                    searching = debouncedSearchQuery.isNotBlank(),
                                                    leagueFiltered = selectedLeague != null,
                                                    allFailed = allFailed,
                                                    filter = effectiveMatchFilter,
                                                    dayOffset = dayOffset,
                                                    focus = focus,
                                                    onClearLeague = { selectedLeague = null },
                                                    onResetToday = {
                                                        dayOffset = 0
                                                        filter = FeedFilter.ALL
                                                    },
                                                    onRetry = { retry++; onRefresh() },
                                                    onOpenExplore = { filter = FeedFilter.EXPLORE },
                                                    onOpenSettings = { settings = true }
                                                )
                                            }
                                        }

                                        else -> {
                                            val featured = remember(games.first(), stationsByKey) {
                                                enrichFixtureWithStationIndex(games.first(), stationsByKey)
                                            }
                                            val featuredHasCenter = hasMatchCenterFor(featured)
                                            val spotlightCount = if (metrics.useSplitHeroStage && games.size >= 3) 2 else 0
                                            val spotlightGames = remember(games, spotlightCount, stationsByKey) {
                                                if (spotlightCount == 0) emptyList()
                                                else games.drop(1).take(spotlightCount).map {
                                                    enrichFixtureWithStationIndex(it, stationsByKey)
                                                }
                                            }
                                            val rest = remember(games, spotlightGames.size) {
                                                games.drop(1 + spotlightGames.size)
                                            }
                                            val leagueGroups = remember(rest, ar) {
                                                rest.groupBy { canonicalLeagueTitle(it.league(ar), ar) }
                                                    .entries.toList()
                                            }
                                            val cols = metrics.matchGridColumns

                                            LazyColumn(
                                                state = listState,
                                                modifier = Modifier.fillMaxSize(),
                                                contentPadding = PaddingValues(
                                                    start = sidePad,
                                                    end = sidePad,
                                                    top = 8.dp,
                                                    bottom = contentBottomPadding
                                                ),
                                                verticalArrangement = Arrangement.spacedBy(if (tv) 18.dp else 16.dp)
                                            ) {
                                                item(key = "hero_stage_${featured.key}", contentType = "hero") {
                                                    if (spotlightGames.isNotEmpty()) {
                                                        Row(
                                                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                                                        ) {
                                                            Box(Modifier.weight(1.38f).fillMaxHeight()) {
                                                                Hero(
                                                                    game = featured,
                                                                    now = now,
                                                                    focus = focus,
                                                                    modifier = Modifier.fillMaxSize(),
                                                                    watch = { openMatch(featured) },
                                                                    details = { openMatch(featured) },
                                                                    onStats = if (featuredHasCenter) ({ openMatchCenter(featured) }) else null
                                                                )
                                                            }
                                                            Column(
                                                                Modifier.weight(1f).fillMaxHeight(),
                                                                verticalArrangement = Arrangement.spacedBy(12.dp)
                                                            ) {
                                                                Row(
                                                                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                                ) {
                                                                    Icon(Icons.Default.Bolt, null, tint = Lime, modifier = Modifier.size(16.dp))
                                                                    Label(
                                                                        when {
                                                                            spotlightGames.any { it.live } -> tr("Also Live", "مباشر أيضاً")
                                                                            effectiveMatchFilter == FeedFilter.FINISHED -> tr("Recent Results", "أبرز النتائج")
                                                                            else -> tr("Up Next", "المباريات التالية")
                                                                        },
                                                                        13,
                                                                        Lime,
                                                                        FontWeight.Bold
                                                                    )
                                                                }
                                                                spotlightGames.forEach { spot ->
                                                                    val spotHasCenter = hasMatchCenterFor(spot)
                                                                    GridMatchCard(
                                                                        game = spot,
                                                                        now = now,
                                                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                                                        onStats = if (spotHasCenter) ({ openMatchCenter(spot) }) else null,
                                                                        onClick = { openMatch(spot) }
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    } else {
                                                        Box(
                                                            Modifier
                                                                .fillMaxWidth()
                                                                .onFocusChanged {
                                                                    if (tv && it.hasFocus && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
                                                                        scope.launch { listState.animateScrollToItem(0) }
                                                                    }
                                                                }
                                                                .focusGroup()
                                                        ) {
                                                            Hero(
                                                                game = featured,
                                                                now = now,
                                                                focus = focus,
                                                                watch = { openMatch(featured) },
                                                                details = { openMatch(featured) },
                                                                onStats = if (featuredHasCenter) ({ openMatchCenter(featured) }) else null
                                                            )
                                                        }
                                                    }
                                                }

                                                leagueGroups.forEach { (leagueTitle, leagueMatches) ->
                                                    if (cols == 1) {
                                                        item(
                                                            key = "league_1col_$leagueTitle",
                                                            contentType = "league_group"
                                                        ) {
                                                            LeagueFixtureGroup(
                                                                title = leagueTitle,
                                                                matches = leagueMatches,
                                                                stationsByKey = stationsByKey,
                                                                hasMatchCenter = ::hasMatchCenterFor,
                                                                now = now,
                                                                onSelect = { openMatch(it) },
                                                                onStats = { fx -> openMatchCenter(fx) }
                                                            )
                                                        }
                                                    } else {
                                                        val firstLogo = leagueMatches.firstNotNullOfOrNull { it.leagueLogo }
                                                        val hasLive = leagueMatches.any { it.live }
                                                        item(
                                                            key = "league_hdr_$leagueTitle",
                                                            contentType = "league_header"
                                                        ) {
                                                            LeagueSectionHeader(
                                                                title = leagueTitle,
                                                                leagueLogo = firstLogo,
                                                                count = leagueMatches.size,
                                                                hasLive = hasLive,
                                                                tv = tv
                                                            )
                                                        }
                                                        val rows = leagueMatches.chunked(cols)
                                                        items(
                                                            items = rows,
                                                            key = { row -> "grid_${leagueTitle}_${row.first().key}" },
                                                            contentType = { "league_grid_row" }
                                                        ) { row ->
                                                            Row(
                                                                Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                            ) {
                                                                row.forEach { rawGame ->
                                                                    key(rawGame.key) {
                                                                        val enriched = remember(rawGame, stationsByKey) {
                                                                            enrichFixtureWithStationIndex(rawGame, stationsByKey)
                                                                        }
                                                                        val canStats = hasMatchCenterFor(enriched)
                                                                        if (tv) {
                                                                            TvMatchCard(
                                                                                game = enriched,
                                                                                modifier = Modifier.weight(1f),
                                                                                onStats = if (canStats) ({ openMatchCenter(enriched) }) else null,
                                                                                onClick = { openMatch(enriched) }
                                                                            )
                                                                        } else {
                                                                            GridMatchCard(
                                                                                game = enriched,
                                                                                now = now,
                                                                                modifier = Modifier.weight(1f),
                                                                                onStats = if (canStats) ({ openMatchCenter(enriched) }) else null,
                                                                                onClick = { openMatch(enriched) }
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (tv) {
                                matchesContent()
                            } else {
                                PullToRefreshBox(
                                    isRefreshing = matchRefreshing && feed.fixtures.isNotEmpty(),
                                    onRefresh = {
                                        retry++
                                        onRefresh()
                                    },
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    matchesContent()
                                }
                            }
                        }
                    }
                }
            }
        }

        // Compact Phone: Floating Glass Bottom Dock + Continue Watching Capsule
        if (metrics.isCompact) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.42f to Navy.copy(alpha = 0.88f),
                            1f to Navy
                        )
                    )
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp)
                    .padding(top = 18.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                lastPlayed?.let { lp ->
                    ContinueWatchingBar(
                        lastPlayed = lp,
                        onResume = {
                            val matchBroadcast = lp.fixture.broadcasts.firstOrNull {
                                it.source.entry.id == lp.providerId && it.ref == lp.ref
                            } ?: lp.fixture.broadcasts.firstOrNull { it.source.entry.id == lp.providerId }
                            watch(lp.fixture, matchBroadcast)
                        },
                        onDismiss = { dismissResume = lp }
                    )
                }
                FloatingGlassDock(
                    filter = filter,
                    liveCount = liveCount,
                    onSelectFilter = { next ->
                        filter = next
                        selectedLeague = null
                    }
                )
            }
        } else if (metrics.useNavigationRail && lastPlayed != null) {
            // Tablet / Foldable / Landscape: Non-intrusive corner mini-resume card
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(end = sidePad, bottom = 16.dp)
                    .widthIn(max = 390.dp)
            ) {
                ContinueWatchingBar(
                    lastPlayed = lastPlayed,
                    onResume = {
                        val matchBroadcast = lastPlayed.fixture.broadcasts.firstOrNull {
                            it.source.entry.id == lastPlayed.providerId && it.ref == lpRef(lastPlayed)
                        } ?: lastPlayed.fixture.broadcasts.firstOrNull { it.source.entry.id == lastPlayed.providerId }
                        watch(lastPlayed.fixture, matchBroadcast)
                    },
                    onDismiss = { dismissResume = lastPlayed }
                )
            }
        }

        if (!settings && selected == null && channelSheet == null && matchCenterTarget == null && exploreStack.isEmpty()) {
            UpdateGate(
                appUpdateState, deferredUpdate, onStartAppUpdate, onCancelAppUpdate,
                onOpenInstallPermission, onLater = { deferredUpdate = it }
            )
        }

        if (settings) {
            SettingsPanel(
                onCheckAppUpdate = onCheckAppUpdate,
                report = report,
                busy = busy,
                appUpdateState = appUpdateState,
                onStartAppUpdate = { release ->
                    deferredUpdate = 0L
                    onStartAppUpdate(release)
                },
                onCancelAppUpdate = onCancelAppUpdate,
                onOpenInstallPermission = onOpenInstallPermission,
                refresh = { retry++; onRefresh() },
                language = changeLanguage,
                dismiss = { settings = false },
                urls = urls,
                save = { id, url ->
                    urls = urls + (id to url)
                    context.preferences.edit().putString("url:$id", url).apply()
                },
                disabled = disabled,
                toggle = { id ->
                    disabled = if (id in disabled) disabled - id else disabled + id
                    context.preferences.edit().putStringSet("disabled", disabled).apply()
                },
                scheduleSource = scheduleSource,
                onScheduleSourceChange = { choice ->
                    scheduleSource = choice
                    context.preferences.edit().putString("schedule_source", choice).apply()
                }
            )
        }

        channelSheet?.let { program ->
            BroadcastPanel(
                game = program,
                current = null,
                dismiss = { channelSheet = null },
                channelsLoading = channelsLoading
            ) { chosen, _ ->
                watch(program, source = chosen)
            }
        }

        (schedule.firstOrNull { it.key == selected } ?: enrichedFeedFixtures.firstOrNull { it.key == selected })?.let { rawGame ->
            val game = remember(rawGame, stationsByKey) { enrichFixtureWithStationIndex(rawGame, stationsByKey) }
            val canShowCenter = hasMatchCenterFor(game)
            if (game.broadcasts.isNotEmpty()) {
                BroadcastPanel(
                    game = game,
                    current = null,
                    dismiss = { selected = null },
                    channelsLoading = channelsLoading,
                    onOpenStats = if (canShowCenter) {
                        {
                            selected = null
                            openMatchCenter(game)
                        }
                    } else null
                ) { chosen, _ ->
                    watch(game, source = chosen)
                }
            } else {
                MatchDetailsSheet(
                    game = game,
                    now = now,
                    channelsLoading = channelsLoading,
                    onOpenStats = if (canShowCenter) {
                        {
                            selected = null
                            openMatchCenter(game)
                        }
                    } else null,
                    onFindReplay = if (game.match.status == Status.FINISHED) {
                        { jumpToReplayFor(game) }
                    } else null,
                    onWatch = { chosen -> watch(game, chosen) },
                    onDismiss = { selected = null }
                )
            }
        }

        if (exploreStack.isNotEmpty() && matchCenterTarget == null) {
            ExploreEntityStackModal(
                stack = exploreStack,
                onPush = { dest -> exploreStack = (exploreStack + dest).takeLast(12) },
                onReplaceTop = { dest -> exploreStack = exploreStack.dropLast(1) + dest },
                onPop = { exploreStack = exploreStack.dropLast(1) },
                onCloseAll = { exploreStack = emptyList() },
                onInspectMatch = { ev ->
                    val standalone = enrichFixtureWithStationIndex(ev.toStandaloneFixture(), stationsByKey)
                    matchCenterTarget = Triple(standalone, ev, null)
                },
                onFindReplays = { q -> jumpToReplayQuery(q) }
            )
        }

        matchCenterTarget?.let { (targetGame, targetSofa, targetEspn) ->
            MatchCenterSheet(
                game = targetGame,
                sofascoreEvent = targetSofa,
                espnFallback = targetEspn,
                onWatch = if (targetGame.distinctProviderCount() > 0) {
                    {
                        matchCenterTarget = null
                        openMatch(targetGame)
                    }
                } else null,
                onFindReplay = { jumpToReplayFor(targetGame) },
                onExplore = { dest -> pushExplore(dest) },
                onDismiss = { matchCenterTarget = null }
            )
        }
    }
}

private fun lpRef(lp: LastPlayed): String = lp.ref

@Composable
private fun CompactTopBar(
    liveCount: Int,
    searchOpen: Boolean,
    matchRefreshing: Boolean,
    hasUpdateDot: Boolean,
    sidePad: Dp,
    onJumpLive: () -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(58.dp)
            .padding(horizontal = sidePad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Measure the three controls first, so live counts and larger fonts cannot hide Settings.
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
            val textBudget = if (liveCount > 0) 174 else 94
            val compactBrand = LocalWindowMetrics.current.widthDp < 232 + textBudget * fontScale
            Brand(compact = compactBrand)
            if (liveCount > 0) {
                Surface(
                    shape = Pill,
                    color = Coral.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Coral.copy(alpha = 0.36f)),
                    modifier = Modifier.action(Pill, Color.Transparent, click = onJumpLive)
                ) {
                    Row(
                        Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        PulsingDot(Coral, 6.dp)
                        Label(tr("$liveCount LIVE", "$liveCount مباشر"), 10, Coral, FontWeight.Black)
                    }
                }
            }
        }
        IconOrb(
            icon = if (searchOpen) Icons.Default.Close else Icons.Default.Search,
            description = tr("Search", "بحث"),
            size = 40.dp,
            active = searchOpen,
            onClick = onToggleSearch
        )
        if (matchRefreshing) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(Panel.copy(alpha = 0.85f), RoundedCornerShape(13.dp))
                    .border(1.dp, Lime.copy(alpha = 0.25f), RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(Modifier.size(17.dp), color = Lime, strokeWidth = 2.dp)
            }
        } else {
            IconOrb(
                icon = Icons.Default.Refresh,
                description = tr("Refresh", "تحديث"),
                size = 40.dp,
                onClick = onRefresh
            )
        }
        IconOrb(
            icon = Icons.Default.Settings,
            description = tr("Settings", "الإعدادات"),
            size = 40.dp,
            badgeDot = hasUpdateDot,
            onClick = onOpenSettings
        )
    }
}

@Composable
private fun WideTopHeader(
    filter: FeedFilter,
    dayOffset: Int,
    liveCount: Int,
    now: Long,
    ar: Boolean,
    activeProviderLabel: String?,
    searchOpen: Boolean,
    searchQuery: String,
    sidePad: Dp,
    onSearchChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val heading = when {
        filter == FeedFilter.CHANNELS -> tr("Live Channels", "القنوات المباشرة")
        filter == FeedFilter.EXPLORE -> tr("Explore Football", "استكشف عالم الكرة")
        filter == FeedFilter.REPLAYS -> tr("Full Match Replays", "أرشيف المباريات الكاملة")
        dayOffset == -1 -> tr("Yesterday's Results", "نتائج مباريات أمس")
        dayOffset == 1 -> tr("Tomorrow's Matches", "مباريات الغد")
        filter == FeedFilter.FINISHED -> tr("Finished Matches", "المباريات المنتهية")
        filter == FeedFilter.LIVE -> tr("Live Now", "مباريات مباشرة الآن")
        filter == FeedFilter.UPCOMING -> tr("Upcoming Kickoffs", "المباريات القادمة")
        else -> tr("Today's Matches", "مباريات اليوم")
    }
    val targetDateMs = now + dayOffset * 86_400_000L
    val dateSub = remember(targetDateMs, ar) { timeString(targetDateMs, "EEEE, d MMM", ar) }
    val badgeLabel = when (filter) {
        FeedFilter.CHANNELS -> null
        FeedFilter.EXPLORE -> "Sofascore"
        FeedFilter.REPLAYS -> "FootArchives"
        else -> activeProviderLabel
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = sidePad, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Label(heading, 22, White, FontWeight.Black)
                if (liveCount > 0 && filter != FeedFilter.CHANNELS && filter != FeedFilter.REPLAYS && filter != FeedFilter.EXPLORE) {
                    Surface(
                        shape = Pill,
                        color = Coral.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.36f))
                    ) {
                        Row(
                            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            PulsingDot(Coral, 6.dp)
                            Label(tr("$liveCount LIVE", "$liveCount مباشر"), 10, Coral, FontWeight.Black)
                        }
                    }
                }
            }
            val meta = listOfNotNull(dateSub, badgeLabel).joinToString("  ·  ")
            Label(meta, 12, Muted)
        }

        if (filter != FeedFilter.EXPLORE) {
            if (searchOpen) {
                SearchFieldBar(
                    query = searchQuery,
                    onQueryChange = onSearchChange,
                    isReplays = filter == FeedFilter.REPLAYS,
                    onClose = onToggleSearch,
                    modifier = Modifier.widthIn(min = 240.dp, max = 340.dp)
                )
            } else {
                Surface(
                    shape = Pill,
                    color = Panel,
                    border = BorderStroke(1.dp, White.copy(alpha = 0.10f)),
                    modifier = Modifier
                        .widthIn(min = 190.dp, max = 260.dp)
                        .action(Pill, Panel, click = onToggleSearch)
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Search, null, tint = Muted, modifier = Modifier.size(17.dp))
                        Label(
                            if (filter == FeedFilter.REPLAYS) {
                                tr("Search archive teams or cups…", "ابحث في الأرشيف عن فريق أو بطولة…")
                            } else {
                                tr("Search matches or TV…", "ابحث عن مباراة أو قناة…")
                            },
                            12,
                            Muted
                        )
                    }
                }
            }
        }

        if (badgeLabel != null) {
            Box(Modifier.action(Pill, Color.Transparent, click = onOpenSettings)) {
                SourceBadgePill(
                    text = badgeLabel,
                    highlighted = true
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvCommandTopBar(
    filter: FeedFilter,
    liveCount: Int,
    now: Long,
    ar: Boolean,
    searchOpen: Boolean,
    matchRefreshing: Boolean,
    hasUpdateDot: Boolean,
    loading: Boolean,
    available: Boolean,
    sidePad: Dp,
    contentFocus: FocusRequester,
    channelsFilterFocus: FocusRequester,
    exploreFilterFocus: FocusRequester,
    replaysFilterFocus: FocusRequester,
    endTabFocus: FocusRequester,
    searchFocus: FocusRequester,
    refreshFocus: FocusRequester,
    settingsFocus: FocusRequester,
    onSelectFilter: (FeedFilter) -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val downTarget: FocusRequester? = when {
        filter == FeedFilter.CHANNELS -> channelsFilterFocus
        filter == FeedFilter.EXPLORE -> exploreFilterFocus
        filter == FeedFilter.REPLAYS -> replaysFilterFocus
        !loading && available -> contentFocus
        else -> null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(74.dp)
            .padding(horizontal = sidePad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Brand()
        Spacer(Modifier.weight(1f))

        // Encapsulated Glass Tab Pill Bar (RTL-safe focus neighbors via start/end)
        Surface(
            shape = Pill,
            color = Panel.copy(alpha = 0.90f),
            border = BorderStroke(1.dp, White.copy(alpha = 0.10f))
        ) {
            Row(
                Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val tabs = listOf(
                    FeedFilter.ALL,
                    FeedFilter.LIVE,
                    FeedFilter.CHANNELS,
                    FeedFilter.EXPLORE,
                    FeedFilter.REPLAYS
                )
                tabs.forEach { tab ->
                    val current = when (tab) {
                        FeedFilter.ALL -> filter == FeedFilter.ALL || filter == FeedFilter.UPCOMING || filter == FeedFilter.FINISHED
                        else -> filter == tab
                    }
                    val isLastTab = tab == FeedFilter.REPLAYS
                    val text = when (tab) {
                        FeedFilter.ALL -> tr("Matches", "المباريات")
                        FeedFilter.LIVE -> if (liveCount > 0) tr("Live ($liveCount)", "مباشر ($liveCount)") else tr("Live", "مباشر")
                        FeedFilter.CHANNELS -> tr("Channels", "القنوات")
                        FeedFilter.EXPLORE -> tr("Explore", "استكشف")
                        FeedFilter.REPLAYS -> tr("Replays", "الأرشيف")
                        else -> ""
                    }
                    Row(
                        Modifier
                            .then(if (isLastTab) Modifier.focusRequester(endTabFocus) else Modifier)
                            .semantics { this.selected = current }
                            .focusProperties {
                                if (isLastTab) end = searchFocus
                                if (downTarget != null) down = downTarget
                            }
                            .action(
                                shape = Pill,
                                fill = if (current) Lime else Color.Transparent
                            ) { onSelectFilter(tab) }
                            .heightIn(min = 38.dp)
                            .padding(horizontal = 15.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (tab == FeedFilter.LIVE && liveCount > 0) {
                            PulsingDot(if (current) Navy else Coral, 6.dp)
                        }
                        Label(
                            value = text,
                            size = 15,
                            color = if (current) Navy else Muted,
                            weight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Label(timeString(now, "HH:mm", ar), 16, Muted, weight = FontWeight.Bold)

        IconOrb(
            icon = if (searchOpen) Icons.Default.Close else Icons.Default.Search,
            description = tr("Search", "بحث"),
            active = searchOpen,
            modifier = Modifier
                .focusRequester(searchFocus)
                .focusProperties {
                    start = endTabFocus
                    end = refreshFocus
                    if (downTarget != null) down = downTarget
                },
            onClick = onToggleSearch
        )
        if (matchRefreshing) {
            Box(
                Modifier
                    .size(42.dp)
                    .focusRequester(refreshFocus)
                    .background(Panel, RoundedCornerShape(13.dp))
                    .border(1.dp, Lime.copy(alpha = 0.3f), RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 2.dp)
            }
        } else {
            IconOrb(
                icon = Icons.Default.Refresh,
                description = tr("Refresh", "تحديث"),
                modifier = Modifier
                    .focusRequester(refreshFocus)
                    .focusProperties {
                        start = searchFocus
                        end = settingsFocus
                        if (downTarget != null) down = downTarget
                    },
                onClick = onRefresh
            )
        }
        IconOrb(
            icon = Icons.Default.Settings,
            description = tr("Settings", "الإعدادات"),
            badgeDot = hasUpdateDot,
            modifier = Modifier
                .focusRequester(settingsFocus)
                .focusProperties {
                    start = refreshFocus
                    if (downTarget != null) down = downTarget
                },
                onClick = onOpenSettings
        )
    }
}

@Composable
private fun AdaptiveNavigationRail(
    expanded: Boolean,
    filter: FeedFilter,
    liveCount: Int,
    searchOpen: Boolean,
    matchRefreshing: Boolean,
    hasUpdateDot: Boolean,
    catalogRevision: Long,
    onSelectFilter: (FeedFilter) -> Unit,
    onToggleSearch: () -> Unit,
    onRefresh: () -> Unit,
    onToggleLanguage: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val railWidth = if (expanded) 216.dp else 80.dp
    Row(
        Modifier
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
    ) {
        Column(
            Modifier
                .width(railWidth)
                .fillMaxHeight()
                .background(NavyElevated.copy(alpha = 0.92f))
                .padding(horizontal = if (expanded) 14.dp else 10.dp, vertical = 14.dp),
            horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (expanded) 4.dp else 0.dp, vertical = 4.dp),
                contentAlignment = if (expanded) Alignment.CenterStart else Alignment.Center
            ) {
                Brand(compact = !expanded)
            }

            Spacer(Modifier.height(16.dp))

            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                RailNavItem(
                    icon = Icons.Default.SportsSoccer,
                    label = tr("Matches", "المباريات"),
                    selected = filter == FeedFilter.ALL || filter == FeedFilter.UPCOMING || filter == FeedFilter.FINISHED,
                    expanded = expanded,
                    onClick = { onSelectFilter(FeedFilter.ALL) }
                )
                RailNavItem(
                    icon = Icons.Default.Bolt,
                    label = tr("Live Now", "مباشر"),
                    selected = filter == FeedFilter.LIVE,
                    expanded = expanded,
                    badgeCount = liveCount,
                    badgeColor = Coral,
                    onClick = { onSelectFilter(FeedFilter.LIVE) }
                )
                RailNavItem(
                    icon = Icons.Default.LiveTv,
                    label = tr("Channels", "القنوات"),
                    selected = filter == FeedFilter.CHANNELS,
                    expanded = expanded,
                    onClick = { onSelectFilter(FeedFilter.CHANNELS) }
                )
                RailNavItem(
                    icon = Icons.Default.Explore,
                    label = tr("Explore", "استكشف"),
                    selected = filter == FeedFilter.EXPLORE,
                    expanded = expanded,
                    onClick = { onSelectFilter(FeedFilter.EXPLORE) }
                )
                RailNavItem(
                    icon = Icons.Default.VideoLibrary,
                    label = tr("Replays", "الأرشيف"),
                    selected = filter == FeedFilter.REPLAYS,
                    expanded = expanded,
                    onClick = { onSelectFilter(FeedFilter.REPLAYS) }
                )
            }

            Spacer(Modifier.weight(1f))

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(White.copy(alpha = 0.08f))
            )

            Spacer(Modifier.height(10.dp))

            if (expanded) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RailUtilityRow(
                        icon = Icons.Default.Language,
                        label = tr("العربية", "English"),
                        onClick = onToggleLanguage
                    )
                    RailUtilityRow(
                        icon = Icons.Default.Refresh,
                        label = if (matchRefreshing) tr("Refreshing…", "جارٍ التحديث…") else tr("Refresh", "تحديث"),
                        spinning = matchRefreshing,
                        onClick = onRefresh
                    )
                    RailUtilityRow(
                        icon = Icons.Default.Settings,
                        label = tr("Settings", "الإعدادات"),
                        subtitle = if (catalogRevision > 0L) "Catalog $catalogRevision" else null,
                        badgeDot = hasUpdateDot,
                        onClick = onOpenSettings
                    )
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    IconOrb(
                        icon = if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                        description = tr("Search", "بحث"),
                        size = 40.dp,
                        active = searchOpen,
                        onClick = onToggleSearch
                    )
                    if (matchRefreshing) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .background(Panel, RoundedCornerShape(13.dp))
                                .border(1.dp, Lime.copy(alpha = 0.28f), RoundedCornerShape(13.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(Modifier.size(17.dp), color = Lime, strokeWidth = 2.dp)
                        }
                    } else {
                        IconOrb(
                            icon = Icons.Default.Refresh,
                            description = tr("Refresh", "تحديث"),
                            size = 40.dp,
                            onClick = onRefresh
                        )
                    }
                    IconOrb(
                        icon = Icons.Default.Settings,
                        description = tr("Settings", "الإعدادات"),
                        size = 40.dp,
                        badgeDot = hasUpdateDot,
                        onClick = onOpenSettings
                    )
                }
            }
        }
        Box(
            Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(White.copy(alpha = 0.08f))
        )
    }
}

@Composable
private fun RailNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    expanded: Boolean,
    badgeCount: Int = 0,
    badgeColor: Color = Coral,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    val ink = if (selected) Navy else Muted
    val bg = if (selected) Lime else Color.Transparent
    if (expanded) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .then(
                    if (!selected) Modifier.border(1.dp, White.copy(alpha = 0.06f), shape)
                    else Modifier
                )
                .action(shape, bg, click = onClick)
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, null, tint = if (selected) Navy else White, modifier = Modifier.size(19.dp))
            Label(label, 14, if (selected) Navy else White, FontWeight.Bold, modifier = Modifier.weight(1f))
            if (badgeCount > 0) {
                Surface(
                    shape = Pill,
                    color = if (selected) Navy.copy(alpha = 0.16f) else badgeColor.copy(alpha = 0.18f)
                ) {
                    Label(
                        "$badgeCount",
                        11,
                        if (selected) Navy else badgeColor,
                        FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
    } else {
        Box(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .action(shape, if (selected) Lime else Panel.copy(alpha = 0.5f), click = onClick)
                    .padding(vertical = 7.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(icon, null, tint = ink, modifier = Modifier.size(19.dp))
                Label(label, 10, ink, FontWeight.Bold, center = true)
            }
            if (badgeCount > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 6.dp)
                        .background(if (selected) Navy else badgeColor, Pill)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Label("$badgeCount", 9, if (selected) Lime else White, FontWeight.Black)
                }
            }
        }
    }
}

@Composable
private fun RailUtilityRow(
    icon: ImageVector,
    label: String,
    subtitle: String? = null,
    spinning: Boolean = false,
    badgeDot: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(13.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .action(shape, White.copy(alpha = 0.04f), click = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (spinning) {
            CircularProgressIndicator(Modifier.size(17.dp), color = Lime, strokeWidth = 2.dp)
        } else {
            Icon(icon, null, tint = Muted, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Label(label, 13, White, FontWeight.SemiBold)
            if (!subtitle.isNullOrBlank()) {
                Label(subtitle, 10, Dim)
            }
        }
        if (badgeDot) {
            Box(Modifier.size(8.dp).background(Lime, CircleShape))
        }
    }
}

@Composable
private fun SearchFieldBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isReplays: Boolean = false,
    onClose: (() -> Unit)? = null
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        modifier = modifier,
        placeholder = {
            Label(
                if (isReplays) {
                    tr("Search archive teams, World Cup, UCL…", "ابحث في الأرشيف عن فريق أو كأس العالم أو دوري أبطال…")
                } else {
                    tr("Search teams, leagues, or channels", "ابحث عن فريق أو دوري أو قناة")
                },
                13,
                Muted
            )
        },
        leadingIcon = { Icon(Icons.Default.Search, null, tint = Lime, modifier = Modifier.size(19.dp)) },
        trailingIcon = if (query.isNotEmpty() || onClose != null) {
            {
                Box(
                    Modifier
                        .size(34.dp)
                        .action(CircleShape) {
                            if (query.isNotEmpty()) onQueryChange("") else onClose?.invoke()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Close, null, tint = Muted, modifier = Modifier.size(17.dp))
                }
            }
        } else null,
        shape = RoundedCornerShape(15.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Panel,
            unfocusedContainerColor = Panel,
            focusedTextColor = White,
            unfocusedTextColor = White,
            cursorColor = Lime,
            focusedBorderColor = Lime,
            unfocusedBorderColor = White.copy(alpha = 0.12f)
        )
    )
}

@Composable
private fun EmptyMatchesState(
    sourcesEmpty: Boolean,
    searching: Boolean,
    leagueFiltered: Boolean,
    allFailed: Boolean,
    filter: FeedFilter,
    dayOffset: Int,
    focus: FocusRequester,
    onClearLeague: () -> Unit,
    onResetToday: () -> Unit,
    onRetry: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Panel.copy(alpha = 0.75f),
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
        modifier = Modifier
            .padding(top = 36.dp)
            .widthIn(max = 460.dp)
            .fillMaxWidth()
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier
                    .size(52.dp)
                    .background(Lime.copy(alpha = 0.12f), CircleShape)
                    .border(1.dp, Lime.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.SportsSoccer, null, tint = Lime, modifier = Modifier.size(26.dp))
            }
            val title = when {
                sourcesEmpty -> tr("No active providers", "لا توجد مصادر مفعّلة")
                searching -> tr("No matching fixtures", "لا توجد مباريات مطابقة")
                leagueFiltered -> tr("No fixtures in this league", "لا توجد مباريات في هذه البطولة")
                allFailed -> tr("Matches unavailable", "المباريات غير متاحة")
                dayOffset == -1 -> tr("No finished matches found", "لا توجد مباريات مسجّلة لأمس")
                dayOffset == 1 -> tr("No scheduled matches yet", "لم تُدرج مباريات الغد بعد")
                filter == FeedFilter.LIVE -> tr("No live matches right now", "لا توجد مباريات مباشرة حالياً")
                filter == FeedFilter.UPCOMING -> tr("No upcoming matches", "لا توجد مباريات قادمة")
                filter == FeedFilter.FINISHED -> tr("No finished matches today", "لا توجد مباريات منتهية اليوم")
                else -> tr("No matches today", "لا توجد مباريات اليوم")
            }
            Label(title, 19, weight = FontWeight.Bold, center = true)
            Label(
                when {
                    searching -> tr("Try another team, or search clubs & players in Explore.", "جرّب اسماً آخر أو ابحث عن الأندية واللاعبين في استكشف.")
                    leagueFiltered -> tr("Show all competitions to browse the schedule.", "اعرض كل البطولات لتصفح الجدول.")
                    allFailed -> tr("Check your connection and try again.", "تحقق من اتصالك وحاول مجدداً.")
                    sourcesEmpty -> tr("Enable a provider in Settings.", "فعّل أحد المصادر من الإعدادات.")
                    else -> tr("Explore clubs, standings & players or check back later.", "استكشف الأندية والترتيب واللاعبين أو عد لاحقاً.")
                },
                13,
                Muted,
                lines = 2,
                center = true
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    leagueFiltered -> Action(tr("All leagues", "كل البطولات"), Modifier.focusRequester(focus), primary = true, onClick = onClearLeague)
                    dayOffset != 0 -> Action(tr("Today", "اليوم"), Modifier.focusRequester(focus), primary = true, onClick = onResetToday)
                    sourcesEmpty -> Action(tr("Settings", "الإعدادات"), Modifier.focusRequester(focus), primary = true, onClick = onOpenSettings)
                    else -> Action(tr("Retry", "إعادة المحاولة"), Modifier.focusRequester(focus), primary = true, onClick = onRetry)
                }
                Action(tr("Explore", "استكشف"), onClick = onOpenExplore)
            }
        }
    }
}

private fun Fixture.distinctProviderCount(): Int =
    broadcasts.map { it.source.entry.id }.distinct().size + webBroadcasts.size

private fun Fixture.providerNames() =
    (broadcasts.map { it.source.entry.name } + webBroadcasts.map { it.providerName }).distinct()

private fun Fixture.bestQualityLabel(): String? =
    broadcasts.maxByOrNull { it.qualityRank }?.qualityLabel

private fun canonicalLeagueTitle(raw: String, ar: Boolean): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return if (ar) "مباريات أخرى" else "Other Matches"
    val norm = normalizedToken(trimmed)
    return when {
        norm == "الدوريالانجليزي" || norm == "الدوريالانجليزيالممتاز" -> "الدوري الإنجليزي الممتاز"
        norm == "الدوريالاسباني" || norm == "الدوريالاسبانيالممتاز" -> "الدوري الإسباني"
        norm == "الدوريالايطالي" || norm == "الدوريالايطاليالممتاز" -> "الدوري الإيطالي"
        norm == "الدوريالالماني" -> "الدوري الألماني"
        norm == "الدوريالفرنسي" -> "الدوري الفرنسي"
        else -> trimmed
    }
}

@Composable
private fun ContinueWatchingBar(
    lastPlayed: LastPlayed,
    onResume: () -> Unit,
    onDismiss: () -> Unit
) {
    val ar = LocalArabic.current
    val shape = RoundedCornerShape(18.dp)
    val fx = lastPlayed.fixture
    Surface(
        shape = shape,
        color = GlassSurface,
        border = BorderStroke(1.dp, Lime.copy(alpha = 0.34f)),
        shadowElevation = 12.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onResume)
                .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (fx.isChannel) {
                ChannelLogo(imageUrl = fx.logoUrl ?: fx.homeLogo, name = fx.channel.orEmpty(), size = 38.dp)
            } else {
                TeamCrest(fx.homeLogo, fx.homeMark, fx.match.home.name, 34.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val title = fx.channel ?: "${fx.home(ar)} vs ${fx.away(ar)}"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PulsingDot(Coral, 6.dp)
                    Label(title, 12, White, FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                }
                val sub = listOfNotNull(
                    tr("Resume", "متابعة"),
                    lastPlayed.providerName,
                    lastPlayed.qualityLabel
                ).joinToString(" · ")
                Label(sub, 11, Lime)
            }
            Box(
                Modifier
                    .size(34.dp)
                    .background(Lime, CircleShape)
                    .clickable(onClick = onResume),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, null, tint = Navy, modifier = Modifier.size(20.dp))
            }
            Box(
                Modifier
                    .size(32.dp)
                    .action(CircleShape, Color.Transparent, click = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, tr("Dismiss", "إغلاق"), tint = Muted, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun FloatingGlassDock(
    filter: FeedFilter,
    liveCount: Int,
    onSelectFilter: (FeedFilter) -> Unit
) {
    Surface(
        shape = Pill,
        color = GlassSurface,
        border = BorderStroke(1.dp, White.copy(alpha = 0.14f)),
        shadowElevation = 16.dp
    ) {
        Row(
            Modifier.padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DockItem(
                icon = Icons.Default.SportsSoccer,
                label = tr("Matches", "المباريات"),
                badgeCount = liveCount,
                selected = filter != FeedFilter.CHANNELS && filter != FeedFilter.EXPLORE && filter != FeedFilter.REPLAYS,
                onClick = { onSelectFilter(FeedFilter.ALL) }
            )
            DockItem(
                icon = Icons.Default.LiveTv,
                label = tr("Channels", "القنوات"),
                selected = filter == FeedFilter.CHANNELS,
                onClick = { onSelectFilter(FeedFilter.CHANNELS) }
            )
            DockItem(
                icon = Icons.Default.Explore,
                label = tr("Explore", "استكشف"),
                selected = filter == FeedFilter.EXPLORE,
                onClick = { onSelectFilter(FeedFilter.EXPLORE) }
            )
            DockItem(
                icon = Icons.Default.VideoLibrary,
                label = tr("Replays", "الأرشيف"),
                selected = filter == FeedFilter.REPLAYS,
                onClick = { onSelectFilter(FeedFilter.REPLAYS) }
            )
        }
    }
}

@Composable
private fun DockItem(
    icon: ImageVector,
    label: String,
    badgeCount: Int = 0,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tint = if (selected) Navy else Muted
    Row(
        Modifier
            .height(42.dp)
            .action(Pill, if (selected) Lime else Color.Transparent, click = onClick)
            .padding(horizontal = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Label(label, 11, tint, FontWeight.Bold)
        if (badgeCount > 0) {
            Box(
                Modifier
                    .background(if (selected) Navy.copy(alpha = 0.18f) else Coral.copy(alpha = 0.20f), Pill)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Label("$badgeCount", 9, if (selected) Navy else Coral, FontWeight.Black)
            }
        }
    }
}

@Composable
private fun MatchDetailsSheet(
    game: Fixture,
    now: Long,
    channelsLoading: Boolean,
    onOpenStats: (() -> Unit)? = null,
    onFindReplay: (() -> Unit)? = null,
    onWatch: (Broadcast) -> Unit,
    onDismiss: () -> Unit
) {
    val ar = LocalArabic.current
    val focus = remember { FocusRequester() }
    val isFinished = game.match.status == Status.FINISHED
    val providerOptions = remember(game.broadcasts) {
        game.broadcasts.groupBy { it.source.entry.id }.values.map { group -> group.maxBy { it.qualityRank } }
    }
    Sheet(tr("Match details", "تفاصيل المباراة"), onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.homeLogo, game.homeMark, game.home(ar), 54.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.home(ar), 13, weight = FontWeight.Bold, center = true, lines = 2)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
                        when {
                            game.live -> LiveTag(game.match.minute, true, isBreak = game.match.status == Status.BREAK)
                            isFinished -> FinishedTag(large = true)
                            else -> Label(kickoff(game, now), 12, Lime, FontWeight.Bold, center = true)
                        }
                        Spacer(Modifier.height(5.dp))
                        Label(game.score(ar), 24, White, FontWeight.Black)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.awayLogo, game.awayMark, game.away(ar), 54.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.away(ar), 13, weight = FontWeight.Bold, center = true, lines = 2)
                    }
                }
            }
        }
        if (onOpenStats != null) {
            Action(
                text = tr("Match Center · Lineups & stats", "مركز المباراة · التشكيلة والإحصائيات"),
                modifier = Modifier.fillMaxWidth().then(
                    if (providerOptions.isEmpty() && game.webBroadcasts.isEmpty()) Modifier.focusRequester(focus) else Modifier
                ),
                primary = providerOptions.isEmpty() && game.webBroadcasts.isEmpty(),
                icon = { Icon(Icons.Default.QueryStats, null, Modifier.size(18.dp), tint = it) },
                onClick = onOpenStats
            )
        }
        if (onFindReplay != null) {
            Action(
                text = tr("Find Full Match Replay", "البحث عن إعادة المباراة كاملة"),
                modifier = Modifier.fillMaxWidth(),
                icon = { Icon(Icons.Default.VideoLibrary, null, Modifier.size(18.dp), tint = it) },
                onClick = onFindReplay
            )
        }
        if (game.league(ar).isNotBlank() || !game.broadcastChannel.isNullOrBlank() || !game.commentary.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Navy,
                border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (game.league(ar).isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!game.leagueLogo.isNullOrBlank()) TeamCrest(game.leagueLogo, 0, game.league(ar), 22.dp)
                            Label(game.league(ar), 14, Lime, FontWeight.SemiBold)
                        }
                    }
                    if (!game.broadcastChannel.isNullOrBlank() || !game.commentary.isNullOrBlank()) {
                        val info = listOfNotNull(game.broadcastChannel, game.commentary).joinToString("  ·  ")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Tv, null, tint = Muted, modifier = Modifier.size(15.dp))
                            Label(info, 13, White)
                        }
                    }
                }
            }
        }
        WebWatchActions(game, focus)
        if (providerOptions.isNotEmpty() && !isFinished) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(
                    tr("Open channel directly or wait for kickoff.", "افتح القناة مباشرة أو عند انطلاق المباراة."),
                    13,
                    Muted,
                    modifier = Modifier.weight(1f),
                    lines = 2
                )
                if (channelsLoading) CircularProgressIndicator(Modifier.size(16.dp), color = Lime, strokeWidth = 2.dp)
            }
            providerOptions.forEachIndexed { idx, option ->
                Action(
                    text = listOfNotNull(option.source.entry.name, option.qualityLabel).joinToString(" · "),
                    modifier = Modifier.fillMaxWidth().then(if (idx == 0) Modifier.focusRequester(focus) else Modifier),
                    primary = idx == 0,
                    icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) }
                ) { onWatch(option) }
            }
            if (LocalTv.current) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        } else if (game.webBroadcasts.isNotEmpty()) {
            if (LocalTv.current) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        } else {
            if (!isFinished) {
                Label(
                    tr("Channel will appear when available.", "ستظهر القناة الناقلة عند توفرها."),
                    14,
                    Muted,
                    lines = 2
                )
            }
            if (LocalTv.current) {
                if (onOpenStats == null) {
                    Action(tr("Close", "إغلاق"), Modifier.fillMaxWidth().focusRequester(focus), onClick = onDismiss)
                }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            }
        }
    }
}

internal fun timeString(ms: Long, pattern: String, ar: Boolean) =
    SimpleDateFormat(pattern, if (ar) Locale("ar") else Locale.ENGLISH).format(Date(ms))

internal fun formatCountdown(kickoffMs: Long, now: Long, ar: Boolean): String? {
    val diff = kickoffMs - now
    if (diff <= 0L || diff > 24 * 60 * 60_000L) return null
    val totalMinutes = (diff / 60_000L).toInt()
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60
    return when {
        totalMinutes < 2 -> if (ar) "الآن" else "Soon"
        hours == 0 -> if (ar) "${mins} د" else "${mins}m"
        mins == 0 -> if (ar) "${hours} س" else "${hours}h"
        else -> if (ar) "${hours} س ${mins} د" else "${hours}h ${mins}m"
    }
}

@Composable
private fun kickoff(game: Fixture, now: Long): String {
    val ar = LocalArabic.current
    val start = game.match.kickoffUtc ?: return tr("Time TBC", "لم يحدد")
    val sameDay = timeString(start, "yyyyMMdd", ar) == timeString(now, "yyyyMMdd", ar)
    val prefix = when {
        sameDay -> ""
        start > now -> tr("Tomorrow ", "غداً ")
        else -> timeString(start, "d MMM ", ar)
    }
    val clock = prefix + timeString(start, "HH:mm", ar)
    val rel = formatCountdown(start, now, ar)
    return if (rel != null) "$rel · $clock" else clock
}

@Composable
internal fun LiveTag(minute: Int?, large: Boolean = false, isBreak: Boolean = false) {
    val ar = LocalArabic.current
    val accent = if (isBreak) Gold else Coral
    Row(
        Modifier
            .then(
                if (large) Modifier
                    .background(accent.copy(alpha = .16f), Pill)
                    .border(1.dp, accent.copy(alpha = 0.42f), Pill)
                    .padding(horizontal = 11.dp, vertical = 4.dp)
                else Modifier
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!isBreak) {
            PulsingDot(Coral, 6.dp)
            Spacer(Modifier.width(6.dp))
        }
        val text = if (isBreak) {
            tr("HT", "استراحة")
        } else {
            tr("LIVE", "مباشر") + (minute?.let { "  " + String.format(if (ar) Locale("ar") else Locale.US, "%d′", it) } ?: "")
        }
        Label(
            text,
            if (large || LocalTv.current) 12 else 11,
            accent,
            FontWeight.Black
        )
    }
}

@Composable
private fun FinishedTag(large: Boolean = false) {
    Surface(
        shape = Pill,
        color = White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, White.copy(alpha = 0.16f))
    ) {
        Label(
            tr("FT", "انتهت"),
            if (large || LocalTv.current) 11 else 10,
            Muted,
            FontWeight.Black,
            modifier = Modifier.padding(
                horizontal = if (large) 10.dp else 8.dp,
                vertical = if (large) 3.dp else 2.dp
            )
        )
    }
}

@Composable
private fun Hero(
    game: Fixture,
    now: Long,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    watch: () -> Unit,
    details: () -> Unit,
    onStats: (() -> Unit)? = null
) {
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val ar = LocalArabic.current
    val score = game.match
    val isFinished = score.status == Status.FINISHED
    val providerNames = remember(game.broadcasts, game.webBroadcasts, isFinished) {
        if (isFinished) emptyList() else game.providerNames()
    }
    val providerCount = providerNames.size
    val bestQuality = remember(game.broadcasts, isFinished) {
        if (isFinished) null else game.bestQualityLabel()
    }
    val heroAction = when {
        providerCount > 0 -> watch
        isFinished && onStats != null -> onStats
        else -> details
    }
    val heroShape = RoundedCornerShape(24.dp)

    val crestSize = when (metrics.formFactor) {
        FormFactor.TV -> 78.dp
        FormFactor.EXPANDED -> 70.dp
        FormFactor.MEDIUM -> 64.dp
        FormFactor.COMPACT -> 58.dp
    }
    val scoreSize = when (metrics.formFactor) {
        FormFactor.TV -> if (game.live || isFinished) 46 else 38
        FormFactor.EXPANDED -> if (game.live || isFinished) 38 else 30
        FormFactor.MEDIUM -> if (game.live || isFinished) 34 else 28
        FormFactor.COMPACT -> if (game.live || isFinished) 30 else 25
    }
    val teamTextSize = when (metrics.formFactor) {
        FormFactor.TV -> 18
        FormFactor.EXPANDED -> 16
        else -> 14
    }

    Box(
        modifier
            .fillMaxWidth()
            .then(
                if (tv && onStats == null) Modifier
                    .focusRequester(focus)
                    .action(heroShape, Color.Transparent, scaleOnTvFocus = true, click = heroAction)
                else Modifier.clip(heroShape)
            )
            .border(
                1.dp,
                if (game.live) Coral.copy(alpha = 0.32f) else White.copy(alpha = 0.13f),
                heroShape
            )
    ) {
        MatchBackdrop(isLive = game.live)
        if (!tv) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(game) {
                        detectTapGestures { heroAction() }
                    }
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (tv || metrics.isExpanded) 24.dp else 16.dp,
                    vertical = if (tv || metrics.isExpanded) 18.dp else 15.dp
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Competition Pill
            Surface(
                shape = Pill,
                color = Navy.copy(alpha = 0.52f),
                border = BorderStroke(1.dp, White.copy(alpha = 0.10f))
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (!game.leagueLogo.isNullOrBlank()) TeamCrest(game.leagueLogo, 0, game.league(ar), 18.dp)
                    else LineIcon(Lime, cup = true)
                    Label(
                        game.league(ar).ifBlank { tr("Featured Match", "مباراة مميزة") },
                        12,
                        White,
                        FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(if (tv) 14.dp else 12.dp))

            // Center Matchup Scoreboard
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth(if (tv) .90f else 1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    @Composable
                    fun RowScope.team(name: String, logo: String?, mark: Int, rawName: String) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            TeamCrest(logo, mark, rawName, crestSize)
                            Spacer(Modifier.height(8.dp))
                            Label(name, teamTextSize, weight = FontWeight.Bold, center = true, lines = 2)
                        }
                    }

                    team(game.home(ar), game.homeLogo, game.homeMark, score.home.name)
                    Column(Modifier.weight(.90f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (game.live) {
                            LiveTag(score.minute, true, isBreak = score.status == Status.BREAK)
                            Spacer(Modifier.height(6.dp))
                            Label(game.score(ar), scoreSize, weight = FontWeight.Black, center = true)
                        } else if (isFinished) {
                            FinishedTag(large = true)
                            Spacer(Modifier.height(6.dp))
                            Label(game.score(ar), scoreSize, White, weight = FontWeight.Black, center = true)
                        } else {
                            Surface(
                                shape = Pill,
                                color = Lime.copy(alpha = 0.13f),
                                border = BorderStroke(1.dp, Lime.copy(alpha = 0.34f))
                            ) {
                                Label(
                                    score.kickoffUtc?.let { formatCountdown(it, now, ar) } ?: tr("Kickoff", "تبدأ"),
                                    11,
                                    Lime,
                                    FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Label(
                                score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "لم يحدد"),
                                scoreSize,
                                White,
                                weight = FontWeight.Black
                            )
                        }
                    }
                    team(game.away(ar), game.awayLogo, game.awayMark, score.away.name)
                }
            }

            Spacer(Modifier.height(14.dp))

            // Footer Metadata & Actions
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Navy.copy(alpha = 0.42f), RoundedCornerShape(16.dp))
                    .border(1.dp, White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (!game.broadcastChannel.isNullOrBlank()) {
                        Icon(Icons.Default.Tv, null, tint = Muted, modifier = Modifier.size(14.dp))
                        Label(
                            game.broadcastChannel!!,
                            12,
                            White,
                            FontWeight.SemiBold,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    QualityBadgePill(bestQuality)
                    if (providerCount > 0) {
                        SourceBadgePill(
                            text = when (providerCount) {
                                1 -> providerNames.first()
                                else -> tr("$providerCount sources", "$providerCount مصادر")
                            },
                            highlighted = providerCount > 1
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                val ctaText = when {
                    isFinished -> tr("Summary", "الملخص")
                    providerCount == 0 -> tr("Details", "التفاصيل")
                    providerCount > 1 -> if (game.live) tr("Watch", "شاهد") else tr("Sources", "المصادر")
                    game.live -> tr("Watch live", "شاهد الآن")
                    else -> tr("Open", "فتح")
                }
                val ctaPrimary = providerCount > 0 || (isFinished && onStats != null)
                if (tv) {
                    if (onStats != null && !isFinished) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Action(
                                text = ctaText,
                                modifier = Modifier.focusRequester(focus),
                                primary = ctaPrimary,
                                compact = true,
                                icon = if (providerCount > 0) ({ Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), tint = it) }) else null,
                                onClick = heroAction
                            )
                            Action(
                                text = tr("Stats", "الإحصائيات"),
                                compact = true,
                                icon = { Icon(Icons.Default.QueryStats, null, Modifier.size(17.dp), tint = it) },
                                onClick = onStats
                            )
                        }
                    } else if (onStats != null && isFinished) {
                        Action(
                            text = tr("Match Center", "مركز المباراة"),
                            modifier = Modifier.focusRequester(focus),
                            primary = true,
                            compact = true,
                            icon = { Icon(Icons.Default.QueryStats, null, Modifier.size(17.dp), tint = it) },
                            onClick = onStats
                        )
                    } else {
                        Row(
                            Modifier
                                .heightIn(min = 38.dp)
                                .background(if (ctaPrimary) Lime else White.copy(alpha = 0.08f), Pill)
                                .border(1.dp, if (ctaPrimary) Lime.copy(alpha = 0.4f) else White.copy(alpha = 0.12f), Pill)
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val ink = if (ctaPrimary) Navy else White
                            if (providerCount > 0) Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), tint = ink)
                            Label(ctaText, 13, ink, FontWeight.Bold)
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onStats != null && !isFinished) {
                            IconOrb(
                                icon = Icons.Default.QueryStats,
                                description = tr("Match stats", "إحصائيات المباراة"),
                                size = 38.dp,
                                active = true,
                                onClick = onStats
                            )
                        }
                        Action(
                            text = ctaText,
                            modifier = Modifier.focusRequester(focus),
                            primary = ctaPrimary,
                            compact = true,
                            icon = when {
                                providerCount > 0 -> ({ Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), tint = it) })
                                isFinished && onStats != null -> ({ Icon(Icons.Default.QueryStats, null, Modifier.size(17.dp), tint = it) })
                                else -> null
                            },
                            onClick = heroAction
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LeagueSectionHeader(
    title: String,
    leagueLogo: String?,
    count: Int,
    hasLive: Boolean,
    tv: Boolean = false
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .size(width = 3.5.dp, height = if (tv) 16.dp else 14.dp)
                .background(if (hasLive) Coral else Lime, Pill)
        )
        if (!leagueLogo.isNullOrBlank()) {
            TeamCrest(leagueLogo, 0, title, if (tv) 22.dp else 18.dp)
        }
        Label(
            value = title,
            size = if (tv) 16 else 13,
            color = if (tv) White else Muted,
            weight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        Surface(
            shape = Pill,
            color = White.copy(alpha = 0.06f)
        ) {
            Label(
                "$count",
                11,
                Dim,
                FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

/** Rich touch card for Tablet, Foldable, and Landscape Phone multi-column match grids. */
@Composable
private fun GridMatchCard(
    game: Fixture,
    now: Long,
    modifier: Modifier = Modifier,
    onStats: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val ar = LocalArabic.current
    val score = game.match
    val isFinished = score.status == Status.FINISHED
    val hasGoals = score.home.goals != null && score.away.goals != null
    val providerNames = remember(game.broadcasts, game.webBroadcasts, isFinished) {
        if (isFinished) emptyList() else game.providerNames()
    }
    val providerCount = providerNames.size
    val bestQuality = remember(game.broadcasts, isFinished) {
        if (isFinished) null else game.bestQualityLabel()
    }
    val shape = RoundedCornerShape(18.dp)

    Surface(
        shape = shape,
        color = Panel,
        border = BorderStroke(1.dp, if (game.live) Coral.copy(alpha = 0.34f) else White.copy(alpha = 0.08f)),
        modifier = modifier.action(shape, Panel, click = onClick)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top Status + Broadcast Info
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (game.live) {
                    LiveTag(score.minute, isBreak = score.status == Status.BREAK)
                } else if (isFinished) {
                    FinishedTag()
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Label(
                            score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "—"),
                            12,
                            White,
                            FontWeight.Bold
                        )
                        score.kickoffUtc?.let { formatCountdown(it, now, ar) }?.let { rel ->
                            Label("· $rel", 11, Lime, FontWeight.SemiBold)
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    QualityBadgePill(bestQuality)
                    if (providerCount > 0) {
                        SourceBadgePill(
                            text = when (providerCount) {
                                1 -> providerNames.first()
                                else -> tr("$providerCount sources", "$providerCount مصادر")
                            },
                            highlighted = providerCount > 1
                        )
                    }
                }
            }

            // Stacked Team Rows with Aligned Scores
            CompositionLocalProvider(LocalLayoutDirection provides if (ar) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        TeamCrest(game.homeLogo, game.homeMark, score.home.name, 24.dp)
                        Label(game.home(ar), 14, White, FontWeight.Bold, modifier = Modifier.weight(1f))
                        if ((game.live || isFinished) && hasGoals) {
                            Label(
                                String.format(if (ar) Locale("ar") else Locale.US, "%d", score.home.goals),
                                15,
                                White,
                                FontWeight.Black
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        TeamCrest(game.awayLogo, game.awayMark, score.away.name, 24.dp)
                        Label(game.away(ar), 14, Muted, FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if ((game.live || isFinished) && hasGoals) {
                            Label(
                                String.format(if (ar) Locale("ar") else Locale.US, "%d", score.away.goals),
                                15,
                                Muted,
                                FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Footer Channel & Optional Match Center Button
            if (!game.broadcastChannel.isNullOrBlank() || onStats != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (!game.broadcastChannel.isNullOrBlank()) {
                            Icon(Icons.Default.Tv, null, tint = Dim, modifier = Modifier.size(13.dp))
                            Label(game.broadcastChannel!!, 11, Muted)
                        }
                    }
                    if (onStats != null) {
                        Box(
                            Modifier
                                .size(30.dp)
                                .action(CircleShape, Lime.copy(alpha = 0.12f), click = onStats),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.QueryStats,
                                contentDescription = tr("Match stats", "إحصائيات المباراة"),
                                tint = Lime,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LeagueFixtureGroup(
    title: String,
    matches: List<Fixture>,
    stationsByKey: Map<String, List<Station>>,
    hasMatchCenter: (Fixture) -> Boolean,
    now: Long,
    onSelect: (Fixture) -> Unit,
    onStats: (Fixture) -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val firstLogo = remember(matches) { matches.firstNotNullOfOrNull { it.leagueLogo } }
    val hasLive = remember(matches) { matches.any { it.live } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LeagueSectionHeader(
            title = title,
            leagueLogo = firstLogo,
            count = matches.size,
            hasLive = hasLive
        )
        Surface(
            shape = shape,
            color = Panel,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Column(Modifier.fillMaxWidth()) {
                matches.forEachIndexed { idx, rawGame ->
                    key(rawGame.key) {
                        val enriched = remember(rawGame, stationsByKey) {
                            enrichFixtureWithStationIndex(rawGame, stationsByKey)
                        }
                        val canStats = hasMatchCenter(enriched)
                        if (idx > 0) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(White.copy(alpha = 0.06f))
                            )
                        }
                        LeagueFixtureRow(
                            game = enriched,
                            now = now,
                            onStats = if (canStats) ({ onStats(enriched) }) else null,
                            onClick = { onSelect(enriched) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LeagueFixtureRow(
    game: Fixture,
    now: Long,
    onStats: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val ar = LocalArabic.current
    val score = game.match
    val isFinished = score.status == Status.FINISHED
    val providerCount = if (isFinished) 0 else game.distinctProviderCount()
    val hasGoals = score.home.goals != null && score.away.goals != null

    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Time / Live / FT column
        Column(
            Modifier.width(48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (game.live) {
                if (score.status == Status.BREAK) {
                    Label(tr("HT", "استراحة"), 11, Gold, FontWeight.Black, center = true)
                } else {
                    val minText = score.minute?.let { String.format(if (ar) Locale("ar") else Locale.US, "%d′", it) }
                        ?: tr("LIVE", "مباشر")
                    Label(minText, 11, Coral, FontWeight.Black, center = true)
                    if (score.minute != null) Label(tr("LIVE", "مباشر"), 9, Coral.copy(alpha = 0.8f), FontWeight.Bold, center = true)
                }
            } else if (isFinished) {
                Label(tr("FT", "انتهت"), 11, Muted, FontWeight.Black, center = true)
                score.kickoffUtc?.let { ko ->
                    Label(timeString(ko, "HH:mm", ar), 10, Dim, FontWeight.Medium, center = true)
                }
            } else {
                Label(
                    score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "—"),
                    12,
                    White,
                    FontWeight.Bold,
                    center = true
                )
                score.kickoffUtc?.let { formatCountdown(it, now, ar) }?.let { rel ->
                    Label(rel, 10, Lime, FontWeight.SemiBold, center = true)
                }
            }
        }

        Box(Modifier.width(1.dp).height(36.dp).background(White.copy(alpha = 0.08f)))

        // Stacked teams + aligned scores
        CompositionLocalProvider(LocalLayoutDirection provides if (ar) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TeamCrest(game.homeLogo, game.homeMark, score.home.name, 21.dp)
                    Label(game.home(ar), 13, White, FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if ((game.live || isFinished) && hasGoals) {
                        Label(String.format(if (ar) Locale("ar") else Locale.US, "%d", score.home.goals), 13, White, FontWeight.Black)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TeamCrest(game.awayLogo, game.awayMark, score.away.name, 21.dp)
                    Label(game.away(ar), 13, Muted, FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if ((game.live || isFinished) && hasGoals) {
                        Label(String.format(if (ar) Locale("ar") else Locale.US, "%d", score.away.goals), 13, Muted, FontWeight.Bold)
                    }
                }
            }
        }

        // Right-hand channel + provider count + optional Match Center button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                Modifier.widthIn(max = 94.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (!game.broadcastChannel.isNullOrBlank()) {
                    Label(game.broadcastChannel!!, 11, White, FontWeight.Bold)
                }
                if (providerCount > 0) {
                    Label(
                        when (providerCount) {
                            1 -> tr("1 source", "مصدر")
                            2 -> tr("2 sources", "مصدران")
                            else -> tr("$providerCount sources", "$providerCount مصادر")
                        },
                        10,
                        if (providerCount > 1) Lime.copy(alpha = 0.85f) else Dim,
                        FontWeight.SemiBold
                    )
                }
            }
            if (onStats != null) {
                Box(
                    Modifier
                        .size(32.dp)
                        .action(CircleShape, Lime.copy(alpha = 0.10f), click = onStats),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.QueryStats,
                        contentDescription = tr("Match stats", "إحصائيات المباراة"),
                        tint = Lime,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TvMatchCard(
    game: Fixture,
    modifier: Modifier,
    onStats: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val ar = LocalArabic.current
    val shape = RoundedCornerShape(18.dp)
    val score = game.match
    val isFinished = score.status == Status.FINISHED
    val providerNames = remember(game.broadcasts, game.webBroadcasts, isFinished) {
        if (isFinished) emptyList() else game.providerNames()
    }
    val providerCount = providerNames.size
    val bestQuality = remember(game.broadcasts, isFinished) {
        if (isFinished) null else game.bestQualityLabel()
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = shape,
            color = Panel,
            border = BorderStroke(1.dp, if (game.live) Coral.copy(alpha = 0.38f) else White.copy(alpha = 0.09f)),
            modifier = Modifier.weight(1f).action(shape, Panel, scaleOnTvFocus = true, click = onClick)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(game.league(ar).ifBlank { tr("Match", "مباراة") }, 12, Lime, FontWeight.Bold, modifier = Modifier.weight(1f))
                    when {
                        game.live -> LiveTag(score.minute, isBreak = score.status == Status.BREAK)
                        isFinished -> FinishedTag()
                        else -> Label(score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "—"), 12, White, FontWeight.Bold)
                    }
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            TeamCrest(game.homeLogo, game.homeMark, score.home.name, 44.dp)
                            Spacer(Modifier.height(5.dp))
                            Label(game.home(ar), 13, White, FontWeight.Bold, center = true, lines = 2)
                        }
                        Label(
                            game.score(ar),
                            if (game.live || isFinished) 20 else 14,
                            if (game.live || isFinished) White else Lime,
                            FontWeight.Black,
                            Modifier.padding(horizontal = 8.dp)
                        )
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            TeamCrest(game.awayLogo, game.awayMark, score.away.name, 44.dp)
                            Spacer(Modifier.height(5.dp))
                            Label(game.away(ar), 13, White, FontWeight.Bold, center = true, lines = 2)
                        }
                    }
                }
                if (!game.broadcastChannel.isNullOrBlank() || providerCount > 0) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Label(
                            game.broadcastChannel.orEmpty(),
                            11,
                            Muted,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            QualityBadgePill(bestQuality)
                            if (providerCount > 0) {
                                SourceBadgePill(
                                    text = when (providerCount) {
                                        1 -> providerNames.first()
                                        else -> tr("$providerCount sources", "$providerCount مصادر")
                                    },
                                    highlighted = providerCount > 1
                                )
                            }
                        }
                    }
                }
            }
        }
        if (onStats != null) {
            Box(
                Modifier
                    .size(width = 42.dp, height = 88.dp)
                    .action(RoundedCornerShape(14.dp), Panel, scaleOnTvFocus = true, click = onStats)
                    .border(1.dp, Lime.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.QueryStats,
                    contentDescription = tr("Match stats", "إحصائيات المباراة"),
                    tint = Lime,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun MatchesShimmer(metrics: WindowMetrics) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ShimmerBox(Modifier.fillMaxWidth().height(if (metrics.isTv) 220.dp else 196.dp), RoundedCornerShape(24.dp))
        ShimmerBox(Modifier.size(width = 148.dp, height = 14.dp), Pill)
        val cols = metrics.matchGridColumns
        if (cols == 1) {
            ShimmerBox(Modifier.fillMaxWidth().height(156.dp), RoundedCornerShape(18.dp))
            ShimmerBox(Modifier.size(width = 120.dp, height = 14.dp), Pill)
            ShimmerBox(Modifier.fillMaxWidth().height(120.dp), RoundedCornerShape(18.dp))
        } else {
            repeat(2) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(cols) {
                        ShimmerBox(Modifier.weight(1f).height(140.dp), RoundedCornerShape(18.dp))
                    }
                }
            }
        }
    }
}
