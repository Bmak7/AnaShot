package app.anashot

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class SearchScopeFilter { ALL, CLUBS, PLAYERS, LEAGUES, CHANNELS }
private enum class TournamentSubTab { STANDINGS, TOP_PLAYERS, MATCHES, CHAMPIONS }
private enum class TopPlayersCategory { RATING, GOALS, ASSISTS, CONTRIBUTIONS }
private enum class ClubSubTab { MATCHES, SQUAD, STANDINGS, TRANSFERS }
private enum class PlayerSubTab { ATTRIBUTES, STATS, MATCHES, TRANSFERS }

/**
 * Football Explore & Universal Discovery Hub powered by Sofascore + Live Channels + FootArchives.
 *
 * - Instant off-main-thread search across Clubs, Players, Championships, Live Channels, and Today's Matches
 * - Zero-typing browsing of Major Championships, Elite Clubs, and Star Players (ideal for Phone & Android TV D-pad)
 */
@Composable
internal fun ExploreScreen(
    externalSearchQuery: String,
    allStations: List<Station>,
    stationsByKey: Map<String, List<Station>>,
    scheduleFixtures: List<Fixture>,
    filterFocus: FocusRequester,
    bottomPadding: Dp,
    onOpenDestination: (ExploreDestination) -> Unit,
    onOpenMatchCenter: (Fixture, SofascoreEvent?) -> Unit,
    onPlayChannel: (Fixture, Broadcast?) -> Unit,
    onSearchReplays: (String) -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val sidePad = metrics.horizontalPadding

    var localQuery by rememberSaveable { mutableStateOf("") }
    // Sync external top-bar search query when user opens top search
    LaunchedEffect(externalSearchQuery) {
        if (externalSearchQuery.isNotBlank() && externalSearchQuery != localQuery) {
            localQuery = externalSearchQuery
        }
    }

    var scopeFilter by rememberSaveable { mutableStateOf(SearchScopeFilter.ALL) }
    var debouncedQuery by remember { mutableStateOf("") }
    var searchingRemote by remember { mutableStateOf(false) }
    var remoteResults by remember { mutableStateOf(SofascoreSearchResults("")) }

    LaunchedEffect(localQuery) {
        val trimmed = localQuery.trim()
        if (trimmed.length < 2) {
            debouncedQuery = ""
            remoteResults = SofascoreSearchResults("")
            searchingRemote = false
        } else {
            searchingRemote = true
            delay(240L)
            debouncedQuery = trimmed
            remoteResults = SofascoreClient.searchAll(trimmed)
            searchingRemote = false
        }
    }

    // Off-main-thread local channel & today-fixture search (zero UI lag even with 2,500+ DramaLive channels)
    val matchingChannels by produceState<List<AggregatedChannel>>(
        initialValue = emptyList(),
        debouncedQuery,
        allStations
    ) {
        if (debouncedQuery.length < 2 || allStations.isEmpty()) {
            value = emptyList()
        } else {
            value = withContext(Dispatchers.Default) {
                val qNorm = normalizedToken(debouncedQuery)
                if (qNorm.isEmpty()) emptyList()
                else {
                    val hits = allStations.filter { it.searchTokens.contains(qNorm) }.take(80)
                    aggregateChannels(
                        visibleStations = hits,
                        allStations = allStations,
                        allByKeyOverride = stationsByKey,
                        preserveNativeNonSportsGroups = true
                    ).take(16)
                }
            }
        }
    }

    val matchingTodayMatches by produceState<List<Fixture>>(
        initialValue = emptyList(),
        debouncedQuery,
        scheduleFixtures
    ) {
        if (debouncedQuery.length < 2 || scheduleFixtures.isEmpty()) {
            value = emptyList()
        } else {
            value = withContext(Dispatchers.Default) {
                val qNorm = normalizedToken(debouncedQuery)
                if (qNorm.isEmpty()) emptyList()
                else scheduleFixtures.filter { fx ->
                    normalizedToken(fx.home(true)).contains(qNorm) ||
                        normalizedToken(fx.home(false)).contains(qNorm) ||
                        normalizedToken(fx.away(true)).contains(qNorm) ||
                        normalizedToken(fx.away(false)).contains(qNorm) ||
                        normalizedToken(fx.league(ar)).contains(qNorm)
                }.take(8)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Dedicated Universal Search Input inside Explore Hub
        OutlinedTextField(
            value = localQuery,
            onValueChange = { localQuery = it },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = sidePad, vertical = 6.dp)
                .focusRequester(filterFocus),
            placeholder = {
                Label(
                    tr(
                        "Search clubs, players, championships, or channels…",
                        "ابحث عن نادٍ أو لاعب أو بطولة أو قناة…"
                    ),
                    13,
                    Muted
                )
            },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = Lime, modifier = Modifier.size(20.dp)) },
            trailingIcon = {
                if (searchingRemote) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Lime, strokeWidth = 2.dp)
                } else if (localQuery.isNotEmpty()) {
                    Box(
                        Modifier.size(32.dp).action(CircleShape) { localQuery = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Close, null, tint = Muted, modifier = Modifier.size(17.dp))
                    }
                }
            },
            shape = RoundedCornerShape(16.dp),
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

        if (debouncedQuery.length >= 2) {
            // Scoped Filter Ribbon for Search Results
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = sidePad, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    SearchScopeFilter.ALL to tr("All", "الكل"),
                    SearchScopeFilter.CLUBS to tr("Clubs (${remoteResults.teams.size})", "الأندية (${remoteResults.teams.size})"),
                    SearchScopeFilter.PLAYERS to tr("Players (${remoteResults.players.size})", "اللاعبون (${remoteResults.players.size})"),
                    SearchScopeFilter.LEAGUES to tr("Championships (${remoteResults.tournaments.size})", "البطولات (${remoteResults.tournaments.size})"),
                    SearchScopeFilter.CHANNELS to tr("Channels (${matchingChannels.size})", "القنوات (${matchingChannels.size})")
                ).forEach { (sc, title) ->
                    FilterChipPill(
                        label = title,
                        selected = scopeFilter == sc,
                        compact = true
                    ) { scopeFilter = sc }
                }
            }

            val showClubs = (scopeFilter == SearchScopeFilter.ALL || scopeFilter == SearchScopeFilter.CLUBS) && remoteResults.teams.isNotEmpty()
            val showPlayers = (scopeFilter == SearchScopeFilter.ALL || scopeFilter == SearchScopeFilter.PLAYERS) && remoteResults.players.isNotEmpty()
            val showLeagues = (scopeFilter == SearchScopeFilter.ALL || scopeFilter == SearchScopeFilter.LEAGUES) && remoteResults.tournaments.isNotEmpty()
            val showChannels = (scopeFilter == SearchScopeFilter.ALL || scopeFilter == SearchScopeFilter.CHANNELS) && matchingChannels.isNotEmpty()
            val showToday = scopeFilter == SearchScopeFilter.ALL && matchingTodayMatches.isNotEmpty()

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = sidePad,
                    end = sidePad,
                    top = 8.dp,
                    bottom = bottomPadding
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Quick Cross-Search into FootArchives Full-Match Replays
                item(key = "search_replays_cta", contentType = "cta") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = PanelAlt,
                        border = BorderStroke(1.dp, Lime.copy(alpha = 0.30f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .action(RoundedCornerShape(16.dp), PanelAlt) { onSearchReplays(debouncedQuery) }
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.VideoLibrary, null, tint = Lime, modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f)) {
                                Label(
                                    tr("Find full-match replays for \"$debouncedQuery\"", "البحث عن مباريات كاملة في الأرشيف لـ «$debouncedQuery»"),
                                    13,
                                    White,
                                    FontWeight.Bold
                                )
                                Label(
                                    tr("Search 6,200+ archived matches on FootArchives", "أرشيف المباريات الكاملة عبر FootArchives"),
                                    11,
                                    Lime
                                )
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = Lime)
                        }
                    }
                }

                if (showClubs) {
                    item(key = "hdr_clubs", contentType = "header") {
                        ExploreSectionHeader(tr("Clubs & National Teams", "الأندية والمنتخبات"), Icons.Default.Shield)
                    }
                    items(
                        items = if (scopeFilter == SearchScopeFilter.ALL) remoteResults.teams.take(6) else remoteResults.teams,
                        key = { "team_${it.id}" },
                        contentType = { "team_row" }
                    ) { team ->
                        SearchTeamRowCard(team = team, ar = ar) {
                            onOpenDestination(ExploreDestination.Club(team.id))
                        }
                    }
                }

                if (showPlayers) {
                    item(key = "hdr_players", contentType = "header") {
                        ExploreSectionHeader(tr("Players", "اللاعبون"), Icons.Default.Person)
                    }
                    items(
                        items = if (scopeFilter == SearchScopeFilter.ALL) remoteResults.players.take(8) else remoteResults.players,
                        key = { "player_${it.id}" },
                        contentType = { "player_row" }
                    ) { player ->
                        SearchPlayerRowCard(player = player, ar = ar) {
                            onOpenDestination(ExploreDestination.Player(player.id))
                        }
                    }
                }

                if (showLeagues) {
                    item(key = "hdr_leagues", contentType = "header") {
                        ExploreSectionHeader(tr("Championships & Leagues", "البطولات والدوريات"), Icons.Default.EmojiEvents)
                    }
                    items(
                        items = if (scopeFilter == SearchScopeFilter.ALL) remoteResults.tournaments.take(6) else remoteResults.tournaments,
                        key = { "tourn_${it.id}" },
                        contentType = { "tourn_row" }
                    ) { tourn ->
                        SearchTournamentRowCard(tourn = tourn, ar = ar) {
                            onOpenDestination(ExploreDestination.Tournament(tourn.id))
                        }
                    }
                }

                if (showToday) {
                    item(key = "hdr_today_matches", contentType = "header") {
                        ExploreSectionHeader(tr("Today's Matches", "مباريات اليوم"), Icons.Default.SportsSoccer)
                    }
                    items(matchingTodayMatches, key = { "today_${it.key}" }, contentType = { "match_row" }) { fx ->
                        CompactExploreMatchRow(
                            fixture = fx,
                            ar = ar,
                            onClick = { onOpenMatchCenter(fx, null) }
                        )
                    }
                }

                if (showChannels) {
                    item(key = "hdr_channels", contentType = "header") {
                        ExploreSectionHeader(tr("Live TV Channels", "القنوات المباشرة"), Icons.Default.LiveTv)
                    }
                    items(matchingChannels, key = { "ch_${it.key}" }, contentType = { "channel_row" }) { ch ->
                        Surface(
                            shape = RoundedCornerShape(15.dp),
                            color = Panel,
                            border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .action(RoundedCornerShape(15.dp), Panel) {
                                    onPlayChannel(ch.program(), ch.preferredBroadcast() ?: ch.program().broadcasts.firstOrNull())
                                }
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ChannelLogo(ch.logoUrl, ch.name, 46.dp)
                                Column(Modifier.weight(1f)) {
                                    Label(ch.name, 14, White, FontWeight.Bold)
                                    Label("${ch.group}  ·  ${ch.sourceNames.joinToString()}", 11, Muted)
                                }
                                QualityBadgePill(ch.bestQualityLabel)
                                Icon(Icons.Default.PlayArrow, null, tint = Lime)
                            }
                        }
                    }
                }

                if (!searchingRemote && !showClubs && !showPlayers && !showLeagues && !showChannels && !showToday) {
                    item(key = "empty_search") {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Label(
                                tr("No matching clubs, players, or leagues found.", "لا توجد نتائج مطابقة للأندية أو اللاعبين أو البطولات."),
                                14,
                                Muted,
                                center = true
                            )
                        }
                    }
                }
            }
        } else {
            // Curated Zero-Typing Discovery Home (Phone, Tablet & 10-foot Android TV)
            val cols = when {
                metrics.isTv -> 4
                metrics.widthDp >= 960 -> 4
                metrics.isTabletOrWide -> 3
                else -> 2
            }
            val champRows = remember(cols) { SofascoreExplore.featuredChampionships.chunked(cols) }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = 8.dp,
                    bottom = bottomPadding
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // 1. Top Clubs Strip
                item(key = "featured_clubs_section", contentType = "clubs_strip") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.padding(horizontal = sidePad)) {
                            ExploreSectionHeader(tr("Popular Clubs", "أبرز الأندية"), Icons.Default.Shield)
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = sidePad),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = SofascoreExplore.featuredClubs,
                                key = { "fclub_${it.id}" }
                            ) { club ->
                                FeaturedClubCard(club = club, ar = ar, tv = tv) {
                                    onOpenDestination(ExploreDestination.Club(club.id))
                                }
                            }
                        }
                    }
                }

                // 2. Star Players Strip
                item(key = "featured_players_section", contentType = "players_strip") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.padding(horizontal = sidePad)) {
                            ExploreSectionHeader(tr("Football Stars", "نجوم كرة القدم"), Icons.Default.AutoAwesome)
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = sidePad),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                items = SofascoreExplore.featuredPlayers,
                                key = { "fplayer_${it.id}" }
                            ) { star ->
                                FeaturedPlayerCard(player = star, ar = ar, tv = tv) {
                                    onOpenDestination(ExploreDestination.Player(star.id))
                                }
                            }
                        }
                    }
                }

                // 3. Championships & Leagues Grid
                item(key = "featured_champs_hdr", contentType = "header") {
                    Box(Modifier.padding(horizontal = sidePad)) {
                        ExploreSectionHeader(
                            tr("Championships & Standings", "البطولات وجداول الترتيب"),
                            Icons.Default.EmojiEvents
                        )
                    }
                }

                items(
                    items = champRows,
                    key = { row -> "champ_row_${row.first().id}" },
                    contentType = { "champ_grid_row" }
                ) { rowItems ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = sidePad),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        rowItems.forEach { champ ->
                            FeaturedChampionshipCard(
                                champ = champ,
                                ar = ar,
                                tv = tv,
                                modifier = Modifier.weight(1f)
                            ) {
                                onOpenDestination(ExploreDestination.Tournament(champ.id))
                            }
                        }
                        repeat(cols - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreSectionHeader(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = Lime, modifier = Modifier.size(18.dp))
        Label(title, 15, White, FontWeight.Black)
    }
}

@Composable
private fun FeaturedClubCard(
    club: FeaturedClubChip,
    ar: Boolean,
    tv: Boolean,
    onClick: () -> Unit
) {
    val accent = parseHexColorOrNull(club.accentHex) ?: Lime
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .width(if (tv) 132.dp else 112.dp)
            .border(1.dp, accent.copy(alpha = 0.28f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.16f), Panel)
                )
            )
            .padding(horizontal = 10.dp, vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TeamCrest(club.badgeUrl, (club.id % 28).toInt() + 2, club.nameEn, if (tv) 48.dp else 44.dp)
        Label(
            club.displayName(ar),
            if (tv) 13 else 12,
            White,
            FontWeight.Bold,
            center = true,
            lines = 1
        )
    }
}

@Composable
private fun FeaturedPlayerCard(
    player: FeaturedPlayerChip,
    ar: Boolean,
    tv: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .width(if (tv) 220.dp else 198.dp)
            .border(1.dp, White.copy(alpha = 0.10f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
            .padding(11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PlayerPortrait(
            imageUrl = player.photoUrl,
            name = player.nameEn,
            diameter = if (tv) 50.dp else 46.dp,
            badgeText = player.position
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Label(player.displayName(ar), if (tv) 14 else 13, White, FontWeight.Bold)
            Label(player.displayClub(ar), 11, Lime, FontWeight.SemiBold)
        }
    }
}

@Composable
private fun FeaturedChampionshipCard(
    champ: FeaturedChampionship,
    ar: Boolean,
    tv: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val accent = parseHexColorOrNull(champ.accentHex) ?: Lime
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .border(1.dp, accent.copy(alpha = 0.30f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
            .background(
                Brush.horizontalGradient(
                    listOf(accent.copy(alpha = 0.18f), Panel)
                )
            )
            .padding(horizontal = 12.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TeamCrest(champ.logoUrl, 0, champ.nameEn, if (tv) 42.dp else 38.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(champ.displayName(ar), if (tv) 14 else 13, White, FontWeight.Bold, lines = 2)
            Label(champ.displayCountry(ar), 11, Muted)
        }
    }
}

@Composable
private fun SearchTeamRowCard(
    team: SofascoreSearchTeam,
    ar: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, White.copy(alpha = 0.08f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TeamCrest(team.badgeUrl, (team.id % 28).toInt() + 2, team.name, 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(team.displayName(ar), 14, White, FontWeight.Bold)
            val sub = listOfNotNull(
                team.countryName,
                if (team.isNational) tr("National Team", "منتخب وطني") else tr("Football Club", "نادي كرة قدم")
            ).joinToString("  ·  ")
            Label(sub, 11, Muted)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun SearchPlayerRowCard(
    player: SofascoreSearchPlayer,
    ar: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, White.copy(alpha = 0.08f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PlayerPortrait(
            imageUrl = player.photoUrl,
            name = player.name,
            diameter = 44.dp,
            badgeText = player.jerseyNumber ?: player.position
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(player.displayName(ar), 14, White, FontWeight.Bold)
            val sub = listOfNotNull(
                player.displayTeam(ar),
                localizePositionCode(player.position, ar),
                player.countryName
            ).joinToString("  ·  ")
            if (sub.isNotBlank()) Label(sub, 11, Muted)
        }
        if (player.teamBadgeUrl != null) {
            TeamCrest(player.teamBadgeUrl, 2, player.teamName.orEmpty(), 24.dp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun SearchTournamentRowCard(
    tourn: SofascoreSearchTournament,
    ar: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, White.copy(alpha = 0.08f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TeamCrest(tourn.logoUrl, 0, tourn.name, 40.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(tourn.displayName(ar), 14, White, FontWeight.Bold)
            tourn.displayCategory(ar)?.let { Label(it, 11, Lime, FontWeight.SemiBold) }
        }
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun CompactExploreMatchRow(
    fixture: Fixture,
    ar: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, if (fixture.live) Coral.copy(alpha = 0.35f) else White.copy(alpha = 0.08f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TeamCrest(fixture.homeLogo, fixture.homeMark, fixture.home(ar), 28.dp)
        Label(fixture.home(ar), 13, White, FontWeight.Bold, modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Label(fixture.score(ar), 14, if (fixture.live) Coral else Lime, FontWeight.Black)
            if (fixture.live) {
                Label(fixture.match.minute?.let { "${it}′" } ?: tr("LIVE", "مباشر"), 10, Coral, FontWeight.Bold)
            }
        }
        Label(fixture.away(ar), 13, White, FontWeight.Bold, modifier = Modifier.weight(1f), center = true)
        TeamCrest(fixture.awayLogo, fixture.awayMark, fixture.away(ar), 28.dp)
    }
}

// ============================================================================
// DEEP ENTITY STACK MODAL (CHAMPIONSHIP HUB · CLUB PROFILE · PLAYER PROFILE)
// ============================================================================

@Composable
internal fun ExploreEntityStackModal(
    stack: List<ExploreDestination>,
    onPush: (ExploreDestination) -> Unit,
    onReplaceTop: (ExploreDestination) -> Unit,
    onPop: () -> Unit,
    onCloseAll: () -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit,
    onFindReplays: (String) -> Unit
) {
    val current = stack.lastOrNull() ?: return
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val wide = tv || metrics.isTabletOrWide
    val maxPhoneHeight = (LocalConfiguration.current.screenHeightDp * 0.92f).dp
    val closeFocus = remember { FocusRequester() }

    val modalShape = when {
        tv -> RoundedCornerShape(26.dp)
        wide -> RoundedCornerShape(24.dp)
        else -> RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    }

    val container: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.74f)),
            contentAlignment = if (tv || metrics.isExpanded) Alignment.Center
            else if (wide) Alignment.CenterEnd
            else Alignment.BottomCenter
        ) {
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(Unit) { detectTapGestures { onCloseAll() } }
            )
            Column(
                Modifier
                    .then(
                        when {
                            tv -> Modifier.width(940.dp).fillMaxHeight(0.92f)
                            metrics.isExpanded -> Modifier.width(780.dp).fillMaxHeight(0.90f)
                            wide -> Modifier.width(540.dp).fillMaxHeight().padding(12.dp)
                            else -> Modifier.fillMaxWidth().height(maxPhoneHeight)
                        }
                    )
                    .clip(modalShape)
                    .background(Panel, modalShape)
                    .border(1.dp, White.copy(alpha = 0.13f), modalShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .windowInsetsPadding(
                        if (tv || wide) WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)
                        else WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                    )
                    .padding(horizontal = if (tv) 24.dp else 18.dp, vertical = 16.dp)
            ) {
                // Unified Stack Navigation Header
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconOrb(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        description = tr("Back", "رجوع"),
                        size = 38.dp,
                        modifier = Modifier.focusRequester(closeFocus),
                        onClick = { if (stack.size > 1) onPop() else onCloseAll() }
                    )
                    val headerTitle = when (current) {
                        is ExploreDestination.Tournament -> tr("Championship Hub", "مركز البطولة")
                        is ExploreDestination.Club -> tr("Club Profile", "ملف النادي")
                        is ExploreDestination.Player -> tr("Player Profile", "ملف اللاعب")
                    }
                    Label(headerTitle, if (tv) 19 else 17, White, FontWeight.Black, modifier = Modifier.weight(1f))
                    SourceBadgePill("Sofascore", highlighted = true)
                    if (stack.size > 1) {
                        IconOrb(
                            icon = Icons.Default.Close,
                            description = tr("Close all", "إغلاق الكل"),
                            size = 38.dp,
                            onClick = onCloseAll
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(12.dp))

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (current) {
                        is ExploreDestination.Tournament -> TournamentDetailPane(
                            uniqueTournamentId = current.uniqueTournamentId,
                            seasonId = current.seasonId,
                            wide = wide,
                            onSelectSeason = { nextSid ->
                                onReplaceTop(ExploreDestination.Tournament(current.uniqueTournamentId, nextSid))
                            },
                            onPush = onPush,
                            onInspectMatch = onInspectMatch,
                            onFindReplays = onFindReplays
                        )
                        is ExploreDestination.Club -> ClubDetailPane(
                            teamId = current.teamId,
                            wide = wide,
                            onPush = onPush,
                            onInspectMatch = onInspectMatch,
                            onFindReplays = onFindReplays
                        )
                        is ExploreDestination.Player -> PlayerDetailPane(
                            playerId = current.playerId,
                            wide = wide,
                            onPush = onPush,
                            onInspectMatch = onInspectMatch
                        )
                    }
                }
            }
        }
    }

    if (tv) {
        Dialog(
            onDismissRequest = { if (stack.size > 1) onPop() else onCloseAll() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            BackHandler { if (stack.size > 1) onPop() else onCloseAll() }
            container()
            LaunchedEffect(current) { runCatching { closeFocus.requestFocus() } }
        }
    } else {
        BackHandler { if (stack.size > 1) onPop() else onCloseAll() }
        container()
    }
}

// ============================================================================
// 1. CHAMPIONSHIP / TOURNAMENT HUB
// ============================================================================

@Composable
private fun TournamentDetailPane(
    uniqueTournamentId: Long,
    seasonId: Long?,
    wide: Boolean,
    onSelectSeason: (Long) -> Unit,
    onPush: (ExploreDestination) -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit,
    onFindReplays: (String) -> Unit
) {
    val ar = LocalArabic.current
    val key = "$uniqueTournamentId:${seasonId ?: "latest"}"
    var profile by remember(key) { mutableStateOf<SofascoreTournamentProfile?>(null) }
    var loading by remember(key) { mutableStateOf(true) }
    var subTab by remember(uniqueTournamentId) { mutableStateOf(TournamentSubTab.STANDINGS) }
    var topCat by remember(uniqueTournamentId) { mutableStateOf(TopPlayersCategory.GOALS) }

    LaunchedEffect(key) {
        loading = true
        profile = SofascoreClient.getTournamentProfile(uniqueTournamentId, seasonId)
        loading = false
    }

    val data = profile
    if (loading && data == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Lime)
        }
        return
    }
    if (data == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Label(tr("Championship details unavailable.", "تفاصيل البطولة غير متاحة حالياً."), 14, Muted)
        }
        return
    }

    // Pick best initial tab when standings are absent (e.g. pure knockout stage)
    LaunchedEffect(data) {
        if (subTab == TournamentSubTab.STANDINGS && data.standings.isEmpty()) {
            subTab = when {
                data.topPlayers.hasAny -> TournamentSubTab.TOP_PLAYERS
                data.recentMatches.isNotEmpty() || data.upcomingMatches.isNotEmpty() -> TournamentSubTab.MATCHES
                else -> TournamentSubTab.CHAMPIONS
            }
        }
    }

    val brandColor = parseHexColorOrNull(data.primaryColorHex) ?: Lime

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        // Championship Hero Banner
        item(key = "tourn_hero") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Navy,
                border = BorderStroke(1.dp, brandColor.copy(alpha = 0.35f))
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(brandColor.copy(alpha = 0.22f), Navy)
                            )
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        TeamCrest(data.logoUrl, 0, data.name, 56.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Label(data.displayName(ar), 20, White, FontWeight.Black, lines = 2)
                            val catText = listOfNotNull(
                                data.displayCategory(ar),
                                data.activeSeason?.year
                            ).joinToString("  ·  ")
                            if (catText.isNotBlank()) Label(catText, 12, Lime, FontWeight.Bold)
                        }
                        Action(
                            text = tr("Replays", "الأرشيف"),
                            compact = true,
                            icon = { Icon(Icons.Default.VideoLibrary, null, Modifier.size(16.dp), tint = it) }
                        ) {
                            onFindReplays(data.nameAr ?: data.name)
                        }
                    }

                    // Reigning Champion & Record Holder Chips
                    if (data.titleHolderTeam != null || data.recordHolderTeam != null) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            data.titleHolderTeam?.let { holder ->
                                ChampionHolderBadge(
                                    label = tr("Current Champion", "حامل اللقب"),
                                    team = holder,
                                    titlesCount = data.titleHolderCount,
                                    accent = Gold,
                                    ar = ar
                                ) { onPush(ExploreDestination.Club(holder.id)) }
                            }
                            data.recordHolderTeam?.takeIf { it.id != data.titleHolderTeam?.id || data.recordHolderCount > data.titleHolderCount }?.let { rec ->
                                ChampionHolderBadge(
                                    label = tr("Most Titles", "الأكثر تتويجاً"),
                                    team = rec,
                                    titlesCount = data.recordHolderCount,
                                    accent = Sky,
                                    ar = ar
                                ) { onPush(ExploreDestination.Club(rec.id)) }
                            }
                        }
                    }

                    // Season Switcher Strip (e.g. 26/27 · 25/26 · 24/25 ...)
                    if (data.seasons.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.History, null, tint = Muted, modifier = Modifier.size(15.dp))
                            data.seasons.take(18).forEach { s ->
                                val isSel = s.id == data.activeSeason?.id
                                FilterChipPill(
                                    label = s.year.ifBlank { s.name },
                                    selected = isSel,
                                    compact = true
                                ) {
                                    if (!isSel) onSelectSeason(s.id)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sub-Tab Selector
        item(key = "tourn_tabs") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (data.standings.isNotEmpty()) {
                    FilterChipPill(tr("Standings", "الترتيب"), subTab == TournamentSubTab.STANDINGS, compact = true) {
                        subTab = TournamentSubTab.STANDINGS
                    }
                }
                if (data.topPlayers.hasAny) {
                    FilterChipPill(tr("Top Players", "أفضل اللاعبين"), subTab == TournamentSubTab.TOP_PLAYERS, compact = true) {
                        subTab = TournamentSubTab.TOP_PLAYERS
                    }
                }
                if (data.upcomingMatches.isNotEmpty() || data.recentMatches.isNotEmpty()) {
                    FilterChipPill(tr("Matches", "المباريات"), subTab == TournamentSubTab.MATCHES, compact = true) {
                        subTab = TournamentSubTab.MATCHES
                    }
                }
                if (data.pastWinners.isNotEmpty()) {
                    FilterChipPill(tr("Champions", "سجل الأبطال"), subTab == TournamentSubTab.CHAMPIONS, compact = true) {
                        subTab = TournamentSubTab.CHAMPIONS
                    }
                }
            }
        }

        when (subTab) {
            TournamentSubTab.STANDINGS -> {
                items(data.standings, key = { "tbl_${it.name}" }) { table ->
                    InteractiveStandingsTableCard(
                        table = table,
                        highlightTeamId = 0L,
                        wide = wide,
                        ar = ar,
                        onSelectClub = { tid -> onPush(ExploreDestination.Club(tid)) }
                    )
                }
            }

            TournamentSubTab.TOP_PLAYERS -> {
                item(key = "top_players_filter") {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (data.topPlayers.topScorers.isNotEmpty()) {
                            FilterChipPill(tr("Top Scorers", "الهدافون"), topCat == TopPlayersCategory.GOALS, compact = true) {
                                topCat = TopPlayersCategory.GOALS
                            }
                        }
                        if (data.topPlayers.topAssists.isNotEmpty()) {
                            FilterChipPill(tr("Assists", "صناع الأهداف"), topCat == TopPlayersCategory.ASSISTS, compact = true) {
                                topCat = TopPlayersCategory.ASSISTS
                            }
                        }
                        if (data.topPlayers.topRated.isNotEmpty()) {
                            FilterChipPill(tr("Top Rated", "الأعلى تقييماً"), topCat == TopPlayersCategory.RATING, compact = true) {
                                topCat = TopPlayersCategory.RATING
                            }
                        }
                        if (data.topPlayers.topGoalContributions.isNotEmpty()) {
                            FilterChipPill(tr("G + A", "مساهمات تهديفية"), topCat == TopPlayersCategory.CONTRIBUTIONS, compact = true) {
                                topCat = TopPlayersCategory.CONTRIBUTIONS
                            }
                        }
                    }
                }
                val list = when (topCat) {
                    TopPlayersCategory.GOALS -> data.topPlayers.topScorers.ifEmpty { data.topPlayers.topRated }
                    TopPlayersCategory.ASSISTS -> data.topPlayers.topAssists.ifEmpty { data.topPlayers.topScorers }
                    TopPlayersCategory.RATING -> data.topPlayers.topRated.ifEmpty { data.topPlayers.topScorers }
                    TopPlayersCategory.CONTRIBUTIONS -> data.topPlayers.topGoalContributions.ifEmpty { data.topPlayers.topScorers }
                }
                items(list.take(20), key = { "tp_${topCat}_${it.player.id}" }) { entry ->
                    TopPlayerStatRow(
                        entry = entry,
                        ar = ar,
                        onOpenPlayer = { onPush(ExploreDestination.Player(entry.player.id)) }
                    )
                }
            }

            TournamentSubTab.MATCHES -> {
                if (data.upcomingMatches.isNotEmpty()) {
                    item(key = "up_hdr") { Label(tr("Upcoming Fixtures", "المباريات القادمة"), 13, Lime, FontWeight.Bold) }
                    items(data.upcomingMatches, key = { "up_${it.eventId}" }) { ev ->
                        SofascoreEventRowCard(ev = ev, ar = ar, onClick = { onInspectMatch(ev) })
                    }
                }
                if (data.recentMatches.isNotEmpty()) {
                    item(key = "rec_hdr") { Label(tr("Recent Results", "آخر النتائج"), 13, Muted, FontWeight.Bold) }
                    items(data.recentMatches, key = { "rec_${it.eventId}" }) { ev ->
                        SofascoreEventRowCard(ev = ev, ar = ar, onClick = { onInspectMatch(ev) })
                    }
                }
            }

            TournamentSubTab.CHAMPIONS -> {
                items(data.pastWinners, key = { "win_${it.seasonYear}_${it.teamId}" }) { winner ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, Gold.copy(alpha = 0.22f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .action(RoundedCornerShape(14.dp), Navy) {
                                onPush(ExploreDestination.Club(winner.teamId))
                            }
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.EmojiEvents, null, tint = Gold, modifier = Modifier.size(20.dp))
                            Label(winner.seasonYear, 13, Gold, FontWeight.Black, modifier = Modifier.width(64.dp))
                            TeamCrest(winner.badgeUrl, 2, winner.teamName, 28.dp)
                            Label(winner.displayTeam(ar), 14, White, FontWeight.Bold, modifier = Modifier.weight(1f))
                            Icon(Icons.Default.ChevronRight, null, tint = Muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChampionHolderBadge(
    label: String,
    team: SofascoreSearchTeam,
    titlesCount: Int,
    accent: Color,
    ar: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(13.dp)
    Row(
        Modifier
            .border(1.dp, accent.copy(alpha = 0.42f), shape)
            .action(shape, accent.copy(alpha = 0.12f), click = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TeamCrest(team.badgeUrl, 2, team.name, 24.dp)
        Column {
            Label(label, 10, accent, FontWeight.Bold)
            val suffix = if (titlesCount > 0) " ($titlesCount)" else ""
            Label(team.displayName(ar) + suffix, 12, White, FontWeight.Black)
        }
    }
}

// ============================================================================
// 2. CLUB / TEAM PROFILE HUB
// ============================================================================

@Composable
private fun ClubDetailPane(
    teamId: Long,
    wide: Boolean,
    onPush: (ExploreDestination) -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit,
    onFindReplays: (String) -> Unit
) {
    val ar = LocalArabic.current
    var profile by remember(teamId) { mutableStateOf<SofascoreTeamProfile?>(null) }
    var loading by remember(teamId) { mutableStateOf(true) }
    var subTab by remember(teamId) { mutableStateOf(ClubSubTab.MATCHES) }

    LaunchedEffect(teamId) {
        loading = true
        profile = SofascoreClient.getTeamProfile(teamId)
        loading = false
    }

    val club = profile
    if (loading && club == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Lime)
        }
        return
    }
    if (club == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Label(tr("Club profile unavailable.", "ملف النادي غير متاح حالياً."), 14, Muted)
        }
        return
    }

    val brandColor = parseHexColorOrNull(club.primaryColorHex) ?: Lime

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        // Club Hero Header
        item(key = "club_hero") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Navy,
                border = BorderStroke(1.dp, brandColor.copy(alpha = 0.36f))
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(brandColor.copy(alpha = 0.22f), Navy)
                            )
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        TeamCrest(club.badgeUrl, (club.id % 28).toInt() + 2, club.name, 62.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Label(club.displayName(ar), 21, White, FontWeight.Black, lines = 2)
                            val cap = club.stadiumCapacity
                            val meta = listOfNotNull(
                                club.countryName,
                                club.stadiumName?.let { st ->
                                    if (cap != null) "$st (${cap / 1000}K)" else st
                                }
                            ).joinToString("  ·  ")
                            if (meta.isNotBlank()) Label(meta, 12, Muted)
                            club.displayManager(ar)?.let { mgr ->
                                Label("${tr("Coach", "المدرب")}: $mgr", 12, Lime, FontWeight.SemiBold)
                            }
                        }
                        Action(
                            text = tr("Replays", "الأرشيف"),
                            compact = true,
                            icon = { Icon(Icons.Default.VideoLibrary, null, Modifier.size(16.dp), tint = it) }
                        ) {
                            onFindReplays(club.nameAr ?: club.name)
                        }
                    }

                    // Form W-D-L Strip + Active Competitions
                    if (club.form.isNotEmpty() || club.tournaments.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            club.form.take(5).forEach { res ->
                                val col = when (res.uppercase(Locale.ROOT)) {
                                    "W" -> Color(0xFF34D399)
                                    "D" -> Gold
                                    else -> Coral
                                }
                                Box(
                                    Modifier
                                        .size(24.dp)
                                        .background(col.copy(alpha = 0.20f), CircleShape)
                                        .border(1.dp, col.copy(alpha = 0.6f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Label(res, 11, col, FontWeight.Black, center = true)
                                }
                            }
                            club.tournaments.forEach { t ->
                                Row(
                                    Modifier
                                        .border(1.dp, White.copy(alpha = 0.12f), Pill)
                                        .action(Pill, White.copy(alpha = 0.06f)) {
                                            onPush(ExploreDestination.Tournament(t.id))
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TeamCrest(t.logoUrl, 0, t.name, 16.dp)
                                    Label(t.displayName(ar), 11, White, FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Club Sub-Tabs
        item(key = "club_tabs") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChipPill(tr("Matches", "المباريات"), subTab == ClubSubTab.MATCHES, compact = true) {
                    subTab = ClubSubTab.MATCHES
                }
                if (club.squad.isNotEmpty()) {
                    FilterChipPill(tr("Squad (${club.squad.size})", "اللاعبون (${club.squad.size})"), subTab == ClubSubTab.SQUAD, compact = true) {
                        subTab = ClubSubTab.SQUAD
                    }
                }
                if (club.standings.isNotEmpty()) {
                    FilterChipPill(tr("Standings", "الترتيب"), subTab == ClubSubTab.STANDINGS, compact = true) {
                        subTab = ClubSubTab.STANDINGS
                    }
                }
                if (club.transfers.isNotEmpty()) {
                    FilterChipPill(tr("Transfers", "الانتقالات"), subTab == ClubSubTab.TRANSFERS, compact = true) {
                        subTab = ClubSubTab.TRANSFERS
                    }
                }
            }
        }

        when (subTab) {
            ClubSubTab.MATCHES -> {
                if (club.upcomingMatches.isNotEmpty()) {
                    item(key = "club_up_hdr") { Label(tr("Upcoming Matches", "المباريات القادمة"), 13, Lime, FontWeight.Bold) }
                    items(club.upcomingMatches, key = { "cup_${it.eventId}" }) { ev ->
                        SofascoreEventRowCard(ev = ev, ar = ar, highlightTeamId = club.id, onClick = { onInspectMatch(ev) })
                    }
                }
                if (club.recentMatches.isNotEmpty()) {
                    item(key = "club_rec_hdr") { Label(tr("Recent Results", "آخر النتائج"), 13, Muted, FontWeight.Bold) }
                    items(club.recentMatches, key = { "crec_${it.eventId}" }) { ev ->
                        SofascoreEventRowCard(ev = ev, ar = ar, highlightTeamId = club.id, onClick = { onInspectMatch(ev) })
                    }
                }
            }

            ClubSubTab.SQUAD -> {
                val positionGroups = listOf(
                    "F" to (if (ar) "الهجوم" else "Forwards"),
                    "M" to (if (ar) "خط الوسط" else "Midfielders"),
                    "D" to (if (ar) "الدفاع" else "Defenders"),
                    "G" to (if (ar) "حراسة المرمى" else "Goalkeepers")
                )
                positionGroups.forEach { (posCode, groupTitle) ->
                    val groupPlayers = club.squad.filter {
                        it.position.equals(posCode, ignoreCase = true) ||
                            (posCode == "M" && it.position.isNullOrBlank())
                    }
                    if (groupPlayers.isNotEmpty()) {
                        item(key = "sq_hdr_$posCode") {
                            Label("$groupTitle (${groupPlayers.size})", 13, Lime, FontWeight.Bold)
                        }
                        items(groupPlayers, key = { "sq_${it.id}" }) { sp ->
                            SquadMemberRowCard(player = sp, ar = ar) {
                                onPush(ExploreDestination.Player(sp.id))
                            }
                        }
                    }
                }
            }

            ClubSubTab.STANDINGS -> {
                items(club.standings, key = { "ctbl_${it.name}" }) { tbl ->
                    InteractiveStandingsTableCard(
                        table = tbl,
                        highlightTeamId = club.id,
                        wide = wide,
                        ar = ar,
                        onSelectClub = { tid -> if (tid != club.id) onPush(ExploreDestination.Club(tid)) }
                    )
                }
            }

            ClubSubTab.TRANSFERS -> {
                items(club.transfers, key = { "ctr_${it.id}" }) { trItem ->
                    TransferHistoryRowCard(
                        item = trItem,
                        showPlayerName = true,
                        ar = ar,
                        onOpenPlayer = { pid -> onPush(ExploreDestination.Player(pid)) },
                        onOpenClub = { tid -> if (tid != club.id) onPush(ExploreDestination.Club(tid)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SquadMemberRowCard(
    player: SofascoreSquadPlayer,
    ar: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, White.copy(alpha = 0.08f), shape)
            .action(shape, Navy, click = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        PlayerPortrait(
            imageUrl = player.photoUrl,
            name = player.name,
            diameter = 42.dp,
            badgeText = player.jerseyNumber
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(player.displayName(ar), 14, White, FontWeight.Bold)
                if (player.isInjured) {
                    SourceBadgePill(tr("Injured", "مصاب"), highlighted = true, accent = Coral)
                }
            }
            val meta = listOfNotNull(
                player.countryName,
                player.ageYears()?.let { "${it}y" },
                player.heightCm?.let { "${it}cm" }
            ).joinToString("  ·  ")
            if (meta.isNotBlank()) Label(meta, 11, Muted)
        }
        player.formattedMarketValue()?.let { mv ->
            SourceBadgePill(mv, highlighted = true, accent = Lime)
        }
    }
}

// ============================================================================
// 3. PLAYER PROFILE HUB (BIO, 6-AXIS RADAR, SEASON STATS, MATCHES, TRANSFERS)
// ============================================================================

@Composable
private fun PlayerDetailPane(
    playerId: Long,
    wide: Boolean,
    onPush: (ExploreDestination) -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit
) {
    val ar = LocalArabic.current
    var profile by remember(playerId) { mutableStateOf<SofascorePlayerProfile?>(null) }
    var loading by remember(playerId) { mutableStateOf(true) }
    var subTab by remember(playerId) { mutableStateOf(PlayerSubTab.ATTRIBUTES) }

    LaunchedEffect(playerId) {
        loading = true
        profile = SofascoreClient.getPlayerProfile(playerId)
        loading = false
    }

    val p = profile
    if (loading && p == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Lime)
        }
        return
    }
    if (p == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Label(tr("Player profile unavailable.", "ملف اللاعب غير متاح حالياً."), 14, Muted)
        }
        return
    }

    LaunchedEffect(p) {
        if (subTab == PlayerSubTab.ATTRIBUTES && p.attributes == null && p.seasonStats.isNotEmpty()) {
            subTab = PlayerSubTab.STATS
        }
    }

    val clubAccent = parseHexColorOrNull(p.teamColorHex) ?: Lime

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        // Player Bio Hero Card
        item(key = "player_hero") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Navy,
                border = BorderStroke(1.dp, clubAccent.copy(alpha = 0.36f))
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(clubAccent.copy(alpha = 0.20f), Navy)
                            )
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        PlayerPortrait(
                            imageUrl = p.photoUrl,
                            name = p.name,
                            diameter = 72.dp,
                            badgeText = p.jerseyNumber?.let { "#$it" }
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Label(p.displayName(ar), 21, White, FontWeight.Black, lines = 2)
                            val pTeamId = p.teamId
                            val pTeamLabel = p.displayTeam(ar)
                            if (pTeamId != null && pTeamLabel != null) {
                                Row(
                                    Modifier
                                        .border(1.dp, White.copy(alpha = 0.14f), Pill)
                                        .action(Pill, White.copy(alpha = 0.07f)) {
                                            onPush(ExploreDestination.Club(pTeamId))
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TeamCrest(p.teamBadgeUrl, 2, p.teamName.orEmpty(), 18.dp)
                                    Label(pTeamLabel, 12, White, FontWeight.Bold)
                                }
                            }
                            if (p.isInjured) {
                                SourceBadgePill(tr("Injured", "مصاب حالياً"), highlighted = true, accent = Coral)
                            }
                        }
                    }

                    // Key Bio Facts Strip
                    val facts = buildList {
                        p.localizedPosition(ar)?.let { pos ->
                            val det = p.detailedPositions.takeIf { it.isNotEmpty() }?.joinToString("/")
                            add(tr("Position", "المركز") to if (det != null) "$pos ($det)" else pos)
                        }
                        p.ageYears()?.let { add(tr("Age", "العمر") to tr("$it yrs", "$it سنة")) }
                        p.countryName?.let { add(tr("Country", "الجنسية") to it) }
                        p.heightCm?.let { add(tr("Height", "الطول") to "$it cm") }
                        p.localizedFoot(ar)?.let { add(tr("Foot", "القدم") to it) }
                        p.formattedMarketValue()?.let { add(tr("Market Value", "القيمة السوقية") to it) }
                    }
                    if (facts.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            facts.forEach { (k, v) ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = PanelAlt,
                                    border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
                                ) {
                                    Column(Modifier.padding(horizontal = 11.dp, vertical = 7.dp)) {
                                        Label(k, 10, Muted)
                                        Label(v, 12, if (k.contains("Value") || k.contains("القيمة")) Lime else White, FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Player Sub-Tabs
        item(key = "player_tabs") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (p.attributes != null) {
                    FilterChipPill(tr("Attributes", "القدرات"), subTab == PlayerSubTab.ATTRIBUTES, compact = true) {
                        subTab = PlayerSubTab.ATTRIBUTES
                    }
                }
                if (p.seasonStats.isNotEmpty()) {
                    FilterChipPill(tr("Career Stats", "إحصائيات المواسم"), subTab == PlayerSubTab.STATS, compact = true) {
                        subTab = PlayerSubTab.STATS
                    }
                }
                if (p.recentMatches.isNotEmpty()) {
                    FilterChipPill(tr("Matches", "آخر المباريات"), subTab == PlayerSubTab.MATCHES, compact = true) {
                        subTab = PlayerSubTab.MATCHES
                    }
                }
                if (p.transfers.isNotEmpty()) {
                    FilterChipPill(tr("Transfers", "الانتقالات"), subTab == PlayerSubTab.TRANSFERS, compact = true) {
                        subTab = PlayerSubTab.TRANSFERS
                    }
                }
            }
        }

        when (subTab) {
            PlayerSubTab.ATTRIBUTES -> {
                p.attributes?.let { attrs ->
                    item(key = "player_radar") {
                        PlayerAttributesRadarCard(attrs = attrs, wide = wide)
                    }
                }
                if (p.seasonStats.isNotEmpty()) {
                    item(key = "cur_season_spotlight_hdr") {
                        Label(tr("Latest Competitions", "أحدث البطولات"), 13, Lime, FontWeight.Bold)
                    }
                    items(p.seasonStats.take(4), key = { "spot_${it.uniqueTournamentId}_${it.seasonId}_${it.teamId}" }) { st ->
                        PlayerSeasonStatCard(
                            stat = st,
                            ar = ar,
                            onOpenTournament = { onPush(ExploreDestination.Tournament(st.uniqueTournamentId, st.seasonId.takeIf { it > 0L })) }
                        )
                    }
                }
            }

            PlayerSubTab.STATS -> {
                items(
                    items = p.seasonStats,
                    key = { "st_${it.uniqueTournamentId}_${it.seasonId}_${it.teamId ?: 0L}_${it.seasonYear}" }
                ) { st ->
                    PlayerSeasonStatCard(
                        stat = st,
                        ar = ar,
                        onOpenTournament = { onPush(ExploreDestination.Tournament(st.uniqueTournamentId, st.seasonId.takeIf { it > 0L })) }
                    )
                }
            }

            PlayerSubTab.MATCHES -> {
                items(p.recentMatches, key = { "pm_${it.event.eventId}" }) { pm ->
                    PlayerRecentMatchCard(
                        item = pm,
                        ar = ar,
                        onClick = { onInspectMatch(pm.event) }
                    )
                }
            }

            PlayerSubTab.TRANSFERS -> {
                items(p.transfers, key = { "ptr_${it.id}" }) { trItem ->
                    TransferHistoryRowCard(
                        item = trItem,
                        showPlayerName = false,
                        ar = ar,
                        onOpenPlayer = {},
                        onOpenClub = { tid -> onPush(ExploreDestination.Club(tid)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerAttributesRadarCard(
    attrs: SofascorePlayerAttributes,
    wide: Boolean
) {
    val axes = buildList {
        add(tr("Shooting", "التسديد") to attrs.attacking)
        add(tr("Dribbling", "المراوغة") to attrs.technical)
        add(tr("Passing", "التمرير") to attrs.creativity)
        add(tr("Intensity", "الحماس") to attrs.tactical)
        add(tr("Defending", "الدفاع") to attrs.defending)
        attrs.stamina?.let { add(tr("Stamina", "اللياقة") to it) }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Navy,
        border = BorderStroke(1.dp, Lime.copy(alpha = 0.24f))
    ) {
        if (wide) {
            Row(
                Modifier.fillMaxWidth().padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                AttributePolygonCanvas(
                    values = axes.map { it.second },
                    modifier = Modifier.size(180.dp)
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    axes.forEach { (label, score) ->
                        AttributeBarRow(label, score)
                    }
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AttributePolygonCanvas(
                    values = axes.map { it.second },
                    modifier = Modifier.size(164.dp)
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    axes.forEach { (label, score) ->
                        AttributeBarRow(label, score)
                    }
                }
            }
        }
    }
}

@Composable
private fun AttributePolygonCanvas(
    values: List<Int>,
    modifier: Modifier = Modifier
) {
    val n = values.size.coerceAtLeast(3)
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = size.minDimension * 0.44f

        // Concentric guide polygons (33%, 66%, 100%)
        listOf(0.33f, 0.66f, 1.0f).forEach { ring ->
            val p = Path()
            for (i in 0 until n) {
                val angle = -PI / 2.0 + 2.0 * PI * i / n
                val x = cx + (maxR * ring * cos(angle)).toFloat()
                val y = cy + (maxR * ring * sin(angle)).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            drawPath(p, White.copy(alpha = 0.11f), style = Stroke(1.dp.toPx()))
        }

        // Spokes
        for (i in 0 until n) {
            val angle = -PI / 2.0 + 2.0 * PI * i / n
            drawLine(
                White.copy(alpha = 0.08f),
                Offset(cx, cy),
                Offset(cx + (maxR * cos(angle)).toFloat(), cy + (maxR * sin(angle)).toFloat()),
                strokeWidth = 1.dp.toPx()
            )
        }

        // Filled attribute polygon
        val poly = Path()
        val points = ArrayList<Offset>(n)
        for (i in 0 until n) {
            val frac = (values[i].coerceIn(12, 100) / 100f)
            val angle = -PI / 2.0 + 2.0 * PI * i / n
            val pt = Offset(
                cx + (maxR * frac * cos(angle)).toFloat(),
                cy + (maxR * frac * sin(angle)).toFloat()
            )
            points += pt
            if (i == 0) poly.moveTo(pt.x, pt.y) else poly.lineTo(pt.x, pt.y)
        }
        poly.close()
        drawPath(poly, Lime.copy(alpha = 0.24f))
        drawPath(poly, Lime, style = Stroke(2.2.dp.toPx()))
        points.forEach { pt ->
            drawCircle(Lime, radius = 3.5.dp.toPx(), center = pt)
        }
    }
}

@Composable
private fun AttributeBarRow(label: String, score: Int) {
    val accent = when {
        score >= 82 -> Lime
        score >= 70 -> Sky
        score >= 55 -> Gold
        else -> Muted
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Label(label, 12, White, FontWeight.SemiBold)
            Label("$score", 12, accent, FontWeight.Black)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(Pill)
                .background(White.copy(alpha = 0.09f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth((score / 100f).coerceIn(0.05f, 1f))
                    .fillMaxHeight()
                    .background(accent, Pill)
            )
        }
    }
}

@Composable
private fun PlayerSeasonStatCard(
    stat: SofascorePlayerSeasonStat,
    ar: Boolean,
    onOpenTournament: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    Surface(
        shape = shape,
        color = Navy,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth().action(shape, Navy, click = onOpenTournament)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TeamCrest(stat.tournamentLogoUrl, 0, stat.tournamentName, 30.dp)
                Column(Modifier.weight(1f)) {
                    Label("${stat.displayTournament(ar)}  ·  ${stat.seasonYear}", 13, White, FontWeight.Bold)
                    stat.displayTeam(ar)?.let { Label(it, 11, Muted) }
                }
                stat.rating?.let { r ->
                    val col = ratingBadgeColor(r)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = col.copy(alpha = 0.20f),
                        border = BorderStroke(1.dp, col.copy(alpha = 0.5f))
                    ) {
                        Label(
                            String.format(Locale.US, "%.2f", r),
                            12,
                            col,
                            FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MiniStatMetric(tr("Apps", "مباريات"), "${stat.appearances}")
                MiniStatMetric(tr("Goals", "أهداف"), "${stat.goals}", highlight = stat.goals > 0)
                MiniStatMetric(tr("Assists", "صناعة"), "${stat.assists}", highlight = stat.assists > 0)
                MiniStatMetric(tr("Mins", "دقائق"), "${stat.minutesPlayed}")
                stat.accuratePassesPct?.let { pct ->
                    MiniStatMetric(tr("Pass %", "تمرير"), "${pct.toInt()}%")
                }
            }
        }
    }
}

@Composable
private fun MiniStatMetric(label: String, value: String, highlight: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Label(value, 13, if (highlight) Lime else White, FontWeight.Black)
        Label(label, 10, Muted)
    }
}

@Composable
private fun PlayerRecentMatchCard(
    item: SofascorePlayerRecentMatch,
    ar: Boolean,
    onClick: () -> Unit
) {
    val ev = item.event
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, White.copy(alpha = 0.08f), shape)
            .action(shape, Navy, click = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(ev.tournamentDisplay(ar), 11, Lime, FontWeight.SemiBold)
                ev.kickoffUtc?.let { ms ->
                    Label("· " + formatShortMatchDate(ms, ar), 10, Dim)
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TeamCrest(ev.homeBadgeUrl, 2, ev.homeName, 20.dp)
                    Label(ev.homeDisplay(ar, short = true), 13, White, FontWeight.Bold)
                    val sc = if (ev.homeScore != null && ev.awayScore != null) "${ev.homeScore} – ${ev.awayScore}" else "vs"
                    Label(sc, 13, Lime, FontWeight.Black)
                    Label(ev.awayDisplay(ar, short = true), 13, White, FontWeight.Bold)
                    TeamCrest(ev.awayBadgeUrl, 3, ev.awayName, 20.dp)
                }
            }
        }
        val badges = buildList {
            if (item.goals > 0) add("⚽ ${item.goals}")
            if (item.assists > 0) add("🅰 ${item.assists}")
            item.minutesPlayed?.let { add("${it}′") }
        }.joinToString(" · ")
        if (badges.isNotBlank()) Label(badges, 11, Muted)
        item.rating?.let { r ->
            val col = ratingBadgeColor(r)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = col.copy(alpha = 0.20f),
                border = BorderStroke(1.dp, col.copy(alpha = 0.5f))
            ) {
                Label(
                    String.format(Locale.US, "%.1f", r),
                    12,
                    col,
                    FontWeight.Black,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

// ============================================================================
// SHARED EXPLORE COMPONENTS (STANDINGS, TOP PLAYERS, EVENTS, TRANSFERS)
// ============================================================================

@Composable
private fun InteractiveStandingsTableCard(
    table: SofascoreStandingsTable,
    highlightTeamId: Long,
    wide: Boolean,
    ar: Boolean,
    onSelectClub: (Long) -> Unit
) {
    val title = (if (ar) table.nameAr else table.name)?.takeIf { it.isNotBlank() }
        ?: tr("Standings", "جدول الترتيب")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Navy,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Label(title, 12, Lime, FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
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
                val highlighted = highlightTeamId > 0L && row.teamId == highlightTeamId
                val bg = if (highlighted) Lime.copy(alpha = 0.15f) else Color.Transparent
                val fg = if (highlighted) Lime else White
                Row(
                    Modifier
                        .fillMaxWidth()
                        .action(RoundedCornerShape(8.dp), bg) {
                            if (row.teamId > 0L) onSelectClub(row.teamId)
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Label("${row.position}", 12, if (highlighted) Lime else Muted, FontWeight.Bold, modifier = Modifier.width(26.dp))
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TeamCrest(row.teamBadgeUrl, row.position + 1, row.teamName, 21.dp)
                        Label(row.teamDisplay(ar), 12, fg, if (highlighted) FontWeight.Black else FontWeight.SemiBold)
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
                    Label("${row.points}", 13, fg, FontWeight.Black, center = true, modifier = Modifier.width(38.dp))
                }
            }
        }
    }
}

@Composable
private fun TopPlayerStatRow(
    entry: SofascoreTopPlayerEntry,
    ar: Boolean,
    onOpenPlayer: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, White.copy(alpha = 0.08f), shape)
            .action(shape, Navy, click = onOpenPlayer)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        PlayerPortrait(
            imageUrl = entry.player.photoUrl,
            name = entry.player.name,
            diameter = 42.dp,
            badgeText = entry.player.position
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(entry.player.displayName(ar), 14, White, FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (entry.teamBadgeUrl != null) {
                    TeamCrest(entry.teamBadgeUrl, 2, entry.teamName, 16.dp)
                }
                Label(
                    "${entry.displayTeam(ar)}  ·  ${entry.appearances} ${tr("apps", "مباراة")}",
                    11,
                    Muted
                )
            }
        }
        val accent = if (entry.isRating) ratingBadgeColor(entry.statValue) else Lime
        Surface(
            shape = RoundedCornerShape(9.dp),
            color = accent.copy(alpha = 0.18f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
        ) {
            Label(
                entry.statDisplay,
                13,
                accent,
                FontWeight.Black,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun SofascoreEventRowCard(
    ev: SofascoreEvent,
    ar: Boolean,
    highlightTeamId: Long = 0L,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, if (ev.live) Coral.copy(alpha = 0.35f) else White.copy(alpha = 0.08f), shape)
            .action(shape, Navy, click = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.width(66.dp)) {
            val koMs = ev.kickoffUtc
            val dateText = koMs?.let { formatShortMatchDate(it, ar) }.orEmpty()
            Label(dateText, 10, Muted)
            val badge = when {
                ev.live -> ev.clockBadgeText(ar)
                ev.finished -> tr("FT", "انتهت")
                koMs != null -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(koMs))
                else -> "—"
            }
            Label(badge, 11, if (ev.live) Coral else Lime, FontWeight.Bold)
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TeamCrest(ev.homeBadgeUrl, 2, ev.homeName, 20.dp)
                Label(
                    ev.homeDisplay(ar),
                    13,
                    if (highlightTeamId > 0L && ev.homeId == highlightTeamId) Lime else White,
                    FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                ev.homeScore?.let { Label("$it", 13, White, FontWeight.Black) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TeamCrest(ev.awayBadgeUrl, 3, ev.awayName, 20.dp)
                Label(
                    ev.awayDisplay(ar),
                    13,
                    if (highlightTeamId > 0L && ev.awayId == highlightTeamId) Lime else White,
                    FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                ev.awayScore?.let { Label("$it", 13, White, FontWeight.Black) }
            }
        }
    }
}

@Composable
private fun TransferHistoryRowCard(
    item: SofascoreTransferItem,
    showPlayerName: Boolean,
    ar: Boolean,
    onOpenPlayer: (Long) -> Unit,
    onOpenClub: (Long) -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        shape = shape,
        color = Navy,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pid = item.playerId
                if (showPlayerName && item.displayPlayer(ar).isNotBlank()) {
                    Label(
                        item.displayPlayer(ar),
                        13,
                        White,
                        FontWeight.Bold,
                        modifier = if (pid != null) {
                            Modifier.action(RoundedCornerShape(6.dp)) { onOpenPlayer(pid) }
                        } else Modifier
                    )
                } else {
                    item.transferDateSec?.let { sec ->
                        Label(formatShortMatchDate(sec * 1_000L, ar), 11, Muted)
                    }
                }
                item.feeText?.let { fee ->
                    SourceBadgePill(fee, highlighted = true, accent = Lime)
                }
            }

            val fromId = item.fromTeamId
            val toId = item.toTeamId
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .then(
                            if (fromId != null) Modifier.action(RoundedCornerShape(8.dp)) { onOpenClub(fromId) }
                            else Modifier
                        )
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (item.fromBadgeUrl != null) TeamCrest(item.fromBadgeUrl, 2, item.fromTeamName.orEmpty(), 22.dp)
                    Label(item.displayFrom(ar).ifBlank { "—" }, 12, Muted, FontWeight.SemiBold)
                }
                Icon(Icons.AutoMirrored.Filled.TrendingFlat, null, tint = Lime, modifier = Modifier.size(18.dp))
                Row(
                    Modifier
                        .weight(1f)
                        .then(
                            if (toId != null) Modifier.action(RoundedCornerShape(8.dp)) { onOpenClub(toId) }
                            else Modifier
                        )
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (item.toBadgeUrl != null) TeamCrest(item.toBadgeUrl, 3, item.toTeamName.orEmpty(), 22.dp)
                    Label(item.displayTo(ar).ifBlank { "—" }, 12, White, FontWeight.Bold)
                }
            }
        }
    }
}

private fun formatShortMatchDate(utcMs: Long, ar: Boolean): String = runCatching {
    val loc = if (ar) Locale("ar") else Locale.US
    SimpleDateFormat("d MMM yyyy", loc).format(Date(utcMs))
}.getOrDefault("")
