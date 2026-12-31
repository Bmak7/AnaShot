package app.anashot

import app.anashot.api.Channel
import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

sealed interface ChannelFilter {
    data object BeinSports : ChannelFilter
    data class Provider(val id: String) : ChannelFilter
    data object Algeria : ChannelFilter
}

fun extractQualityLabel(text: String?): String? {
    val lower = text.orEmpty().lowercase()
    return when {
        "4k" in lower || "uhd" in lower -> "4K"
        "2160" in lower -> "4K"
        "1080" in lower || "fhd" in lower -> "1080p"
        "720" in lower -> "720p"
        "480" in lower -> "480p"
        "360" in lower -> "360p"
        "244" in lower || "240" in lower || "low" in lower -> "244p"
        else -> null
    }
}

fun cleanStreamQuality(raw: String?): String? {
    val cleaned = raw?.trim().orEmpty()
    if (cleaned.isEmpty()) return null
    extractQualityLabel(cleaned)?.let { return it }
    val firstPart = cleaned.substringBefore('·').trim().lowercase()
    return when (firstPart) {
        "hd" -> "720p"
        "sd" -> "480p"
        else -> null
    }
}

fun streamQualityRank(text: String?): Int = when (extractQualityLabel(text)) {
    "4K" -> 6
    "1080p" -> 5
    "720p" -> 4
    "480p" -> 3
    "360p" -> 2
    "244p" -> 1
    else -> {
        val lower = text.orEmpty().lowercase()
        when {
            "hd" in lower -> 4
            "sd" in lower -> 3
            else -> 0
        }
    }
}

private fun qualityGroupRank(group: String?, name: String): Int {
    val q = streamQualityRank("${group.orEmpty()} $name")
    return if (q > 0) q else 3
}

data class Station(
    val source: Installed,
    val channel: Channel,
    val normalizedKey: String
) {
    val key: String = source.entry.id + ":" + channel.ref
    val qualityLabel: String? = extractQualityLabel(channel.group) ?: extractQualityLabel(channel.name)
    val qualityRank: Int = qualityGroupRank(channel.group, channel.name)
    val cleanName: String = cleanChannelDisplayName(channel.name)
    val rawCleanGroup: String = cleanRawChannelGroup(channel.group)
    val normalizedGroup: String = normalizeChannelGroup(channel.group, channel.name)
    val isSports: Boolean = isSportsChannel(channel.group, channel.name)
    val isBein: Boolean = isSports && isBeinNameOrGroup(channel.group, channel.name)
    val isAlgeria: Boolean = isAlgeriaChannel(channel.group, channel.name)
    val searchTokens: String = buildString {
        append(normalizedToken(channel.name))
        append(' ')
        append(normalizedToken(normalizedGroup))
        append(' ')
        append(normalizedToken(rawCleanGroup))
        append(' ')
        append(normalizedToken(source.entry.name))
    }

    fun toBroadcast(): Broadcast = Broadcast(
        source = source,
        ref = channel.ref,
        label = source.entry.name,
        qualityLabel = qualityLabel,
        qualityRank = qualityRank
    )
}

data class AggregatedChannel(
    val key: String,
    val matchKey: String,
    val name: String,
    val group: String,
    val logoUrl: String?,
    val stations: List<Station>,
    val preferredProviderId: String? = null,
    val isLive: Boolean = false
) {
    val sourceNames: List<String> = stations.map { it.source.entry.name }.distinct()
    val providerCount: Int = stations.map { it.source.entry.id }.distinct().size
    val bestQualityLabel: String? = run {
        val pool = if (preferredProviderId != null) {
            stations.filter { it.source.entry.id == preferredProviderId }.ifEmpty { stations }
        } else {
            stations
        }
        pool.maxByOrNull { it.qualityRank }?.qualityLabel
            ?: extractQualityLabel(group)
            ?: extractQualityLabel(name)
    }
    val searchTokens: String = buildString {
        append(normalizedToken(name))
        append(' ')
        append(normalizedToken(group))
        for (srcName in sourceNames) {
            append(' ')
            append(normalizedToken(srcName))
        }
    }

    fun program(): Fixture {
        val orderedStations = if (preferredProviderId != null) {
            val primary = stations.filter { it.source.entry.id == preferredProviderId }
            val others = stations.filter { it.source.entry.id != preferredProviderId }
            primary + others
        } else {
            stations
        }
        val first = orderedStations.first()
        return Fixture(
            match = Match(
                eventRef = first.key,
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
            broadcasts = orderedStations.map { it.toBroadcast() },
            channel = name,
            group = group,
            logoUrl = logoUrl
        )
    }

    fun preferredBroadcast(): Broadcast? {
        val target = preferredProviderId ?: return null
        return stations.firstOrNull { it.source.entry.id == target }?.toBroadcast()
    }
}

data class ProviderChannelRail(
    val provider: Installed,
    val channels: List<AggregatedChannel>
)

data class OnAirChannel(
    val key: String,
    val matchKey: String,
    val channelName: String,
    val group: String,
    val logoUrl: String?,
    val fixture: Fixture
)

private val CHANNEL_QUALITY_SUFFIX = Regex(
    "\\s*(?:[(\\[\\-]\\s*)?(?:4k|uhd|fhd|hd|sd|low|hevc|vip|backup|b\\d+|1080p?|720p?|480p?|360p?|244p?|240p?)(?:\\s*[)\\]])?",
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
    "sport", "sports", "bein sport", "beinsport", "bein english", "bein eng", "bein max",
    "bein xtra", "bein extra", "bein french", "bein fr", "bein premium", "bein afc",
    "bein 4k", "bein uhd", "bein4k",
    "ssc", "alkass", "al kass", "on sport", "onsport",
    "ontime", "on time", "ad sport", "abu dhabi sport", "dubai sport", "sharjah sport", "kora",
    "kooora", "football", "soccer", "dazn", "espn", "sky sport", "tnt sport", "bt sport",
    "canal+ sport", "canal sport", "eurosport", "movistar", "supersport", "arryadia", "riyadia",
    "sportklub", "arena sport", "match!", "la liga", "laliga", "premier league", "ucl", "uefa", "fifa",
    "رياض", "سبورت", "الكاس", "الكأس", "اون تايم", "أون تايم", "اون سبورت", "أون سبورت",
    "بي ان سبورت", "بي إن سبورت", "بين سبورت", "كورة", "كرة القدم", "مباريات"
)

private val BEIN_NUMBERED_OR_4K_REGEX = Regex(
    "(?:\\bbein\\s*(?:4k|uhd|\\d+)|(?:بي\\s*ان|بين)\\s*(?:4k|uhd|\\d+))",
    RegexOption.IGNORE_CASE
)

private val ARABIC_MARKS_REGEX = Regex("[\\p{M}ـ]")
private val WHITESPACE_REGEX = Regex("\\s+")
private val FIRST_NUMBER_REGEX = Regex("(\\d+)")
private val DISPLAY_QUALITY_STRIP_REGEX = Regex(
    "\\s*(?:[(\\[\\-]\\s*(?:4k|uhd|fhd|hd|sd|low|hevc|1080p?|720p?|480p?|360p?|244p?|240p?)\\s*[)\\]]?|\\b(?:4k|uhd|fhd|hd|sd|low|hevc|1080p?|720p?|480p?|360p?|244p?|240p?)\\b)",
    RegexOption.IGNORE_CASE
)
private val CHANNEL_SPLIT_DELIM_REGEX = Regex("\\s*[/,|،+&]\\s*")

private fun convertArabicDigits(input: String): String = buildString(input.length) {
    for (ch in input) {
        when (ch) {
            in '٠'..'٩' -> append('0' + (ch - '٠'))
            in '۰'..'۹' -> append('0' + (ch - '۰'))
            else -> append(ch)
        }
    }
}

private fun normalizeArabicChars(input: String): String = convertArabicDigits(input)
    .lowercase()
    .replace('أ', 'ا')
    .replace('إ', 'ا')
    .replace('آ', 'ا')
    .replace('ى', 'ي')
    .replace('ة', 'ه')
    .replace(ARABIC_MARKS_REGEX, "")

/**
 * Bilingual canonical key for matching broadcast channel names across Arabic & English providers.
 * Preserves channel numbers and meaningful variants (max/plus/premium/xtra/english/french) so
 * `beIN 1` != `beIN 10` and `beIN 1` != `beIN English 1`.
 */
fun matchChannelKey(name: String?): String {
    if (name.isNullOrBlank()) return ""
    var s = normalizeArabicChars(
        name.replace(CHANNEL_QUALITY_SUFFIX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    )

    val aliases = listOf(
        "بي ان سبورتس" to "beinsport",
        "بي ان سبورت" to "beinsport",
        "بين سبورتس" to "beinsport",
        "بين سبورت" to "beinsport",
        "bein sports" to "beinsport",
        "bein sport" to "beinsport",
        "انجليزي" to "english",
        "انجليزية" to "english",
        "انجلش" to "english",
        "فرنسي" to "french",
        "فرنسية" to "french",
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
        "extra" to "xtra",
        "نيوز" to "news",
        "eng" to "english"
    )
    for ((from, to) in aliases) {
        s = s.replace(from, to)
    }
    var key = s.filter { it.isLetterOrDigit() }
        .replace("beinsports", "beinsport")
    // Normalize bare "bein1" / "bein2" (e.g. GENRAL TV "bein 1") to "beinsport1" so it merges with "beIN SPORTS 1"
    if (key.startsWith("bein") && !key.startsWith("beinsport")) {
        val rest = key.removePrefix("bein")
        if (rest.isNotEmpty() && rest.all(Char::isDigit)) {
            key = "beinsport$rest"
        }
    }
    // Preserve distinct key for dedicated "beIN 4K" / "beIN SPORTS 4K" channel (which has no channel number)
    val rawNorm = normalizeArabicChars(name)
    if ((key == "bein" || key == "beinsport") && ("4k" in rawNorm || "uhd" in rawNorm)) {
        key = "beinsport4k"
    }
    return key.ifBlank { name.lowercase().filter { it.isLetterOrDigit() } }
}

private val CP1252_TO_BYTE = mapOf(
    0x20AC to 0x80, 0x201A to 0x82, 0x0192 to 0x83, 0x201E to 0x84, 0x2026 to 0x85,
    0x2020 to 0x86, 0x2021 to 0x87, 0x02C6 to 0x88, 0x2030 to 0x89, 0x0160 to 0x8A,
    0x2039 to 0x8B, 0x0152 to 0x8C, 0x017D to 0x8E, 0x2018 to 0x91, 0x2019 to 0x92,
    0x201C to 0x93, 0x201D to 0x94, 0x2022 to 0x95, 0x2013 to 0x96, 0x2014 to 0x97,
    0x02DC to 0x98, 0x2122 to 0x99, 0x0161 to 0x9A, 0x203A to 0x9B, 0x0153 to 0x9C,
    0x017E to 0x9E, 0x0178 to 0x9F
)

private fun decodeStrictArabicUtf8(bytes: ByteArray): String? {
    val decoded = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }.getOrNull() ?: return null
    return decoded.takeIf { s -> s.any { it in '\u0600'..'\u06FF' } }
}

fun repairArabicMojibake(raw: String): String {
    if (raw.isBlank() || raw.none { it == 'Ø' || it == 'Ù' || it == 'ø' || it == 'ù' }) return raw
    val bytes = ByteArray(raw.length)
    for (i in raw.indices) {
        val cp = raw[i].code
        val b = CP1252_TO_BYTE[cp] ?: if (cp <= 0xFF) cp else return raw
        bytes[i] = b.toByte()
    }
    decodeStrictArabicUtf8(bytes)?.let { return it }
    val fixed = bytes.copyOf()
    var i = 0
    while (i < fixed.size - 1) {
        val b = fixed[i].toInt() and 0xFF
        if (b == 0xF8 || b == 0xF9) {
            fixed[i] = (if (b == 0xF8) 0xD8 else 0xD9).toByte()
            val next = fixed[i + 1].toInt() and 0xFF
            fixed[i + 1] = when (next) {
                0x9A -> 0x8A.toByte()
                0x9C -> 0x8C.toByte()
                0x9E -> 0x8E.toByte()
                0xFF -> 0x9F.toByte()
                else -> fixed[i + 1]
            }
            i += 2
        } else {
            i += 1
        }
    }
    return decodeStrictArabicUtf8(fixed) ?: raw
}

private val TOD_WORD_REGEX = Regex("\\btod\\b", RegexOption.IGNORE_CASE)

fun isTodChannel(group: String?, name: String?): Boolean {
    val grp = normalizeArabicChars(repairArabicMojibake(group.orEmpty()).replace('_', ' '))
    val nm = normalizeArabicChars(name.orEmpty())
    val combined = "$grp $nm"
    return TOD_WORD_REGEX.containsMatchIn(combined) || "تود" in combined
}

fun isSportsChannel(group: String?, name: String?): Boolean {
    val grp = repairArabicMojibake(group.orEmpty()).replace('_', ' ').lowercase()
    val nm = name.orEmpty().lowercase()
    val combined = "$grp $nm"
    val normCombined = normalizeArabicChars(combined)
    if (NON_SPORTS_KEYWORDS.any { it in nm }) return false
    if (isTodChannel(grp, nm)) return true
    val groupNonSports = grp.isNotBlank() && NON_SPORTS_KEYWORDS.any { it in grp }
    val channelIsStrongSports = listOf(
        "bein sport", "beinsport", "bein 4k", "bein uhd", "بي ان سبورت", "بي إن سبورت", "بين سبورت",
        "ssc", "alkass", "al kass", "الكأس", "الكاس",
        "on sport", "onsport", "on time sport", "أون سبورت", "اون سبورت",
        "sport", "رياض", "سبورت"
    ).any { it in nm } || BEIN_NUMBERED_OR_4K_REGEX.containsMatchIn(normalizeArabicChars(nm))
    if (groupNonSports && !channelIsStrongSports) return false
    return SPORTS_KEYWORDS.any { it in combined } || BEIN_NUMBERED_OR_4K_REGEX.containsMatchIn(normCombined)
}

private val ALGERIA_GROUP_KEYWORDS = listOf("algeria", "algerie", "الجزائر", "جزائر")

private val ALGERIA_CHANNEL_KEYWORDS = listOf(
    "الجزائريه", "الجزائر الدوليه", "canal algerie", "algerie ", "algeria ",
    "entv", "al24", "echorouk", "echourouk", "el heddaf", "elheddaf", "الهداف",
    "el bilad", "elbilad", "البلاد", "samira", "سميره", "bahia", "البهيه",
    "beur tv", "el fadjr", "alfadjr", "berbere", "almagharibia"
)

fun isAlgeriaChannel(group: String?, name: String?): Boolean {
    val grp = normalizeArabicChars(repairArabicMojibake(group.orEmpty()).replace('_', ' '))
    if (ALGERIA_GROUP_KEYWORDS.any { it in grp }) return true
    val nm = normalizeArabicChars(name.orEmpty())
    return ALGERIA_CHANNEL_KEYWORDS.any { it in nm }
}

private fun isBeinNameOrGroup(group: String?, name: String?): Boolean {
    val combined = normalizeArabicChars("${group.orEmpty()} ${name.orEmpty()}")
    return "bein" in combined || "بي ان" in combined || "بين سبورت" in combined
}

/**
 * Bilingual beIN SPORTS check examining both `group` and `name` while strictly rejecting
 * kids/movies/entertainment channels (e.g., `Baraem`, `Boomerang`, `beIN Movies`, `Jeem`).
 */
fun isBeinSportsChannel(group: String?, name: String?): Boolean {
    if (!isSportsChannel(group, name)) return false
    return isBeinNameOrGroup(group, name)
}

internal fun cleanRawChannelGroup(group: String?): String {
    val cleaned = repairArabicMojibake(group?.trim().orEmpty())
        .replace('_', ' ')
        .replace(CHANNEL_QUALITY_SUFFIX, " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    return cleaned.ifBlank { "Live TV" }
}

fun normalizeChannelGroup(group: String?, name: String?): String {
    val raw = repairArabicMojibake(group?.trim().orEmpty()).replace('_', ' ').replace(WHITESPACE_REGEX, " ").trim()
    val combined = normalizeArabicChars("$raw ${name.orEmpty()}")
    if (isBeinSportsChannel(raw, name)) {
        return "beIN SPORTS"
    }
    if (isTodChannel(raw, name)) {
        return "TOD"
    }
    return when {
        "ssc" in combined || "السعوديه الرياضيه" in combined || "اس اس سي" in combined -> "SSC Sports"
        "on time" in combined || "ontime" in combined || "on sport" in combined || "onsport" in combined ||
            "اون تايم" in combined || "اون سبورت" in combined -> "ON Sport"
        "alkass" in combined || "al kass" in combined || "الكاس" in combined -> "Alkass Sports"
        "ad sport" in combined || "abu dhabi" in combined || "ابوظبي الرياضيه" in combined || "ابو ظبي الرياضيه" in combined -> "AD Sports"
        "dubai sport" in combined || "دبي الرياضيه" in combined -> "Dubai Sports"
        "arryadia" in combined || "الرياضيه المغربيه" in combined -> "Arryadia"
        raw.isNotBlank() -> raw.replace(CHANNEL_QUALITY_SUFFIX, " ").replace(WHITESPACE_REGEX, " ").trim().ifBlank { "Sports" }
        else -> "Sports"
    }
}

fun groupPriority(group: String): Int {
    val g = group.lowercase()
    return when {
        g == "bein sports" -> 0
        "bein" in g -> 1
        g == "tod" || TOD_WORD_REGEX.containsMatchIn(g) -> 2
        "ssc" in g -> 3
        "on sport" in g || "ontime" in g -> 4
        "alkass" in g -> 5
        "ad sport" in g -> 6
        "dubai sport" in g -> 7
        "arryadia" in g -> 8
        "sport" in g || "رياض" in g || "dazn" in g || "espn" in g || "sky" in g -> 9
        else -> 10
    }
}

data class ChannelSortKey(
    val tier: Int,
    val number: Int,
    val name: String
) : Comparable<ChannelSortKey> {
    override fun compareTo(other: ChannelSortKey): Int {
        val tierCmp = tier.compareTo(other.tier)
        if (tierCmp != 0) return tierCmp
        val numCmp = number.compareTo(other.number)
        if (numCmp != 0) return numCmp
        return name.compareTo(other.name)
    }
}

/**
 * Natural numeric ordering so primary numbered channels (`beIN SPORTS 1, 2, 3… 10`)
 * always appear ahead of language/extra variants (`beIN English 1`, `MAX 1`, `XTRA 1`, `News`).
 */
fun channelSortKey(name: String): ChannelSortKey {
    val rawNorm = normalizeArabicChars(name)
    val norm = normalizeArabicChars(name.replace(CHANNEL_QUALITY_SUFFIX, " "))
    val isDedicated4k = (norm.filter(Char::isLetterOrDigit) in setOf("bein", "beinsport", "beinsports")) &&
        ("4k" in rawNorm || "uhd" in rawNorm)
    val tier = when {
        listOf("english", "eng", "انجليزي", "انجلش").any { it in norm } -> 1
        listOf("french", "france", "fr", "فرنسي").any { it in norm } -> 2
        listOf("max", "xtra", "extra", "premium", "plus", "ماكس", "اكسترا", "بريميوم", "بلس").any { it in norm } -> 3
        listOf("news", "نيوز", "afc", "nba", "f1").any { it in norm } -> 4
        else -> 0
    }
    val num = if (isDedicated4k) 99 else FIRST_NUMBER_REGEX.find(norm)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE
    return ChannelSortKey(tier, num, norm)
}

internal fun cleanChannelDisplayName(raw: String): String {
    val stripped = raw
        .replace(DISPLAY_QUALITY_STRIP_REGEX, " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()
    val rawLower = raw.lowercase()
    // Keep "4K" when it IS the channel's identity (e.g. "beIN 4K" or "beIN SPORTS 4K")
    if (stripped.lowercase() in setOf("bein", "bein sport", "bein sports") && ("4k" in rawLower || "uhd" in rawLower)) {
        return "$stripped 4K"
    }
    return stripped.ifBlank { raw.trim() }
}

private fun orderAndMergeStations(
    stations: List<Station>,
    preferredProviderId: String? = null
): List<Station> {
    val deduped = stations.distinctBy { it.source.entry.id to it.channel.ref }
    val sorted = deduped.sortedWith(
        compareByDescending<Station> { it.qualityRank }
            .thenByDescending { !it.channel.logoUrl.isNullOrBlank() }
            .thenBy { it.source.entry.id }
            .thenBy { it.channel.ref }
    )
    if (preferredProviderId == null) return sorted
    val preferred = sorted.filter { it.source.entry.id == preferredProviderId }
    val others = sorted.filter { it.source.entry.id != preferredProviderId }
    return preferred + others
}

fun indexStationsByKey(stations: List<Station>): Map<String, List<Station>> =
    if (stations.isEmpty()) emptyMap() else stations.groupBy { it.normalizedKey }

fun aggregateChannels(
    visibleStations: List<Station>,
    allStations: List<Station> = visibleStations,
    liveChannelKeys: Set<String> = emptySet(),
    preferredProviderId: String? = null,
    allByKeyOverride: Map<String, List<Station>>? = null,
    preserveNativeNonSportsGroups: Boolean = false
): List<AggregatedChannel> {
    if (visibleStations.isEmpty()) return emptyList()
    val allByKey = allByKeyOverride ?: allStations.groupBy { it.normalizedKey }
    val grouped = visibleStations.groupBy { st ->
        val grp = if (preserveNativeNonSportsGroups && !st.isSports) st.rawCleanGroup else st.normalizedGroup
        grp to st.normalizedKey
    }
    return grouped.map { (groupAndKey, groupStations) ->
        val (group, normKey) = groupAndKey
        val fullPool = allByKey[normKey].orEmpty().ifEmpty { groupStations }
        val ordered = orderAndMergeStations(fullPool, preferredProviderId)
        val displayPrimary = orderAndMergeStations(groupStations, preferredProviderId).first()
        val logo = ordered.firstNotNullOfOrNull { it.channel.logoUrl?.takeIf(String::isNotBlank) }
        val displayName = displayPrimary.cleanName
        AggregatedChannel(
            key = "$group:$normKey:${preferredProviderId ?: "all"}",
            matchKey = normKey,
            name = displayName,
            group = group,
            logoUrl = logo,
            stations = ordered,
            preferredProviderId = preferredProviderId,
            isLive = normKey in liveChannelKeys
        )
    }.sortedWith(
        compareBy<AggregatedChannel> { groupPriority(it.group) }
            .thenBy { it.group.lowercase() }
            .thenBy { channelSortKey(it.name) }
    )
}

/**
 * Builds one clean `beIN SPORTS` rail per active provider that carries beIN channels.
 * Each card keeps ALL other active providers matching that channel attached inside `stations`
 * so tapping a card starts on that provider's best quality while keeping 1-tap switching inside the player.
 */
fun buildBeinProviderRails(
    sources: List<Installed>,
    allStations: List<Station>,
    liveChannelKeys: Set<String> = emptySet(),
    searchQuery: String = ""
): List<ProviderChannelRail> {
    val q = normalizedToken(searchQuery)
    val allByKey = allStations.groupBy { it.normalizedKey }
    return sources.mapNotNull { prov ->
        val provBein = allStations.filter { it.source.entry.id == prov.entry.id && it.isBein }
        if (provBein.isEmpty()) return@mapNotNull null
        val cards = provBein.groupBy { it.normalizedKey }.map { (normKey, ownStations) ->
            val orderedOwn = orderAndMergeStations(ownStations)
            val displayPrimary = orderedOwn.first()
            val fullPool = allByKey[normKey].orEmpty().ifEmpty { ownStations }
            val orderedAll = orderAndMergeStations(fullPool, preferredProviderId = prov.entry.id)
            val logo = orderedAll.firstNotNullOfOrNull { it.channel.logoUrl?.takeIf(String::isNotBlank) }
            AggregatedChannel(
                key = "bein:${prov.entry.id}:$normKey",
                matchKey = normKey,
                name = cleanChannelDisplayName(displayPrimary.channel.name),
                group = "beIN SPORTS",
                logoUrl = logo,
                stations = orderedAll,
                preferredProviderId = prov.entry.id,
                isLive = normKey in liveChannelKeys
            )
        }.filter { card ->
            q.isEmpty() ||
                normalizedToken(card.name).contains(q) ||
                normalizedToken(card.group).contains(q) ||
                normalizedToken(prov.entry.name).contains(q)
        }.sortedBy { channelSortKey(it.name) }
        if (cards.isEmpty()) null else ProviderChannelRail(prov, cards)
    }
}

/**
 * Builds one clean Algeria rail per active provider that carries Algerian channels.
 */
fun buildAlgeriaProviderRails(
    sources: List<Installed>,
    allStations: List<Station>,
    liveChannelKeys: Set<String> = emptySet(),
    searchQuery: String = ""
): List<ProviderChannelRail> {
    val q = normalizedToken(searchQuery)
    val allByKey = allStations.groupBy { it.normalizedKey }
    return sources.mapNotNull { prov ->
        val provDz = allStations.filter { it.source.entry.id == prov.entry.id && it.isAlgeria }
        if (provDz.isEmpty()) return@mapNotNull null
        val cards = provDz.groupBy { it.normalizedKey }.map { (normKey, ownStations) ->
            val orderedOwn = orderAndMergeStations(ownStations)
            val displayPrimary = orderedOwn.first()
            val fullPool = allByKey[normKey].orEmpty().ifEmpty { ownStations }
            val orderedAll = orderAndMergeStations(fullPool, preferredProviderId = prov.entry.id)
            val logo = orderedAll.firstNotNullOfOrNull { it.channel.logoUrl?.takeIf(String::isNotBlank) }
            AggregatedChannel(
                key = "algeria:${prov.entry.id}:$normKey",
                matchKey = normKey,
                name = cleanChannelDisplayName(displayPrimary.channel.name),
                group = "Algeria",
                logoUrl = logo,
                stations = orderedAll,
                preferredProviderId = prov.entry.id,
                isLive = normKey in liveChannelKeys
            )
        }.filter { card ->
            q.isEmpty() ||
                normalizedToken(card.name).contains(q) ||
                normalizedToken(card.group).contains(q) ||
                normalizedToken(prov.entry.name).contains(q)
        }.sortedBy { channelSortKey(it.name) }
        if (cards.isEmpty()) null else ProviderChannelRail(prov, cards)
    }
}

private fun fixtureTargetKeys(channelName: String?): Set<String> {
    if (channelName.isNullOrBlank()) return emptySet()
    return channelName.split(CHANNEL_SPLIT_DELIM_REGEX)
        .map { matchChannelKey(it) }
        .filter { it.length >= 3 }
        .toSet()
}

/**
 * O(1) indexed version of [enrichFixtureWithChannels] using a precomputed [stationsByKey] map
 * so rendering hundreds of match cards never scans 2,000+ stations per card on the UI thread.
 */
fun enrichFixtureWithStationIndex(
    game: Fixture,
    stationsByKey: Map<String, List<Station>>
): Fixture {
    if (stationsByKey.isEmpty()) return game
    val targets = fixtureTargetKeys(game.broadcastChannel)
    if (targets.isEmpty()) return game

    val candidateStations = targets.flatMap { stationsByKey[it].orEmpty() }
    if (candidateStations.isEmpty()) return game
    return enrichFixtureFromCandidates(game, candidateStations)
}

/**
 * Enriches a match fixture with:
 * 1) Same-provider quality-tier channel mirrors (e.g. YacineTV 1080p/720p/360p/244p) so Matches
 *    gets the exact same in-player quality switcher as Channels.
 * 2) Cross-provider matching channels (with their own quality tiers), sorted highest-quality-first.
 */
fun enrichFixtureWithChannels(game: Fixture, stations: List<Station>): Fixture {
    if (stations.isEmpty()) return game
    val targets = fixtureTargetKeys(game.broadcastChannel)
    if (targets.isEmpty()) return game
    val candidateStations = stations.filter { it.normalizedKey in targets }
    if (candidateStations.isEmpty()) return game
    return enrichFixtureFromCandidates(game, candidateStations)
}

private fun enrichFixtureFromCandidates(
    game: Fixture,
    candidateStations: List<Station>
): Fixture {
    val existingProviders = game.broadcasts.map { it.source.entry.id }.toSet()
    val existingKeys = game.broadcasts.map { it.source.entry.id to it.ref }.toMutableSet()

    val matching = candidateStations.sortedWith(
        compareByDescending<Station> { it.qualityRank }
            .thenByDescending { !it.channel.logoUrl.isNullOrBlank() }
            .thenBy { it.source.entry.id }
            .thenBy { it.channel.ref }
    )

    val extra = mutableListOf<Broadcast>()
    val seenQualityPerProvider = mutableMapOf<String, MutableSet<String>>()

    // 1) Attach same-provider distinct quality mirrors (so YacineTV live matches get 1080p/720p/360p/244p!)
    for (providerId in existingProviders) {
        val ownMatches = matching.filter { it.source.entry.id == providerId }
        val seenQual = seenQualityPerProvider.getOrPut(providerId) { mutableSetOf() }
        for (st in ownMatches) {
            val pair = st.source.entry.id to st.channel.ref
            if (pair in existingKeys) continue
            val qLabel = st.qualityLabel ?: continue
            if (!seenQual.add(qLabel)) continue
            existingKeys += pair
            extra += st.toBroadcast()
        }
    }

    // 2) Attach other active providers carrying the same channel (keep distinct quality mirrors per provider)
    val otherProviders = matching.filter { it.source.entry.id !in existingProviders }
    val perProviderCount = mutableMapOf<String, Int>()
    for (st in otherProviders) {
        val pair = st.source.entry.id to st.channel.ref
        if (pair in existingKeys) continue
        val pid = st.source.entry.id
        val seenQual = seenQualityPerProvider.getOrPut(pid) { mutableSetOf() }
        val qKey = st.qualityLabel ?: "__default__"
        if (qKey in seenQual && perProviderCount.getOrDefault(pid, 0) >= 1) continue
        val count = perProviderCount.getOrDefault(pid, 0)
        if (count >= 4) continue
        seenQual += qKey
        perProviderCount[pid] = count + 1
        existingKeys += pair
        extra += st.toBroadcast()
    }

    if (extra.isEmpty()) return game
    val cleanExisting = game.broadcasts.map { b ->
        b.copy(label = b.source.entry.name)
    }
    return game.copy(
        broadcasts = cleanExisting + extra,
        providerIds = game.providerIds + extra.map { it.source.entry.id }
    )
}

fun liveChannelKeySet(fixtures: List<Fixture>): Set<String> =
    fixtures.asSequence()
        .filter { it.live }
        .flatMap { fixtureTargetKeys(it.broadcastChannel).asSequence() }
        .toSet()

/**
 * Pairs live schedule fixtures with matching sports channels for the "On Air Right Now" rail.
 * Deduplicates by canonical channel key so each live channel appears once.
 */
fun buildOnAirItems(
    liveFixtures: List<Fixture>,
    allStations: List<Station>,
    filter: ChannelFilter,
    searchQuery: String = ""
): List<OnAirChannel> {
    if (liveFixtures.isEmpty() || allStations.isEmpty()) return emptyList()
    val q = normalizedToken(searchQuery)
    val seenKeys = mutableSetOf<String>()
    val result = mutableListOf<OnAirChannel>()

    for (raw in liveFixtures) {
        if (!raw.live) continue
        val targets = fixtureTargetKeys(raw.broadcastChannel)
        if (targets.isEmpty()) continue
        val matchingStations = allStations.filter { it.normalizedKey in targets }
        if (matchingStations.isEmpty()) continue

        val allowedStations = if (q.isNotEmpty()) {
            matchingStations
        } else {
            when (filter) {
                ChannelFilter.Algeria -> matchingStations.filter { it.isAlgeria }
                ChannelFilter.BeinSports -> matchingStations.filter { it.isBein }
                is ChannelFilter.Provider -> matchingStations.filter { it.source.entry.id == filter.id }
            }
        }
        if (allowedStations.isEmpty()) continue

        val primaryKey = allowedStations.first().normalizedKey
        if (!seenKeys.add(primaryKey)) continue

        val enriched = enrichFixtureWithChannels(raw, allStations)
        if (enriched.broadcasts.isEmpty()) continue

        val bestStation = orderAndMergeStations(
            allowedStations,
            preferredProviderId = (filter as? ChannelFilter.Provider)?.id
        ).first()
        val displayChannel = cleanChannelDisplayName(bestStation.channel.name)
        val group = normalizeChannelGroup(bestStation.channel.group, bestStation.channel.name)
        val logo = matchingStations.firstNotNullOfOrNull { it.channel.logoUrl?.takeIf(String::isNotBlank) }

        if (q.isNotEmpty()) {
            val haystack = listOf(
                displayChannel,
                group,
                raw.match.home.name,
                raw.match.away.name,
                raw.homeArabic,
                raw.awayArabic,
                raw.match.competition.orEmpty()
            ).any { normalizedToken(it).contains(q) }
            if (!haystack) continue
        }

        result += OnAirChannel(
            key = "onair:$primaryKey:${raw.key}",
            matchKey = primaryKey,
            channelName = displayChannel,
            group = group,
            logoUrl = logo,
            fixture = enriched
        )
    }

    return result.sortedWith(
        compareBy<OnAirChannel> { groupPriority(it.group) }
            .thenBy { channelSortKey(it.channelName) }
    )
}
