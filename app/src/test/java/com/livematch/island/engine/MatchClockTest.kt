package com.livematch.island.engine

import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchClockTest {

    private fun baseMatch(
        period: MatchPeriod,
        anchorMinute: Int,
        addedMinute: Int = 0,
        anchorTimestampMs: Long = 1_000_000L
    ): LiveMatch {
        return LiveMatch(
            id = "inter__vs__milan",
            homeTeam = "Inter",
            awayTeam = "Milan",
            homeCode = "INT",
            awayCode = "MIL",
            homeScore = 1,
            awayScore = 0,
            period = period,
            anchorMinute = anchorMinute,
            anchorAddedMinute = addedMinute,
            anchorTimestampMs = anchorTimestampMs,
            hasExplicitMinute = true
        )
    }

    @Test
    fun `ticks locally from 1st minute up to 45 and transitions to stoppage`() {
        val t0 = 1_000_000L
        val m = baseMatch(MatchPeriod.FIRST_HALF, anchorMinute = 1, anchorTimestampMs = t0)

        assertEquals("1'", MatchClock.computeDisplay(m, t0).label)
        assertEquals("24'", MatchClock.computeDisplay(m, t0 + 24 * 60_000L).label)
        assertEquals("44'", MatchClock.computeDisplay(m, t0 + 44 * 60_000L).label)
        assertEquals("45+1'", MatchClock.computeDisplay(m, t0 + 46 * 60_000L).label)
        assertTrue(MatchClock.computeDisplay(m, t0).isTicking)
    }

    @Test
    fun `pauses cleanly at half-time and resumes at 46 in second half`() {
        val t0 = 2_000_000L
        val ht = baseMatch(MatchPeriod.HALF_TIME, anchorMinute = 45, anchorTimestampMs = t0)
        val htDisplay = MatchClock.computeDisplay(ht, t0 + 15 * 60_000L)
        assertEquals("HT", htDisplay.label)
        assertFalse(htDisplay.isTicking)

        val secondHalf = baseMatch(MatchPeriod.SECOND_HALF, anchorMinute = 46, anchorTimestampMs = t0 + 15 * 60_000L)
        assertEquals("46'", MatchClock.computeDisplay(secondHalf, t0 + 15 * 60_000L).label)
        assertEquals("73'", MatchClock.computeDisplay(secondHalf, t0 + 43 * 60_000L).label)
        assertEquals("90+2'", MatchClock.computeDisplay(secondHalf, t0 + 62 * 60_000L).label)
    }

    @Test
    fun `handles extra time, penalties, and full-time stops`() {
        val t0 = 3_000_000L
        val et = baseMatch(MatchPeriod.EXTRA_TIME, anchorMinute = 91, anchorTimestampMs = t0)
        assertEquals("104'", MatchClock.computeDisplay(et, t0 + 14 * 60_000L).label)

        val pen = baseMatch(MatchPeriod.PENALTIES, anchorMinute = 120, anchorTimestampMs = t0)
        val penDisplay = MatchClock.computeDisplay(pen, t0)
        assertEquals("RIG", penDisplay.label)
        assertFalse(penDisplay.isTicking)

        val ft = baseMatch(MatchPeriod.FULL_TIME, anchorMinute = 90, anchorTimestampMs = t0)
        val ftDisplay = MatchClock.computeDisplay(ft, t0 + 10 * 60_000L)
        assertEquals("FT", ftDisplay.label)
        assertFalse(ftDisplay.isTicking)
    }

    @Test
    fun `caps local stoppage time at +5 first half and +7 second half and never reaches 45+12`() {
        val t0 = 4_000_000L
        val firstHalf = baseMatch(MatchPeriod.FIRST_HALF, anchorMinute = 1, anchorTimestampMs = t0)

        // +56 min elapsed (= 57') -> capped at 45+5', NEVER 45+12'
        val stalledFirstHalf = MatchClock.computeDisplay(firstHalf, t0 + 56L * 60_000L)
        assertEquals("45+5'", stalledFirstHalf.label)
        assertEquals(5, stalledFirstHalf.addedMinute)
        assertFalse(stalledFirstHalf.isTicking)

        // Hours later -> still capped at 45+5'
        val zombieHoursLater = MatchClock.computeDisplay(firstHalf, t0 + 300L * 60_000L)
        assertEquals("45+5'", zombieHoursLater.label)
        assertFalse(zombieHoursLater.isTicking)

        // 2nd half local stoppage capped at 90+7'
        val secondHalf = baseMatch(MatchPeriod.SECOND_HALF, anchorMinute = 46, anchorTimestampMs = t0)
        val stalledSecondHalf = MatchClock.computeDisplay(secondHalf, t0 + 60L * 60_000L)
        assertEquals("90+7'", stalledSecondHalf.label)
        assertEquals(7, stalledSecondHalf.addedMinute)
        assertFalse(stalledSecondHalf.isTicking)
    }

    @Test
    fun `displays LIVE when match enters without explicit minute and never falls back to 1`() {
        val t0 = 5_000_000L
        val unknownMinute = LiveMatch(
            id = "inter__vs__genoa",
            homeTeam = "Inter",
            awayTeam = "Genoa",
            homeCode = "INT",
            awayCode = "GEN",
            homeScore = 1,
            awayScore = 0,
            period = MatchPeriod.FIRST_HALF,
            anchorMinute = 0,
            anchorAddedMinute = 0,
            anchorTimestampMs = t0,
            hasExplicitMinute = false
        )
        assertEquals("LIVE", MatchClock.computeDisplay(unknownMinute, t0).label)
        assertEquals("LIVE", MatchClock.computeDisplay(unknownMinute, t0 + 5 * 60_000L).label)
    }

    @Test
    fun `never displays 91 in second half regular stoppage time and formats 90+X cleanly`() {
        val t0 = 5_000_000L
        val m91 = baseMatch(MatchPeriod.SECOND_HALF, anchorMinute = 91, addedMinute = 0, anchorTimestampMs = t0)
        assertEquals("90+1'", MatchClock.computeDisplay(m91, t0).label)
        assertEquals("90+1'", MatchClock.formatMinuteLabel(91, 0, MatchPeriod.SECOND_HALF))
        assertEquals("90+4'", MatchClock.formatMinuteLabel(94, 0, MatchPeriod.SECOND_HALF))
        assertEquals("45+2'", MatchClock.formatMinuteLabel(47, 0, MatchPeriod.FIRST_HALF))
    }

    @Test
    fun `conservative anchor offset prevents a minute from changing 38 seconds early`() {
        val t0 = 6_000_000L
        val m = baseMatch(MatchPeriod.SECOND_HALF, anchorMinute = 72, anchorTimestampMs = t0)

        assertEquals("72'", MatchClock.computeDisplay(m, t0 + 60_000L).label)
        assertEquals("73'", MatchClock.computeDisplay(m, t0 + 98_000L).label)
    }
}
