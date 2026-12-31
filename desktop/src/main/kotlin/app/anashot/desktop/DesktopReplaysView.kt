package app.anashot.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.anashot.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val DESKTOP_REPLAY_PAGE_SIZE = 18
private val SkyBadge = Color(0xFF38BDF8)

@Composable
internal fun DesktopReplaysView(
    search: String,
    sofaEvents: List<SofascoreEvent>,
    arabic: Boolean,
    refreshNonce: Int,
    onSearchChange: (String) -> Unit,
    onPlayDirect: (title: String, subtitle: String, broadcasts: List<Broadcast>, preferred: Broadcast) -> Unit
) {
    val scope = rememberCoroutineScope()

    var selectedCompId by remember { mutableStateOf<String?>(null) }
    var selectedExactLabel by remember { mutableStateOf<String?>(null) }
    var allSeasonsModalOpen by remember { mutableStateOf(false) }

    var categories by remember { mutableStateOf(FootArchivesClient.knownCategories()) }
    var posts by remember { mutableStateOf<List<ReplayPost>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var nextStartIndex by remember { mutableStateOf<Int?>(null) }
    var localRetry by remember { mutableStateOf(0) }

    var activePickerPost by remember { mutableStateOf<ReplayPost?>(null) }

    var debouncedQuery by remember { mutableStateOf(search.trim()) }
    LaunchedEffect(search) {
        val trimmed = search.trim()
        if (trimmed.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(320L)
            debouncedQuery = trimmed
        }
    }

    val activeCurated = remember(selectedCompId) {
        FootArchivesParser.curatedCompetitions.firstOrNull { it.id == selectedCompId }
    }

    val matchingSeasonLabels = remember(activeCurated, categories) {
        if (activeCurated == null || categories.isEmpty()) emptyList()
        else {
            val targetNorm = normalizedToken(activeCurated.arabicPrefix)
            categories
                .filter { normalizedToken(it).contains(targetNorm) }
                .sortedWith(
                    compareByDescending<String> { desktopSeasonSortYear(it) }
                        .thenByDescending { it.length }
                )
        }
    }

    val effectiveLabel: String? = remember(debouncedQuery, selectedExactLabel, activeCurated, matchingSeasonLabels) {
        when {
            debouncedQuery.isNotEmpty() -> null
            !selectedExactLabel.isNullOrBlank() -> selectedExactLabel
            activeCurated != null -> matchingSeasonLabels.firstOrNull()
            else -> null
        }
    }

    LaunchedEffect(debouncedQuery, effectiveLabel, activeCurated?.id, refreshNonce, localRetry) {
        loading = true
        loadError = false
        nextStartIndex = null
        val force = refreshNonce > 0 || localRetry > 0
        val page = when {
            debouncedQuery.isNotEmpty() ->
                FootArchivesClient.search(debouncedQuery, startIndex = 1, limit = DESKTOP_REPLAY_PAGE_SIZE, force = force)
            effectiveLabel != null ->
                FootArchivesClient.listByLabel(effectiveLabel, startIndex = 1, limit = DESKTOP_REPLAY_PAGE_SIZE, force = force)
            activeCurated != null ->
                FootArchivesClient.search(activeCurated.defaultQuery, startIndex = 1, limit = DESKTOP_REPLAY_PAGE_SIZE, force = force)
            else ->
                FootArchivesClient.listLatest(startIndex = 1, limit = DESKTOP_REPLAY_PAGE_SIZE, force = force)
        }
        if (page != null) {
            posts = page.posts.distinctBy { it.id }
            if (page.labels.isNotEmpty()) categories = page.labels
            nextStartIndex = if (page.posts.size >= 4) page.nextStartCandidate else null
            loadError = false
        } else if (posts.isEmpty()) {
            loadError = true
        }
        loading = false
    }

    fun loadMore() {
        val start = nextStartIndex ?: return
        if (loading || loadingMore) return
        loadingMore = true
        scope.launch {
            val page = when {
                debouncedQuery.isNotEmpty() ->
                    FootArchivesClient.search(debouncedQuery, startIndex = start, limit = DESKTOP_REPLAY_PAGE_SIZE)
                effectiveLabel != null ->
                    FootArchivesClient.listByLabel(effectiveLabel, startIndex = start, limit = DESKTOP_REPLAY_PAGE_SIZE)
                activeCurated != null ->
                    FootArchivesClient.search(activeCurated.defaultQuery, startIndex = start, limit = DESKTOP_REPLAY_PAGE_SIZE)
                else ->
                    FootArchivesClient.listLatest(startIndex = start, limit = DESKTOP_REPLAY_PAGE_SIZE)
            }
            if (page == null || page.posts.isEmpty()) {
                nextStartIndex = null
            } else {
                val seen = posts.asSequence().map { it.id }.toHashSet()
                val fresh = page.posts.filterNot { it.id in seen }
                if (fresh.isEmpty()) {
                    nextStartIndex = null
                } else {
                    posts = posts + fresh
                    nextStartIndex = page.nextStartCandidate
                }
            }
            loadingMore = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // Top Bar: Competition chips + Search box
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LazyRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "all_replays") {
                        DesktopReplayChip(
                            label = if (arabic) "كل المباريات" else "All Replays",
                            selected = selectedCompId == null && selectedExactLabel == null && debouncedQuery.isEmpty()
                        ) {
                            selectedCompId = null
                            selectedExactLabel = null
                        }
                    }
                    if (categories.isNotEmpty()) {
                        item(key = "all_seasons") {
                            val customChosen = selectedExactLabel != null && selectedCompId == null
                            DesktopReplayChip(
                                label = if (customChosen) selectedExactLabel!!
                                else if (arabic) "كل المواسم (${categories.size})" else "All Seasons (${categories.size})",
                                selected = customChosen
                            ) {
                                allSeasonsModalOpen = true
                            }
                        }
                    }
                    items(FootArchivesParser.curatedCompetitions, key = { it.id }) { comp ->
                        val isSel = selectedCompId == comp.id && debouncedQuery.isEmpty()
                        DesktopReplayChip(
                            label = comp.display(arabic),
                            selected = isSel
                        ) {
                            if (isSel) {
                                selectedCompId = null
                                selectedExactLabel = null
                            } else {
                                selectedCompId = comp.id
                                selectedExactLabel = null
                            }
                        }
                    }
                }

                Spacer(Modifier.width(12.dp))

                DesktopReplaySearchInput(
                    value = search,
                    placeholder = if (arabic) "ابحث في الأرشيف عن فريق أو بطولة..." else "Search archive teams or cups...",
                    onValueChange = onSearchChange,
                    modifier = Modifier.width(270.dp)
                )
            }

            // Secondary Historical Season Ribbon (e.g. World Cup 2022 · 2018 · ... · 1998 · 1966)
            if (debouncedQuery.isEmpty() && matchingSeasonLabels.size >= 2) {
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(matchingSeasonLabels, key = { it }) { fullLabel ->
                        val active = (selectedExactLabel ?: matchingSeasonLabels.firstOrNull()) == fullLabel
                        val shortText = desktopExtractSeasonText(fullLabel) ?: fullLabel
                        DesktopReplayChip(
                            label = shortText,
                            selected = active,
                            compact = true
                        ) {
                            selectedExactLabel = fullLabel
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            when {
                loading && posts.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Lime)
                    }
                }

                posts.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DesktopLabel(
                                when {
                                    loadError -> if (arabic) "تعذر تحميل الأرشيف مؤقتاً" else "Replays temporarily unavailable"
                                    debouncedQuery.isNotEmpty() -> if (arabic) "لا توجد مباريات مطابقة في الأرشيف" else "No matching archive replays"
                                    else -> if (arabic) "لا توجد مباريات في هذا القسم" else "No replays in this category"
                                },
                                16,
                                Muted,
                                FontWeight.Bold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (selectedCompId != null || selectedExactLabel != null) {
                                    Surface(
                                        shape = Pill,
                                        color = Lime,
                                        modifier = Modifier.clickable {
                                            selectedCompId = null
                                            selectedExactLabel = null
                                        }
                                    ) {
                                        Text(
                                            if (arabic) "كل المباريات" else "All Replays",
                                            color = Navy,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                                Surface(
                                    shape = Pill,
                                    color = Panel,
                                    border = BorderStroke(1.dp, White.copy(alpha = 0.14f)),
                                    modifier = Modifier.clickable { localRetry++ }
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Lime, modifier = Modifier.size(16.dp))
                                        DesktopLabel(if (arabic) "إعادة المحاولة" else "Retry", 13, White, FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    val showHero = debouncedQuery.isEmpty() && posts.isNotEmpty()
                    val heroPost = if (showHero) {
                        posts.firstOrNull { it.hasNativeCapableMedia } ?: posts.first()
                    } else null
                    val gridPosts = if (heroPost != null) posts.filterNot { it.id == heroPost.id } else posts

                    LazyColumn(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        if (heroPost != null) {
                            item(key = "hero_${heroPost.id}") {
                                DesktopReplayHeroCard(
                                    post = heroPost,
                                    sofaEvents = sofaEvents,
                                    arabic = arabic,
                                    onClick = { activePickerPost = heroPost }
                                )
                            }
                        }

                        items(gridPosts.chunked(3), key = { row -> row.joinToString("_") { it.id } }) { rowPosts ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                rowPosts.forEach { item ->
                                    DesktopReplayPosterCard(
                                        post = item,
                                        sofaEvents = sofaEvents,
                                        arabic = arabic,
                                        modifier = Modifier.weight(1f),
                                        onClick = { activePickerPost = item }
                                    )
                                }
                                repeat(3 - rowPosts.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }

                        if (nextStartIndex != null) {
                            item(key = "load_more") {
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (loadingMore) {
                                        CircularProgressIndicator(color = Lime, modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                                    } else {
                                        Surface(
                                            shape = Pill,
                                            color = Panel,
                                            border = BorderStroke(1.dp, Lime.copy(alpha = 0.42f)),
                                            modifier = Modifier.clickable { loadMore() }
                                        ) {
                                            Text(
                                                if (arabic) "عرض المزيد من المباريات" else "Load More Matches",
                                                color = Lime,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (allSeasonsModalOpen) {
            DesktopAllSeasonsDialog(
                categories = categories,
                selectedLabel = selectedExactLabel,
                arabic = arabic,
                onSelect = { chosen ->
                    selectedCompId = null
                    selectedExactLabel = chosen
                    allSeasonsModalOpen = false
                },
                onDismiss = { allSeasonsModalOpen = false }
            )
        }

        activePickerPost?.let { post ->
            DesktopReplayPickerDialog(
                initialPost = post,
                sofaEvents = sofaEvents,
                arabic = arabic,
                onPlayDirect = { title, subtitle, broadcasts, preferred ->
                    activePickerPost = null
                    onPlayDirect(title, subtitle, broadcasts, preferred)
                },
                onDismiss = { activePickerPost = null }
            )
        }
    }
}

@Composable
private fun DesktopReplayChip(
    label: String,
    selected: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = Pill,
        color = if (selected) Lime else Panel,
        border = BorderStroke(1.dp, if (selected) Lime else White.copy(alpha = 0.10f)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            label,
            color = if (selected) Navy else Muted,
            fontSize = if (compact) 11.sp else 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(
                horizontal = if (compact) 12.dp else 15.dp,
                vertical = if (compact) 5.dp else 8.dp
            )
        )
    }
}

@Composable
private fun DesktopReplaySearchInput(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .height(40.dp)
            .clip(Pill)
            .background(Panel)
            .border(1.dp, White.copy(alpha = 0.10f), Pill)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = Dim, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) DesktopLabel(placeholder, 13, Dim)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = White, fontSize = 13.sp),
                cursorBrush = SolidColor(Lime),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "Clear",
                tint = Muted,
                modifier = Modifier.size(16.dp).clickable { onValueChange("") }
            )
        }
    }
}

@Composable
private fun DesktopReplayPosterImage(
    url: String?,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val loaded by produceState<LoadedDesktopImage?>(initialValue = null, url) {
        value = DesktopImageLoader.load(url, maxDim = 480)
    }
    Box(modifier) {
        DesktopMatchBackdrop()
        val bmp = loaded?.bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

@Composable
private fun DesktopReplayHeroCard(
    post: ReplayPost,
    sofaEvents: List<SofascoreEvent>,
    arabic: Boolean,
    onClick: () -> Unit
) {
    val (homeBadge, awayBadge) = remember(post.id, sofaEvents) { findDesktopTeamBadges(post, sofaEvents) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(212.dp)
            .clip(RoundedCornerShape(20.dp))
            .border(1.dp, Lime.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        DesktopReplayPosterImage(
            url = post.hdThumbnailUrl,
            contentDescription = post.displayTitle(arabic),
            modifier = Modifier.matchParentSize()
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Navy.copy(alpha = 0.35f),
                        0.5f to Navy.copy(alpha = 0.62f),
                        1f to Navy.copy(alpha = 0.96f)
                    )
                )
        )
        Column(
            Modifier.fillMaxSize().padding(22.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DesktopBadgePill(
                        listOfNotNull(post.competitionDisplay(arabic), post.seasonDisplay).joinToString(" · "),
                        highlighted = true
                    )
                    if (post.hasNativeCapableMedia) {
                        DesktopBadgePill(
                            post.bestDirectQuality?.let { "Direct $it" } ?: (if (arabic) "مباشر HD" else "Direct HD"),
                            highlighted = true,
                            accent = SkyBadge
                        )
                    } else {
                        DesktopBadgePill(desktopReplayPartsSummary(post, arabic))
                    }
                }
                desktopFormatDate(post.publishedUtcMs, arabic)?.let { dt ->
                    DesktopLabel(dt, 12, Muted, FontWeight.SemiBold)
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val home = post.homeDisplay(arabic)
                    val away = post.awayDisplay(arabic)
                    if (home != null && away != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DesktopTeamCrest(homeBadge, post.homeMark, home, 38.dp)
                            DesktopLabel("$home  vs  $away", 21, White, FontWeight.Black)
                            DesktopTeamCrest(awayBadge, post.awayMark, away, 38.dp)
                        }
                    } else {
                        DesktopLabel(post.title, 20, White, FontWeight.Black, lines = 2)
                    }
                    DesktopLabel(
                        if (arabic) "إعادة المباراة كاملة · FootArchives" else "Full Match Replay · FootArchives",
                        12,
                        Muted
                    )
                }

                Surface(shape = Pill, color = Lime) {
                    Row(
                        Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Navy, modifier = Modifier.size(20.dp))
                        DesktopLabel(if (arabic) "مشاهدة المباراة" else "Watch Replay", 13, Navy, FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopReplayPosterCard(
    post: ReplayPost,
    sofaEvents: List<SofascoreEvent>,
    arabic: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val (homeBadge, awayBadge) = remember(post.id, sofaEvents) { findDesktopTeamBadges(post, sofaEvents) }
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = Panel,
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(142.dp)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(PanelAlt)
            ) {
                DesktopReplayPosterImage(
                    url = post.hdThumbnailUrl,
                    contentDescription = post.displayTitle(arabic),
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.18f),
                                0.65f to Color.Black.copy(alpha = 0.25f),
                                1f to Panel.copy(alpha = 0.96f)
                            )
                        )
                )
                Row(
                    Modifier.align(Alignment.TopStart).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (post.hasNativeCapableMedia) {
                        DesktopBadgePill(
                            post.bestDirectQuality?.let { "Direct $it" } ?: "Direct HD",
                            highlighted = true,
                            accent = SkyBadge
                        )
                    } else {
                        DesktopBadgePill(desktopReplayPartsSummary(post, arabic))
                    }
                }
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Navy.copy(alpha = 0.78f))
                        .border(1.dp, Lime.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Lime, modifier = Modifier.size(22.dp))
                }
            }

            Column(
                Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DesktopLabel(
                        listOfNotNull(post.competitionDisplay(arabic), post.seasonDisplay).joinToString(" · "),
                        11,
                        Lime,
                        FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    desktopFormatDate(post.publishedUtcMs, arabic)?.let { dt ->
                        DesktopLabel(dt, 11, Dim)
                    }
                }
                val home = post.homeDisplay(arabic)
                val away = post.awayDisplay(arabic)
                if (home != null && away != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        DesktopTeamCrest(homeBadge, post.homeMark, home, 22.dp)
                        DesktopLabel("$home vs $away", 14, White, FontWeight.Bold, modifier = Modifier.weight(1f))
                        DesktopTeamCrest(awayBadge, post.awayMark, away, 22.dp)
                    }
                } else {
                    DesktopLabel(post.title, 14, White, FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun DesktopReplayPickerDialog(
    initialPost: ReplayPost,
    sofaEvents: List<SofascoreEvent>,
    arabic: Boolean,
    onPlayDirect: (title: String, subtitle: String, broadcasts: List<Broadcast>, preferred: Broadcast) -> Unit,
    onDismiss: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    var resolvedPost by remember(initialPost.id) { mutableStateOf(initialPost) }
    var resolving by remember(initialPost.id) {
        mutableStateOf(initialPost.hasResolvableHostedPlayer && !initialPost.hasDirectMedia)
    }

    LaunchedEffect(initialPost.id) {
        if (initialPost.hasResolvableHostedPlayer) {
            resolving = true
            resolvedPost = FootArchivesClient.resolvePlayablePost(initialPost)
            resolving = false
        }
    }

    val groups = remember(resolvedPost) { resolvedPost.groupedPlayableMedia() }
    val (homeBadge, awayBadge) = remember(resolvedPost.id, sofaEvents) { findDesktopTeamBadges(resolvedPost, sofaEvents) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.74f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(min = 500.dp, max = 640.dp)
                .heightIn(max = 680.dp)
                .padding(24.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(22.dp),
            color = Panel,
            border = BorderStroke(1.dp, White.copy(alpha = 0.12f))
        ) {
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        DesktopLabel(
                            if (arabic) "مشاهدة إعادة المباراة" else "Watch Full Match Replay",
                            18,
                            White,
                            FontWeight.Black
                        )
                        DesktopLabel(
                            listOfNotNull(resolvedPost.competitionDisplay(arabic), resolvedPost.seasonDisplay).joinToString(" · "),
                            12,
                            Lime,
                            FontWeight.SemiBold
                        )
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

                Spacer(Modifier.height(14.dp))

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = PanelAlt,
                    border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val home = resolvedPost.homeDisplay(arabic)
                        val away = resolvedPost.awayDisplay(arabic)
                        if (home != null && away != null) {
                            DesktopTeamCrest(homeBadge, resolvedPost.homeMark, home, 34.dp)
                            DesktopLabel("$home  vs  $away", 16, White, FontWeight.Black, modifier = Modifier.weight(1f))
                            DesktopTeamCrest(awayBadge, resolvedPost.awayMark, away, 34.dp)
                        } else {
                            DesktopLabel(resolvedPost.title, 15, White, FontWeight.Bold, lines = 2)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (resolving) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(color = Lime, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            DesktopLabel(
                                if (arabic) "جارٍ استخراج روابط الفيديو المباشرة..." else "Extracting direct HD video streams...",
                                13,
                                Lime,
                                FontWeight.SemiBold
                            )
                        }
                    }

                    if (groups.isEmpty() && !resolving) {
                        Surface(
                            shape = Pill,
                            color = Lime,
                            modifier = Modifier.clickable {
                                runCatching { uriHandler.openUri(resolvedPost.pageUrl) }
                            }
                        ) {
                            Text(
                                if (arabic) "فتح على FootArchives ↗" else "Open on FootArchives ↗",
                                color = Navy,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                            )
                        }
                    }

                    groups.forEach { group ->
                        Surface(
                            shape = RoundedCornerShape(15.dp),
                            color = Navy,
                            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DesktopLabel(group.label(arabic), 14, White, FontWeight.Black)
                                    if (group.directOptions.isNotEmpty()) {
                                        DesktopBadgePill(
                                            if (arabic) "مشغل التطبيق libmpv" else "Native libmpv",
                                            highlighted = true,
                                            accent = SkyBadge
                                        )
                                    } else if (group.webOptions.isNotEmpty()) {
                                        DesktopBadgePill("${group.webOptions.first().hostLabel} ↗")
                                    }
                                }

                                // Direct MP4/HLS/DASH options -> play inside DesktopMpvPlayer!
                                if (group.directOptions.isNotEmpty()) {
                                    Row(
                                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        group.directOptions.forEachIndexed { idx, opt ->
                                            val qLabel = opt.quality ?: opt.format?.name ?: "HD"
                                            val isPrimary = idx == 0
                                            Surface(
                                                shape = Pill,
                                                color = if (isPrimary) Lime else PanelAlt,
                                                border = BorderStroke(1.dp, if (isPrimary) Lime else White.copy(alpha = 0.14f)),
                                                modifier = Modifier.clickable {
                                                    val built = FootArchivesDirectPlayback.buildPlayableFixture(
                                                        post = resolvedPost,
                                                        group = group,
                                                        chosenOption = opt,
                                                        homeBadgeUrl = homeBadge,
                                                        awayBadgeUrl = awayBadge,
                                                        ar = arabic
                                                    )
                                                    if (built != null) {
                                                        val (fx, pref) = built
                                                        onPlayDirect(
                                                            resolvedPost.displayTitle(arabic),
                                                            listOfNotNull(
                                                                resolvedPost.competitionDisplay(arabic),
                                                                group.label(arabic)
                                                            ).joinToString(" · "),
                                                            fx.broadcasts,
                                                            pref
                                                        )
                                                    }
                                                }
                                            ) {
                                                Row(
                                                    Modifier.padding(horizontal = 15.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.PlayArrow,
                                                        contentDescription = null,
                                                        tint = if (isPrimary) Navy else Lime,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    DesktopLabel(
                                                        if (isPrimary) {
                                                            (if (arabic) "تشغيل " else "Play ") + "${group.label(arabic)} · $qLabel"
                                                        } else {
                                                            qLabel
                                                        },
                                                        13,
                                                        if (isPrimary) Navy else White,
                                                        FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Web embed options -> launch safely in browser (never pass HTML player pages to libmpv)
                                group.webOptions.forEach { embed ->
                                    val safeHttps = embed.url.takeIf { it.toHttpUrlOrNull()?.isHttps == true }
                                    if (safeHttps != null) {
                                        Surface(
                                            shape = Pill,
                                            color = if (group.directOptions.isEmpty()) Lime.copy(alpha = 0.16f) else PanelAlt,
                                            border = BorderStroke(
                                                1.dp,
                                                if (group.directOptions.isEmpty()) Lime.copy(alpha = 0.5f) else White.copy(alpha = 0.12f)
                                            ),
                                            modifier = Modifier.clickable {
                                                runCatching { uriHandler.openUri(safeHttps) }
                                            }
                                        ) {
                                            Row(
                                                Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                DesktopLabel(
                                                    if (arabic) "مشاهدة ${group.label(true)} على ${embed.hostLabel} ↗"
                                                    else "Watch ${group.label(false)} on ${embed.hostLabel} ↗",
                                                    13,
                                                    if (group.directOptions.isEmpty()) Lime else White,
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
            }
        }
    }
}

@Composable
private fun DesktopAllSeasonsDialog(
    categories: List<String>,
    selectedLabel: String?,
    arabic: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var filterText by remember { mutableStateOf("") }
    val filtered = remember(categories, filterText) {
        val q = normalizedToken(FootArchivesParser.toFootArchivesSearchQuery(filterText))
        val rawNorm = normalizedToken(filterText)
        val sorted = categories.sortedWith(
            compareByDescending<String> { desktopSeasonSortYear(it) }.thenBy { it }
        )
        if (rawNorm.isEmpty()) sorted
        else sorted.filter { cat ->
            val cNorm = normalizedToken(cat)
            cNorm.contains(rawNorm) || (q.isNotEmpty() && cNorm.contains(q))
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
                .width(560.dp)
                .heightIn(max = 640.dp)
                .padding(24.dp)
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(22.dp),
            color = Panel,
            border = BorderStroke(1.dp, White.copy(alpha = 0.12f))
        ) {
            Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    DesktopLabel(
                        if (arabic) "كل البطولات والمواسم (${filtered.size})" else "All Competitions & Seasons (${filtered.size})",
                        17,
                        White,
                        FontWeight.Black
                    )
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(White.copy(alpha = 0.08f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = White, modifier = Modifier.size(17.dp))
                    }
                }

                DesktopReplaySearchInput(
                    value = filterText,
                    placeholder = if (arabic) "ابحث عن بطولة أو سنة (مثل 1998، كأس العالم)..." else "Filter tournament or year (e.g. 1998, World Cup)...",
                    onValueChange = { filterText = it },
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it }) { cat ->
                        val isChosen = cat == selectedLabel
                        Surface(
                            shape = RoundedCornerShape(11.dp),
                            color = if (isChosen) Lime.copy(alpha = 0.16f) else Navy,
                            border = BorderStroke(1.dp, if (isChosen) Lime.copy(alpha = 0.5f) else White.copy(alpha = 0.07f)),
                            modifier = Modifier.fillMaxWidth().clickable { onSelect(cat) }
                        ) {
                            DesktopLabel(
                                cat,
                                13,
                                if (isChosen) Lime else White,
                                if (isChosen) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private val DESKTOP_SEASON_REGEX = Regex("""((?:19|20)\d{2}(?:/(?:19|20)\d{2})?)""")

private fun desktopExtractSeasonText(label: String): String? =
    DESKTOP_SEASON_REGEX.find(label)?.groupValues?.get(1)

private fun desktopSeasonSortYear(label: String): Int =
    DESKTOP_SEASON_REGEX.find(label)?.groupValues?.get(1)?.take(4)?.toIntOrNull() ?: 0

private fun desktopReplayPartsSummary(post: ReplayPost, ar: Boolean): String {
    val groups = post.groupedPlayableMedia()
    return when {
        groups.any { it.part == ReplayPart.FULL_MATCH } ->
            if (ar) "المباراة كاملة" else "Full Match"
        groups.any { it.part == ReplayPart.FIRST_HALF } && groups.any { it.part == ReplayPart.SECOND_HALF } ->
            if (ar) "شوطين كاملين" else "1st & 2nd Half"
        groups.size >= 2 ->
            if (ar) "${groups.size} أجزاء" else "${groups.size} Parts"
        else -> if (ar) "مشغل ويب" else "Web Player"
    }
}

private fun desktopFormatDate(utcMs: Long?, ar: Boolean): String? {
    if (utcMs == null || utcMs <= 0L) return null
    return runCatching {
        val locale = if (ar) Locale("ar") else Locale.US
        SimpleDateFormat("d MMM yyyy", locale).format(Date(utcMs))
    }.getOrNull()
}

private fun findDesktopTeamBadges(post: ReplayPost, sofaEvents: List<SofascoreEvent>): Pair<String?, String?> {
    if (sofaEvents.isEmpty()) return null to null
    val homeCandidates = listOfNotNull(post.parsedTitle.homeEn, post.parsedTitle.homeAr)
        .map(::normalizedToken)
        .filter { it.length >= 3 }
    val awayCandidates = listOfNotNull(post.parsedTitle.awayEn, post.parsedTitle.awayAr)
        .map(::normalizedToken)
        .filter { it.length >= 3 }
    if (homeCandidates.isEmpty() && awayCandidates.isEmpty()) return null to null

    var homeBadge: String? = null
    var awayBadge: String? = null

    for (ev in sofaEvents) {
        val evHomeTokens = listOfNotNull(ev.homeName, ev.homeShort, ev.homeNameAr, ev.homeShortAr).map(::normalizedToken)
        val evAwayTokens = listOfNotNull(ev.awayName, ev.awayShort, ev.awayNameAr, ev.awayShortAr).map(::normalizedToken)
        if (homeBadge == null && homeCandidates.any { it in evHomeTokens }) homeBadge = ev.homeBadgeUrl
        if (homeBadge == null && homeCandidates.any { it in evAwayTokens }) homeBadge = ev.awayBadgeUrl
        if (awayBadge == null && awayCandidates.any { it in evHomeTokens }) awayBadge = ev.homeBadgeUrl
        if (awayBadge == null && awayCandidates.any { it in evAwayTokens }) awayBadge = ev.awayBadgeUrl
        if (homeBadge != null && awayBadge != null) break
    }
    return homeBadge to awayBadge
}
