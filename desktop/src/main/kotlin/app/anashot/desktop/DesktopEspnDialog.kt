package app.anashot.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.anashot.*
import java.util.Locale

private val SkyAccent = Color(0xFF38BDF8)
private val EmeraldGood = Color(0xFF34D399)

private enum class DesktopCenterTab { OVERVIEW, LINEUPS, STATS, STANDINGS }

@Composable
internal fun DesktopEspnDialog(
    fixture: Fixture,
    sofascoreEvent: SofascoreEvent? = null,
    matchedEvent: EspnScoreboardEvent? = null,
    arabic: Boolean,
    onFindReplay: (() -> Unit)? = null,
    onExplore: ((ExploreDestination) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val targetKey = remember(fixture.key, sofascoreEvent?.eventId, matchedEvent?.eventId) {
        "${fixture.key}:${sofascoreEvent?.eventId ?: 0L}:${matchedEvent?.eventId.orEmpty()}"
    }
    var detail by remember(targetKey) { mutableStateOf<SofascoreMatchDetail?>(null) }
    var loading by remember(targetKey) { mutableStateOf(true) }
    var reloadNonce by remember(targetKey) { mutableStateOf(0) }
    var selectedTab by remember(targetKey) { mutableStateOf<DesktopCenterTab?>(null) }
    var selectedPeriod by remember(targetKey) { mutableStateOf("ALL") }

    LaunchedEffect(targetKey, reloadNonce) {
        if (detail == null) loading = true
        val fetched = SofascoreClient.getMatchDetail(
            fixture = fixture,
            matchedEvent = sofascoreEvent,
            espnFallback = matchedEvent,
            force = reloadNonce > 0
        )
        if (fetched != null) detail = fetched
        loading = false
    }

    val ev = detail?.event ?: sofascoreEvent
    val availableTabs = remember(detail, loading) {
        val d = detail
        if (d == null) emptyList()
        else buildList {
            if (d.incidents.isNotEmpty() || d.bestPlayers != null || ev?.venueDisplay(arabic) != null || d.broadcastChannels.isNotEmpty()) {
                add(DesktopCenterTab.OVERVIEW)
            }
            if (d.lineups != null) add(DesktopCenterTab.LINEUPS)
            if (d.statPeriods.isNotEmpty()) add(DesktopCenterTab.STATS)
            if (d.standings.isNotEmpty()) add(DesktopCenterTab.STANDINGS)
            if (isEmpty()) add(DesktopCenterTab.OVERVIEW)
        }
    }
    val activeTab = remember(selectedTab, availableTabs, detail) {
        when {
            selectedTab != null && selectedTab in availableTabs -> selectedTab!!
            detail != null && detail!!.incidents.isEmpty() && DesktopCenterTab.LINEUPS in availableTabs -> DesktopCenterTab.LINEUPS
            else -> availableTabs.firstOrNull() ?: DesktopCenterTab.OVERVIEW
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.74f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 580.dp, max = 820.dp)
                .heightIn(max = 720.dp)
                .padding(24.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(22.dp),
            color = Panel,
            border = BorderStroke(1.dp, White.copy(alpha = 0.12f))
        ) {
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                // Header
                val isLive = ev?.live ?: (matchedEvent?.live == true) || fixture.live
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DesktopLabel(
                            if (arabic) "مركز المباراة" else "Match Center",
                            18,
                            White,
                            FontWeight.Bold
                        )
                        if (detail != null && !detail!!.fromEspnFallback) {
                            DesktopBadgePill("Sofascore", highlighted = true)
                        }
                        if (isLive) {
                            Row(
                                Modifier
                                    .clip(Pill)
                                    .background(Coral.copy(alpha = 0.16f))
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                DesktopPulsingDot(Coral, 6.dp)
                                DesktopLabel(
                                    ev?.clockBadgeText(arabic)
                                        ?: matchedEvent?.minute?.let { "$it'" }
                                        ?: (if (arabic) "مباشر" else "LIVE"),
                                    11,
                                    Coral,
                                    FontWeight.Bold
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val isFinished = ev?.finished == true || fixture.match.status == app.anashot.api.Status.FINISHED
                        if (onFindReplay != null && isFinished) {
                            Surface(
                                shape = Pill,
                                color = Lime.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, Lime.copy(alpha = 0.45f)),
                                modifier = Modifier.clickable(onClick = onFindReplay)
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(DesktopIcons.Replays, contentDescription = null, tint = Lime, modifier = Modifier.size(15.dp))
                                    DesktopLabel(if (arabic) "إعادة المباراة" else "Full Replay", 12, Lime, FontWeight.Bold)
                                }
                            }
                        }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(White.copy(alpha = 0.08f))
                                .clickable { reloadNonce++ },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Muted, modifier = Modifier.size(18.dp))
                        }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(White.copy(alpha = 0.08f))
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = White, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Scoreboard Banner
                val homeScore = ev?.homeScore ?: matchedEvent?.homeScore ?: fixture.match.home.goals
                val awayScore = ev?.awayScore ?: matchedEvent?.awayScore ?: fixture.match.away.goals
                val homeLogo = fixture.homeLogo ?: ev?.homeBadgeUrl
                val awayLogo = fixture.awayLogo ?: ev?.awayBadgeUrl
                val homeName = ev?.homeDisplay(arabic) ?: fixture.home(arabic)
                val awayName = ev?.awayDisplay(arabic) ?: fixture.away(arabic)

                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(PanelAlt)
                            .border(1.dp, White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            Modifier
                                .weight(1f)
                                .then(
                                    if (onExplore != null && (ev?.homeId ?: 0L) > 0L) {
                                        Modifier.clickable { onExplore(ExploreDestination.Club(ev!!.homeId)) }
                                    } else Modifier
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            DesktopTeamCrest(homeLogo, fixture.homeMark, homeName, 46.dp)
                            Spacer(Modifier.height(6.dp))
                            DesktopLabel(homeName, 13, White, FontWeight.Bold, lines = 2, center = true)
                        }
                        Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val scoreText = if (homeScore != null && awayScore != null) {
                                "\u200E$homeScore\u200E – \u200E$awayScore\u200E"
                            } else {
                                if (arabic) "ضد" else "VS"
                            }
                            DesktopLabel(scoreText, 28, White, FontWeight.Black)
                            val sub = listOfNotNull(
                                (ev?.tournamentDisplay(arabic) ?: fixture.league(arabic)).takeIf { it.isNotBlank() },
                                ev?.roundDisplay(arabic)
                            ).joinToString(" · ")
                            if (sub.isNotBlank()) {
                                Spacer(Modifier.height(3.dp))
                                DesktopLabel(
                                    sub,
                                    11,
                                    if (onExplore != null && (ev?.uniqueTournamentId ?: 0L) > 0L) Lime else Muted,
                                    FontWeight.Medium,
                                    modifier = if (onExplore != null && (ev?.uniqueTournamentId ?: 0L) > 0L) {
                                        Modifier.clickable {
                                            onExplore(ExploreDestination.Tournament(ev!!.uniqueTournamentId!!, ev.seasonId))
                                        }
                                    } else Modifier
                                )
                            }
                        }
                        Column(
                            Modifier
                                .weight(1f)
                                .then(
                                    if (onExplore != null && (ev?.awayId ?: 0L) > 0L) {
                                        Modifier.clickable { onExplore(ExploreDestination.Club(ev!!.awayId)) }
                                    } else Modifier
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            DesktopTeamCrest(awayLogo, fixture.awayMark, awayName, 46.dp)
                            Spacer(Modifier.height(6.dp))
                            DesktopLabel(awayName, 13, White, FontWeight.Bold, lines = 2, center = true)
                        }
                    }
                }

                if (availableTabs.size > 1) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableTabs.forEach { tab ->
                            val sel = tab == activeTab
                            val title = when (tab) {
                                DesktopCenterTab.OVERVIEW -> if (arabic) "الأحداث" else "Summary"
                                DesktopCenterTab.LINEUPS -> if (arabic) "التشكيلة" else "Lineups"
                                DesktopCenterTab.STATS -> if (arabic) "الإحصائيات" else "Stats"
                                DesktopCenterTab.STANDINGS -> if (arabic) "الترتيب" else "Table"
                            }
                            Surface(
                                shape = Pill,
                                color = if (sel) Lime else PanelAlt,
                                border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.1f)),
                                modifier = Modifier.clickable { selectedTab = tab }
                            ) {
                                Text(
                                    title,
                                    color = if (sel) Navy else Muted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Body
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when {
                        loading && detail == null -> {
                            Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Lime, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                            }
                        }
                        detail == null || !detail!!.hasAnyContent -> {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(PanelAlt.copy(alpha = 0.6f))
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                DesktopLabel(
                                    if (arabic) "ستتوفر التشكيلة والإحصائيات مع اقتراب انطلاق المباراة."
                                    else "Lineups and detailed match statistics appear closer to kickoff.",
                                    13,
                                    Muted,
                                    center = true,
                                    lines = 2
                                )
                            }
                        }
                        else -> {
                            val data = detail!!
                            when (activeTab) {
                                DesktopCenterTab.OVERVIEW -> DesktopOverviewPane(fixture, ev, data, arabic, onExplore)
                                DesktopCenterTab.LINEUPS -> data.lineups?.let { lu ->
                                    DesktopLineupsPane(fixture, ev, lu, arabic, onExplore)
                                }
                                DesktopCenterTab.STATS -> DesktopStatsPane(
                                    periods = data.statPeriods,
                                    selectedPeriod = selectedPeriod,
                                    onSelectPeriod = { selectedPeriod = it },
                                    arabic = arabic
                                )
                                DesktopCenterTab.STANDINGS -> DesktopStandingsPane(fixture, ev, data.standings, arabic, onExplore)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopOverviewPane(
    fixture: Fixture,
    ev: SofascoreEvent?,
    detail: SofascoreMatchDetail,
    arabic: Boolean,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    detail.bestPlayers?.playerOfTheMatch?.let { potm ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(PanelAlt)
                .border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .then(
                    if (onExplore != null && potm.player.id > 0L) {
                        Modifier.clickable { onExplore(ExploreDestination.Player(potm.player.id)) }
                    } else Modifier
                )
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DesktopPlayerPortrait(potm.player.photoUrl, potm.player.name, 40.dp)
                Icon(Icons.Rounded.Star, contentDescription = null, tint = Gold, modifier = Modifier.size(18.dp))
                Column {
                    DesktopLabel(if (arabic) "رجل المباراة" else "Player of the Match", 11, Gold, FontWeight.Bold)
                    DesktopLabel(potm.player.displayName(arabic), 14, White, FontWeight.Bold)
                }
            }
            DesktopBadgePill(potm.rating, highlighted = true, accent = Gold)
        }
    }

    val timeline = remember(detail.incidents) { detail.incidents.reversed() }
    if (timeline.isNotEmpty()) {
        DesktopLabel(if (arabic) "أحداث المباراة" else "Match Timeline", 13, Lime, FontWeight.Bold)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            timeline.forEach { inc ->
                DesktopIncidentRow(inc, fixture, ev, arabic)
            }
        }
    }

    val venue = ev?.venueDisplay(arabic)
    val tvList = detail.broadcastChannels
    if (venue != null || tvList.isNotEmpty()) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(PanelAlt.copy(alpha = 0.65f))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (venue != null) {
                DesktopLabel((if (arabic) "الملعب: " else "Stadium: ") + venue, 12, Muted)
            }
            if (tvList.isNotEmpty()) {
                DesktopLabel((if (arabic) "القنوات الناقلة: " else "TV Broadcast: ") + tvList.take(5).joinToString(" · "), 12, Muted)
            }
        }
    }
}

@Composable
private fun DesktopIncidentRow(
    inc: SofascoreIncident,
    fixture: Fixture,
    ev: SofascoreEvent?,
    arabic: Boolean
) {
    if (inc.kind == SofascoreIncidentKind.PERIOD) {
        val txt = buildString {
            append(inc.periodText ?: "")
            if (inc.homeScore != null && inc.awayScore != null) append("  ·  ${inc.homeScore} – ${inc.awayScore}")
        }
        Box(
            Modifier
                .fillMaxWidth()
                .clip(Pill)
                .background(White.copy(alpha = 0.06f))
                .padding(vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            DesktopLabel(txt, 11, Lime, FontWeight.Bold, center = true)
        }
        return
    }
    if (inc.kind == SofascoreIncidentKind.INJURY_TIME) return

    val icon = when (inc.kind) {
        SofascoreIncidentKind.GOAL -> "⚽"
        SofascoreIncidentKind.PENALTY_GOAL -> "⚽ (P)"
        SofascoreIncidentKind.OWN_GOAL -> "⚽ (OG)"
        SofascoreIncidentKind.PENALTY_MISSED -> "✖ (P)"
        SofascoreIncidentKind.YELLOW_CARD -> "🟨"
        SofascoreIncidentKind.YELLOW_RED_CARD -> "🟨🟥"
        SofascoreIncidentKind.RED_CARD -> "🟥"
        SofascoreIncidentKind.SUBSTITUTION -> "⇄"
        SofascoreIncidentKind.VAR_DECISION -> "VAR"
        else -> "•"
    }
    val accent = if (inc.isHome) Lime else SkyAccent
    val teamName = if (inc.isHome) {
        ev?.homeDisplay(arabic, short = true) ?: fixture.home(arabic)
    } else {
        ev?.awayDisplay(arabic, short = true) ?: fixture.away(arabic)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(PanelAlt.copy(alpha = 0.7f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            inc.minuteLabel(),
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(44.dp)
        )
        Text(icon, color = White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Column(Modifier.weight(1f)) {
            val mainLine = when (inc.kind) {
                SofascoreIncidentKind.SUBSTITUTION ->
                    "▲ ${inc.playerIn?.displayName(arabic).orEmpty()}   ▼ ${inc.playerOut?.displayName(arabic).orEmpty()}"
                SofascoreIncidentKind.VAR_DECISION ->
                    (inc.localizedReason(arabic) ?: "VAR") + (inc.player?.let { " · ${it.displayName(arabic)}" } ?: "")
                else -> inc.player?.displayName(arabic).orEmpty()
            }
            Text(
                mainLine,
                color = White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val sub = listOfNotNull(
                inc.assist?.let { (if (arabic) "صناعة: " else "Assist: ") + it.displayName(arabic, short = true) },
                inc.localizedReason(arabic)?.takeIf { inc.kind != SofascoreIncidentKind.VAR_DECISION },
                inc.xg?.let { String.format(Locale.US, "%.2f xG", it) }
            ).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(sub, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            teamName,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun DesktopLineupsPane(
    fixture: Fixture,
    ev: SofascoreEvent?,
    lineups: SofascoreLineups,
    arabic: Boolean,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    val homeTitle = (ev?.homeDisplay(arabic, short = true) ?: fixture.home(arabic)) +
        (lineups.home.formation?.let { " ($it)" } ?: "")
    val awayTitle = (ev?.awayDisplay(arabic, short = true) ?: fixture.away(arabic)) +
        (lineups.away.formation?.let { " ($it)" } ?: "")

    DesktopBadgePill(
        if (lineups.confirmed) (if (arabic) "تشكيلة رسمية" else "Confirmed Lineups")
        else (if (arabic) "تشكيلة متوقعة" else "Predicted Lineups"),
        highlighted = true,
        accent = if (lineups.confirmed) Lime else Gold
    )

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DesktopSquadColumn(homeTitle, lineups.home.starters, Lime, arabic, Modifier.weight(1f), onExplore)
        DesktopSquadColumn(awayTitle, lineups.away.starters, SkyAccent, arabic, Modifier.weight(1f), onExplore)
    }

    if (lineups.home.substitutes.isNotEmpty() || lineups.away.substitutes.isNotEmpty()) {
        DesktopLabel(if (arabic) "البدلاء" else "Substitutes", 13, Lime, FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DesktopSquadColumn(ev?.homeDisplay(arabic, short = true) ?: fixture.home(arabic), lineups.home.substitutes, Lime, arabic, Modifier.weight(1f), onExplore)
            DesktopSquadColumn(ev?.awayDisplay(arabic, short = true) ?: fixture.away(arabic), lineups.away.substitutes, SkyAccent, arabic, Modifier.weight(1f), onExplore)
        }
    }
}

@Composable
private fun DesktopSquadColumn(
    title: String,
    players: List<SofascoreLineupPlayer>,
    accent: Color,
    arabic: Boolean,
    modifier: Modifier = Modifier,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(PanelAlt)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        DesktopLabel(title, 12, accent, FontWeight.Bold)
        players.forEach { lp ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (onExplore != null && lp.player.id > 0L) {
                            Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                onExplore(ExploreDestination.Player(lp.player.id))
                            }
                        } else Modifier
                    )
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DesktopPlayerPortrait(
                    imageUrl = lp.player.photoUrl,
                    name = lp.player.name,
                    diameter = 30.dp,
                    badgeText = lp.numberLabel.takeIf { it != "—" }
                )
                Text(
                    lp.player.displayName(arabic) + (if (lp.captain) " (C)" else ""),
                    color = White,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                lp.rating?.let { r ->
                    val rc = when {
                        r >= 8.0 -> SkyAccent
                        r >= 7.0 -> EmeraldGood
                        r >= 6.5 -> Gold
                        else -> Coral
                    }
                    DesktopBadgePill(String.format(Locale.US, "%.1f", r), highlighted = true, accent = rc)
                }
            }
        }
    }
}

@Composable
private fun DesktopStatsPane(
    periods: List<SofascoreStatPeriod>,
    selectedPeriod: String,
    onSelectPeriod: (String) -> Unit,
    arabic: Boolean
) {
    val active = periods.firstOrNull { it.period == selectedPeriod } ?: periods.firstOrNull() ?: return
    if (periods.size > 1) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            periods.forEach { p ->
                val sel = p.period == active.period
                Surface(
                    shape = Pill,
                    color = if (sel) Lime.copy(alpha = 0.2f) else PanelAlt,
                    border = BorderStroke(1.dp, if (sel) Lime else White.copy(alpha = 0.08f)),
                    modifier = Modifier.clickable { onSelectPeriod(p.period) }
                ) {
                    Text(
                        if (arabic) p.labelAr else p.labelEn,
                        color = if (sel) Lime else Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }

    active.groups.forEach { grp ->
        DesktopLabel(if (arabic) grp.titleAr else grp.titleEn, 13, Lime, FontWeight.Bold)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(PanelAlt.copy(alpha = 0.7f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            grp.items.forEach { item ->
                val total = (item.homeValue + item.awayValue).takeIf { it > 0.0 } ?: 1.0
                val hFrac = if (item.homeValue == 0.0 && item.awayValue == 0.0) 0.5f
                else (item.homeValue / total).toFloat().coerceIn(0.05f, 0.95f)

                Column(Modifier.fillMaxWidth()) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(item.homeDisplay, color = if (item.homeLeads) Lime else White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(if (arabic) item.labelAr else item.labelEn, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(item.awayDisplay, color = if (item.awayLeads) SkyAccent else White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(Pill)
                                .background(White.copy(alpha = 0.08f))
                        ) {
                            Box(Modifier.weight(hFrac).fillMaxHeight().background(if (item.homeLeads) Lime else Lime.copy(alpha = 0.4f)))
                            Spacer(Modifier.width(2.dp))
                            Box(Modifier.weight(1f - hFrac).fillMaxHeight().background(if (item.awayLeads) SkyAccent else SkyAccent.copy(alpha = 0.4f)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopStandingsPane(
    fixture: Fixture,
    ev: SofascoreEvent?,
    tables: List<SofascoreStandingsTable>,
    arabic: Boolean,
    onExplore: ((ExploreDestination) -> Unit)? = null
) {
    val homeId = ev?.homeId ?: 0L
    val awayId = ev?.awayId ?: 0L
    val homeToken = normalizedToken(fixture.match.home.name)
    val awayToken = normalizedToken(fixture.match.away.name)
    tables.forEach { table ->
        DesktopLabel(
            (if (arabic) table.nameAr else table.name)?.ifBlank { null } ?: (if (arabic) "الترتيب" else "Standings"),
            13,
            Lime,
            FontWeight.Bold
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(PanelAlt)
                .padding(vertical = 8.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text("#", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                Text(if (arabic) "الفريق" else "Club", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(if (arabic) "ل" else "P", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(30.dp), textAlign = TextAlign.Center)
                Text(if (arabic) "ف.أ" else "GD", color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(40.dp), textAlign = TextAlign.Center)
                Text(if (arabic) "نقاط" else "PTS", color = Lime, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp), textAlign = TextAlign.Center)
            }
            table.rows.forEach { row ->
                val isHome = (homeId > 0L && row.teamId == homeId) ||
                    (homeId == 0L && homeToken.length >= 3 && normalizedToken(row.teamName) == homeToken)
                val isAway = (awayId > 0L && row.teamId == awayId) ||
                    (awayId == 0L && awayToken.length >= 3 && normalizedToken(row.teamName) == awayToken)
                val bg = when {
                    isHome -> Lime.copy(alpha = 0.14f)
                    isAway -> SkyAccent.copy(alpha = 0.14f)
                    else -> Color.Transparent
                }
                val accent = when {
                    isHome -> Lime
                    isAway -> SkyAccent
                    else -> White
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(bg)
                        .then(
                            if (onExplore != null && row.teamId > 0L) {
                                Modifier.clickable { onExplore(ExploreDestination.Club(row.teamId)) }
                            } else Modifier
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${row.position}", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DesktopTeamCrest(row.teamBadgeUrl, row.position + 1, row.teamName, 20.dp)
                        Text(row.teamDisplay(arabic), color = accent, fontSize = 12.sp, fontWeight = if (isHome || isAway) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text("${row.played}", color = Muted, fontSize = 12.sp, modifier = Modifier.width(30.dp), textAlign = TextAlign.Center)
                    Text(row.goalDiff, color = Muted, fontSize = 12.sp, modifier = Modifier.width(40.dp), textAlign = TextAlign.Center)
                    Text("${row.points}", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp), textAlign = TextAlign.Center)
                }
            }
        }
    }
}
