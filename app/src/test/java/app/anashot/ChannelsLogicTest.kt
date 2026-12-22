package app.anashot

import app.anashot.api.*
import org.junit.Assert.*
import org.junit.Test

class ChannelsLogicTest {
    private fun installed(id: String, name: String = id) = Installed(
        Entry(id, name, 1, PROVIDER_API, 24, "", "", "", false),
        object : ChannelProvider {
            override val id = id
            override val version = 1
            override fun selfTest() = Unit
            override fun listMatches(windowUtc: WindowUtc) = emptyList<Match>()
            override fun listChannels() = emptyList<Channel>()
            override fun resolve(eventRef: String) = emptyList<Stream>()
        }
    )

    @Test fun filtersSportsAndExcludesGeneralTv() {
        assertTrue(isSportsChannel("beIN SPORTS (1080P)", "beIN SPORTS 1"))
        assertTrue(isSportsChannel("قنوات رياضية", "أون سبورت 1"))
        assertTrue(isSportsChannel("Egypt", "ON Sport Plus"))
        assertTrue(isSportsChannel("General", "SSC 1 HD"))
        assertFalse(isSportsChannel("beIN", "Baraem"))
        assertFalse(isSportsChannel("beIN Kids", "Boomerang"))
        assertFalse(isSportsChannel("beIN Entertainment", "beIN Movies 1"))
        assertFalse(isSportsChannel("beIN", "Jeem TV"))
        assertFalse(isSportsChannel("Movies", "MBC 2"))
        assertFalse(isSportsChannel("أفلام", "روتانا سينما"))
        assertFalse(isSportsChannel("Kids", "Spacetoon"))
        assertFalse(isSportsChannel("News", "Al Jazeera"))
        assertFalse(isSportsChannel("Islamic", "Quran TV"))
    }

    @Test fun normalizesGroupsAndOrdersBeinQualityTiersFirst() {
        assertEquals("beIN SPORTS (1080P)", normalizeChannelGroup("beIN SPORTS (1080P)", "beIN SPORTS 1"))
        assertEquals("beIN SPORTS (720P)", normalizeChannelGroup("beIN SPORTS (720P)", "beIN SPORTS 2"))
        assertEquals("beIN SPORTS (360P)", normalizeChannelGroup("beIN SPORTS (360P)", "beIN SPORTS 1"))
        assertEquals("beIN SPORTS (244P)", normalizeChannelGroup("beIN SPORTS (244P)", "beIN SPORTS 1"))
        assertEquals("beIN SPORTS", normalizeChannelGroup("BEIN SPORTS", "beIN SPORTS 1"))
        assertEquals("beIN SPORTS MAX", normalizeChannelGroup("beIN MAX HD", "beIN MAX 1"))
        assertEquals("ON Sport", normalizeChannelGroup("Egypt HD", "ON Time Sports 1"))
        assertEquals("SSC Sports", normalizeChannelGroup("Saudi", "SSC 1 HD"))
        assertEquals("Alkass Sports", normalizeChannelGroup("Qatar", "الكأس 1"))

        val ordered = listOf(
            "Sports",
            "SSC Sports",
            "beIN SPORTS (244P)",
            "Alkass Sports",
            "beIN SPORTS MAX",
            "beIN SPORTS (720P)",
            "ON Sport",
            "beIN SPORTS (1080P)",
            "beIN SPORTS"
        ).sortedWith(compareBy<String> { groupPriority(it) }.thenBy { it })
        assertEquals(
            listOf("beIN SPORTS (1080P)", "beIN SPORTS (720P)", "beIN SPORTS (244P)", "beIN SPORTS", "beIN SPORTS MAX"),
            ordered.take(5)
        )
    }

    @Test fun matchesBilingualChannelKeysWithoutNumberCollision() {
        assertEquals(matchChannelKey("beIN SPORTS 1 (1080P)"), matchChannelKey("بي ان سبورت ١"))
        assertEquals(matchChannelKey("ON Sport Plus"), matchChannelKey("أون سبورت بلس"))
        assertEquals(matchChannelKey("Alkass 1 HD"), matchChannelKey("الكأس ١"))
        assertNotEquals(matchChannelKey("beIN SPORTS 1"), matchChannelKey("beIN SPORTS 10"))
        assertNotEquals(matchChannelKey("beIN SPORTS 1"), matchChannelKey("beIN SPORTS MAX 1"))
    }

    @Test fun enrichesFixtureWithMatchingProviderChannelsWithoutDuplicates() {
        val oscar = installed("oscar", "OS TV")
        val yacine = installed("yacine", "YacineTV")
        val genral = installed("genraltv", "GENRAL TV")

        val game = Fixture(
            match = Match(
                eventRef = "oscar:match:1",
                home = Team("Team A"),
                away = Team("Team B"),
                competition = "League",
                status = Status.LIVE,
                channel = "ON Sport Plus"
            ),
            homeMark = 2,
            awayMark = 3,
            homeArabic = "فريق أ",
            awayArabic = "فريق ب",
            leagueArabic = "دوري",
            broadcasts = listOf(Broadcast(oscar, "match:1:63")),
            providerIds = setOf("oscar")
        )
        val stations = listOf(
            Station(oscar, Channel("channel:63", "ON Sport Plus", "Sports"), matchChannelKey("ON Sport Plus")),
            Station(yacine, Channel("channel:10", "ON Sport Plus", "Egypt (1080P)"), matchChannelKey("ON Sport Plus")),
            Station(genral, Channel("channel:20", "أون سبورت بلس", "Sports"), matchChannelKey("أون سبورت بلس")),
            Station(yacine, Channel("channel:99", "ON Sport 1", "Egypt (1080P)"), matchChannelKey("ON Sport 1"))
        )
        val enriched = enrichFixtureWithChannels(game, stations)
        assertEquals(3, enriched.broadcasts.size)
        assertEquals(1, enriched.broadcasts.count { it.source.entry.id == "oscar" })
        assertEquals(setOf("oscar", "yacine", "genraltv"), enriched.providerIds)
        assertFalse(enriched.broadcasts.any { it.ref == "channel:99" })
    }

    @Test fun selectsPrimaryScheduleAndFallsBackWhenEmpty() {
        val yacineFixture = Fixture(
            match = Match("yacine:1", Team("A"), Team("B"), status = Status.LIVE),
            homeMark = 2, awayMark = 3, homeArabic = "A", awayArabic = "B", leagueArabic = "",
            providerIds = setOf("yacine")
        )
        val oscarFixture = Fixture(
            match = Match("oscar:1", Team("C"), Team("D"), status = Status.LIVE),
            homeMark = 2, awayMark = 3, homeArabic = "C", awayArabic = "D", leagueArabic = "",
            providerIds = setOf("oscar")
        )

        val primary = selectScheduleFixtures(listOf(yacineFixture, oscarFixture), "yacine")
        assertEquals(listOf(yacineFixture), primary.fixtures)
        assertEquals("yacine", primary.activeProviderId)
        assertFalse(primary.fellBack)

        val fallback = selectScheduleFixtures(listOf(oscarFixture), "yacine")
        assertEquals(listOf(oscarFixture), fallback.fixtures)
        assertEquals("oscar", fallback.activeProviderId)
        assertTrue(fallback.fellBack)

        val merged = selectScheduleFixtures(listOf(yacineFixture, oscarFixture), "all")
        assertEquals(2, merged.fixtures.size)
        assertEquals("all", merged.activeProviderId)
        assertFalse(merged.fellBack)
    }
}
