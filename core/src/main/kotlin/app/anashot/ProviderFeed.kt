package app.anashot

import app.anashot.api.*
import java.text.Normalizer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

data class Broadcast(
    val source: Installed,
    val ref: String,
    val label: String? = null,
    val qualityLabel: String? = null,
    val qualityRank: Int = 0
)
data class Listing(val source: Installed, val matches: List<Match>?)
data class ScheduleState(
    val fixtures: List<Fixture> = emptyList(),
    val failures: List<String> = emptyList(),
    val waiting: Boolean = true,
    val complete: Boolean = false
)

private val workers = Executors.newFixedThreadPool(6) { runnable ->
    Thread(runnable, "provider-call").apply { isDaemon = true }
}

// Stop waiting even when a blocking plug-in ignores interruption. Never run it on the UI thread.
suspend fun <T> providerCall(timeout: Long = 20_000, block: () -> T): T? =
    withTimeoutOrNull(timeout) {
        suspendCancellableCoroutine { continuation ->
            val task = workers.submit {
                val result = try { block() } catch (_: Exception) { null } catch (_: LinkageError) { null }
                if (continuation.isActive) continuation.resume(result)
            }
            continuation.invokeOnCancellation { task.cancel(true) }
        }
    }

fun dayWindow(now: Long): WindowUtc = dayWindowOffset(now, 0)

fun dayWindowOffset(now: Long, dayOffset: Int): WindowUtc {
    val day = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        if (dayOffset != 0) add(Calendar.DAY_OF_MONTH, dayOffset)
    }
    val start = day.timeInMillis
    day.add(Calendar.DAY_OF_MONTH, 1)
    return WindowUtc(start, day.timeInMillis)
}

suspend fun refreshMatches(
    sources: List<Installed>,
    timeout: Long = 20_000,
    cache: LocalFeedCache? = null,
    publish: (ScheduleState) -> Unit
) = coroutineScope {
    val now = System.currentTimeMillis()
    val window = dayWindow(now)
    if (cache != null) {
        val cachedListings = withContext(Dispatchers.IO) {
            sources.mapNotNull { source ->
                cache.loadMatches(source.entry.id, source.entry.version, now)
                    ?.let { Listing(source, it) }
            }
        }
        if (cachedListings.isNotEmpty()) {
            val cachedMerged = withContext(Dispatchers.Default) { aggregate(cachedListings, window, now) }
            if (cachedMerged.isNotEmpty()) {
                publish(ScheduleState(cachedMerged, emptyList(), waiting = false, complete = false))
            }
        }
    }
    val ready = Channel<Pair<Int, Listing>>(sources.size)
    sources.forEachIndexed { index, source ->
        launch {
            val matches = providerCall(timeout) { source.provider.listMatches(window).take(500) }
            if (matches != null && cache != null) {
                withContext(Dispatchers.IO) {
                    cache.saveMatches(source.entry.id, source.entry.version, matches)
                }
            }
            ready.send(index to Listing(source, matches))
        }
    }
    val completed = arrayOfNulls<Listing>(sources.size)
    repeat(sources.size) { count ->
        val (index, listing) = ready.receive()
        completed[index] = listing
        val results = completed.filterNotNull()
        val merged = withContext(Dispatchers.Default) { aggregate(results, window, now) }
        val failures = results.filter { it.matches == null }.map { it.source.entry.name }
        val complete = count + 1 == sources.size
        publish(ScheduleState(merged, failures, merged.isEmpty() && !complete, complete))
    }
}

private val DIACRITICS_REGEX = Regex("[\\p{M}ـ]")
private val CLUB_PREFIX_REGEX = Regex("\\b(fc|cf|sc|ac|afc|club)\\b")

fun normalizedToken(text: String?): String {
    val base = Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFKC)
        .replace(DIACRITICS_REGEX, "")
        .replace(".", "")
        .lowercase()
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ى', 'ي')
        .replace('ة', 'ه')
        .replace(CLUB_PREFIX_REGEX, " ")
    return base.filter { it.isLetterOrDigit() }
}

private fun competitionCompatible(a: String, b: String): Boolean {
    if (a.isEmpty() || b.isEmpty()) return false
    return a == b || a.contains(b) || b.contains(a)
}

private data class Event(val source: Installed, val match: Match) {
    val home = normalizedToken(match.home.name)
    val away = normalizedToken(match.away.name)
    val competition = normalizedToken(match.competition)
    val shared = match.fixtureId?.takeIf { it.isNotBlank() }

    fun compatible(other: Event, window: WindowUtc): Boolean {
        if (source.entry.id == other.source.entry.id) return false
        if (shared != null && other.shared != null) return shared == other.shared
        val a = match.kickoffUtc ?: return false
        val b = other.match.kickoffUtc ?: return false
        return home.isNotEmpty() && away.isNotEmpty() && home == other.home && away == other.away &&
            competitionCompatible(competition, other.competition) &&
            (a < window.start) == (b < window.start) && abs(a - b) <= 15 * 60_000
    }
}

fun aggregate(results: List<Listing>, window: WindowUtc, now: Long): List<Fixture> {
    val groups = mutableListOf<MutableList<Event>>()
    for ((source, matches) in results) {
        val events = matches.orEmpty().distinctBy { it.eventRef }.filter { match ->
            match.eventRef.isNotBlank() && match.home.name.isNotBlank() && match.away.name.isNotBlank() &&
                ((match.endUtc ?: Long.MAX_VALUE) > now) && when (match.status) {
                    Status.LIVE, Status.BREAK -> match.kickoffUtc?.let { it in (window.start - 86_400_000) until window.end } ?: true
                    Status.SCHEDULED -> match.kickoffUtc?.let { it in window.start until window.end } ?: true
                    else -> false
                }
        }.map { Event(source, it) }
        // Require a unique mapping in both directions, including doubleheaders.
        val candidates = events.map { event ->
            groups.singleOrNull { group -> group.all { it.compatible(event, window) } }
        }
        events.forEachIndexed { index, event ->
            val target = candidates[index]
            if (target != null && candidates.count { it === target } == 1) target.add(event)
            else groups.add(mutableListOf(event))
        }
    }
    return groups.map { group ->
        val first = group.first()
        val key = first.source.entry.id + ":" + first.match.eventRef
        val options = group.filter { it.match.status != Status.SCHEDULED }.ifEmpty { group }
        val best = options.maxBy { event ->
            val m = event.match
            (if (m.hasStream) 4 else 0) +
                (if (m.home.goals != null && m.away.goals != null) 2 else 0) +
                (if (m.minute != null) 1 else 0) +
                (if (!m.home.badgeUrl.isNullOrBlank() && !m.away.badgeUrl.isNullOrBlank()) 1 else 0)
        }.match
        val homeBadge = best.home.badgeUrl?.takeIf { it.isNotBlank() }
            ?: group.firstNotNullOfOrNull { it.match.home.badgeUrl?.takeIf(String::isNotBlank) }
        val awayBadge = best.away.badgeUrl?.takeIf { it.isNotBlank() }
            ?: group.firstNotNullOfOrNull { it.match.away.badgeUrl?.takeIf(String::isNotBlank) }
        val m = best.copy(
            eventRef = key,
            home = best.home.copy(badgeUrl = homeBadge),
            away = best.away.copy(badgeUrl = awayBadge),
            kickoffUtc = best.kickoffUtc ?: group.firstNotNullOfOrNull { it.match.kickoffUtc },
            endUtc = best.endUtc ?: group.firstNotNullOfOrNull { it.match.endUtc },
            competition = best.competition ?: group.firstNotNullOfOrNull { it.match.competition },
            channel = best.channel ?: group.firstNotNullOfOrNull { it.match.channel },
            commentary = best.commentary ?: group.firstNotNullOfOrNull { it.match.commentary },
            leagueLogoUrl = best.leagueLogoUrl ?: group.firstNotNullOfOrNull { it.match.leagueLogoUrl }
        )
        fun mark(team: Team) = 2 + (normalizedToken(team.name).hashCode() and 0xffff) % 30
        val broadcasts = options
            .filter { it.match.hasStream && it.source.provider !is ScoresOnly }
            .map { Broadcast(it.source, it.match.eventRef) }
        // v2 score feeds may advertise a public watch page. Never queue HTML for native playback.
        val webBroadcasts = options.mapNotNull { event ->
            val match = event.match
            if (event.source.provider !is ScoresOnly || !match.hasStream ||
                match.status !in listOf(Status.LIVE, Status.BREAK) ||
                !match.eventRef.startsWith("web:https://")) return@mapNotNull null
            val url = match.eventRef.removePrefix("web:").toHttpUrlOrNull() ?: return@mapNotNull null
            if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.port != 443 || url.query != null || url.fragment != null) return@mapNotNull null
            WebBroadcast(event.source.entry.name, url.toString())
        }
        val providers = group.map { it.source.entry.id }.toSet()
        Fixture(
            match = m,
            homeMark = mark(m.home),
            awayMark = mark(m.away),
            homeArabic = m.home.name,
            awayArabic = m.away.name,
            leagueArabic = m.competition.orEmpty(),
            broadcasts = broadcasts,
            providerIds = providers,
            webBroadcasts = webBroadcasts
        )
    }
}

data class ScheduleSelection(
    val fixtures: List<Fixture>,
    val activeProviderId: String?,
    val fellBack: Boolean
)

/**
 * Selects a single primary schedule source to prevent duplicate match cards across providers.
 * Falls back automatically when the preferred source has no visible fixtures (or is disabled).
 */
fun selectScheduleFixtures(
    fixtures: List<Fixture>,
    preferredProviderId: String,
    fallbackOrder: List<String> = listOf("yacine", "oscar", "genraltv")
): ScheduleSelection {
    if (preferredProviderId == "all" || fixtures.isEmpty()) {
        return ScheduleSelection(fixtures, activeProviderId = if (preferredProviderId == "all") "all" else null, fellBack = false)
    }
    val preferred = fixtures.filter { preferredProviderId in it.providerIds }
    if (preferred.isNotEmpty()) {
        return ScheduleSelection(preferred, activeProviderId = preferredProviderId, fellBack = false)
    }
    val candidates = (fallbackOrder + fixtures.flatMap { it.providerIds }).distinct()
        .filter { it != preferredProviderId }
    for (id in candidates) {
        val subset = fixtures.filter { id in it.providerIds }
        if (subset.isNotEmpty()) {
            return ScheduleSelection(subset, activeProviderId = id, fellBack = true)
        }
    }
    return ScheduleSelection(fixtures, activeProviderId = null, fellBack = false)
}
