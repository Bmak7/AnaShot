package app.anashot

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val REPLAY_PAGE_SIZE = 18

private data class EmbeddedReplaySession(
    val post: ReplayPost,
    val groups: List<ReplayMediaGroup>,
    val activeEmbed: ReplayMediaOption,
    val activePartLabel: String
)

/**
 * Full-Match Replay Archive Screen powered by FootArchives (`https://www.footarchives.com`).
 *
 * Tailored across all 4 Android form factors:
 * - **Phone (`COMPACT`)**: Competition & season chips, hero highlight, rich 1-column replay cards, bottom sheet picker.
 * - **Foldable & Tablet (`MEDIUM` / `EXPANDED`)**: 2–3 column cinema poster grid, docked side-inspector sheet.
 * - **Android TV (`TV`)**: Full 10-foot D-pad focus rings, overscan margins, couch typography, and in-app fullscreen player.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReplaysScreen(
    searchQuery: String,
    sofaEvents: List<SofascoreEvent>,
    filterFocus: FocusRequester,
    bottomPadding: Dp,
    refreshNonce: Int,
    onPlayDirect: (Fixture, Broadcast) -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val sidePad = metrics.horizontalPadding
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var selectedCompId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedExactLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var allCategoriesOpen by rememberSaveable { mutableStateOf(false) }

    var categories by remember { mutableStateOf(FootArchivesClient.knownCategories()) }
    var posts by remember { mutableStateOf<List<ReplayPost>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var nextStartIndex by remember { mutableStateOf<Int?>(null) }
    var localRetry by remember { mutableIntStateOf(0) }

    var activePickerPost by remember { mutableStateOf<ReplayPost?>(null) }
    var activeEmbedSession by remember { mutableStateOf<EmbeddedReplaySession?>(null) }

    // Debounce user typing slightly so live search doesn't spam requests per keystroke
    var debouncedQuery by remember { mutableStateOf(searchQuery.trim()) }
    LaunchedEffect(searchQuery) {
        val trimmed = searchQuery.trim()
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

    // Matching season labels for the chosen curated competition (sorted newest season first)
    val matchingSeasonLabels = remember(activeCurated, categories) {
        if (activeCurated == null || categories.isEmpty()) emptyList()
        else {
            val targetNorm = normalizedToken(activeCurated.arabicPrefix)
            categories
                .filter { normalizedToken(it).contains(targetNorm) }
                .sortedWith(
                    compareByDescending<String> { extractSeasonSortYear(it) }
                        .thenByDescending { it.length }
                )
        }
    }

    // Effective Blogger category label to fetch when not doing a free-text search
    val effectiveLabel: String? = remember(debouncedQuery, selectedExactLabel, activeCurated, matchingSeasonLabels) {
        when {
            debouncedQuery.isNotEmpty() -> null
            !selectedExactLabel.isNullOrBlank() -> selectedExactLabel
            activeCurated != null -> matchingSeasonLabels.firstOrNull()
            else -> null
        }
    }

    // Initial / filter-changed fetch
    LaunchedEffect(debouncedQuery, effectiveLabel, activeCurated?.id, refreshNonce, localRetry) {
        loading = true
        loadError = false
        nextStartIndex = null
        val force = refreshNonce > 0 || localRetry > 0
        val page = when {
            debouncedQuery.isNotEmpty() ->
                FootArchivesClient.search(debouncedQuery, startIndex = 1, limit = REPLAY_PAGE_SIZE, force = force)
            effectiveLabel != null ->
                FootArchivesClient.listByLabel(effectiveLabel, startIndex = 1, limit = REPLAY_PAGE_SIZE, force = force)
            activeCurated != null ->
                FootArchivesClient.search(activeCurated.defaultQuery, startIndex = 1, limit = REPLAY_PAGE_SIZE, force = force)
            else ->
                FootArchivesClient.listLatest(startIndex = 1, limit = REPLAY_PAGE_SIZE, force = force)
        }
        if (page != null) {
            posts = page.posts.distinctBy { it.id }
            if (page.labels.isNotEmpty()) categories = page.labels
            nextStartIndex = if (page.posts.size >= 4) page.nextStartCandidate else null
            loadError = false
        } else {
            if (posts.isEmpty()) loadError = true
        }
        loading = false
        runCatching { listState.scrollToItem(0) }
    }

    fun loadMore() {
        val start = nextStartIndex ?: return
        if (loading || loadingMore) return
        loadingMore = true
        scope.launch {
            val page = when {
                debouncedQuery.isNotEmpty() ->
                    FootArchivesClient.search(debouncedQuery, startIndex = start, limit = REPLAY_PAGE_SIZE)
                effectiveLabel != null ->
                    FootArchivesClient.listByLabel(effectiveLabel, startIndex = start, limit = REPLAY_PAGE_SIZE)
                activeCurated != null ->
                    FootArchivesClient.search(activeCurated.defaultQuery, startIndex = start, limit = REPLAY_PAGE_SIZE)
                else ->
                    FootArchivesClient.listLatest(startIndex = start, limit = REPLAY_PAGE_SIZE)
            }
            if (page == null || page.posts.isEmpty()) {
                nextStartIndex = null
            } else {
                val existingIds = posts.asSequence().map { it.id }.toHashSet()
                val fresh = page.posts.filterNot { it.id in existingIds }
                if (fresh.isEmpty()) {
                    // Stop cleanly when Blogger repeats already-seen posts
                    nextStartIndex = null
                } else {
                    posts = posts + fresh
                    nextStartIndex = page.nextStartCandidate
                }
            }
            loadingMore = false
        }
    }

    BackHandler(selectedExactLabel != null || selectedCompId != null) {
        if (selectedExactLabel != null && selectedCompId != null && matchingSeasonLabels.firstOrNull() != selectedExactLabel) {
            selectedExactLabel = null
        } else {
            selectedExactLabel = null
            selectedCompId = null
        }
    }

    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize()) {
            // 1. Primary Competition Hub Ribbon
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = sidePad, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ReplayFilterPill(
                    label = tr("All Replays", "كل المباريات"),
                    selected = selectedCompId == null && selectedExactLabel == null && debouncedQuery.isEmpty(),
                    modifier = Modifier.focusRequester(filterFocus)
                ) {
                    selectedCompId = null
                    selectedExactLabel = null
                }

                if (categories.isNotEmpty()) {
                    val customLabelSelected = selectedExactLabel != null && selectedCompId == null
                    ReplayFilterPill(
                        label = if (customLabelSelected) {
                            selectedExactLabel!!
                        } else {
                            tr("All Seasons (${categories.size})", "كل المواسم (${categories.size})")
                        },
                        selected = customLabelSelected,
                        leadingIcon = Icons.Default.EmojiEvents
                    ) {
                        allCategoriesOpen = true
                    }
                }

                FootArchivesParser.curatedCompetitions.forEach { comp ->
                    val isSelected = selectedCompId == comp.id && debouncedQuery.isEmpty()
                    ReplayFilterPill(
                        label = comp.display(ar),
                        selected = isSelected
                    ) {
                        if (isSelected) {
                            selectedCompId = null
                            selectedExactLabel = null
                        } else {
                            selectedCompId = comp.id
                            selectedExactLabel = null
                        }
                    }
                }
            }

            // 2. Historical Season Sub-Ribbon (e.g. World Cup 2022 · 2018 · ... · 1998 · 1966, or UCL 1991–2027!)
            if (debouncedQuery.isEmpty() && matchingSeasonLabels.size >= 2) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = sidePad, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.History,
                        contentDescription = null,
                        tint = Lime,
                        modifier = Modifier.size(15.dp)
                    )
                    matchingSeasonLabels.forEach { fullLabel ->
                        val active = (selectedExactLabel ?: matchingSeasonLabels.firstOrNull()) == fullLabel
                        val shortSeason = extractSeasonBadgeText(fullLabel) ?: fullLabel
                        ReplayFilterPill(
                            label = shortSeason,
                            selected = active,
                            compact = true
                        ) {
                            selectedExactLabel = fullLabel
                        }
                    }
                }
            }

            // Active search indicator banner when English->Arabic query translation assisted
            if (debouncedQuery.isNotEmpty()) {
                val translated = remember(debouncedQuery) {
                    FootArchivesParser.toFootArchivesSearchQuery(debouncedQuery)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = sidePad, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Search, null, tint = Lime, modifier = Modifier.size(15.dp))
                    val caption = if (!ar && translated != debouncedQuery) {
                        "Searching archive for \"$debouncedQuery\" ($translated)"
                    } else {
                        tr("Archive results for \"$debouncedQuery\"", "نتائج الأرشيف عن «$debouncedQuery»")
                    }
                    Label(caption, 12, Muted)
                }
            }

            // 3. Virtualized Main Scrollable Replay Feed (LazyColumn for 120fps scrolling)
            when {
                loading && posts.isEmpty() -> {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = sidePad, vertical = 8.dp)
                            .padding(bottom = bottomPadding)
                    ) {
                        ReplaysShimmerGrid(metrics)
                    }
                }

                posts.isEmpty() -> {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = sidePad, vertical = 8.dp)
                            .padding(bottom = bottomPadding),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        EmptyReplaysState(
                            isError = loadError,
                            searching = debouncedQuery.isNotEmpty(),
                            filtered = selectedCompId != null || selectedExactLabel != null,
                            onReset = {
                                selectedCompId = null
                                selectedExactLabel = null
                            },
                            onRetry = { localRetry++ }
                        )
                    }
                }

                else -> {
                    val showHero = debouncedQuery.isEmpty() && posts.isNotEmpty()
                    val heroPost = remember(posts, showHero) {
                        if (showHero) posts.firstOrNull { it.hasNativeCapableMedia } ?: posts.first()
                        else null
                    }
                    val gridPosts = remember(posts, heroPost?.id) {
                        if (heroPost != null) posts.filterNot { it.id == heroPost.id } else posts
                    }
                    val cols = when {
                        metrics.isTv -> 3
                        metrics.widthDp >= 1060 -> 3
                        metrics.isTabletOrWide -> 2
                        else -> 1
                    }
                    val chunkedRows = remember(gridPosts, cols) { gridPosts.chunked(cols) }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = sidePad,
                            end = sidePad,
                            top = 8.dp,
                            bottom = bottomPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(if (tv) 18.dp else 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (heroPost != null) {
                            item(key = "hero:${heroPost.id}", contentType = "hero") {
                                ReplayHeroCard(
                                    post = heroPost,
                                    sofaEvents = sofaEvents,
                                    onClick = { activePickerPost = heroPost }
                                )
                            }
                        }

                        items(
                            items = chunkedRows,
                            key = { row -> "row:${row.first().id}" },
                            contentType = { if (cols == 1) "compact_row" else "poster_row" }
                        ) { rowPosts ->
                            if (cols == 1) {
                                ReplayCompactCard(
                                    post = rowPosts.first(),
                                    sofaEvents = sofaEvents,
                                    onClick = { activePickerPost = rowPosts.first() }
                                )
                            } else {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(if (tv) 18.dp else 14.dp)
                                ) {
                                    rowPosts.forEach { item ->
                                        ReplayPosterGridCard(
                                            post = item,
                                            sofaEvents = sofaEvents,
                                            modifier = Modifier.weight(1f),
                                            onClick = { activePickerPost = item }
                                        )
                                    }
                                    repeat(cols - rowPosts.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }

                        if (nextStartIndex != null) {
                            item(key = "load_more", contentType = "load_more") {
                                Box(
                                    Modifier.fillMaxWidth().padding(top = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (loadingMore) {
                                        CircularProgressIndicator(
                                            color = Lime,
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    } else {
                                        Action(
                                            text = tr("Load more matches", "عرض المزيد من المباريات"),
                                            icon = { Icon(Icons.Default.ExpandMore, null, Modifier.size(19.dp), tint = it) },
                                            onClick = ::loadMore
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

    if (tv) {
        body()
    } else {
        PullToRefreshBox(
            isRefreshing = loading && posts.isNotEmpty(),
            onRefresh = { localRetry++ },
            modifier = Modifier.fillMaxSize()
        ) {
            body()
        }
    }

    // All 360+ Archive Competitions & Classic Seasons Sheet
    if (allCategoriesOpen) {
        AllArchiveCategoriesSheet(
            categories = categories,
            selectedLabel = selectedExactLabel,
            onSelectLabel = { chosen ->
                selectedCompId = null
                selectedExactLabel = chosen
                allCategoriesOpen = false
            },
            onDismiss = { allCategoriesOpen = false }
        )
    }

    // Part & Quality Picker Sheet (resolves megas4 hosted players on-demand)
    activePickerPost?.let { targetPost ->
        ReplayOptionsSheet(
            initialPost = targetPost,
            sofaEvents = sofaEvents,
            onPlayDirect = { fx, preferred ->
                activePickerPost = null
                onPlayDirect(fx, preferred)
            },
            onPlayEmbed = { resolvedPost, groups, embedOption, partLabel ->
                activePickerPost = null
                activeEmbedSession = EmbeddedReplaySession(
                    post = resolvedPost,
                    groups = groups,
                    activeEmbed = embedOption,
                    activePartLabel = partLabel
                )
            },
            onDismiss = { activePickerPost = null }
        )
    }

    // In-App Fullscreen Embedded Web Player (Dailymotion & HTTPS iframe embeds)
    activeEmbedSession?.let { session ->
        EmbeddedReplayPlayerDialog(
            session = session,
            onSwitchEmbed = { nextEmbed, nextPartLabel ->
                activeEmbedSession = session.copy(
                    activeEmbed = nextEmbed,
                    activePartLabel = nextPartLabel
                )
            },
            onDismiss = { activeEmbedSession = null }
        )
    }
}

@Composable
private fun ReplayFilterPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    val bg = if (selected) Lime else Panel.copy(alpha = 0.86f)
    val fg = if (selected) Navy else White
    Row(
        modifier
            .height(if (compact) 31.dp else 36.dp)
            .border(
                1.dp,
                if (selected) Lime else White.copy(alpha = 0.11f),
                Pill
            )
            .action(Pill, bg, click = onClick)
            .padding(horizontal = if (compact) 11.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                leadingIcon,
                contentDescription = null,
                tint = if (selected) Navy else Lime,
                modifier = Modifier.size(15.dp)
            )
        }
        Label(
            value = label,
            size = if (compact) 11 else 12,
            color = fg,
            weight = if (selected) FontWeight.Black else FontWeight.SemiBold
        )
    }
}

@Composable
private fun ReplayHeroCard(
    post: ReplayPost,
    sofaEvents: List<SofascoreEvent>,
    onClick: () -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val metrics = LocalWindowMetrics.current
    val shape = RoundedCornerShape(if (tv) 26.dp else 22.dp)
    val (homeBadge, awayBadge) = remember(post.id, sofaEvents) { findTeamBadges(post, sofaEvents) }
    val heroHeight = when (metrics.formFactor) {
        FormFactor.TV -> 244.dp
        FormFactor.EXPANDED -> 236.dp
        FormFactor.MEDIUM -> 212.dp
        FormFactor.COMPACT -> 204.dp
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(heroHeight)
            .border(1.dp, Lime.copy(alpha = 0.26f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
    ) {
        ReplayPosterArtwork(
            imageUrl = post.hdThumbnailUrl,
            contentDescription = post.displayTitle(ar),
            modifier = Modifier.matchParentSize()
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Navy.copy(alpha = 0.42f),
                        0.42f to Navy.copy(alpha = 0.56f),
                        1f to Navy.copy(alpha = 0.96f)
                    )
                )
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Navy.copy(alpha = 0.86f),
                        0.65f to Navy.copy(alpha = 0.35f),
                        1f to Color.Transparent
                    )
                )
        )

        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = if (tv) 24.dp else 18.dp, vertical = if (tv) 20.dp else 16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top badge bar
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SourceBadgePill(
                        text = listOfNotNull(post.competitionDisplay(ar), post.seasonDisplay).joinToString(" · "),
                        highlighted = true,
                        accent = Lime
                    )
                    if (post.hasNativeCapableMedia) {
                        SourceBadgePill(
                            text = tr("Direct HD", "بث مباشر HD"),
                            highlighted = true,
                            accent = Sky
                        )
                        QualityBadgePill(post.bestDirectQuality ?: "720p")
                    } else {
                        SourceBadgePill(
                            text = replayPartsSummary(post, ar),
                            highlighted = false
                        )
                    }
                }
                formatArchiveDate(post.publishedUtcMs, ar)?.let { dateText ->
                    Label(dateText, 11, Muted, FontWeight.SemiBold)
                }
            }

            // Bottom match teams & primary Watch CTA
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val home = post.homeDisplay(ar)
                    val away = post.awayDisplay(ar)
                    if (home != null && away != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TeamCrest(homeBadge, post.homeMark, home, if (tv) 38.dp else 32.dp)
                            Label(
                                value = "$home  vs  $away",
                                size = if (tv) 22 else if (metrics.isTabletOrWide) 20 else 17,
                                color = White,
                                weight = FontWeight.Black,
                                lines = 2,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            TeamCrest(awayBadge, post.awayMark, away, if (tv) 38.dp else 32.dp)
                        }
                    } else {
                        Label(
                            value = post.title,
                            size = if (tv) 21 else 17,
                            color = White,
                            weight = FontWeight.Black,
                            lines = 2
                        )
                    }
                    Label(
                        value = tr("Full Match Replay · FootArchives", "إعادة المباراة كاملة · FootArchives"),
                        size = 12,
                        color = Muted
                    )
                }

                Row(
                    Modifier
                        .height(if (tv) 44.dp else 40.dp)
                        .background(Lime, Pill)
                        .padding(horizontal = if (tv) 18.dp else 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = Navy, modifier = Modifier.size(20.dp))
                    Label(tr("Watch Replay", "مشاهدة"), if (tv) 14 else 13, Navy, FontWeight.Black)
                }
            }
        }
    }
}

@Composable
private fun ReplayCompactCard(
    post: ReplayPost,
    sofaEvents: List<SofascoreEvent>,
    onClick: () -> Unit
) {
    val ar = LocalArabic.current
    val shape = RoundedCornerShape(18.dp)
    val (homeBadge, awayBadge) = remember(post.id, sofaEvents) { findTeamBadges(post, sofaEvents) }

    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, White.copy(alpha = 0.09f), shape)
            .action(shape, Panel, click = onClick)
            .padding(11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 16:9 Thumbnail Preview with Play Badge
        Box(
            Modifier
                .width(132.dp)
                .height(78.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(PanelAlt)
                .border(1.dp, White.copy(alpha = 0.08f), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center
        ) {
            ReplayPosterArtwork(
                imageUrl = post.hdThumbnailUrl,
                contentDescription = post.displayTitle(ar),
                modifier = Modifier.matchParentSize()
            )
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.24f))
            )
            Box(
                Modifier
                    .size(32.dp)
                    .background(Navy.copy(alpha = 0.78f), CircleShape)
                    .border(1.dp, Lime.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, null, tint = Lime, modifier = Modifier.size(18.dp))
            }
            if (post.hasNativeCapableMedia) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                ) {
                    QualityBadgePill(post.bestDirectQuality ?: "HD")
                }
            }
        }

        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Label(
                    value = listOfNotNull(post.competitionDisplay(ar), post.seasonDisplay).joinToString(" · "),
                    size = 11,
                    color = Lime,
                    weight = FontWeight.Bold,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }

            val home = post.homeDisplay(ar)
            val away = post.awayDisplay(ar)
            if (home != null && away != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TeamCrest(homeBadge, post.homeMark, home, 20.dp)
                    Label("$home vs $away", 14, White, FontWeight.Bold, lines = 2, modifier = Modifier.weight(1f, fill = false))
                    TeamCrest(awayBadge, post.awayMark, away, 20.dp)
                }
            } else {
                Label(post.title, 14, White, FontWeight.Bold, lines = 2)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SourceBadgePill(
                    text = if (post.hasNativeCapableMedia) tr("Native Player", "مشغل مباشر")
                    else replayPartsSummary(post, ar),
                    highlighted = post.hasNativeCapableMedia,
                    accent = Sky
                )
                formatArchiveDate(post.publishedUtcMs, ar)?.let { dt ->
                    Label(dt, 11, Dim)
                }
            }
        }
    }
}

@Composable
private fun ReplayPosterGridCard(
    post: ReplayPost,
    sofaEvents: List<SofascoreEvent>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val shape = RoundedCornerShape(20.dp)
    val (homeBadge, awayBadge) = remember(post.id, sofaEvents) { findTeamBadges(post, sofaEvents) }

    Column(
        modifier
            .border(1.dp, White.copy(alpha = 0.09f), shape)
            .action(shape, Panel, scaleOnTvFocus = true, click = onClick)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (tv) 152.dp else 144.dp)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(PanelAlt)
        ) {
            ReplayPosterArtwork(
                imageUrl = post.hdThumbnailUrl,
                contentDescription = post.displayTitle(ar),
                modifier = Modifier.matchParentSize()
            )
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.18f),
                            0.6f to Color.Black.copy(alpha = 0.25f),
                            1f to Panel.copy(alpha = 0.95f)
                        )
                    )
            )
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (post.hasNativeCapableMedia) {
                    SourceBadgePill(
                        text = tr("Direct HD", "مباشر HD"),
                        highlighted = true,
                        accent = Sky
                    )
                    QualityBadgePill(post.bestDirectQuality ?: "720p")
                } else {
                    SourceBadgePill(
                        text = replayPartsSummary(post, ar),
                        highlighted = false
                    )
                }
            }
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(if (tv) 46.dp else 42.dp)
                    .background(Navy.copy(alpha = 0.78f), CircleShape)
                    .border(1.2.dp, Lime.copy(alpha = 0.72f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, null, tint = Lime, modifier = Modifier.size(24.dp))
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Label(
                    value = listOfNotNull(post.competitionDisplay(ar), post.seasonDisplay).joinToString(" · "),
                    size = 11,
                    color = Lime,
                    weight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                formatArchiveDate(post.publishedUtcMs, ar)?.let { dt ->
                    Label(dt, 11, Dim)
                }
            }

            val home = post.homeDisplay(ar)
            val away = post.awayDisplay(ar)
            if (home != null && away != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    TeamCrest(homeBadge, post.homeMark, home, 22.dp)
                    Label(
                        value = "$home vs $away",
                        size = if (tv) 15 else 14,
                        color = White,
                        weight = FontWeight.Bold,
                        lines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    TeamCrest(awayBadge, post.awayMark, away, 22.dp)
                }
            } else {
                Label(
                    value = post.title,
                    size = if (tv) 15 else 14,
                    color = White,
                    weight = FontWeight.Bold,
                    lines = 1
                )
            }
        }
    }
}

@Composable
private fun ReplayPosterArtwork(
    imageUrl: String?,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val clean = imageUrl?.trim()?.takeIf { it.startsWith("http") }
    if (clean == null) {
        Box(modifier) { MatchBackdrop(isLive = false) }
        return
    }
    val context = LocalContext.current
    val request = remember(clean) {
        ImageRequest.Builder(context)
            .data(clean)
            .addHeader("User-Agent", "okhttp/4.12.0")
            .crossfade(true)
            .build()
    }
    Box(modifier) {
        MatchBackdrop(isLive = false)
        SubcomposeAsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
        ) {
            if (painter.state is AsyncImagePainter.State.Success) {
                SubcomposeAsyncImageContent()
            }
        }
    }
}

@Composable
private fun ReplayOptionsSheet(
    initialPost: ReplayPost,
    sofaEvents: List<SofascoreEvent>,
    onPlayDirect: (Fixture, Broadcast) -> Unit,
    onPlayEmbed: (ReplayPost, List<ReplayMediaGroup>, ReplayMediaOption, String) -> Unit,
    onDismiss: () -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val context = LocalContext.current
    val firstActionFocus = remember { FocusRequester() }

    var resolvedPost by remember(initialPost.id) { mutableStateOf(initialPost) }
    var resolvingHosted by remember(initialPost.id) {
        mutableStateOf(initialPost.hasResolvableHostedPlayer && !initialPost.hasDirectMedia)
    }

    LaunchedEffect(initialPost.id) {
        if (initialPost.hasResolvableHostedPlayer) {
            resolvingHosted = true
            resolvedPost = FootArchivesClient.resolvePlayablePost(initialPost)
            resolvingHosted = false
        }
    }

    val groups = remember(resolvedPost) { resolvedPost.groupedPlayableMedia() }
    val (homeBadge, awayBadge) = remember(resolvedPost.id, sofaEvents) {
        findTeamBadges(resolvedPost, sofaEvents)
    }

    Sheet(tr("Watch Full Replay", "مشاهدة إعادة المباراة"), onDismiss) {
        // Header Poster + Teams Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Navy,
            border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
        ) {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                ) {
                    ReplayPosterArtwork(
                        imageUrl = resolvedPost.hdThumbnailUrl,
                        contentDescription = resolvedPost.displayTitle(ar),
                        modifier = Modifier.matchParentSize()
                    )
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to Navy
                                )
                            )
                    )
                    Row(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SourceBadgePill(
                            text = listOfNotNull(
                                resolvedPost.competitionDisplay(ar),
                                resolvedPost.seasonDisplay
                            ).joinToString(" · "),
                            highlighted = true,
                            accent = Lime
                        )
                    }
                }

                Column(
                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val home = resolvedPost.homeDisplay(ar)
                    val away = resolvedPost.awayDisplay(ar)
                    if (home != null && away != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TeamCrest(homeBadge, resolvedPost.homeMark, home, 26.dp)
                            Label("$home  vs  $away", 16, White, FontWeight.Black, lines = 2, modifier = Modifier.weight(1f, fill = false))
                            TeamCrest(awayBadge, resolvedPost.awayMark, away, 26.dp)
                        }
                    } else {
                        Label(resolvedPost.title, 15, White, FontWeight.Bold, lines = 2)
                    }
                    formatArchiveDate(resolvedPost.publishedUtcMs, ar)?.let { dt ->
                        Label(tr("Archived $dt", "تاريخ الأرشفة: $dt"), 11, Muted)
                    }
                }
            }
        }

        if (resolvingHosted) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), color = Lime, strokeWidth = 2.dp)
                Label(
                    tr("Extracting direct HD video streams…", "جارٍ استخراج روابط الفيديو المباشرة…"),
                    12,
                    Lime,
                    FontWeight.SemiBold
                )
            }
        }

        if (groups.isEmpty() && !resolvingHosted) {
            Label(
                tr(
                    "No playable streams found in this archive entry. You can open the original archive page.",
                    "لم يتم العثور على مشغل مباشر في هذا المنشور. يمكنك فتح صفحة الأرشيف الأصلية."
                ),
                13,
                Muted,
                lines = 3
            )
            Action(
                text = tr("Open on FootArchives ↗", "فتح على FootArchives ↗"),
                modifier = Modifier.fillMaxWidth().focusRequester(firstActionFocus),
                primary = true,
                icon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(17.dp), tint = it) }
            ) {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(resolvedPost.pageUrl)))
                }
            }
        } else {
            var assignedPrimaryFocus = false

            groups.forEach { group ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Navy,
                    border = BorderStroke(1.dp, White.copy(alpha = 0.08f))
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(13.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Icon(Icons.Default.SportsSoccer, null, tint = Lime, modifier = Modifier.size(16.dp))
                                Label(group.label(ar), 14, White, FontWeight.Black)
                            }
                            if (group.directOptions.isNotEmpty()) {
                                SourceBadgePill(
                                    text = tr("Native Player", "مشغل التطبيق"),
                                    highlighted = true,
                                    accent = Sky
                                )
                            } else if (group.webOptions.isNotEmpty()) {
                                SourceBadgePill(
                                    text = group.webOptions.first().hostLabel,
                                    highlighted = false
                                )
                            }
                        }

                        // 1. Direct MP4/HLS/DASH options -> Native ExoPlayer (PlayerActivity)
                        if (group.directOptions.isNotEmpty()) {
                            val best = group.directOptions.first()
                            val isFirst = !assignedPrimaryFocus
                            if (isFirst) assignedPrimaryFocus = true
                            val bestQual = best.quality ?: "HD"
                            Action(
                                text = "${tr("Play", "تشغيل")} ${group.label(ar)} · $bestQual",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (isFirst) Modifier.focusRequester(firstActionFocus) else Modifier),
                                primary = isFirst,
                                icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(19.dp), tint = it) }
                            ) {
                                val built = FootArchivesDirectPlayback.buildPlayableFixture(
                                    post = resolvedPost,
                                    group = group,
                                    chosenOption = best,
                                    homeBadgeUrl = homeBadge,
                                    awayBadgeUrl = awayBadge,
                                    ar = ar
                                )
                                if (built != null) onPlayDirect(built.first, built.second)
                            }

                            if (group.directOptions.size > 1) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Label(tr("Qualities:", "الجودات:"), 11, Muted)
                                    group.directOptions.forEach { opt ->
                                        val qLbl = opt.quality ?: opt.format?.name ?: "MP4"
                                        Action(
                                            text = qLbl,
                                            compact = true
                                        ) {
                                            val built = FootArchivesDirectPlayback.buildPlayableFixture(
                                                post = resolvedPost,
                                                group = group,
                                                chosenOption = opt,
                                                homeBadgeUrl = homeBadge,
                                                awayBadgeUrl = awayBadge,
                                                ar = ar
                                            )
                                            if (built != null) onPlayDirect(built.first, built.second)
                                        }
                                    }
                                }
                            }
                        }

                        // 2. Embedded Web Player options (Dailymotion / iframe) -> In-App Fullscreen WebView Player
                        group.webOptions.forEach { embed ->
                            val isFirst = !assignedPrimaryFocus
                            if (isFirst) assignedPrimaryFocus = true
                            val label = if (group.directOptions.isNotEmpty()) {
                                "${tr("Backup Player", "مشغل بديل")} · ${embed.hostLabel}"
                            } else {
                                "${tr("Watch", "مشاهدة")} ${group.label(ar)} · ${embed.hostLabel}"
                            }
                            Action(
                                text = label,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (isFirst) Modifier.focusRequester(firstActionFocus) else Modifier),
                                primary = isFirst,
                                icon = { Icon(Icons.Default.SmartDisplay, null, Modifier.size(18.dp), tint = it) }
                            ) {
                                onPlayEmbed(resolvedPost, groups, embed, group.label(ar))
                            }
                        }
                    }
                }
            }
        }

        if (tv) {
            LaunchedEffect(groups.size, resolvingHosted) {
                if (!resolvingHosted) runCatching { firstActionFocus.requestFocus() }
            }
        }
    }
}

/**
 * In-app fullscreen landscape embedded replay player for HTTPS iframe embeds
 * (e.g. `https://geo.dailymotion.com/player/{playerId}.html?video={videoId}`).
 *
 * Features:
 * - Instant 1st Half / 2nd Half switching right inside the top HUD bar
 * - Strict HTTPS & trusted-domain navigation guard blocking ad popups and non-web schemes
 * - Clean lifecycle teardown so WebView audio never leaks after dismissal
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EmbeddedReplayPlayerDialog(
    session: EmbeddedReplaySession,
    onSwitchEmbed: (ReplayMediaOption, String) -> Unit,
    onDismiss: () -> Unit
) {
    val ar = LocalArabic.current
    val tv = LocalTv.current
    val context = LocalContext.current
    val closeFocus = remember { FocusRequester() }

    val allEmbedChoices = remember(session.groups, ar) {
        session.groups.flatMap { g ->
            g.webOptions.map { opt -> opt to g.label(ar) }
        }
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoading by remember(session.activeEmbed.url) { mutableStateOf(true) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(onBack = onDismiss)
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            Column(Modifier.fillMaxSize()) {
                // Sleek Top Broadcast Bar (never obscures player controls at bottom of iframe!)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(NavyElevated.copy(alpha = 0.96f))
                        .windowInsetsPadding(
                            if (tv) WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                            else WindowInsets.statusBars.union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        )
                        .padding(horizontal = if (tv) 24.dp else 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ControlButton(
                        label = tr("Close player", "إغلاق المشغل"),
                        click = onDismiss,
                        modifier = Modifier.focusRequester(closeFocus),
                        size = if (tv) 42.dp else 38.dp
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = White, modifier = Modifier.size(19.dp))
                    }

                    Column(Modifier.weight(1f)) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Label(
                                value = session.post.displayTitle(ar),
                                size = if (tv) 16 else 14,
                                color = White,
                                weight = FontWeight.Bold
                            )
                        }
                        Label(
                            value = "${session.activePartLabel}  ·  ${session.activeEmbed.hostLabel}",
                            size = 11,
                            color = Lime,
                            weight = FontWeight.SemiBold
                        )
                    }

                    // Instant Part Switcher (e.g. 1st Half <-> 2nd Half without closing!)
                    if (allEmbedChoices.size > 1) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            allEmbedChoices.forEach { (embedOpt, partLbl) ->
                                val isCurrent = embedOpt.url == session.activeEmbed.url
                                ReplayFilterPill(
                                    label = partLbl,
                                    selected = isCurrent,
                                    compact = true
                                ) {
                                    if (!isCurrent) onSwitchEmbed(embedOpt, partLbl)
                                }
                            }
                        }
                    }

                    ControlButton(
                        label = tr("Open in browser", "فتح في المتصفح"),
                        click = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.activeEmbed.url)))
                            }
                        },
                        size = if (tv) 42.dp else 38.dp
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = White, modifier = Modifier.size(17.dp))
                    }
                }

                // Embedded HTTPS Player Area
                Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
                    val safeHttpsUrl = remember(session.activeEmbed.url) {
                        session.activeEmbed.url.takeIf { url ->
                            url.toHttpUrlOrNull()?.isHttps == true
                        }
                    }

                    if (safeHttpsUrl == null) {
                        Column(
                            Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Label(tr("Unsupported embed URL", "رابط المشغل غير مدعوم"), 15, Coral, FontWeight.Bold)
                            Action(tr("Close", "إغلاق"), primary = true, onClick = onDismiss)
                        }
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    setBackgroundColor(AndroidColor.BLACK)
                                    val wv = WebView(ctx).apply {
                                        setBackgroundColor(AndroidColor.BLACK)
                                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                        settings.apply {
                                            javaScriptEnabled = true
                                            domStorageEnabled = true
                                            mediaPlaybackRequiresUserGesture = false
                                            loadsImagesAutomatically = true
                                            allowFileAccess = false
                                            allowContentAccess = false
                                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                            setSupportMultipleWindows(false)
                                            javaScriptCanOpenWindowsAutomatically = false
                                        }
                                        webChromeClient = object : WebChromeClient() {}
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                val target = request?.url ?: return true
                                                val scheme = target.scheme?.lowercase(Locale.ROOT)
                                                if (scheme != "https") return true
                                                // Allow iframe sub-resources, block top-level popup redirects to ad hosts
                                                if (request.isForMainFrame) {
                                                    val host = target.host?.lowercase(Locale.ROOT).orEmpty()
                                                    val embedHost = safeHttpsUrl.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT).orEmpty()
                                                    if (!isTrustedEmbedHost(host, embedHost)) {
                                                        return true
                                                    }
                                                }
                                                return false
                                            }

                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                pageLoading = false
                                            }
                                        }
                                    }
                                    webViewRef = wv
                                    addView(
                                        wv,
                                        FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            update = {
                                val wv = webViewRef ?: return@AndroidView
                                if (wv.tag != safeHttpsUrl) {
                                    wv.tag = safeHttpsUrl
                                    pageLoading = true
                                    wv.loadUrl(
                                        safeHttpsUrl,
                                        mapOf("Referer" to session.post.pageUrl)
                                    )
                                }
                            }
                        )

                        if (pageLoading) {
                            CircularProgressIndicator(
                                color = Lime,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AllArchiveCategoriesSheet(
    categories: List<String>,
    selectedLabel: String?,
    onSelectLabel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var filterText by remember { mutableStateOf("") }
    val filtered = remember(categories, filterText) {
        val q = normalizedToken(FootArchivesParser.toFootArchivesSearchQuery(filterText))
        val rawNorm = normalizedToken(filterText)
        val sorted = categories.sortedWith(
            compareByDescending<String> { extractSeasonSortYear(it) }
                .thenBy { it }
        )
        if (rawNorm.isEmpty()) sorted
        else sorted.filter { cat ->
            val cNorm = normalizedToken(cat)
            cNorm.contains(rawNorm) || (q.isNotEmpty() && cNorm.contains(q))
        }
    }

    Sheet(tr("All Competitions & Seasons", "كل البطولات والمواسم"), onDismiss) {
        OutlinedTextField(
            value = filterText,
            onValueChange = { filterText = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Label(
                    tr("Filter (e.g. World Cup, 1998, Champions League)…", "ابحث (مثل كأس العالم، 1998، دوري أبطال)…"),
                    12,
                    Muted
                )
            },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = Lime, modifier = Modifier.size(18.dp)) },
            trailingIcon = if (filterText.isNotEmpty()) {
                {
                    Box(
                        Modifier.size(30.dp).action(CircleShape) { filterText = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Close, null, tint = Muted, modifier = Modifier.size(16.dp))
                    }
                }
            } else null,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Navy,
                unfocusedContainerColor = Navy,
                focusedTextColor = White,
                unfocusedTextColor = White,
                cursorColor = Lime,
                focusedBorderColor = Lime,
                unfocusedBorderColor = White.copy(alpha = 0.12f)
            )
        )

        Label(
            tr("${filtered.size} archived tournaments", "${filtered.size} بطولة وموسم في الأرشيف"),
            11,
            Muted
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            filtered.take(120).forEach { cat ->
                val isChosen = cat == selectedLabel
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (isChosen) Lime.copy(alpha = 0.5f) else White.copy(alpha = 0.07f),
                            shape
                        )
                        .action(
                            shape = shape,
                            fill = if (isChosen) Lime.copy(alpha = 0.14f) else Navy
                        ) { onSelectLabel(cat) }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Label(
                        value = cat,
                        size = 13,
                        color = if (isChosen) Lime else White,
                        weight = if (isChosen) FontWeight.Black else FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (isChosen) {
                        Icon(Icons.Default.Check, null, tint = Lime, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyReplaysState(
    isError: Boolean,
    searching: Boolean,
    filtered: Boolean,
    onReset: () -> Unit,
    onRetry: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Panel.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, White.copy(alpha = 0.08f)),
        modifier = Modifier
            .padding(top = 36.dp)
            .widthIn(max = 460.dp)
            .fillMaxWidth()
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier
                    .size(52.dp)
                    .background(Lime.copy(alpha = 0.12f), CircleShape)
                    .border(1.dp, Lime.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.VideoLibrary, null, tint = Lime, modifier = Modifier.size(26.dp))
            }
            Label(
                value = when {
                    isError -> tr("Replays temporarily unavailable", "تعذر تحميل الأرشيف مؤقتاً")
                    searching -> tr("No matching replays found", "لا توجد مباريات مطابقة في الأرشيف")
                    else -> tr("No replays in this category", "لا توجد مباريات في هذا القسم")
                },
                size = 18,
                weight = FontWeight.Bold,
                center = true
            )
            Label(
                value = when {
                    isError -> tr("Check your internet connection and retry.", "تحقق من الاتصال بالإنترنت وحاول مجدداً.")
                    searching -> tr("Try searching by club, nation, or tournament name.", "جرّب البحث باسم الفريق أو المنتخب أو البطولة.")
                    else -> tr("Switch back to All Replays to browse the full archive.", "عد إلى كل المباريات لتصفح الأرشيف الكامل.")
                },
                size = 13,
                color = Muted,
                lines = 2,
                center = true
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (filtered) {
                    Action(tr("All Replays", "كل المباريات"), primary = true, onClick = onReset)
                }
                Action(tr("Retry", "إعادة المحاولة"), primary = !filtered, onClick = onRetry)
            }
        }
    }
}

@Composable
private fun ReplaysShimmerGrid(metrics: WindowMetrics) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ShimmerBox(Modifier.fillMaxWidth().height(if (metrics.isTv) 236.dp else 198.dp), RoundedCornerShape(22.dp))
        val cols = if (metrics.isTv) 3 else if (metrics.isTabletOrWide) 2 else 1
        repeat(3) {
            if (cols == 1) {
                ShimmerBox(Modifier.fillMaxWidth().height(96.dp), RoundedCornerShape(18.dp))
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(cols) {
                        ShimmerBox(Modifier.weight(1f).height(210.dp), RoundedCornerShape(20.dp))
                    }
                }
            }
        }
    }
}

private val SEASON_EXTRACT_REGEX = Regex("""((?:19|20)\d{2}(?:/(?:19|20)\d{2})?)""")

private fun extractSeasonBadgeText(label: String): String? =
    SEASON_EXTRACT_REGEX.find(label)?.groupValues?.get(1)

private fun extractSeasonSortYear(label: String): Int =
    SEASON_EXTRACT_REGEX.find(label)?.groupValues?.get(1)?.take(4)?.toIntOrNull() ?: 0

private fun replayPartsSummary(post: ReplayPost, ar: Boolean): String {
    val groups = post.groupedPlayableMedia()
    return when {
        groups.any { it.part == ReplayPart.FULL_MATCH } ->
            if (ar) "المباراة كاملة" else "Full Match"
        groups.any { it.part == ReplayPart.FIRST_HALF } && groups.any { it.part == ReplayPart.SECOND_HALF } ->
            if (ar) "شوطين كاملين" else "1st & 2nd Half"
        groups.size >= 2 ->
            if (ar) "${groups.size} أجزاء" else "${groups.size} Parts"
        else -> if (ar) "مشغل مدمج" else "Web Player"
    }
}

private fun formatArchiveDate(utcMs: Long?, ar: Boolean): String? {
    if (utcMs == null || utcMs <= 0L) return null
    return runCatching {
        val locale = if (ar) Locale("ar") else Locale.US
        SimpleDateFormat("d MMM yyyy", locale).format(Date(utcMs))
    }.getOrNull()
}

private fun findTeamBadges(post: ReplayPost, sofaEvents: List<SofascoreEvent>): Pair<String?, String?> {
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

private fun isTrustedEmbedHost(targetHost: String, initialHost: String): Boolean {
    if (targetHost.isBlank()) return false
    if (targetHost == initialHost || targetHost.endsWith(".$initialHost")) return true
    val trustedSuffixes = listOf(
        "dailymotion.com",
        "dmcdn.net",
        "dmxleo.com",
        "megas4.com",
        "jwpcdn.com",
        "jwplatform.com",
        "footarchives.com",
        "ok.ru",
        "vk.com",
        "vkvideo.ru",
        "streamable.com"
    )
    return trustedSuffixes.any { suffix ->
        targetHost == suffix || targetHost.endsWith(".$suffix")
    }
}
