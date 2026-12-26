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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Tv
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MatchesScreen(
    report: Report,
    busy: Boolean,
    diagnostics: Boolean,
    appUpdateState: AppUpdateState = AppUpdateState.Idle,
    onRefresh: () -> Unit,
    onStartAppUpdate: (AppRelease) -> Unit = {},
    onCancelAppUpdate: () -> Unit = {},
    onOpenInstallPermission: () -> Unit = {},
    changeLanguage: () -> Unit
) {
    val context = LocalContext.current
    val tv = LocalTv.current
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
                if (url.isBlank()) source.takeIf { adapter.configured }
                else source.copy(provider = adapter.withEndpoint(url).also { it.selfTest() })
            }
        }
    }
    val sources = active.filterNot { it.provider is ChannelsOnly }
    val channelSources = active.filter { it.provider is ChannelProvider }
    val feedCache = remember(context) { LocalFeedCache(context.applicationContext.cacheDir) }
    var retry by remember { mutableIntStateOf(0) }
    var feed by remember(sources) { mutableStateOf(ScheduleState(waiting = sources.isNotEmpty())) }
    var espnEvents by remember { mutableStateOf<List<EspnScoreboardEvent>>(emptyList()) }
    var espnSheetTarget by remember { mutableStateOf<Pair<Fixture, EspnScoreboardEvent>?>(null) }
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
        withContext(Dispatchers.IO) {
            channelSources.mapNotNull { source ->
                if (channelResults.containsKey(source.entry.id)) return@mapNotNull null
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
                if (!freshChannels.isNullOrEmpty()) {
                    withContext(Dispatchers.IO) {
                        feedCache.saveChannels(source.entry.id, source.entry.version, freshChannels)
                    }
                }
                val fresh = freshChannels?.map { Station(source, it, matchChannelKey(it.name)) }
                val existing = channelResults[source.entry.id]
                if (!fresh.isNullOrEmpty() || existing.isNullOrEmpty()) {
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
    var dismissedUpdateCode by remember {
        mutableLongStateOf(context.preferences.getLong("dismissed_app_update_code", 0L))
    }

    val channelFilter = remember(channelFilterKey) {
        when {
            channelFilterKey == "bein" -> ChannelFilter.BeinSports
            channelFilterKey == "algeria" -> ChannelFilter.Algeria
            channelFilterKey.startsWith("provider:") -> ChannelFilter.Provider(channelFilterKey.removePrefix("provider:"))
            else -> ChannelFilter.BeinSports
        }
    }

    val loading = (feed.waiting && feed.fixtures.isEmpty()) || (report.message.isEmpty() && busy)
    val allFailed = sources.isNotEmpty() && feed.failures.size == sources.size
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val espnByFixtureKey = remember(feed.fixtures, espnEvents) {
        if (espnEvents.isEmpty()) emptyMap()
        else feed.fixtures.mapNotNull { fx ->
            EspnMatchMatcher.matchFixture(fx, espnEvents)?.let { fx.key to it }
        }.toMap()
    }
    val enrichedFeedFixtures = remember(feed.fixtures, espnByFixtureKey) {
        if (espnByFixtureKey.isEmpty()) feed.fixtures
        else feed.fixtures.map { fx -> EspnMatchMatcher.enrichFixtureWithEspn(fx, espnByFixtureKey[fx.key]) }
    }

    val scheduleSelection = remember(enrichedFeedFixtures, scheduleSource) {
        selectScheduleFixtures(enrichedFeedFixtures, scheduleSource)
    }
    val schedule = scheduleSelection.fixtures
    val liveFixtures = remember(schedule) { schedule.filter { it.live } }
    val liveCount = liveFixtures.size

    // Smart Live-Only + ETag ESPN polling: fetch once on startup / manual refresh,
    // and only auto-refresh every 90s while on the Matches tab with at least 1 live/imminent game.
    val hasLiveOrImminent = remember(schedule, now) {
        schedule.any { fx ->
            fx.live || (fx.match.kickoffUtc != null && fx.match.kickoffUtc!! - now in -5 * 60_000L..5 * 60_000L)
        }
    }
    LaunchedEffect(retry) {
        val freshEspn = EspnClient.getTodayScoreboard(force = retry > 0)
        if (freshEspn.isNotEmpty()) espnEvents = freshEspn
    }
    LaunchedEffect(filter != FeedFilter.CHANNELS, hasLiveOrImminent) {
        if (filter == FeedFilter.CHANNELS || !hasLiveOrImminent) return@LaunchedEffect
        (context as MainActivity).lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(90_000)
                val freshEspn = EspnClient.getTodayScoreboard(force = false)
                if (freshEspn.isNotEmpty()) espnEvents = freshEspn
            }
        }
    }

    val games = remember(filter, schedule, enrichedFeedFixtures, searchQuery) {
        val q = normalizedToken(searchQuery)
        val pool = if (q.isNotEmpty()) enrichedFeedFixtures.visible(filter) else schedule.visible(filter)
        pool.filter { fx ->
            q.isEmpty() ||
                normalizedToken(fx.home(ar)).contains(q) ||
                normalizedToken(fx.away(ar)).contains(q) ||
                normalizedToken(fx.league(ar)).contains(q) ||
                normalizedToken(fx.broadcastChannel).contains(q) ||
                normalizedToken(fx.commentary).contains(q)
        }
    }

    val lastPlayed = PlayerActivity.lastPlayed?.takeIf { lp ->
        lp != dismissResume && active.any { it.entry.id == lp.providerId }
    }
    val contentBottomPadding = when {
        tv -> 36.dp
        lastPlayed != null -> 160.dp
        else -> 98.dp
    }

    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val channelsFilterFocus = remember { FocusRequester() }
    val channelsTabFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    val refreshFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val available = games.isNotEmpty()
    val sidePad = if (tv) 40.dp else 16.dp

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

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
        }
    }
    LaunchedEffect(loading, filter, available) {
        if (!loading && tv && !settings && filter != FeedFilter.CHANNELS) runCatching { focus.requestFocus() }
    }
    LaunchedEffect(feed.fixtures) {
        if (!loading && feed.fixtures.none { it.key == selected }) selected = null
    }
    BackHandler(searchOpen && !settings && selected == null && channelSheet == null) {
        searchOpen = false
        searchQuery = ""
    }
    BackHandler(!searchOpen && filter != FeedFilter.ALL && !settings && selected == null && channelSheet == null) {
        filter = FeedFilter.ALL
    }

    Box(Modifier.fillMaxSize().background(Navy)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    if (tv) WindowInsets.safeDrawing
                    else WindowInsets.statusBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
        ) {
            val tvTabs: @Composable () -> Unit = {
                Row(
                    Modifier.padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val tabs = listOf(FeedFilter.LIVE, FeedFilter.UPCOMING, FeedFilter.ALL, FeedFilter.CHANNELS)
                    tabs.forEach { tab ->
                        val current = filter == tab
                        val text = when (tab) {
                            FeedFilter.LIVE -> if (liveCount > 0) tr("Live ($liveCount)", "مباشر ($liveCount)") else tr("Live", "مباشر")
                            FeedFilter.UPCOMING -> tr("Upcoming", "القادمة")
                            FeedFilter.ALL -> tr("All", "الكل")
                            FeedFilter.CHANNELS -> tr("Channels", "القنوات")
                        }
                        Box(
                            Modifier
                                .then(if (tab == FeedFilter.CHANNELS) Modifier.focusRequester(channelsTabFocus) else Modifier)
                                .semantics { this.selected = current }
                                .focusProperties {
                                    if (tab == FeedFilter.CHANNELS) right = searchFocus
                                    if (filter == FeedFilter.CHANNELS) {
                                        down = channelsFilterFocus
                                    } else if (!loading && available) {
                                        down = focus
                                    }
                                }
                                .action(fill = Color.Transparent) { filter = tab }
                                .heightIn(min = 38.dp)
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Label(text, 16, if (current) White else Muted, FontWeight.Bold)
                            if (current) {
                                Box(Modifier.align(Alignment.BottomCenter).width(42.dp).height(3.dp).background(Lime, Pill))
                            }
                        }
                    }
                }
            }

            // Top Bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(if (tv) 72.dp else 56.dp)
                    .padding(horizontal = sidePad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Brand()
                if (liveCount > 0 && !tv) {
                    Surface(
                        shape = Pill,
                        color = Coral.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.35f)),
                        modifier = Modifier.action(Pill, Color.Transparent) { filter = FeedFilter.LIVE }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            PulsingDot(Coral, 6.dp)
                            Label(tr("$liveCount LIVE", "$liveCount مباشر"), 10, Coral, FontWeight.Black)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (tv) {
                    tvTabs()
                    Spacer(Modifier.weight(1f))
                    Label(timeString(now, "HH:mm", ar), 16, Muted, weight = FontWeight.Bold)
                    Spacer(Modifier.width(4.dp))
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .then(
                            if (tv) Modifier
                                .focusRequester(searchFocus)
                                .focusProperties {
                                    left = channelsTabFocus
                                    right = refreshFocus
                                    if (filter == FeedFilter.CHANNELS) down = channelsFilterFocus
                                    else if (!loading && available) down = focus
                                }
                            else Modifier
                        )
                        .action {
                            searchOpen = !searchOpen
                            if (!searchOpen) searchQuery = ""
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                        tr("Search", "بحث"),
                        tint = if (searchOpen) Lime else White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .then(
                            if (tv) Modifier
                                .focusRequester(refreshFocus)
                                .focusProperties {
                                    left = searchFocus
                                    right = settingsFocus
                                    if (filter == FeedFilter.CHANNELS) down = channelsFilterFocus
                                    else if (!loading && available) down = focus
                                }
                            else Modifier
                        )
                        .action {
                            retry++
                            onRefresh()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (matchRefreshing && feed.fixtures.isNotEmpty()) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = Lime, strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Default.Refresh,
                            tr("Refresh", "تحديث"),
                            tint = White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .then(
                            if (tv) Modifier
                                .focusRequester(settingsFocus)
                                .focusProperties {
                                    left = refreshFocus
                                    if (filter == FeedFilter.CHANNELS) down = channelsFilterFocus
                                    else if (!loading && available) down = focus
                                }
                            else Modifier
                        )
                        .action { settings = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Settings,
                        tr("Settings", "الإعدادات"),
                        tint = White,
                        modifier = Modifier.size(20.dp)
                    )
                    if (appUpdateState is AppUpdateState.Available) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .size(7.dp)
                                .background(Lime, CircleShape)
                        )
                    }
                }
            }

            AppUpdateBanner(
                state = appUpdateState,
                dismissedCode = dismissedUpdateCode,
                sidePad = sidePad,
                onStart = onStartAppUpdate,
                onCancel = onCancelAppUpdate,
                onOpenPermission = onOpenInstallPermission,
                onDismiss = { code ->
                    dismissedUpdateCode = code
                    context.preferences.edit().putLong("dismissed_app_update_code", code).apply()
                }
            )

            AnimatedVisibility(visible = searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 6.dp),
                    placeholder = { Label(tr("Search teams, leagues, or channels", "ابحث عن فريق أو دوري أو قناة"), 14, Muted) },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = Muted) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            Box(Modifier.size(36.dp).action { searchQuery = "" }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Close, null, tint = Muted, modifier = Modifier.size(18.dp))
                            }
                        }
                    } else null,
                    shape = RoundedCornerShape(14.dp),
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
                } else {
                    val matchesContent: @Composable () -> Unit = {
                        Column(Modifier.fillMaxSize()) {
                            // Matches filter pills: Live · Upcoming · All (All always last)
                            if (!tv) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = sidePad, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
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
                                        label = tr("All", "الكل"),
                                        selected = filter == FeedFilter.ALL,
                                        compact = true
                                    ) { filter = FeedFilter.ALL }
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

                            LaunchedEffect(filter) { scroll.scrollTo(0) }
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scroll)
                                    .padding(horizontal = sidePad, vertical = 8.dp)
                                    .padding(bottom = contentBottomPadding),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                when {
                                    loading -> MatchesShimmer()
                                    !available -> {
                                        Spacer(Modifier.height(48.dp))
                                        val title = when {
                                            sources.isEmpty() -> tr("No active providers", "لا توجد مصادر مفعّلة")
                                            searchQuery.isNotBlank() -> tr("No matching fixtures", "لا توجد مباريات مطابقة")
                                            allFailed -> tr("Matches unavailable", "المباريات غير متاحة")
                                            filter == FeedFilter.LIVE -> tr("No live matches right now", "لا توجد مباريات مباشرة حالياً")
                                            filter == FeedFilter.UPCOMING -> tr("No upcoming matches", "لا توجد مباريات قادمة")
                                            else -> tr("No matches today", "لا توجد مباريات اليوم")
                                        }
                                        Label(title, 20, weight = FontWeight.Bold, center = true)
                                        Label(
                                            when {
                                                searchQuery.isNotBlank() -> tr("Try another team, league, or channel name.", "جرّب اسماً آخر للفريق أو البطولة.")
                                                allFailed -> tr("Check your connection and try again.", "تحقق من اتصالك وحاول مجدداً.")
                                                sources.isEmpty() -> tr("Enable a provider in Settings.", "فعّل أحد المصادر من الإعدادات.")
                                                else -> tr("Check the Channels tab or refresh later.", "تصفح تبويب القنوات أو حدّث لاحقاً.")
                                            },
                                            14,
                                            Muted,
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            lines = 2,
                                            center = true
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Action(tr("Retry", "إعادة المحاولة"), Modifier.focusRequester(focus), primary = true) {
                                                retry++
                                                onRefresh()
                                            }
                                            Action(tr("Channels", "القنوات")) { filter = FeedFilter.CHANNELS }
                                        }
                                    }
                                    else -> {
                                        val featured = enrichFixtureWithChannels(games.first(), allStations)
                                        val featuredEspn = espnByFixtureKey[featured.key]?.takeIf { it.live || it.finished }
                                        Box(
                                            Modifier
                                                .onFocusChanged {
                                                    if (tv && it.hasFocus && scroll.value > 0) scope.launch { scroll.animateScrollTo(0) }
                                                }
                                                .focusGroup()
                                        ) {
                                            Hero(
                                                game = featured,
                                                now = now,
                                                focus = focus,
                                                watch = { openMatch(featured) },
                                                details = { openMatch(featured) },
                                                onStats = featuredEspn?.let { ev -> { espnSheetTarget = featured to ev } }
                                            )
                                        }

                                        val rest = games.drop(1)
                                        if (rest.isNotEmpty()) {
                                            Spacer(Modifier.height(18.dp))
                                            if (tv) {
                                                for (row in rest.chunked(3)) {
                                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                                        row.forEach { rawGame ->
                                                            key(rawGame.key) {
                                                                val enriched = remember(rawGame, allStations) {
                                                                    enrichFixtureWithChannels(rawGame, allStations)
                                                                }
                                                                val espnEvent = espnByFixtureKey[enriched.key]?.takeIf { it.live || it.finished }
                                                                TvMatchCard(
                                                                    game = enriched,
                                                                    modifier = Modifier.weight(1f),
                                                                    onStats = espnEvent?.let { ev -> { espnSheetTarget = enriched to ev } },
                                                                    onClick = { openMatch(enriched) }
                                                                )
                                                            }
                                                        }
                                                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                                    }
                                                    Spacer(Modifier.height(16.dp))
                                                }
                                            } else {
                                                // Unified hairline-separated league groups (clean, zero card spam)
                                                val leagueGroups = remember(rest, ar) {
                                                    rest.groupBy { canonicalLeagueTitle(it.league(ar), ar) }
                                                        .entries.toList()
                                                }
                                                Column(
                                                    Modifier.fillMaxWidth(),
                                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                                ) {
                                                    leagueGroups.forEach { (leagueTitle, leagueMatches) ->
                                                        LeagueFixtureGroup(
                                                            title = leagueTitle,
                                                            matches = leagueMatches,
                                                            allStations = allStations,
                                                            espnByFixtureKey = espnByFixtureKey,
                                                            now = now,
                                                            onSelect = { openMatch(it) },
                                                            onStats = { fx, ev -> espnSheetTarget = fx to ev }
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

        // Phone Floating Glass 2-Tab Dock + Continue Watching Mini-Bar
        if (!tv) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.45f to Navy.copy(alpha = 0.86f),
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
                    onChannels = filter == FeedFilter.CHANNELS,
                    selectMatches = { if (filter == FeedFilter.CHANNELS) filter = FeedFilter.ALL },
                    selectChannels = { filter = FeedFilter.CHANNELS }
                )
            }
        }

        if (settings) {
            SettingsPanel(
                report = report,
                busy = busy,
                appUpdateState = appUpdateState,
                onStartAppUpdate = onStartAppUpdate,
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

        enrichedFeedFixtures.firstOrNull { it.key == selected }?.let { rawGame ->
            val game = remember(rawGame, allStations) { enrichFixtureWithChannels(rawGame, allStations) }
            val matchedEspn = espnByFixtureKey[game.key]?.takeIf { it.live || it.finished }
            if (game.broadcasts.isNotEmpty()) {
                BroadcastPanel(
                    game = game,
                    current = null,
                    dismiss = { selected = null },
                    channelsLoading = channelsLoading,
                    onOpenStats = matchedEspn?.let { ev ->
                        {
                            selected = null
                            espnSheetTarget = game to ev
                        }
                    }
                ) { chosen, _ ->
                    watch(game, source = chosen)
                }
            } else {
                MatchDetailsSheet(
                    game = game,
                    now = now,
                    channelsLoading = channelsLoading,
                    onWatch = { chosen -> watch(game, chosen) },
                    onDismiss = { selected = null }
                )
            }
        }

        espnSheetTarget?.let { (targetGame, targetEspn) ->
            EspnMatchSheet(
                game = targetGame,
                espnEvent = targetEspn,
                onWatch = if (targetGame.broadcasts.isNotEmpty()) {
                    {
                        espnSheetTarget = null
                        openMatch(targetGame)
                    }
                } else null,
                onDismiss = { espnSheetTarget = null }
            )
        }
    }
}

private fun Fixture.distinctProviderCount(): Int =
    broadcasts.map { it.source.entry.id }.distinct().size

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
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = PanelAlt.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, Lime.copy(alpha = 0.32f)),
        shadowElevation = 10.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onResume)
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PulsingDot(Coral, 8.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                val title = lastPlayed.fixture.channel ?: lastPlayed.fixture.home(LocalArabic.current)
                Label(title, 12, White, FontWeight.Bold)
                val sub = listOfNotNull(
                    tr("Continue", "متابعة"),
                    lastPlayed.providerName,
                    lastPlayed.qualityLabel
                ).joinToString(" · ")
                Label(sub, 11, Muted)
            }
            Box(
                Modifier
                    .size(30.dp)
                    .background(Lime, CircleShape)
                    .clickable(onClick = onResume),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, null, tint = Navy, modifier = Modifier.size(18.dp))
            }
            Box(
                Modifier
                    .size(30.dp)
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
    onChannels: Boolean,
    selectMatches: () -> Unit,
    selectChannels: () -> Unit
) {
    Surface(
        shape = Pill,
        color = Panel.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, White.copy(alpha = 0.12f)),
        shadowElevation = 14.dp
    ) {
        Row(
            Modifier.padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DockItem(
                icon = Icons.Default.SportsSoccer,
                label = tr("Matches", "المباريات"),
                selected = !onChannels,
                onClick = selectMatches
            )
            DockItem(
                icon = Icons.Default.LiveTv,
                label = tr("Channels", "القنوات"),
                selected = onChannels,
                onClick = selectChannels
            )
        }
    }
}

@Composable
private fun DockItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tint = if (selected) Navy else Muted
    Row(
        Modifier
            .height(40.dp)
            .action(Pill, if (selected) Lime else Color.Transparent, click = onClick)
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(17.dp))
        Label(label, 13, tint, FontWeight.Bold)
    }
}

@Composable
private fun MatchDetailsSheet(
    game: Fixture,
    now: Long,
    channelsLoading: Boolean,
    onWatch: (Broadcast) -> Unit,
    onDismiss: () -> Unit
) {
    val ar = LocalArabic.current
    val focus = remember { FocusRequester() }
    val providerOptions = remember(game.broadcasts) {
        game.broadcasts.groupBy { it.source.entry.id }.values.map { group -> group.maxBy { it.qualityRank } }
    }
    Sheet(tr("Match details", "تفاصيل المباراة"), onDismiss) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                TeamCrest(game.homeLogo, game.homeMark, game.home(ar), 54.dp)
                Spacer(Modifier.height(6.dp))
                Label(game.home(ar), 14, weight = FontWeight.Bold, center = true, lines = 2)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
                if (game.live) LiveTag(game.match.minute, true)
                else Label(kickoff(game, now), 12, Lime, FontWeight.Bold, center = true)
                Spacer(Modifier.height(4.dp))
                Label(game.score(ar), 22, White, FontWeight.Black)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                TeamCrest(game.awayLogo, game.awayMark, game.away(ar), 54.dp)
                Spacer(Modifier.height(6.dp))
                Label(game.away(ar), 14, weight = FontWeight.Bold, center = true, lines = 2)
            }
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
                    text = option.source.entry.name,
                    modifier = Modifier.fillMaxWidth().then(if (idx == 0) Modifier.focusRequester(focus) else Modifier),
                    primary = idx == 0,
                    icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) }
                ) { onWatch(option) }
            }
            if (LocalTv.current) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        } else {
            Label(
                tr("Channel will appear when available.", "ستظهر القناة الناقلة عند توفرها."),
                14,
                Muted,
                lines = 2
            )
            if (LocalTv.current) {
                Action(tr("Close", "إغلاق"), Modifier.fillMaxWidth().focusRequester(focus), onClick = onDismiss)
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
internal fun LiveTag(minute: Int?, large: Boolean = false) {
    val ar = LocalArabic.current
    Row(
        Modifier
            .then(
                if (large) Modifier.background(Coral.copy(alpha = .16f), Pill)
                    .border(1.dp, Coral.copy(alpha = 0.4f), Pill)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                else Modifier
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PulsingDot(Coral, 7.dp)
        Spacer(Modifier.width(6.dp))
        Label(
            tr("LIVE", "مباشر") + (minute?.let { "  " + String.format(if (ar) Locale("ar") else Locale.US, "%d′", it) } ?: ""),
            if (large || LocalTv.current) 12 else 11,
            Coral,
            FontWeight.Black
        )
    }
}

@Composable
private fun Hero(
    game: Fixture,
    now: Long,
    focus: FocusRequester,
    watch: () -> Unit,
    details: () -> Unit,
    onStats: (() -> Unit)? = null
) {
    val tv = LocalTv.current
    val ar = LocalArabic.current
    val score = game.match
    val providerCount = game.distinctProviderCount()
    val heroAction = if (game.broadcasts.isNotEmpty()) watch else details
    val heroShape = RoundedCornerShape(22.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .then(
                if (tv && onStats == null) Modifier
                    .focusRequester(focus)
                    .action(heroShape, Color.Transparent, scaleOnTvFocus = true, click = heroAction)
                else Modifier.clip(heroShape)
            )
            .border(1.dp, White.copy(.11f), heroShape)
    ) {
        MatchBackdrop()
        if (!tv) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(game) {
                        detectTapGestures { details() }
                    }
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (tv) 24.dp else 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (!game.leagueLogo.isNullOrBlank()) TeamCrest(game.leagueLogo, 0, game.league(ar), 20.dp)
                else LineIcon(Lime, cup = true)
                Spacer(Modifier.width(7.dp))
                Label(game.league(ar).ifBlank { tr("Featured Match", "مباراة مميزة") }, 13, White, FontWeight.Bold)
            }

            Spacer(Modifier.height(if (tv) 10.dp else 12.dp))

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth(if (tv) .88f else 1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    @Composable
                    fun RowScope.team(name: String, logo: String?, mark: Int, rawName: String) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            TeamCrest(logo, mark, rawName, if (tv) 72.dp else 60.dp)
                            Spacer(Modifier.height(6.dp))
                            Label(name, if (tv) 17 else 14, weight = FontWeight.Bold, center = true, lines = 2)
                        }
                    }

                    team(game.home(ar), game.homeLogo, game.homeMark, score.home.name)
                    Column(Modifier.weight(.86f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (game.live) {
                            LiveTag(score.minute, true)
                            Spacer(Modifier.height(5.dp))
                            Label(game.score(ar), if (tv) 44 else 28, weight = FontWeight.Black, center = true)
                        } else {
                            Label(
                                score.kickoffUtc?.let { formatCountdown(it, now, ar) } ?: tr("Kickoff", "تبدأ"),
                                12,
                                Lime,
                                FontWeight.Bold
                            )
                            Spacer(Modifier.height(2.dp))
                            Label(
                                score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "لم يحدد"),
                                if (tv) 36 else 24,
                                White,
                                weight = FontWeight.Black
                            )
                        }
                    }
                    team(game.away(ar), game.awayLogo, game.awayMark, score.away.name)
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .background(Color.Transparent),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val meta = listOfNotNull(
                    game.broadcastChannel,
                    when (providerCount) {
                        0 -> null
                        1 -> tr("1 provider", "مصدر واحد")
                        2 -> tr("2 providers", "مصدران")
                        else -> tr("$providerCount providers", "$providerCount مصادر")
                    }
                ).joinToString(" · ")
                Label(meta, 12, Muted, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                val ctaText = if (game.broadcasts.isNotEmpty()) {
                    if (game.live) tr("Watch", "شاهد") else tr("Open", "فتح")
                } else tr("Details", "التفاصيل")
                val ctaPrimary = game.broadcasts.isNotEmpty()
                if (tv) {
                    if (onStats != null) {
                        // Two focusable actions side-by-side: D-pad Right (LTR) / Left (RTL) moves Watch <-> Stats
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Action(
                                text = ctaText,
                                modifier = Modifier.focusRequester(focus),
                                primary = ctaPrimary,
                                icon = if (ctaPrimary) ({ Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) }) else null,
                                onClick = heroAction
                            )
                            Action(
                                text = tr("Stats", "الإحصائيات"),
                                icon = { Icon(Icons.Default.QueryStats, null, Modifier.size(18.dp), tint = it) },
                                onClick = onStats
                            )
                        }
                    } else {
                        Row(
                            Modifier
                                .heightIn(min = 38.dp)
                                .background(if (ctaPrimary) Lime else White.copy(alpha = 0.08f), Pill)
                                .border(1.dp, if (ctaPrimary) Lime.copy(alpha = 0.4f) else White.copy(alpha = 0.12f), Pill)
                                .padding(horizontal = 18.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            val ink = if (ctaPrimary) Navy else White
                            if (ctaPrimary) Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = ink)
                            Label(ctaText, 14, ink, FontWeight.Bold)
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onStats != null) {
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .action(CircleShape, White.copy(alpha = 0.08f), click = onStats),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.QueryStats,
                                    contentDescription = tr("Match stats", "إحصائيات المباراة"),
                                    tint = White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Action(
                            text = ctaText,
                            modifier = Modifier.focusRequester(focus),
                            primary = ctaPrimary,
                            icon = if (ctaPrimary) ({ Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) }) else null,
                            onClick = heroAction
                        )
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
    espnByFixtureKey: Map<String, EspnScoreboardEvent>,
    now: Long,
    onSelect: (Fixture) -> Unit,
    onStats: (Fixture, EspnScoreboardEvent) -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(width = 3.dp, height = 13.dp).background(Lime, Pill))
            Label(title, 13, Muted, FontWeight.Bold, modifier = Modifier.weight(1f))
            Label("${matches.size}", 11, Dim, FontWeight.SemiBold)
        }
        Surface(
            shape = shape,
            color = Panel,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Column(Modifier.fillMaxWidth()) {
                matches.forEachIndexed { idx, rawGame ->
                    key(rawGame.key) {
                        val enriched = remember(rawGame, allStations) { enrichFixtureWithChannels(rawGame, allStations) }
                        val espnEvent = espnByFixtureKey[enriched.key]?.takeIf { it.live || it.finished }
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
                            onStats = espnEvent?.let { ev -> { onStats(enriched, ev) } },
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
            Modifier.width(46.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (game.live) {
                val minText = score.minute?.let { String.format(if (ar) Locale("ar") else Locale.US, "%d′", it) }
                    ?: tr("LIVE", "مباشر")
                Label(minText, 11, Coral, FontWeight.Black, center = true)
                if (score.minute != null) Label(tr("LIVE", "مباشر"), 9, Coral.copy(alpha = 0.8f), FontWeight.Bold, center = true)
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
                    TeamCrest(game.homeLogo, game.homeMark, score.home.name, 20.dp)
                    Label(game.home(ar), 13, White, FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (game.live && hasGoals) {
                        Label(String.format(if (ar) Locale("ar") else Locale.US, "%d", score.home.goals), 13, White, FontWeight.Black)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TeamCrest(game.awayLogo, game.awayMark, score.away.name, 20.dp)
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
                Modifier.widthIn(max = 92.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (!game.broadcastChannel.isNullOrBlank()) {
                    Label(game.broadcastChannel!!, 11, White, FontWeight.Bold)
                }
                if (providerCount > 0) {
                    Label(
                        when (providerCount) {
                            1 -> tr("1 provider", "مصدر")
                            2 -> tr("2 providers", "مصدران")
                            else -> tr("$providerCount providers", "$providerCount مصادر")
                        },
                        10,
                        Dim,
                        FontWeight.Medium
                    )
                }
            }
            if (onStats != null) {
                Box(
                    Modifier
                        .size(32.dp)
                        .action(CircleShape, White.copy(alpha = 0.07f), click = onStats),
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
    val shape = RoundedCornerShape(16.dp)
    val score = game.match
    val providerNames = remember(game.broadcasts) {
        game.broadcasts.map { it.source.entry.name }.distinct()
    }
    val providerCount = providerNames.size
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = shape,
            color = Panel,
            border = BorderStroke(1.dp, if (game.live) Coral.copy(alpha = 0.35f) else White.copy(alpha = 0.08f)),
            modifier = Modifier.weight(1f).action(shape, Panel, scaleOnTvFocus = true, click = onClick)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(game.league(ar).ifBlank { tr("Match", "مباراة") }, 12, Lime, FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (game.live) LiveTag(score.minute)
                    else Label(score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "—"), 12, White, FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.homeLogo, game.homeMark, score.home.name, 42.dp)
                        Spacer(Modifier.height(4.dp))
                        Label(game.home(ar), 13, White, FontWeight.Bold, center = true, lines = 2)
                    }
                    Label(game.score(ar), if (game.live) 19 else 14, if (game.live) White else Lime, FontWeight.Black, Modifier.padding(horizontal = 8.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.awayLogo, game.awayMark, score.away.name, 42.dp)
                        Spacer(Modifier.height(4.dp))
                        Label(game.away(ar), 13, White, FontWeight.Bold, center = true, lines = 2)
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
                        if (providerCount > 0) {
                            Spacer(Modifier.width(8.dp))
                            SourceBadgePill(
                                text = when (providerCount) {
                                    1 -> providerNames.first()
                                    2 -> tr("2 providers", "مصدران")
                                    else -> tr("$providerCount providers", "$providerCount مصادر")
                                },
                                highlighted = providerCount > 1
                            )
                        }
                    }
                }
            }
        }
        if (onStats != null) {
            // Trailing focusable Stats button: D-pad Right (LTR) / Left (RTL) steps from match card -> Stats
            Box(
                Modifier
                    .size(width = 42.dp, height = 84.dp)
                    .action(RoundedCornerShape(14.dp), Panel, scaleOnTvFocus = true, click = onStats)
                    .border(1.dp, Lime.copy(alpha = 0.25f), RoundedCornerShape(14.dp)),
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
private fun MatchesShimmer() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ShimmerBox(Modifier.fillMaxWidth().height(190.dp), RoundedCornerShape(22.dp))
        ShimmerBox(Modifier.size(width = 140.dp, height = 14.dp), Pill)
        ShimmerBox(Modifier.fillMaxWidth().height(156.dp), RoundedCornerShape(18.dp))
        ShimmerBox(Modifier.size(width = 120.dp, height = 14.dp), Pill)
        ShimmerBox(Modifier.fillMaxWidth().height(120.dp), RoundedCornerShape(18.dp))
    }
}
