package app.anashot

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MatchesScreen(
    report: Report,
    busy: Boolean,
    diagnostics: Boolean,
    onRefresh: () -> Unit,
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
    var favorites by remember {
        mutableStateOf(context.preferences.getStringSet("favorite_channels", emptySet()).orEmpty().toSet())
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
    var retry by remember { mutableIntStateOf(0) }
    var feed by remember(sources) { mutableStateOf(ScheduleState(waiting = sources.isNotEmpty())) }
    var matchRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(sources, retry) {
        if (sources.isEmpty()) return@LaunchedEffect
        (context as MainActivity).lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                matchRefreshing = true
                refreshMatches(sources) { result ->
                    if (result.complete || !feed.complete || feed.fixtures.isEmpty()) feed = result
                    if (result.complete) matchRefreshing = false
                }
                matchRefreshing = false
                delay(60_000)
            }
        }
    }

    // Shared background channel cache (used by both Channels tab and cross-provider match source picker)
    val channelResults = remember(channelSources, retry) { mutableStateMapOf<String, List<Station>?>() }
    LaunchedEffect(channelSources, retry) {
        coroutineScope {
            for (source in channelSources) launch {
                channelResults[source.entry.id] = providerCall(25_000) {
                    (source.provider as ChannelProvider).listChannels().asSequence()
                        .filter { it.ref.isNotBlank() && it.name.isNotBlank() }
                        .distinctBy { it.ref }
                        .take(2000)
                        .map { Station(source, it, matchChannelKey(it.name)) }
                        .toList()
                }
            }
        }
    }
    val channelsLoading = channelResults.size < channelSources.size || (busy && channelSources.isEmpty())
    val allStations = remember(channelResults.toMap(), channelSources) {
        channelSources.flatMap { channelResults[it.entry.id].orEmpty() }
    }

    val ar = LocalArabic.current
    var filter by rememberSaveable { mutableStateOf(FeedFilter.ALL) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedProviderId by rememberSaveable { mutableStateOf<String?>(null) }

    val loading = (feed.waiting && feed.fixtures.isEmpty()) || (report.message.isEmpty() && busy)
    val allFailed = sources.isNotEmpty() && feed.failures.size == sources.size
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val scheduleSelection = remember(feed.fixtures, scheduleSource) {
        selectScheduleFixtures(feed.fixtures, scheduleSource)
    }
    val schedule = scheduleSelection.fixtures
    val games = remember(filter, schedule, searchQuery) {
        val q = normalizedToken(searchQuery)
        schedule.visible(filter).filter { fx ->
            q.isEmpty() ||
                normalizedToken(fx.home(ar)).contains(q) ||
                normalizedToken(fx.away(ar)).contains(q) ||
                normalizedToken(fx.league(ar)).contains(q) ||
                normalizedToken(fx.broadcastChannel).contains(q) ||
                normalizedToken(fx.commentary).contains(q)
        }
    }
    val liveCount = remember(schedule) { schedule.count { it.live } }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val available = games.isNotEmpty()
    val sidePad = if (tv) 40.dp else 16.dp

    fun watch(item: Fixture, source: Broadcast? = null) {
        selected = null
        if (item.broadcasts.isEmpty()) {
            selected = item.key
            return
        }
        val preferred = source?.source?.entry?.id
            ?: selectedProviderId?.takeIf { pid -> item.broadcasts.any { it.source.entry.id == pid } }
        val preferredRef = source?.ref
        PlayerActivity.pending = item
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra("provider", preferred)
                .putExtra("ref", preferredRef)
                .putExtra("event", item.key)
        )
    }

    fun toggleFavorite(matchKey: String) {
        favorites = if (matchKey in favorites) favorites - matchKey else favorites + matchKey
        context.preferences.edit().putStringSet("favorite_channels", favorites).apply()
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
    BackHandler(searchOpen && !settings && selected == null) {
        searchOpen = false
        searchQuery = ""
    }
    BackHandler(!searchOpen && filter != FeedFilter.ALL && !settings && selected == null) { filter = FeedFilter.ALL }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Navy)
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
                FeedFilter.entries.forEach { tab ->
                    val current = filter == tab
                    val text = when (tab) {
                        FeedFilter.ALL -> tr("Matches", "المباريات")
                        FeedFilter.CHANNELS -> tr("Channels", "القنوات")
                        FeedFilter.LIVE -> if (liveCount > 0) tr("Live ($liveCount)", "مباشر ($liveCount)") else tr("Live", "مباشر")
                        FeedFilter.UPCOMING -> tr("Upcoming", "القادمة")
                    }
                    Box(
                        Modifier
                            .semantics { this.selected = current }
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
                Surface(shape = Pill, color = Coral.copy(alpha = 0.14f), border = BorderStroke(1.dp, Coral.copy(alpha = 0.35f))) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        PulsingDot(Coral, 6.dp)
                        Label("$liveCount", 11, Coral, FontWeight.Black)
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
            Box(Modifier.size(44.dp).action {
                searchOpen = !searchOpen
                if (!searchOpen) searchQuery = ""
            }, contentAlignment = Alignment.Center) {
                Icon(
                    if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                    tr("Search", "بحث"),
                    tint = if (searchOpen) Lime else White
                )
            }
            Box(Modifier.size(44.dp).action {
                retry++
                onRefresh()
            }, contentAlignment = Alignment.Center) {
                if (matchRefreshing && feed.fixtures.isNotEmpty()) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, tr("Refresh", "تحديث"), tint = White)
                }
            }
            Box(Modifier.size(44.dp).action { settings = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Settings, tr("Settings", "الإعدادات"), tint = White)
            }
        }

        AnimatedVisibility(visible = searchOpen) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 6.dp),
                placeholder = { Label(tr("Search teams, leagues, channels…", "ابحث عن فريق أو دوري أو قناة…"), 14, Muted) },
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

        // Main content area (weighted so phone bottom nav stays anchored above gesture bar)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (filter == FeedFilter.CHANNELS) {
                Channels(
                    active = active,
                    channelResults = channelResults,
                    channelsLoading = channelsLoading,
                    searchQuery = searchQuery,
                    selectedProviderId = selectedProviderId,
                    onSelectProvider = { selectedProviderId = it },
                    favorites = favorites,
                    onToggleFavorite = ::toggleFavorite,
                    settings = { settings = true },
                    refresh = { retry++; onRefresh() },
                    play = { watch(it) }
                )
            } else {
                val matchesContent: @Composable () -> Unit = {
                    Column(Modifier.fillMaxSize()) {
                        // Compact phone sub-filter pills (All / Live / Upcoming) + active schedule hint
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
                                    label = tr("All (${schedule.size})", "الكل (${schedule.size})"),
                                    selected = filter == FeedFilter.ALL
                                ) { filter = FeedFilter.ALL }
                                FilterChipPill(
                                    label = if (liveCount > 0) tr("Live ($liveCount)", "مباشر ($liveCount)") else tr("Live", "مباشر"),
                                    selected = filter == FeedFilter.LIVE
                                ) { filter = FeedFilter.LIVE }
                                FilterChipPill(
                                    label = tr("Upcoming", "القادمة"),
                                    selected = filter == FeedFilter.UPCOMING
                                ) { filter = FeedFilter.UPCOMING }
                            }
                        }

                        if (scheduleSelection.fellBack && scheduleSelection.activeProviderId != null) {
                            val activeName = report.installed.find { it.entry.id == scheduleSelection.activeProviderId }?.entry?.name
                                ?: scheduleSelection.activeProviderId
                            Label(
                                tr(
                                    "Showing $activeName schedule (primary has no events right now)",
                                    "يُعرض جدول $activeName (لا توجد مباريات في المصدر الأساسي حالياً)"
                                ),
                                12,
                                Muted,
                                modifier = Modifier.padding(horizontal = sidePad, vertical = 2.dp)
                            )
                        }

                        if (!loading && !allFailed && feed.failures.isNotEmpty()) {
                            Label(
                                tr("Unavailable · ", "غير متاح · ") + feed.failures.joinToString(),
                                13,
                                Coral,
                                modifier = Modifier.padding(horizontal = sidePad, vertical = 4.dp)
                            )
                        }

                        LaunchedEffect(filter) { scroll.scrollTo(0) }
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(scroll)
                                .padding(horizontal = sidePad, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            when {
                                loading -> CircularProgressIndicator(modifier = Modifier.padding(54.dp), color = Lime)
                                !available -> {
                                    Spacer(Modifier.height(48.dp))
                                    val title = when {
                                        sources.isEmpty() -> tr("No active providers", "لا توجد مصادر مفعلة")
                                        searchQuery.isNotBlank() -> tr("No matching fixtures", "لا توجد مباريات مطابقة")
                                        allFailed -> tr("Matches unavailable", "المباريات غير متاحة")
                                        filter == FeedFilter.LIVE -> tr("No live matches right now", "لا توجد مباريات مباشرة حالياً")
                                        filter == FeedFilter.UPCOMING -> tr("No upcoming matches", "لا توجد مباريات قادمة")
                                        else -> tr("No matches today", "لا توجد مباريات اليوم")
                                    }
                                    Label(title, 22, weight = FontWeight.Bold, center = true)
                                    Label(
                                        when {
                                            searchQuery.isNotBlank() -> tr("Try another team, league, or channel name.", "جرّب اسماً آخر للفريق أو البطولة.")
                                            allFailed -> tr("Check your connection and try again.", "تحقق من اتصالك وحاول مجدداً.")
                                            sources.isEmpty() -> tr("Enable a provider in Settings.", "فعّل أحد المصادر من الإعدادات.")
                                            else -> tr("Check the Channels tab or refresh later.", "تصفح تبويب القنوات أو حدّث لاحقاً.")
                                        },
                                        15,
                                        Muted,
                                        modifier = Modifier.padding(vertical = 14.dp),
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
                                            watch = {
                                                if (featured.broadcasts.size > 1) selected = featured.key
                                                else watch(featured)
                                            },
                                            details = { selected = featured.key }
                                        )
                                    }
                                    val rest = games.drop(1)
                                    val groups = if (tv) listOf(rest) else listOf(rest.filter { it.live }, rest.filterNot { it.live })
                                    for (list in groups.filter { it.isNotEmpty() }) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            val heading = when {
                                                tv -> tr("More matches", "مباريات أخرى")
                                                list.first().live -> tr("Also live", "مباشر أيضاً")
                                                else -> tr("Coming up", "المباريات القادمة")
                                            }
                                            Label(heading, if (tv) 20 else 18, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                            Label(tr("Today, ", "اليوم، ") + timeString(now, "d MMM", ar), 12, Muted)
                                        }
                                        val cols = if (tv) 3 else 1
                                        for (row in list.chunked(cols)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                                row.forEach { rawGame ->
                                                    key(rawGame.key) {
                                                        val enriched = remember(rawGame, allStations) {
                                                            enrichFixtureWithChannels(rawGame, allStations)
                                                        }
                                                        MatchCard(enriched, now, Modifier.weight(1f)) {
                                                            selected = rawGame.key
                                                        }
                                                    }
                                                }
                                                if (cols > 1) repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                                            }
                                            Spacer(Modifier.height(if (tv) 18.dp else 12.dp))
                                        }
                                    }
                                    Spacer(Modifier.height(22.dp))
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

        // Sleek phone bottom navigation bar (replaces stacked Matches/Channels/Filter bars)
        if (!tv) {
            PhoneBottomNav(
                onChannels = filter == FeedFilter.CHANNELS,
                liveCount = liveCount,
                selectMatches = { if (filter == FeedFilter.CHANNELS) filter = FeedFilter.ALL },
                selectChannels = { filter = FeedFilter.CHANNELS }
            )
        }
    }

    if (settings) {
        SettingsPanel(
            report = report,
            busy = busy,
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

    feed.fixtures.firstOrNull { it.key == selected }?.let { rawGame ->
        val game = remember(rawGame, allStations) { enrichFixtureWithChannels(rawGame, allStations) }
        if (game.live && game.broadcasts.isNotEmpty()) {
            BroadcastPanel(
                game = game,
                current = null,
                dismiss = { selected = null },
                channelsLoading = channelsLoading
            ) { chosen, variant ->
                if (variant != null) {
                    context.preferences.edit()
                        .putString("quality", variant.quality)
                        .putString("commentary", variant.commentary)
                        .apply()
                }
                watch(game, source = chosen)
            }
        } else {
            Sheet(tr("Match details", "تفاصيل المباراة"), { selected = null }) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.homeLogo, game.homeMark, game.home(ar), 56.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.home(ar), 15, weight = FontWeight.Bold, center = true, lines = 2)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 8.dp)) {
                        if (game.live) LiveTag(game.match.minute, true)
                        else Label(kickoff(game, now), 13, Lime, FontWeight.Bold, center = true)
                        Spacer(Modifier.height(4.dp))
                        Label(game.score(ar), 22, White, FontWeight.Black)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.awayLogo, game.awayMark, game.away(ar), 56.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.away(ar), 15, weight = FontWeight.Bold, center = true, lines = 2)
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
                                    if (!game.leagueLogo.isNullOrBlank()) {
                                        TeamCrest(game.leagueLogo, 0, game.league(ar), 22.dp)
                                    }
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
                if (game.broadcasts.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label(
                            tr("Broadcast starts around kickoff, or open a source directly.", "يبدأ البث عند انطلاق المباراة، أو يمكنك فتح أحد المصادر الآن."),
                            13,
                            Muted,
                            modifier = Modifier.weight(1f),
                            lines = 3
                        )
                        if (channelsLoading) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = Lime, strokeWidth = 2.dp)
                        }
                    }
                    game.broadcasts.forEachIndexed { idx, option ->
                        Action(
                            text = tr("Watch via ", "مشاهدة عبر ") + (option.label ?: option.source.entry.name),
                            modifier = Modifier.fillMaxWidth(),
                            primary = idx == 0,
                            icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) }
                        ) { watch(game, source = option) }
                    }
                } else {
                    Label(
                        tr("Upcoming fixture. Broadcast channel will appear once assigned.", "مباراة قادمة. ستظهر القناة الناقلة عند توفرها."),
                        14,
                        Muted,
                        lines = 3
                    )
                }
                Action(tr("Back to matches", "العودة للمباريات"), Modifier.fillMaxWidth()) { selected = null }
            }
        }
    }
    }
}

@Composable
private fun PhoneBottomNav(
    onChannels: Boolean,
    liveCount: Int,
    selectMatches: () -> Unit,
    selectChannels: () -> Unit
) {
    Surface(
        color = Panel,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BottomNavItem(
                icon = Icons.Default.SportsSoccer,
                label = if (liveCount > 0) tr("Matches ($liveCount)", "المباريات ($liveCount)") else tr("Matches", "المباريات"),
                selected = !onChannels,
                modifier = Modifier.weight(1f),
                onClick = selectMatches
            )
            BottomNavItem(
                icon = Icons.Default.LiveTv,
                label = tr("Channels", "القنوات"),
                selected = onChannels,
                modifier = Modifier.weight(1f),
                onClick = selectChannels
            )
        }
    }
}

@Composable
private fun BottomNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tint = if (selected) Navy else Muted
    Row(
        modifier
            .heightIn(min = 44.dp)
            .action(Pill, if (selected) Lime else Color.Transparent, click = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
        Label(label, 14, tint, FontWeight.Bold)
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
        totalMinutes < 2 -> if (ar) "الآن تقريباً" else "Starting soon"
        hours == 0 -> if (ar) "خلال $mins د" else "In ${mins}m"
        mins == 0 -> if (ar) "خلال $hours س" else "In ${hours}h"
        else -> if (ar) "خلال $hours س $mins د" else "In ${hours}h ${mins}m"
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
    details: () -> Unit
) {
    val tv = LocalTv.current
    val ar = LocalArabic.current
    val score = game.match
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .border(1.dp, White.copy(.11f), RoundedCornerShape(22.dp))
    ) {
        MatchBackdrop()
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(game) {
                    detectTapGestures { details() }
                }
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (tv) 24.dp else 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (!game.leagueLogo.isNullOrBlank()) {
                    TeamCrest(game.leagueLogo, 0, game.league(ar), 22.dp)
                } else {
                    LineIcon(Lime, cup = true)
                }
                Spacer(Modifier.width(7.dp))
                Label(game.league(ar).ifBlank { tr("Featured Match", "مباراة مميزة") }, 14, White, FontWeight.Bold)
                if (game.broadcasts.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    val providers = game.broadcasts.map { it.source.entry.name }.distinct()
                    SourceBadgePill(
                        if (providers.size > 1) "${providers.first()} +${providers.size - 1}" else providers.first(),
                        highlighted = providers.size > 1
                    )
                }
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
                            TeamCrest(logo, mark, rawName, if (tv) 76.dp else 66.dp)
                            Spacer(Modifier.height(6.dp))
                            Label(name, if (tv) 18 else 15, weight = FontWeight.Bold, center = true, lines = 2)
                        }
                    }

                    team(game.home(ar), game.homeLogo, game.homeMark, score.home.name)
                    Column(Modifier.weight(.92f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (game.live) {
                            LiveTag(score.minute, true)
                            Spacer(Modifier.height(4.dp))
                            Label(game.score(ar), if (tv) 48 else 32, weight = FontWeight.Black, center = true)
                        } else {
                            Label(
                                score.kickoffUtc?.let { formatCountdown(it, now, ar) } ?: tr("Kickoff", "تبدأ الساعة"),
                                12,
                                Lime,
                                FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(2.dp))
                            Label(
                                score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "لم يحدد"),
                                if (tv) 38 else 26,
                                White,
                                weight = FontWeight.Black
                            )
                        }
                        if (!game.broadcastChannel.isNullOrBlank() || !game.commentary.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            val meta = listOfNotNull(game.broadcastChannel, game.commentary).joinToString(" · ")
                            Label(meta, 12, Muted, center = true, lines = 1)
                        }
                    }
                    team(game.away(ar), game.awayLogo, game.awayMark, score.away.name)
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(if (tv) 16.dp else 10.dp, Alignment.CenterHorizontally)
            ) {
                if (game.broadcasts.isNotEmpty()) {
                    Action(
                        text = if (game.live) tr("Watch live", "شاهد الآن") else tr("Choose source", "اختر المصدر"),
                        modifier = Modifier.focusRequester(focus),
                        primary = true,
                        icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp), tint = it) },
                        onClick = watch
                    )
                    val count = game.broadcasts.size
                    Action(
                        text = when (count) {
                            1 -> tr("1 source", "مصدر واحد")
                            2 -> tr("2 sources", "مصدران")
                            else -> tr("$count sources", "$count مصادر")
                        },
                        icon = { LineIcon(it) },
                        onClick = details
                    )
                } else {
                    Action(tr("Match details", "تفاصيل المباراة"), Modifier.focusRequester(focus), primary = true, onClick = details)
                }
            }
        }
    }
}

@Composable
private fun MatchCard(game: Fixture, now: Long, modifier: Modifier, onClick: () -> Unit) {
    val tv = LocalTv.current
    val ar = LocalArabic.current
    val shape = RoundedCornerShape(16.dp)
    val score = game.match

    Surface(
        shape = shape,
        color = Panel,
        border = BorderStroke(
            1.dp,
            if (game.live) Coral.copy(alpha = 0.35f) else White.copy(alpha = 0.08f)
        ),
        modifier = modifier.action(shape, Panel, scaleOnTvFocus = true, click = onClick)
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Top League + Status Bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(PanelAlt)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!game.leagueLogo.isNullOrBlank()) {
                    TeamCrest(game.leagueLogo, 0, game.league(ar), 18.dp)
                }
                Label(
                    game.league(ar).ifBlank { tr("Match", "مباراة") },
                    12,
                    Lime,
                    FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (game.broadcasts.isNotEmpty()) {
                    val providers = game.broadcasts.map { it.source.entry.name }.distinct()
                    val badge = if (providers.size > 1) {
                        "${providers.first()} +${providers.size - 1}"
                    } else {
                        providers.first()
                    }
                    SourceBadgePill(badge, highlighted = providers.size > 1)
                }
                if (game.live) LiveTag(score.minute)
                else Label(
                    score.kickoffUtc?.let { timeString(it, "HH:mm", ar) } ?: tr("TBC", "لم يحدد"),
                    12,
                    White,
                    FontWeight.Bold
                )
            }

            // Middle Scoreboard (Home vs Away with real crests)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = if (tv) 14.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.homeLogo, game.homeMark, score.home.name, if (tv) 46.dp else 44.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.home(ar), 13, White, FontWeight.Bold, center = true, lines = 2)
                    }
                    Column(
                        Modifier.padding(horizontal = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Label(
                            game.score(ar),
                            if (game.live) 20 else 15,
                            if (game.live) White else Lime,
                            FontWeight.Black,
                            center = true
                        )
                        if (!game.live) {
                            val rel = score.kickoffUtc?.let { formatCountdown(it, now, ar) }
                            Label(rel ?: tr("Upcoming", "قادمة"), 11, Muted, center = true)
                        }
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.awayLogo, game.awayMark, score.away.name, if (tv) 46.dp else 44.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.away(ar), 13, White, FontWeight.Bold, center = true, lines = 2)
                    }
                }
            }

            // Bottom Channel & Commentator Bar
            if (!game.broadcastChannel.isNullOrBlank() || !game.commentary.isNullOrBlank() || game.broadcasts.isEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Navy.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(Icons.Default.Tv, null, tint = Muted, modifier = Modifier.size(13.dp))
                        Label(
                            game.broadcastChannel ?: tr("Channel TBC", "تحدد لاحقاً"),
                            11,
                            Muted
                        )
                    }
                    if (!game.commentary.isNullOrBlank()) {
                        Row(
                            Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)
                        ) {
                            Icon(Icons.Default.Mic, null, tint = Muted, modifier = Modifier.size(13.dp))
                            Label(game.commentary!!, 11, Muted)
                        }
                    }
                }
            }
        }
    }
}
