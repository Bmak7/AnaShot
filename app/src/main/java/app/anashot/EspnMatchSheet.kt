package app.anashot

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import java.util.Locale

private val CardYellow = Color(0xFFF5C542)
private val PitchEmerald = Color(0xFF0C241E)
private val PitchEmeraldDeep = Color(0xFF081715)
private val RatingElite = Color(0xFF38BDF8)
private val RatingGood = Color(0xFF34D399)

private enum class MatchCenterTab { OVERVIEW, LINEUPS, STATS, STANDINGS }

internal fun ratingBadgeColor(rating: Double): Color = when {
    rating >= 8.0 -> RatingElite
    rating >= 7.0 -> RatingGood
    rating >= 6.5 -> Gold
    else -> Coral
}

internal fun parseHexColorOrNull(raw: String?): Color? {
    val clean = raw?.trim()?.removePrefix("#") ?: return null
    if (clean.length != 6) return null
    val rgb = clean.toLongOrNull(16) ?: return null
    return Color(0xFF000000L or rgb)
}

/**
 * Adaptive Sofascore Match Center for Phone, Foldable, Tablet, Android TV (10-foot D-pad),
 * and Live In-Player Overlay (`inPlayerOverlay = true`).
 */
@Composable
internal fun MatchCenterSheet(
    game: Fixture,
    sofascoreEvent: SofascoreEvent? = null,
    espnFallback: EspnScoreboardEvent? = null,
    inPlayerOverlay: Boolean = false,
    onWatch: (() -> Unit)? = null,
    onFindReplay: (() -> Unit)? = null,
    onExplore: ((ExploreDestination) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current

    val targetKey = remember(game.key, sofascoreEvent?.eventId, espnFallback?.eventId) {
        "${game.key}:${sofascoreEvent?.eventId ?: 0L}:${espnFallback?.eventId.orEmpty()}"
    }

    var detail by remember(targetKey) { mutableStateOf<SofascoreMatchDetail?>(null) }
    var loading by remember(targetKey) { mutableStateOf(true) }
    var reloadNonce by remember(targetKey) { mutableIntStateOf(0) }
    var selectedTab by remember(targetKey) { mutableStateOf<MatchCenterTab?>(null) }
    var selectedStatPeriod by remember(targetKey) { mutableStateOf("ALL") }
    var pitchShowAway by remember(targetKey) { mutableStateOf(false) }

    LaunchedEffect(targetKey, reloadNonce) {
        if (detail == null) loading = true
        val fetched = SofascoreClient.getMatchDetail(
            fixture = game,
            matchedEvent = sofascoreEvent,
            espnFallback = espnFallback,
            force = reloadNonce > 0
        )
        if (fetched != null) detail = fetched
        loading = false
    }

    // Quiet live auto-refresh every 45s while viewing a live game's Match Center
    val isLiveNow = detail?.event?.live ?: sofascoreEvent?.live ?: game.live
    LaunchedEffect(targetKey, isLiveNow) {
        if (!isLiveNow) return@LaunchedEffect
        while (true) {
            delay(45_000L)
            val refreshed = SofascoreClient.getMatchDetail(
                fixture = game,
                matchedEvent = detail?.event ?: sofascoreEvent,
                espnFallback = espnFallback,
                force = true
            )
            if (refreshed != null) detail = refreshed
        }
    }

    val ev = detail?.event ?: sofascoreEvent
    val hasOverview = (detail?.incidents?.isNotEmpty() == true) ||
        (detail?.bestPlayers != null) ||
        (ev?.venueDisplay(ar) != null) ||
        (ev?.homeManager != null || ev?.awayManager != null) ||
        (detail?.broadcastChannels?.isNotEmpty() == true)
    val hasLineups = detail?.lineups != null
    val hasStats = detail?.statPeriods?.isNotEmpty() == true
    val hasStandings = detail?.standings?.isNotEmpty() == true

    val availableTabs = remember(hasOverview, hasLineups, hasStats, hasStandings, loading) {
        if (loading && detail == null) {
            emptyList()
        } else {
            buildList {
                if (hasOverview || (!hasLineups && !hasStats && !hasStandings)) add(MatchCenterTab.OVERVIEW)
                if (hasLineups) add(MatchCenterTab.LINEUPS)
                if (hasStats) add(MatchCenterTab.STATS)
                if (hasStandings) add(MatchCenterTab.STANDINGS)
            }
        }
    }

    val activeTab = remember(selectedTab, availableTabs, detail) {
        when {
            selectedTab != null && selectedTab in availableTabs -> selectedTab!!
            // Pre-match smart default: lead with Lineups if no incidents have happened yet
            detail != null && detail!!.incidents.isEmpty() && detail!!.bestPlayers == null &&
                MatchCenterTab.LINEUPS in availableTabs -> MatchCenterTab.LINEUPS
            else -> availableTabs.firstOrNull() ?: MatchCenterTab.OVERVIEW
        }
    }

    val wideLayout = !inPlayerOverlay && (tv || metrics.isExpanded)

    MatchCenterContainer(
        inPlayerOverlay = inPlayerOverlay,
        wideTvOrTablet = wideLayout,
        onDismiss = onDismiss
    ) { primaryFocus ->
        // Top Title + Refresh + Close Row
        Row(
            Modifier.fillMaxWidth().padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.QueryStats, null, tint = Lime, modifier = Modifier.size(20.dp))
                Label(
                    tr("Match Center", "مركز المباراة"),
                    if (tv) 20 else 18,
                    White,
                    FontWeight.Black
                )
                if (detail?.fromEspnFallback == false && detail != null) {
                    SourceBadgePill("Sofascore", highlighted = true)
                }
            }
            IconOrb(
                icon = Icons.Default.Refresh,
                description = tr("Refresh", "تحديث"),
                size = 36.dp,
                onClick = { reloadNonce++ }
            )
            IconOrb(
                icon = Icons.Default.Close,
                description = tr("Close", "إغلاق"),
                size = 36.dp,
                modifier = if (onWatch == null && availableTabs.isEmpty()) Modifier.focusRequester(primaryFocus) else Modifier,
                onClick = onDismiss
            )
        }

        // Stadium Scoreboard Hero Header
        val hasPrimaryAction = (onWatch != null && (game.broadcasts.isNotEmpty() || game.webBroadcasts.isNotEmpty())) ||
            (onFindReplay != null && (ev?.finished == true || game.match.status == app.anashot.api.Status.FINISHED))
        MatchCenterHeroHeader(
            game = game,
            ev = ev,
            detail = detail,
            ar = ar,
            tv = tv,
            compact = inPlayerOverlay || metrics.isCompact,
            watchFocus = primaryFocus,
            onWatch = onWatch,
            onFindReplay = onFindReplay,
            onExplore = onExplore
        )

        // Pill Tab Bar (D-Pad & Touch friendly)
        if (availableTabs.size > 1) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                availableTabs.forEachIndexed { index, tab ->
                    val isSelected = tab == activeTab
                    val title = when (tab) {
                        MatchCenterTab.OVERVIEW -> tr("Summary", "الأحداث")
                        MatchCenterTab.LINEUPS -> tr("Lineups", "التشكيلة")
                        MatchCenterTab.STATS -> tr("Stats", "الإحصائيات")
                        MatchCenterTab.STANDINGS -> tr("Table", "الترتيب")
                    }
                    val tabModifier = if (!hasPrimaryAction && index == 0) {
                        Modifier.focusRequester(primaryFocus)
                    } else {
                        Modifier
                    }
                    FilterChipPill(
                        label = title,
                        selected = isSelected,
                        compact = true,
                        modifier = tabModifier
                    ) {
                        selectedTab = tab
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.08f)))

        // Scrollable Tab Body
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(top = 12.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when {
                loading && detail == null -> {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = Lime, strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
                    }
                }
                detail == null || !detail!!.hasAnyContent -> {
                    EmptyMatchCenterCard(game, ev)
                }
                else -> {
                    val data = detail!!
                    when (activeTab) {
                        MatchCenterTab.OVERVIEW -> OverviewTabContent(
                            game = game,
                            ev = ev,
                            detail = data,
                            ar = ar,
                            wide = wideLayout,
                            onExplore = onExplore
                        )
                        MatchCenterTab.LINEUPS -> data.lineups?.let { lu ->
                            LineupsTabContent(
                                game = game,
                                ev = ev,
                                lineups = lu,
                                ar = ar,
                                wide = wideLayout,
                                pitchShowAway = pitchShowAway,
                                onTogglePitchTeam = { pitchShowAway = it },
                                onExplore = onExplore
                            )
                        }
                        MatchCenterTab.STATS -> StatsTabContent(
                            game = game,
                            periods = data.statPeriods,
                            selectedPeriod = selectedStatPeriod,
                            onSelectPeriod = { selectedStatPeriod = it },
                            ar = ar
                        )
                        MatchCenterTab.STANDINGS -> StandingsTabContent(
                            game = game,
                            ev = ev,
                            tables = data.standings,
                            ar = ar,
                            wide = wideLayout,
                            onExplore = onExplore
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchCenterContainer(
    inPlayerOverlay: Boolean,
    wideTvOrTablet: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(FocusRequester) -> Unit
) {
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val primaryFocus = remember { FocusRequester() }
    val maxPhoneHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp
    val maxTvHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp

    val body: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxSize()
                .background(Navy.copy(alpha = if (inPlayerOverlay) 0.42f else 0.72f)),
            contentAlignment = when {
                inPlayerOverlay -> Alignment.CenterEnd
                wideTvOrTablet && tv -> Alignment.Center
                metrics.useSideSheet -> Alignment.CenterEnd
                else -> Alignment.BottomCenter
            }
        ) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            )

            val shape = when {
                inPlayerOverlay -> RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp)
                wideTvOrTablet && tv -> RoundedCornerShape(26.dp)
                metrics.useSideSheet -> RoundedCornerShape(24.dp)
                else -> RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            }

            val panelModifier = when {
                inPlayerOverlay -> Modifier
                    .fillMaxHeight()
                    .width(if (tv) 480.dp else 420.dp)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                wideTvOrTablet && tv -> Modifier
                    .padding(horizontal = 36.dp, vertical = 22.dp)
                    .widthIn(max = 920.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxTvHeight)
                metrics.useSideSheet -> Modifier
                    .padding(12.dp)
                    .fillMaxHeight()
                    .width(if (metrics.isExpanded) 600.dp else 440.dp)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                else -> Modifier
                    .padding(top = 24.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = maxPhoneHeight)
            }

            Column(
                panelModifier
                    .clip(shape)
                    .background(if (inPlayerOverlay) Color(0xF20D1522) else Panel, shape)
                    .border(1.dp, White.copy(alpha = 0.14f), shape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(horizontal = if (tv && wideTvOrTablet) 24.dp else 18.dp)
                    .padding(top = 14.dp, bottom = 14.dp)
                    .then(
                        if (!inPlayerOverlay && !tv && !metrics.useSideSheet) {
                            Modifier.windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.ime).only(WindowInsetsSides.Bottom)
                            )
                        } else Modifier
                    )
            ) {
                if (!inPlayerOverlay && !wideTvOrTablet && !metrics.useSideSheet) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 10.dp)
                            .width(38.dp)
                            .height(4.dp)
                            .background(White.copy(alpha = 0.24f), Pill)
                    )
                }
                content(primaryFocus)
            }
        }
    }

    if (tv && !inPlayerOverlay) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            body()
            LaunchedEffect(Unit) { runCatching { primaryFocus.requestFocus() } }
        }
    } else {
        BackHandler(onBack = onDismiss)
        body()
        if (tv) {
            LaunchedEffect(Unit) { runCatching { primaryFocus.requestFocus() } }
        }
    }
}

@Composable
private fun MatchCenterHeroHeader(
    game: Fixture,
    ev: SofascoreEvent?,
    detail: SofascoreMatchDetail?,
    ar: Boolean,
    tv: Boolean,
    compact: Boolean,
    watchFocus: FocusRequester,
    onWatch: (() -> Unit)?,
    onFindReplay: (() -> Unit)? = null,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    val isLive = ev?.live ?: game.live
    val isHalftime = ev?.isHalftime == true
    val homeGoals = ev?.homeScore ?: game.match.home.goals
    val awayGoals = ev?.awayScore ?: game.match.away.goals
    val homeLogo = game.homeLogo ?: ev?.homeBadgeUrl
    val awayLogo = game.awayLogo ?: ev?.awayBadgeUrl
    val leagueLogo = game.leagueLogo ?: ev?.leagueLogoUrl
    val leagueTitle = ev?.tournamentDisplay(ar)?.takeIf { it.isNotBlank() } ?: game.league(ar)
    val roundTitle = ev?.roundDisplay(ar)
    val headerSub = listOfNotNull(leagueTitle.takeIf { it.isNotBlank() }, roundTitle).joinToString("  ·  ")

    val statusBadge = when {
        ev != null && (ev.live || ev.finished || ev.status == app.anashot.api.Status.POSTPONED) -> ev.clockBadgeText(ar)
        game.live -> game.match.minute?.let { "${it}′" } ?: tr("LIVE", "مباشر")
        game.match.kickoffUtc != null -> timeString(game.match.kickoffUtc!!, "HH:mm", ar)
        else -> ""
    }

    val badgeAccent = when {
        isHalftime -> Gold
        isLive -> Coral
        else -> Lime
    }

    // Extract match xG summary if present in ALL period stats
    val xgSummary = remember(detail?.statPeriods) {
        val item = detail?.statPeriods?.firstOrNull { it.period == "ALL" }
            ?.groups?.asSequence()?.flatMap { it.items.asSequence() }
            ?.firstOrNull { it.key == "expectedGoals" }
        item?.let { "${it.homeDisplay}  xG  ${it.awayDisplay}" }
    }

    val channelsLabel = remember(game.broadcastChannel, detail?.broadcastChannels) {
        val list = buildList {
            game.broadcastChannel?.takeIf { it.isNotBlank() }?.let(::add)
            detail?.broadcastChannels.orEmpty().forEach { ch ->
                if (none { matchChannelKey(it) == matchChannelKey(ch) }) add(ch)
            }
        }
        list.take(2).joinToString(" · ")
    }

    val headerShape = RoundedCornerShape(18.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(headerShape)
            .border(1.dp, if (isLive) badgeAccent.copy(alpha = 0.36f) else White.copy(alpha = 0.11f), headerShape)
    ) {
        MatchBackdrop(isLive = isLive)
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 11.dp else 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (headerSub.isNotBlank()) {
                val tournId = ev?.uniqueTournamentId?.takeIf { it > 0L }
                Row(
                    modifier = if (onExplore != null && tournId != null) {
                        Modifier
                            .action(Pill, White.copy(alpha = 0.06f)) {
                                onExplore(ExploreDestination.Tournament(tournId, ev.seasonId))
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    } else Modifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!leagueLogo.isNullOrBlank()) {
                        TeamCrest(leagueLogo, 0, leagueTitle, 18.dp)
                    }
                    Label(headerSub, 11, if (onExplore != null && tournId != null) Lime else Muted, FontWeight.Bold, center = true)
                }
            }

            val crestSize = when {
                tv && !compact -> 56.dp
                compact -> 42.dp
                else -> 48.dp
            }
            val scoreFontSize = when {
                tv && !compact -> 34
                compact -> 25
                else -> 28
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val homeId = ev?.homeId?.takeIf { it > 0L }
                    val awayId = ev?.awayId?.takeIf { it > 0L }
                    Column(
                        Modifier
                            .weight(1f)
                            .then(
                                if (onExplore != null && homeId != null) {
                                    Modifier.action(RoundedCornerShape(14.dp)) {
                                        onExplore(ExploreDestination.Club(homeId))
                                    }.padding(vertical = 4.dp)
                                } else Modifier
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        TeamCrest(homeLogo, game.homeMark, game.match.home.name, crestSize)
                        Spacer(Modifier.height(5.dp))
                        Label(
                            ev?.homeDisplay(ar) ?: game.home(ar),
                            if (tv && !compact) 14 else 12,
                            White,
                            FontWeight.Bold,
                            center = true,
                            lines = 2
                        )
                    }
                    Column(Modifier.weight(0.92f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (statusBadge.isNotBlank()) {
                            Surface(
                                shape = Pill,
                                color = badgeAccent.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, badgeAccent.copy(alpha = 0.44f))
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    if (isLive && !isHalftime) PulsingDot(Coral, 6.dp)
                                    Label(statusBadge, 10, badgeAccent, FontWeight.Black, center = true)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                        val scoreLabel = if (homeGoals != null && awayGoals != null) {
                            "$homeGoals  –  $awayGoals"
                        } else {
                            if (ar) "ضد" else "VS"
                        }
                        Label(scoreLabel, scoreFontSize, White, FontWeight.Black, center = true)

                        val subScore = when {
                            ev?.homePenScore != null && ev.awayPenScore != null ->
                                tr("Pen ${ev.homePenScore}–${ev.awayPenScore}", "ترجيح ${ev.homePenScore}–${ev.awayPenScore}")
                            ev?.homeHtScore != null && ev.awayHtScore != null && !isHalftime && (ev.finished || (ev.statusCode == 7)) ->
                                tr("HT ${ev.homeHtScore}–${ev.awayHtScore}", "ش١ ${ev.homeHtScore}–${ev.awayHtScore}")
                            else -> null
                        }
                        if (subScore != null) {
                            Label(subScore, 10, Muted, FontWeight.SemiBold, center = true)
                        }
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .then(
                                if (onExplore != null && awayId != null) {
                                    Modifier.action(RoundedCornerShape(14.dp)) {
                                        onExplore(ExploreDestination.Club(awayId))
                                    }.padding(vertical = 4.dp)
                                } else Modifier
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        TeamCrest(awayLogo, game.awayMark, game.match.away.name, crestSize)
                        Spacer(Modifier.height(5.dp))
                        Label(
                            ev?.awayDisplay(ar) ?: game.away(ar),
                            if (tv && !compact) 14 else 12,
                            White,
                            FontWeight.Bold,
                            center = true,
                            lines = 2
                        )
                    }
                }
            }

            if (xgSummary != null || channelsLabel.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (xgSummary != null) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            SourceBadgePill(xgSummary, highlighted = true, accent = Sky)
                        }
                    }
                    if (channelsLabel.isNotBlank()) {
                        SourceBadgePill("📺 $channelsLabel")
                    }
                }
            }
        }
    }

    val hasWatchBtn = onWatch != null && (game.broadcasts.isNotEmpty() || game.webBroadcasts.isNotEmpty())
    val isFinished = ev?.finished == true || game.match.status == app.anashot.api.Status.FINISHED
    if (hasWatchBtn) {
        Spacer(Modifier.height(8.dp))
        Action(
            text = if (isLive) tr("Watch live broadcast", "شاهد البث المباشر") else tr("Open broadcast sources", "فتح مصادر البث"),
            modifier = Modifier.fillMaxWidth().focusRequester(watchFocus),
            primary = true,
            compact = compact,
            icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) },
            onClick = onWatch!!
        )
    }
    if (onFindReplay != null && isFinished) {
        Spacer(Modifier.height(8.dp))
        Action(
            text = tr("Find Full Match Replay", "البحث عن إعادة المباراة كاملة"),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!hasWatchBtn) Modifier.focusRequester(watchFocus) else Modifier),
            primary = !hasWatchBtn,
            compact = compact,
            icon = { Icon(Icons.Default.VideoLibrary, null, Modifier.size(18.dp), tint = it) },
            onClick = onFindReplay
        )
    }
}

@Composable
private fun EmptyMatchCenterCard(game: Fixture, ev: SofascoreEvent?) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Navy,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.SportsSoccer, null, tint = Muted, modifier = Modifier.size(26.dp))
            Label(
                if (game.live || ev?.live == true) {
                    tr("Live events & stats will appear momentarily.", "ستظهر أحداث وإحصائيات المباراة تباعاً.")
                } else {
                    tr("Lineups & live statistics appear closer to kickoff.", "تظهر التشكيلة والإحصائيات مع اقتراب انطلاق المباراة.")
                },
                13,
                Muted,
                center = true,
                lines = 2
            )
        }
    }
}

// ============================================================================
// 1. OVERVIEW / TIMELINE TAB
// ============================================================================

@Composable
private fun OverviewTabContent(
    game: Fixture,
    ev: SofascoreEvent?,
    detail: SofascoreMatchDetail,
    ar: Boolean,
    wide: Boolean,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    // Best Players / Player of the Match Spotlight
    detail.bestPlayers?.let { bp ->
        BestPlayersCard(bp, game, ev, ar, wide, onExplore)
    }

    // Chronological Match Timeline (Kickoff -> FT)
    val timeline = remember(detail.incidents) {
        // Sofascore often returns incidents newest-first; sort chronologically from 1' -> FT
        detail.incidents.reversed()
    }
    if (timeline.isNotEmpty()) {
        SectionTitle(tr("Match Timeline", "أحداث المباراة"))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                timeline.forEachIndexed { idx, inc ->
                    if (idx > 0 && inc.kind != SofascoreIncidentKind.PERIOD &&
                        timeline[idx - 1].kind != SofascoreIncidentKind.PERIOD
                    ) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.05f)))
                    }
                    IncidentRow(inc, game, ev, ar)
                }
            }
        }
    } else {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.06f)),
            modifier = Modifier.focusable()
        ) {
            Label(
                if (ev?.live == true || game.live) tr("No key incidents yet", "لا توجد أحداث بارزة حتى الآن")
                else tr("Match has not kicked off yet", "لم تنطلق المباراة بعد"),
                13,
                Muted,
                center = true,
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            )
        }
    }

    // Match Info Card (Stadium, Managers, Broadcast TV)
    val venue = ev?.venueDisplay(ar)
    val homeMgr = ev?.managerDisplay(isHome = true, ar = ar)
    val awayMgr = ev?.managerDisplay(isHome = false, ar = ar)
    val tvChannels = detail.broadcastChannels
    if (venue != null || homeMgr != null || awayMgr != null || tvChannels.isNotEmpty()) {
        SectionTitle(tr("Match Info", "معلومات المباراة"))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
            modifier = Modifier.focusable()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (venue != null) {
                    InfoKeyValueRow(tr("Stadium", "الملعب"), venue)
                }
                if (homeMgr != null || awayMgr != null) {
                    val homeTeamName = ev.homeDisplay(ar, short = true)
                    val awayTeamName = ev.awayDisplay(ar, short = true)
                    val mgrText = listOfNotNull(
                        homeMgr?.let { "$homeTeamName: $it" },
                        awayMgr?.let { "$awayTeamName: $it" }
                    ).joinToString("  ·  ")
                    InfoKeyValueRow(tr("Managers", "المدربون"), mgrText)
                }
                if (tvChannels.isNotEmpty()) {
                    InfoKeyValueRow(tr("TV Broadcast", "القنوات الناقلة"), tvChannels.take(5).joinToString(" · "))
                }
            }
        }
    }
}

@Composable
private fun BestPlayersCard(
    bp: SofascoreBestPlayers,
    game: Fixture,
    ev: SofascoreEvent?,
    ar: Boolean,
    wide: Boolean,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    val potm = bp.playerOfTheMatch
    val topPeers = remember(bp) {
        (bp.bestHome.take(2).map { it to true } + bp.bestAway.take(2).map { it to false })
            .filter { (p, _) -> p.player.id != potm?.player?.id }
            .sortedByDescending { it.first.rating.toDoubleOrNull() ?: 0.0 }
            .take(if (wide) 4 else 2)
    }

    SectionTitle(tr("Top Rated Players", "أعلى اللاعبين تقييماً"))
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Navy,
        border = BorderStroke(1.dp, Gold.copy(alpha = 0.28f)),
        modifier = Modifier.focusable()
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (potm != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (onExplore != null && potm.player.id > 0L) {
                                Modifier.action(RoundedCornerShape(12.dp)) {
                                    onExplore(ExploreDestination.Player(potm.player.id))
                                }.padding(4.dp)
                            } else Modifier
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PlayerAvatar(potm.player, 42.dp, accent = Gold)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Default.Star, null, tint = Gold, modifier = Modifier.size(14.dp))
                            Label(tr("Player of the Match", "رجل المباراة"), 11, Gold, FontWeight.Bold)
                        }
                        Label(potm.player.displayName(ar), 14, White, FontWeight.Black)
                    }
                    RatingPill(potm.rating.toDoubleOrNull(), large = true)
                }
            }

            if (topPeers.isNotEmpty()) {
                if (potm != null) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.06f)))
                }
                val homeLabel = ev?.homeDisplay(ar, short = true) ?: game.home(ar)
                val awayLabel = ev?.awayDisplay(ar, short = true) ?: game.away(ar)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    topPeers.forEach { (entry, isHome) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .then(
                                    if (onExplore != null && entry.player.id > 0L) {
                                        Modifier.action(RoundedCornerShape(10.dp)) {
                                            onExplore(ExploreDestination.Player(entry.player.id))
                                        }.padding(3.dp)
                                    } else Modifier
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            PlayerAvatar(entry.player, 32.dp, accent = if (isHome) Lime else Sky)
                            Column(Modifier.weight(1f)) {
                                Label(entry.player.displayName(ar), 12, White, FontWeight.Bold)
                                Label(if (isHome) homeLabel else awayLabel, 10, Muted)
                            }
                            RatingPill(entry.rating.toDoubleOrNull())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IncidentRow(
    inc: SofascoreIncident,
    game: Fixture,
    ev: SofascoreEvent?,
    ar: Boolean
) {
    if (inc.kind == SofascoreIncidentKind.PERIOD) {
        val label = when (inc.periodText?.uppercase(Locale.ROOT)) {
            "HT" -> if (ar) "نهاية الشوط الأول" else "Halftime"
            "FT" -> if (ar) "نهاية المباراة" else "Full Time"
            else -> inc.periodText.orEmpty()
        }
        val scoreStr = if (inc.homeScore != null && inc.awayScore != null) {
            "  ·  \u200E${inc.homeScore} – ${inc.awayScore}\u200E"
        } else ""
        Surface(
            shape = Pill,
            color = White.copy(alpha = 0.06f),
            border = BorderStroke(1.dp, White.copy(alpha = 0.10f)),
            modifier = Modifier.fillMaxWidth().focusable()
        ) {
            Label(
                label + scoreStr,
                11,
                Lime,
                FontWeight.Bold,
                center = true,
                modifier = Modifier.padding(vertical = 5.dp, horizontal = 10.dp)
            )
        }
        return
    }

    if (inc.kind == SofascoreIncidentKind.INJURY_TIME) {
        val mins = inc.injuryLength ?: return
        Row(
            Modifier.fillMaxWidth().focusable().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Label(
                tr("+${mins} min added time", "+${mins} دقائق وقت بدل ضائع"),
                11,
                Dim,
                FontWeight.SemiBold
            )
        }
        return
    }

    val teamLabel = if (inc.isHome) {
        ev?.homeDisplay(ar, short = true) ?: game.home(ar)
    } else {
        ev?.awayDisplay(ar, short = true) ?: game.away(ar)
    }
    val teamAccent = if (inc.isHome) Lime else Sky

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .focusable()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Minute Pill
        Surface(
            shape = Pill,
            color = White.copy(alpha = 0.07f),
            modifier = Modifier.widthIn(min = 44.dp)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Label(
                    inc.minuteLabel(),
                    11,
                    White,
                    FontWeight.Black,
                    center = true,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                )
            }
        }

        // Incident Graphic
        IncidentIcon(inc.kind)

        // Player / Substitution / Assist / Reason Details
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            when (inc.kind) {
                SofascoreIncidentKind.SUBSTITUTION -> {
                    val inName = inc.playerIn?.displayName(ar).orEmpty()
                    val outName = inc.playerOut?.displayName(ar).orEmpty()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Label("▲", 10, RatingGood, FontWeight.Black)
                        Label(inName, 13, White, FontWeight.Bold)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Label("▼", 10, Coral, FontWeight.Black)
                        Label(
                            outName + (if (inc.isInjurySub) tr(" (Injury)", " (إصابة)") else ""),
                            11,
                            Muted
                        )
                    }
                }
                SofascoreIncidentKind.VAR_DECISION -> {
                    val decision = inc.localizedReason(ar) ?: tr("VAR Review", "مراجعة VAR")
                    Label("VAR · $decision", 12, Sky, FontWeight.Bold)
                    inc.player?.let { p ->
                        Label(p.displayName(ar), 11, Muted)
                    }
                }
                else -> {
                    val pName = inc.player?.displayName(ar).orEmpty()
                    val suffix = when (inc.kind) {
                        SofascoreIncidentKind.OWN_GOAL -> tr(" (OG)", " (هدف عكسي)")
                        SofascoreIncidentKind.PENALTY_GOAL -> tr(" (Pen)", " (ركلة جزاء)")
                        SofascoreIncidentKind.PENALTY_MISSED -> tr(" (Missed Pen)", " (جزاء ضائعة)")
                        else -> ""
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Label(pName + suffix, 13, White, FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
                        if (inc.homeScore != null && inc.awayScore != null &&
                            inc.kind in listOf(
                                SofascoreIncidentKind.GOAL,
                                SofascoreIncidentKind.PENALTY_GOAL,
                                SofascoreIncidentKind.OWN_GOAL
                            )
                        ) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                SourceBadgePill("${inc.homeScore} – ${inc.awayScore}", highlighted = true, accent = teamAccent)
                            }
                        }
                    }
                    val subMeta = buildList {
                        inc.assist?.let { add(tr("Assist: ", "صناعة: ") + it.displayName(ar, short = true)) }
                        inc.localizedReason(ar)?.let(::add)
                        inc.xg?.let { add(String.format(Locale.US, "%.2f xG", it)) }
                    }.joinToString("  ·  ")
                    if (subMeta.isNotBlank()) {
                        Label(subMeta, 11, if (inc.assist != null) Lime.copy(alpha = 0.88f) else Muted)
                    }
                }
            }
        }

        SourceBadgePill(text = teamLabel, highlighted = true, accent = teamAccent)
    }
}

@Composable
private fun IncidentIcon(kind: SofascoreIncidentKind) {
    when (kind) {
        SofascoreIncidentKind.GOAL,
        SofascoreIncidentKind.PENALTY_GOAL -> {
            Icon(Icons.Default.SportsSoccer, null, tint = Lime, modifier = Modifier.size(17.dp))
        }
        SofascoreIncidentKind.OWN_GOAL,
        SofascoreIncidentKind.PENALTY_MISSED -> {
            Icon(Icons.Default.SportsSoccer, null, tint = Coral, modifier = Modifier.size(17.dp))
        }
        SofascoreIncidentKind.YELLOW_CARD -> {
            Box(Modifier.size(width = 12.dp, height = 16.dp).clip(RoundedCornerShape(2.5.dp)).background(CardYellow))
        }
        SofascoreIncidentKind.RED_CARD -> {
            Box(Modifier.size(width = 12.dp, height = 16.dp).clip(RoundedCornerShape(2.5.dp)).background(Coral))
        }
        SofascoreIncidentKind.YELLOW_RED_CARD -> {
            Box(Modifier.size(width = 16.dp, height = 18.dp)) {
                Box(
                    Modifier
                        .size(width = 10.dp, height = 14.dp)
                        .align(Alignment.TopStart)
                        .clip(RoundedCornerShape(2.dp))
                        .background(CardYellow)
                )
                Box(
                    Modifier
                        .size(width = 10.dp, height = 14.dp)
                        .align(Alignment.BottomEnd)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Coral)
                )
            }
        }
        SofascoreIncidentKind.SUBSTITUTION -> {
            Icon(Icons.Default.SwapVert, null, tint = RatingGood, modifier = Modifier.size(18.dp))
        }
        SofascoreIncidentKind.VAR_DECISION -> {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = Sky.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, Sky.copy(alpha = 0.6f))
            ) {
                Label("VAR", 9, Sky, FontWeight.Black, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
            }
        }
        else -> Spacer(Modifier.size(16.dp))
    }
}

// ============================================================================
// 2. LINEUPS & 2D TACTICAL PITCH TAB
// ============================================================================

@Composable
private fun LineupsTabContent(
    game: Fixture,
    ev: SofascoreEvent?,
    lineups: SofascoreLineups,
    ar: Boolean,
    wide: Boolean,
    pitchShowAway: Boolean,
    onTogglePitchTeam: (Boolean) -> Unit,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    val homeTitle = ev?.homeDisplay(ar, short = true) ?: game.home(ar)
    val awayTitle = ev?.awayDisplay(ar, short = true) ?: game.away(ar)

    // Confirmed / Formations Banner
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        SourceBadgePill(
            text = if (lineups.confirmed) tr("Confirmed XI", "تشكيلة رسمية") else tr("Predicted XI", "تشكيلة متوقعة"),
            highlighted = true,
            accent = if (lineups.confirmed) Lime else Gold
        )
        val formations = listOfNotNull(
            lineups.home.formation?.let { "$homeTitle $it" },
            lineups.away.formation?.let { "$awayTitle $it" }
        ).joinToString("   ·   ")
        if (formations.isNotBlank()) {
            Label(formations, 12, Muted, FontWeight.Bold)
        }
    }

    // 2D Tactical Pitch Visualization
    if (lineups.home.starters.isNotEmpty() || lineups.away.starters.isNotEmpty()) {
        if (wide && lineups.home.starters.isNotEmpty() && lineups.away.starters.isNotEmpty()) {
            // TV & Expanded Tablet: Side-by-side dual tactical pitches!
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TacticalPitchCard(
                    teamTitle = homeTitle,
                    lineup = lineups.home,
                    fallbackAccent = Lime,
                    ar = ar,
                    onExplore = onExplore,
                    modifier = Modifier.weight(1f)
                )
                TacticalPitchCard(
                    teamTitle = awayTitle,
                    lineup = lineups.away,
                    fallbackAccent = Sky,
                    ar = ar,
                    onExplore = onExplore,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            // Phone / Side Drawer: Team switcher pills + crisp single-team tactical pitch
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChipPill(
                    label = homeTitle + (lineups.home.formation?.let { " ($it)" } ?: ""),
                    selected = !pitchShowAway,
                    compact = true,
                    modifier = Modifier.weight(1f)
                ) { onTogglePitchTeam(false) }
                FilterChipPill(
                    label = awayTitle + (lineups.away.formation?.let { " ($it)" } ?: ""),
                    selected = pitchShowAway,
                    compact = true,
                    modifier = Modifier.weight(1f)
                ) { onTogglePitchTeam(true) }
            }
            val chosenLineup = if (pitchShowAway) lineups.away else lineups.home
            TacticalPitchCard(
                teamTitle = if (pitchShowAway) awayTitle else homeTitle,
                lineup = chosenLineup,
                fallbackAccent = if (pitchShowAway) Sky else Lime,
                ar = ar,
                onExplore = onExplore,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // Starting XI Lists (2-column side-by-side on TV/Tablet, stacked/selected on Phone)
    SectionTitle(tr("Starting XI", "التشكيلة الأساسية"))
    if (wide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SquadListCard(homeTitle, lineups.home.starters, Lime, ar, Modifier.weight(1f), onExplore)
            SquadListCard(awayTitle, lineups.away.starters, Sky, ar, Modifier.weight(1f), onExplore)
        }
    } else {
        val activeSquad = if (pitchShowAway) lineups.away.starters else lineups.home.starters
        SquadListCard(
            teamName = if (pitchShowAway) awayTitle else homeTitle,
            players = activeSquad,
            accent = if (pitchShowAway) Sky else Lime,
            ar = ar,
            modifier = Modifier.fillMaxWidth(),
            onExplore = onExplore
        )
    }

    // Substitutes
    val hasSubs = lineups.home.substitutes.isNotEmpty() || lineups.away.substitutes.isNotEmpty()
    if (hasSubs) {
        SectionTitle(tr("Substitutes", "البدلاء"))
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SquadListCard(homeTitle, lineups.home.substitutes, Lime, ar, Modifier.weight(1f), onExplore)
                SquadListCard(awayTitle, lineups.away.substitutes, Sky, ar, Modifier.weight(1f), onExplore)
            }
        } else {
            val activeSubs = if (pitchShowAway) lineups.away.substitutes else lineups.home.substitutes
            if (activeSubs.isNotEmpty()) {
                SquadListCard(
                    teamName = if (pitchShowAway) awayTitle else homeTitle,
                    players = activeSubs,
                    accent = if (pitchShowAway) Sky else Lime,
                    ar = ar,
                    modifier = Modifier.fillMaxWidth(),
                    onExplore = onExplore
                )
            }
        }
    }

    // Missing / Injured Players
    val missingList = if (wide) {
        lineups.home.missingPlayers.map { it to homeTitle } + lineups.away.missingPlayers.map { it to awayTitle }
    } else {
        val src = if (pitchShowAway) lineups.away.missingPlayers else lineups.home.missingPlayers
        val lbl = if (pitchShowAway) awayTitle else homeTitle
        src.map { it to lbl }
    }
    if (missingList.isNotEmpty()) {
        SectionTitle(tr("Missing Players", "الغيابات"))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
            modifier = Modifier.focusable()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                missingList.forEach { (mp, tName) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (onExplore != null && mp.player.id > 0L) {
                                    Modifier.action(RoundedCornerShape(10.dp)) {
                                        onExplore(ExploreDestination.Player(mp.player.id))
                                    }.padding(2.dp)
                                } else Modifier
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        PlayerAvatar(mp.player, 32.dp, accent = Coral)
                        Column(Modifier.weight(1f)) {
                            Label(mp.player.displayName(ar), 12, White, FontWeight.SemiBold)
                            mp.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                Label(desc, 10, Coral.copy(alpha = 0.85f))
                            }
                        }
                        Label(tName, 11, Muted)
                    }
                }
            }
        }
    }
}

private fun buildFormationRows(starters: List<SofascoreLineupPlayer>, formation: String?): List<List<SofascoreLineupPlayer>> {
    if (starters.isEmpty()) return emptyList()
    val counts = formation?.split('-')
        ?.mapNotNull { it.trim().toIntOrNull()?.takeIf { n -> n in 1..6 } }
        .orEmpty()

    if (counts.sum() == starters.size - 1 && starters.size >= 2) {
        val rows = mutableListOf<List<SofascoreLineupPlayer>>()
        rows += listOf(starters.first()) // Goalkeeper
        var cursor = 1
        for (c in counts) {
            rows += starters.subList(cursor, (cursor + c).coerceAtMost(starters.size))
            cursor += c
        }
        return rows
    }

    // Fallback by position codes (G, D, M, F)
    val gk = starters.filter { it.position.equals("G", true) }.ifEmpty { listOf(starters.first()) }
    val rest = starters.filterNot { it in gk }
    val def = rest.filter { it.position.equals("D", true) }
    val mid = rest.filter { it.position.equals("M", true) }
    val fwd = rest.filter { it.position.equals("F", true) }
    val other = rest.filterNot { it in def || it in mid || it in fwd }
    return listOf(gk, def, mid, fwd + other).filter { it.isNotEmpty() }
}

@Composable
private fun TacticalPitchCard(
    teamTitle: String,
    lineup: SofascoreTeamLineup,
    fallbackAccent: Color,
    ar: Boolean,
    modifier: Modifier = Modifier,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    val rows = remember(lineup.starters, lineup.formation) {
        // Render Attack at top -> GK at bottom for natural broadcast pitch perspective
        buildFormationRows(lineup.starters, lineup.formation).reversed()
    }
    val kitColor = parseHexColorOrNull(lineup.primaryColorHex) ?: fallbackAccent
    val shape = RoundedCornerShape(18.dp)

    Box(
        modifier
            .clip(shape)
            .border(1.dp, White.copy(alpha = 0.12f), shape)
            .focusable()
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(Brush.verticalGradient(listOf(PitchEmerald, PitchEmeraldDeep)))
            val lineCol = White.copy(alpha = 0.10f)
            val stroke = Stroke(width = 1.2.dp.toPx())
            val pad = 10.dp.toPx()
            drawRoundRect(
                color = lineCol,
                topLeft = Offset(pad, pad),
                size = Size(size.width - 2 * pad, size.height - 2 * pad),
                cornerRadius = CornerRadius(8.dp.toPx()),
                style = stroke
            )
            // Halfway line + center circle at top, penalty box at GK bottom
            drawLine(lineCol, Offset(pad, pad + (size.height - 2 * pad) * 0.12f), Offset(size.width - pad, pad + (size.height - 2 * pad) * 0.12f), strokeWidth = 1.1.dp.toPx())
            drawCircle(lineCol, radius = 26.dp.toPx(), center = Offset(size.width / 2f, pad + (size.height - 2 * pad) * 0.12f), style = stroke)
            val boxW = (size.width - 2 * pad) * 0.52f
            val boxH = 44.dp.toPx()
            drawRect(
                color = lineCol,
                topLeft = Offset((size.width - boxW) / 2f, size.height - pad - boxH),
                size = Size(boxW, boxH),
                style = stroke
            )
        }

        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Label(teamTitle, 12, White, FontWeight.Bold)
                lineup.formation?.let { Label(it, 11, Lime, FontWeight.Black) }
            }

            rows.forEach { linePlayers ->
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        linePlayers.forEach { lp ->
                            Column(
                                Modifier
                                    .widthIn(min = 48.dp, max = 74.dp)
                                    .then(
                                        if (onExplore != null && lp.player.id > 0L) {
                                            Modifier.action(RoundedCornerShape(10.dp)) {
                                                onExplore(ExploreDestination.Player(lp.player.id))
                                            }.padding(2.dp)
                                        } else Modifier
                                    ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                val avatarSize = if (LocalTv.current) 42.dp else 38.dp
                                val ringAccent = if (lp.captain) Gold else kitColor
                                Box(Modifier.size(avatarSize + 6.dp), contentAlignment = Alignment.Center) {
                                    PlayerAvatar(
                                        player = lp.player,
                                        size = avatarSize,
                                        accent = ringAccent,
                                        fallbackLabel = lp.numberLabel,
                                        kitBackground = kitColor
                                    )
                                    // Crisp shirt number badge pill on bottom-start corner
                                    if (lp.numberLabel != "—") {
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomStart)
                                                .background(Navy.copy(alpha = 0.92f), Pill)
                                                .border(1.dp, ringAccent.copy(alpha = 0.78f), Pill)
                                                .padding(horizontal = 4.dp, vertical = 0.5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Label(lp.numberLabel, 8, White, FontWeight.Black, center = true)
                                        }
                                    }
                                    if (lp.captain) {
                                        Box(
                                            Modifier
                                                .align(Alignment.TopStart)
                                                .size(14.dp)
                                                .background(Gold, CircleShape)
                                                .border(1.dp, Navy, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Label("C", 8, Navy, FontWeight.Black, center = true)
                                        }
                                    }
                                    if (lp.goals > 0) {
                                        Box(
                                            Modifier
                                                .align(Alignment.TopEnd)
                                                .background(Lime, Pill)
                                                .border(1.dp, Navy, Pill)
                                                .padding(horizontal = 3.dp, vertical = 0.5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Label(
                                                if (lp.goals > 1) "⚽${lp.goals}" else "⚽",
                                                8,
                                                Navy,
                                                FontWeight.Black,
                                                center = true
                                            )
                                        }
                                    }
                                }
                                lp.rating?.let { r ->
                                    val rc = ratingBadgeColor(r)
                                    Surface(shape = Pill, color = rc.copy(alpha = 0.24f)) {
                                        Label(
                                            String.format(Locale.US, "%.1f", r),
                                            9,
                                            rc,
                                            FontWeight.Black,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Label(
                                    lp.player.displayName(ar, short = true),
                                    10,
                                    White,
                                    FontWeight.SemiBold,
                                    center = true,
                                    lines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SquadListCard(
    teamName: String,
    players: List<SofascoreLineupPlayer>,
    accent: Color,
    ar: Boolean,
    modifier: Modifier = Modifier,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Navy,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
        modifier = modifier
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(Modifier.size(8.dp).background(accent, CircleShape))
                Label(teamName, 12, accent, FontWeight.Bold)
            }
            players.forEachIndexed { idx, lp ->
                if (idx > 0) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.05f)))
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (onExplore != null && lp.player.id > 0L) {
                                Modifier.action(RoundedCornerShape(10.dp)) {
                                    onExplore(ExploreDestination.Player(lp.player.id))
                                }
                            } else Modifier.focusable()
                        )
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                        PlayerAvatar(
                            player = lp.player,
                            size = 36.dp,
                            accent = if (lp.captain) Gold else accent,
                            fallbackLabel = lp.numberLabel
                        )
                        if (lp.numberLabel != "—") {
                            Box(
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .background(Navy, Pill)
                                    .border(1.dp, accent.copy(alpha = 0.65f), Pill)
                                    .padding(horizontal = 4.dp, vertical = 0.5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Label(lp.numberLabel, 8, White, FontWeight.Black, center = true)
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        val cap = if (lp.captain) " (C)" else ""
                        Label(lp.player.displayName(ar) + cap, 12, White, FontWeight.SemiBold)
                        val meta = buildList {
                            lp.position?.takeIf { it.isNotBlank() }?.let(::add)
                            if (lp.goals > 0) add("⚽ ${lp.goals}")
                            if (lp.assists > 0) add("🅰 ${lp.assists}")
                        }.joinToString(" · ")
                        if (meta.isNotBlank()) Label(meta, 10, Dim)
                    }
                    RatingPill(lp.rating)
                }
            }
        }
    }
}

// ============================================================================
// 3. STATISTICS TAB
// ============================================================================

@Composable
private fun StatsTabContent(
    game: Fixture,
    periods: List<SofascoreStatPeriod>,
    selectedPeriod: String,
    onSelectPeriod: (String) -> Unit,
    ar: Boolean
) {
    val activePeriod = remember(periods, selectedPeriod) {
        periods.firstOrNull { it.period == selectedPeriod } ?: periods.firstOrNull()
    } ?: return

    if (periods.size > 1) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            periods.forEach { p ->
                FilterChipPill(
                    label = if (ar) p.labelAr else p.labelEn,
                    selected = p.period == activePeriod.period,
                    compact = true
                ) { onSelectPeriod(p.period) }
            }
        }
    }

    // Team Legend
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(8.dp).background(Lime, Pill))
                Label(game.home(ar), 11, Muted, FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Label(game.away(ar), 11, Muted, FontWeight.Bold)
                Box(Modifier.size(8.dp).background(Sky, Pill))
            }
        }
    }

    activePeriod.groups.forEach { grp ->
        SectionTitle(if (ar) grp.titleAr else grp.titleEn)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
            modifier = Modifier.focusable()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                grp.items.forEach { item ->
                    SofascoreStatBarRow(item, ar)
                }
            }
        }
    }
}

@Composable
private fun SofascoreStatBarRow(item: SofascoreStatItem, ar: Boolean) {
    val total = (item.homeValue + item.awayValue).takeIf { it > 0.0 } ?: 1.0
    val homeFrac = if (item.homeValue == 0.0 && item.awayValue == 0.0) {
        0.5f
    } else {
        (item.homeValue / total).toFloat().coerceIn(0.06f, 0.94f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(
                    item.homeDisplay,
                    12,
                    if (item.homeLeads) Lime else White,
                    FontWeight.Black
                )
                Label(
                    if (ar) item.labelAr else item.labelEn,
                    11,
                    Muted,
                    FontWeight.SemiBold,
                    center = true,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                Label(
                    item.awayDisplay,
                    12,
                    if (item.awayLeads) Sky else White,
                    FontWeight.Black
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(Pill)
                    .background(White.copy(alpha = 0.08f)),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .weight(homeFrac)
                        .background(if (item.homeLeads) Lime else Lime.copy(alpha = 0.42f), Pill)
                )
                Box(
                    Modifier
                        .fillMaxHeight()
                        .weight(1f - homeFrac)
                        .background(if (item.awayLeads) Sky else Sky.copy(alpha = 0.42f), Pill)
                )
            }
        }
    }
}

// ============================================================================
// 4. LEAGUE STANDINGS TAB
// ============================================================================

@Composable
private fun StandingsTabContent(
    game: Fixture,
    ev: SofascoreEvent?,
    tables: List<SofascoreStandingsTable>,
    ar: Boolean,
    wide: Boolean,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    val homeId = ev?.homeId ?: 0L
    val awayId = ev?.awayId ?: 0L
    val homeToken = normalizedToken(game.match.home.name)
    val awayToken = normalizedToken(game.match.away.name)

    tables.forEach { table ->
        val title = (if (ar) table.nameAr else table.name)?.takeIf { it.isNotBlank() }
            ?: tr("Standings", "جدول الترتيب")
        SectionTitle(title)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                // Table Header
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Label("#", 11, Dim, FontWeight.Bold, modifier = Modifier.width(26.dp))
                    Label(tr("Club", "الفريق"), 11, Dim, FontWeight.Bold, modifier = Modifier.weight(1f))
                    Label(tr("P", "ل"), 11, Dim, FontWeight.Bold, center = true, modifier = Modifier.width(28.dp))
                    if (wide) {
                        Label(tr("W", "ف"), 11, Dim, FontWeight.Bold, center = true, modifier = Modifier.width(28.dp))
                        Label(tr("D", "ت"), 11, Dim, FontWeight.Bold, center = true, modifier = Modifier.width(28.dp))
                        Label(tr("L", "خ"), 11, Dim, FontWeight.Bold, center = true, modifier = Modifier.width(28.dp))
                    }
                    Label(tr("GD", "ف.أ"), 11, Dim, FontWeight.Bold, center = true, modifier = Modifier.width(36.dp))
                    Label(tr("PTS", "نقاط"), 11, Lime, FontWeight.Black, center = true, modifier = Modifier.width(38.dp))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.08f)))

                table.rows.forEach { row ->
                    val isHome = (homeId > 0L && row.teamId == homeId) ||
                        (homeId == 0L && homeToken.length >= 3 && normalizedToken(row.teamName) == homeToken)
                    val isAway = (awayId > 0L && row.teamId == awayId) ||
                        (awayId == 0L && awayToken.length >= 3 && normalizedToken(row.teamName) == awayToken)
                    val rowBg = when {
                        isHome -> Lime.copy(alpha = 0.13f)
                        isAway -> Sky.copy(alpha = 0.13f)
                        else -> Color.Transparent
                    }
                    val nameColor = when {
                        isHome -> Lime
                        isAway -> Sky
                        else -> White
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (onExplore != null && row.teamId > 0L) {
                                    Modifier.action(RoundedCornerShape(8.dp), rowBg) {
                                        onExplore(ExploreDestination.Club(row.teamId))
                                    }
                                } else {
                                    Modifier.background(rowBg).focusable()
                                }
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Label("${row.position}", 12, if (isHome || isAway) nameColor else Muted, FontWeight.Bold, modifier = Modifier.width(26.dp))
                        Row(
                            Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TeamCrest(row.teamBadgeUrl, row.position + 1, row.teamName, 20.dp)
                            Label(
                                row.teamDisplay(ar),
                                12,
                                nameColor,
                                if (isHome || isAway) FontWeight.Black else FontWeight.SemiBold
                            )
                        }
                        Label("${row.played}", 12, Muted, center = true, modifier = Modifier.width(28.dp))
                        if (wide) {
                            Label("${row.wins}", 12, Muted, center = true, modifier = Modifier.width(28.dp))
                            Label("${row.draws}", 12, Muted, center = true, modifier = Modifier.width(28.dp))
                            Label("${row.losses}", 12, Muted, center = true, modifier = Modifier.width(28.dp))
                        }
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Label(row.goalDiff, 11, Muted, center = true, modifier = Modifier.width(36.dp))
                        }
                        Label("${row.points}", 13, if (isHome || isAway) nameColor else White, FontWeight.Black, center = true, modifier = Modifier.width(38.dp))
                    }
                }
            }
        }
    }
}

// ============================================================================
// SHARED UI BUILDING BLOCKS
// ============================================================================

@Composable
private fun SectionTitle(title: String) {
    Label(title, 12, Muted, FontWeight.Bold)
}

@Composable
private fun InfoKeyValueRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Label(label, 12, Muted, FontWeight.SemiBold, modifier = Modifier.widthIn(min = 84.dp))
        Label(value, 12, White, FontWeight.Bold, lines = 2, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RatingPill(rating: Double?, large: Boolean = false) {
    if (rating == null || rating <= 0.0) return
    val color = ratingBadgeColor(rating)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.18f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.48f))
    ) {
        Label(
            String.format(Locale.US, "%.1f", rating),
            if (large) 14 else 11,
            color,
            FontWeight.Black,
            modifier = Modifier.padding(
                horizontal = if (large) 10.dp else 7.dp,
                vertical = if (large) 4.dp else 2.dp
            )
        )
    }
}

@Composable
private fun PlayerAvatar(
    player: SofascorePlayerRef,
    size: Dp,
    accent: Color = Lime,
    fallbackLabel: String? = null,
    kitBackground: Color? = null
) {
    val url = player.photoUrl
    val fallbackText = fallbackLabel?.takeIf { it.isNotBlank() && it != "—" }
        ?: player.jerseyNumber?.takeIf { it.isNotBlank() }
        ?: player.name.trim().take(1).uppercase(Locale.ROOT)
    val context = LocalContext.current
    val baseFill = kitBackground?.copy(alpha = 0.85f) ?: Color(0xFF1A2538)

    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(baseFill)
            .border(1.5.dp, accent.copy(alpha = 0.72f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (url == null) {
            androidx.compose.material3.Text(
                fallbackText,
                color = if (kitBackground != null) White else accent,
                fontSize = (size.value * 0.34f).sp,
                fontWeight = FontWeight.Black
            )
        } else {
            val req = remember(url) {
                ImageRequest.Builder(context)
                    .data(url)
                    .memoryCacheKey(url)
                    .diskCacheKey(url)
                    .addHeader("User-Agent", "okhttp/4.12.0")
                    .addHeader("Accept", "image/webp,image/png,image/*;q=0.8")
                    .allowHardware(true)
                    .crossfade(true)
                    .build()
            }
            SubcomposeAsyncImage(
                model = req,
                contentDescription = player.name,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize()
            ) {
                when (painter.state) {
                    is AsyncImagePainter.State.Success -> SubcomposeAsyncImageContent()
                    else -> androidx.compose.material3.Text(
                        fallbackText,
                        color = if (kitBackground != null) White else accent,
                        fontSize = (size.value * 0.34f).sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}
