package com.livematch.island.crests

import com.livematch.island.model.MatchPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeagueStandingsRepositoryTest {

    @Test
    fun `parses knockout cup scoreboard with Semifinale round, dark logo and no fake league ranks`() {
        val sampleJson = """
            {
              "leagues": [
                {
                  "name": "Spanish Supercopa",
                  "slug": "esp.super_cup",
                  "logos": [
                    { "href": "https://cdn.example.com/default.png", "rel": ["full", "default"] },
                    { "href": "https://cdn.example.com/dark.png", "rel": ["full", "dark"] }
                  ]
                }
              ],
              "events": [
                {
                  "id": "88001",
                  "competitions": [
                    {
                      "type": { "text": "Semifinal" },
                      "notes": [ { "headline": "Semifinal" } ],
                      "status": {
                        "clock": 3840.0,
                        "displayClock": "64'",
                        "type": { "state": "in", "name": "STATUS_SECOND_HALF" }
                      },
                      "competitors": [
                        {
                          "id": "86",
                          "homeAway": "home",
                          "score": "2",
                          "rank": 1,
                          "team": { "id": "86", "shortDisplayName": "Real Madrid", "color": "FFFFFF" }
                        },
                        {
                          "id": "83",
                          "homeAway": "away",
                          "score": "1",
                          "rank": 2,
                          "team": { "id": "83", "shortDisplayName": "Barcelona", "color": "A50044" }
                        }
                      ],
                      "details": []
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val league = SupportedLeague("esp.super_cup", "Supercoppa Spagnola", "#F59E0B", isKnockoutDefault = true)
        val candidates = LeagueStandingsRepository.parseLiveMatchesFromScoreboardJson(league, sampleJson)

        assertEquals(1, candidates.size)
        val c = candidates.first()
        assertEquals("88001", c.espnEventId)
        assertEquals("Supercoppa Spagnola", c.competitionName)
        assertEquals("Semifinale", c.matchdayOrRound)
        assertTrue(c.isKnockout)
        assertNull(c.homeRank)
        assertNull(c.awayRank)
        assertEquals("https://cdn.example.com/dark.png", c.competitionLogoUrl)
        assertEquals(MatchPeriod.SECOND_HALF, c.period)
        assertEquals(64, c.minute)
    }

    @Test
    fun `parses global all-scoreboard feed and detects knockout vs league properly`() {
        val sampleGlobal = """
            {
              "events": [
                {
                  "id": "99001",
                  "uid": "s:600~l:740~e:99001",
                  "season": { "slug": "2026-27-italian-serie-a" },
                  "competitions": [
                    {
                      "status": {
                        "clock": 1200.0,
                        "displayClock": "20'",
                        "type": { "state": "in", "name": "STATUS_FIRST_HALF" }
                      },
                      "competitors": [
                        {
                          "id": "110",
                          "homeAway": "home",
                          "score": "1",
                          "curatedRank": { "current": 1 },
                          "team": { "id": "110", "shortDisplayName": "Inter" }
                        },
                        {
                          "id": "103",
                          "homeAway": "away",
                          "score": "0",
                          "curatedRank": { "current": 4 },
                          "team": { "id": "103", "shortDisplayName": "Milan" }
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val candidates = LeagueStandingsRepository.parseLiveMatchesFromGlobalScoreboardJson(sampleGlobal)
        assertEquals(1, candidates.size)
        val c = candidates.first()
        assertEquals("ita.1", c.leagueCode)
        assertEquals("Serie A", c.competitionName)
        assertFalse(c.isKnockout)
        assertEquals(1, c.homeRank)
        assertEquals(4, c.awayRank)
        assertEquals("20'", c.minuteDisplay)
    }
}
