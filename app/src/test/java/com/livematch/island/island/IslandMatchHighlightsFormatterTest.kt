package com.livematch.island.island

import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandMatchHighlightsFormatterTest {

    @Test
    fun `groups home and away scorers and red cards in chronological match order`() {
        val now = 1_000_000L
        // LiveMatch timeline is stored newest-first
        val timelineNewestFirst = listOf(
            MatchEvent("4", MatchEventType.RED_CARD, EventSide.AWAY, "74'", "Espulsione Theo Hernandez (Milan)", now + 4),
            MatchEvent("3", MatchEventType.GOAL, EventSide.HOME, "61'", "Yamal", now + 3),
            MatchEvent("2", MatchEventType.GOAL, EventSide.AWAY, "41'", "Bellingham", now + 2),
            MatchEvent("1", MatchEventType.GOAL, EventSide.HOME, "23'", "Pedri", now + 1),
            MatchEvent("0", MatchEventType.YELLOW_CARD, EventSide.HOME, "12'", "Ammonito Gavi", now)
        )
        val match = LiveMatch(
            id = "barcelona__vs__real_madrid",
            homeTeam = "Barcellona",
            awayTeam = "Real Madrid",
            homeCode = "BAR",
            awayCode = "RMA",
            homeScore = 2,
            awayScore = 1,
            period = MatchPeriod.SECOND_HALF,
            anchorMinute = 75,
            anchorAddedMinute = 0,
            anchorTimestampMs = now,
            hasExplicitMinute = true,
            timeline = timelineNewestFirst
        )

        val summary = IslandMatchHighlightsFormatter.formatTeamHighlights(match)
        assertTrue(summary.hasAnyHighlights)
        assertEquals("⚽ 23' Pedri • 61' Yamal", summary.homeText)
        assertEquals("⚽ 41' Bellingham\n🟥 74' Theo Hernandez", summary.awayText)
    }

    @Test
    fun `returns empty highlights for 0-0 matches without goals or red cards`() {
        val now = 2_000_000L
        val match = LiveMatch(
            id = "frosinone__vs__parma",
            homeTeam = "Frosinone",
            awayTeam = "Parma",
            homeCode = "FRO",
            awayCode = "PAR",
            homeScore = 0,
            awayScore = 0,
            period = MatchPeriod.FIRST_HALF,
            anchorMinute = 8,
            anchorAddedMinute = 0,
            anchorTimestampMs = now,
            hasExplicitMinute = true,
            timeline = listOf(
                MatchEvent("1", MatchEventType.YELLOW_CARD, EventSide.HOME, "6'", "Ammonito Marchizza", now)
            )
        )
        val summary = IslandMatchHighlightsFormatter.formatTeamHighlights(match)
        assertFalse(summary.hasAnyHighlights)
        assertEquals("", summary.homeText)
        assertEquals("", summary.awayText)
    }
}
