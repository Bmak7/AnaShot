package app.anashot

import app.anashot.api.Match
import app.anashot.api.Status
import java.util.Locale

enum class FeedFilter { ALL, LIVE, UPCOMING, FINISHED, CHANNELS, EXPLORE, REPLAYS }

data class WebBroadcast(val providerName: String, val url: String)

data class Fixture(
    val match: Match,
    val homeMark: Int,
    val awayMark: Int,
    val homeArabic: String,
    val awayArabic: String,
    val leagueArabic: String,
    val broadcasts: List<Broadcast> = emptyList(),
    val channel: String? = null,
    val group: String? = null,
    val logoUrl: String? = null,
    val providerIds: Set<String> = broadcasts.map { it.source.entry.id }.toSet(),
    val webBroadcasts: List<WebBroadcast> = emptyList()
) {
    val live get() = match.status == Status.LIVE || match.status == Status.BREAK
    val key get() = match.eventRef
    val homeLogo get() = match.home.badgeUrl?.takeIf { it.isNotBlank() }
    val awayLogo get() = match.away.badgeUrl?.takeIf { it.isNotBlank() }
    val leagueLogo get() = match.leagueLogoUrl?.takeIf { it.isNotBlank() }
    val broadcastChannel get() = channel ?: match.channel?.takeIf { it.isNotBlank() }
    val commentary get() = match.commentary?.takeIf { it.isNotBlank() }
    val isChannel get() = channel != null

    fun league(ar: Boolean) = if (ar) leagueArabic else match.competition.orEmpty()

    // Explicit left-to-right boundaries keep Arabic numerals aligned with the crests.
    fun score(ar: Boolean): String {
        if (match.home.goals == null || match.away.goals == null) return if (ar) "ضد" else "VS"
        return String.format(
            if (ar) Locale("ar") else Locale.US,
            "\u200E%d\u200E – \u200E%d\u200E",
            match.home.goals,
            match.away.goals
        )
    }

    fun home(ar: Boolean) = if (ar) homeArabic else match.home.name
    fun away(ar: Boolean) = if (ar) awayArabic else match.away.name
}

fun List<Fixture>.visible(filter: FeedFilter) = filter {
    when (filter) {
        FeedFilter.CHANNELS, FeedFilter.EXPLORE, FeedFilter.REPLAYS -> false
        FeedFilter.ALL -> it.live || it.match.status == Status.SCHEDULED
        FeedFilter.LIVE -> it.live
        FeedFilter.UPCOMING -> it.match.status == Status.SCHEDULED
        FeedFilter.FINISHED -> it.match.status == Status.FINISHED
    }
}.sortedWith(
    compareByDescending<Fixture> { it.live }
        .thenByDescending { it.broadcasts.isNotEmpty() }
        .thenBy {
            if (filter == FeedFilter.FINISHED) -(it.match.kickoffUtc ?: 0L)
            else it.match.kickoffUtc ?: Long.MAX_VALUE
        }
)
