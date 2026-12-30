package app.anashot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val CardYellow = Color(0xFFF5C542)

@Composable
internal fun EspnMatchSheet(
    game: Fixture,
    espnEvent: EspnScoreboardEvent,
    onWatch: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val watchFocus = remember { FocusRequester() }
    var summary by remember(espnEvent.eventId) { mutableStateOf<EspnMatchSummary?>(null) }
    var loading by remember(espnEvent.eventId) { mutableStateOf(true) }

    LaunchedEffect(espnEvent.eventId) {
        loading = true
        summary = EspnClient.getMatchSummary(espnEvent.eventId)
        loading = false
    }

    val homeGoals = summary?.homeScore ?: espnEvent.homeScore ?: game.match.home.goals
    val awayGoals = summary?.awayScore ?: espnEvent.awayScore ?: game.match.away.goals
    val statusText = summary?.statusDetail?.ifBlank { null }
        ?: espnEvent.statusDetail.ifBlank { null }
        ?: if (game.live) tr("LIVE", "مباشر") else ""
    val isLive = summary?.live ?: espnEvent.live

    Sheet(tr("Match Center", "مركز المباراة"), onDismiss) {
        // Stadium Scoreboard Header
        val headerShape = RoundedCornerShape(18.dp)
        Box(
            Modifier
                .fillMaxWidth()
                .clip(headerShape)
                .border(1.dp, if (isLive) Coral.copy(alpha = 0.34f) else White.copy(alpha = 0.11f), headerShape)
        ) {
            MatchBackdrop(isLive = isLive)
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (game.league(ar).isNotBlank()) {
                    Label(game.league(ar), 11, Muted, FontWeight.Bold, center = true)
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            TeamCrest(game.homeLogo, game.homeMark, game.match.home.name, 48.dp)
                            Spacer(Modifier.height(6.dp))
                            Label(game.home(ar), 12, White, FontWeight.Bold, center = true, lines = 2)
                        }
                        Column(Modifier.weight(0.85f), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (statusText.isNotBlank()) {
                                Surface(
                                    shape = Pill,
                                    color = (if (isLive) Coral else Lime).copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, (if (isLive) Coral else Lime).copy(alpha = 0.42f))
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        if (isLive) PulsingDot(Coral, 6.dp)
                                        Label(
                                            statusText,
                                            10,
                                            if (isLive) Coral else Lime,
                                            FontWeight.Black,
                                            center = true
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                            val scoreLabel = if (homeGoals != null && awayGoals != null) {
                                "$homeGoals  –  $awayGoals"
                            } else {
                                "VS"
                            }
                            Label(scoreLabel, 28, White, FontWeight.Black, center = true)
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            TeamCrest(game.awayLogo, game.awayMark, game.match.away.name, 48.dp)
                            Spacer(Modifier.height(6.dp))
                            Label(game.away(ar), 12, White, FontWeight.Bold, center = true, lines = 2)
                        }
                    }
                }
            }
        }

        if (onWatch != null && game.broadcasts.isNotEmpty()) {
            Action(
                text = if (game.live) tr("Watch live", "شاهد البث المباشر") else tr("Open stream", "فتح البث"),
                modifier = Modifier.fillMaxWidth().focusRequester(watchFocus),
                primary = true,
                icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) },
                onClick = onWatch
            )
            if (tv) LaunchedEffect(Unit) { runCatching { watchFocus.requestFocus() } }
        }

        when {
            loading -> {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 26.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = Lime, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                }
            }
            summary == null -> {
                Label(
                    tr("Match details unavailable right now.", "تفاصيل المباراة غير متاحة حالياً."),
                    13,
                    Muted,
                    center = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                )
            }
            else -> {
                val data = summary!!
                val goals = data.events.filter {
                    it.kind == EspnEventKind.GOAL || it.kind == EspnEventKind.OWN_GOAL || it.kind == EspnEventKind.PENALTY
                }
                val cards = data.events.filter {
                    it.kind == EspnEventKind.YELLOW_CARD || it.kind == EspnEventKind.RED_CARD
                }

                // Goals & Assists Timeline
                Label(tr("Goals & assists", "الأهداف والتمريرات الحاسمة"), 12, Muted, FontWeight.Bold)
                if (goals.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, White.copy(alpha = 0.06f))
                    ) {
                        Label(
                            tr("No goals yet", "لا توجد أهداف حتى الآن"),
                            13,
                            Muted,
                            center = true,
                            modifier = Modifier.fillMaxWidth().padding(14.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            goals.forEachIndexed { idx, ev ->
                                if (idx > 0) {
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.06f)))
                                }
                                MatchEventRow(ev, game, ar)
                            }
                        }
                    }
                }

                // Cards section
                if (cards.isNotEmpty()) {
                    Label(tr("Discipline", "البطاقات"), 12, Muted, FontWeight.Bold)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            cards.forEachIndexed { idx, ev ->
                                if (idx > 0) {
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.06f)))
                                }
                                MatchEventRow(ev, game, ar)
                            }
                        }
                    }
                }

                // Head-to-Head Match Stats
                if (data.stats.isNotEmpty()) {
                    Label(tr("Match stats", "إحصائيات المباراة"), 12, Muted, FontWeight.Bold)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            // Legend row
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    Modifier.fillMaxWidth(),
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
                            Box(Modifier.fillMaxWidth().height(1.dp).background(White.copy(alpha = 0.06f)))
                            data.stats.forEach { row ->
                                StatComparisonRow(row, ar)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchEventRow(event: EspnMatchEvent, game: Fixture, ar: Boolean) {
    val teamLabel = if (event.isHome) game.home(ar) else game.away(ar)
    val teamAccent = if (event.isHome) Lime else Sky
    val badgeTag = when (event.kind) {
        EspnEventKind.OWN_GOAL -> " (OG)"
        EspnEventKind.PENALTY -> " (Pen)"
        else -> ""
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = Pill,
            color = White.copy(alpha = 0.07f),
            modifier = Modifier.widthIn(min = 42.dp)
        ) {
            Label(
                event.minute.ifBlank { "—" },
                11,
                White,
                FontWeight.Black,
                center = true,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
        when (event.kind) {
            EspnEventKind.GOAL, EspnEventKind.OWN_GOAL, EspnEventKind.PENALTY -> {
                Icon(
                    Icons.Default.SportsSoccer,
                    contentDescription = null,
                    tint = if (event.kind == EspnEventKind.OWN_GOAL) Coral else Lime,
                    modifier = Modifier.size(16.dp)
                )
            }
            EspnEventKind.YELLOW_CARD -> {
                Box(Modifier.size(width = 11.dp, height = 15.dp).clip(RoundedCornerShape(2.dp)).background(CardYellow))
            }
            EspnEventKind.RED_CARD -> {
                Box(Modifier.size(width = 11.dp, height = 15.dp).clip(RoundedCornerShape(2.dp)).background(Coral))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(event.playerName + badgeTag, 13, White, FontWeight.Bold)
            if (!event.assistName.isNullOrBlank()) {
                Label(
                    tr("Assist: ", "تمريرة حاسمة: ") + event.assistName,
                    11,
                    Lime.copy(alpha = 0.88f),
                    FontWeight.Medium
                )
            }
        }
        SourceBadgePill(
            text = teamLabel,
            highlighted = true,
            accent = teamAccent
        )
    }
}

@Composable
private fun StatComparisonRow(row: EspnStatRow, ar: Boolean) {
    val homeNum = row.homeValue.replace("%", "").toFloatOrNull() ?: 0f
    val awayNum = row.awayValue.replace("%", "").toFloatOrNull() ?: 0f
    val total = (homeNum + awayNum).coerceAtLeast(1f)
    val homeFraction = (homeNum / total).coerceIn(0.06f, 0.94f)
    val homeLeads = homeNum > awayNum
    val awayLeads = awayNum > homeNum

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(
                    row.homeValue,
                    12,
                    if (homeLeads) Lime else White,
                    FontWeight.Black
                )
                Label(
                    if (ar) row.labelAr else row.labelEn,
                    11,
                    Muted,
                    FontWeight.SemiBold,
                    center = true,
                    modifier = Modifier.weight(1f)
                )
                Label(
                    row.awayValue,
                    12,
                    if (awayLeads) Sky else White,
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
                        .weight(homeFraction)
                        .background(if (homeLeads) Lime else Lime.copy(alpha = 0.55f), Pill)
                )
                Box(
                    Modifier
                        .fillMaxHeight()
                        .weight(1f - homeFraction)
                        .background(if (awayLeads) Sky else Sky.copy(alpha = 0.55f), Pill)
                )
            }
        }
    }
}
