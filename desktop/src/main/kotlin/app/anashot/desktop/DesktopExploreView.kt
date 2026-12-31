package app.anashot.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.anashot.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val SkyBlue = Color(0xFF38BDF8)
private val Emerald = Color(0xFF34D399)

private enum class DesktopExploreScope { ALL, CLUBS, PLAYERS, LEAGUES, CHANNELS }
private enum class DesktopTournamentTab { STANDINGS, TOP_PLAYERS, MATCHES, CHAMPIONS }
private enum class DesktopTopPlayersKind { RATING, GOALS, ASSISTS, CONTRIBUTIONS }
private enum class DesktopClubTab { MATCHES, SQUAD, STANDINGS, TRANSFERS }
private enum class DesktopPlayerTab { ATTRIBUTES, STATS, MATCHES, TRANSFERS }

private fun parseHexAccent(hex: String?): Color? {
    val clean = hex?.trim()?.removePrefix("#") ?: return null
    return runCatching {
        when (clean.length) {
            6 -> Color(0xFF000000L or clean.toLong(16))
            8 -> Color(clean.toLong(16))
            else -> null
        }
    }.getOrNull()
}

@Composable
internal fun DesktopExploreView(
    externalSearch: String,
    stations: List<Station>,
    stationsByKey: Map<String, List<Station>>,
    arabic: Boolean,
    onOpenDestination: (ExploreDestination) -> Unit,
    onWatchChannel: (AggregatedChannel) -> Unit,
    onSearchReplays: (String) -> Unit
) {
    var query by remember { mutableStateOf(externalSearch) }
    var scope by remember { mutableStateOf(DesktopExploreScope.ALL) }
    var debounced by remember { mutableStateOf("") }
    var searchingRemote by remember { mutableStateOf(false) }
    var remoteResults by remember { mutableStateOf(SofascoreSearchResults("")) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            debounced = ""
            remoteResults = SofascoreSearchResults("")
            searchingRemote = false
        } else {
            searchingRemote = true
            delay(230L)
            debounced = trimmed
            remoteResults = SofascoreClient.searchAll(trimmed)
            searchingRemote = false
        }
    }

    val matchingChannels by produceState<List<AggregatedChannel>>(
        initialValue = emptyList(),
        debounced,
        stations,
        stationsByKey
    ) {
        if (debounced.length < 2 || stations.isEmpty()) {
            value = emptyList()
        } else {
            value = withContext(Dispatchers.Default) {
                val qNorm = normalizedToken(debounced)
                if (qNorm.isEmpty()) emptyList()
                else {
                    val hits = stations.filter { it.searchTokens.contains(qNorm) }.take(72)
                    aggregateChannels(
                        visibleStations = hits,
                        allStations = stations,
                        allByKeyOverride = stationsByKey,
                        preserveNativeNonSportsGroups = true
                    ).take(16)
                }
            }
        }
    }

    val isSearching = query.trim().length >= 2

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DesktopLabel(
                        if (arabic) "استكشف عالم كرة القدم" else "Explore Football Universe",
                        22,
                        White,
                        FontWeight.Black
                    )
                    DesktopBadgePill("Sofascore", highlighted = true)
                }
                DesktopLabel(
                    if (arabic) "ابحث عن الأندية واللاعبين والبطولات وجداول الترتيب والأبطال التاريخيين"
                    else "Search clubs, players, championships, live tables, player radar attributes & historical champions",
                    12,
                    Muted
                )
            }

            Row(
                Modifier
                    .width(380.dp)
                    .height(42.dp)
                    .clip(Pill)
                    .background(Panel)
                    .border(1.dp, if (isSearching) Lime.copy(alpha = 0.55f) else White.copy(alpha = 0.12f), Pill)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = Lime, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        DesktopLabel(
                            if (arabic) "ابحث عن نادي، لاعب، بطولة أو قناة..."
                            else "Search club, player, league or channel...",
                            13,
                            Dim
                        )
                    }
                    androidx.compose.foundation.text.BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = White, fontSize = 13.sp),
                        cursorBrush = SolidColor(Lime),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchingRemote) {
                    CircularProgressIndicator(Modifier.size(15.dp), color = Lime, strokeWidth = 2.dp)
                } else if (query.isNotEmpty()) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Clear",
                        tint = Muted,
                        modifier = Modifier.size(16.dp).clickable { query = "" }
                    )
                }
            }
        }

        if (isSearching) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    DesktopExploreScope.ALL to (if (arabic) "الكل" else "All"),
                    DesktopExploreScope.CLUBS to (if (arabic) "الأندية (${remoteResults.teams.size})" else "Clubs (${remoteResults.teams.size})"),
                    DesktopExploreScope.PLAYERS to (if (arabic) "اللاعبون (${remoteResults.players.size})" else "Players (${remoteResults.players.size})"),
                    DesktopExploreScope.LEAGUES to (if (arabic) "البطولات (${remoteResults.tournaments.size})" else "Championships (${remoteResults.tournaments.size})"),
                    DesktopExploreScope.CHANNELS to (if (arabic) "القنوات (${matchingChannels.size})" else "Live TV (${matchingChannels.size})")
                ).forEach { (sc, label) ->
                    val sel = scope == sc
                    Surface(
                        shape = Pill,
                        color = if (sel) Lime else Panel,
                        border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.1f)),
                        modifier = Modifier.clickable { scope = sc }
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

        Spacer(Modifier.height(16.dp))

        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(bottom = 28.dp)
        ) {
            if (isSearching) {
                val showClubs = (scope == DesktopExploreScope.ALL || scope == DesktopExploreScope.CLUBS) && remoteResults.teams.isNotEmpty()
                val showPlayers = (scope == DesktopExploreScope.ALL || scope == DesktopExploreScope.PLAYERS) && remoteResults.players.isNotEmpty()
                val showLeagues = (scope == DesktopExploreScope.ALL || scope == DesktopExploreScope.LEAGUES) && remoteResults.tournaments.isNotEmpty()
                val showChannels = (scope == DesktopExploreScope.ALL || scope == DesktopExploreScope.CHANNELS) && matchingChannels.isNotEmpty()

                if (!searchingRemote && !showClubs && !showPlayers && !showLeagues && !showChannels && debounced.isNotEmpty()) {
                    item(key = "empty_search") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Panel)
                                .padding(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            DesktopLabel(
                                if (arabic) "لا توجد نتائج مطابقة لـ \"$debounced\"" else "No matches found for \"$debounced\"",
                                15,
                                Muted
                            )
                        }
                    }
                }

                if (showClubs) {
                    item(key = "hdr_clubs") {
                        DesktopSectionHeader(if (arabic) "الأندية والمنتخبات" else "Clubs & National Teams", remoteResults.teams.size)
                    }
                    val teams = if (scope == DesktopExploreScope.ALL) remoteResults.teams.take(9) else remoteResults.teams
                    items(teams.chunked(3), key = { r -> "club_r_${r.first().id}" }) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { team ->
                                Surface(
                                    shape = RoundedCornerShape(15.dp),
                                    color = Panel,
                                    border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
                                    modifier = Modifier.weight(1f).clickable { onOpenDestination(ExploreDestination.Club(team.id)) }
                                ) {
                                    Row(
                                        Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(11.dp)
                                    ) {
                                        DesktopTeamCrest(team.badgeUrl, (team.id % 28).toInt() + 2, team.name, 42.dp)
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            DesktopLabel(team.displayName(arabic), 14, White, FontWeight.Bold)
                                            DesktopLabel(
                                                team.countryName ?: (if (team.isNational) (if (arabic) "منتخب" else "National Team") else (if (arabic) "نادي" else "Club")),
                                                11,
                                                Muted
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }

                if (showPlayers) {
                    item(key = "hdr_players") {
                        DesktopSectionHeader(if (arabic) "اللاعبون" else "Players", remoteResults.players.size)
                    }
                    val players = if (scope == DesktopExploreScope.ALL) remoteResults.players.take(9) else remoteResults.players
                    items(players.chunked(3), key = { r -> "pl_r_${r.first().id}" }) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { pl ->
                                Surface(
                                    shape = RoundedCornerShape(15.dp),
                                    color = Panel,
                                    border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
                                    modifier = Modifier.weight(1f).clickable { onOpenDestination(ExploreDestination.Player(pl.id)) }
                                ) {
                                    Row(
                                        Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(11.dp)
                                    ) {
                                        DesktopPlayerPortrait(pl.photoUrl, pl.name, 44.dp, badgeText = pl.jerseyNumber ?: pl.position)
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            DesktopLabel(pl.displayName(arabic), 14, White, FontWeight.Bold)
                                            val sub = listOfNotNull(pl.displayTeam(arabic), pl.position).joinToString(" · ")
                                            DesktopLabel(sub.ifBlank { pl.countryName.orEmpty() }, 11, Lime)
                                        }
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }

                if (showLeagues) {
                    item(key = "hdr_leagues") {
                        DesktopSectionHeader(if (arabic) "البطولات والدوريات" else "Championships & Leagues", remoteResults.tournaments.size)
                    }
                    val leagues = if (scope == DesktopExploreScope.ALL) remoteResults.tournaments.take(9) else remoteResults.tournaments
                    items(leagues.chunked(3), key = { r -> "lg_r_${r.first().id}" }) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { trn ->
                                Surface(
                                    shape = RoundedCornerShape(15.dp),
                                    color = Panel,
                                    border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
                                    modifier = Modifier.weight(1f).clickable { onOpenDestination(ExploreDestination.Tournament(trn.id)) }
                                ) {
                                    Row(
                                        Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(11.dp)
                                    ) {
                                        DesktopTeamCrest(trn.logoUrl, 0, trn.name, 40.dp)
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            DesktopLabel(trn.displayName(arabic), 14, White, FontWeight.Bold)
                                            DesktopLabel(trn.displayCategory(arabic).orEmpty(), 11, Muted)
                                        }
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }

                if (showChannels) {
                    item(key = "hdr_channels") {
                        DesktopSectionHeader(if (arabic) "قنوات البث المباشر" else "Live TV Channels", matchingChannels.size)
                    }
                    items(matchingChannels.chunked(4), key = { r -> "ch_r_${r.first().key}" }) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { ch ->
                                Surface(
                                    shape = RoundedCornerShape(15.dp),
                                    color = Panel,
                                    border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
                                    modifier = Modifier.weight(1f).clickable { onWatchChannel(ch) }
                                ) {
                                    Row(
                                        Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        DesktopChannelLogo(ch.logoUrl, ch.name, 42.dp)
                                        Column(Modifier.weight(1f)) {
                                            DesktopLabel(ch.name, 13, White, FontWeight.Bold)
                                            DesktopLabel(ch.group, 11, Muted)
                                        }
                                    }
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }

                if (debounced.length >= 2) {
                    item(key = "replays_cta") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Lime.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, Lime.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth().clickable { onSearchReplays(debounced) }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Icon(DesktopIcons.Replays, contentDescription = null, tint = Lime, modifier = Modifier.size(20.dp))
                                    DesktopLabel(
                                        if (arabic) "ابحث عن مباريات \"$debounced\" المسجّلة كاملة في الأرشيف"
                                        else "Search full match replays for \"$debounced\" in FootArchives",
                                        13,
                                        White,
                                        FontWeight.Bold
                                    )
                                }
                                DesktopBadgePill("FootArchives", highlighted = true)
                            }
                        }
                    }
                }
            } else {
                item(key = "featured_clubs") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        DesktopSectionHeader(if (arabic) "أبرز الأندية" else "Popular Clubs", SofascoreExplore.featuredClubs.size)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(SofascoreExplore.featuredClubs, key = { it.id }) { club ->
                                val accent = parseHexAccent(club.accentHex) ?: Lime
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Panel,
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.32f)),
                                    modifier = Modifier.width(126.dp).clickable {
                                        onOpenDestination(ExploreDestination.Club(club.id))
                                    }
                                ) {
                                    Column(
                                        Modifier
                                            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.16f), Panel)))
                                            .padding(horizontal = 10.dp, vertical = 14.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        DesktopTeamCrest(club.badgeUrl, (club.id % 28).toInt() + 2, club.nameEn, 46.dp)
                                        DesktopLabel(club.displayName(arabic), 12, White, FontWeight.Bold, center = true)
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "featured_players") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        DesktopSectionHeader(if (arabic) "نجوم كرة القدم" else "Football Stars", SofascoreExplore.featuredPlayers.size)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(SofascoreExplore.featuredPlayers, key = { it.id }) { star ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Panel,
                                    border = BorderStroke(1.dp, White.copy(alpha = 0.10f)),
                                    modifier = Modifier.width(220.dp).clickable {
                                        onOpenDestination(ExploreDestination.Player(star.id))
                                    }
                                ) {
                                    Row(
                                        Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(11.dp)
                                    ) {
                                        DesktopPlayerPortrait(star.photoUrl, star.nameEn, 48.dp, badgeText = star.position)
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            DesktopLabel(star.displayName(arabic), 13, White, FontWeight.Bold)
                                            DesktopLabel(star.displayClub(arabic), 11, Lime, FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "featured_champs_hdr") {
                    DesktopSectionHeader(
                        if (arabic) "البطولات وجداول الترتيب والأبطال" else "Championships, Standings & Champions",
                        SofascoreExplore.featuredChampionships.size
                    )
                }

                items(SofascoreExplore.featuredChampionships.chunked(3), key = { r -> "fchamp_${r.first().id}" }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { champ ->
                            val accent = parseHexAccent(champ.accentHex) ?: Lime
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Panel,
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
                                modifier = Modifier.weight(1f).clickable {
                                    onOpenDestination(ExploreDestination.Tournament(champ.id))
                                }
                            ) {
                                Row(
                                    Modifier
                                        .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.18f), Panel)))
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    DesktopTeamCrest(champ.logoUrl, 0, champ.nameEn, 42.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        DesktopLabel(champ.displayName(arabic), 14, White, FontWeight.Bold)
                                        DesktopLabel(champ.displayCountry(arabic), 11, Muted)
                                    }
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopSectionHeader(title: String, count: Int? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(4.dp).height(16.dp).clip(Pill).background(Lime))
        DesktopLabel(title, 15, White, FontWeight.Bold)
        if (count != null) {
            DesktopBadgePill("$count")
        }
    }
}

// ============================================================================
// DESKTOP DEEP ENTITY STACK MODAL (CHAMPIONSHIP · CLUB · PLAYER)
// ============================================================================

@Composable
internal fun DesktopExploreModal(
    stack: List<ExploreDestination>,
    arabic: Boolean,
    onPush: (ExploreDestination) -> Unit,
    onReplaceTop: (ExploreDestination) -> Unit,
    onPop: () -> Unit,
    onCloseAll: () -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit,
    onFindReplays: (String) -> Unit
) {
    val current = stack.lastOrNull() ?: return

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.76f))
            .clickable(onClick = onCloseAll),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 660.dp, max = 920.dp)
                .fillMaxHeight(0.90f)
                .padding(20.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(22.dp),
            color = Panel,
            border = BorderStroke(1.dp, White.copy(alpha = 0.14f))
        ) {
            Column(Modifier.fillMaxSize().padding(22.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(White.copy(alpha = 0.08f))
                                .clickable { if (stack.size > 1) onPop() else onCloseAll() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(DesktopIcons.ArrowBack, contentDescription = "Back", tint = White, modifier = Modifier.size(18.dp))
                        }
                        val title = when (current) {
                            is ExploreDestination.Tournament -> if (arabic) "مركز البطولة" else "Championship Hub"
                            is ExploreDestination.Club -> if (arabic) "ملف النادي" else "Club Profile"
                            is ExploreDestination.Player -> if (arabic) "ملف اللاعب" else "Player Profile"
                        }
                        DesktopLabel(title, 18, White, FontWeight.Black)
                        DesktopBadgePill("Sofascore", highlighted = true)
                    }

                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(White.copy(alpha = 0.08f))
                            .clickable(onClick = onCloseAll),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = White, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(14.dp))

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (current) {
                        is ExploreDestination.Tournament -> DesktopTournamentPane(
                            tournamentId = current.uniqueTournamentId,
                            seasonId = current.seasonId,
                            arabic = arabic,
                            onSelectSeason = { sid ->
                                onReplaceTop(ExploreDestination.Tournament(current.uniqueTournamentId, sid))
                            },
                            onPush = onPush,
                            onInspectMatch = onInspectMatch,
                            onFindReplays = onFindReplays
                        )
                        is ExploreDestination.Club -> DesktopClubPane(
                            teamId = current.teamId,
                            arabic = arabic,
                            onPush = onPush,
                            onInspectMatch = onInspectMatch,
                            onFindReplays = onFindReplays
                        )
                        is ExploreDestination.Player -> DesktopPlayerPane(
                            playerId = current.playerId,
                            arabic = arabic,
                            onPush = onPush,
                            onInspectMatch = onInspectMatch
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopTournamentPane(
    tournamentId: Long,
    seasonId: Long?,
    arabic: Boolean,
    onSelectSeason: (Long) -> Unit,
    onPush: (ExploreDestination) -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit,
    onFindReplays: (String) -> Unit
) {
    var profile by remember(tournamentId, seasonId) { mutableStateOf<SofascoreTournamentProfile?>(null) }
    var loading by remember(tournamentId, seasonId) { mutableStateOf(true) }
    var tab by remember(tournamentId) { mutableStateOf(DesktopTournamentTab.STANDINGS) }
    var topKind by remember { mutableStateOf(DesktopTopPlayersKind.GOALS) }

    LaunchedEffect(tournamentId, seasonId) {
        loading = true
        profile = SofascoreClient.getTournamentProfile(tournamentId, seasonId)
        val p = profile
        if (p != null && p.standings.isEmpty() && tab == DesktopTournamentTab.STANDINGS) {
            tab = when {
                p.topPlayers.hasAny -> DesktopTournamentTab.TOP_PLAYERS
                p.upcomingMatches.isNotEmpty() || p.recentMatches.isNotEmpty() -> DesktopTournamentTab.MATCHES
                else -> DesktopTournamentTab.CHAMPIONS
            }
        }
        loading = false
    }

    if (loading && profile == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Lime)
        }
        return
    }
    val data = profile ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            DesktopLabel(if (arabic) "تعذر تحميل بيانات البطولة" else "Could not load championship data", 14, Muted)
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 18.dp)
    ) {
        item(key = "trn_hero") {
            val accent = parseHexAccent(data.primaryColorHex) ?: Lime
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.22f), PanelAlt)))
                    .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    DesktopTeamCrest(data.logoUrl, 0, data.name, 56.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DesktopLabel(data.displayName(arabic), 20, White, FontWeight.Black)
                        val meta = listOfNotNull(
                            data.displayCategory(arabic),
                            data.titleHolderTeam?.let {
                                (if (arabic) "حامل اللقب: " else "Title Holder: ") + it.displayName(arabic) +
                                    (if (data.titleHolderCount > 0) " (${data.titleHolderCount})" else "")
                            },
                            data.recordHolderTeam?.let {
                                (if (arabic) "الأكثر تتويجاً: " else "Most Titles: ") + it.displayName(arabic) +
                                    (if (data.recordHolderCount > 0) " (${data.recordHolderCount})" else "")
                            }
                        ).joinToString("  ·  ")
                        if (meta.isNotBlank()) DesktopLabel(meta, 12, Muted, lines = 2)
                    }
                }
                Surface(
                    shape = Pill,
                    color = Lime.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, Lime.copy(alpha = 0.4f)),
                    modifier = Modifier.clickable { onFindReplays(data.name) }
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(DesktopIcons.Replays, contentDescription = null, tint = Lime, modifier = Modifier.size(15.dp))
                        DesktopLabel(if (arabic) "الأرشيف" else "Replays", 12, Lime, FontWeight.Bold)
                    }
                }
            }
        }

        if (data.seasons.size > 1) {
            item(key = "seasons_strip") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(data.seasons.take(14), key = { it.id }) { s ->
                        val sel = s.id == data.activeSeason?.id
                        Surface(
                            shape = Pill,
                            color = if (sel) Lime.copy(alpha = 0.22f) else PanelAlt,
                            border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.08f)),
                            modifier = Modifier.clickable { onSelectSeason(s.id) }
                        ) {
                            Text(
                                s.year.ifBlank { s.name },
                                color = if (sel) Lime else Muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        item(key = "trn_tabs") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tabs = buildList {
                    if (data.standings.isNotEmpty()) add(DesktopTournamentTab.STANDINGS to (if (arabic) "الترتيب" else "Standings"))
                    if (data.topPlayers.hasAny) add(DesktopTournamentTab.TOP_PLAYERS to (if (arabic) "أفضل اللاعبين" else "Top Players"))
                    if (data.upcomingMatches.isNotEmpty() || data.recentMatches.isNotEmpty()) {
                        add(DesktopTournamentTab.MATCHES to (if (arabic) "المباريات" else "Matches"))
                    }
                    if (data.pastWinners.isNotEmpty() || data.titleHolderTeam != null) {
                        add(DesktopTournamentTab.CHAMPIONS to (if (arabic) "سجل الأبطال" else "Champions"))
                    }
                }
                tabs.forEach { (t, label) ->
                    val sel = tab == t
                    Surface(
                        shape = Pill,
                        color = if (sel) Lime else PanelAlt,
                        border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.1f)),
                        modifier = Modifier.clickable { tab = t }
                    ) {
                        Text(
                            label,
                            color = if (sel) Navy else Muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        when (tab) {
            DesktopTournamentTab.STANDINGS -> {
                data.standings.forEachIndexed { idx, table ->
                    item(key = "st_tbl_$idx") {
                        DesktopInteractiveStandingsTable(table, highlightTeamId = 0L, arabic = arabic) { tid ->
                            onPush(ExploreDestination.Club(tid))
                        }
                    }
                }
            }

            DesktopTournamentTab.TOP_PLAYERS -> {
                item(key = "top_kind_pills") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            DesktopTopPlayersKind.GOALS to (if (arabic) "الهدافون" else "Top Scorers"),
                            DesktopTopPlayersKind.ASSISTS to (if (arabic) "صناع الأهداف" else "Assists"),
                            DesktopTopPlayersKind.RATING to (if (arabic) "الأعلى تقييماً" else "Top Rated"),
                            DesktopTopPlayersKind.CONTRIBUTIONS to (if (arabic) "مساهمات تهديفية" else "Goals + Assists")
                        ).forEach { (k, label) ->
                            val sel = topKind == k
                            Surface(
                                shape = Pill,
                                color = if (sel) Lime.copy(alpha = 0.2f) else PanelAlt,
                                border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.08f)),
                                modifier = Modifier.clickable { topKind = k }
                            ) {
                                Text(
                                    label,
                                    color = if (sel) Lime else Muted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
                val entries = when (topKind) {
                    DesktopTopPlayersKind.GOALS -> data.topPlayers.topScorers
                    DesktopTopPlayersKind.ASSISTS -> data.topPlayers.topAssists
                    DesktopTopPlayersKind.RATING -> data.topPlayers.topRated
                    DesktopTopPlayersKind.CONTRIBUTIONS -> data.topPlayers.topGoalContributions
                }
                itemsIndexed(entries, key = { _, e -> "${topKind}_${e.player.id}" }) { index, entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PanelAlt)
                            .clickable { onPush(ExploreDestination.Player(entry.player.id)) }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("#${index + 1}", color = Lime, fontSize = 13.sp, fontWeight = FontWeight.Black, modifier = Modifier.width(28.dp))
                        DesktopPlayerPortrait(entry.player.photoUrl, entry.player.name, 38.dp, badgeText = entry.player.position)
                        Column(Modifier.weight(1f)) {
                            DesktopLabel(entry.player.displayName(arabic), 13, White, FontWeight.Bold)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.clickable {
                                    if (entry.teamId > 0L) onPush(ExploreDestination.Club(entry.teamId))
                                }
                            ) {
                                DesktopTeamCrest(entry.teamBadgeUrl, (entry.teamId % 28).toInt() + 2, entry.teamName, 16.dp)
                                DesktopLabel(entry.displayTeam(arabic), 11, Muted)
                            }
                        }
                        if (entry.appearances > 0) {
                            DesktopLabel(
                                if (arabic) "${entry.appearances} مب" else "${entry.appearances} apps",
                                11,
                                Dim
                            )
                        }
                        DesktopBadgePill(entry.statDisplay, highlighted = true, accent = Lime)
                    }
                }
            }

            DesktopTournamentTab.MATCHES -> {
                if (data.upcomingMatches.isNotEmpty()) {
                    item(key = "up_hdr") { DesktopSectionHeader(if (arabic) "المباريات القادمة" else "Upcoming Matches", data.upcomingMatches.size) }
                    items(data.upcomingMatches.take(16), key = { "up_${it.eventId}" }) { ev ->
                        DesktopEventMiniRow(ev, arabic, onInspectMatch)
                    }
                }
                if (data.recentMatches.isNotEmpty()) {
                    item(key = "rec_hdr") { DesktopSectionHeader(if (arabic) "آخر النتائج" else "Recent Results", data.recentMatches.size) }
                    items(data.recentMatches.take(16), key = { "rec_${it.eventId}" }) { ev ->
                        DesktopEventMiniRow(ev, arabic, onInspectMatch)
                    }
                }
            }

            DesktopTournamentTab.CHAMPIONS -> {
                itemsIndexed(data.pastWinners, key = { idx, w -> "${idx}_${w.seasonYear}_${w.teamId}" }) { _, win ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PanelAlt)
                            .clickable(enabled = win.teamId > 0L) { onPush(ExploreDestination.Club(win.teamId)) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Rounded.Star, contentDescription = null, tint = Gold, modifier = Modifier.size(18.dp))
                            DesktopTeamCrest(win.badgeUrl, (win.teamId % 28).toInt() + 2, win.teamName, 34.dp)
                            DesktopLabel(win.displayTeam(arabic), 14, White, FontWeight.Bold)
                        }
                        DesktopBadgePill(win.seasonYear, highlighted = true, accent = Gold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopClubPane(
    teamId: Long,
    arabic: Boolean,
    onPush: (ExploreDestination) -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit,
    onFindReplays: (String) -> Unit
) {
    var profile by remember(teamId) { mutableStateOf<SofascoreTeamProfile?>(null) }
    var loading by remember(teamId) { mutableStateOf(true) }
    var tab by remember(teamId) { mutableStateOf(DesktopClubTab.MATCHES) }

    LaunchedEffect(teamId) {
        loading = true
        profile = SofascoreClient.getTeamProfile(teamId)
        loading = false
    }

    if (loading && profile == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Lime)
        }
        return
    }
    val data = profile ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            DesktopLabel(if (arabic) "تعذر تحميل ملف النادي" else "Could not load club profile", 14, Muted)
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 18.dp)
    ) {
        item(key = "club_hero") {
            val accent = parseHexAccent(data.primaryColorHex) ?: Lime
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.22f), PanelAlt)))
                    .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        DesktopTeamCrest(data.badgeUrl, (data.id % 28).toInt() + 2, data.name, 58.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            DesktopLabel(data.displayName(arabic), 20, White, FontWeight.Black)
                            val stadiumMeta = listOfNotNull(data.stadiumName, data.cityName).joinToString(", ").takeIf { it.isNotBlank() }
                            val meta = listOfNotNull(
                                data.countryName,
                                stadiumMeta?.let { v ->
                                    v + (data.stadiumCapacity?.let { " (${String.format(Locale.US, "%,d", it)})" } ?: "")
                                },
                                data.displayManager(arabic)?.let { (if (arabic) "المدرب: " else "Coach: ") + it }
                            ).joinToString("  ·  ")
                            if (meta.isNotBlank()) DesktopLabel(meta, 12, Muted, lines = 2)
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (data.form.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                data.form.forEach { f ->
                                    val fc = when (f) {
                                        "W" -> Emerald
                                        "D" -> Gold
                                        else -> Coral
                                    }
                                    Box(
                                        Modifier.size(22.dp).clip(CircleShape).background(fc.copy(alpha = 0.22f)).border(1.dp, fc, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(f, color = fc, fontSize = 10.sp, fontWeight = FontWeight.Black)
                                    }
                                }
                            }
                        }
                        Surface(
                            shape = Pill,
                            color = Lime.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Lime.copy(alpha = 0.4f)),
                            modifier = Modifier.clickable { onFindReplays(data.name) }
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(DesktopIcons.Replays, contentDescription = null, tint = Lime, modifier = Modifier.size(15.dp))
                                DesktopLabel(if (arabic) "الأرشيف" else "Replays", 12, Lime, FontWeight.Bold)
                            }
                        }
                    }
                }

                if (data.tournaments.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(data.tournaments, key = { it.id }) { trn ->
                            Surface(
                                shape = Pill,
                                color = Navy.copy(alpha = 0.55f),
                                border = BorderStroke(1.dp, White.copy(alpha = 0.10f)),
                                modifier = Modifier.clickable { onPush(ExploreDestination.Tournament(trn.id)) }
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    DesktopTeamCrest(trn.logoUrl, 0, trn.name, 18.dp)
                                    DesktopLabel(trn.displayName(arabic), 11, White, FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "club_tabs") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tabs = buildList {
                    add(DesktopClubTab.MATCHES to (if (arabic) "المباريات" else "Matches"))
                    if (data.squad.isNotEmpty()) add(DesktopClubTab.SQUAD to (if (arabic) "التشكيلة (${data.squad.size})" else "Squad (${data.squad.size})"))
                    if (data.standings.isNotEmpty()) add(DesktopClubTab.STANDINGS to (if (arabic) "الترتيب" else "Standings"))
                    if (data.transfers.isNotEmpty()) add(DesktopClubTab.TRANSFERS to (if (arabic) "الانتقالات" else "Transfers"))
                }
                tabs.forEach { (t, label) ->
                    val sel = tab == t
                    Surface(
                        shape = Pill,
                        color = if (sel) Lime else PanelAlt,
                        border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.1f)),
                        modifier = Modifier.clickable { tab = t }
                    ) {
                        Text(
                            label,
                            color = if (sel) Navy else Muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        when (tab) {
            DesktopClubTab.MATCHES -> {
                if (data.upcomingMatches.isNotEmpty()) {
                    item(key = "cl_up_hdr") { DesktopSectionHeader(if (arabic) "المباريات القادمة" else "Upcoming Fixtures", data.upcomingMatches.size) }
                    items(data.upcomingMatches.take(12), key = { "cup_${it.eventId}" }) { ev ->
                        DesktopEventMiniRow(ev, arabic, onInspectMatch)
                    }
                }
                if (data.recentMatches.isNotEmpty()) {
                    item(key = "cl_rec_hdr") { DesktopSectionHeader(if (arabic) "آخر النتائج" else "Recent Results", data.recentMatches.size) }
                    items(data.recentMatches.take(14), key = { "crec_${it.eventId}" }) { ev ->
                        DesktopEventMiniRow(ev, arabic, onInspectMatch)
                    }
                }
            }

            DesktopClubTab.SQUAD -> {
                val groups = listOf(
                    "G" to (if (arabic) "حراس المرمى" else "Goalkeepers"),
                    "D" to (if (arabic) "المدافعون" else "Defenders"),
                    "M" to (if (arabic) "خط الوسط" else "Midfielders"),
                    "F" to (if (arabic) "المهاجمون" else "Forwards")
                )
                groups.forEach { (posCode, groupTitle) ->
                    val members = data.squad.filter { (it.position?.uppercase(Locale.ROOT)?.take(1) ?: "M") == posCode }
                    if (members.isNotEmpty()) {
                        item(key = "sq_hdr_$posCode") { DesktopSectionHeader(groupTitle, members.size) }
                        items(members.chunked(2), key = { r -> "sq_${posCode}_${r.first().id}" }) { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { member ->
                                    Surface(
                                        shape = RoundedCornerShape(13.dp),
                                        color = PanelAlt,
                                        border = BorderStroke(1.dp, White.copy(alpha = 0.07f)),
                                        modifier = Modifier.weight(1f).clickable {
                                            onPush(ExploreDestination.Player(member.id))
                                        }
                                    ) {
                                        Row(
                                            Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            DesktopPlayerPortrait(
                                                member.photoUrl,
                                                member.name,
                                                42.dp,
                                                badgeText = member.jerseyNumber ?: posCode
                                            )
                                            Column(Modifier.weight(1f)) {
                                                DesktopLabel(member.displayName(arabic), 13, White, FontWeight.Bold)
                                                val sub = listOfNotNull(
                                                    member.countryName,
                                                    member.ageYears()?.let { if (arabic) "$it سنة" else "${it}y" }
                                                ).joinToString(" · ")
                                                DesktopLabel(sub, 11, Muted)
                                            }
                                            member.formattedMarketValue()?.let { mv ->
                                                DesktopBadgePill(mv, highlighted = true, accent = Lime)
                                            }
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            DesktopClubTab.STANDINGS -> {
                data.standings.forEachIndexed { idx, table ->
                    item(key = "cl_st_$idx") {
                        DesktopInteractiveStandingsTable(table, highlightTeamId = teamId, arabic = arabic) { tid ->
                            if (tid != teamId) onPush(ExploreDestination.Club(tid))
                        }
                    }
                }
            }

            DesktopClubTab.TRANSFERS -> {
                items(data.transfers.take(30), key = { "tr_${it.id}" }) { tr ->
                    DesktopTransferRow(tr, arabic, onPush)
                }
            }
        }
    }
}

@Composable
private fun DesktopPlayerPane(
    playerId: Long,
    arabic: Boolean,
    onPush: (ExploreDestination) -> Unit,
    onInspectMatch: (SofascoreEvent) -> Unit
) {
    var profile by remember(playerId) { mutableStateOf<SofascorePlayerProfile?>(null) }
    var loading by remember(playerId) { mutableStateOf(true) }
    var tab by remember(playerId) { mutableStateOf(DesktopPlayerTab.ATTRIBUTES) }

    LaunchedEffect(playerId) {
        loading = true
        profile = SofascoreClient.getPlayerProfile(playerId)
        val p = profile
        if (p != null && p.attributes == null && tab == DesktopPlayerTab.ATTRIBUTES) {
            tab = if (p.seasonStats.isNotEmpty()) DesktopPlayerTab.STATS else DesktopPlayerTab.MATCHES
        }
        loading = false
    }

    if (loading && profile == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Lime)
        }
        return
    }
    val data = profile ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            DesktopLabel(if (arabic) "تعذر تحميل ملف اللاعب" else "Could not load player profile", 14, Muted)
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 18.dp)
    ) {
        item(key = "pl_hero") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(PanelAlt)
                    .border(1.dp, White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        DesktopPlayerPortrait(
                            data.photoUrl,
                            data.name,
                            66.dp,
                            badgeText = data.jerseyNumber?.let { "#$it" } ?: data.position
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            DesktopLabel(data.displayName(arabic), 21, White, FontWeight.Black)
                            val pTeamId = data.teamId
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (pTeamId != null && pTeamId > 0L) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.clickable { onPush(ExploreDestination.Club(pTeamId)) }
                                    ) {
                                        DesktopTeamCrest(data.teamBadgeUrl, (pTeamId % 28).toInt() + 2, data.teamName.orEmpty(), 20.dp)
                                        DesktopLabel(data.displayTeam(arabic).orEmpty(), 13, Lime, FontWeight.Bold)
                                    }
                                }
                                data.localizedPosition(arabic)?.let { pos ->
                                    DesktopLabel("·  $pos", 12, Muted)
                                }
                            }
                        }
                    }

                    data.formattedMarketValue()?.let { mv ->
                        Column(horizontalAlignment = Alignment.End) {
                            DesktopLabel(if (arabic) "القيمة السوقية" else "Market Value", 11, Muted)
                            DesktopLabel(mv, 18, Lime, FontWeight.Black)
                        }
                    }
                }

                val tiles = listOfNotNull(
                    data.countryName?.let { (if (arabic) "الجنسية" else "Nationality") to it },
                    data.ageYears()?.let { (if (arabic) "العمر" else "Age") to (if (arabic) "$it سنة" else "$it yrs") },
                    data.heightCm?.let { (if (arabic) "الطول" else "Height") to "$it cm" },
                    data.localizedFoot(arabic)?.let { (if (arabic) "القدم" else "Preferred Foot") to it }
                )
                if (tiles.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        tiles.forEach { (k, v) ->
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Navy.copy(alpha = 0.55f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                DesktopLabel(k, 10, Dim)
                                DesktopLabel(v, 13, White, FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        item(key = "pl_tabs") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tabs = buildList {
                    if (data.attributes != null) add(DesktopPlayerTab.ATTRIBUTES to (if (arabic) "القدرات" else "Attributes"))
                    if (data.seasonStats.isNotEmpty()) add(DesktopPlayerTab.STATS to (if (arabic) "إحصائيات المسيرة" else "Career Stats"))
                    if (data.recentMatches.isNotEmpty()) add(DesktopPlayerTab.MATCHES to (if (arabic) "آخر المباريات" else "Recent Matches"))
                    if (data.transfers.isNotEmpty()) add(DesktopPlayerTab.TRANSFERS to (if (arabic) "الانتقالات" else "Transfers"))
                }
                tabs.forEach { (t, label) ->
                    val sel = tab == t
                    Surface(
                        shape = Pill,
                        color = if (sel) Lime else PanelAlt,
                        border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.1f)),
                        modifier = Modifier.clickable { tab = t }
                    ) {
                        Text(
                            label,
                            color = if (sel) Navy else Muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        when (tab) {
            DesktopPlayerTab.ATTRIBUTES -> {
                data.attributes?.let { attr ->
                    item(key = "radar_card") {
                        DesktopPlayerRadarCard(attr, isGoalkeeper = data.position?.uppercase(Locale.ROOT) == "G", arabic = arabic)
                    }
                }
            }

            DesktopPlayerTab.STATS -> {
                itemsIndexed(data.seasonStats, key = { idx, s -> "${idx}_${s.uniqueTournamentId}_${s.seasonId}" }) { _, st ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(PanelAlt)
                            .clickable {
                                if (st.uniqueTournamentId > 0L) {
                                    onPush(ExploreDestination.Tournament(st.uniqueTournamentId, st.seasonId.takeIf { it > 0L }))
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        DesktopTeamCrest(st.tournamentLogoUrl, 0, st.tournamentName, 34.dp)
                        Column(Modifier.weight(1f)) {
                            DesktopLabel("${st.displayTournament(arabic)}  ·  ${st.seasonYear}", 13, White, FontWeight.Bold)
                            DesktopLabel(st.displayTeam(arabic).orEmpty(), 11, Muted)
                        }
                        DesktopStatChip(if (arabic) "مب" else "Apps", "${st.appearances}")
                        DesktopStatChip(if (arabic) "أهداف" else "G", "${st.goals}", Lime)
                        DesktopStatChip(if (arabic) "صناعة" else "A", "${st.assists}", SkyBlue)
                        st.rating?.let { r ->
                            DesktopBadgePill(String.format(Locale.US, "%.2f", r), highlighted = true, accent = Emerald)
                        }
                    }
                }
            }

            DesktopPlayerTab.MATCHES -> {
                items(data.recentMatches, key = { "pm_${it.event.eventId}" }) { pm ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(PanelAlt)
                            .clickable { onInspectMatch(pm.event) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(Modifier.weight(1f)) {
                            DesktopEventMiniContent(pm.event, arabic)
                        }
                        if (pm.goals > 0) DesktopBadgePill("⚽ ${pm.goals}", highlighted = true, accent = Lime)
                        if (pm.assists > 0) DesktopBadgePill("🎯 ${pm.assists}", highlighted = true, accent = SkyBlue)
                        pm.rating?.let { r ->
                            val rc = when {
                                r >= 8.0 -> SkyBlue
                                r >= 7.0 -> Emerald
                                r >= 6.5 -> Gold
                                else -> Coral
                            }
                            DesktopBadgePill(String.format(Locale.US, "%.1f", r), highlighted = true, accent = rc)
                        }
                    }
                }
            }

            DesktopPlayerTab.TRANSFERS -> {
                itemsIndexed(data.transfers, key = { idx, tr -> "ptr_${idx}_${tr.id}" }) { _, tr ->
                    DesktopTransferRow(tr, arabic, onPush)
                }
            }
        }
    }
}

@Composable
private fun DesktopStatChip(label: String, value: String, valueColor: Color = White) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(min = 42.dp)) {
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.Black)
        Text(label, color = Dim, fontSize = 10.sp)
    }
}

@Composable
private fun DesktopPlayerRadarCard(attr: SofascorePlayerAttributes, isGoalkeeper: Boolean, arabic: Boolean) {
    val staminaVal = attr.stamina ?: ((attr.tactical + attr.defending) / 2)
    val axes = if (isGoalkeeper) {
        listOf(
            (if (arabic) "التصديات" else "Saves") to attr.attacking,
            (if (arabic) "الكرات الهوائية" else "Aerial") to attr.technical,
            (if (arabic) "التوقع" else "Anticipation") to attr.tactical,
            (if (arabic) "رد الفعل" else "Reflexes") to attr.defending,
            (if (arabic) "التوزيع" else "Distribution") to attr.creativity,
            (if (arabic) "التمركز" else "Positioning") to staminaVal
        )
    } else {
        listOf(
            (if (arabic) "التسديد" else "Shooting") to attr.attacking,
            (if (arabic) "المراوغة" else "Dribbling") to attr.technical,
            (if (arabic) "التمرير" else "Passing") to attr.creativity,
            (if (arabic) "الحدة التكتيكية" else "Intensity") to attr.tactical,
            (if (arabic) "الدفاع" else "Defending") to attr.defending,
            (if (arabic) "اللياقة" else "Stamina") to staminaVal
        )
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(PanelAlt)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(18.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val rMax = minOf(cx, cy)

                for (ring in listOf(0.33f, 0.66f, 1f)) {
                    val p = Path()
                    for (i in 0 until 6) {
                        val angle = -PI / 2.0 + i * (2.0 * PI / 6.0)
                        val x = cx + (rMax * ring * cos(angle)).toFloat()
                        val y = cy + (rMax * ring * sin(angle)).toFloat()
                        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                    }
                    p.close()
                    drawPath(p, White.copy(alpha = 0.10f), style = Stroke(1f))
                }

                val poly = Path()
                axes.forEachIndexed { i, (_, score) ->
                    val frac = (score.coerceIn(15, 99) / 100f)
                    val angle = -PI / 2.0 + i * (2.0 * PI / 6.0)
                    val x = cx + (rMax * frac * cos(angle)).toFloat()
                    val y = cy + (rMax * frac * sin(angle)).toFloat()
                    if (i == 0) poly.moveTo(x, y) else poly.lineTo(x, y)
                }
                poly.close()
                drawPath(poly, Lime.copy(alpha = 0.25f))
                drawPath(poly, Lime, style = Stroke(2.4f))
            }
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            axes.forEach { (name, score) ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        DesktopLabel(name, 12, Muted, FontWeight.SemiBold)
                        DesktopLabel("$score", 13, Lime, FontWeight.Black)
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(Pill)
                            .background(White.copy(alpha = 0.08f))
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth((score.coerceIn(0, 100)) / 100f)
                                .fillMaxHeight()
                                .clip(Pill)
                                .background(Lime)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopInteractiveStandingsTable(
    table: SofascoreStandingsTable,
    highlightTeamId: Long,
    arabic: Boolean,
    onSelectClub: (Long) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PanelAlt)
            .padding(vertical = 8.dp)
    ) {
        val title = (if (arabic) table.nameAr else table.name)?.takeIf { it.isNotBlank() }
        if (title != null) {
            DesktopLabel(title, 13, Lime, FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
            Text("#", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
            Text(if (arabic) "الفريق" else "Club", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (arabic) "ل" else "P", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
            Text(if (arabic) "ف" else "W", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
            Text(if (arabic) "ت" else "D", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
            Text(if (arabic) "خ" else "L", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
            Text(if (arabic) "ف.أ" else "GD", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(42.dp), textAlign = TextAlign.Center)
            Text(if (arabic) "نقاط" else "PTS", color = Lime, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(40.dp), textAlign = TextAlign.Center)
        }
        table.rows.forEach { row ->
            val hl = highlightTeamId > 0L && row.teamId == highlightTeamId
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(if (hl) Lime.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(enabled = row.teamId > 0L) { onSelectClub(row.teamId) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${row.position}", color = if (hl) Lime else Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopTeamCrest(row.teamBadgeUrl, row.position + 1, row.teamName, 22.dp)
                    Text(
                        row.teamDisplay(arabic),
                        color = if (hl) Lime else White,
                        fontSize = 12.sp,
                        fontWeight = if (hl) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("${row.played}", color = Muted, fontSize = 12.sp, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
                Text("${row.wins}", color = Muted, fontSize = 12.sp, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
                Text("${row.draws}", color = Muted, fontSize = 12.sp, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
                Text("${row.losses}", color = Muted, fontSize = 12.sp, modifier = Modifier.width(32.dp), textAlign = TextAlign.Center)
                Text(row.goalDiff, color = Muted, fontSize = 12.sp, modifier = Modifier.width(42.dp), textAlign = TextAlign.Center)
                Text("${row.points}", color = if (hl) Lime else White, fontSize = 12.sp, fontWeight = FontWeight.Black, modifier = Modifier.width(40.dp), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun DesktopEventMiniRow(
    ev: SofascoreEvent,
    arabic: Boolean,
    onClick: (SofascoreEvent) -> Unit
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(PanelAlt)
            .clickable { onClick(ev) }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        DesktopEventMiniContent(ev, arabic)
    }
}

@Composable
private fun DesktopEventMiniContent(ev: SofascoreEvent, arabic: Boolean) {
    val dateFmt = remember { SimpleDateFormat("d MMM · HH:mm", Locale.ENGLISH) }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.width(96.dp)) {
            val koMs = ev.kickoffUtc
            DesktopLabel(
                if (ev.live) ev.clockBadgeText(arabic)
                else if (ev.finished) (if (arabic) "انتهت" else "FT")
                else if (koMs != null) dateFmt.format(Date(koMs)) else "—",
                11,
                if (ev.live) Coral else Muted,
                FontWeight.Bold
            )
            DesktopLabel(ev.tournamentDisplay(arabic), 10, Dim)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    DesktopLabel(ev.homeDisplay(arabic, short = true), 13, White, FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    DesktopTeamCrest(ev.homeBadgeUrl, (ev.homeId % 28).toInt() + 2, ev.homeName, 24.dp)
                }
                val scoreTxt = if (ev.homeScore != null && ev.awayScore != null) {
                    "  ${ev.homeScore} – ${ev.awayScore}  "
                } else {
                    "  vs  "
                }
                DesktopLabel(scoreTxt, 14, if (ev.live) Coral else Lime, FontWeight.Black)
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start
                ) {
                    DesktopTeamCrest(ev.awayBadgeUrl, (ev.awayId % 28).toInt() + 2, ev.awayName, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    DesktopLabel(ev.awayDisplay(arabic, short = true), 13, White, FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun DesktopTransferRow(
    tr: SofascoreTransferItem,
    arabic: Boolean,
    onPush: (ExploreDestination) -> Unit
) {
    val fmt = remember { SimpleDateFormat("MMM yyyy", Locale.ENGLISH) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(PanelAlt)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            val playerName = tr.displayPlayer(arabic)
            val pid = tr.playerId
            if (pid != null && pid > 0L && playerName.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { onPush(ExploreDestination.Player(pid)) }
                ) {
                    DesktopPlayerPortrait("$SOFASCORE_IMAGE_BASE/player/$pid/image", playerName, 34.dp)
                    DesktopLabel(playerName, 13, White, FontWeight.Bold)
                }
            }
            val fromName = tr.displayFrom(arabic)
            val toName = tr.displayTo(arabic)
            val fromId = tr.fromTeamId
            val toId = tr.toTeamId
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (fromName.isNotBlank()) {
                    DesktopLabel(
                        fromName,
                        12,
                        Muted,
                        modifier = if (fromId != null && fromId > 0L) {
                            Modifier.clickable { onPush(ExploreDestination.Club(fromId)) }
                        } else Modifier
                    )
                }
                DesktopLabel("→", 12, Lime, FontWeight.Bold)
                if (toName.isNotBlank()) {
                    DesktopLabel(
                        toName,
                        12,
                        White,
                        FontWeight.SemiBold,
                        modifier = if (toId != null && toId > 0L) {
                            Modifier.clickable { onPush(ExploreDestination.Club(toId)) }
                        } else Modifier
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tr.transferDateSec?.let { sec ->
                DesktopLabel(fmt.format(Date(sec * 1_000L)), 11, Dim)
            }
            tr.feeText?.takeIf { it.isNotBlank() }?.let { fee ->
                DesktopBadgePill(fee, highlighted = true, accent = Gold)
            }
        }
    }
}
