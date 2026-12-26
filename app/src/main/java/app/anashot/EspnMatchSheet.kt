package app.anashot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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

    Sheet(tr("Match stats & goals", "الأهداف والإحصائيات"), onDismiss) {
        // Scoreboard header
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.09f))
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.homeLogo, game.homeMark, game.match.home.name, 42.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.home(ar), 12, White, FontWeight.Bold, center = true, lines = 2)
                    }
                    Column(Modifier.weight(0.7f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (statusText.isNotBlank()) {
                            Label(
                                statusText,
                                11,
                                if (isLive) Coral else Lime,
                                FontWeight.Black,
                                center = true
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        val scoreLabel = if (homeGoals != null && awayGoals != null) {
                            "$homeGoals  –  $awayGoals"
                        } else {
                            "VS"
                        }
                        Label(scoreLabel, 24, White, FontWeight.Black, center = true)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        TeamCrest(game.awayLogo, game.awayMark, game.match.away.name, 42.dp)
                        Spacer(Modifier.height(6.dp))
                        Label(game.away(ar), 12, White, FontWeight.Bold, center = true, lines = 2)
                    }
                }
            }
        }

        when {
            loading -> {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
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

                // Goals & Assists section
                Label(tr("Goals & assists", "الأهداف والتمريرات الحاسمة"), 13, Muted, FontWeight.SemiBold)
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
                        shape = RoundedCornerShape(14.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, White.copy(alpha = 0.07f))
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

                // Cards section (only shown when cards exist)
                if (cards.isNotEmpty()) {
                    Label(tr("Cards", "البطاقات"), 13, Muted, FontWeight.SemiBold)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, White.copy(alpha = 0.07f))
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

                // Match stats bars (only shown when boxscore stats exist)
                if (data.stats.isNotEmpty()) {
                    Label(tr("Match stats", "إحصائيات المباراة"), 13, Muted, FontWeight.SemiBold)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Navy,
                        border = BorderStroke(1.dp, White.copy(alpha = 0.07f))
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            data.stats.forEach { row ->
                                StatComparisonRow(row, ar)
                            }
                        }
                    }
                }
            }
        }

        if (onWatch != null && game.broadcasts.isNotEmpty()) {
            Action(
                text = if (game.live) tr("Watch live", "شاهد البث المباشر") else tr("Open stream", "فتح البث"),
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp), tint = it) },
                onClick = onWatch
            )
        }
    }
}

@Composable
private fun MatchEventRow(event: EspnMatchEvent, game: Fixture, ar: Boolean) {
    val teamLabel = if (event.isHome) game.home(ar) else game.away(ar)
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
        Label(
            event.minute.ifBlank { "—" },
            12,
            Lime,
            FontWeight.Black,
            modifier = Modifier.width(38.dp)
        )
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
        Label(teamLabel, 11, Muted, modifier = Modifier.widthIn(max = 96.dp))
    }
}

@Composable
private fun StatComparisonRow(row: EspnStatRow, ar: Boolean) {
    val homeNum = row.homeValue.replace("%", "").toFloatOrNull() ?: 0f
    val awayNum = row.awayValue.replace("%", "").toFloatOrNull() ?: 0f
    val total = (homeNum + awayNum).coerceAtLeast(1f)
    val homeFraction = (homeNum / total).coerceIn(0.05f, 0.95f)

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(row.homeValue, 12, White, FontWeight.Bold)
                Label(
                    if (ar) row.labelAr else row.labelEn,
                    11,
                    Muted,
                    FontWeight.SemiBold,
                    center = true,
                    modifier = Modifier.weight(1f)
                )
                Label(row.awayValue, 12, White, FontWeight.Bold)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(Pill)
                    .background(White.copy(alpha = 0.10f)),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(Modifier.fillMaxHeight().weight(homeFraction).background(Lime, Pill))
                Box(Modifier.fillMaxHeight().weight(1f - homeFraction).background(White.copy(alpha = 0.35f), Pill))
            }
        }
    }
}
