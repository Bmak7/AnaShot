package app.anashot

import app.anashot.api.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProviderFeedTest {
    private val window = WindowUtc(0, 86_400_000)
    private val game = Match("x", Team("City F.C."), Team("United"), "Cup", 1_200_000, status = Status.LIVE)
    private fun provider(name: String, list: () -> List<Match> = { emptyList() }) =
        Installed(Entry(name, name, 1, PROVIDER_API, 24, "", "", "", false), object : MatchProvider {
            override val id = name
            override val version = 1
            override fun selfTest() {}
            override fun listMatches(windowUtc: WindowUtc) = list()
            override fun resolve(eventRef: String) = emptyList<Stream>()
        })

    private fun merge(a: Match, vararg others: Match) = aggregate(listOf(
        Listing(provider("a"), listOf(a)), Listing(provider("b"), others.toList())
    ), window, 2_000_000)

    @Test fun webBroadcastsRequireLiveOptInAndStayOutOfNativePlayback() {
        val base = provider("koraplus")
        val web = base.copy(provider = object : ScoresOnly, MatchProvider by base.provider {})
        val url = "https://www.kora.plus/tv/watch/42"
        val match = game.copy(eventRef = "web:$url")
        fun fixture(m: Match) = aggregate(listOf(
            Listing(web, listOf(m)), Listing(provider("native"), listOf(game))
        ), window, 2_000_000).single()
        val f = fixture(match)
        assertEquals(listOf(WebBroadcast("koraplus", url)), f.webBroadcasts)
        assertEquals(listOf("native"), f.broadcasts.map { it.source.entry.id })
        assertEquals(f.key, fixture(match.copy(hasStream = false)).key)
        assertTrue(fixture(match.copy(hasStream = false)).webBroadcasts.isEmpty())
        assertTrue(fixture(match.copy(status = Status.SCHEDULED)).webBroadcasts.isEmpty())
        for (bad in listOf("http://example.org", "https://user@example.org", "https://example.org/?token=a", "file:///foo")) {
            assertTrue(fixture(match.copy(eventRef = "web:$bad")).webBroadcasts.isEmpty())
        }
    }

    @Test fun scoreIsMutableAndRefsSurvive() {
        val other = game.copy(eventRef = "y", home = Team("City FC", goals = 0), away = Team("United", goals = 0),
            kickoffUtc = 1_300_000)
        val before = merge(game, other).single()
        val after = merge(game, other.copy(home = Team("City FC", goals = 1))).single()
        assertEquals(before.key, after.key)
        assertEquals(listOf("x", "y"), after.broadcasts.map { it.ref })
        assertEquals(1, after.match.home.goals)
    }

    @Test fun mergesArabicHamzaAndCompetitionVariantsAcrossYacineAndOscar() {
        val yacineMatch = Match(
            eventRef = "event:1",
            home = Team("تشيلسي"),
            away = Team("استون فيلا"),
            competition = "الدوري الإنجليزي الممتاز",
            kickoffUtc = 1_200_000,
            status = Status.LIVE,
            channel = "beIN SPORTS 1",
            commentary = "حفيظ دراجي"
        )
        val oscarMatch = Match(
            eventRef = "match:2:63",
            home = Team("تشيلسي", badgeUrl = "https://img.example/che.png"),
            away = Team("أستون فيلا", badgeUrl = "https://img.example/avl.png"),
            competition = "الدوري الانجليزي",
            kickoffUtc = 1_200_000,
            status = Status.LIVE
        )
        val merged = aggregate(
            listOf(Listing(provider("yacine"), listOf(yacineMatch)), Listing(provider("oscar"), listOf(oscarMatch))),
            window,
            1_300_000
        ).single()
        assertEquals(2, merged.broadcasts.size)
        assertEquals(setOf("yacine", "oscar"), merged.providerIds)
        assertEquals("https://img.example/che.png", merged.homeLogo)
        assertEquals("beIN SPORTS 1", merged.broadcastChannel)
        assertEquals("حفيظ دراجي", merged.commentary)
    }

    @Test fun missingTimeRequiresSharedId() {
        val unknown = game.copy(kickoffUtc = null)
        assertEquals(2, merge(game, unknown).size)
        val known = merge(game.copy(fixtureId = "cup-1"), unknown.copy(fixtureId = "cup-1"))
        assertEquals(2, known.single().broadcasts.size)
        assertEquals(2, merge(game.copy(fixtureId = "1"), game.copy(fixtureId = "2")).size)
    }

    @Test fun keepRematchesAndAmbiguousCandidatesSeparate() {
        assertEquals(2, merge(game, game.copy(kickoffUtc = 5_400_000)).size)
        assertEquals(3, merge(game, game.copy(eventRef = "y"), game.copy(eventRef = "z", kickoffUtc = 1_300_000)).size)
        assertEquals(2, merge(game, game.copy(home = game.away, away = game.home)).size)
        assertEquals(2, merge(game, game.copy(competition = "Other")).size)
    }

    @Test fun hideExpiredAndFinishedMatches() {
        assertTrue(merge(game.copy(endUtc = 2_000_000), game.copy(status = Status.FINISHED)).isEmpty())
        assertTrue(merge(game.copy(status = Status.POSTPONED), game.copy(status = Status.SCHEDULED,
            kickoffUtc = window.end)).isEmpty())
    }

    @Test fun timeoutDoesNotDelayFirstResultOrCountEmptyAsFailure() = runBlocking {
        val updates = mutableListOf<ScheduleState>()
        refreshMatches(listOf(
            provider("slow") { Thread.sleep(5_000); emptyList() },
            provider("empty"),
            provider("fast") { listOf(game.copy(kickoffUtc = null)) }
        ), timeout = 500) { updates.add(it) }
        assertTrue(updates.any { it.fixtures.size == 1 && !it.complete })
        assertEquals(listOf("slow"), updates.last().failures)
        assertTrue(updates.last().complete)
        assertEquals(1, updates.last().fixtures.size)
    }
}
