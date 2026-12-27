package app.anashot.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.anashot.EspnClient
import app.anashot.EspnEventKind
import app.anashot.EspnMatchEvent
import app.anashot.EspnMatchSummary
import app.anashot.EspnScoreboardEvent
import app.anashot.EspnStatRow
import app.anashot.Fixture

@Composable
internal fun DesktopEspnDialog(
    fixture: Fixture,
    matchedEvent: EspnScoreboardEvent?,
    arabic: Boolean,
    onDismiss: () -> Unit
) {
    var summary by remember(matchedEvent?.eventId) { mutableStateOf<EspnMatchSummary?>(null) }
    var loading by remember(matchedEvent?.eventId) { mutableStateOf(matchedEvent != null) }
    var reloadNonce by remember { mutableStateOf(0) }

    LaunchedEffect(matchedEvent?.eventId, reloadNonce) {
        val id = matchedEvent?.eventId
        if (id == null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        summary = EspnClient.getMatchSummary(id, force = reloadNonce > 0)
        loading = false
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 520.dp, max = 720.dp)
                .heightIn(max = 680.dp)
                .padding(24.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(22.dp),
            color = Panel,
            border = BorderStroke(1.dp, White.copy(alpha = 0.12f))
        ) {
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                // Header
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DesktopLabel(
                            if (arabic) "إحصائيات وأهداف المباراة" else "Match Stats & Goals",
                            18,
                            White,
                            FontWeight.Bold
                        )
                        if (matchedEvent?.live == true || summary?.live == true) {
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
                                    matchedEvent?.minute?.let { "$it'" } ?: (if (arabic) "مباشر" else "LIVE"),
                                    11,
                                    Coral,
                                    FontWeight.Bold
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (matchedEvent != null) {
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

                Spacer(Modifier.height(16.dp))

                // Scoreboard Banner
                val homeScore = summary?.homeScore ?: matchedEvent?.homeScore ?: fixture.match.home.goals
                val awayScore = summary?.awayScore ?: matchedEvent?.awayScore ?: fixture.match.away.goals
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(PanelAlt)
                        .border(1.dp, White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        DesktopTeamCrest(fixture.homeLogo, fixture.homeMark, fixture.home(arabic), 44.dp)
                        Spacer(Modifier.height(6.dp))
                        DesktopLabel(fixture.home(arabic), 13, White, FontWeight.Bold, lines = 2, center = true)
                    }
                    Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val scoreText = if (homeScore != null && awayScore != null) {
                            "\u200E$homeScore\u200E – \u200E$awayScore\u200E"
                        } else {
                            if (arabic) "ضد" else "VS"
                        }
                        DesktopLabel(scoreText, 26, White, FontWeight.Black)
                        val detail = summary?.statusDetail?.takeIf { it.isNotBlank() }
                            ?: matchedEvent?.statusDetail?.takeIf { it.isNotBlank() }
                            ?: fixture.league(arabic)
                        if (detail.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            DesktopLabel(detail, 11, Muted, FontWeight.Medium)
                        }
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        DesktopTeamCrest(fixture.awayLogo, fixture.awayMark, fixture.away(arabic), 44.dp)
                        Spacer(Modifier.height(6.dp))
                        DesktopLabel(fixture.away(arabic), 13, White, FontWeight.Bold, lines = 2, center = true)
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Body
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    when {
                        loading -> {
                            Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Lime, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                            }
                        }
                        matchedEvent == null || summary == null -> {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(PanelAlt.copy(alpha = 0.6f))
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                DesktopLabel(
                                    if (arabic) "لا تتوفر إحصائيات مفصلة لهذه المباراة حالياً." else "Detailed match stats are not available for this fixture yet.",
                                    13,
                                    Muted,
                                    center = true,
                                    lines = 2
                                )
                            }
                        }
                        else -> {
                            val data = summary!!
                            if (data.events.isNotEmpty()) {
                                DesktopLabel(
                                    if (arabic) "الأهداف والبطاقات" else "Goals & Key Events",
                                    13,
                                    Lime,
                                    FontWeight.Bold
                                )
                                Spacer(Modifier.height(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    data.events.forEach { ev -> EspnEventRow(ev, arabic) }
                                }
                                Spacer(Modifier.height(16.dp))
                            }
                            if (data.stats.isNotEmpty()) {
                                DesktopLabel(
                                    if (arabic) "إحصائيات الفريقين" else "Team Statistics",
                                    13,
                                    Lime,
                                    FontWeight.Bold
                                )
                                Spacer(Modifier.height(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    data.stats.forEach { row -> EspnStatBar(row, arabic) }
                                }
                            }
                            if (data.events.isEmpty() && data.stats.isEmpty()) {
                                DesktopLabel(
                                    if (arabic) "لم تبدأ الأحداث بعد." else "No goals or statistics recorded yet.",
                                    13,
                                    Muted,
                                    center = true,
                                    modifier = Modifier.fillMaxWidth().padding(20.dp)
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
private fun EspnEventRow(ev: EspnMatchEvent, arabic: Boolean) {
    val icon = when (ev.kind) {
        EspnEventKind.GOAL -> "⚽"
        EspnEventKind.PENALTY -> "⚽ (P)"
        EspnEventKind.OWN_GOAL -> "⚽ (OG)"
        EspnEventKind.YELLOW_CARD -> "🟨"
        EspnEventKind.RED_CARD -> "🟥"
    }
    val accent = when (ev.kind) {
        EspnEventKind.RED_CARD -> Coral
        EspnEventKind.YELLOW_CARD -> Gold
        else -> Lime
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
            ev.minute.ifBlank { "-" },
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(38.dp)
        )
        Text(icon, fontSize = 13.sp)
        Column(Modifier.weight(1f)) {
            Text(
                ev.playerName,
                color = White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!ev.assistName.isNullOrBlank()) {
                Text(
                    (if (arabic) "تمريرة: " else "Assist: ") + ev.assistName,
                    color = Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            ev.teamName,
            color = Dim,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun EspnStatBar(row: EspnStatRow, arabic: Boolean) {
    val hVal = row.homeValue.replace("%", "").toFloatOrNull() ?: 0f
    val aVal = row.awayValue.replace("%", "").toFloatOrNull() ?: 0f
    val total = (hVal + aVal).coerceAtLeast(1f)
    val hFrac = (hVal / total).coerceIn(0.05f, 0.95f)

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(row.homeValue, color = White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(if (arabic) row.labelAr else row.labelEn, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(row.awayValue, color = White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(Pill)
                .background(White.copy(alpha = 0.08f))
        ) {
            Box(Modifier.weight(hFrac).fillMaxHeight().background(Lime))
            Spacer(Modifier.width(2.dp))
            Box(Modifier.weight(1f - hFrac).fillMaxHeight().background(Coral.copy(alpha = 0.85f)))
        }
    }
}
