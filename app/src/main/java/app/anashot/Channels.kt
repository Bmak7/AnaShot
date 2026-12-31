package app.anashot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.anashot.api.ChannelsOnly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

internal const val DRAMA_LIVE = "dramalive"

internal fun providerDisplayOrder(id: String): Int = when (id) {
    "yacine" -> 0
    "oscar" -> 1
    "genraltv" -> 2
    DRAMA_LIVE -> 3
    else -> 4
}

private data class ChannelSectionData(
    val id: String,
    val title: String,
    val accent: Color,
    val channels: List<AggregatedChannel>,
    val fixedSubtitle: String? = null,
    val directPreferredPlay: Boolean = false
)

private data class ComputedChannelsView(
    val ready: Boolean = false,
    val onAirItems: List<OnAirChannel> = emptyList(),
    val providerCategories: List<Pair<String, Int>> = emptyList(),
    val sections: List<ChannelSectionData> = emptyList(),
    val searched: List<AggregatedChannel> = emptyList()
) {
    val hasAnyContent: Boolean
        get() = onAirItems.isNotEmpty() || sections.isNotEmpty() || searched.isNotEmpty()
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
    val metrics = LocalWindowMetrics.current
    val sidePad = metrics.horizontalPadding
    val cardWidth = metrics.channelRailCardWidth

    var preferGrid by rememberSaveable(metrics.isExpanded) { mutableStateOf(metrics.isExpanded) }
    var selectedSubCategory by rememberSaveable(selectedFilter) { mutableStateOf<String?>(null) }

    val effectiveFilter = when (selectedFilter) {
        is ChannelFilter.Provider -> if (sources.any { it.entry.id == selectedFilter.id }) selectedFilter else ChannelFilter.BeinSports
        else -> selectedFilter
    }

    val drama = sources.firstOrNull { it.entry.id == DRAMA_LIVE }
    val dramaSelected = effectiveFilter == ChannelFilter.Provider(DRAMA_LIVE)

    // Debounce search slightly so typing never triggers back-to-back channel rebuilds
    var debouncedSearch by remember { mutableStateOf(searchQuery.trim()) }
    LaunchedEffect(searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            debouncedSearch = ""
        } else {
            delay(140L)
            debouncedSearch = trimmed
        }
    }
    val searching = debouncedSearch.isNotEmpty()

    val normalizedPinnedSet = remember(pinnedKeys) {
        pinnedKeys.map { raw ->
            val parts = raw.split(':')
            if (parts.size >= 3) parts[1] else raw
        }.toSet()
    }

    fun isChannelPinned(ch: AggregatedChannel): Boolean =
        ch.matchKey in normalizedPinnedSet || ch.key in pinnedKeys

    fun toggleChannelPin(ch: AggregatedChannel) {
        if (ch.key in pinnedKeys) onTogglePin(ch.key)
        else onTogglePin(ch.matchKey)
    }

    val algeriaTitle = tr("Algeria", "الجزائر")
    val pinnedTitle = tr("Pinned", "المفضلة")

    // 100% Off-Main-Thread Channel Aggregation, Grouping & Search (Zero UI-Thread Lag for 2,000+ DramaLive channels!)
    val snapshot by produceState(
        initialValue = ComputedChannelsView(),
        channelResults,
        sources,
        liveFixtures,
        effectiveFilter,
        debouncedSearch,
        normalizedPinnedSet,
        selectedSubCategory,
        algeriaTitle,
        pinnedTitle
    ) {
        value = withContext(Dispatchers.Default) {
            val allStations = sources.flatMap { channelResults[it.entry.id].orEmpty() }
            if (allStations.isEmpty()) {
                return@withContext ComputedChannelsView(ready = true)
            }
            val allByKey = indexStationsByKey(allStations)
            val allSports = allStations.filter { it.isSports }
            val sportsByKey = indexStationsByKey(allSports)
            val liveKeys = liveChannelKeySet(liveFixtures)
            val qNorm = normalizedToken(debouncedSearch)
            val isSearching = qNorm.isNotEmpty()

            val onAir = buildOnAirItems(liveFixtures, allStations, effectiveFilter, debouncedSearch)

            if (isSearching) {
                val basePool = when (effectiveFilter) {
                    is ChannelFilter.Provider -> {
                        val own = allStations.filter { it.source.entry.id == effectiveFilter.id && it.searchTokens.contains(qNorm) }
                        aggregateChannels(
                            visibleStations = own,
                            allStations = allStations,
                            liveChannelKeys = liveKeys,
                            preferredProviderId = effectiveFilter.id,
                            allByKeyOverride = allByKey,
                            preserveNativeNonSportsGroups = true
                        )
                    }
                    ChannelFilter.BeinSports -> {
                        val bein = allSports.filter { it.isBein && it.searchTokens.contains(qNorm) }
                        aggregateChannels(
                            visibleStations = bein,
                            allStations = allSports,
                            liveChannelKeys = liveKeys,
                            allByKeyOverride = sportsByKey
                        )
                    }
                    ChannelFilter.Algeria -> {
                        val dz = allStations.filter { it.isAlgeria && it.searchTokens.contains(qNorm) }
                        aggregateChannels(
                            visibleStations = dz,
                            allStations = allStations,
                            liveChannelKeys = liveKeys,
                            allByKeyOverride = allByKey
                        )
                    }
                }
                return@withContext ComputedChannelsView(
                    ready = true,
                    onAirItems = onAir,
                    searched = basePool
                )
            }

            val pinnedList = if (normalizedPinnedSet.isEmpty()) {
                emptyList()
            } else {
                val matching = allStations.filter { it.normalizedKey in normalizedPinnedSet }
                if (matching.isEmpty()) emptyList()
                else aggregateChannels(matching, allStations, liveKeys, allByKeyOverride = allByKey)
            }

            val sectionsOut = mutableListOf<ChannelSectionData>()
            if (pinnedList.isNotEmpty() && selectedSubCategory == null) {
                sectionsOut += ChannelSectionData(
                    id = "pinned",
                    title = pinnedTitle,
                    accent = Gold,
                    channels = pinnedList
                )
            }

            var providerCats: List<Pair<String, Int>> = emptyList()

            when (effectiveFilter) {
                ChannelFilter.BeinSports -> {
                    buildBeinProviderRails(sources, allSports, liveKeys, "").forEach { rail ->
                        sectionsOut += ChannelSectionData(
                            id = "bein:${rail.provider.entry.id}",
                            title = "beIN SPORTS · ${rail.provider.entry.name}",
                            accent = Lime,
                            channels = rail.channels,
                            fixedSubtitle = rail.provider.entry.name,
                            directPreferredPlay = true
                        )
                    }
                }
                ChannelFilter.Algeria -> {
                    buildAlgeriaProviderRails(sources, allStations, liveKeys, "").forEach { rail ->
                        sectionsOut += ChannelSectionData(
                            id = "algeria:${rail.provider.entry.id}",
                            title = "$algeriaTitle · ${rail.provider.entry.name}",
                            accent = Lime,
                            channels = rail.channels,
                            fixedSubtitle = rail.provider.entry.name,
                            directPreferredPlay = true
                        )
                    }
                }
                is ChannelFilter.Provider -> {
                    val providerObj = sources.firstOrNull { it.entry.id == effectiveFilter.id }
                    val showAllCategories = effectiveFilter.id == DRAMA_LIVE || providerObj?.provider is ChannelsOnly
                    val ownStations = if (showAllCategories) {
                        allStations.filter { it.source.entry.id == effectiveFilter.id }
                    } else {
                        allSports.filter { it.source.entry.id == effectiveFilter.id }
                    }
                    val agg = aggregateChannels(
                        visibleStations = ownStations,
                        allStations = if (showAllCategories) allStations else allSports,
                        liveChannelKeys = liveKeys,
                        preferredProviderId = effectiveFilter.id,
                        allByKeyOverride = if (showAllCategories) allByKey else sportsByKey,
                        preserveNativeNonSportsGroups = showAllCategories
                    )
                    val grouped = agg.groupBy { it.group }.entries
                        .sortedWith(
                            compareBy<Map.Entry<String, List<AggregatedChannel>>> { groupPriority(it.key) }
                                .thenBy { it.key.lowercase() }
                        )
                    providerCats = grouped.map { it.key to it.value.size }
                    val activeSub = selectedSubCategory?.takeIf { sub -> grouped.any { it.key == sub } }
                    grouped.forEach { (groupTitle, items) ->
                        if (activeSub == null || activeSub == groupTitle) {
                            sectionsOut += ChannelSectionData(
                                id = "group:${effectiveFilter.id}:$groupTitle",
                                title = groupTitle,
                                accent = if (groupPriority(groupTitle) <= 2) Lime else White,
                                channels = items
                            )
                        }
                    }
                }
            }

            ComputedChannelsView(
                ready = true,
                onAirItems = if (selectedSubCategory == null) onAir else emptyList(),
                providerCategories = providerCats,
                sections = sectionsOut,
                searched = emptyList()
            )
        }
    }

    val failedSources = remember(channelResults, sources) {
        sources.filter { it.entry.id != DRAMA_LIVE && channelResults.containsKey(it.entry.id) && channelResults[it.entry.id] == null }
            .map { it.entry.name }
    }
    val loadingProviders = remember(channelResults, sources) {
        sources.filter { !channelResults.containsKey(it.entry.id) }
    }
    val hasAnyContent = snapshot.hasAnyContent

    val bodyContent: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize()) {
            // 1. Top Provider & Curated Channel Ribbon
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = sidePad, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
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
                        label = algeriaTitle,
                        selected = !searching && algeriaSelected,
                        compact = true,
                        modifier = if (algeriaSelected) Modifier.focusRequester(filterFocus) else Modifier
                    ) { onSelectFilter(ChannelFilter.Algeria) }
                }

                if (!searching && (hasAnyContent || selectedSubCategory != null)) {
                    val effectiveGrid = preferGrid || selectedSubCategory != null
                    IconOrb(
                        icon = if (effectiveGrid) Icons.Default.ViewAgenda else Icons.Default.GridView,
                        description = if (effectiveGrid) tr("Rail view", "عرض صفوف") else tr("Grid view", "عرض شبكي"),
                        size = 36.dp,
                        active = effectiveGrid,
                        onClick = {
                            if (selectedSubCategory != null) selectedSubCategory = null
                            else preferGrid = !preferGrid
                        }
                    )
                }
            }

            // 2. Dynamic Category Sub-Ribbon for Drama Live & Multi-Group Providers
            if (!searching && snapshot.providerCategories.size >= 2) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = sidePad, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item(key = "subcat:all", contentType = "chip") {
                        FilterChipPill(
                            label = tr("All Categories", "كل الأقسام"),
                            selected = selectedSubCategory == null,
                            compact = true
                        ) { selectedSubCategory = null }
                    }
                    items(
                        items = snapshot.providerCategories,
                        key = { "subcat:${it.first}" },
                        contentType = { "chip" }
                    ) { (catName, catCount) ->
                        val isChosen = selectedSubCategory == catName
                        FilterChipPill(
                            label = "$catName ($catCount)",
                            selected = isChosen,
                            compact = true
                        ) {
                            selectedSubCategory = if (isChosen) null else catName
                        }
                    }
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
                dramaSelected && drama != null && channelResults[DRAMA_LIVE].isNullOrEmpty() -> {
                    DramaLivePanel(
                        configured = (drama.provider as? app.anashot.api.ConfigurableFeed)?.configured == true,
                        loading = DRAMA_LIVE !in channelResults,
                        failed = DRAMA_LIVE in channelResults && channelResults[DRAMA_LIVE] == null,
                        settings = settings, refresh = refresh, bottomPadding = bottomPadding
                    )
                }
                (!snapshot.ready || channelsLoading) && !hasAnyContent -> {
                    ChannelsShimmer(sidePad = sidePad, cardWidth = cardWidth)
                }
                sources.isEmpty() || (!channelsLoading && !hasAnyContent) -> {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp)
                            .padding(bottom = bottomPadding),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Panel.copy(alpha = 0.75f),
                            border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
                            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth()
                        ) {
                            Column(
                                Modifier.padding(horizontal = 24.dp, vertical = 30.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(50.dp)
                                        .background(Lime.copy(alpha = 0.12f), CircleShape)
                                        .border(1.dp, Lime.copy(alpha = 0.28f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.LiveTv, null, tint = Lime, modifier = Modifier.size(24.dp))
                                }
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
                                    White,
                                    FontWeight.Bold,
                                    center = true
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Action(tr("Settings", "الإعدادات"), primary = sources.isEmpty(), onClick = settings)
                                    Action(tr("Refresh", "تحديث"), primary = sources.isNotEmpty(), onClick = refresh)
                                }
                            }
                        }
                    }
                }
                searching -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = metrics.channelGridMinCell),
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
                        items(
                            items = snapshot.searched,
                            key = { it.key },
                            contentType = { "channel_tile" }
                        ) { ch ->
                            val subtitle = channelSubtitle(ch, effectiveFilter, searching = true)
                            ChannelStripCard(
                                channel = ch,
                                subtitle = subtitle,
                                pinned = isChannelPinned(ch),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    handleChannelTap(ch, effectiveFilter, searching = true, play = play, pickSource = pickSource)
                                },
                                onLongClick = { toggleChannelPin(ch) }
                            )
                        }
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = "spacer") {
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                preferGrid || selectedSubCategory != null -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = metrics.channelGridMinCell),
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
                        if (snapshot.onAirItems.isNotEmpty()) {
                            item(key = "grid:on_air_header", span = { GridItemSpan(maxLineSpan) }, contentType = "hdr") {
                                Row(
                                    Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PulsingDot(Coral, 7.dp)
                                    Label(
                                        tr("On Air Right Now", "يُبث الآن مباشرة"),
                                        if (tv) 17 else 14,
                                        White,
                                        FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Label(tr("${snapshot.onAirItems.size} live", "${snapshot.onAirItems.size} مباشر"), 11, Coral, FontWeight.Bold)
                                }
                            }
                            items(
                                items = snapshot.onAirItems,
                                key = { "grid:on_air:${it.key}" },
                                contentType = { "on_air_tile" }
                            ) { item ->
                                OnAirCard(
                                    item = item,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { onTapOnAir(item, effectiveFilter, play, pickSource) },
                                    onLongClick = { if (item.fixture.broadcasts.size > 1) pickSource(item.fixture) }
                                )
                            }
                        }

                        snapshot.sections.forEach { section ->
                            item(key = "grid:hdr:${section.id}", span = { GridItemSpan(maxLineSpan) }, contentType = "hdr") {
                                Row(
                                    Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        Modifier
                                            .size(width = 3.5.dp, height = 15.dp)
                                            .background(section.accent, Pill)
                                    )
                                    Label(
                                        section.title,
                                        if (tv) 17 else 14,
                                        if (section.accent == White) White else section.accent,
                                        FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(shape = Pill, color = White.copy(alpha = 0.06f)) {
                                        Label(
                                            "${section.channels.size}",
                                            11,
                                            Dim,
                                            FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            items(
                                items = section.channels,
                                key = { "grid:${section.id}:${it.key}" },
                                contentType = { "channel_tile" }
                            ) { ch ->
                                val sub = section.fixedSubtitle ?: if (section.id == "pinned") {
                                    channelSubtitle(ch, ChannelFilter.BeinSports, searching = true)
                                } else {
                                    channelSubtitle(ch, effectiveFilter, searching = false)
                                }
                                ChannelStripCard(
                                    channel = ch,
                                    subtitle = sub,
                                    pinned = isChannelPinned(ch),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        if (section.directPreferredPlay) {
                                            play(ch.program(), ch.preferredBroadcast())
                                        } else if (section.id == "pinned") {
                                            val program = ch.program()
                                            if (ch.sourceNames.size > 1) pickSource(program)
                                            else play(program, ch.preferredBroadcast())
                                        } else {
                                            handleChannelTap(ch, effectiveFilter, searching = false, play = play, pickSource = pickSource)
                                        }
                                    },
                                    onLongClick = { toggleChannelPin(ch) }
                                )
                            }
                        }

                        item(span = { GridItemSpan(maxLineSpan) }, contentType = "spacer") {
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        if (snapshot.onAirItems.isNotEmpty()) {
                            item(key = "section:on_air", contentType = "on_air_rail") {
                                OnAirSection(
                                    items = snapshot.onAirItems,
                                    sidePad = sidePad,
                                    onTap = { item -> onTapOnAir(item, effectiveFilter, play, pickSource) },
                                    onLongTap = { item ->
                                        if (item.fixture.broadcasts.size > 1) pickSource(item.fixture)
                                    }
                                )
                            }
                        }

                        items(
                            items = snapshot.sections,
                            key = { "rail:${it.id}" },
                            contentType = { "channel_rail" }
                        ) { section ->
                            ChannelGroupSection(
                                title = section.title,
                                count = section.channels.size,
                                channels = section.channels,
                                cardWidth = cardWidth,
                                sidePad = sidePad,
                                accent = section.accent,
                                isPinned = ::isChannelPinned,
                                subtitleFor = { ch ->
                                    section.fixedSubtitle ?: if (section.id == "pinned") {
                                        channelSubtitle(ch, ChannelFilter.BeinSports, searching = true)
                                    } else {
                                        channelSubtitle(ch, effectiveFilter, searching = false)
                                    }
                                },
                                onTap = { ch ->
                                    if (section.directPreferredPlay) {
                                        play(ch.program(), ch.preferredBroadcast())
                                    } else if (section.id == "pinned") {
                                        val program = ch.program()
                                        if (ch.sourceNames.size > 1) pickSource(program)
                                        else play(program, ch.preferredBroadcast())
                                    } else {
                                        handleChannelTap(ch, effectiveFilter, searching = false, play = play, pickSource = pickSource)
                                    }
                                },
                                onLongTap = { ch -> toggleChannelPin(ch) }
                            )
                        }

                        if (loadingProviders.isNotEmpty()) {
                            item(key = "shimmer:loading_providers", contentType = "shimmer") {
                                ShimmerRail(sidePad = sidePad, cardWidth = cardWidth)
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

private fun onTapOnAir(
    item: OnAirChannel,
    effectiveFilter: ChannelFilter,
    play: (Fixture, Broadcast?) -> Unit,
    pickSource: (Fixture) -> Unit
) {
    val providerId = (effectiveFilter as? ChannelFilter.Provider)?.id
    if (providerId != null) {
        val chosen = item.fixture.broadcasts.firstOrNull { it.source.entry.id == providerId }
        play(item.fixture, chosen)
    } else if (item.fixture.broadcasts.size > 1) {
        pickSource(item.fixture)
    } else {
        play(item.fixture, item.fixture.broadcasts.firstOrNull())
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
        2 -> tr("2 sources", "مصدران")
        else -> tr("${ch.providerCount} sources", "${ch.providerCount} مصادر")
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
                if (tv) 17 else 14,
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
            items(items, key = { it.key }, contentType = { "on_air_tile" }) { item ->
                OnAirCard(
                    item = item,
                    modifier = Modifier.width(if (tv) 276.dp else 248.dp),
                    onClick = { onTap(item) },
                    onLongClick = { onLongTap(item) }
                )
            }
        }
    }
}

@Composable
private fun OnAirCard(
    item: OnAirChannel,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val ar = LocalArabic.current
    val match = item.fixture.match
    val shape = RoundedCornerShape(17.dp)
    val bgBrush = Brush.linearGradient(
        listOf(Coral.copy(alpha = 0.16f), Panel)
    )
    Box(
        modifier = modifier
            .border(1.dp, Coral.copy(alpha = 0.34f), shape)
            .action(
                shape = shape,
                fill = Color.Transparent,
                scaleOnTvFocus = true,
                longClick = onLongClick,
                click = onClick
            )
            .background(bgBrush)
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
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
    isPinned: (AggregatedChannel) -> Boolean,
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
            Box(
                Modifier
                    .size(width = 3.5.dp, height = 15.dp)
                    .background(if (accent == White) PanelHigh else accent, Pill)
            )
            Label(
                title,
                if (LocalTv.current) 17 else 14,
                if (accent == White) White else accent,
                FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Surface(shape = Pill, color = White.copy(alpha = 0.06f)) {
                Label(
                    "$count",
                    11,
                    Dim,
                    FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = sidePad),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(
                items = channels,
                key = { "$title:${it.key}" },
                contentType = { "channel_tile" }
            ) { ch ->
                ChannelStripCard(
                    channel = ch,
                    subtitle = subtitleFor(ch),
                    pinned = isPinned(ch),
                    modifier = Modifier.width(cardWidth),
                    onClick = { onTap(ch) },
                    onLongClick = { onLongTap(ch) }
                )
            }
        }
    }
}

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
    val borderColor = when {
        pinned -> Gold.copy(alpha = 0.42f)
        channel.isLive -> Coral.copy(alpha = 0.30f)
        else -> White.copy(alpha = 0.08f)
    }

    Box(
        modifier = modifier
            .border(1.dp, borderColor, shape)
            .action(
                shape = shape,
                fill = Panel,
                scaleOnTvFocus = true,
                longClick = onLongClick,
                click = onClick
            )
            .padding(start = 7.dp, end = 10.dp, top = 7.dp, bottom = 7.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ChannelLogo(
                imageUrl = channel.logoUrl,
                name = channel.name,
                size = if (tv) 58.dp else 52.dp
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Label(channel.name, if (tv) 14 else 13, White, FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (pinned) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = tr("Pinned", "مثبت"),
                            tint = Gold,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (channel.isLive) {
                        PulsingDot(Coral, 6.dp)
                    }
                    if (subtitle.isNotBlank()) {
                        Label(subtitle, 11, Muted, modifier = Modifier.weight(1f, fill = false))
                    }
                    QualityBadgePill(channel.bestQualityLabel)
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
        border = BorderStroke(1.dp, if (selected) Lime else White.copy(alpha = 0.11f)),
        modifier = modifier.action(Pill, Color.Transparent, click = onClick)
    ) {
        Label(
            value = label,
            size = if (compact) 12 else 13,
            color = if (selected) Navy else Muted,
            weight = FontWeight.Bold,
            modifier = Modifier.padding(
                horizontal = if (compact) 12.dp else 15.dp,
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
                    ShimmerBox(Modifier.size(width = 248.dp, height = 78.dp))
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
            repeat(3) {
                ShimmerBox(Modifier.size(width = cardWidth, height = 66.dp))
            }
        }
    }
}

@Composable
private fun DramaLivePanel(
    configured: Boolean, loading: Boolean, failed: Boolean,
    settings: () -> Unit, refresh: () -> Unit, bottomPadding: Dp
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val tv = LocalTv.current
    val manager = context.packageManager
    val pkg = "com.sneig.livedrama"
    val intent = (if (tv) manager.getLeanbackLaunchIntentForPackage(pkg) else null)
        ?: manager.getLaunchIntentForPackage(pkg)
    var launchFailed by remember(intent?.component) { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = bottomPadding + 16.dp)
    ) {
        item { Label("Drama Live", 20, White, FontWeight.Bold) }
        item {
            Label(
                when {
                    !configured -> tr("Add your FG code, FG link or HTTPS M3U link in Settings → Providers → Drama Live.",
                        "أضف رمز FG أو رابطه أو رابط M3U من الإعدادات ← المصادر ← Drama Live.")
                    loading -> tr("Loading playlist…", "جارٍ تحميل القائمة…")
                    failed -> tr("The playlist service could not be loaded. Retry, use another M3U link, or open your saved playlist in Drama Live.",
                        "تعذر تحميل خدمة القائمة. أعد المحاولة أو استخدم رابط M3U آخر أو افتح قائمتك المحفوظة في Drama Live.")
                    else -> tr("This export contains no supported channels. Playlists that need a Drama Live session can be opened in the original app.",
                        "لا يحتوي هذا التصدير على قنوات مدعومة. يمكن فتح القوائم التي تتطلب جلسة Drama Live في التطبيق الأصلي.")
                }, 14, Muted, center = true, lines = 4
            )
        }
        if (intent != null) item {
            Action(tr("Open Drama Live", "فتح Drama Live"), primary = true) {
                launchFailed = runCatching { context.startActivity(intent) }.isFailure
            }
        }
        if (launchFailed) item { Label(tr("Could not open Drama Live", "تعذر فتح Drama Live"), 13, Coral) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(tr("Settings", "الإعدادات"), primary = intent == null, onClick = settings)
                if (configured && !loading) Action(tr("Retry", "إعادة المحاولة"), onClick = refresh)
            }
        }
    }
}
