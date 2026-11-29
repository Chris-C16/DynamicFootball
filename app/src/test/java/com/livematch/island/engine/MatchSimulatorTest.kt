package com.livematch.island.engine

import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MatchSimulatorTest {

    @Before
    fun setUp() {
        MatchStateRepository.resetForTests()
    }

    private fun fire(
        type: MatchEventType,
        config: SimulatorConfig,
        side: EventSide = EventSide.HOME,
        nowMs: Long
    ): LiveMatch {
        val current = if (type == MatchEventType.KICKOFF) null else MatchStateRepository.getActiveMatch()
        val payload = MatchSimulator.buildEventPayload(
            eventType = type,
            current = current,
            config = config,
            targetSide = side,
            nowMs = nowMs
        )
        val results = MatchSimulator.ingestSimulatedPayload(
            payload = payload,
            config = config,
            nowMs = nowMs,
            goalHighlightDurationMs = 6_000L
        )
        assertTrue("Expected non-empty ingest result for $type", results.isNotEmpty())
        return results.last().match
    }

    @Test
    fun full13EventPipelineEmitsCoherentEventsThroughRealEngine() {
        val config = SimulatorConfig(
            homeTeam = "Inter",
            awayTeam = "Milan",
            competitionName = "Serie A",
            matchdayOrRound = "Giornata 14",
            homeRank = 1,
            awayRank = 4,
            leagueSlug = "ita.1"
        )
        var t = 1_700_000_000_000L

        // 1. Kickoff
        val kickoff = fire(MatchEventType.KICKOFF, config, EventSide.NEUTRAL, t)
        assertEquals(0, kickoff.homeScore)
        assertEquals(0, kickoff.awayScore)
        assertEquals(MatchPeriod.FIRST_HALF, kickoff.period)
        assertEquals("ita.1", kickoff.scoreboardLeagueSlug)

        // 2. Goal Home
        t += 10_000L
        val goalHome = fire(MatchEventType.GOAL, config, EventSide.HOME, t)
        assertEquals(1, goalHome.homeScore)
        assertEquals(0, goalHome.awayScore)
        assertEquals(MatchEventType.GOAL, goalHome.latestEvent()?.type)
        assertEquals(EventSide.HOME, goalHome.latestEvent()?.side)
        assertEquals(MatchEventType.GOAL, goalHome.activeAlertAt(t)?.type)

        // 3. Penalty Awarded (Away)
        t += 10_000L
        val penAwarded = fire(MatchEventType.PENALTY_AWARDED, config, EventSide.AWAY, t)
        assertEquals(MatchEventType.PENALTY_AWARDED, penAwarded.latestEvent()?.type)
        assertEquals(EventSide.AWAY, penAwarded.latestEvent()?.side)

        // 4. Penalty Scored (Away) -> 1-1
        t += 10_000L
        val penScored = fire(MatchEventType.PENALTY_SCORED, config, EventSide.AWAY, t)
        assertEquals(1, penScored.homeScore)
        assertEquals(1, penScored.awayScore)
        assertEquals(MatchEventType.PENALTY_SCORED, penScored.latestEvent()?.type)
        assertEquals(EventSide.AWAY, penScored.latestEvent()?.side)

        // 5. Penalty Missed (Home) -> stays 1-1
        t += 10_000L
        val penMissed = fire(MatchEventType.PENALTY_MISSED, config, EventSide.HOME, t)
        assertEquals(1, penMissed.homeScore)
        assertEquals(1, penMissed.awayScore)
        assertEquals(MatchEventType.PENALTY_MISSED, penMissed.latestEvent()?.type)
        assertEquals(EventSide.HOME, penMissed.latestEvent()?.side)

        // 6. Yellow Card (Home)
        t += 10_000L
        val yellow = fire(MatchEventType.YELLOW_CARD, config, EventSide.HOME, t)
        assertEquals(MatchEventType.YELLOW_CARD, yellow.latestEvent()?.type)
        assertEquals(EventSide.HOME, yellow.latestEvent()?.side)

        // 7. Double Yellow (Away)
        t += 10_000L
        val doubleYellow = fire(MatchEventType.DOUBLE_YELLOW, config, EventSide.AWAY, t)
        assertEquals(MatchEventType.DOUBLE_YELLOW, doubleYellow.latestEvent()?.type)
        assertEquals(EventSide.AWAY, doubleYellow.latestEvent()?.side)

        // 8. Red Card (Home)
        t += 10_000L
        val red = fire(MatchEventType.RED_CARD, config, EventSide.HOME, t)
        assertEquals(MatchEventType.RED_CARD, red.latestEvent()?.type)
        assertEquals(EventSide.HOME, red.latestEvent()?.side)

        // 9. VAR Check (Away)
        t += 10_000L
        val varCheck = fire(MatchEventType.VAR_CHECK, config, EventSide.AWAY, t)
        assertEquals(MatchEventType.VAR_CHECK, varCheck.latestEvent()?.type)
        assertEquals(EventSide.AWAY, varCheck.latestEvent()?.side)

        // 10. Goal Away (1-2) then Goal Disallowed by VAR -> back to 1-1
        t += 10_000L
        val goalAway = fire(MatchEventType.GOAL, config, EventSide.AWAY, t)
        assertEquals(2, goalAway.awayScore)
        t += 10_000L
        val disallowed = fire(MatchEventType.VAR_DISALLOWED, config, EventSide.AWAY, t)
        assertEquals(1, disallowed.homeScore)
        assertEquals(1, disallowed.awayScore)
        assertEquals(MatchEventType.VAR_DISALLOWED, disallowed.latestEvent()?.type)
        assertEquals(EventSide.AWAY, disallowed.latestEvent()?.side)

        // 11. Substitution (Home)
        t += 10_000L
        val sub = fire(MatchEventType.SUBSTITUTION, config, EventSide.HOME, t)
        assertEquals(MatchEventType.SUBSTITUTION, sub.latestEvent()?.type)
        assertEquals(EventSide.HOME, sub.latestEvent()?.side)

        // 12. Half Time -> Second Half
        t += 10_000L
        val ht = fire(MatchEventType.HALFTIME, config, EventSide.NEUTRAL, t)
        assertEquals(MatchPeriod.HALF_TIME, ht.period)
        assertEquals(MatchEventType.HALFTIME, ht.latestEvent()?.type)

        t += 10_000L
        val secondHalf = fire(MatchEventType.SECOND_HALF, config, EventSide.NEUTRAL, t)
        assertEquals(MatchPeriod.SECOND_HALF, secondHalf.period)
        assertEquals(46, secondHalf.anchorMinute)

        // 13. Full Time
        t += 10_000L
        val ft = fire(MatchEventType.FULLTIME, config, EventSide.NEUTRAL, t)
        assertEquals(MatchPeriod.FULL_TIME, ft.period)
        assertEquals(MatchEventType.FULLTIME, ft.latestEvent()?.type)
        assertNotNull(ft.fullTimeReachedAtMs)
    }

    @Test
    fun simulatedMinutesAdvanceMonotonicallyAcrossEvents() {
        val config = SimulatorConfig(
            homeTeam = "Real Madrid",
            awayTeam = "Barcellona",
            competitionName = "La Liga",
            matchdayOrRound = "Giornata 15",
            leagueSlug = "esp.1"
        )
        var t = 1_700_000_000_000L

        val m1 = fire(MatchEventType.KICKOFF, config, EventSide.NEUTRAL, t)
        t += 10_000L
        val m2 = fire(MatchEventType.GOAL, config, EventSide.HOME, t)
        t += 10_000L
        val m3 = fire(MatchEventType.YELLOW_CARD, config, EventSide.AWAY, t)
        t += 10_000L
        val m4 = fire(MatchEventType.RED_CARD, config, EventSide.HOME, t)
        t += 10_000L
        val m5 = fire(MatchEventType.SUBSTITUTION, config, EventSide.AWAY, t)

        assertTrue("Expected strictly increasing minutes: ${m1.anchorMinute}, ${m2.anchorMinute}, ${m3.anchorMinute}, ${m4.anchorMinute}, ${m5.anchorMinute}",
            m1.anchorMinute < m2.anchorMinute &&
                m2.anchorMinute < m3.anchorMinute &&
                m3.anchorMinute < m4.anchorMinute &&
                m4.anchorMinute < m5.anchorMinute
        )
    }

    @Test
    fun competitionMetadataPropagatesOfficialSlugsAndKnockoutFlag() {
        val ucl = SimulatorConfig(
            homeTeam = "Real Madrid",
            awayTeam = "Manchester City",
            competitionName = "Champions League",
            matchdayOrRound = "Giornata 5",
            leagueSlug = "uefa.champions"
        )
        val uclMatch = fire(MatchEventType.KICKOFF, ucl, EventSide.NEUTRAL, 1_700_000_000_000L)
        assertEquals("uefa.champions", uclMatch.scoreboardLeagueSlug)
        assertFalse(uclMatch.isKnockout)

        val cup = SimulatorConfig(
            homeTeam = "Inter",
            awayTeam = "Juventus",
            competitionName = "Coppa Italia",
            matchdayOrRound = "Ottavi",
            leagueSlug = "ita.coppa_italia"
        )
        val cupMatch = fire(MatchEventType.KICKOFF, cup, EventSide.NEUTRAL, 1_700_000_010_000L)
        assertEquals("ita.coppa_italia", cupMatch.scoreboardLeagueSlug)
        assertTrue(cupMatch.isKnockout)
        assertEquals(null, cupMatch.homeRank)
        assertEquals(null, cupMatch.awayRank)
    }
}