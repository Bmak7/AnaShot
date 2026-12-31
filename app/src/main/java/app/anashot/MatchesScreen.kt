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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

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

    // Shared background channel cache: hydrate from version-keyed disk cache immediately, then refresh live.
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
                        .take(2000)
                        .toList()
                }
                if (source.entry.id != DRAMA_LIVE && !freshChannels.isNullOrEmpty()) {
                    withContext(Dispatchers.IO) {
                        feedCache.saveChannels(source.entry.id, source.entry.version, freshChannels)
                    }
                }
                val fresh = freshChannels?.map { Station(source, it, matchChannelKey(it.name)) }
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
    val allStations = remember(channelSnapshot, channelSources) {
        channelSources.flatMap { channelSnapshot[it.entry.id].orEmpty() }
    }

    val ar = LocalArabic.current
    var filter by rememberSaveable { mutableStateOf(FeedFilter.ALL) }
    var selectedLeague by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var channelSheet by remember { mutableStateOf<Fixture?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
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

    val loading = (scheduleSource == SOFASCORE_SCHEDULE_ID && sofaLoading && sofaEvents.isEmpty() && feed.fixtures.isEmpty()) ||
        (scheduleSource != SOFASCORE_SCHEDULE_ID && ((feed.waiting && feed.fixtures.isEmpty()) || (report.message.isEmpty() && busy)))
    val allFailed = sources.isNotEmpty() && feed.failures.size == sources.size && sofaEvents.isEmpty()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val sofaByFixtureKey = remember(feed.fixtures, sofaEvents) {
        if (sofaEvents.isEmpty()) emptyMap()
        else feed.fixtures.mapNotNull { fx ->
            SofascoreMatcher.matchFixture(fx, sofaEvents)?.let { fx.key to it }
        }.toMap()
    }
    val espnByFixtureKey = remember(feed.fixtures, espnEvents) {
        if (espnEvents.isEmpty()) emptyMap()
        else feed.fixtures.mapNotNull { fx ->
            EspnMatchMatcher.matchFixture(fx, espnEvents)?.let { fx.key to it }
        }.toMap()
    }
    val enrichedFeedFixtures = remember(feed.fixtures, sofaByFixtureKey, espnByFixtureKey, now) {
        feed.fixtures.map { fx ->
            val sofa = sofaByFixtureKey[fx.key]
            if (sofa != null) {
                SofascoreMatcher.enrichFixtureWithSofascore(fx, sofa, now)
            } else {
                EspnMatchMatcher.enrichFixtureWithEspn(fx, espnByFixtureKey[fx.key])
            }
        }
    }

    val scheduleSelection = remember(enrichedFeedFixtures, sofaEvents, scheduleSource, now) {
        SofascoreMatcher.resolveScheduleWithSofascore(
            enrichedProviderFixtures = enrichedFeedFixtures,
            sofascoreEvents = sofaEvents,
            preferredSourceId = scheduleSource,
            window = dayWindow(now),
            nowMs = now
        )
    }
    val schedule = scheduleSelection.fixtures
    val liveFixtures = remember(schedule) { schedule.filter { it.live } }
    val liveCount = liveFixtures.size

    fun findSofaFor(fx: Fixture): SofascoreEvent? =
        sofaByFixtureKey[fx.key] ?: SofascoreMatcher.matchFixture(fx, sofaEvents)

    fun findEspnFor(fx: Fixture): EspnScoreboardEvent? =
        espnByFixtureKey[fx.key] ?: EspnMatchMatcher.matchFixture(fx, espnEvents)

    fun openMatchCenter(fx: Fixture) {
        matchCenterTarget = Triple(fx, findSofaFor(fx), findEspnFor(fx))
    }

    fun hasMatchCenterFor(fx: Fixture): Boolean =
        findSofaFor(fx) != null || findEspnFor(fx) != null

    val hasLiveOrImminent = remember(schedule, now) {
        schedule.any { fx ->
            fx.live || (fx.match.kickoffUtc != null && fx.match.kickoffUtc!! - now in -5 * 60_000L..10 * 60_000L)
        }
    }
    LaunchedEffect(retry) {
        sofaLoading = true
        val window = dayWindow(System.currentTimeMillis())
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
            val freshEspn = EspnClient.getTodayScoreboard(force = retry > 0)
            if (freshEspn.isNotEmpty()) espnEvents = freshEspn
        }
    }
    LaunchedEffect(filter != FeedFilter.CHANNELS && filter != FeedFilter.REPLAYS, hasLiveOrImminent) {
        if (filter == FeedFilter.CHANNELS || filter == FeedFilter.REPLAYS || !hasLiveOrImminent) return@LaunchedEffect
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

    val baseGames = remember(filter, schedule, enrichedFeedFixtures, sofaEvents, now, searchQuery, ar) {
        val q = normalizedToken(searchQuery)
        val pool = if (q.isNotEmpty()) {
            SofascoreMatcher.resolveScheduleWithSofascore(
                enrichedProviderFixtures = enrichedFeedFixtures,
                sofascoreEvents = sofaEvents,
                preferredSourceId = "all",
                window = dayWindow(now),
                nowMs = now
            ).fixtures.visible(filter)
        } else {
            schedule.visible(filter)
        }
        pool.filter { fx ->
            q.isEmpty() ||
                normalizedToken(fx.home(ar)).contains(q) ||
                normalizedToken(fx.away(ar)).contains(q) ||
                normalizedToken(fx.league(ar)).contains(q) ||
                normalizedToken(fx.broadcastChannel).contains(q) ||
                normalizedToken(fx.commentary).contains(q)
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

    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val channelsFilterFocus = remember { FocusRequester() }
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

    fun jumpToReplayFor(item: Fixture) {
        selected = null
        channelSheet = null
        matchCenterTarget = null
        selectedLeague = null
        val candidateTeam = item.homeArabic.takeIf { it.isNotBlank() } ?: item.match.home.name
        searchQuery = FootArchivesParser.toFootArchivesSearchQuery(candidateTeam)
        searchOpen = searchQuery.isNotBlank()
        filter = FeedFilter.REPLAYS
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
        }
    }
    LaunchedEffect(loading, filter, available) {
        if (tv && !settings) {
            if (filter == FeedFilter.REPLAYS) {
                runCatching { replaysFilterFocus.requestFocus() }
            } else if (!loading && filter != FeedFilter.CHANNELS) {
                runCatching { focus.requestFocus() }
            }
        }
    }
    LaunchedEffect(schedule, enrichedFeedFixtures) {
        if (!loading && schedule.none { it.key == selected } && enrichedFeedFixtures.none { it.key == selected }) {
            selected = null
        }
    }
    BackHandler(searchOpen && !settings && selected == null && channelSheet == null) {
        searchOpen = false
        searchQuery = ""
    }
    BackHandler(!searchOpen && selectedLeague != null && !settings && selected == null && channelSheet == null) {
        selectedLeague = null
    }
    BackHandler(!searchOpen && selectedLeague == null && filter != FeedFilter.ALL && !settings && selected == null && channelSheet == null) {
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
                        replaysFilterFocus = replaysFilterFocus,
                        endTabFocus = endTabFocus,
                        searchFocus = searchFocus,
                        refreshFocus = refreshFocus,
                        settingsFocus = settingsFocus,
                        onSelectFilter = { next ->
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

                AnimatedVisibility(visible = searchOpen && !metrics.useNavigationRail) {
                    SearchFieldBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        isReplays = filter == FeedFilter.REPLAYS,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 6.dp)
                    )
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (filter == FeedFilter.CHANNELS) {
                        Channels(
                            active = active,
                            channelResults = channelSnapshot,
                            channelsLoading = channelsLoading,
                            liveFixtures = liveFixtures,
                            searchQuery = searchQuery,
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
                    } else if (filter == FeedFilter.REPLAYS) {
                        ReplaysScreen(
                            searchQuery = searchQuery,
                            sofaEvents = sofaEvents,
                            filterFocus = replaysFilterFocus,
                            bottomPadding = contentBottomPadding,
                            refreshNonce = retry,
                            onPlayDirect = { fixture, chosenBroadcast -> watch(fixture, chosenBroadcast) }
                        )
                    } else {
                        val matchesContent: @Composable () -> Unit = {
                            Column(Modifier.fillMaxSize()) {
                                // Filter Ribbon: Status pills (on touch) + Quick Competition Chips (all screens when 2+ leagues)
                                if (!tv || availableLeagues.size >= 2) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = sidePad, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (!tv) {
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
                                        }

                                        if (availableLeagues.size >= 2) {
                                            if (!tv) {
                                                Box(
                                                    Modifier
                                                        .width(1.dp)
                                                        .height(20.dp)
                                                        .background(White.copy(alpha = 0.12f))
                                                )
                                            } else {
                                                FilterChipPill(
                                                    label = tr("All leagues", "كل البطولات"),
                                                    selected = selectedLeague == null,
                                                    compact = true
                                                ) { selectedLeague = null }
                                            }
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
                                }

                                if (!loading && !allFailed && feed.failures.isNotEmpty()) {
                                    Label(
                                        tr("Unavailable · ", "غير متاح · ") + feed.failures.joinToString(),
                                        12,
                                        Coral,
                                        modifier = Modifier.padding(horizontal = sidePad, vertical = 4.dp)
                                    )
                                }

                                LaunchedEffect(filter, selectedLeague) { scroll.scrollTo(0) }
                                Column(
                                    Modifier
                                        .fillMaxSize()
                                        .verticalScroll(scroll)
                                        .padding(horizontal = sidePad, vertical = 8.dp)
                                        .padding(bottom = contentBottomPadding),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    when {
                                        loading -> MatchesShimmer(metrics)
                                        !available -> {
                                            EmptyMatchesState(
                                                sourcesEmpty = sources.isEmpty(),
                                                searching = searchQuery.isNotBlank(),
                                                leagueFiltered = selectedLeague != null,
                                                allFailed = allFailed,
                                                filter = filter,
                                                focus = focus,
                                                onClearLeague = { selectedLeague = null },
                                                onRetry = { retry++; onRefresh() },
                                                onOpenChannels = { filter = FeedFilter.CHANNELS },
                                                onOpenSettings = { settings = true }
                                            )
                                        }
                                        else -> {
                                            val featured = remember(games.first(), allStations) {
                                                enrichFixtureWithChannels(games.first(), allStations)
                                            }
                                            val featuredHasCenter = hasMatchCenterFor(featured)
                                            val spotlightCount = if (metrics.useSplitHeroStage && games.size >= 3) 2 else 0
                                            val spotlightGames = remember(games, spotlightCount, allStations) {
                                                if (spotlightCount == 0) emptyList()
                                                else games.drop(1).take(spotlightCount).map { enrichFixtureWithChannels(it, allStations) }
                                            }

                                            // Stage: Split Bento Hero + Spotlight on Expanded Tablets, or Full-Width Hero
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
                                                                if (spotlightGames.any { it.live }) tr("Also Live", "مباشر أيضاً")
                                                                else tr("Up Next", "المباريات التالية"),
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
                                                            if (tv && it.hasFocus && scroll.value > 0) {
                                                                scope.launch { scroll.animateScrollTo(0) }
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

                                            val rest = games.drop(1 + spotlightGames.size)
                                            if (rest.isNotEmpty()) {
                                                Spacer(Modifier.height(20.dp))
                                                val leagueGroups = remember(rest, ar) {
                                                    rest.groupBy { canonicalLeagueTitle(it.league(ar), ar) }
                                                        .entries.toList()
                                                }
                                                val cols = metrics.matchGridColumns
                                                Column(
                                                    Modifier.fillMaxWidth(),
                                                    verticalArrangement = Arrangement.spacedBy(if (tv) 20.dp else 18.dp)
                                                ) {
                                                    leagueGroups.forEach { (leagueTitle, leagueMatches) ->
                                                        if (cols == 1) {
                                                            LeagueFixtureGroup(
                                                                title = leagueTitle,
                                                                matches = leagueMatches,
                                                                allStations = allStations,
                                                                hasMatchCenter = ::hasMatchCenterFor,
                                                                now = now,
                                                                onSelect = { openMatch(it) },
                                                                onStats = { fx -> openMatchCenter(fx) }
                                                            )
                                                        } else {
                                                            LeagueGridSection(
                                                                title = leagueTitle,
                                                                matches = leagueMatches,
                                                                columns = cols,
                                                                tv = tv,
                                                                allStations = allStations,
                                                                hasMatchCenter = ::hasMatchCenterFor,
                                                                now = now,
                                                                onSelect = { openMatch(it) },
                                                                onStats = { fx -> openMatchCenter(fx) }
                                                            )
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
                    .padding(horizontal = 16.dp)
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
                            it.source.entry.id == lastPlayed.providerId && it.ref == lastPlayed.ref
                        } ?: lastPlayed.fixture.broadcasts.firstOrNull { it.source.entry.id == lastPlayed.providerId }
                        watch(lastPlayed.fixture, matchBroadcast)
                    },
                    onDismiss = { dismissResume = lastPlayed }
                )
            }
        }

        if (!settings && selected == null && channelSheet == null && matchCenterTarget == null) {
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
            val game = remember(rawGame, allStations) { enrichFixtureWithChannels(rawGame, allStations) }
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
                    onFindReplay = if (game.match.status == app.anashot.api.Status.FINISHED) {
                        { jumpToReplayFor(game) }
                    } else null,
                    onWatch = { chosen -> watch(game, chosen) },
                    onDismiss = { selected = null }
                )
            }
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
                onDismiss = { matchCenterTarget = null }
            )
        }
    }
}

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
    val heading = when (filter) {
        FeedFilter.CHANNELS -> tr("Live Channels", "القنوات المباشرة")
        FeedFilter.REPLAYS -> tr("Full Match Replays", "أرشيف المباريات الكاملة")
        FeedFilter.LIVE -> tr("Live Now", "مباريات مباشرة الآن")
        FeedFilter.UPCOMING -> tr("Upcoming Kickoffs", "المباريات القادمة")
        FeedFilter.ALL -> tr("Today's Matches", "مباريات اليوم")
    }
    val dateSub = remember(now, ar) { timeString(now, "EEEE, d MMM", ar) }
    val badgeLabel = when (filter) {
        FeedFilter.CHANNELS -> null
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
                if (liveCount > 0 && filter != FeedFilter.CHANNELS && filter != FeedFilter.REPLAYS) {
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
                    FeedFilter.UPCOMING,
                    FeedFilter.CHANNELS,
                    FeedFilter.REPLAYS
                )
                tabs.forEach { tab ->
                    val current = filter == tab
                    val isLastTab = tab == FeedFilter.REPLAYS
                    val text = when (tab) {
                        FeedFilter.ALL -> tr("Matches", "المباريات")
                        FeedFilter.LIVE -> if (liveCount > 0) tr("Live ($liveCount)", "مباشر ($liveCount)") else tr("Live", "مباشر")
                        FeedFilter.UPCOMING -> tr("Upcoming", "القادمة")
                        FeedFilter.CHANNELS -> tr("Channels", "القنوات")
                        FeedFilter.REPLAYS -> tr("Replays", "الأرشيف")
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

            Spacer(Modifier.height(18.dp))

            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                RailNavItem(
                    icon = Icons.Default.SportsSoccer,
                    label = tr("Matches", "المباريات"),
                    selected = filter == FeedFilter.ALL || filter == FeedFilter.UPCOMING,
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

            Spacer(Modifier.height(12.dp))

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
                        size = 42.dp,
                        active = searchOpen,
                        onClick = onToggleSearch
                    )
                    if (matchRefreshing) {
                        Box(
                            Modifier
                                .size(42.dp)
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
                            size = 42.dp,
                            onClick = onRefresh
                        )
                    }
                    IconOrb(
                        icon = Icons.Default.Settings,
                        description = tr("Settings", "الإعدادات"),
                        size = 42.dp,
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
                .height(46.dp)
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
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(icon, null, tint = ink, modifier = Modifier.size(20.dp))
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
    focus: FocusRequester,
    onClearLeague: () -> Unit,
    onRetry: () -> Unit,
    onOpenChannels: () -> Unit,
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
                filter == FeedFilter.LIVE -> tr("No live matches right now", "لا توجد مباريات مباشرة حالياً")
                filter == FeedFilter.UPCOMING -> tr("No upcoming matches", "لا توجد مباريات قادمة")
                else -> tr("No matches today", "لا توجد مباريات اليوم")
            }
            Label(title, 19, weight = FontWeight.Bold, center = true)
            Label(
                when {
                    searching -> tr("Try another team, league, or channel name.", "جرّب اسماً آخر للفريق أو البطولة.")
                    leagueFiltered -> tr("Show all competitions to browse today's schedule.", "اعرض كل البطولات لتصفح جدول اليوم.")
                    allFailed -> tr("Check your connection and try again.", "تحقق من اتصالك وحاول مجدداً.")
                    sourcesEmpty -> tr("Enable a provider in Settings.", "فعّل أحد المصادر من الإعدادات.")
                    else -> tr("Check the Channels tab or refresh later.", "تصفح تبويب القنوات أو حدّث لاحقاً.")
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
                    sourcesEmpty -> Action(tr("Settings", "الإعدادات"), Modifier.focusRequester(focus), primary = true, onClick = onOpenSettings)
                    else -> Action(tr("Retry", "إعادة المحاولة"), Modifier.focusRequester(focus), primary = true, onClick = onRetry)
                }
                Action(tr("Channels", "القنوات"), onClick = onOpenChannels)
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
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DockItem(
                icon = Icons.Default.SportsSoccer,
                label = tr("Matches", "المباريات"),
                badgeCount = liveCount,
                selected = filter != FeedFilter.CHANNELS && filter != FeedFilter.REPLAYS,
                onClick = { onSelectFilter(FeedFilter.ALL) }
            )
            DockItem(
                icon = Icons.Default.LiveTv,
                label = tr("Channels", "القنوات"),
                selected = filter == FeedFilter.CHANNELS,
                onClick = { onSelectFilter(FeedFilter.CHANNELS) }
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
            .padding(horizontal = 15.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(17.dp))
        Label(label, 12, tint, FontWeight.Bold)
        if (badgeCount > 0) {
            Box(
                Modifier
                    .background(if (selected) Navy.copy(alpha = 0.18f) else Coral.copy(alpha = 0.20f), Pill)
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Label("$badgeCount", 10, if (selected) Navy else Coral, FontWeight.Black)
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
                        if (game.live) LiveTag(game.match.minute, true, isBreak = game.match.status == app.anashot.api.Status.BREAK)
                        else Label(kickoff(game, now), 12, Lime, FontWeight.Bold, center = true)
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
        if (providerOptions.isNotEmpty()) {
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
            Label(
                tr("Channel will appear when available.", "ستظهر القناة الناقلة عند توفرها."),
                14,
                Muted,
                lines = 2
            )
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
    val tomorrow = timeString(start, "yyyyMMdd", ar) != timeString(now, "yyyyMMdd", ar)
    val clock = (if (tomorrow) tr("Tomorrow ", "غداً ") else "") + timeString(start, "HH:mm", ar)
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
    val providerNames = remember(game.broadcasts, game.webBroadcasts) { game.providerNames() }
    val providerCount = providerNames.size
    val bestQuality = remember(game.broadcasts) { game.bestQualityLabel() }
    val heroAction = if (providerCount > 0) watch else details
    val heroShape = RoundedCornerShape(24.dp)

    val crestSize = when (metrics.formFactor) {
        FormFactor.TV -> 78.dp
        FormFactor.EXPANDED -> 70.dp
        FormFactor.MEDIUM -> 64.dp
        FormFactor.COMPACT -> 58.dp
    }
    val scoreSize = when (metrics.formFactor) {
        FormFactor.TV -> if (game.live) 46 else 38
        FormFactor.EXPANDED -> if (game.live) 38 else 30
        FormFactor.MEDIUM -> if (game.live) 34 else 28
        FormFactor.COMPACT -> if (game.live) 30 else 25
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
                            LiveTag(score.minute, true, isBreak = score.status == app.anashot.api.Status.BREAK)
                            Spacer(Modifier.height(6.dp))
                            Label(game.score(ar), scoreSize, weight = FontWeight.Black, center = true)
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
                    providerCount == 0 -> tr("Details", "التفاصيل")
                    providerCount > 1 -> if (game.live) tr("Watch", "شاهد") else tr("Sources", "المصادر")
                    game.live -> tr("Watch live", "شاهد الآن")
                    else -> tr("Open", "فتح")
                }
                val ctaPrimary = providerCount > 0
                if (tv) {
                    if (onStats != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Action(
                                text = ctaText,
                                modifier = Modifier.focusRequester(focus),
                                primary = ctaPrimary,
                                compact = true,
                                icon = if (ctaPrimary) ({ Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), tint = it) }) else null,
                                onClick = heroAction
                            )
                            Action(
                                text = tr("Stats", "الإحصائيات"),
                                compact = true,
                                icon = { Icon(Icons.Default.QueryStats, null, Modifier.size(17.dp), tint = it) },
                                onClick = onStats
                            )
                        }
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
                            if (ctaPrimary) Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), tint = ink)
                            Label(ctaText, 13, ink, FontWeight.Bold)
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onStats != null) {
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
                            icon = if (ctaPrimary) ({ Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), tint = it) }) else null,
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

/** Multi-column competition grid used on Foldables, Tablets, Landscape Phones, and Android TV. */
@Composable
private fun LeagueGridSection(
    title: String,
    matches: List<Fixture>,
    columns: Int,
    tv: Boolean,
    allStations: List<Station>,
    hasMatchCenter: (Fixture) -> Boolean,
    now: Long,
    onSelect: (Fixture) -> Unit,
    onStats: (Fixture) -> Unit
) {
    val firstLogo = remember(matches) { matches.firstNotNullOfOrNull { it.leagueLogo } }
    val hasLive = remember(matches) { matches.any { it.live } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LeagueSectionHeader(
            title = title,
            leagueLogo = firstLogo,
            count = matches.size,
            hasLive = hasLive,
            tv = tv
        )
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (row in matches.chunked(columns)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    row.forEach { rawGame ->
                        key(rawGame.key) {
                            val enriched = remember(rawGame, allStations) {
                                enrichFixtureWithChannels(rawGame, allStations)
                            }
                            val canStats = hasMatchCenter(enriched)
                            if (tv) {
                                TvMatchCard(
                                    game = enriched,
                                    modifier = Modifier.weight(1f),
                                    onStats = if (canStats) ({ onStats(enriched) }) else null,
                                    onClick = { onSelect(enriched) }
                                )
                            } else {
                                GridMatchCard(
                                    game = enriched,
                                    now = now,
                                    modifier = Modifier.weight(1f),
                                    onStats = if (canStats) ({ onStats(enriched) }) else null,
                                    onClick = { onSelect(enriched) }
                                )
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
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
    val hasGoals = score.home.goals != null && score.away.goals != null
    val providerNames = remember(game.broadcasts, game.webBroadcasts) { game.providerNames() }
    val providerCount = providerNames.size
    val bestQuality = remember(game.broadcasts) { game.bestQualityLabel() }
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
                    LiveTag(score.minute, isBreak = score.status == app.anashot.api.Status.BREAK)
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
                        if (game.live && hasGoals) {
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
                        if (game.live && hasGoals) {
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

            // Footer Channel & Optional ESPN Stats Button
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
    allStations: List<Station>,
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
                        val enriched = remember(rawGame, allStations) { enrichFixtureWithChannels(rawGame, allStations) }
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
    val providerCount = game.distinctProviderCount()
    val hasGoals = score.home.goals != null && score.away.goals != null

    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Time / Live column
        Column(
            Modifier.width(48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (game.live) {
                if (score.status == app.anashot.api.Status.BREAK) {
                    Label(tr("HT", "استراحة"), 11, Gold, FontWeight.Black, center = true)
                } else {
                    val minText = score.minute?.let { String.format(if (ar) Locale("ar") else Locale.US, "%d′", it) }
                        ?: tr("LIVE", "مباشر")
                    Label(minText, 11, Coral, FontWeight.Black, center = true)
                    if (score.minute != null) Label(tr("LIVE", "مباشر"), 9, Coral.copy(alpha = 0.8f), FontWeight.Bold, center = true)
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
                    if (game.live && hasGoals) {
                        Label(String.format(if (ar) Locale("ar") else Locale.US, "%d", score.home.goals), 13, White, FontWeight.Black)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TeamCrest(game.awayLogo, game.awayMark, score.away.name, 21.dp)
                    Label(game.away(ar), 13, Muted, FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (game.live && hasGoals) {
                        Label(String.format(if (ar) Locale("ar") else Locale.US, "%d", score.away.goals), 13, Muted, FontWeight.Bold)
                    }
                }
            }
        }

        // Right-hand channel + provider count + optional ESPN stats button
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
    val providerNames = remember(game.broadcasts, game.webBroadcasts) { game.providerNames() }
    val providerCount = providerNames.size
    val bestQuality = remember(game.broadcasts) { game.bestQualityLabel() }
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
                    if (game.live) LiveTag(score.minute, isBreak = score.status == app.anashot.api.Status.BREAK)
                    else Label(score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "—"), 12, White, FontWeight.Bold)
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
                            if (game.live) 20 else 14,
                            if (game.live) White else Lime,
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
