package app.anashot

import app.anashot.api.Match
import app.anashot.api.Status
import app.anashot.api.Team
import org.junit.Assert.*
import org.junit.Test

class EspnMatchMatcherTest {
    private fun fixture(home: String, away: String, kickoffUtc: Long, live: Boolean = false) = Fixture(
        match = Match(
            eventRef = "yacine:event:1",
            home = Team(home),
            away = Team(away),
            competition = "Premier League",
            kickoffUtc = kickoffUtc,
            endUtc = kickoffUtc + 7_200_000L,
            status = if (live) Status.LIVE else Status.SCHEDULED,
            minute = null,
            fixtureId = null,
            channel = "beIN SPORTS 1",
            commentary = null,
            leagueLogoUrl = null,
            hasStream = true
        ),
        homeMark = 2,
        awayMark = 3,
        homeArabic = home,
        awayArabic = away,
        leagueArabic = "الدوري الإنجليزي",
        broadcasts = emptyList(),
        providerIds = setOf("yacine")
    )

    @Test
    fun parsesScoreboardAndMatchesArabicFixturesToEspnEvents() {
        val sampleScoreboard = """
            {
              "events": [
                {
                  "id": "401878737",
                  "date": "2026-12-26T12:30Z",
                  "status": {
                    "displayClock": "43'",
                    "type": { "state": "in", "completed": false, "shortDetail": "43'" }
                  },
                  "competitions": [{
                    "competitors": [
                      { "homeAway": "home", "score": "2", "team": { "displayName": "Aston Villa", "shortDisplayName": "Aston Villa" } },
                      { "homeAway": "away", "score": "0", "team": { "displayName": "Leeds United", "shortDisplayName": "Leeds" } }
                    ]
                  }]
                },
                {
                  "id": "401879197",
                  "date": "2026-12-26T15:00Z",
                  "status": { "type": { "state": "pre", "completed": false, "shortDetail": "Scheduled" } },
                  "competitions": [{
                    "competitors": [
                      { "homeAway": "home", "score": "0", "team": { "displayName": "Everton", "shortDisplayName": "Everton" } },
                      { "homeAway": "away", "score": "0", "team": { "displayName": "Sunderland", "shortDisplayName": "Sunderland" } }
                    ]
                  }]
                },
                {
                  "id": "401880001",
                  "date": "2026-12-26T15:00Z",
                  "status": { "type": { "state": "pre", "completed": false, "shortDetail": "Scheduled" } },
                  "competitions": [{
                    "competitors": [
                      { "homeAway": "home", "score": "0", "team": { "displayName": "Sheffield United", "shortDisplayName": "Sheffield Utd" } },
                      { "homeAway": "away", "score": "0", "team": { "displayName": "Middlesbrough", "shortDisplayName": "Middlesbrough" } }
                    ]
                  }]
                },
                {
                  "id": "401880002",
                  "date": "2026-12-26T17:30Z",
                  "status": { "type": { "state": "pre", "completed": false, "shortDetail": "Scheduled" } },
                  "competitions": [{
                    "competitors": [
                      { "homeAway": "home", "score": "0", "team": { "displayName": "Hull City", "shortDisplayName": "Hull City" } },
                      { "homeAway": "away", "score": "0", "team": { "displayName": "Liverpool", "shortDisplayName": "Liverpool" } }
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()

        val events = EspnMatchMatcher.parseScoreboard(sampleScoreboard)
        assertEquals(4, events.size)
        val villaEvent = events[0]
        assertTrue(villaEvent.live)
        assertEquals(2, villaEvent.homeScore)
        assertEquals(0, villaEvent.awayScore)
        assertEquals(43, villaEvent.minute)

        // Match Arabic fixture to Aston Villa vs Leeds United
        val arVilla = fixture("استون فيلا", "ليدز يونايتد", villaEvent.kickoffUtc!!, live = true)
        val matchedVilla = EspnMatchMatcher.matchFixture(arVilla, events)
        assertEquals("401878737", matchedVilla?.eventId)

        // Enrich live score & minute
        val enriched = EspnMatchMatcher.enrichFixtureWithEspn(arVilla, matchedVilla)
        assertEquals(2, enriched.match.home.goals)
        assertEquals(0, enriched.match.away.goals)
        assertEquals(43, enriched.match.minute)

        // Match Arabic Sheffield United vs Middlesbrough
        val arSheff = fixture("شيفيلد يونايتد", "ميدلزبره", events[2].kickoffUtc!!)
        assertEquals("401880001", EspnMatchMatcher.matchFixture(arSheff, events)?.eventId)

        // Match Arabic Hull City vs Liverpool (soft-c + strong-anchor rule)
        val arHull = fixture("هال سيتي", "ليفربول", events[3].kickoffUtc!!)
        assertEquals("401880002", EspnMatchMatcher.matchFixture(arHull, events)?.eventId)

        // Unrelated match must NOT collide
        val unrelated = fixture("مولودية الجزائر", "اتحاد العاصمة", events[1].kickoffUtc!!)
        assertNull(EspnMatchMatcher.matchFixture(unrelated, events))
    }

    @Test
    fun parsesSummaryGoalsAssistsOwnGoalsCardsAndBoxscoreStats() {
        val sampleSummary = """
            {
              "header": {
                "competitions": [{
                  "status": { "type": { "state": "post", "shortDetail": "FT" } },
                  "competitors": [
                    { "homeAway": "home", "score": "2", "team": { "id": "362", "displayName": "Aston Villa" } },
                    { "homeAway": "away", "score": "0", "team": { "id": "357", "displayName": "Leeds United" } }
                  ]
                }]
              },
              "keyEvents": [
                {
                  "clock": { "displayValue": "16'" },
                  "type": { "text": "Goal" },
                  "scoringPlay": true,
                  "team": { "id": "362", "displayName": "Aston Villa" },
                  "participants": [
                    { "athlete": { "displayName": "Nicolas Jackson" } },
                    { "athlete": { "displayName": "Johan Manzambi" } }
                  ],
                  "text": "Goal! Aston Villa 1, Leeds United 0. Nicolas Jackson (Aston Villa). Assisted by Johan Manzambi."
                },
                {
                  "clock": { "displayValue": "28'" },
                  "type": { "text": "Own Goal" },
                  "scoringPlay": true,
                  "team": { "id": "362", "displayName": "Aston Villa" },
                  "participants": [
                    { "athlete": { "displayName": "Ilia Gruev" } }
                  ],
                  "text": "Own Goal by Ilia Gruev, Leeds United."
                },
                {
                  "clock": { "displayValue": "31'" },
                  "type": { "text": "Yellow Card" },
                  "scoringPlay": false,
                  "team": { "id": "362", "displayName": "Aston Villa" },
                  "participants": [
                    { "athlete": { "displayName": "Matty Cash" } }
                  ],
                  "text": "Matty Cash is shown the yellow card."
                }
              ],
              "boxscore": {
                "teams": [
                  {
                    "homeAway": "home",
                    "team": { "id": "362", "displayName": "Aston Villa" },
                    "statistics": [
                      { "name": "possessionPct", "displayValue": "58.9" },
                      { "name": "totalShots", "displayValue": "19" },
                      { "name": "shotsOnTarget", "displayValue": "6" }
                    ]
                  },
                  {
                    "homeAway": "away",
                    "team": { "id": "357", "displayName": "Leeds United" },
                    "statistics": [
                      { "name": "possessionPct", "displayValue": "41.1" },
                      { "name": "totalShots", "displayValue": "9" },
                      { "name": "shotsOnTarget", "displayValue": "4" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val summary = EspnMatchMatcher.parseSummary("401878737", sampleSummary)
        assertNotNull(summary)
        assertEquals(2, summary!!.homeScore)
        assertEquals(0, summary.awayScore)
        assertEquals("FT", summary.statusDetail)
        assertEquals(3, summary.events.size)

        val goal = summary.events[0]
        assertEquals(EspnEventKind.GOAL, goal.kind)
        assertEquals("16'", goal.minute)
        assertEquals("Nicolas Jackson", goal.playerName)
        assertEquals("Johan Manzambi", goal.assistName)
        assertTrue(goal.isHome)

        val ownGoal = summary.events[1]
        assertEquals(EspnEventKind.OWN_GOAL, ownGoal.kind)
        assertEquals("Ilia Gruev", ownGoal.playerName)
        assertNull(ownGoal.assistName)

        val card = summary.events[2]
        assertEquals(EspnEventKind.YELLOW_CARD, card.kind)
        assertEquals("Matty Cash", card.playerName)

        assertEquals(3, summary.stats.size)
        assertEquals("58.9%", summary.stats[0].homeValue)
        assertEquals("41.1%", summary.stats[0].awayValue)
    }
}
