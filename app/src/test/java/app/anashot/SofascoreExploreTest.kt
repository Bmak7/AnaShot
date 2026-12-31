package app.anashot

import app.anashot.api.Channel
import app.anashot.api.ChannelProvider
import app.anashot.api.Match
import app.anashot.api.MatchProvider
import app.anashot.api.PROVIDER_API
import app.anashot.api.Status
import app.anashot.api.Stream
import app.anashot.api.Team
import app.anashot.api.WindowUtc
import org.junit.Assert.*
import org.junit.Test

class SofascoreExploreTest {

    private fun fakeChannelInstalled(id: String, name: String = id): Installed = Installed(
        Entry(id, name, 1, PROVIDER_API, 24, "", "", "", false),
        object : MatchProvider, ChannelProvider {
            override val id = id
            override val version = 1
            override fun selfTest() = Unit
            override fun listMatches(windowUtc: WindowUtc) = emptyList<Match>()
            override fun listChannels() = emptyList<Channel>()
            override fun resolve(eventRef: String) = emptyList<Stream>()
        }
    )

    @Test
    fun parseSearchAllExtractsBilingualTeamsPlayersAndTournamentsAndSkipsNonFootball() {
        val json = """
            {
              "results": [
                {
                  "type": "team",
                  "entity": {
                    "id": 2829,
                    "name": "Real Madrid",
                    "shortName": "Real Madrid",
                    "sport": { "slug": "football" },
                    "country": { "name": "Spain" },
                    "fieldTranslations": { "nameTranslation": { "ar": "ريال مدريد" } }
                  }
                },
                {
                  "type": "team",
                  "entity": {
                    "id": 99991,
                    "name": "Real Madrid Baloncesto",
                    "sport": { "slug": "basketball" }
                  }
                },
                {
                  "type": "player",
                  "entity": {
                    "id": 826643,
                    "name": "Kylian Mbappé",
                    "position": "F",
                    "jerseyNumber": "9",
                    "team": {
                      "id": 2829,
                      "name": "Real Madrid",
                      "sport": { "slug": "football" },
                      "fieldTranslations": { "nameTranslation": { "ar": "ريال مدريد" } }
                    },
                    "fieldTranslations": { "nameTranslation": { "ar": "كيليان مبابي" } }
                  }
                },
                {
                  "type": "uniqueTournament",
                  "entity": {
                    "id": 7,
                    "name": "UEFA Champions League",
                    "category": {
                      "name": "Europe",
                      "sport": { "slug": "football" },
                      "fieldTranslations": { "nameTranslation": { "ar": "أوروبا" } }
                    },
                    "fieldTranslations": { "nameTranslation": { "ar": "دوري أبطال أوروبا" } }
                  }
                }
              ]
            }
        """.trimIndent()

        val results = SofascoreExplore.parseSearchAll("madrid", json)
        assertEquals(1, results.teams.size)
        assertEquals("ريال مدريد", results.teams.first().displayName(ar = true))
        assertEquals(1, results.players.size)
        assertEquals("كيليان مبابي", results.players.first().displayName(ar = true))
        assertEquals("9", results.players.first().jerseyNumber)
        assertEquals(1, results.tournaments.size)
        assertEquals("دوري أبطال أوروبا", results.tournaments.first().displayName(ar = true))
    }

    @Test
    fun parsePlayerBioAttributesAndCareerStatsSupportsExtendedSixAxisSchema() {
        val bioJson = """
            {
              "player": {
                "id": 159665,
                "name": "Mohamed Salah",
                "position": "F",
                "jerseyNumber": "11",
                "height": 175,
                "preferredFoot": "Left",
                "proposedMarketValueRaw": { "value": 55000000, "currency": "EUR" },
                "team": {
                  "id": 44,
                  "name": "Liverpool",
                  "fieldTranslations": { "nameTranslation": { "ar": "ليفربول" } }
                },
                "fieldTranslations": { "nameTranslation": { "ar": "محمد صلاح" } }
              }
            }
        """.trimIndent()

        val attrJson = """
            {
              "attributes": {
                "attributeOverviews": [
                  {
                    "shooting": 86,
                    "dribbling": 82,
                    "passing": 79,
                    "intensity": 84,
                    "defending": 41,
                    "stamina": 85
                  }
                ]
              }
            }
        """.trimIndent()

        val statsJson = """
            {
              "seasons": [
                {
                  "year": "25/26",
                  "uniqueTournament": {
                    "id": 17,
                    "name": "Premier League",
                    "fieldTranslations": { "nameTranslation": { "ar": "الدوري الإنجليزي الممتاز" } }
                  },
                  "season": { "id": 61627, "year": "25/26" },
                  "team": { "id": 44, "name": "Liverpool" },
                  "statistics": {
                    "appearances": 28,
                    "minutesPlayed": 2430,
                    "goals": 22,
                    "assists": 14,
                    "rating": 7.89
                  }
                }
              ]
            }
        """.trimIndent()

        val bio = SofascoreExplore.parsePlayerBio(bioJson)
        assertNotNull(bio)
        assertEquals("محمد صلاح", bio!!.displayName(ar = true))
        assertEquals("€55M", bio.formattedMarketValue())
        assertEquals("اليسرى", bio.localizedFoot(ar = true))

        val attrs = SofascoreExplore.parsePlayerAttributes(attrJson)
        assertNotNull(attrs)
        assertEquals(86, attrs!!.attacking)
        assertEquals(82, attrs.technical)
        assertEquals(79, attrs.creativity)
        assertEquals(84, attrs.tactical)
        assertEquals(41, attrs.defending)
        assertEquals(85, attrs.stamina)

        val stats = SofascoreExplore.parsePlayerCareerStats(statsJson)
        assertEquals(1, stats.size)
        assertEquals(22, stats.first().goals)
        assertEquals(14, stats.first().assists)
        assertEquals("الدوري الإنجليزي الممتاز", stats.first().displayTournament(ar = true))
    }

    @Test
    fun parseTournamentHeaderTopPlayersAndHistoricalWinners() {
        val headerJson = """
            {
              "uniqueTournament": {
                "id": 7,
                "name": "UEFA Champions League",
                "titleHolderTitles": 15,
                "mostTitles": 15,
                "titleHolder": {
                  "id": 2829,
                  "name": "Real Madrid",
                  "fieldTranslations": { "nameTranslation": { "ar": "ريال مدريد" } }
                },
                "mostTitlesTeams": [
                  {
                    "id": 2829,
                    "name": "Real Madrid",
                    "fieldTranslations": { "nameTranslation": { "ar": "ريال مدريد" } }
                  }
                ],
                "fieldTranslations": { "nameTranslation": { "ar": "دوري أبطال أوروبا" } }
              }
            }
        """.trimIndent()

        val topPlayersJson = """
            {
              "topPlayers": {
                "goals": [
                  {
                    "player": { "id": 826643, "name": "Kylian Mbappé", "position": "F" },
                    "team": { "id": 2829, "name": "Real Madrid" },
                    "statistics": { "goals": 9, "appearances": 10 }
                  }
                ],
                "rating": [
                  {
                    "player": { "id": 1402912, "name": "Lamine Yamal", "position": "F" },
                    "team": { "id": 2817, "name": "Barcelona" },
                    "statistics": { "rating": 8.14, "appearances": 9 }
                  }
                ]
              }
            }
        """.trimIndent()

        val winnersJson = """
            {
              "winners": [
                {
                  "year": "23/24",
                  "team": {
                    "id": 2829,
                    "name": "Real Madrid",
                    "fieldTranslations": { "nameTranslation": { "ar": "ريال مدريد" } }
                  }
                },
                {
                  "year": "22/23",
                  "team": {
                    "id": 17,
                    "name": "Manchester City",
                    "fieldTranslations": { "nameTranslation": { "ar": "مانشستر سيتي" } }
                  }
                }
              ]
            }
        """.trimIndent()

        val hdr = SofascoreExplore.parseTournamentHeader(headerJson)
        assertNotNull(hdr)
        assertEquals("ريال مدريد", hdr!!.titleHolderTeam?.displayName(ar = true))
        assertEquals(15, hdr.recordHolderCount)

        val top = SofascoreExplore.parseTournamentTopPlayers(topPlayersJson)
        assertTrue(top.hasAny)
        assertEquals("9", top.topScorers.first().statDisplay)
        assertEquals("8.14", top.topRated.first().statDisplay)

        val winners = SofascoreExplore.parseTournamentWinners(winnersJson)
        assertEquals(2, winners.size)
        assertEquals("23/24", winners[0].seasonYear)
        assertEquals("ريال مدريد", winners[0].displayTeam(ar = true))
    }

    @Test
    fun indexedStationEnrichmentAndMultiCategoryAggregationHandleDramaLiveWithoutDroppingCategories() {
        val drama = fakeChannelInstalled(DRAMA_LIVE, "Drama Live")
        val yacine = fakeChannelInstalled("yacine", "Yacine TV")

        val rawStations = listOf(
            Station(drama, Channel("dl:1", "beIN Sports 1 FHD", "beIN SPORTS", null), matchChannelKey("beIN Sports 1 FHD")),
            Station(yacine, Channel("yc:1", "beIN Sports 1 HD", "beIN SPORTS", null), matchChannelKey("beIN Sports 1 HD")),
            Station(drama, Channel("dl:2", "MBC Action HD", "Arabic Movies", null), matchChannelKey("MBC Action HD")),
            Station(drama, Channel("dl:3", "Al Jazeera News", "News", null), matchChannelKey("Al Jazeera News"))
        )
        val byKey = indexStationsByKey(rawStations)

        val fixture = Fixture(
            match = Match(
                eventRef = "m1",
                home = Team("Arsenal"),
                away = Team("Chelsea"),
                competition = "Premier League",
                kickoffUtc = 1798714800000L,
                status = Status.LIVE,
                channel = "beIN Sports 1"
            ),
            homeMark = 2,
            awayMark = 3,
            homeArabic = "أرسنال",
            awayArabic = "تشيلسي",
            leagueArabic = "الدوري الإنجليزي"
        )

        val indexedEnriched = enrichFixtureWithStationIndex(fixture, byKey)
        val linearEnriched = enrichFixtureWithChannels(fixture, rawStations)
        assertEquals(linearEnriched.broadcasts.size, indexedEnriched.broadcasts.size)
        assertEquals(2, indexedEnriched.broadcasts.size)

        val dramaAggregated = aggregateChannels(
            visibleStations = rawStations.filter { it.source.entry.id == DRAMA_LIVE },
            allStations = rawStations,
            preferredProviderId = DRAMA_LIVE,
            allByKeyOverride = byKey,
            preserveNativeNonSportsGroups = true
        )
        assertEquals(3, dramaAggregated.size)
        val groups = dramaAggregated.map { it.group }.toSet()
        assertTrue(groups.contains("beIN SPORTS"))
        assertTrue(groups.contains("Arabic Movies"))
        assertTrue(groups.contains("News"))
    }

    @Test
    fun dayWindowOffsetAndFinishedFeedFilterWorkTogether() {
        val now = 1798714800000L
        val yesterday = dayWindowOffset(now, -1)
        val today = dayWindowOffset(now, 0)
        val tomorrow = dayWindowOffset(now, 1)
        assertTrue(yesterday.end <= today.start + 6 * 3600_000L)
        assertTrue(today.start > yesterday.start)
        assertTrue(tomorrow.start > today.start)

        val finishedEarly = Fixture(
            match = Match("f1", Team("A", goals = 2), Team("B", goals = 1), kickoffUtc = 1000L, status = Status.FINISHED),
            homeMark = 1, awayMark = 2, homeArabic = "أ", awayArabic = "ب", leagueArabic = ""
        )
        val finishedLate = Fixture(
            match = Match("f2", Team("C", goals = 0), Team("D", goals = 3), kickoffUtc = 5000L, status = Status.FINISHED),
            homeMark = 3, awayMark = 4, homeArabic = "ج", awayArabic = "د", leagueArabic = ""
        )
        val scheduled = Fixture(
            match = Match("s1", Team("E"), Team("F"), kickoffUtc = 9000L, status = Status.SCHEDULED),
            homeMark = 5, awayMark = 6, homeArabic = "هـ", awayArabic = "و", leagueArabic = ""
        )

        val visibleFinished = listOf(finishedEarly, finishedLate, scheduled).visible(FeedFilter.FINISHED)
        assertEquals(listOf("f2", "f1"), visibleFinished.map { it.key })
        assertTrue(listOf(finishedEarly, scheduled).visible(FeedFilter.EXPLORE).isEmpty())
    }
}
