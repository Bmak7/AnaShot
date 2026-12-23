package app.anashot

import app.anashot.api.Stream

internal enum class Failure { EXPIRED, TEMPORARY, BEHIND_LIVE, UNPLAYABLE }

internal fun classifyFailure(code: Int?, behindLive: Boolean, io: Boolean): Failure = when {
    behindLive -> Failure.BEHIND_LIVE
    code == 401 || code == 403 || code == 410 -> Failure.EXPIRED
    code == 408 || code == 429 || code in 500..599 || (code == null && io) -> Failure.TEMPORARY
    else -> Failure.UNPLAYABLE
}

internal data class Variant(val quality: String?, val commentary: String?)
internal val Stream.variant get() = Variant(quality, commentary)
internal data class Selection(val broadcast: Broadcast, val stream: Stream, val variants: List<Variant>)

/**
 * Orders broadcasts for automatic failover with provider diversity first:
 * 1) Preferred broadcast
 * 2) Highest-quality broadcast from each OTHER provider
 * 3) Remaining lower-quality mirrors as final fallback
 */
internal fun orderFailoverBroadcasts(sources: List<Broadcast>, preferred: Broadcast): List<Broadcast> {
    val deduped = (listOf(preferred) + sources).distinctBy { it.source.entry.id to it.ref }
    val preferredId = preferred.source.entry.id
    val othersPrimary = deduped
        .filter { it.source.entry.id != preferredId }
        .groupBy { it.source.entry.id }
        .values
        .map { group -> group.maxBy { it.qualityRank } }
    val placed = (listOf(preferred) + othersPrimary).map { it.source.entry.id to it.ref }.toSet()
    val remaining = deduped
        .filterNot { (it.source.entry.id to it.ref) in placed }
        .sortedByDescending { it.qualityRank }
    return listOf(preferred) + othersPrimary + remaining
}

/**
 * Owned by one explicit play request. Only handles from that match can be used.
 * Never reset the budget just because a manifest loaded or a frame rendered.
 */
internal class PlaybackQueue(
    sources: List<Broadcast>,
    preferred: Broadcast,
    private val preference: Variant,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val allRemaining = orderFailoverBroadcasts(sources, preferred).toMutableList()
    private val tried = mutableSetOf<Pair<String, Map<String, String>>>()
    private var current: Selection? = null
    private var options = emptyList<Stream>()
    private var renewed = false
    private var reconnected = false
    private var jumped = false
    private var attempts = 0
    private var sourceAttempts = 0

    fun stablePlayback() {
        tried.clear()
        renewed = false
        reconnected = false
        jumped = false
        attempts = 0
        sourceAttempts = 0
    }

    private fun Stream.expired() = (expiresUtc ?: Long.MAX_VALUE) <= now()

    suspend fun next(failure: Failure?, resolve: suspend (Broadcast) -> List<Stream>): Selection? {
        if (attempts >= 6) return null
        val previous = current
        val hasBackup = allRemaining.isNotEmpty()
        val rotateNow = previous != null && hasBackup && sourceAttempts >= MAX_ATTEMPTS_PER_SOURCE
        if (previous != null && !rotateNow) {
            if (failure == Failure.EXPIRED || previous.stream.expired()) {
                if (!renewed) {
                    renewed = true
                    options = resolve(previous.broadcast) + options
                }
            } else if (failure == Failure.TEMPORARY && !reconnected) {
                reconnected = true
                attempts++
                sourceAttempts++
                return previous
            } else if (failure == Failure.BEHIND_LIVE && !jumped) {
                jumped = true
                attempts++
                sourceAttempts++
                return previous
            }
        }
        var source = if (rotateNow) null else previous?.broadcast
        if (rotateNow) options = emptyList()
        while (true) {
            val usable = options.filterNot { it.expired() }.distinctBy { it.url to it.headers }
                .sortedWith(
                    compareByDescending<Stream> { preference.commentary != null && it.commentary == preference.commentary }
                        .thenByDescending { preference.quality != null && it.quality == preference.quality }
                        .thenByDescending { streamQualityRank(it.quality) }
                )
            val fresh = usable.filterNot { (it.url to it.headers) in tried }
            if (fresh.isNotEmpty()) {
                val chosen = fresh.first()
                tried += chosen.url to chosen.headers
                val variants = (usable.map { it.variant } +
                    previous?.takeIf { it.broadcast == source }?.variants.orEmpty()).distinct()
                options = fresh.drop(1)
                attempts++
                sourceAttempts++
                return Selection(checkNotNull(source), chosen, variants).also { current = it }
            }
            if (source != null && options.isNotEmpty() && !renewed) {
                renewed = true
            } else {
                if (allRemaining.isEmpty()) return null
                source = allRemaining.removeAt(0)
                tried.clear()
                renewed = false
                reconnected = false
                jumped = false
                sourceAttempts = 0
            }
            options = resolve(source)
        }
    }

    companion object {
        private const val MAX_ATTEMPTS_PER_SOURCE = 3
    }
}
