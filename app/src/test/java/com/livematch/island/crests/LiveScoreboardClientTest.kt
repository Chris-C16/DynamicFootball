package com.livematch.island.crests

import com.livematch.island.model.MatchPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScoreboardClientTest {

    @Test
    fun `parses global all scoreboard with leagues, cups, supercups, dark logos, knockout flag and rounds`() {
        val sampleJson = """
            {
              "leagues": [
                {
                  "id": "12",
                  "slug": "ita.1",
                  "name": "Italian Serie A",
                  "shortName": "Serie A",
                  "isTournament": false,
                  "logos": [
                    { "href": "https://a.espncdn.com/i/leaguelogos/soccer/500/12.png", "rel": ["full", "default"] },
                    { "href": "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/12.png", "rel": ["full", "dark"] }
                  ]
                },
                {
                  "id": "2192",
                  "slug": "ita.coppa_italia",
                  "name": "Coppa Italia",
                  "shortName": "Coppa Italia",
                  "isTournament": true,
                  "logos": [
                    { "href": "https://a.espncdn.com/i/leaguelogos/soccer/500/2192.svg", "rel": ["full", "default"] },
                    { "href": "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2192.png", "rel": ["full", "dark"] }
                  ]
                },
                {
                  "id": "40",
                  "slug": "eng.fa",
                  "name": "English FA Cup",
                  "shortName": "FA Cup",
                  "isTournament": true
                }
              ],
              "events": [
                {
                  "id": "701",
                  "uid": "s:600~l:12~e:701",
                  "week": { "number": 14 },
                  "competitions": [
                    {
                      "status": {
                        "clock": 2700.0,
                        "displayClock": "HT",
                        "type": { "state": "in", "name": "STATUS_HALFTIME" }
                      },
                      "competitors": [
                        {
                          "id": "101",
                          "homeAway": "home",
                          "score": "1",
                          "curatedRank": { "current": 10 },
                          "team": { "id": "101", "shortDisplayName": "Torino" }
                        },
                        {
                          "id": "102",
                          "homeAway": "away",
                          "score": "2",
                          "curatedRank": { "current": 5 },
                          "team": { "id": "102", "shortDisplayName": "Lazio" }
                        }
                      ]
                    }
                  ]
                },
                {
                  "id": "702",
                  "uid": "s:600~l:2192~e:702",
                  "competitions": [
                    {
                      "type": { "text": "Quarterfinals" },
                      "status": {
                        "clock": 4500.0,
                        "displayClock": "75'",
                        "type": { "state": "in", "name": "STATUS_IN_PROGRESS" }
                      },
                      "competitors": [
                        {
                          "id": "201",
                          "homeAway": "home",
                          "score": "1",
                          "curatedRank": { "current": 1 },
                          "team": { "id": "201", "shortDisplayName": "Inter" }
                        },
                        {
                          "id": "202",
                          "homeAway": "away",
                          "score": "1",
                          "curatedRank": { "current": 4 },
                          "team": { "id": "202", "shortDisplayName": "Milan" }
                        }
                      ]
                    }
                  ]
                },
                {
                  "id": "703",
                  "uid": "s:600~l:40~e:703",
                  "competitions": [
                    {
                      "notes": [ { "headline": "Semifinals" } ],
                      "status": {
                        "clock": 5400.0,
                        "displayClock": "FT",
                        "type": { "state": "post", "name": "STATUS_FULL_TIME" }
                      },
                      "competitors": [
                        { "id": "301", "homeAway": "home", "score": "2", "team": { "id": "301", "shortDisplayName": "Arsenal" } },
                        { "id": "302", "homeAway": "away", "score": "1", "team": { "id": "302", "shortDisplayName": "Chelsea" } }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        // Finder excludes finished matches
        val liveOnly = LiveScoreboardClient.parseLiveMatchesFromGlobalScoreboardJson(sampleJson, includeFinal = false)
        assertEquals(2, liveOnly.size)

        val serieA = liveOnly[0]
        assertEquals("ita.1", serieA.leagueCode)
        assertEquals("Serie A", serieA.competitionName)
        assertEquals("Giornata 14", serieA.matchdayOrRound)
        assertFalse(serieA.isKnockout)
        assertEquals(10, serieA.homeRank)
        assertEquals(5, serieA.awayRank)
        assertEquals(MatchPeriod.HALF_TIME, serieA.period)
        assertEquals("https://a.espncdn.com/i/leaguelogos/soccer/500-dark/12.png", serieA.competitionLogoUrl)

        val coppa = liveOnly[1]
        assertEquals("ita.coppa_italia", coppa.leagueCode)
        assertEquals("Coppa Italia", coppa.competitionName)
        assertEquals("Quarti", coppa.matchdayOrRound)
        assertTrue(coppa.isKnockout)
        assertNull(coppa.homeRank)
        assertNull(coppa.awayRank)
        assertEquals("https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2192.png", coppa.competitionLogoUrl)

        // Single-event sync includes FINAL matches
        val withFinal = LiveScoreboardClient.parseLiveMatchesFromGlobalScoreboardJson(sampleJson, includeFinal = true)
        assertEquals(3, withFinal.size)
        val faCupFt = withFinal[2]
        assertEquals("eng.fa", faCupFt.leagueCode)
        assertEquals("FA Cup", faCupFt.competitionName)
        assertEquals("Semifinale", faCupFt.matchdayOrRound)
        assertEquals(MatchPeriod.FULL_TIME, faCupFt.period)
        assertTrue(faCupFt.isKnockout)
    }

    @Test
    fun `parses standings ranks and infers Giornata X from gamesPlayed`() {
        val standingsRaw = """
            {
              "children": [
                {
                  "standings": {
                    "entries": [
                      {
                        "team": { "displayName": "Inter Milan", "shortDisplayName": "Inter" },
                        "stats": [
                          { "name": "rank", "value": 1 },
                          { "name": "gamesPlayed", "value": 13 }
                        ]
                      },
                      {
                        "team": { "displayName": "Torino FC", "shortDisplayName": "Torino" },
                        "stats": [
                          { "name": "rank", "value": 10 },
                          { "name": "gamesPlayed", "value": 13 }
                        ]
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val snapshot = LeagueStandingsRepository.parseStandingsSnapshot(standingsRaw)
        assertEquals(13, snapshot.maxGamesPlayed)
        val inter = snapshot.findTeam("Inter")
        val torino = snapshot.findTeam("Torino")
        assertEquals(1, inter?.rank)
        assertEquals(10, torino?.rank)
        assertEquals("Giornata 14", snapshot.inferMatchdayLabel(inter?.gamesPlayed, torino?.gamesPlayed))
    }

    @Test
    fun `localizes knockout rounds accurately`() {
        assertEquals("Ottavi", LiveScoreboardClient.translateRoundLabel("Round of 16"))
        assertEquals("Quarti", LiveScoreboardClient.translateRoundLabel("Quarter-finals"))
        assertEquals("Semifinale", LiveScoreboardClient.translateRoundLabel("Semifinal"))
        assertEquals("Finale", LiveScoreboardClient.translateRoundLabel("Final"))
    }
}
