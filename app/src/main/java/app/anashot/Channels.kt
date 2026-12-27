package app.anashot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.anashot.api.ChannelProvider
import java.util.Locale

private fun providerDisplayOrder(id: String): Int = when (id) {
    "yacine" -> 0
    "oscar" -> 1
    "genraltv" -> 2
    else -> 3
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Channels(
    active: List<Installed>,
    channelResults: Map<String, List<Station>?>,
    channelsLoading: Boolean,
    liveFixtures: List<Fixture>,
    searchQuery: String,
    selectedFilter: ChannelFilter,
    pinnedKeys: Set<String> = emptySet(),
    onTogglePin: (String) -> Unit = {},
    filterFocus: FocusRequester = remember { FocusRequester() },
    onSelectFilter: (ChannelFilter) -> Unit,
    bottomPadding: Dp,
    settings: () -> Unit,
    refresh: () -> Unit,
    play: (Fixture, Broadcast?) -> Unit,
    pickSource: (Fixture) -> Unit
) {
    val sources = remember(active) {
        active.filter { it.provider is ChannelProvider }
            .sortedWith(compareBy<Installed> { providerDisplayOrder(it.entry.id) }.thenBy { it.entry.name.lowercase() })
    }
    val tv = LocalTv.current
    val sidePad = if (tv) 40.dp else 16.dp
    val cardWidth = if (tv) 222.dp else 204.dp

    // Guard against a disabled provider staying selected in the filter bar
    val effectiveFilter = when (selectedFilter) {
        is ChannelFilter.Provider -> if (sources.any { it.entry.id == selectedFilter.id }) selectedFilter else ChannelFilter.BeinSports
        else -> selectedFilter
    }

    val allStations = remember(channelResults, sources) {
        sources.flatMap { channelResults[it.entry.id].orEmpty() }
    }
    val allSportsStations = remember(allStations) {
        allStations.filter { isSportsChannel(it.channel.group, it.channel.name) }
    }

    val liveKeys = remember(liveFixtures) { liveChannelKeySet(liveFixtures) }
    val searching = searchQuery.isNotBlank()

    val onAirItems = remember(liveFixtures, allStations, effectiveFilter, searchQuery) {
        buildOnAirItems(liveFixtures, allStations, effectiveFilter, searchQuery)
    }

    val beinRails = remember(sources, allSportsStations, liveKeys, searchQuery, effectiveFilter) {
        if (!searching && effectiveFilter == ChannelFilter.BeinSports) {
            buildBeinProviderRails(sources, allSportsStations, liveKeys, "")
        } else {
            emptyList()
        }
    }

    val algeriaRails = remember(sources, allStations, liveKeys, searchQuery, effectiveFilter) {
        if (!searching && effectiveFilter == ChannelFilter.Algeria) {
            buildAlgeriaProviderRails(sources, allStations, liveKeys, "")
        } else {
            emptyList()
        }
    }

    val aggregated = remember(allStations, allSportsStations, effectiveFilter, liveKeys, searching) {
        if (searching) {
            when (effectiveFilter) {
                is ChannelFilter.Provider -> {
                    val ownAll = allStations.filter { it.source.entry.id == effectiveFilter.id }
                    aggregateChannels(ownAll, allStations, liveKeys, preferredProviderId = effectiveFilter.id)
                }
                ChannelFilter.BeinSports -> {
                    val bein = allSportsStations.filter { it.isBein }
                    aggregateChannels(bein, allSportsStations, liveKeys)
                }
                ChannelFilter.Algeria -> {
                    val dz = allStations.filter { it.isAlgeria }
                    aggregateChannels(dz, allStations, liveKeys)
                }
            }
        } else {
            when (effectiveFilter) {
                ChannelFilter.BeinSports, ChannelFilter.Algeria -> emptyList()
                is ChannelFilter.Provider -> {
                    val own = allSportsStations.filter { it.source.entry.id == effectiveFilter.id }
                    aggregateChannels(own, allSportsStations, liveKeys, preferredProviderId = effectiveFilter.id)
                }
            }
        }
    }

    val searched = remember(aggregated, searchQuery) {
        val q = normalizedToken(searchQuery)
        if (q.isEmpty()) aggregated
        else aggregated.filter { ch ->
            normalizedToken(ch.name).contains(q) ||
                normalizedToken(ch.group).contains(q) ||
                ch.sourceNames.any { normalizedToken(it).contains(q) }
        }
    }

    val groupedSections = remember(searched) {
        searched.groupBy { it.group }.entries
            .sortedWith(
                compareBy<Map.Entry<String, List<AggregatedChannel>>> { groupPriority(it.key) }
                    .thenBy { it.key.lowercase() }
            )
            .map { it.key to it.value }
    }

    val failedSources = remember(channelResults, sources) {
        sources.filter { channelResults.containsKey(it.entry.id) && channelResults[it.entry.id] == null }
            .map { it.entry.name }
    }

    val pinnedChannels = remember(allStations, pinnedKeys, liveKeys, searching) {
        if (searching || pinnedKeys.isEmpty()) emptyList()
        else {
            val matching = allStations.filter { it.normalizedKey in pinnedKeys }
            if (matching.isEmpty()) emptyList()
            else aggregateChannels(matching, allStations, liveKeys)
        }
    }

    val hasAnyContent = pinnedChannels.isNotEmpty() || onAirItems.isNotEmpty() || beinRails.isNotEmpty() || algeriaRails.isNotEmpty() || searched.isNotEmpty()

    val loadingProviders = remember(channelResults, sources) {
        sources.filter { !channelResults.containsKey(it.entry.id) }
    }

    val bodyContent: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize()) {
            // Channels filter bar: beIN SPORTS first -> Providers -> Algeria (centered on TV so D-pad Down from Channels tab lands here)
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (tv) sidePad else 12.dp, vertical = 6.dp),
                contentAlignment = if (tv) Alignment.Center else Alignment.CenterStart
            ) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(if (tv) 8.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val beinSelected = effectiveFilter == ChannelFilter.BeinSports
                    FilterChipPill(
                        label = "beIN SPORTS",
                        selected = !searching && beinSelected,
                        compact = true,
                        modifier = if (beinSelected) Modifier.focusRequester(filterFocus) else Modifier
                    ) { onSelectFilter(ChannelFilter.BeinSports) }

                    sources.forEach { src ->
                        val provFilter = ChannelFilter.Provider(src.entry.id)
                        val provSelected = effectiveFilter == provFilter
                        FilterChipPill(
                            label = src.entry.name,
                            selected = !searching && provSelected,
                            compact = true,
                            modifier = if (provSelected) Modifier.focusRequester(filterFocus) else Modifier
                        ) { onSelectFilter(provFilter) }
                    }

                    val algeriaSelected = effectiveFilter == ChannelFilter.Algeria
                    FilterChipPill(
                        label = tr("Algeria", "الجزائر"),
                        selected = !searching && algeriaSelected,
                        compact = true,
                        modifier = if (algeriaSelected) Modifier.focusRequester(filterFocus) else Modifier
                    ) { onSelectFilter(ChannelFilter.Algeria) }
                }
            }

            if (!channelsLoading && failedSources.isNotEmpty()) {
                Label(
                    tr("Unavailable · ", "غير متاح · ") + failedSources.joinToString(),
                    12,
                    Coral,
                    modifier = Modifier.padding(horizontal = sidePad, vertical = 4.dp)
                )
            }

            when {
                channelsLoading && !hasAnyContent -> {
                    ChannelsShimmer(sidePad = sidePad, cardWidth = cardWidth)
                }
                sources.isEmpty() || (!channelsLoading && !hasAnyContent) -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp)
                            .padding(bottom = bottomPadding),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Label(
                            when {
                                sources.isEmpty() -> tr("No active providers", "لا توجد مصادر مفعّلة")
                                !searching && effectiveFilter == ChannelFilter.BeinSports ->
                                    tr("No beIN SPORTS channels available", "لا توجد قنوات beIN SPORTS متاحة حالياً")
                                !searching && effectiveFilter == ChannelFilter.Algeria ->
                                    tr("No Algeria channels available", "لا توجد قنوات جزائرية متاحة حالياً")
                                else -> tr("No channels found", "لا توجد قنوات مطابقة")
                            },
                            16,
                            Muted,
                            center = true
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Action(tr("Settings", "الإعدادات"), onClick = settings)
                            Action(tr("Refresh", "تحديث"), onClick = refresh)
                        }
                    }
                }
                searching -> {
                    val minCell = if (tv) 220.dp else 184.dp
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = minCell),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = sidePad,
                            end = sidePad,
                            top = 8.dp,
                            bottom = bottomPadding
                        ),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(searched, key = { it.key }) { ch ->
                            val subtitle = channelSubtitle(ch, effectiveFilter, searching = true)
                            ChannelStripCard(
                                channel = ch,
                                subtitle = subtitle,
                                pinned = ch.key in pinnedKeys,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    handleChannelTap(ch, effectiveFilter, searching = true, play = play, pickSource = pickSource)
                                },
                                onLongClick = { onTogglePin(ch.key) }
                            )
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        if (pinnedChannels.isNotEmpty()) {
                            item(key = "section:pinned") {
                                ChannelGroupSection(
                                    title = tr("Pinned", "المفضلة"),
                                    count = pinnedChannels.size,
                                    channels = pinnedChannels,
                                    cardWidth = cardWidth,
                                    sidePad = sidePad,
                                    accent = Lime,
                                    pinnedKeys = pinnedKeys,
                                    subtitleFor = { ch -> channelSubtitle(ch, ChannelFilter.BeinSports, searching = true) },
                                    onTap = { ch ->
                                        val program = ch.program()
                                        if (ch.sourceNames.size > 1) pickSource(program)
                                        else play(program, ch.preferredBroadcast())
                                    },
                                    onLongTap = { ch -> onTogglePin(ch.key) }
                                )
                            }
                        }

                        if (onAirItems.isNotEmpty()) {
                            item(key = "section:on_air") {
                                OnAirSection(
                                    items = onAirItems,
                                    sidePad = sidePad,
                                    onTap = { item ->
                                        val providerId = (effectiveFilter as? ChannelFilter.Provider)?.id
                                        if (providerId != null) {
                                            val chosen = item.fixture.broadcasts.firstOrNull { it.source.entry.id == providerId }
                                            play(item.fixture, chosen)
                                        } else if (item.fixture.broadcasts.size > 1) {
                                            pickSource(item.fixture)
                                        } else {
                                            play(item.fixture, item.fixture.broadcasts.firstOrNull())
                                        }
                                    },
                                    onLongTap = { item ->
                                        if (item.fixture.broadcasts.size > 1) pickSource(item.fixture)
                                    }
                                )
                            }
                        }

                        if (effectiveFilter == ChannelFilter.BeinSports) {
                            items(beinRails, key = { "bein:${it.provider.entry.id}" }) { rail ->
                                ChannelGroupSection(
                                    title = "beIN SPORTS · ${rail.provider.entry.name}",
                                    count = rail.channels.size,
                                    channels = rail.channels,
                                    cardWidth = cardWidth,
                                    sidePad = sidePad,
                                    accent = White,
                                    pinnedKeys = pinnedKeys,
                                    subtitleFor = { rail.provider.entry.name },
                                    onTap = { ch -> play(ch.program(), ch.preferredBroadcast()) },
                                    onLongTap = { ch -> onTogglePin(ch.key) }
                                )
                            }
                            if (loadingProviders.isNotEmpty()) {
                                item(key = "shimmer:loading_providers") {
                                    ShimmerRail(sidePad = sidePad, cardWidth = cardWidth)
                                }
                            }
                        } else if (effectiveFilter == ChannelFilter.Algeria) {
                            items(algeriaRails, key = { "algeria:${it.provider.entry.id}" }) { rail ->
                                ChannelGroupSection(
                                    title = tr("Algeria", "الجزائر") + " · ${rail.provider.entry.name}",
                                    count = rail.channels.size,
                                    channels = rail.channels,
                                    cardWidth = cardWidth,
                                    sidePad = sidePad,
                                    accent = White,
                                    pinnedKeys = pinnedKeys,
                                    subtitleFor = { rail.provider.entry.name },
                                    onTap = { ch -> play(ch.program(), ch.preferredBroadcast()) },
                                    onLongTap = { ch -> onTogglePin(ch.key) }
                                )
                            }
                            if (loadingProviders.isNotEmpty()) {
                                item(key = "shimmer:loading_algeria") {
                                    ShimmerRail(sidePad = sidePad, cardWidth = cardWidth)
                                }
                            }
                        } else {
                            items(groupedSections, key = { "section:${it.first}" }) { (groupTitle, items) ->
                                ChannelGroupSection(
                                    title = groupTitle,
                                    count = items.size,
                                    channels = items,
                                    cardWidth = cardWidth,
                                    sidePad = sidePad,
                                    accent = if (groupPriority(groupTitle) == 0) Lime else White,
                                    pinnedKeys = pinnedKeys,
                                    subtitleFor = { ch -> channelSubtitle(ch, effectiveFilter, searching = false) },
                                    onTap = { ch ->
                                        handleChannelTap(ch, effectiveFilter, searching = false, play = play, pickSource = pickSource)
                                    },
                                    onLongTap = { ch -> onTogglePin(ch.key) }
                                )
                            }
                            if (loadingProviders.isNotEmpty()) {
                                item(key = "shimmer:loading_more") {
                                    ShimmerRail(sidePad = sidePad, cardWidth = cardWidth)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (tv) {
        bodyContent()
    } else {
        PullToRefreshBox(
            isRefreshing = channelsLoading && hasAnyContent,
            onRefresh = refresh,
            modifier = Modifier.fillMaxSize()
        ) {
            bodyContent()
        }
    }
}

private fun handleChannelTap(
    ch: AggregatedChannel,
    filter: ChannelFilter,
    searching: Boolean,
    play: (Fixture, Broadcast?) -> Unit,
    pickSource: (Fixture) -> Unit
) {
    val program = ch.program()
    if (!searching && filter is ChannelFilter.Provider) {
        play(program, ch.preferredBroadcast())
    } else if (ch.providerCount > 1) {
        pickSource(program)
    } else {
        play(program, program.broadcasts.firstOrNull())
    }
}

@Composable
private fun channelSubtitle(ch: AggregatedChannel, filter: ChannelFilter, searching: Boolean): String {
    if (!searching && filter is ChannelFilter.Provider) {
        return ch.stations.firstOrNull { it.source.entry.id == filter.id }?.source?.entry?.name
            ?: ch.sourceNames.firstOrNull().orEmpty()
    }
    return when (ch.providerCount) {
        1 -> ch.sourceNames.firstOrNull().orEmpty()
        2 -> tr("2 providers", "مصدران")
        else -> tr("${ch.providerCount} providers", "${ch.providerCount} مصادر")
    }
}

@Composable
private fun OnAirSection(
    items: List<OnAirChannel>,
    sidePad: Dp,
    onTap: (OnAirChannel) -> Unit,
    onLongTap: (OnAirChannel) -> Unit
) {
    val tv = LocalTv.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = sidePad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PulsingDot(Coral, 7.dp)
            Label(
                tr("On Air Right Now", "يُبث الآن مباشرة"),
                if (tv) 17 else 13,
                White,
                FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Label(
                tr("${items.size} live", "${items.size} مباشر"),
                11,
                Coral,
                FontWeight.Bold
            )
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = sidePad),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(items, key = { it.key }) { item ->
                OnAirCard(
                    item = item,
                    modifier = Modifier.width(if (tv) 268.dp else 242.dp),
                    onClick = { onTap(item) },
                    onLongClick = { onLongTap(item) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OnAirCard(
    item: OnAirChannel,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val ar = LocalArabic.current
    val match = item.fixture.match
    val shape = RoundedCornerShape(16.dp)
    val bgBrush = Brush.linearGradient(
        listOf(Coral.copy(alpha = 0.14f), Panel)
    )
    Surface(
        shape = shape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, Coral.copy(alpha = 0.30f)),
        modifier = modifier
            .clip(shape)
            .background(bgBrush)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 7.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ChannelLogo(imageUrl = item.logoUrl, name = item.channelName, size = 54.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Label(item.channelName, 11, Muted, FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    val liveText = match.minute?.let {
                        String.format(if (ar) Locale("ar") else Locale.US, "%d′", it)
                    } ?: tr("LIVE", "مباشر")
                    Label(liveText, 10, Coral, FontWeight.Black)
                }
                val hasScore = match.home.goals != null && match.away.goals != null
                CompositionLocalProvider(LocalLayoutDirection provides if (ar) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Label(item.fixture.home(ar), 12, White, FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (hasScore) {
                                Label(
                                    String.format(if (ar) Locale("ar") else Locale.US, "%d", match.home.goals),
                                    12,
                                    White,
                                    FontWeight.Black
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Label(item.fixture.away(ar), 12, Muted, FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (hasScore) {
                                Label(
                                    String.format(if (ar) Locale("ar") else Locale.US, "%d", match.away.goals),
                                    12,
                                    Muted,
                                    FontWeight.Bold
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
private fun ChannelGroupSection(
    title: String,
    count: Int,
    channels: List<AggregatedChannel>,
    cardWidth: Dp,
    sidePad: Dp,
    accent: Color,
    pinnedKeys: Set<String> = emptySet(),
    subtitleFor: @Composable (AggregatedChannel) -> String,
    onTap: (AggregatedChannel) -> Unit,
    onLongTap: (AggregatedChannel) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = sidePad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(width = 3.dp, height = 14.dp).background(if (accent == Lime) Lime else PanelAlt, Pill))
            Label(title, if (LocalTv.current) 18 else 14, accent, FontWeight.Bold, modifier = Modifier.weight(1f))
            Label("$count", 11, Dim, FontWeight.SemiBold)
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = sidePad),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(channels, key = { "$title:${it.key}" }) { ch ->
                ChannelStripCard(
                    channel = ch,
                    subtitle = subtitleFor(ch),
                    pinned = ch.key in pinnedKeys,
                    modifier = Modifier.width(cardWidth),
                    onClick = { onTap(ch) },
                    onLongClick = { onLongTap(ch) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelStripCard(
    channel: AggregatedChannel,
    subtitle: String,
    pinned: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val tv = LocalTv.current
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = Panel,
        border = BorderStroke(1.dp, if (pinned) Lime.copy(alpha = 0.30f) else White.copy(alpha = 0.08f)),
        modifier = modifier
            .then(
                if (tv) Modifier.action(shape, Panel, scaleOnTvFocus = true, click = onClick)
                else Modifier.clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            )
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ChannelLogo(
                imageUrl = channel.logoUrl,
                name = channel.name,
                size = if (tv) 60.dp else 54.dp
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Label(channel.name, if (tv) 14 else 13, White, FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (pinned) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = tr("Pinned", "مثبت"),
                            tint = Lime,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (subtitle.isNotBlank()) {
                        Label(subtitle, 11, Muted, modifier = Modifier.weight(1f, fill = false))
                    }
                    if (channel.isLive) {
                        Box(Modifier.size(7.dp).background(Coral, CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
internal fun FilterChipPill(
    label: String,
    selected: Boolean,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = Pill,
        color = if (selected) Lime else Panel,
        border = BorderStroke(1.dp, if (selected) Lime else White.copy(alpha = 0.10f)),
        modifier = modifier.action(Pill, Color.Transparent, click = onClick)
    ) {
        Label(
            value = label,
            size = if (compact) 12 else 13,
            color = if (selected) Navy else Muted,
            weight = FontWeight.Bold,
            modifier = Modifier.padding(
                horizontal = if (compact) 10.dp else 14.dp,
                vertical = if (compact) 7.dp else 8.dp
            )
        )
    }
}

@Composable
private fun ChannelsShimmer(sidePad: Dp, cardWidth: Dp) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 10.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShimmerBox(Modifier.padding(horizontal = sidePad).size(width = 130.dp, height = 14.dp), Pill)
            Row(
                Modifier.padding(horizontal = sidePad),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                repeat(2) {
                    ShimmerBox(Modifier.size(width = 242.dp, height = 78.dp))
                }
            }
        }
        repeat(3) {
            ShimmerRail(sidePad = sidePad, cardWidth = cardWidth)
        }
    }
}

@Composable
private fun ShimmerRail(sidePad: Dp, cardWidth: Dp) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ShimmerBox(Modifier.padding(horizontal = sidePad).size(width = 148.dp, height = 14.dp), Pill)
        Row(
            Modifier.padding(horizontal = sidePad),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            repeat(2) {
                ShimmerBox(Modifier.size(width = cardWidth, height = 64.dp))
            }
        }
    }
}
