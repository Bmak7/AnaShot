package app.anashot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anashot.api.ChannelProvider
import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team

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

internal data class Station(
    val source: Installed,
    val channel: app.anashot.api.Channel,
    val normalizedKey: String
) {
    val key = source.entry.id + ":" + channel.ref
    val qualityRank = qualityGroupRank(channel.group, channel.name)
    fun broadcastLabel(multipleSameSource: Boolean): String = if (multipleSameSource) {
        listOfNotNull(source.entry.name, channel.group?.takeIf { it.isNotBlank() } ?: channel.name)
            .joinToString(" · ")
    } else {
        source.entry.name
    }
}

private data class AggregatedChannel(
    val key: String,
    val matchKey: String,
    val name: String,
    val group: String,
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
                competition = group.ifBlank { sourceNames.joinToString(" · ") },
                status = Status.LIVE,
                channel = name
            ),
            homeMark = 2,
            awayMark = 3,
            homeArabic = name,
            awayArabic = "",
            leagueArabic = group.ifBlank { sourceNames.joinToString(" · ") },
            broadcasts = stations.map { st ->
                Broadcast(st.source, st.channel.ref, st.broadcastLabel((countsByProvider[st.source.entry.id] ?: 0) > 1))
            },
            channel = name,
            group = group,
            logoUrl = logoUrl
        )
    }
}

private val CHANNEL_QUALITY_SUFFIX = Regex(
    "\\s*(?:[(\\[\\-]\\s*)?(?:4k|uhd|fhd|hd|sd|low|hevc|vip|backup|b\\d+|1080p?|720p?|480p?|360p?|244p?|240p?)(?:\\s*[)\\]])?",
    RegexOption.IGNORE_CASE
)

private val GROUP_QUALITY_SUFFIX = Regex(
    "\\s*[(\\[\\-]?\\s*(?:4k|uhd|fhd|hd|sd|low|hevc|1080p?|720p?|480p?|360p?|244p?|240p?)\\s*[)\\]]?",
    RegexOption.IGNORE_CASE
)

private val NON_SPORTS_KEYWORDS = listOf(
    "movie", "movies", "cinema", "film", "films", "series", "drama", "kids", "cartoon", "anime",
    "news", "islamic", "islam", "quran", "quraan", "music", "songs", "documentary", "docu",
    "entertainment", "comedy", "cooking", "radio", "mbc", "rotana", "osn", "netflix", "shahid",
    "baraem", "jeem", "boomerang", "fatafeat", "gourmet", "box office", "nat geo", "national geographic",
    "discovery", "nickelodeon", "disney", "spacetoon", "cn arabia", "toyoor", "mbc3", "mbc 3",
    "افلام", "أفلام", "مسلسلات", "دراما", "اطفال", "أطفال", "اخبار", "أخبار", "اسلامية", "إسلامية",
    "قران", "قرآن", "وثائقية", "وثائقي", "اغاني", "أغاني", "سينما", "كوميديا", "طبخ", "ترفيه",
    "راديو", "منوعات", "تلاوات", "رمضان", "براعم", "جيم", "بوميرانج", "فتافيت", "سبيستون", "طيور الجنة"
)

private val SPORTS_KEYWORDS = listOf(
    "sport", "sports", "bein sport", "beinsport", "ssc", "alkass", "al kass", "on sport", "onsport",
    "ontime", "on time", "ad sport", "abu dhabi sport", "dubai sport", "sharjah sport", "kora",
    "kooora", "football", "soccer", "dazn", "espn", "sky sport", "tnt sport", "bt sport",
    "canal+ sport", "canal sport", "eurosport", "movistar", "supersport", "arryadia", "riyadia",
    "sportklub", "arena sport", "match!", "la liga", "laliga", "premier league", "ucl", "uefa", "fifa",
    "رياض", "سبورت", "الكاس", "الكأس", "اون تايم", "أون تايم", "اون سبورت", "أون سبورت",
    "بي ان سبورت", "بي إن سبورت", "بين سبورت", "كورة", "كرة القدم", "مباريات"
)

private fun convertArabicDigits(input: String): String = buildString(input.length) {
    for (ch in input) {
        when (ch) {
            in '٠'..'٩' -> append('0' + (ch - '٠'))
            in '۰'..'۹' -> append('0' + (ch - '۰'))
            else -> append(ch)
        }
    }
}

/**
 * Bilingual canonical key for matching broadcast channel names across Arabic & English providers.
 * Preserves channel numbers and meaningful variants (max/plus/premium/xtra) so `beIN 1` != `beIN 10`.
 */
internal fun matchChannelKey(name: String?): String {
    if (name.isNullOrBlank()) return ""
    var s = convertArabicDigits(name)
        .replace(CHANNEL_QUALITY_SUFFIX, " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .lowercase()
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ى', 'ي')
        .replace('ة', 'ه')
        .replace(Regex("[\\p{M}ـ]"), "")

    val aliases = listOf(
        "بي ان سبورتس" to "beinsport",
        "بي ان سبورت" to "beinsport",
        "بين سبورت" to "beinsport",
        "bein sports" to "beinsport",
        "bein sport" to "beinsport",
        "اون تايم سبورتس" to "onsport",
        "اون تايم سبورت" to "onsport",
        "اون سبورت" to "onsport",
        "on time sports" to "onsport",
        "on time sport" to "onsport",
        "ontime sports" to "onsport",
        "ontime sport" to "onsport",
        "on sports" to "onsport",
        "on sport" to "onsport",
        "الكاس" to "alkass",
        "al kass" to "alkass",
        "ابوظبي الرياضيه" to "adsport",
        "ابو ظبي الرياضيه" to "adsport",
        "abu dhabi sports" to "adsport",
        "abu dhabi sport" to "adsport",
        "ad sports" to "adsport",
        "ad sport" to "adsport",
        "دبي الرياضيه" to "dubaisport",
        "dubai sports" to "dubaisport",
        "dubai sport" to "dubaisport",
        "الشارقه الرياضيه" to "sharjahsport",
        "sharjah sports" to "sharjahsport",
        "السعوديه الرياضيه" to "ssc",
        "الرياضيه المغربيه" to "arryadia",
        "اس اس سي" to "ssc",
        "ماكس" to "max",
        "بلس" to "plus",
        "بريميوم" to "premium",
        "اكسترا" to "xtra",
        "نيوز" to "news"
    )
    for ((from, to) in aliases) {
        s = s.replace(from, to)
    }
    return s.filter { it.isLetterOrDigit() }
        .replace("beinsports", "beinsport")
        .replace("beinsp", "beinsp")
        .ifBlank { name.lowercase().filter { it.isLetterOrDigit() } }
}

internal fun isSportsChannel(group: String?, name: String?): Boolean {
    val grp = group.orEmpty().lowercase()
    val nm = name.orEmpty().lowercase()
    val combined = "$grp $nm"
    // Reject obvious kids, movies, series, entertainment, news, and documentary channels immediately
    // (including beIN Kids / beIN Movies / Baraem / Boomerang / Jeem).
    if (NON_SPORTS_KEYWORDS.any { it in nm }) return false
    val groupNonSports = grp.isNotBlank() && NON_SPORTS_KEYWORDS.any { it in grp }
    val channelIsStrongSports = listOf(
        "bein sport", "beinsport", "بي ان سبورت", "بي إن سبورت", "بين سبورت",
        "ssc", "alkass", "al kass", "الكأس", "الكاس",
        "on sport", "onsport", "on time sport", "أون سبورت", "اون سبورت",
        "sport", "رياض", "سبورت"
    ).any { it in nm }
    if (groupNonSports && !channelIsStrongSports) return false
    return SPORTS_KEYWORDS.any { it in combined }
}

private fun extractQualityTag(text: String): String? {
    val lower = text.lowercase()
    return when {
        "4k" in lower || "uhd" in lower -> "4K"
        "1080" in lower || "fhd" in lower -> "1080P"
        "720" in lower -> "720P"
        "480" in lower -> "480P"
        "360" in lower -> "360P"
        "244" in lower || "240" in lower || "low" in lower -> "244P"
        else -> null
    }
}

internal fun normalizeChannelGroup(group: String?, name: String?): String {
    val raw = group?.trim().orEmpty()
    val rawLower = raw.lowercase()
    val combined = "$raw ${name.orEmpty()}".lowercase()
    val isBeinSports = ("bein" in combined || "بي ان" in combined || "بي إن" in combined) &&
        NON_SPORTS_KEYWORDS.none { it in combined }
    if (isBeinSports) {
        val quality = extractQualityTag(raw)
        return when {
            "max" in rawLower -> if (quality != null) "beIN SPORTS MAX ($quality)" else "beIN SPORTS MAX"
            "xtra" in rawLower || "extra" in rawLower -> if (quality != null) "beIN SPORTS XTRA ($quality)" else "beIN SPORTS XTRA"
            "fr" in rawLower || "france" in rawLower -> if (quality != null) "beIN SPORTS FR ($quality)" else "beIN SPORTS FR"
            quality != null -> "beIN SPORTS ($quality)"
            else -> "beIN SPORTS"
        }
    }
    return when {
        "ssc" in combined || "السعودية الرياضية" in combined || "السعوديه الرياضيه" in combined -> "SSC Sports"
        "on time" in combined || "ontime" in combined || "on sport" in combined || "onsport" in combined ||
            "أون تايم" in combined || "اون تايم" in combined || "أون سبورت" in combined || "اون سبورت" in combined -> "ON Sport"
        "alkass" in combined || "al kass" in combined || "الكأس" in combined || "الكاس" in combined -> "Alkass Sports"
        "ad sport" in combined || "abu dhabi" in combined || "أبوظبي الرياضية" in combined || "ابوظبي الرياضيه" in combined -> "AD Sports"
        "dubai sport" in combined || "دبي الرياضية" in combined || "دبي الرياضيه" in combined -> "Dubai Sports"
        "arryadia" in combined || "الرياضية المغربية" in combined || "الرياضيه المغربيه" in combined -> "Arryadia"
        raw.isNotBlank() -> raw.replace(GROUP_QUALITY_SUFFIX, " ").replace(Regex("\\s+"), " ").trim().ifBlank { "Sports" }
        else -> "Sports"
    }
}

/**
 * Strict group ordering:
 * 0..5 = beIN SPORTS quality tiers (4K -> 1080P -> 720P -> 480P -> 360P -> 244P)
 * 6 = beIN SPORTS (unqualified)
 * 7 = other beIN SPORTS groups (MAX / XTRA / FR)
 * 8..13 = major football networks
 * 14+ = remaining sports/general groups
 */
internal fun groupPriority(group: String): Int {
    val g = group.lowercase()
    return when {
        g == "bein sports (4k)" -> 0
        g == "bein sports (1080p)" -> 1
        g == "bein sports (720p)" -> 2
        g == "bein sports (480p)" -> 3
        g == "bein sports (360p)" -> 4
        g == "bein sports (244p)" -> 5
        g == "bein sports" -> 6
        "bein" in g || "بي ان" in g || "بي إن" in g -> 7
        "ssc" in g -> 8
        "on sport" in g || "ontime" in g -> 9
        "alkass" in g -> 10
        "ad sport" in g -> 11
        "dubai sport" in g -> 12
        "arryadia" in g -> 13
        "sport" in g || "رياض" in g || "dazn" in g || "espn" in g || "sky" in g -> 14
        else -> 15
    }
}

/**
 * Enriches a match fixture with every loaded channel across OTHER active providers that match
 * the fixture's announced broadcast channel, without duplicating providers that already have
 * a direct match stream on the fixture.
 */
internal fun enrichFixtureWithChannels(game: Fixture, stations: List<Station>): Fixture {
    val channelName = game.broadcastChannel?.takeIf { it.isNotBlank() } ?: return game
    val targets = channelName.split(Regex("\\s*[/,|،+&]\\s*"))
        .map { matchChannelKey(it) }
        .filter { it.length >= 3 }
        .toSet()
    if (targets.isEmpty()) return game

    val existingProviders = game.broadcasts.map { it.source.entry.id }.toSet()
    val existingKeys = game.broadcasts.map { it.source.entry.id to it.ref }.toMutableSet()
    val matched = stations.filter { it.normalizedKey in targets && it.source.entry.id !in existingProviders }
        .sortedWith(
            compareByDescending<Station> { it.qualityRank }
                .thenBy { it.source.entry.id }
        )
    if (matched.isEmpty()) return game

    val extra = mutableListOf<Broadcast>()
    val perProviderCount = mutableMapOf<String, Int>()
    for (st in matched) {
        val pair = st.source.entry.id to st.channel.ref
        if (pair in existingKeys) continue
        val count = perProviderCount.getOrDefault(st.source.entry.id, 0)
        if (count >= 2) continue
        perProviderCount[st.source.entry.id] = count + 1
        existingKeys += pair
        val detail = listOfNotNull(
            st.source.entry.name,
            st.channel.name.takeIf { it.isNotBlank() },
            st.channel.group?.takeIf { it.isNotBlank() && it != st.channel.name && it.contains(Regex("\\d+p|hd|fhd|sd|4k", RegexOption.IGNORE_CASE)) }
        ).distinct().joinToString(" · ")
        extra += Broadcast(st.source, st.channel.ref, detail)
    }
    if (extra.isEmpty()) return game
    val labeledExisting = game.broadcasts.map { b ->
        if (b.label != null) b else b.copy(label = "${b.source.entry.name} · Match stream")
    }
    return game.copy(
        broadcasts = labeledExisting + extra,
        providerIds = game.providerIds + extra.map { it.source.entry.id }
    )
}

@Composable
internal fun Channels(
    active: List<Installed>,
    channelResults: Map<String, List<Station>?>,
    channelsLoading: Boolean,
    searchQuery: String,
    selectedProviderId: String?,
    onSelectProvider: (String?) -> Unit,
    favorites: Set<String>,
    onToggleFavorite: (String) -> Unit,
    settings: () -> Unit,
    refresh: () -> Unit,
    play: (Fixture) -> Unit
) {
    val sources = active.filter { it.provider is ChannelProvider }
    val tv = LocalTv.current
    var sportsOnly by rememberSaveable { mutableStateOf(true) }

    val visibleStations = remember(channelResults, sources, selectedProviderId) {
        sources.filter { selectedProviderId == null || it.entry.id == selectedProviderId }
            .flatMap { channelResults[it.entry.id].orEmpty() }
    }

    val sportsFiltered = remember(visibleStations, sportsOnly) {
        if (!sportsOnly) visibleStations
        else visibleStations.filter { isSportsChannel(it.channel.group, it.channel.name) }
    }

    val aggregated = remember(sportsFiltered, selectedProviderId) {
        val grouped = sportsFiltered.groupBy { st ->
            normalizeChannelGroup(st.channel.group, st.channel.name) to st.normalizedKey
        }
        grouped.map { (groupAndKey, groupStations) ->
            val (group, normKey) = groupAndKey
            val deduped = groupStations.distinctBy { it.source.entry.id to it.channel.ref }
                .sortedWith(
                    compareByDescending<Station> { it.qualityRank }
                        .thenByDescending { !it.channel.logoUrl.isNullOrBlank() }
                )
            val primaryPerProvider = deduped.groupBy { it.source.entry.id }.values.map { it.first() }
            val ordered = (primaryPerProvider + deduped).distinct()
            val primary = ordered.first()
            val logo = ordered.firstNotNullOfOrNull { it.channel.logoUrl?.takeIf(String::isNotBlank) }
            AggregatedChannel(
                key = "$group:$normKey:${primary.key}",
                matchKey = normKey,
                name = primary.channel.name,
                group = group,
                logoUrl = logo,
                stations = ordered
            )
        }.sortedWith(
            compareBy<AggregatedChannel> { groupPriority(it.group) }
                .thenBy { it.group.lowercase() }
                .thenBy { it.name.lowercase() }
        )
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

    val favoriteChannels = remember(searched, favorites) {
        if (favorites.isEmpty()) emptyList()
        else searched.filter { it.matchKey in favorites }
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

    Column(Modifier.fillMaxSize()) {
        // Compact Sports toggle + Provider filter chips
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = if (tv) 40.dp else 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChipPill(
                label = if (sportsOnly) tr("Sports only", "رياضة فقط") else tr("All TV", "كل القنوات"),
                selected = sportsOnly
            ) { sportsOnly = !sportsOnly }
            if (sources.size > 1) {
                FilterChipPill(
                    label = tr("All (${aggregated.size})", "الكل (${aggregated.size})"),
                    selected = selectedProviderId == null
                ) { onSelectProvider(null) }
                sources.forEach { src ->
                    val activeChip = selectedProviderId == src.entry.id
                    val count = channelResults[src.entry.id]?.size
                    val label = if (count != null) "${src.entry.name} · $count" else src.entry.name
                    FilterChipPill(label = label, selected = activeChip) {
                        onSelectProvider(if (activeChip) null else src.entry.id)
                    }
                }
            }
        }

        if (!channelsLoading && failedSources.isNotEmpty()) {
            Label(
                tr("Unavailable · ", "غير متاح · ") + failedSources.joinToString(),
                13,
                Coral,
                modifier = Modifier.padding(horizontal = if (tv) 40.dp else 16.dp, vertical = 4.dp)
            )
        }

        when {
            channelsLoading && aggregated.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Lime)
                }
            }
            sources.isEmpty() || searched.isEmpty() -> {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Label(
                        when {
                            sources.isEmpty() -> tr("No active channel providers", "لا توجد مصادر قنوات مفعّلة")
                            sportsOnly && searchQuery.isBlank() -> tr("No sports channels found", "لا توجد قنوات رياضية")
                            else -> tr("No channels match your filter", "لا توجد قنوات مطابقة")
                        },
                        16,
                        Muted,
                        center = true
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (sportsOnly && visibleStations.isNotEmpty()) {
                            Action(tr("Show All TV", "إظهار كل القنوات"), primary = true) { sportsOnly = false }
                        }
                        Action(tr("Providers", "المصادر"), onClick = settings)
                        Action(tr("Refresh", "تحديث"), onClick = refresh)
                    }
                }
            }
            searchQuery.isNotBlank() -> {
                val minCell = if (tv) 250.dp else 160.dp
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = minCell),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = if (tv) 40.dp else 16.dp,
                        end = if (tv) 40.dp else 16.dp,
                        top = 6.dp,
                        bottom = 28.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(searched, key = { it.key }) { ch ->
                        ChannelTile(
                            channel = ch,
                            isFavorite = ch.matchKey in favorites,
                            onToggleFavorite = { onToggleFavorite(ch.matchKey) },
                            modifier = Modifier.fillMaxWidth()
                        ) { play(ch.program()) }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            else -> {
                val cardWidth = if (tv) 220.dp else 160.dp
                val sidePad = if (tv) 40.dp else 16.dp
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    if (favoriteChannels.isNotEmpty()) {
                        item(key = "section:favorites") {
                            ChannelGroupSection(
                                title = tr("Favorites", "المفضلة"),
                                count = favoriteChannels.size,
                                channels = favoriteChannels,
                                cardWidth = cardWidth,
                                sidePad = sidePad,
                                accent = Gold,
                                favorites = favorites,
                                onToggleFavorite = onToggleFavorite,
                                onPlay = { play(it.program()) }
                            )
                        }
                    }
                    items(groupedSections, key = { "section:${it.first}" }) { (groupTitle, items) ->
                        ChannelGroupSection(
                            title = groupTitle,
                            count = items.size,
                            channels = items,
                            cardWidth = cardWidth,
                            sidePad = sidePad,
                            accent = if (groupPriority(groupTitle) <= 7) Lime else White,
                            favorites = favorites,
                            onToggleFavorite = onToggleFavorite,
                            onPlay = { play(it.program()) }
                        )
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
    cardWidth: androidx.compose.ui.unit.Dp,
    sidePad: androidx.compose.ui.unit.Dp,
    accent: Color,
    favorites: Set<String>,
    onToggleFavorite: (String) -> Unit,
    onPlay: (AggregatedChannel) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = sidePad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Label(title, if (LocalTv.current) 19 else 16, accent, FontWeight.Bold, modifier = Modifier.weight(1f))
            Surface(shape = Pill, color = White.copy(alpha = 0.08f)) {
                Label("$count", 11, Muted, FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = sidePad),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(channels, key = { "$title:${it.key}" }) { ch ->
                ChannelTile(
                    channel = ch,
                    isFavorite = ch.matchKey in favorites,
                    onToggleFavorite = { onToggleFavorite(ch.matchKey) },
                    modifier = Modifier.width(cardWidth)
                ) { onPlay(ch) }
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
private fun ChannelTile(
    channel: AggregatedChannel,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tv = LocalTv.current
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = Panel,
        border = BorderStroke(1.dp, if (isFavorite) Gold.copy(alpha = 0.35f) else White.copy(alpha = 0.08f)),
        modifier = modifier.action(shape, Panel, scaleOnTvFocus = true, click = onClick)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = if (tv) 14.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ChannelLogo(
                    imageUrl = channel.logoUrl,
                    name = channel.name,
                    size = if (tv) 52.dp else 46.dp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .action(Pill, if (isFavorite) Gold.copy(alpha = 0.16f) else Color.Transparent, click = onToggleFavorite),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isFavorite) Icons.Default.Star else Icons.Outlined.StarOutline,
                            tr("Favorite", "مفضلة"),
                            tint = if (isFavorite) Gold else Dim,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Box(
                        Modifier
                            .size(30.dp)
                            .background(Lime.copy(alpha = 0.14f), Pill),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.PlayArrow, null, tint = Lime, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Label(channel.name, if (tv) 15 else 14, White, FontWeight.Bold, lines = 2)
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
