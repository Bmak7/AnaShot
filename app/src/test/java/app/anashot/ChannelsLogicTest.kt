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

    @Test fun detectsBeinSportsBilinguallyAndRejectsKidsOrMovies() {
        assertTrue(isBeinSportsChannel("beIN SPORTS (1080P)", "beIN SPORTS 1"))
        assertTrue(isBeinSportsChannel("Sports", "بي ان سبورت 2 HD"))
        assertTrue(isBeinSportsChannel("رياضة", "بين سبورت ١"))
        assertTrue(isBeinSportsChannel("beIN", "beIN English 1"))
        assertTrue(isBeinSportsChannel("beIN", "beIN 4K"))
        assertTrue(isBeinSportsChannel("4K", "beIN 4K"))
        assertTrue(isBeinSportsChannel("General", "bein 1"))
        assertFalse(isBeinSportsChannel("beIN", "Baraem"))
        assertFalse(isBeinSportsChannel("beIN", "beIN Movies 1"))
        assertFalse(isBeinSportsChannel("Sports", "SSC 1 HD"))
    }

    @Test fun sortsBeinNumericallyAheadOfEnglishAndVariants() {
        val names = listOf(
            "beIN English 1",
            "beIN SPORTS 10",
            "beIN SPORTS MAX 1",
            "beIN SPORTS 2",
            "beIN SPORTS XTRA 1",
            "beIN SPORTS 1",
            "beIN SPORTS 3"
        )
        val sorted = names.sortedBy { channelSortKey(it) }
        assertEquals(
            listOf(
                "beIN SPORTS 1",
                "beIN SPORTS 2",
                "beIN SPORTS 3",
                "beIN SPORTS 10",
                "beIN English 1",
                "beIN SPORTS MAX 1",
                "beIN SPORTS XTRA 1"
            ),
            sorted
        )
    }

    @Test fun unifiesBeinQualityGroupsIntoSingleRailAndOrdersMajorNetworks() {
        assertEquals("beIN SPORTS", normalizeChannelGroup("beIN SPORTS (1080P)", "beIN SPORTS 1"))
        assertEquals("beIN SPORTS", normalizeChannelGroup("beIN SPORTS (720P)", "beIN SPORTS 2"))
        assertEquals("beIN SPORTS", normalizeChannelGroup("beIN SPORTS (360P)", "beIN SPORTS 1"))
        assertEquals("beIN SPORTS", normalizeChannelGroup("beIN SPORTS (244P)", "beIN SPORTS 1"))
        assertEquals("beIN SPORTS", normalizeChannelGroup("beIN MAX HD", "beIN MAX 1"))
        assertEquals("ON Sport", normalizeChannelGroup("Egypt HD", "ON Time Sports 1"))
        assertEquals("SSC Sports", normalizeChannelGroup("Saudi", "SSC 1 HD"))
        assertEquals("Alkass Sports", normalizeChannelGroup("Qatar", "الكأس 1"))

        val ordered = listOf("Sports", "Alkass Sports", "SSC Sports", "ON Sport", "beIN SPORTS")
            .sortedWith(compareBy<String> { groupPriority(it) }.thenBy { it })
        assertEquals(listOf("beIN SPORTS", "SSC Sports", "ON Sport", "Alkass Sports", "Sports"), ordered)
    }

    @Test fun matchesBilingualChannelKeysWithoutNumberCollision() {
        assertEquals(matchChannelKey("beIN SPORTS 1 (1080P)"), matchChannelKey("بي ان سبورت ١"))
        assertEquals(matchChannelKey("beIN SPORTS 1"), matchChannelKey("bein 1"))
        assertEquals(matchChannelKey("ON Sport Plus"), matchChannelKey("أون سبورت بلس"))
        assertEquals(matchChannelKey("Alkass 1 HD"), matchChannelKey("الكأس ١"))
        assertNotEquals(matchChannelKey("beIN SPORTS 1"), matchChannelKey("beIN SPORTS 10"))
        assertNotEquals(matchChannelKey("beIN SPORTS 1"), matchChannelKey("beIN SPORTS MAX 1"))
        assertNotEquals(matchChannelKey("beIN SPORTS 1"), matchChannelKey("beIN English 1"))
        assertNotEquals(matchChannelKey("beIN SPORTS 1"), matchChannelKey("beIN 4K"))
        assertEquals("beinsport4k", matchChannelKey("beIN 4K"))
    }

    @Test fun mergesYacineQualityMirrorsIntoOneCardStartingBestQuality() {
        val yacine = installed("yacine", "YacineTV")
        val oscar = installed("oscar", "OS TV")
        val stations = listOf(
            Station(yacine, Channel("c244", "beIN SPORTS 1", "beIN SPORTS (244P)"), matchChannelKey("beIN SPORTS 1")),
            Station(yacine, Channel("c1080", "beIN SPORTS 1", "beIN SPORTS (1080P)", "https://img/b1.png"), matchChannelKey("beIN SPORTS 1")),
            Station(yacine, Channel("c720", "beIN SPORTS 1", "beIN SPORTS (720P)"), matchChannelKey("beIN SPORTS 1")),
            Station(yacine, Channel("c360", "beIN SPORTS 1", "beIN SPORTS (360P)"), matchChannelKey("beIN SPORTS 1")),
            Station(oscar, Channel("o1", "بي ان سبورت 1", "Sports"), matchChannelKey("بي ان سبورت 1"))
        )
        val rails = buildBeinProviderRails(listOf(yacine, oscar), stations)
        assertEquals(2, rails.size)

        val yacineCard = rails[0].channels.single()
        assertEquals("beIN SPORTS 1", yacineCard.name)
        assertEquals("https://img/b1.png", yacineCard.logoUrl)
        // Keeps Yacine's 4 quality mirrors first (1080p -> 244p) AND still attaches OS TV!
        val program = yacineCard.program()
        assertEquals("yacine", program.broadcasts.first().source.entry.id)
        assertEquals("1080p", program.broadcasts.first().qualityLabel)
        assertEquals(
            listOf("1080p", "720p", "360p", "244p"),
            program.broadcasts.filter { it.source.entry.id == "yacine" }.mapNotNull { it.qualityLabel }
        )
        assertTrue(program.broadcasts.any { it.source.entry.id == "oscar" })
    }

    @Test fun enrichesFixtureWithSameProviderQualityMirrorsAndOtherProviders() {
        val oscar = installed("oscar", "OS TV")
        val yacine = installed("yacine", "YacineTV")
        val genral = installed("genraltv", "GENRAL TV")

        val game = Fixture(
            match = Match(
                eventRef = "yacine:event:1",
                home = Team("Real Madrid"),
                away = Team("Barcelona"),
                competition = "UCL",
                status = Status.LIVE,
                channel = "beIN SPORTS 1"
            ),
            homeMark = 2,
            awayMark = 3,
            homeArabic = "ريال مدريد",
            awayArabic = "برشلونة",
            leagueArabic = "دوري أبطال أوروبا",
            broadcasts = listOf(Broadcast(yacine, "event:1")),
            providerIds = setOf("yacine")
        )
        val stations = listOf(
            Station(yacine, Channel("c1080", "beIN SPORTS 1", "beIN SPORTS (1080P)"), matchChannelKey("beIN SPORTS 1")),
            Station(yacine, Channel("c720", "beIN SPORTS 1", "beIN SPORTS (720P)"), matchChannelKey("beIN SPORTS 1")),
            Station(yacine, Channel("c360", "beIN SPORTS 1", "beIN SPORTS (360P)"), matchChannelKey("beIN SPORTS 1")),
            Station(yacine, Channel("c244", "beIN SPORTS 1", "beIN SPORTS (244P)"), matchChannelKey("beIN SPORTS 1")),
            Station(oscar, Channel("o1", "بي ان سبورت 1", "Sports"), matchChannelKey("بي ان سبورت 1")),
            Station(genral, Channel("g1", "beIN Sports 1 HD", "Sports"), matchChannelKey("beIN Sports 1 HD")),
            Station(yacine, Channel("c99", "beIN SPORTS 2", "beIN SPORTS (1080P)"), matchChannelKey("beIN SPORTS 2"))
        )
        val enriched = enrichFixtureWithChannels(game, stations)
        val yacineQualities = enriched.broadcasts
            .filter { it.source.entry.id == "yacine" }
            .mapNotNull { it.qualityLabel }
        assertEquals(listOf("1080p", "720p", "360p", "244p"), yacineQualities)
        assertEquals(setOf("yacine", "oscar", "genraltv"), enriched.providerIds)
        assertFalse(enriched.broadcasts.any { it.ref == "c99" })
    }

    @Test fun buildsOnAirItemsWithNullScoresAndRespectsFilter() {
        val yacine = installed("yacine", "YacineTV")
        val oscar = installed("oscar", "OS TV")
        val liveBeinNoScore = Fixture(
            match = Match("yacine:e1", Team("Team A"), Team("Team B"), status = Status.LIVE, channel = "beIN SPORTS 1"),
            homeMark = 2, awayMark = 3, homeArabic = "أ", awayArabic = "ب", leagueArabic = "",
            broadcasts = listOf(Broadcast(yacine, "event:e1")),
            providerIds = setOf("yacine")
        )
        val liveSsc = Fixture(
            match = Match("oscar:e2", Team("Hilal", goals = 2), Team("Nassr", goals = 1), status = Status.LIVE, minute = 65, channel = "SSC 1"),
            homeMark = 2, awayMark = 3, homeArabic = "الهلال", awayArabic = "النصر", leagueArabic = "",
            broadcasts = listOf(Broadcast(oscar, "match:e2")),
            providerIds = setOf("oscar")
        )
        val stations = listOf(
            Station(yacine, Channel("c1", "beIN SPORTS 1", "beIN SPORTS (1080P)"), matchChannelKey("beIN SPORTS 1")),
            Station(oscar, Channel("o2", "SSC 1 HD", "Saudi"), matchChannelKey("SSC 1 HD"))
        )
        val beinOnAir = buildOnAirItems(listOf(liveBeinNoScore, liveSsc), stations, ChannelFilter.BeinSports)
        assertEquals(1, beinOnAir.size)
        assertEquals("beIN SPORTS 1", beinOnAir[0].channelName)
        assertNull(beinOnAir[0].fixture.match.home.goals)

        val oscarOnAir = buildOnAirItems(listOf(liveBeinNoScore, liveSsc), stations, ChannelFilter.Provider("oscar"))
        assertEquals(listOf("SSC 1"), oscarOnAir.map { it.channelName })

        // Search spans all providers regardless of the selected filter pill
        val searchOnAir = buildOnAirItems(listOf(liveBeinNoScore, liveSsc), stations, ChannelFilter.BeinSports, searchQuery = "SSC")
        assertEquals(listOf("SSC 1"), searchOnAir.map { it.channelName })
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

    @Test fun cleansStreamQualityLabelsWithoutNoise() {
        assertEquals("1080p", cleanStreamQuality("1080P · Server 1"))
        assertEquals("720p", cleanStreamQuality("HD"))
        assertEquals("4K", cleanStreamQuality("UHD · Main"))
        assertNull(cleanStreamQuality("Multi"))
        assertNull(cleanStreamQuality("Auto"))
    }

    @Test fun repairsMojibakeChannelGroupsAndFiltersNonSports() {
        assertEquals("الرابعة الرياضية", normalizeChannelGroup("Ø§Ù„Ø±Ø§Ø¨Ø¹Ø©_Ø§Ù„Ø±ÙŠØ§Ø¶ÙŠØ©", "الرابعة الرياضية 1"))
        assertEquals("Alkass Sports", normalizeChannelGroup("ù‚ù†ùˆø§øª_ø§ù„ùƒø§ø³", "الكاس 1"))
        assertEquals("ON Sport", normalizeChannelGroup("Ø§ÙˆÙ†_ØªØ§ÙŠÙ…", "أون تايم سبورت 1"))
        assertFalse(isSportsChannel("Ù‚Ù†ÙˆØ§Øª_Ø§Ø·Ù\u0081Ø§Ù„", "ماجد"))
        assertFalse(isSportsChannel("ù‚ù†ùˆø§øª_ø§ø·ù\u0081ø§ù„", "كارتون نت ورك"))
    }

    @Test fun detectsAlgeriaChannelsAcrossAllProvidersAndBuildsRails() {
        assertTrue(isAlgeriaChannel("ALGERIA", "ENTV"))
        assertTrue(isAlgeriaChannel("ALGERIA", "Ennahar TV"))
        assertTrue(isAlgeriaChannel("الجزائر | Algeria", "الهداف | elheddaf"))
        assertTrue(isAlgeriaChannel("عام", "الجزائرية 1"))
        assertTrue(isAlgeriaChannel("أخبار", "الجزائر الدولية"))
        assertFalse(isAlgeriaChannel("عام", "النهار"))
        assertFalse(isAlgeriaChannel("عام", "الوطنية 1"))

        val yacine = installed("yacine", "YacineTV")
        val oscar = installed("oscar", "OS TV")
        val genral = installed("genraltv", "GENRAL TV")
        val stations = listOf(
            Station(yacine, Channel("y1", "ENTV", "ALGERIA"), matchChannelKey("ENTV")),
            Station(oscar, Channel("o1", "الجزائرية 1", "عام"), matchChannelKey("الجزائرية 1")),
            Station(oscar, Channel("o2", "النهار", "عام"), matchChannelKey("النهار")),
            Station(genral, Channel("g1", "الشروق | Echorouk TV", "الجزائر | Algeria"), matchChannelKey("الشروق | Echorouk TV"))
        )
        val rails = buildAlgeriaProviderRails(listOf(yacine, oscar, genral), stations)
        assertEquals(listOf("yacine", "oscar", "genraltv"), rails.map { it.provider.entry.id })
        assertEquals(listOf("الجزائرية 1"), rails[1].channels.map { it.name })
    }
}
