package app.anashot

import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import java.util.Calendar
import java.util.Locale

internal enum class FeedFilter { ALL, LIVE, UPCOMING }
internal enum class Preview { MATCHES, EMPTY, OFFLINE }
internal enum class Camera(val asset: String, val quality: String) {
    WIDE("wide", "720p"), CLOSE("close", "540p")
}

internal data class Fixture(
    val match: Match, val homeMark: Int, val awayMark: Int,
    val homeArabic: String, val awayArabic: String, val leagueArabic: String,
    val broadcasts: List<Broadcast> = emptyList()
) {
    val live get() = match.status == Status.LIVE || match.status == Status.BREAK
    val key get() = match.eventRef
    fun league(ar: Boolean) = if (ar) leagueArabic else match.competition.orEmpty()
    // Explicit left-to-right boundaries keep Arabic numerals aligned with the crests.
    fun score(ar: Boolean): String {
        if (match.home.goals == null || match.away.goals == null) return if (ar) "ضد" else "VS"
        return String.format(if (ar) Locale("ar") else Locale.US, "\u200E%d\u200E – \u200E%d\u200E",
            match.home.goals, match.away.goals)
    }
    fun home(ar: Boolean) = if (ar) homeArabic else match.home.name
    fun away(ar: Boolean) = if (ar) awayArabic else match.away.name
}

internal fun List<Fixture>.visible(filter: FeedFilter) = filter {
    when (filter) {
        FeedFilter.ALL -> it.live || it.match.status == Status.SCHEDULED
        FeedFilter.LIVE -> it.live
        FeedFilter.UPCOMING -> it.match.status == Status.SCHEDULED
    }
}.sortedWith(compareByDescending<Fixture> { it.live }.thenBy { it.match.kickoffUtc ?: Long.MAX_VALUE })

/** Synthetic fixtures share a single timeline for the two local broadcast angles. */
internal fun demoFixtures(now: Long): List<Fixture> {
    val next = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.MINUTE, 30 - get(Calendar.MINUTE) % 30)
    }.timeInMillis
    fun fixture(id: Int, home: String, away: String, homeAr: String, awayAr: String,
                league: String, leagueAr: String, minute: Int? = null, a: Int? = null, b: Int? = null) =
        Fixture(
            Match("sample-$id", Team(home, goals = a), Team(away, goals = b), league,
                kickoffUtc = minute?.let { now - it * 60_000L } ?: (next + (id - 3) * 45 * 60_000L),
                status = if (minute == null) Status.SCHEDULED else Status.LIVE, minute = minute),
            id * 2, id * 2 + 1, homeAr, awayAr, leagueAr
        )
    return listOf(
        fixture(0, "Northbridge", "Eastport", "نورث بريدج", "إيست بورت", "Premier League", "الدوري الممتاز", 67, 2, 1),
        fixture(1, "Kingsford", "Westhaven", "كينغزفورد", "ويست هافن", "Premier League", "الدوري الممتاز", 54, 0, 0),
        fixture(2, "Riverside", "Athletic FC", "ريفرسايد", "أتلتيك", "National Cup", "الكأس الوطنية", 32, 1, 1),
        fixture(3, "Seaside FC", "Olympia", "سي سايد", "أولمبيا", "Super League", "دوري السوبر"),
        fixture(4, "Union City", "Redwood", "يونيون سيتي", "ريد وود", "National Cup", "الكأس الوطنية"),
        fixture(5, "Albion", "Central", "ألبيون", "سنترال", "Premier League", "الدوري الممتاز")
    )
}
