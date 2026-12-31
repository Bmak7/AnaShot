package app.anashot

import app.anashot.api.Match
import app.anashot.api.PROVIDER_API
import app.anashot.api.MatchProvider
import app.anashot.api.Status
import app.anashot.api.Stream
import app.anashot.api.Team
import app.anashot.api.WindowUtc
import org.junit.Assert.*
import org.junit.Test

class SofascoreMatcherTest {

    private fun installed(id: String, name: String = id) = Installed(
        Entry(id, name, 1, PROVIDER_API, 24, "", "", "", false),
        object : MatchProvider {
            override val id = id
            override val version = 1
            override fun selfTest() = Unit
            override fun listMatches(windowUtc: WindowUtc) = emptyList<Match>()
            override fun resolve(eventRef: String) = emptyList<Stream>()
        }
    )

    @Test
    fun parsesLiveHalftimePenaltiesAndScheduledEventsWithArabicTranslations() {
        val sampleJson = """
            {
              "events": [
                {
                  "id": 17315351,
                  "startTimestamp": 1798714800,
                  "status": { "code": 6, "type": "inprogress", "description": "1st half" },
                  "tournament": {
                    "name": "Premier League",
                    "priority": 704,
                    "uniqueTournament": {
                      "id": 17,
                      "name": "Premier League",
                      "userCount": 1174525,
                      "fieldTranslations": { "nameTranslation": { "ar": "الدوري الإنجليزي الممتاز" } }
                    }
                  },
                  "season": { "id": 96668, "name": "26/27" },
                  "roundInfo": { "round": 19, "name": "Round 19" },
                  "homeTeam": {
                    "id": 35,
                    "name": "Manchester United",
                    "shortName": "Man Utd",
                    "fieldTranslations": {
                      "nameTranslation": { "ar": "مانشستر يونايتد" },
                      "shortNameTranslation": { "ar": "مان يونايتد" }
                    }
                  },
                  "awayTeam": {
                    "id": 44,
                    "name": "Liverpool",
                    "shortName": "Liverpool",
                    "fieldTranslations": {
                      "nameTranslation": { "ar": "ليفربول" }
                    }
                  },
                  "homeScore": { "current": 1, "period1": 1 },
                  "awayScore": { "current": 2, "period1": 2 },
                  "time": { "currentPeriodStartTimestamp": 1798714800, "initial": 0, "max": 2700 }
                },
                {
                  "id": 17120339,
                  "startTimestamp": 1798711200,
                  "status": { "code": 31, "type": "inprogress", "description": "Halftime" },
                  "tournament": { "name": "Algerian Ligue 1", "uniqueTournament": { "id": 841, "name": "Algerian Ligue 1" } },
                  "homeTeam": { "id": 501, "name": "MC Alger", "fieldTranslations": { "nameTranslation": { "ar": "مولودية الجزائر" } } },
                  "awayTeam": { "id": 502, "name": "USM Alger", "fieldTranslations": { "nameTranslation": { "ar": "اتحاد العاصمة" } } },
                  "homeScore": { "current": 1 },
                  "awayScore": { "current": 0 }
                },
                {
                  "id": 17999999,
                  "startTimestamp": 1798730000,
                  "status": { "code": 0, "type": "notstarted", "description": "Not started" },
                  "tournament": { "name": "LaLiga", "uniqueTournament": { "id": 8, "name": "LaLiga" } },
                  "homeTeam": { "id": 2829, "name": "Real Madrid" },
                  "awayTeam": { "id": 2817, "name": "Barcelona" },
                  "homeScore": {},
                  "awayScore": {}
                }
              ]
            }
        """.trimIndent()

        val events = SofascoreMatcher.parseEventsList(sampleJson)
        assertEquals(3, events.size)

        val liveEv = events[0]
        assertEquals(Status.LIVE, liveEv.status)
        assertEquals("الدوري الإنجليزي الممتاز", liveEv.tournamentDisplay(ar = true))
        assertEquals("مانشستر يونايتد", liveEv.homeDisplay(ar = true))
        assertEquals("https://img.sofascore.com/api/v1/team/35/image", liveEv.homeBadgeUrl)
        assertEquals("https://img.sofascore.com/api/v1/unique-tournament/17/image/dark", liveEv.leagueLogoUrl)
        // 47 minutes elapsed in 1st half -> 45+3' stoppage badge
        val nowAt47m = (1798714800L + 47 * 60L) * 1_000L
        assertEquals(48, liveEv.computeLiveMinute(nowAt47m))
        assertEquals("45+3′", liveEv.clockBadgeText(ar = false, nowMs = nowAt47m))

        val htEv = events[1]
        assertEquals(Status.BREAK, htEv.status)
        assertTrue(htEv.isHalftime)
        assertEquals("HT", htEv.clockBadgeText(ar = false))
        assertEquals("استراحة", htEv.clockBadgeText(ar = true))

        val schedEv = events[2]
        assertEquals(Status.SCHEDULED, schedEv.status)
        assertNull(schedEv.homeScore)
        assertNull(schedEv.awayScore)
    }

    @Test
    fun matchesArabicProviderFixturesBilinguallyAndRejectsYouthCollisions() {
        val kickoff = 1_798_714_800_000L
        val events = SofascoreMatcher.parseEventsList(
            """
            {
              "events": [
                {
                  "id": 1001,
                  "startTimestamp": 1798714800,
                  "status": { "code": 0, "type": "notstarted", "description": "Not started" },
                  "eventFilters": { "level": ["youth"] },
                  "tournament": { "name": "UEFA Youth League" },
                  "homeTeam": { "id": 91, "name": "Real Madrid U19", "fieldTranslations": { "nameTranslation": { "ar": "ريال مدريد تحت 19" } } },
                  "awayTeam": { "id": 92, "name": "Arsenal U19", "fieldTranslations": { "nameTranslation": { "ar": "أرسنال تحت 19" } } }
                },
                {
                  "id": 1002,
                  "startTimestamp": 1798714800,
                  "status": { "code": 7, "type": "inprogress", "description": "2nd half" },
                  "eventFilters": { "level": ["pro"] },
                  "tournament": {
                    "name": "UEFA Champions League",
                    "priority": 690,
                    "uniqueTournament": {
                      "id": 7,
                      "name": "UEFA Champions League",
                      "fieldTranslations": { "nameTranslation": { "ar": "دوري أبطال أوروبا" } }
                    }
                  },
                  "homeTeam": { "id": 2829, "name": "Real Madrid", "fieldTranslations": { "nameTranslation": { "ar": "ريال مدريد" } } },
                  "awayTeam": { "id": 42, "name": "Arsenal", "fieldTranslations": { "nameTranslation": { "ar": "أرسنال" } } },
                  "homeScore": { "current": 2 },
                  "awayScore": { "current": 1 },
                  "time": { "currentPeriodStartTimestamp": 1798714200, "initial": 2700, "max": 5400 }
                }
              ]
            }
            """.trimIndent()
        ).map { if (it.eventId == 1002L) it.copy(broadcastChannel = "beIN SPORTS 1") else it }

        val yacine = installed("yacine", "YacineTV")
        val arabicProviderFixture = Fixture(
            match = Match(
                eventRef = "yacine:rm-ars",
                home = Team("ريال مدريد"),
                away = Team("ارسنال"),
                competition = "دوري ابطال اوروبا",
                kickoffUtc = kickoff,
                status = Status.LIVE
            ),
            homeMark = 2,
            awayMark = 3,
            homeArabic = "ريال مدريد",
            awayArabic = "ارسنال",
            leagueArabic = "دوري ابطال اوروبا",
            broadcasts = listOf(Broadcast(yacine, "event:rm-ars")),
            providerIds = setOf("yacine")
        )

        val matched = SofascoreMatcher.matchFixture(arabicProviderFixture, events)
        assertNotNull(matched)
        // Must pick senior UCL match (1002), NOT U19 Youth League (1001)!
        assertEquals(1002L, matched!!.eventId)

        val enriched = SofascoreMatcher.enrichFixtureWithSofascore(
            arabicProviderFixture,
            matched,
            nowMs = 1_798_715_400_000L // 20 mins into 2nd half -> 66'
        )
        assertEquals("yacine:rm-ars", enriched.key)
        assertEquals(1, enriched.broadcasts.size)
        assertEquals("Real Madrid", enriched.home(ar = false))
        assertEquals("ريال مدريد", enriched.home(ar = true))
        assertEquals("UEFA Champions League", enriched.league(ar = false))
        assertEquals(2, enriched.match.home.goals)
        assertEquals(1, enriched.match.away.goals)
        assertEquals(66, enriched.match.minute)
        assertEquals("beIN SPORTS 1", enriched.broadcastChannel)
        assertEquals("https://img.sofascore.com/api/v1/team/2829/image", enriched.homeLogo)
    }

    @Test
    fun parsesIncidentsStatsLineupsStandingsAndTvChannelsSafely() {
        val incidentsJson = """
            {
              "incidents": [
                { "text": "FT", "homeScore": 1, "awayScore": 2, "time": 90, "addedTime": 999, "incidentType": "period" },
                {
                  "id": 10,
                  "time": 87,
                  "addedTime": 2,
                  "isHome": false,
                  "incidentType": "goal",
                  "incidentClass": "regular",
                  "homeScore": 1,
                  "awayScore": 2,
                  "player": { "id": 991604, "name": "Fabio Carvalho", "shortName": "F. Carvalho", "fieldTranslations": { "nameTranslation": { "ar": "فابيو كارفالو" } } },
                  "assist1": { "id": 1016907, "name": "Igor Thiago", "shortName": "I. Thiago" },
                  "footballPassingNetworkAction": [
                    { "eventType": "goal", "xg": 0.89 }
                  ]
                },
                {
                  "id": 11,
                  "time": 66,
                  "isHome": true,
                  "incidentType": "card",
                  "incidentClass": "yellowRed",
                  "reason": "Foul",
                  "rescinded": false,
                  "player": { "id": 885864, "name": "Frank Onyeka" }
                },
                {
                  "id": 12,
                  "time": 60,
                  "isHome": true,
                  "incidentType": "card",
                  "incidentClass": "red",
                  "rescinded": true,
                  "player": { "id": 885864, "name": "Rescinded Player" }
                },
                {
                  "id": 13,
                  "time": 55,
                  "isHome": false,
                  "incidentType": "substitution",
                  "injury": true,
                  "playerIn": { "id": 1, "name": "Sub In" },
                  "playerOut": { "id": 2, "name": "Sub Out" }
                }
              ]
            }
        """.trimIndent()

        val incidents = SofascoreMatcher.parseIncidents(incidentsJson)
        // Rescinded card must be skipped -> 4 incidents
        assertEquals(4, incidents.size)
        val ft = incidents[0]
        assertEquals(SofascoreIncidentKind.PERIOD, ft.kind)
        // Sentinel addedTime 999 must be stripped!
        assertNull(ft.addedTime)
        assertEquals("90′", ft.minuteLabel())

        val goal = incidents[1]
        assertEquals(SofascoreIncidentKind.GOAL, goal.kind)
        assertEquals("87+2′", goal.minuteLabel())
        assertEquals("فابيو كارفالو", goal.player?.displayName(ar = true))
        assertEquals("I. Thiago", goal.assist?.displayName(ar = false, short = true))
        assertEquals(0.89, goal.xg ?: 0.0, 0.001)

        val secondYellow = incidents[2]
        assertEquals(SofascoreIncidentKind.YELLOW_RED_CARD, secondYellow.kind)
        assertEquals("خطأ", secondYellow.localizedReason(ar = true))

        val sub = incidents[3]
        assertEquals(SofascoreIncidentKind.SUBSTITUTION, sub.kind)
        assertTrue(sub.isInjurySub)

        // Statistics
        val statsJson = """
            {
              "statistics": [
                {
                  "period": "ALL",
                  "groups": [
                    {
                      "groupName": "Match overview",
                      "statisticsItems": [
                        { "key": "ballPossession", "name": "Ball possession", "home": "29%", "away": "71%", "homeValue": 29, "awayValue": 71, "compareCode": 2, "statisticsType": "positive" },
                        { "key": "fouls", "name": "Fouls", "home": "11", "away": "9", "homeValue": 11, "awayValue": 9, "compareCode": 1, "statisticsType": "negative" }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val periods = SofascoreMatcher.parseStatistics(statsJson)
        assertEquals(1, periods.size)
        assertEquals("نظرة عامة", periods[0].groups[0].titleAr)
        val poss = periods[0].groups[0].items[0]
        assertEquals("الاستحواذ", poss.labelAr)
        assertTrue(poss.awayLeads)
        assertFalse(poss.homeLeads)

        // Lineups
        val lineupsJson = """
            {
              "confirmed": true,
              "home": {
                "formation": "4-3-3",
                "players": [
                  { "player": { "id": 10, "name": "Keeper One" }, "shirtNumber": 1, "position": "G", "substitute": false, "captain": true, "statistics": { "rating": 7.8 } },
                  { "player": { "id": 11, "name": "Bench Player" }, "shirtNumber": 14, "position": "F", "substitute": true, "statistics": { "goals": 1 } }
                ],
                "missingPlayers": [
                  { "player": { "id": 99, "name": "Injured Star" }, "type": "missing" }
                ]
              },
              "away": {
                "formation": "4-2-3-1",
                "players": [
                  { "player": { "id": 20, "name": "Away Keeper" }, "shirtNumber": 1, "position": "G", "substitute": false }
                ]
              }
            }
        """.trimIndent()
        val lineups = SofascoreMatcher.parseLineups(lineupsJson)
        assertNotNull(lineups)
        assertTrue(lineups!!.confirmed)
        assertEquals("4-3-3", lineups.home.formation)
        assertEquals(1, lineups.home.starters.size)
        assertTrue(lineups.home.starters[0].captain)
        assertEquals(7.8, lineups.home.starters[0].rating ?: 0.0, 0.01)
        assertEquals(1, lineups.home.substitutes.size)
        assertEquals(1, lineups.home.missingPlayers.size)

        // Standings
        val standingsJson = """
            {
              "standings": [
                {
                  "name": "Premier League",
                  "rows": [
                    { "position": 1, "team": { "id": 44, "name": "Liverpool", "fieldTranslations": { "nameTranslation": { "ar": "ليفربول" } } }, "matches": 19, "wins": 14, "draws": 3, "losses": 2, "scoresFor": 42, "scoresAgainst": 16, "scoreDiffFormatted": "+26", "points": 45 }
                  ]
                }
              ]
            }
        """.trimIndent()
        val tables = SofascoreMatcher.parseStandings(standingsJson)
        assertEquals(1, tables.size)
        assertEquals("ليفربول", tables[0].rows[0].teamDisplay(ar = true))
        assertEquals(45, tables[0].rows[0].points)

        // MENA TV Channel Resolution
        val catalog = SofascoreMatcher.parseCountryChannelCatalog(
            """{"channels":[{"id":1,"name":"General Entertainment"},{"id":39,"name":"beIN SPORTS 7"}]}"""
        )
        val channels = SofascoreMatcher.parseEventBroadcastChannels(
            """{"countryChannels":{"GB":[1],"DZ":[1,39],"SA":[39]}}""",
            catalog
        )
        assertEquals("beIN SPORTS 7", channels.first())
    }

    @Test
    fun buildsCuratedSofascoreScheduleAttachingProviderBroadcastsAndFilteringNoise() {
        val window = WindowUtc(1_798_700_000_000L, 1_798_786_400_000L)
        val yacine = installed("yacine", "YacineTV")
        val events = SofascoreMatcher.parseEventsList(
            """
            {
              "events": [
                {
                  "id": 5001,
                  "startTimestamp": 1798714800,
                  "status": { "code": 6, "type": "inprogress", "description": "1st half" },
                  "tournament": { "name": "Premier League", "priority": 700, "uniqueTournament": { "id": 17, "name": "Premier League", "userCount": 900000 } },
                  "homeTeam": { "id": 42, "name": "Arsenal" },
                  "awayTeam": { "id": 38, "name": "Chelsea" },
                  "homeScore": { "current": 1 },
                  "awayScore": { "current": 0 }
                },
                {
                  "id": 5002,
                  "startTimestamp": 1798714800,
                  "isEditor": true,
                  "crowdsourcingEnabled": true,
                  "eventFilters": { "level": ["contributor", "youth"] },
                  "status": { "code": 20, "type": "inprogress", "description": "Started" },
                  "tournament": { "name": "Amateur U19 Group C", "priority": 0 },
                  "homeTeam": { "id": 901, "name": "Local U19 A", "userCount": 4 },
                  "awayTeam": { "id": 902, "name": "Local U19 B", "userCount": 2 }
                }
              ]
            }
            """.trimIndent()
        )
        // Populate 8+ notable events so tier filter kicks in cleanly
        val extraNotable = (1..8).map { idx ->
            events[0].copy(
                eventId = 6000L + idx,
                homeId = 100L + idx,
                homeName = "Club $idx",
                awayId = 200L + idx,
                awayName = "Opponent $idx"
            )
        }
        val allEvents = events + extraNotable

        val providerFx = Fixture(
            match = Match(
                eventRef = "yacine:ars-che",
                home = Team("Arsenal"),
                away = Team("Chelsea"),
                competition = "Premier League",
                kickoffUtc = 1_798_714_800_000L,
                status = Status.LIVE,
                channel = "beIN SPORTS 1"
            ),
            homeMark = 2,
            awayMark = 3,
            homeArabic = "أرسنال",
            awayArabic = "تشيلسي",
            leagueArabic = "الدوري الإنجليزي الممتاز",
            broadcasts = listOf(Broadcast(yacine, "event:ars-che")),
            providerIds = setOf("yacine")
        )

        val selection = SofascoreMatcher.resolveScheduleWithSofascore(
            enrichedProviderFixtures = listOf(providerFx),
            sofascoreEvents = allEvents,
            preferredSourceId = SOFASCORE_SCHEDULE_ID,
            window = window,
            nowMs = 1_798_715_000_000L
        )
        assertEquals(SOFASCORE_SCHEDULE_ID, selection.activeProviderId)
        assertFalse(selection.fellBack)
        // Amateur U19 contributor noise (5002) must be excluded!
        assertFalse(selection.fixtures.any { it.key == "sofascore:5002" })
        // Arsenal vs Chelsea (5001) must carry YacineTV's playable broadcast!
        val arsenalCard = selection.fixtures.first { it.key == "sofascore:5001" }
        assertEquals(1, arsenalCard.broadcasts.size)
        assertEquals("yacine", arsenalCard.broadcasts.first().source.entry.id)
        assertEquals("beIN SPORTS 1", arsenalCard.broadcastChannel)
    }
}
