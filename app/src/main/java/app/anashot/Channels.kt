package app.anashot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anashot.api.ChannelProvider
import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private fun qualityGroupRank(group: String?, name: String): Int {
    val combined = "${group.orEmpty()} $name".lowercase()
    return when {
        "4k" in combined || "uhd" in combined -> 6
        "1080" in combined || "fhd" in combined -> 5
        "720" in combined || "hd" in combined -> 4
        "480" in combined || "sd" in combined -> 3
        "360" in combined -> 2
        "244" in combined || "240" in combined || "low" in combined -> 1
        else -> 3
    }
}

private data class Station(
    val source: Installed,
    val channel: app.anashot.api.Channel,
    val normalizedKey: String
) {
    val key = source.entry.id + ":" + channel.ref
    val qualityRank = qualityGroupRank(channel.group, channel.name)
    fun broadcastLabel(multipleSameSource: Boolean): String = if (multipleSameSource) {
        listOfNotNull(source.entry.name, channel.group?.takeIf { it.isNotBlank() }).joinToString(" · ")
    } else {
        source.entry.name
    }
}

private data class AggregatedChannel(
    val key: String,
    val name: String,
    val group: String?,
    val logoUrl: String?,
    val stations: List<Station>
) {
    val sourceNames = stations.map { it.source.entry.name }.distinct()
    fun program(): Fixture {
        val countsByProvider = stations.groupingBy { it.source.entry.id }.eachCount()
        return Fixture(
            match = Match(
                eventRef = stations.first().key,
                home = Team(name, logoUrl),
                away = Team(""),
                competition = group ?: sourceNames.joinToString(" · "),
                status = Status.LIVE,
                channel = name
            ),
            homeMark = 2,
            awayMark = 3,
            homeArabic = name,
            awayArabic = "",
            leagueArabic = group ?: sourceNames.joinToString(" · "),
            broadcasts = stations.map { st ->
                Broadcast(st.source, st.channel.ref, st.broadcastLabel((countsByProvider[st.source.entry.id] ?: 0) > 1))
            },
            channel = name,
            group = group,
            logoUrl = logoUrl
        )
    }
}

private val CHANNEL_QUALITY_SUFFIX =
    Regex("\\s*[(\\[\\-]\\s*(?:4k|uhd|fhd|hd|sd|low|hevc|1080p?|720p?|480p?|360p?|244p?|240p?)\\s*[)\\]]?", RegexOption.IGNORE_CASE)

private fun normalizeChannelKey(name: String): String {
    val cleaned = name.replace(CHANNEL_QUALITY_SUFFIX, " ").trim()
    return normalizedToken(cleaned)
        .replace("beinsports", "beinsport")
        .ifBlank { name.lowercase().trim() }
}

@Composable
internal fun Channels(
    active: List<Installed>,
    retry: Int,
    busy: Boolean,
    searchQuery: String,
    selectedProviderId: String?,
    onSelectProvider: (String?) -> Unit,
    settings: () -> Unit,
    refresh: () -> Unit,
    play: (Fixture) -> Unit
) {
    val sources = active.filter { it.provider is ChannelProvider }
    val results = remember(sources, retry) { mutableStateMapOf<String, List<Station>?>() }
    LaunchedEffect(sources, retry) {
        coroutineScope {
            for (source in sources) launch {
                results[source.entry.id] = providerCall(25_000) {
                    (source.provider as ChannelProvider).listChannels().asSequence()
                        .filter { it.ref.isNotBlank() && it.name.isNotBlank() }
                        .distinctBy { it.ref }
                        .take(2000)
                        .map { Station(source, it, normalizeChannelKey(it.name)) }
                        .toList()
                }
            }
        }
    }
    val loading = results.size < sources.size || (busy && sources.isEmpty())
    val tv = LocalTv.current
    var selectedGroup by remember { mutableStateOf<String?>(null) }

    val visibleStations = remember(results.toMap(), selectedProviderId) {
        sources.filter { selectedProviderId == null || it.entry.id == selectedProviderId }
            .flatMap { results[it.entry.id].orEmpty() }
    }

    val aggregated = remember(visibleStations, selectedProviderId) {
        if (selectedProviderId != null) {
            visibleStations.map { st ->
                AggregatedChannel(
                    key = st.key,
                    name = st.channel.name,
                    group = st.channel.group,
                    logoUrl = st.channel.logoUrl,
                    stations = listOf(st)
                )
            }
        } else {
            visibleStations.groupBy { it.normalizedKey }.map { (normKey, groupStations) ->
                val deduped = groupStations.distinctBy { it.source.entry.id to it.channel.ref }
                    .sortedWith(
                        compareByDescending<Station> { it.qualityRank }
                            .thenByDescending { !it.channel.logoUrl.isNullOrBlank() }
                    )
                // Put one best station from each provider up front so cross-provider fallback
                // happens immediately before cycling lower quality tiers of the same provider.
                val primaryPerProvider = deduped.groupBy { it.source.entry.id }.values.map { it.first() }
                val ordered = (primaryPerProvider + deduped).distinct()
                val primary = ordered.first()
                val logo = ordered.firstNotNullOfOrNull { it.channel.logoUrl?.takeIf(String::isNotBlank) }
                val group = ordered.firstNotNullOfOrNull { it.channel.group?.takeIf(String::isNotBlank) }
                AggregatedChannel(
                    key = normKey + ":" + primary.key,
                    name = primary.channel.name,
                    group = group,
                    logoUrl = logo,
                    stations = ordered
                )
            }
        }
    }

    val groups = remember(aggregated) {
        aggregated.mapNotNull { it.group?.takeIf(String::isNotBlank) }.distinct().take(16)
    }

    LaunchedEffect(groups) {
        if (selectedGroup != null && selectedGroup !in groups) selectedGroup = null
    }

    val filtered = remember(aggregated, selectedGroup, searchQuery) {
        val q = normalizedToken(searchQuery)
        aggregated.filter { ch ->
            val matchesGroup = selectedGroup == null || ch.group == selectedGroup
            val matchesSearch = q.isEmpty() ||
                normalizedToken(ch.name).contains(q) ||
                normalizedToken(ch.group).contains(q) ||
                ch.sourceNames.any { normalizedToken(it).contains(q) }
            matchesGroup && matchesSearch
        }
    }

    val failedSources = remember(results.toMap(), sources) {
        sources.filter { results.containsKey(it.entry.id) && results[it.entry.id] == null }
            .map { it.entry.name }
    }

    Column(Modifier.fillMaxSize()) {
        // Provider + Category filter bar
        if (sources.size > 1 || groups.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChipPill(
                    label = tr("All (${aggregated.size})", "الكل (${aggregated.size})"),
                    selected = selectedProviderId == null && selectedGroup == null
                ) {
                    onSelectProvider(null)
                    selectedGroup = null
                }
                if (sources.size > 1) {
                    sources.forEach { src ->
                        val activeChip = selectedProviderId == src.entry.id
                        val count = results[src.entry.id]?.size
                        val label = if (count != null) "${src.entry.name} · $count" else src.entry.name
                        FilterChipPill(label = label, selected = activeChip) {
                            onSelectProvider(if (activeChip) null else src.entry.id)
                            selectedGroup = null
                        }
                    }
                }
                groups.forEach { grp ->
                    val activeGroup = selectedGroup == grp
                    FilterChipPill(label = grp, selected = activeGroup) {
                        selectedGroup = if (activeGroup) null else grp
                    }
                }
            }
        }

        if (!loading && failedSources.isNotEmpty()) {
            Label(
                tr("Unavailable · ", "غير متاح · ") + failedSources.joinToString(),
                13,
                Coral,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }

        val minCell = if (tv) 250.dp else 164.dp
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minCell),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filtered, key = { it.key }) { ch ->
                ChannelGridTile(ch) { play(ch.program()) }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (loading) {
                        CircularProgressIndicator(color = Lime)
                    } else {
                        if (sources.isEmpty()) {
                            Label(tr("No active channel providers", "لا توجد مصادر قنوات مفعّلة"), 15, Muted)
                        } else if (filtered.isEmpty()) {
                            Label(tr("No channels match your filter", "لا توجد قنوات مطابقة"), 15, Muted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Action(tr("Providers", "المصادر"), onClick = settings)
                            Action(tr("Refresh", "تحديث"), onClick = refresh)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun FilterChipPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = Pill,
        color = if (selected) Lime else Panel,
        border = BorderStroke(1.dp, if (selected) Lime else White.copy(alpha = 0.10f)),
        modifier = Modifier.action(Pill, Color.Transparent, click = onClick)
    ) {
        Label(
            value = label,
            size = 13,
            color = if (selected) Navy else Muted,
            weight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun ChannelGridTile(channel: AggregatedChannel, onClick: () -> Unit) {
    val tv = LocalTv.current
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = Panel,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
        modifier = Modifier
            .fillMaxWidth()
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (tv) 16.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ChannelLogo(
                    imageUrl = channel.logoUrl,
                    name = channel.name,
                    size = if (tv) 56.dp else 50.dp
                )
                Box(
                    Modifier
                        .size(34.dp)
                        .background(Lime.copy(alpha = 0.14f), Pill),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = Lime, modifier = Modifier.size(20.dp))
                }
            }
            Label(channel.name, if (tv) 16 else 15, White, FontWeight.Bold, lines = 2)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                channel.group?.takeIf { it.isNotBlank() }?.let {
                    Label(it, 12, Muted, modifier = Modifier.weight(1f))
                } ?: Spacer(Modifier.weight(1f))
                val badge = if (channel.sourceNames.size > 1) {
                    "${channel.sourceNames.first()} +${channel.sourceNames.size - 1}"
                } else {
                    channel.sourceNames.firstOrNull().orEmpty()
                }
                if (badge.isNotBlank()) {
                    SourceBadgePill(badge, highlighted = channel.sourceNames.size > 1)
                }
            }
        }
    }
}
