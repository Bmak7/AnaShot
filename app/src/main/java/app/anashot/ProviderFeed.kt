package app.anashot

import app.anashot.api.*
import java.text.Normalizer
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal data class Broadcast(val source: Installed, val ref: String)
internal data class Listing(val source: Installed, val matches: List<Match>?)
internal data class ScheduleState(
    val fixtures: List<Fixture> = emptyList(),
    val failures: List<String> = emptyList(),
    val waiting: Boolean = true,
    val complete: Boolean = false
)

private val workers = Executors.newFixedThreadPool(6) { runnable ->
    Thread(runnable, "provider-call").apply { isDaemon = true }
}

// Stop waiting even when a blocking plug-in ignores interruption. Never run it on the UI thread.
internal suspend fun <T> providerCall(timeout: Long = 8_000, block: () -> T): T? =
    withTimeoutOrNull(timeout) {
        suspendCancellableCoroutine { continuation ->
            val task = workers.submit {
                val result = try { block() } catch (_: Exception) { null } catch (_: LinkageError) { null }
                continuation.resume(result)
            }
            continuation.invokeOnCancellation { task.cancel(true) }
        }
    }

internal fun dayWindow(now: Long): WindowUtc {
    val day = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val start = day.timeInMillis
    day.add(Calendar.DAY_OF_MONTH, 1)
    return WindowUtc(start, day.timeInMillis)
}

internal suspend fun refreshMatches(
    sources: List<Installed>, timeout: Long = 8_000, publish: (ScheduleState) -> Unit
) = coroutineScope {
    val now = System.currentTimeMillis()
    val window = dayWindow(now)
    val ready = Channel<Pair<Int, Listing>>(sources.size)
    sources.forEachIndexed { index, source ->
        launch {
            val matches = providerCall(timeout) { source.provider.listMatches(window).take(500) }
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

private fun normalized(text: String?) =
    Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFKC).lowercase().filter { it.isLetterOrDigit() }

private data class Event(val source: Installed, val match: Match) {
    val home = normalized(match.home.name)
    val away = normalized(match.away.name)
    val competition = normalized(match.competition)
    val shared = match.fixtureId?.takeIf { it.isNotBlank() }
    fun compatible(other: Event, window: WindowUtc): Boolean {
        if (source.entry.id == other.source.entry.id) return false
        if (shared != null && other.shared != null) return shared == other.shared
        val a = match.kickoffUtc ?: return false
        val b = other.match.kickoffUtc ?: return false
        return home.isNotEmpty() && away.isNotEmpty() && home == other.home && away == other.away &&
            competition.isNotEmpty() && competition == other.competition &&
            (a < window.start) == (b < window.start) && abs(a - b) <= 10 * 60_000
    }
}

internal fun aggregate(results: List<Listing>, window: WindowUtc, now: Long): List<Fixture> {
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
        val candidates = events.map { event -> groups.singleOrNull { group ->
            group.all { it.compatible(event, window) }
        } }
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
            (if (m.home.goals != null && m.away.goals != null) 2 else 0) + (if (m.minute != null) 1 else 0)
        }.match
        val m = best.copy(eventRef = key, kickoffUtc = best.kickoffUtc ?: group.firstNotNullOfOrNull { it.match.kickoffUtc },
            competition = best.competition ?: group.firstNotNullOfOrNull { it.match.competition })
        fun mark(team: Team) = 2 + (normalized(team.name).hashCode() and 0xffff) % 30
        Fixture(m, mark(m.home), mark(m.away), m.home.name, m.away.name, m.competition.orEmpty(),
            options.filterNot { it.source.provider is ScoresOnly }.map { Broadcast(it.source, it.match.eventRef) })
    }
}
