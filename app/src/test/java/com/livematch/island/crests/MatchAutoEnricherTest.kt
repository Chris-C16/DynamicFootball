package com.livematch.island.crests

import com.livematch.island.engine.DirettaNotificationParser
import com.livematch.island.engine.MatchClock
import com.livematch.island.engine.MatchStateRepository
import com.livematch.island.model.EventSide
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MatchAutoEnricherTest {

    @Before
    fun setup() {
        MatchStateRepository.resetForTests()
    }

    @Test
    fun `fuzzy matching matches aliases accurately while blocking Inter vs Inter Miami collision`() {
        assertTrue(MatchAutoEnricher.teamsMatchFuzzy("Inter", "Internazionale"))
        assertTrue(MatchAutoEnricher.teamsMatchFuzzy("Genoa", "Genoa"))
        assertTrue(MatchAutoEnricher.teamsMatchFuzzy("Betis", "Real Betis"))
        assertTrue(MatchAutoEnricher.teamsMatchFuzzy("Rayo", "Rayo Vallecano"))
        assertTrue(MatchAutoEnricher.teamsMatchFuzzy("A Coruña", "Deportivo La Coruña"))
        assertTrue(MatchAutoEnricher.teamsMatchFuzzy("A Coruna", "Deportivo"))
        assertTrue(MatchAutoEnricher.teamsMatchFuzzy("Barcellona", "Barcelona"))
        assertFalse(MatchAutoEnricher.teamsMatchFuzzy("Inter", "Inter Miami"))
    }

    @Test
    fun `auto-enriches Diretta match via ESPN candidate with real minute, ranks, competition and deduplicated scorer`() {
        val t0 = 20_000_000L
        val direttaGoal = DirettaNotificationParser.parseNotification(
            title = "Diretta",
            text = "Inter - Genoa ⚽ Gol! [1] - 0"
        ).first()
        val ingested = MatchStateRepository.ingestParsedUpdate(direttaGoal, nowMs = t0)
        assertEquals("LIVE", MatchClock.computeDisplay(ingested.match, t0).label)

        val espnCandidate = EspnLiveMatchCandidate(
            espnEventId = "espn_9911",
            leagueCode = "ita.1",
            competitionName = "Serie A",
            matchdayOrRound = "Giornata 14",
            competitionAccentHex = "#0EA5E9",
            homeTeam = "Internazionale",
            awayTeam = "Genoa",
            homeScore = 1,
            awayScore = 0,
            minuteDisplay = "54'",
            minute = 54,
            addedMinute = 0,
            period = MatchPeriod.SECOND_HALF,
            homeRank = 1,
            awayRank = 14,
            isKnockout = false,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            events = listOf(
                EspnLiveScorer(EventSide.HOME, "50'", 50, "Lautaro Martinez", isRedCard = false),
                EspnLiveScorer(EventSide.AWAY, "42'", 42, "Bani", isYellowCard = true)
            ),
            competitionLogoUrl = "https://cdn.example.com/seriea-dark.png"
        )

        val matched = MatchAutoEnricher.findMatchingCandidate("Inter", "Genoa", listOf(espnCandidate))
        assertNotNull(matched)

        val applied = MatchStateRepository.applyAutoEnrichment(ingested.match.id, matched!!, nowMs = t0 + 500L)
        assertTrue(applied)

        val enriched = MatchStateRepository.getActiveMatch()!!
        assertEquals("Serie A", enriched.competitionName)
        assertEquals("Giornata 14", enriched.matchdayOrRound)
        assertEquals(1, enriched.homeRank)
        assertEquals(14, enriched.awayRank)
        assertEquals(54, enriched.anchorMinute)
        assertEquals(MatchPeriod.SECOND_HALF, enriched.period)
        assertEquals("54'", MatchClock.computeDisplay(enriched, t0 + 500L).label)

        // Generic Diretta goal upgraded cleanly to Lautaro Martinez without duplication + yellow card added
        val goals = enriched.timeline.filter { it.type == MatchEventType.GOAL }
        assertEquals(1, goals.size)
        assertEquals("Lautaro Martinez", goals.first().description)
        assertEquals("50'", goals.first().minuteDisplay)

        val yellows = enriched.timeline.filter { it.type == MatchEventType.YELLOW_CARD }
        assertEquals(1, yellows.size)
        assertEquals(EventSide.AWAY, yellows.first().side)

        val sparseRefresh = espnCandidate.copy(
            leagueCode = "all",
            competitionName = "",
            matchdayOrRound = "",
            homeRank = null,
            awayRank = null,
            isKnockout = true
        )
        assertTrue(MatchStateRepository.applyAutoEnrichment(ingested.match.id, sparseRefresh, nowMs = t0 + 1000L))
        val refreshed = MatchStateRepository.getActiveMatch()!!
        assertEquals("Serie A", refreshed.competitionName)
        assertEquals("Giornata 14", refreshed.matchdayOrRound)
        assertEquals(1, refreshed.homeRank)
        assertEquals(14, refreshed.awayRank)
        assertEquals("ita.1", refreshed.scoreboardLeagueSlug)
    }

    @Test
    fun `parses Spanish Super Cup final knockout without fake ranks`() {
        val superCupJson = """
            {
              "leagues": [
                {
                  "name": "Spanish Supercopa",
                  "slug": "esp.super_cup",
                  "logos": [ { "href": "https://cdn.example.com/supercup-dark.png", "rel": ["dark"] } ]
                }
              ],
              "events": [
                {
                  "id": "sc_final_1",
                  "competitions": [
                    {
                      "type": { "text": "Final" },
                      "notes": [ { "headline": "Final" } ],
                      "status": { "clock": 4800.0, "displayClock": "80'", "type": { "state": "in", "name": "STATUS_SECOND_HALF" } },
                      "competitors": [
                        { "id": "86", "homeAway": "home", "score": "3", "rank": 1, "team": { "id": "86", "shortDisplayName": "Real Madrid" } },
                        { "id": "83", "homeAway": "away", "score": "2", "rank": 2, "team": { "id": "83", "shortDisplayName": "Barcelona" } }
                      ],
                      "details": []
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val superCupLeague = SupportedLeague("esp.super_cup", "Supercoppa Spagnola", "#F59E0B", isKnockoutDefault = true)
        val parsed = LeagueStandingsRepository.parseLiveMatchesFromScoreboardJson(superCupLeague, superCupJson)
        assertEquals(1, parsed.size)
        val match = parsed.first()
        assertEquals("Finale", match.matchdayOrRound)
        assertTrue(match.isKnockout)
        assertNull(match.homeRank)
        assertNull(match.awayRank)
    }
}
