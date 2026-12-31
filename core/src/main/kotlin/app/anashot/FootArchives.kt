package app.anashot

import app.anashot.api.Format
import app.anashot.api.Match
import app.anashot.api.MatchProvider
import app.anashot.api.Status
import app.anashot.api.Stream
import app.anashot.api.Team
import app.anashot.api.WindowUtc
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

const val FOOTARCHIVES_PROVIDER_ID = "footarchives"
const val FOOTARCHIVES_BASE_URL = "https://www.footarchives.com"

enum class ReplayPart(val wireKey: String) {
    FULL_MATCH("full_match"),
    FIRST_HALF("first_half"),
    SECOND_HALF("second_half");

    fun label(ar: Boolean): String = when (this) {
        FULL_MATCH -> if (ar) "المباراة كاملة" else "Full Match"
        FIRST_HALF -> if (ar) "الشوط الأول" else "1st Half"
        SECOND_HALF -> if (ar) "الشوط الثاني" else "2nd Half"
    }
}

enum class ReplayMediaKind(val wireKey: String) {
    DIRECT_MEDIA("direct_media"),
    WEB_PLAYER("web_player")
}

data class ReplayMediaOption(
    val kind: ReplayMediaKind,
    val url: String,
    val format: Format? = null,
    val part: ReplayPart? = null,
    val quality: String? = null,
    val evidence: String = "iframe",
    val videoId: String? = null,
    val playerId: String? = null,
    val playerUrl: String? = null,
    val playbackHeaders: Map<String, String> = emptyMap()
) {
    val isDirect: Boolean get() = kind == ReplayMediaKind.DIRECT_MEDIA && format != null

    val isHostedMegas4Player: Boolean
        get() {
            if (kind != ReplayMediaKind.WEB_PLAYER) return false
            val parsed = url.toHttpUrlOrNull() ?: return false
            return parsed.isHttps &&
                parsed.host.equals("s3.g.megas4.com", ignoreCase = true) &&
                parsed.encodedPath.endsWith("_player.html", ignoreCase = true)
        }

    val isDailymotionEmbed: Boolean
        get() = kind == ReplayMediaKind.WEB_PLAYER &&
            DailymotionExtractor.isDailymotionUrl(url) &&
            (videoId?.isNotBlank() == true || DailymotionExtractor.extractVideoId(url) != null)

    val isExternalEmbed: Boolean
        get() = kind == ReplayMediaKind.WEB_PLAYER && !isHostedMegas4Player

    val qualityRank: Int
        get() = streamQualityRank(quality)

    val hostLabel: String
        get() {
            val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT).orEmpty()
            return when {
                "dailymotion.com" in host -> "Dailymotion"
                "megas4.com" in host -> "Direct HD"
                "ok.ru" in host -> "OK.ru"
                "vk.com" in host || "vkvideo.ru" in host -> "VK Video"
                host.isNotBlank() -> host.removePrefix("www.").removePrefix("geo.")
                else -> "Web Player"
            }
        }
}

data class ParsedReplayTitle(
    val homeAr: String?,
    val awayAr: String?,
    val homeEn: String?,
    val awayEn: String?,
    val competitionAr: String,
    val competitionEn: String,
    val season: String?
)

data class ReplayPost(
    val id: String,
    val eventRef: String = "footarchives:$id",
    val title: String,
    val pageUrl: String,
    val publishedAt: String? = null,
    val updatedAt: String? = null,
    val publishedUtcMs: Long? = null,
    val matchKickoffUtc: Long? = null,
    val labels: List<String> = emptyList(),
    val thumbnailUrl: String? = null,
    val media: List<ReplayMediaOption> = emptyList(),
    val parsedTitle: ParsedReplayTitle = FootArchivesParser.parseMatchTitle(title, labels)
) {
    /** High-res Blogger poster for 10-foot Android TV, Tablet & Desktop cards while keeping [thumbnailUrl] verbatim. */
    val hdThumbnailUrl: String?
        get() {
            val raw = thumbnailUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
            if (!raw.contains("blogger.googleusercontent.com", ignoreCase = true) &&
                !raw.contains("bp.blogspot.com", ignoreCase = true)
            ) return raw
            return raw
                .replace("/s320/", "/s800/")
                .replace("/s400/", "/s800/")
                .replace("/s72-c/", "/s800/")
        }

    val hasDirectMedia: Boolean
        get() = media.any { it.isDirect }

    val hasResolvableHostedPlayer: Boolean
        get() = media.any { it.isHostedMegas4Player || it.isDailymotionEmbed }

    val hasNativeCapableMedia: Boolean
        get() = hasDirectMedia || hasResolvableHostedPlayer

    val bestDirectQuality: String?
        get() = media.filter { it.isDirect }.maxByOrNull { it.qualityRank }?.quality

    fun displayTitle(ar: Boolean): String {
        val h = homeDisplay(ar)
        val a = awayDisplay(ar)
        if (h != null && a != null) return "$h  vs  $a"
        return title.ifBlank { "FootArchives #$id" }
    }

    fun homeDisplay(ar: Boolean): String? =
        if (ar) parsedTitle.homeAr else (parsedTitle.homeEn ?: parsedTitle.homeAr)

    fun awayDisplay(ar: Boolean): String? =
        if (ar) parsedTitle.awayAr else (parsedTitle.awayEn ?: parsedTitle.awayAr)

    fun competitionDisplay(ar: Boolean): String =
        if (ar) parsedTitle.competitionAr else parsedTitle.competitionEn

    val seasonDisplay: String?
        get() = parsedTitle.season

    val homeMark: Int
        get() = 2 + (normalizedToken(parsedTitle.homeAr ?: title).hashCode() and 0xffff) % 30

    val awayMark: Int
        get() = 2 + (normalizedToken(parsedTitle.awayAr ?: id).hashCode() and 0xffff) % 30
}

data class ReplayMediaGroup(
    val part: ReplayPart?,
    val displayLabelAr: String,
    val displayLabelEn: String,
    val directOptions: List<ReplayMediaOption>,
    val webOptions: List<ReplayMediaOption>
) {
    fun label(ar: Boolean): String = if (ar) displayLabelAr else displayLabelEn
}

data class FootArchivesPage(
    val posts: List<ReplayPost>,
    val labels: List<String> = emptyList(),
    val reportedTotal: Int? = null,
    val reportedStart: Int = 1,
    val upstreamNextLinkPresent: Boolean = false,
    val nextStartCandidate: Int? = if (posts.isNotEmpty()) reportedStart + posts.size else null
)

data class CuratedReplayCompetition(
    val id: String,
    val nameEn: String,
    val nameAr: String,
    val arabicPrefix: String,
    val defaultQuery: String = arabicPrefix
) {
    fun display(ar: Boolean): String = if (ar) nameAr else nameEn
}

/**
 * Groups a post's media options into logical match parts (Full Match, 1st Half, 2nd Half)
 * for UI selection without mutating raw parsed [ReplayMediaOption.part] values.
 *
 * When a post has an unlabelled embed immediately followed by a `SECOND_HALF` embed
 * (FootArchives' standard 2-embed layout), the first embed is presented as **1st Half**.
 */
fun ReplayPost.groupedPlayableMedia(): List<ReplayMediaGroup> {
    val usable = media.filter { it.isDirect || it.isExternalEmbed }
    if (usable.isEmpty()) return emptyList()

    val hasExplicitSecond = usable.any { it.part == ReplayPart.SECOND_HALF }
    val hasExplicitFirst = usable.any { it.part == ReplayPart.FIRST_HALF }

    data class BucketKey(val order: Int, val part: ReplayPart?, val ar: String, val en: String)

    // First assign parts to standalone embeds so extracted direct streams (carrying playerUrl) inherit the exact same half!
    val inferredByEmbedUrl = HashMap<String, BucketKey>()
    val buckets = linkedMapOf<BucketKey, MutableList<ReplayMediaOption>>()
    var unlabelledIndex = 0

    fun bucketForPart(part: ReplayPart?, fallbackIndex: Int): BucketKey = when (part) {
        ReplayPart.FULL_MATCH -> BucketKey(0, ReplayPart.FULL_MATCH, "المباراة كاملة", "Full Match")
        ReplayPart.FIRST_HALF -> BucketKey(1, ReplayPart.FIRST_HALF, "الشوط الأول", "1st Half")
        ReplayPart.SECOND_HALF -> BucketKey(2, ReplayPart.SECOND_HALF, "الشوط الثاني", "2nd Half")
        null -> {
            if (usable.count { it.playerUrl == null } <= 1) {
                BucketKey(0, ReplayPart.FULL_MATCH, "المباراة كاملة", "Full Match")
            } else {
                BucketKey(3 + fallbackIndex, null, "الجزء $fallbackIndex", "Part $fallbackIndex")
            }
        }
    }

    // Pass 1: primary items (embeds and inline direct links without playerUrl)
    for (opt in usable) {
        if (opt.playerUrl != null) continue
        val inferredPart: ReplayPart? = when {
            opt.part != null -> opt.part
            !hasExplicitFirst && hasExplicitSecond && unlabelledIndex == 0 -> ReplayPart.FIRST_HALF
            else -> null
        }
        val idxForFallback = if (opt.part == null) ++unlabelledIndex else unlabelledIndex
        val key = bucketForPart(inferredPart, idxForFallback)
        inferredByEmbedUrl[opt.url] = key
        buckets.getOrPut(key) { mutableListOf() }.add(opt)
    }

    // Pass 2: extracted direct streams (attach to their parent embed's exact half bucket!)
    for (opt in usable) {
        if (opt.playerUrl == null) continue
        val key = inferredByEmbedUrl[opt.playerUrl] ?: run {
            val inferredPart: ReplayPart? = when {
                opt.part != null -> opt.part
                !hasExplicitFirst && hasExplicitSecond && unlabelledIndex == 0 -> ReplayPart.FIRST_HALF
                else -> null
            }
            val idxForFallback = if (opt.part == null) ++unlabelledIndex else unlabelledIndex
            bucketForPart(inferredPart, idxForFallback)
        }
        buckets.getOrPut(key) { mutableListOf() }.add(opt)
    }

    return buckets.entries
        .sortedBy { it.key.order }
        .map { (k, items) ->
            val directs = items
                .filter { it.isDirect }
                .distinctBy { it.url }
                .sortedByDescending { it.qualityRank }
            val webs = items
                .filter { it.isExternalEmbed }
                .distinctBy { it.url }
            ReplayMediaGroup(
                part = k.part,
                displayLabelAr = k.ar,
                displayLabelEn = k.en,
                directOptions = directs,
                webOptions = webs
            )
        }
        .filter { it.directOptions.isNotEmpty() || it.webOptions.isNotEmpty() }
}

/**
 * Virtual [MatchProvider] registry allowing direct FootArchives MP4/HLS/DASH streams
 * to play natively inside Android's `PlayerActivity` and Desktop's `DesktopMpvPlayer`
 * with full quality switching (`720p` / `480p` / `360p`), seek bar, PiP, and failover.
 */
object FootArchivesDirectPlayback {
    private val registeredStreams = ConcurrentHashMap<String, List<Stream>>()
    private val providerCache = ConcurrentHashMap<String, Installed>()

    private fun virtualSource(partLabel: String?): Installed {
        val cleanPart = partLabel?.trim()?.takeIf { it.isNotBlank() }
        val id = if (cleanPart == null) FOOTARCHIVES_PROVIDER_ID
        else "${FOOTARCHIVES_PROVIDER_ID}_${normalizedToken(cleanPart).ifBlank { "replay" }}"
        val name = if (cleanPart == null) "FootArchives" else "FootArchives · $cleanPart"
        return providerCache.computeIfAbsent("$id|$name") {
            val provider = object : MatchProvider {
                override val id: String = id
                override val version: Int = 1
                override fun selfTest() = Unit
                override fun listMatches(windowUtc: WindowUtc): List<Match> = emptyList()
                override fun resolve(eventRef: String): List<Stream> = registeredStreams[eventRef].orEmpty()
            }
            Installed(
                entry = Entry(
                    id = id,
                    name = name,
                    version = 1,
                    api = 2,
                    minSdk = 24,
                    className = "app.anashot.FootArchivesVirtualProvider",
                    url = FOOTARCHIVES_BASE_URL,
                    digest = "",
                    revoked = false
                ),
                provider = provider
            )
        }
    }

    /**
     * Builds a ready-to-play [Fixture] and preferred [Broadcast] for a chosen [ReplayMediaGroup]'s
     * direct media streams (`720p`, `480p`, `360p`).
     */
    fun buildPlayableFixture(
        post: ReplayPost,
        group: ReplayMediaGroup,
        chosenOption: ReplayMediaOption? = null,
        homeBadgeUrl: String? = null,
        awayBadgeUrl: String? = null,
        ar: Boolean = true
    ): Pair<Fixture, Broadcast>? {
        val directs = group.directOptions.filter { it.isDirect }
        if (directs.isEmpty()) return null

        // Cap registry size to prevent unbounded growth in long sessions
        if (registeredStreams.size > 256) {
            registeredStreams.clear()
        }

        val source = virtualSource(group.label(ar))
        val defaultHeaders = buildMap {
            put("Referer", post.playerUrlFor(directs.first()) ?: post.pageUrl)
            put("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36")
        }

        val allStreams = directs.map { opt ->
            val streamHeaders = if (opt.playbackHeaders.isNotEmpty()) opt.playbackHeaders else defaultHeaders
            Stream(
                url = opt.url,
                format = opt.format ?: Format.MP4,
                headers = streamHeaders,
                quality = opt.quality
            )
        }

        val broadcasts = directs.mapIndexed { idx, opt ->
            val ref = "fa:${post.id}:${group.part?.wireKey ?: "part"}:$idx"
            // Put the specific quality stream first, followed by other qualities of the SAME part as fallback
            val orderedForRef = listOf(allStreams[idx]) + allStreams.filterIndexed { i, _ -> i != idx }
            registeredStreams[ref] = orderedForRef
            val qLabel = cleanStreamQuality(opt.quality) ?: opt.quality ?: "HD"
            Broadcast(
                source = source,
                ref = ref,
                label = "${group.label(ar)} · $qLabel",
                qualityLabel = qLabel,
                qualityRank = if (opt.qualityRank > 0) opt.qualityRank else (4 - idx).coerceAtLeast(1)
            )
        }

        val homeAr = post.parsedTitle.homeAr ?: post.title
        val awayAr = post.parsedTitle.awayAr ?: group.displayLabelAr
        val homeEn = post.parsedTitle.homeEn ?: homeAr
        val awayEn = post.parsedTitle.awayEn ?: (if (post.parsedTitle.awayAr != null) awayAr else group.displayLabelEn)
        val compEn = listOfNotNull(post.parsedTitle.competitionEn, post.parsedTitle.season).joinToString(" ")
        val compAr = listOfNotNull(post.parsedTitle.competitionAr, post.parsedTitle.season).joinToString(" ")

        val match = Match(
            eventRef = "${post.eventRef}:${group.part?.wireKey ?: "replay"}",
            home = Team(name = homeEn, badgeUrl = homeBadgeUrl),
            away = Team(name = awayEn, badgeUrl = awayBadgeUrl),
            kickoffUtc = post.publishedUtcMs,
            status = Status.FINISHED,
            hasStream = true,
            competition = compEn,
            channel = "FootArchives",
            commentary = group.label(ar)
        )

        val fixture = Fixture(
            match = match,
            homeMark = post.homeMark,
            awayMark = post.awayMark,
            homeArabic = homeAr,
            awayArabic = awayAr,
            leagueArabic = compAr,
            broadcasts = broadcasts,
            logoUrl = post.hdThumbnailUrl,
            providerIds = setOf(source.entry.id)
        )

        val preferred = chosenOption?.let { target ->
            val idx = directs.indexOfFirst { it.url == target.url }
            broadcasts.getOrNull(idx)
        } ?: broadcasts.maxByOrNull { it.qualityRank } ?: broadcasts.first()

        return fixture to preferred
    }

    private fun ReplayPost.playerUrlFor(option: ReplayMediaOption): String? =
        option.playerUrl?.takeIf { it.startsWith("https://") }
}

/**
 * Pure-Kotlin static parser for FootArchives' Blogger JSON feed and hosted player HTML.
 * Never executes remote JavaScript (`eval`); parses only HTML media/embed tags and static
 * `var|let|const name = {...}` object/array literals.
 */
object FootArchivesParser {

    val curatedCompetitions: List<CuratedReplayCompetition> = listOf(
        CuratedReplayCompetition("ucl", "Champions League", "دوري أبطال أوروبا", "دوري ابطال اوروبا"),
        CuratedReplayCompetition("epl", "Premier League", "الدوري الإنجليزي", "الدوري الانجليزي"),
        CuratedReplayCompetition("laliga", "LaLiga", "الدوري الإسباني", "الدوري الاسباني"),
        CuratedReplayCompetition("seriea", "Serie A", "الدوري الإيطالي", "الدوري الايطالي"),
        CuratedReplayCompetition("bundesliga", "Bundesliga", "الدوري الألماني", "الدوري الالماني"),
        CuratedReplayCompetition("ligue1", "Ligue 1", "الدوري الفرنسي", "الدوري الفرنسي"),
        CuratedReplayCompetition("wc", "World Cup", "كأس العالم", "كاس العالم"),
        CuratedReplayCompetition("spl", "Saudi League", "الدوري السعودي", "الدوري السعودي"),
        CuratedReplayCompetition("caf", "CAF Champions League", "دوري أبطال أفريقيا", "دوري ابطال افريقيا"),
        CuratedReplayCompetition("afcon", "AFCON", "كأس أمم أفريقيا", "كاس افريقيا"),
        CuratedReplayCompetition("euro", "EURO", "كأس أمم أوروبا", "كاس اوروبا"),
        CuratedReplayCompetition("dz", "Algerian League", "الدوري الجزائري", "الدوري الجزائري")
    )

    private val POST_ID_REGEX = Regex("""\.post-(\d+)$""")
    private val NUMERIC_ID_REGEX = Regex("""^\d+$""")
    private val QUALITY_KEY_REGEX = Regex("""^\d{3,4}p?$""", RegexOption.IGNORE_CASE)
    private val SEASON_REGEX = Regex("""\b((?:19|20)\d{2}(?:/(?:19|20)\d{2})?)\b""")
    private val ARABIC_DIACRITICS = Regex("""[\u064B-\u065F\u0670\u0640]""")
    private val JS_ASSIGNMENT_REGEX = Regex("""\b(?:var|let|const)\s+[A-Za-z_$][\w$]*\s*=\s*([\[{])""")
    private val JS_TOKEN_REGEX = Regex(""""(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|//[^\n]*|/\*[\s\S]*?\*/|[{}\[\]]""")
    private val SKIPPED_SCRIPT_KEYS = setOf("poster", "image", "thumbnail", "thumbnailUrl")

    private val IGNORED_SCHEMES = listOf(
        "javascript:", "data:", "vbscript:", "file:", "intent:", "about:", "blob:", "mailto:", "tel:"
    )

    /**
     * Builds a canonical FootArchives Blogger JSON feed URL.
     * Rebuilds `/feeds/posts/default/-/{encoded_label}` directly (encoding `/` as `%2F`)
     * to avoid Blogger's malformed duplicate-path `rel="next"` links.
     */
    fun buildFeedUrl(
        startIndex: Int = 1,
        limit: Int = 20,
        query: String? = null,
        label: String? = null,
        postId: String? = null
    ): String {
        val sb = StringBuilder(FOOTARCHIVES_BASE_URL).append("/feeds/posts/default")
        if (!postId.isNullOrBlank()) {
            val cleanId = postId.trim()
            require(NUMERIC_ID_REGEX.matches(cleanId)) { "Post ID must be numeric" }
            sb.append('/').append(cleanId).append("?alt=json")
            return sb.toString()
        }
        require(startIndex >= 1 && limit in 1..100) {
            "Use a positive start index and a page size from 1 to 100"
        }
        if (!label.isNullOrBlank()) {
            sb.append("/-/").append(percentEncodePathSegment(label.trim()))
        }
        sb.append("?alt=json")
        sb.append("&start-index=").append(startIndex)
        sb.append("&max-results=").append(limit)
        if (!query.isNullOrBlank()) {
            sb.append("&q=").append(URLEncoder.encode(query.trim(), "UTF-8"))
        }
        return sb.toString()
    }

    private fun percentEncodePathSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun safeUrl(raw: String?, baseUrl: String): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (IGNORED_SCHEMES.any { lower.startsWith(it) }) return null
        val base = baseUrl.toHttpUrlOrNull() ?: return null
        val resolved = base.resolve(trimmed) ?: return null
        if (resolved.scheme != "http" && resolved.scheme != "https") return null
        if (resolved.host.isBlank() || resolved.username.isNotEmpty() || resolved.password.isNotEmpty()) return null
        return resolved.toString()
    }

    fun detectFormat(url: String): Format? {
        val path = url.toHttpUrlOrNull()?.encodedPath?.lowercase(Locale.ROOT)
            ?: url.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
        return when {
            path.endsWith(".mp4") -> Format.MP4
            path.endsWith(".m3u8") -> Format.HLS
            path.endsWith(".mpd") -> Format.DASH
            else -> null
        }
    }

    fun partFromText(raw: String?): ReplayPart? {
        if (raw.isNullOrBlank()) return null
        val norm = raw
            .replace(ARABIC_DIACRITICS, "")
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .lowercase(Locale.ROOT)
            .trim()
        return when {
            "الشوط الاول" in norm || norm == "first" || norm == "first_half" -> ReplayPart.FIRST_HALF
            "الشوط الثاني" in norm || "الشوط التاني" in norm || norm == "second" || norm == "second_half" -> ReplayPart.SECOND_HALF
            "المباراة كاملة" in norm || "المباراه كامله" in norm || norm == "full" || norm == "fullmatch" || norm == "full_match" -> ReplayPart.FULL_MATCH
            else -> null
        }
    }

    /**
     * Parses a Blogger feed or single-post JSON response into a [FootArchivesPage].
     * Preserves 64-bit Blogger post IDs as exact decimal strings and leaves `matchKickoffUtc = null`.
     */
    fun parseResponse(jsonText: String): FootArchivesPage {
        val root = JSONObject(jsonText)
        return parseResponse(root)
    }

    fun parseResponse(root: JSONObject): FootArchivesPage {
        root.optJSONObject("entry")?.let { entryObj ->
            val post = parsePost(entryObj)
            return FootArchivesPage(
                posts = listOf(post),
                reportedStart = 1,
                nextStartCandidate = null
            )
        }
        val feed = root.optJSONObject("feed")
            ?: throw IllegalArgumentException("Response is not a Blogger post or feed")

        val reportedTotal = feed.optJSONObject("openSearch\$totalResults")
            ?.optString("\$t")
            ?.trim()
            ?.toIntOrNull()
        val reportedStart = feed.optJSONObject("openSearch\$startIndex")
            ?.optString("\$t")
            ?.trim()
            ?.toIntOrNull()
            ?.coerceAtLeast(1) ?: 1

        val linksArr = feed.optJSONArray("link")
        var hasNextLink = false
        if (linksArr != null) {
            for (i in 0 until linksArr.length()) {
                if (linksArr.optJSONObject(i)?.optString("rel") == "next") {
                    hasNextLink = true
                    break
                }
            }
        }

        val labels = mutableListOf<String>()
        val catArr = feed.optJSONArray("category")
        if (catArr != null) {
            for (i in 0 until catArr.length()) {
                val term = catArr.optJSONObject(i)?.optString("term")?.trim().orEmpty()
                if (term.isNotEmpty()) labels.add(term)
            }
        }

        val posts = mutableListOf<ReplayPost>()
        val entriesArr = feed.optJSONArray("entry")
        if (entriesArr != null) {
            for (i in 0 until entriesArr.length()) {
                val entryObj = entriesArr.optJSONObject(i) ?: continue
                posts.add(parsePost(entryObj))
            }
        }

        return FootArchivesPage(
            posts = posts,
            labels = labels,
            reportedTotal = reportedTotal,
            reportedStart = reportedStart,
            upstreamNextLinkPresent = hasNextLink,
            nextStartCandidate = if (posts.isNotEmpty()) reportedStart + posts.size else null
        )
    }

    fun parsePost(entry: JSONObject): ReplayPost {
        val rawId = entry.optJSONObject("id")?.optString("\$t").orEmpty()
        val idMatch = POST_ID_REGEX.find(rawId)
            ?: throw IllegalArgumentException("Unexpected Blogger post identity: $rawId")
        val postId = idMatch.groupValues[1]

        var pageUrl: String? = null
        val links = entry.optJSONArray("link")
        if (links != null) {
            for (i in 0 until links.length()) {
                val linkObj = links.optJSONObject(i) ?: continue
                if (linkObj.optString("rel") == "alternate") {
                    pageUrl = linkObj.optString("href").trim().takeIf { it.isNotEmpty() }
                    if (pageUrl != null) break
                }
            }
        }
        val parsedPage = pageUrl?.toHttpUrlOrNull()
        if (pageUrl == null || parsedPage == null || !parsedPage.host.equals("www.footarchives.com", ignoreCase = true)) {
            throw IllegalArgumentException("Missing FootArchives post URL")
        }

        val title = entry.optJSONObject("title")?.optString("\$t").orEmpty().trim()
        val publishedAt = entry.optJSONObject("published")?.optString("\$t")?.takeIf { it.isNotBlank() }
        val updatedAt = entry.optJSONObject("updated")?.optString("\$t")?.takeIf { it.isNotBlank() }
        val contentHtml = entry.optJSONObject("content")?.optString("\$t").orEmpty()

        val labels = mutableListOf<String>()
        val categories = entry.optJSONArray("category")
        if (categories != null) {
            for (i in 0 until categories.length()) {
                val term = categories.optJSONObject(i)?.optString("term")?.trim().orEmpty()
                if (term.isNotEmpty()) labels.add(term)
            }
        }

        val scan = scanHtmlContent(contentHtml, pageUrl)
        val thumb = scan.firstImageUrl
            ?: entry.optJSONObject("media\$thumbnail")?.optString("url")?.let { safeUrl(it, pageUrl) }

        return ReplayPost(
            id = postId,
            eventRef = "footarchives:$postId",
            title = title,
            pageUrl = pageUrl,
            publishedAt = publishedAt,
            updatedAt = updatedAt,
            publishedUtcMs = parseIsoTimestampMs(publishedAt),
            matchKickoffUtc = null,
            labels = labels,
            thumbnailUrl = thumb,
            media = scan.media,
            parsedTitle = parseMatchTitle(title, labels)
        )
    }

    /**
     * Statically extracts media from post HTML or hosted player HTML without executing JavaScript.
     */
    fun extractMedia(html: String, baseUrl: String): List<ReplayMediaOption> =
        scanHtmlContent(html, baseUrl).media

    private data class HtmlScanResult(
        val firstImageUrl: String?,
        val media: List<ReplayMediaOption>
    )

    private fun scanHtmlContent(html: String, baseUrl: String): HtmlScanResult {
        var firstImg: String? = null
        val collected = mutableListOf<ReplayMediaOption>()
        val inlineScripts = mutableListOf<String>()
        val pendingText = StringBuilder()

        var suppressDepth = 0
        val suppressedStack = mutableListOf<String>()
        var i = 0
        val n = html.length

        while (i < n) {
            val lt = html.indexOf('<', i)
            if (lt < 0) {
                if (suppressDepth == 0) {
                    pendingText.append(decodeHtmlEntities(html.substring(i))).append(' ')
                }
                break
            }
            if (lt > i && suppressDepth == 0) {
                pendingText.append(decodeHtmlEntities(html.substring(i, lt))).append(' ')
            }

            // HTML comment <!-- ... -->
            if (html.startsWith("<!--", lt)) {
                val endComment = html.indexOf("-->", lt + 4)
                i = if (endComment >= 0) endComment + 3 else n
                continue
            }

            val tagEnd = findTagEnd(html, lt + 1)
            if (tagEnd < 0) break

            val rawTag = html.substring(lt + 1, tagEnd).trim()
            i = tagEnd + 1
            if (rawTag.isEmpty() || rawTag.startsWith("!") || rawTag.startsWith("?")) continue

            val isClosing = rawTag.startsWith("/")
            val selfClosing = !isClosing && rawTag.endsWith("/")
            val cleanBody = if (isClosing) rawTag.substring(1).trim()
            else if (selfClosing) rawTag.substring(0, rawTag.length - 1).trim()
            else rawTag

            val nameEnd = cleanBody.indexOfFirst { it.isWhitespace() || it == '/' }
            val tagName = (if (nameEnd >= 0) cleanBody.substring(0, nameEnd) else cleanBody).lowercase(Locale.ROOT)
            if (tagName.isEmpty()) continue

            if (isClosing) {
                val matchIdx = suppressedStack.indexOfLast { it == tagName }
                if (matchIdx >= 0) {
                    while (suppressedStack.size > matchIdx) {
                        suppressedStack.removeAt(suppressedStack.lastIndex)
                    }
                    suppressDepth = suppressedStack.size
                }
                continue
            }

            val attrPart = if (nameEnd >= 0) cleanBody.substring(nameEnd) else ""

            if (tagName == "script" || tagName == "style") {
                val attrs = if (tagName == "script") parseTagAttributes(attrPart) else emptyMap()
                val closeNeedle = "</$tagName"
                val closePos = findCaseInsensitiveCloseTag(html, i, closeNeedle)
                val body = if (closePos >= 0) html.substring(i, closePos) else html.substring(i)
                if (tagName == "script" && !attrs.containsKey("src") && body.isNotBlank()) {
                    inlineScripts.add(body)
                }
                if (closePos >= 0) {
                    val closeGt = html.indexOf('>', closePos + closeNeedle.length)
                    i = if (closeGt >= 0) closeGt + 1 else n
                } else {
                    i = n
                }
                continue
            }

            if (tagName == "img" && firstImg == null) {
                val attrs = parseTagAttributes(attrPart)
                val rawSrc = attrs["src"]
                if (!rawSrc.isNullOrBlank()) {
                    firstImg = safeUrl(rawSrc, baseUrl)
                }
            } else if (tagName == "iframe" || tagName == "video" || tagName == "source") {
                val attrs = parseTagAttributes(attrPart)
                val rawSrc = attrs["src"] ?: attrs["data-src"]
                val url = safeUrl(rawSrc, baseUrl)
                if (url != null) {
                    val contextSlice = pendingText.let { sb ->
                        val start = (sb.length - 300).coerceAtLeast(0)
                        sb.substring(start)
                    }
                    pendingText.setLength(0)
                    val fmt = detectFormat(url)
                    if (tagName == "iframe" || fmt != null) {
                        val parsedUrl = url.toHttpUrlOrNull()
                        val isDm = DailymotionExtractor.isDailymotionUrl(url)
                        val videoId = if (isDm) DailymotionExtractor.extractVideoId(url) else null
                        val playerId = if (isDm) {
                            parsedUrl?.pathSegments?.lastOrNull()?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                        } else null
                        collected.add(
                            ReplayMediaOption(
                                kind = if (fmt != null) ReplayMediaKind.DIRECT_MEDIA else ReplayMediaKind.WEB_PLAYER,
                                url = url,
                                format = fmt,
                                part = partFromText(contextSlice),
                                quality = null,
                                evidence = if (fmt != null) "html_media" else "iframe",
                                videoId = videoId,
                                playerId = playerId
                            )
                        )
                    }
                }
            }

            if (!selfClosing && (tagName == "select" || tagName == "iframe")) {
                suppressedStack.add(tagName)
                suppressDepth = suppressedStack.size
            }
        }

        for (script in inlineScripts) {
            for (literal in extractLiteralObjects(script)) {
                collectScriptMedia(literal, baseUrl, part = null, quality = null, out = collected)
            }
        }

        val seen = HashSet<Triple<String, ReplayPart?, String?>>()
        val unique = mutableListOf<ReplayMediaOption>()
        for (item in collected) {
            val key = Triple(item.url, item.part, item.quality)
            if (seen.add(key)) {
                unique.add(item)
            }
        }
        return HtmlScanResult(firstImageUrl = firstImg, media = unique)
    }

    private fun findTagEnd(html: String, start: Int): Int {
        var quote: Char = 0.toChar()
        var j = start
        while (j < html.length) {
            val c = html[j]
            if (quote != 0.toChar()) {
                if (c == quote) quote = 0.toChar()
            } else {
                if (c == '"' || c == '\'') quote = c
                else if (c == '>') return j
            }
            j++
        }
        return -1
    }

    private fun findCaseInsensitiveCloseTag(html: String, fromIndex: Int, needleLower: String): Int {
        var idx = html.indexOf(needleLower, fromIndex, ignoreCase = true)
        while (idx >= 0) {
            val after = idx + needleLower.length
            if (after >= html.length || html[after] == '>' || html[after].isWhitespace()) {
                return idx
            }
            idx = html.indexOf(needleLower, idx + 1, ignoreCase = true)
        }
        return -1
    }

    private fun parseTagAttributes(attrText: String): Map<String, String> {
        if (attrText.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        var i = 0
        val n = attrText.length
        while (i < n) {
            while (i < n && (attrText[i].isWhitespace() || attrText[i] == '/')) i++
            if (i >= n) break
            val nameStart = i
            while (i < n && !attrText[i].isWhitespace() && attrText[i] != '=' && attrText[i] != '/') i++
            val name = attrText.substring(nameStart, i).lowercase(Locale.ROOT)
            if (name.isEmpty()) break
            while (i < n && attrText[i].isWhitespace()) i++
            if (i < n && attrText[i] == '=') {
                i++
                while (i < n && attrText[i].isWhitespace()) i++
                val value = if (i < n && (attrText[i] == '"' || attrText[i] == '\'')) {
                    val q = attrText[i++]
                    val valStart = i
                    while (i < n && attrText[i] != q) i++
                    val raw = attrText.substring(valStart, i)
                    if (i < n && attrText[i] == q) i++
                    raw
                } else {
                    val valStart = i
                    while (i < n && !attrText[i].isWhitespace()) i++
                    attrText.substring(valStart, i)
                }
                result[name] = decodeHtmlEntities(value)
            } else {
                result[name] = ""
            }
        }
        return result
    }

    private fun decodeHtmlEntities(input: String): String {
        if ('&' !in input) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '&') {
                val semi = input.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val entity = input.substring(i + 1, semi)
                    val decoded = when {
                        entity.equals("amp", ignoreCase = true) -> "&"
                        entity.equals("lt", ignoreCase = true) -> "<"
                        entity.equals("gt", ignoreCase = true) -> ">"
                        entity.equals("quot", ignoreCase = true) -> "\""
                        entity.equals("apos", ignoreCase = true) || entity == "#39" -> "'"
                        entity.equals("nbsp", ignoreCase = true) -> " "
                        entity.startsWith("#x", ignoreCase = true) ->
                            entity.substring(2).toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) }
                        entity.startsWith("#") ->
                            entity.substring(1).toIntOrNull(10)?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) }
                        else -> null
                    }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    private fun extractLiteralObjects(script: String): List<Any?> {
        val results = mutableListOf<Any?>()
        for (match in JS_ASSIGNMENT_REGEX.findAll(script)) {
            val start = match.groups[1]?.range?.first ?: continue
            val stack = ArrayDeque<Char>()
            for (token in JS_TOKEN_REGEX.findAll(script, start)) {
                val v = token.value
                if (v == "{" || v == "[") {
                    stack.addLast(v[0])
                } else if (v == "}" || v == "]") {
                    val expected = if (v == "}") '{' else '['
                    if (stack.isEmpty() || stack.removeLast() != expected) break
                    if (stack.isEmpty()) {
                        val slice = script.substring(start, token.range.last + 1)
                        val parsed = StaticJson5Parser.parseOrNull(slice)
                        if (parsed != null) results.add(parsed)
                        break
                    }
                }
            }
        }
        return results
    }

    private fun collectScriptMedia(
        value: Any?,
        baseUrl: String,
        part: ReplayPart?,
        quality: String?,
        out: MutableList<ReplayMediaOption>
    ) {
        when (value) {
            is Map<*, *> -> {
                for ((rawKey, child) in value) {
                    val key = rawKey?.toString() ?: continue
                    if (key in SKIPPED_SCRIPT_KEYS) continue
                    val childPart = partFromText(key) ?: part
                    val childQuality = if (QUALITY_KEY_REGEX.matches(key)) {
                        key.trimEnd('p', 'P') + "p"
                    } else {
                        quality
                    }
                    collectScriptMedia(child, baseUrl, childPart, childQuality, out)
                }
            }
            is List<*> -> {
                for (child in value) {
                    collectScriptMedia(child, baseUrl, part, quality, out)
                }
            }
            is String -> {
                val url = safeUrl(value, baseUrl) ?: return
                val fmt = detectFormat(url) ?: return
                out.add(
                    ReplayMediaOption(
                        kind = ReplayMediaKind.DIRECT_MEDIA,
                        url = url,
                        format = fmt,
                        part = part,
                        quality = quality,
                        evidence = "script_literal"
                    )
                )
            }
        }
    }

    /**
     * Extracts structured home/away teams, bilingual competition names, and season
     * from Arabic FootArchives titles and category labels.
     */
    fun parseMatchTitle(title: String, labels: List<String>): ParsedReplayTitle {
        val primaryLabel = labels.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val season = SEASON_REGEX.find(primaryLabel)?.groupValues?.get(1)
            ?: SEASON_REGEX.find(title)?.groupValues?.get(1)

        val compSource = primaryLabel.ifBlank { title }
        val (compAr, compEn) = resolveCompetitionBilingual(compSource)

        var working = title.trim()
        if (primaryLabel.isNotBlank()) {
            val idx = working.lastIndexOf(primaryLabel)
            if (idx > 0) working = working.substring(0, idx).trim()
        }
        // Also strip normalized competition + season tail when spelling differs slightly (e.g. slashes/spaces)
        if (season != null) {
            val seasonIdx = working.lastIndexOf(season)
            if (seasonIdx > 0 && seasonIdx >= working.length - season.length - 3) {
                working = working.substring(0, seasonIdx).trim()
            }
        }
        for (knownAr in COMPETITION_PREFIXES_SORTED) {
            val normWork = normalizeArabicSimple(working)
            val normComp = normalizeArabicSimple(knownAr)
            if (normWork.endsWith(normComp) && working.length > knownAr.length + 4) {
                working = working.substring(0, working.length - knownAr.length).trim()
                break
            }
        }

        working = working
            .removePrefix("مشاهدة مباراة ")
            .removePrefix("ملخص و مباراة ")
            .removePrefix("مباراة ")
            .removePrefix("نهائي ")
            .trim(' ', '-', '–', ':', '،', '|')

        val separators = listOf(" ضد ", " × ", " vs ", " VS ", " - ", " و ")
        var homeAr: String? = null
        var awayAr: String? = null
        for (sep in separators) {
            val parts = working.split(sep)
            if (parts.size == 2) {
                val left = parts[0].trim()
                val right = parts[1].trim()
                if (left.length in 2..36 && right.length in 2..36) {
                    homeAr = left
                    awayAr = right
                    break
                }
            }
        }

        return ParsedReplayTitle(
            homeAr = homeAr,
            awayAr = awayAr,
            homeEn = homeAr?.let(::translateArabicTeamToEnglish),
            awayEn = awayAr?.let(::translateArabicTeamToEnglish),
            competitionAr = compAr,
            competitionEn = compEn,
            season = season
        )
    }

    /**
     * Translates common English team/competition search queries into FootArchives' Arabic terms
     * so English-UI searches like `"Arsenal"`, `"Liverpool"`, `"Real Madrid"`, or `"World Cup"`
     * return matching archive posts immediately.
     */
    fun toFootArchivesSearchQuery(rawQuery: String): String {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return ""
        // Keep queries that already contain Arabic characters verbatim
        if (trimmed.any { it in '\u0600'..'\u06FF' }) return trimmed
        val norm = normalizedToken(trimmed)
        ENGLISH_TO_ARABIC_SEARCH[norm]?.let { return it }
        // Try multi-token replacement (e.g. "arsenal real madrid" -> "ارسنال ريال مدريد")
        val words = trimmed.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size >= 2) {
            val mapped = words.mapNotNull { w -> ENGLISH_TO_ARABIC_SEARCH[normalizedToken(w)] }
            if (mapped.size == words.size) return mapped.joinToString(" ")
        }
        return trimmed
    }

    private fun normalizeArabicSimple(s: String): String =
        s.replace(ARABIC_DIACRITICS, "")
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
            .lowercase(Locale.ROOT)
            .trim()

    private fun resolveCompetitionBilingual(raw: String): Pair<String, String> {
        val stripped = raw.replace(SEASON_REGEX, "").trim(' ', '-', '–', '/')
        val norm = normalizeArabicSimple(stripped)
        for ((prefixNorm, pair) in COMPETITION_BILINGUAL_MAP) {
            if (norm.contains(prefixNorm)) return pair
        }
        val fallback = stripped.ifBlank { "أرشيف المباريات" }
        return fallback to (if (stripped.isBlank()) "Full Match Archive" else stripped)
    }

    private fun translateArabicTeamToEnglish(arabicTeam: String): String? {
        val norm = normalizeArabicSimple(arabicTeam).replace(" ", "")
        return ARABIC_TEAM_TO_ENGLISH[norm]
    }

    private fun parseIsoTimestampMs(iso: String?): Long? {
        val raw = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            // Normalize +00:00 -> +0000 for JDK/Android API 24 SimpleDateFormat
            val normalized = if (raw.length > 6 && (raw[raw.length - 6] == '+' || raw[raw.length - 6] == '-') && raw[raw.length - 3] == ':') {
                raw.substring(0, raw.length - 3) + raw.substring(raw.length - 2)
            } else raw
            val pattern = if ('.' in normalized) "yyyy-MM-dd'T'HH:mm:ss.SSSZ" else "yyyy-MM-dd'T'HH:mm:ssZ"
            SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(normalized)?.time
        }.getOrNull()
    }

    private val COMPETITION_RAW_ENTRIES: List<Triple<String, String, String>> = listOf(
        Triple("دوري ابطال اوروبا", "دوري أبطال أوروبا", "UEFA Champions League"),
        Triple("الدوري الانجليزي", "الدوري الإنجليزي", "Premier League"),
        Triple("كاس الاتحاد الانجليزي", "كأس الاتحاد الإنجليزي", "FA Cup"),
        Triple("كاس الرابطة الانجليزية", "كأس الرابطة الإنجليزية", "Carabao Cup"),
        Triple("الدرع الخيرية", "الدرع الخيرية", "Community Shield"),
        Triple("الدوري الاسباني", "الدوري الإسباني", "LaLiga"),
        Triple("كاس ملك اسبانيا", "كأس ملك إسبانيا", "Copa del Rey"),
        Triple("كاس اسبانيا", "كأس إسبانيا", "Copa del Rey"),
        Triple("السوبر الاسباني", "السوبر الإسباني", "Spanish Super Cup"),
        Triple("الدوري الايطالي", "الدوري الإيطالي", "Serie A"),
        Triple("كاس ايطاليا", "كأس إيطاليا", "Coppa Italia"),
        Triple("كاس السوبر الايطالي", "السوبر الإيطالي", "Italian Super Cup"),
        Triple("الدوري الالماني", "الدوري الألماني", "Bundesliga"),
        Triple("كاس المانيا", "كأس ألمانيا", "DFB-Pokal"),
        Triple("السوبر الالماني", "السوبر الألماني", "German Super Cup"),
        Triple("الدوري الفرنسي", "الدوري الفرنسي", "Ligue 1"),
        Triple("كاس فرنسا", "كأس فرنسا", "Coupe de France"),
        Triple("يوروبا ليغ", "الدوري الأوروبي", "UEFA Europa League"),
        Triple("الدوري الاوروبي", "الدوري الأوروبي", "UEFA Europa League"),
        Triple("دوري المؤتمر الاوروبي", "دوري المؤتمر الأوروبي", "Conference League"),
        Triple("السوبر الاوروبي", "السوبر الأوروبي", "UEFA Super Cup"),
        Triple("دوري الامم الاوروبية", "دوري الأمم الأوروبية", "UEFA Nations League"),
        Triple("كاس العالم للاندية", "كأس العالم للأندية", "FIFA Club World Cup"),
        Triple("كاس القارات للاندية", "كأس القارات للأندية", "FIFA Intercontinental Cup"),
        Triple("كاس القارات", "كأس القارات", "Confederations Cup"),
        Triple("كاس العالم", "كأس العالم", "FIFA World Cup"),
        Triple("تصفيات كاس العالم", "تصفيات كأس العالم", "World Cup Qualifiers"),
        Triple("كاس امم اوروبا", "كأس أمم أوروبا", "UEFA EURO"),
        Triple("كاس اوروبا", "كأس أمم أوروبا", "UEFA EURO"),
        Triple("كاس امم افريقيا", "كأس أمم أفريقيا", "AFCON"),
        Triple("كاس افريقيا", "كأس أمم أفريقيا", "AFCON"),
        Triple("تصفيات كاس افريقيا", "تصفيات كأس أفريقيا", "AFCON Qualifiers"),
        Triple("دوري ابطال افريقيا", "دوري أبطال أفريقيا", "CAF Champions League"),
        Triple("كاس الكونفدرالية", "كأس الكونفدرالية", "CAF Confederation Cup"),
        Triple("السوبر الافريقي", "السوبر الأفريقي", "CAF Super Cup"),
        Triple("دوري ابطال اسيا", "دوري أبطال آسيا", "AFC Champions League"),
        Triple("كاس اسيا", "كأس آسيا", "AFC Asian Cup"),
        Triple("تصفيات كاس اسيا", "تصفيات كأس آسيا", "Asian Cup Qualifiers"),
        Triple("الدوري السعودي", "الدوري السعودي", "Saudi Pro League"),
        Triple("كاس خادم الحرميين", "كأس الملك السعودي", " Saudi King's Cup".trim()),
        Triple("الدوري المصري", "الدوري المصري", "Egyptian Premier League"),
        Triple("كاس مصر", "كأس مصر", "Egypt Cup"),
        Triple("الدوري المغربي", "الدوري المغربي", "Botola Pro"),
        Triple("الدوري الجزائري", "الدوري الجزائري", "Algerian Ligue 1"),
        Triple("كاس الجزائر", "كأس الجزائر", "Algerian Cup"),
        Triple("الدوري التونسي", "الدوري التونسي", "Tunisian Ligue 1"),
        Triple("كاس تونس", "كأس تونس", "Tunisian Cup"),
        Triple("الدوري القطري", "الدوري القطري", "Qatar Stars League"),
        Triple("الدوري الاماراتي", "الدوري الإماراتي", "UAE Pro League"),
        Triple("الدوري الاردني", "الدوري الأردني", "Jordanian Pro League"),
        Triple("الدوري البرتغالي", "الدوري البرتغالي", "Liga Portugal"),
        Triple("الدوري الهولندي", "الدوري الهولندي", "Eredivisie"),
        Triple("الدوري التركي", "الدوري التركي", "Turkish Süper Lig"),
        Triple("الدوري الامريكي", "الدوري الأمريكي", "MLS"),
        Triple("الدوري البرازيلي", "الدوري البرازيلي", "Brasileirão"),
        Triple("الدوري الارجنتيني", "الدوري الأرجنتيني", "Argentine Primera"),
        Triple("كوبا امريكا", "كوبا أمريكا", "Copa América"),
        Triple("كوبا ليبرتادوريس", "كوبا ليبرتادوريس", "Copa Libertadores"),
        Triple("كوبا سود اميريكانا", "كوبا سود أمريكانا", "Copa Sudamericana"),
        Triple("كاس العرب", "كأس العرب", "FIFA Arab Cup"),
        Triple("دوري ابطال العرب", "دوري أبطال العرب", "Arab Club Champions Cup")
    )

    private val COMPETITION_PREFIXES_SORTED: List<String> =
        COMPETITION_RAW_ENTRIES.map { it.first }.sortedByDescending { it.length }

    private val COMPETITION_BILINGUAL_MAP: List<Pair<String, Pair<String, String>>> =
        COMPETITION_RAW_ENTRIES
            .sortedByDescending { it.first.length }
            .map { (rawAr, displayAr, displayEn) -> normalizeArabicSimple(rawAr) to (displayAr to displayEn) }

    private val TEAM_PAIRS: List<Pair<String, String>> = listOf(
        "ارسنال" to "Arsenal",
        "ليفربول" to "Liverpool",
        "مانشستر سيتي" to "Manchester City",
        "مانشستر يونايتد" to "Manchester United",
        "تشيلسي" to "Chelsea",
        "توتنهام" to "Tottenham",
        "نيوكاسل" to "Newcastle",
        "استون فيلا" to "Aston Villa",
        "برايتون" to "Brighton",
        "وست هام" to "West Ham",
        "فولهام" to "Fulham",
        "كريستال بالاس" to "Crystal Palace",
        "برينتفورد" to "Brentford",
        "بورنموث" to "Bournemouth",
        "بورنموت" to "Bournemouth",
        "وولفرهامبتون" to "Wolves",
        "ايفرتون" to "Everton",
        "نوتينغهام فورست" to "Nottingham Forest",
        "ليستر سيتي" to "Leicester City",
        "ايبسويتش" to "Ipswich Town",
        "ساوثهامبتون" to "Southampton",
        "سندرلاند" to "Sunderland",
        "ليدز يونايتد" to "Leeds United",
        "ريال مدريد" to "Real Madrid",
        "برشلونة" to "Barcelona",
        "اتلتيكو مدريد" to "Atlético Madrid",
        "اشبيلية" to "Sevilla",
        "ريال سوسيداد" to "Real Sociedad",
        "ريال بيتيس" to "Real Betis",
        "فياريال" to "Villarreal",
        "اتلتيك بيلباو" to "Athletic Club",
        "فالنسيا" to "Valencia",
        "جيرونا" to "Girona",
        "انتر ميلان" to "Inter",
        "انتر" to "Inter",
        "ميلان" to "AC Milan",
        "يوفنتوس" to "Juventus",
        "نابولي" to "Napoli",
        "روما" to "Roma",
        "لاتسيو" to "Lazio",
        "اتالانتا" to "Atalanta",
        "فيورنتينا" to "Fiorentina",
        "بولونيا" to "Bologna",
        "بايرن ميونخ" to "Bayern Munich",
        "بايرن ميونيخ" to "Bayern Munich",
        "بوروسيا دورتموند" to "Borussia Dortmund",
        "باير ليفركوزن" to "Bayer Leverkusen",
        "لايبزيغ" to "RB Leipzig",
        "شتوتغارت" to "Stuttgart",
        "باريس سان جيرمان" to "PSG",
        "مارسيليا" to "Marseille",
        "موناكو" to "Monaco",
        "ليون" to "Lyon",
        "ليل" to "Lille",
        "بنفيكا" to "Benfica",
        "بورتو" to "Porto",
        "سبورتينغ لشبونة" to "Sporting CP",
        "اياكس" to "Ajax",
        "ايندهوفن" to "PSV",
        "فينورد" to "Feyenoord",
        "غلطة سراي" to "Galatasaray",
        "فنربخشة" to "Fenerbahce",
        "الهلال" to "Al-Hilal",
        "النصر" to "Al-Nassr",
        "الاتحاد" to "Al-Ittihad",
        "الاهلي" to "Al-Ahly",
        "الزمالك" to "Zamalek",
        "بيراميدز" to "Pyramids",
        "الرجاء" to "Raja CA",
        "الوداد" to "Wydad AC",
        "نهضة بركان" to "RS Berkane",
        "الترجي" to "Espérance",
        "النجم الساحلي" to "Étoile du Sahel",
        "الافريقي" to "Club Africain",
        "مولودية الجزائر" to "MC Alger",
        "اتحاد العاصمة" to "USM Alger",
        "شباب بلوزداد" to "CR Belouizdad",
        "شبيبة القبائل" to "JS Kabylie",
        "وفاق سطيف" to "ES Sétif",
        "صن داونز" to "Mamelodi Sundowns",
        "انتر ميامي" to "Inter Miami",
        "الجزائر" to "Algeria",
        "المغرب" to "Morocco",
        "مصر" to "Egypt",
        "تونس" to "Tunisia",
        "السعودية" to "Saudi Arabia",
        "قطر" to "Qatar",
        "الارجنتين" to "Argentina",
        "البرازيل" to "Brazil",
        "فرنسا" to "France",
        "اسبانيا" to "Spain",
        "انجلترا" to "England",
        "المانيا" to "Germany",
        "ايطاليا" to "Italy",
        "البرتغال" to "Portugal",
        "هولندا" to "Netherlands",
        "بلجيكا" to "Belgium",
        "كرواتيا" to "Croatia",
        "اوروغواي" to "Uruguay",
        "كولومبيا" to "Colombia",
        "السنغال" to "Senegal",
        "نيجيريا" to "Nigeria",
        "ساحل العاج" to "Ivory Coast",
        "الكاميرون" to "Cameroon",
        "اليابان" to "Japan",
        "كوريا الجنوبية" to "South Korea"
    )

    private val ARABIC_TEAM_TO_ENGLISH: Map<String, String> = buildMap {
        for ((ar, en) in TEAM_PAIRS) {
            put(normalizeArabicSimple(ar).replace(" ", ""), en)
        }
    }

    private val ENGLISH_TO_ARABIC_SEARCH: Map<String, String> = buildMap {
        for ((ar, en) in TEAM_PAIRS) {
            put(normalizedToken(en), ar)
        }
        put("manutd", "مانشستر يونايتد")
        put("mancity", "مانشستر سيتي")
        put("spurs", "توتنهام")
        put("barca", "برشلونة")
        put("real", "ريال مدريد")
        put("atletico", "اتلتيكو مدريد")
        put("juve", "يوفنتوس")
        put("bayern", "بايرن ميونخ")
        put("dortmund", "بوروسيا دورتموند")
        put("bvb", "بوروسيا دورتموند")
        put("psg", "باريس سان جيرمان")
        put("premierleague", "الدوري الانجليزي")
        put("epl", "الدوري الانجليزي")
        put("championsleague", "دوري ابطال اوروبا")
        put("ucl", "دوري ابطال اوروبا")
        put("laliga", "الدوري الاسباني")
        put("seriea", "الدوري الايطالي")
        put("bundesliga", "الدوري الالماني")
        put("ligue1", "الدوري الفرنسي")
        put("worldcup", "كاس العالم")
        put("euro", "كاس اوروبا")
        put("afcon", "كاس افريقيا")
        put("saudileague", "الدوري السعودي")
    }
}

/**
 * Strict static JSON5 parser for object/array literals (`{first: {"720": "https://..."}, ...}`).
 * Supports single/double-quoted strings, unquoted identifier keys, JS comments, and trailing commas.
 * Rejects any dynamic JS expression, function call (`foo()`), member lookup, or duplicate object key.
 */
internal class StaticJson5Parser private constructor(private val src: String) {
    private var pos = 0
    private val len = src.length

    companion object {
        fun parseOrNull(input: String): Any? = try {
            val parser = StaticJson5Parser(input)
            val result = parser.parseValue()
            parser.skipWhitespaceAndComments()
            if (parser.pos == parser.len) result else null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseValue(): Any? {
        skipWhitespaceAndComments()
        if (pos >= len) fail("Unexpected EOF")
        return when (src[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"', '\'' -> parseString()
            '-', '+', '.', in '0'..'9' -> parseNumber()
            else -> parseKeyword()
        }
    }

    private fun parseObject(): Map<String, Any?> {
        expect('{')
        val map = LinkedHashMap<String, Any?>()
        while (true) {
            skipWhitespaceAndComments()
            if (pos >= len) fail("Unterminated object")
            if (src[pos] == '}') {
                pos++
                return map
            }
            val key = when (src[pos]) {
                '"', '\'' -> parseString()
                else -> parseIdentifierKey()
            }
            if (map.containsKey(key)) fail("Duplicate key: $key")
            skipWhitespaceAndComments()
            expect(':')
            val value = parseValue()
            map[key] = value
            skipWhitespaceAndComments()
            if (pos < len && src[pos] == ',') {
                pos++
            } else if (pos < len && src[pos] == '}') {
                pos++
                return map
            } else {
                fail("Expected ',' or '}' in object")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        expect('[')
        val list = ArrayList<Any?>()
        while (true) {
            skipWhitespaceAndComments()
            if (pos >= len) fail("Unterminated array")
            if (src[pos] == ']') {
                pos++
                return list
            }
            list.add(parseValue())
            skipWhitespaceAndComments()
            if (pos < len && src[pos] == ',') {
                pos++
            } else if (pos < len && src[pos] == ']') {
                pos++
                return list
            } else {
                fail("Expected ',' or ']' in array")
            }
        }
    }

    private fun parseIdentifierKey(): String {
        val start = pos
        if (pos >= len || !isIdentifierStart(src[pos])) fail("Invalid object key")
        pos++
        while (pos < len && isIdentifierPart(src[pos])) pos++
        return src.substring(start, pos)
    }

    private fun parseKeyword(): Any? {
        val start = pos
        if (!isIdentifierStart(src[pos])) fail("Unexpected token '${src[pos]}'")
        pos++
        while (pos < len && isIdentifierPart(src[pos])) pos++
        return when (val word = src.substring(start, pos)) {
            "true" -> true
            "false" -> false
            "null" -> null
            "Infinity" -> Double.POSITIVE_INFINITY
            "NaN" -> Double.NaN
            else -> fail("Disallowed dynamic identifier '$word'")
        }
    }

    private fun parseNumber(): Number {
        val start = pos
        if (src[pos] == '+' || src[pos] == '-') pos++
        if (src.startsWith("Infinity", pos)) {
            val neg = src[start] == '-'
            pos += 8
            return if (neg) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        }
        if (src.startsWith("NaN", pos)) {
            pos += 3
            return Double.NaN
        }
        if (pos + 1 < len && src[pos] == '0' && (src[pos + 1] == 'x' || src[pos + 1] == 'X')) {
            pos += 2
            val hexStart = pos
            while (pos < len && src[pos].isHexDigit()) pos++
            if (pos == hexStart) fail("Invalid hex literal")
            val sign = if (src[start] == '-') -1L else 1L
            return sign * src.substring(hexStart, pos).toLong(16)
        }
        while (pos < len && src[pos].isDigit()) pos++
        if (pos < len && src[pos] == '.') {
            pos++
            while (pos < len && src[pos].isDigit()) pos++
        }
        if (pos < len && (src[pos] == 'e' || src[pos] == 'E')) {
            pos++
            if (pos < len && (src[pos] == '+' || src[pos] == '-')) pos++
            val expStart = pos
            while (pos < len && src[pos].isDigit()) pos++
            if (pos == expStart) fail("Invalid exponent")
        }
        val token = src.substring(start, pos).removePrefix("+")
        return token.toLongOrNull() ?: token.toDoubleOrNull() ?: fail("Invalid number '$token'")
    }

    private fun parseString(): String {
        val quote = src[pos++]
        val sb = StringBuilder()
        while (pos < len) {
            val c = src[pos++]
            when {
                c == quote -> return sb.toString()
                c == '\n' || c == '\r' -> fail("Unescaped newline in string")
                c == '\\' -> {
                    if (pos >= len) fail("Invalid escape at EOF")
                    when (val esc = src[pos++]) {
                        '"', '\'', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'v' -> sb.append('\u000B')
                        '0' -> sb.append('\u0000')
                        '\n' -> Unit
                        '\r' -> if (pos < len && src[pos] == '\n') pos++
                        'x' -> {
                            if (pos + 2 > len) fail("Invalid \\x escape")
                            val code = src.substring(pos, pos + 2).toIntOrNull(16) ?: fail("Invalid \\x hex")
                            pos += 2
                            sb.append(code.toChar())
                        }
                        'u' -> {
                            if (pos + 4 > len) fail("Invalid \\u escape")
                            val code = src.substring(pos, pos + 4).toIntOrNull(16) ?: fail("Invalid \\u hex")
                            pos += 4
                            sb.append(code.toChar())
                        }
                        else -> sb.append(esc)
                    }
                }
                else -> sb.append(c)
            }
        }
        fail("Unterminated string")
    }

    private fun skipWhitespaceAndComments() {
        while (pos < len) {
            val c = src[pos]
            if (c.isWhitespace() || c == '\uFEFF') {
                pos++
            } else if (c == '/' && pos + 1 < len && src[pos + 1] == '/') {
                pos += 2
                while (pos < len && src[pos] != '\n' && src[pos] != '\r') pos++
            } else if (c == '/' && pos + 1 < len && src[pos + 1] == '*') {
                val end = src.indexOf("*/", pos + 2)
                if (end < 0) fail("Unterminated comment")
                pos = end + 2
            } else {
                break
            }
        }
    }

    private fun expect(expected: Char) {
        if (pos >= len || src[pos] != expected) fail("Expected '$expected'")
        pos++
    }

    private fun isIdentifierStart(c: Char): Boolean =
        c == '$' || c == '_' || c.isLetter()

    private fun isIdentifierPart(c: Char): Boolean =
        c == '$' || c == '_' || c.isLetterOrDigit()

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private fun fail(msg: String): Nothing = throw IllegalArgumentException(msg)
}
