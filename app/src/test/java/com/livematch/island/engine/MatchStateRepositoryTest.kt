package com.livematch.island.engine

import com.livematch.island.crests.EspnLiveMatchCandidate
import com.livematch.island.crests.EspnLiveScorer
import com.livematch.island.island.MatchIslandPayloadBuilder
import com.livematch.island.model.EventSide
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.RawNotificationLogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MatchStateRepositoryTest {

    @Before
    fun setup() {
        MatchStateRepository.resetForTests()
    }

    @Test
    fun `enriches goal within 90s with scorer without duplicating event or re-triggering highlight`() {
        val t0 = 1_000_000L
        val kickoff = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan",
            text = "1' Calcio d'inizio"
        ).first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0)

        // Stage 1: instant goal notification without scorer
        val goalNoScorer = DirettaNotificationParser.parseNotification(
            title = "GOL! Inter 1 - 0 Milan",
            text = "68'",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val res1 = MatchStateRepository.ingestParsedUpdate(goalNoScorer, nowMs = t0 + 10_000L, goalHighlightDurationMs = 6000L)
        assertTrue(res1.changed)
        assertTrue(res1.goalHighlightTriggered)
        assertEquals(2, res1.match.timeline.size)

        // Stage 2: enrichment 12s later (same score 1-0, now includes scorer)
        val goalWithScorer = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 1:0",
            text = "⚽ 68' Lautaro Martinez",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val res2 = MatchStateRepository.ingestParsedUpdate(goalWithScorer, nowMs = t0 + 22_000L, goalHighlightDurationMs = 6000L)
        assertTrue(res2.changed)
        assertTrue(res2.isEnrichmentOnly)
        assertFalse(res2.goalHighlightTriggered)
        assertEquals(2, res2.match.timeline.size) // NO duplicate event added!
        assertEquals(MatchEventType.GOAL, res2.match.timeline.first().type)
        assertTrue(res2.match.timeline.first().description.contains("Lautaro Martinez"))
    }

    @Test
    fun `VAR disallowed cancels goal highlight and reduces score`() {
        val t0 = 2_000_000L
        val goal = DirettaNotificationParser.parseNotification(
            title = "GOL! Inter 2 - 1 Milan",
            text = "70' Thuram"
        ).first()
        val goalRes = MatchStateRepository.ingestParsedUpdate(goal, nowMs = t0, goalHighlightDurationMs = 6000L)
        assertTrue(goalRes.match.isGoalHighlightActive(t0 + 1000L))

        val varUpdate = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 1:1",
            text = "❌ 71' Gol annullato (VAR)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val varRes = MatchStateRepository.ingestParsedUpdate(varUpdate, nowMs = t0 + 2000L)

        assertEquals(1, varRes.match.homeScore)
        assertEquals(1, varRes.match.awayScore)
        assertNull(varRes.match.goalHighlightSide)
        assertFalse(varRes.match.isGoalHighlightActive(t0 + 2500L))
        assertEquals(MatchEventType.VAR_DISALLOWED, varRes.match.timeline.first().type)
    }

    @Test
    fun `manages multiple matches and cycles active match cleanly`() {
        val t0 = 3_000_000L
        val m1 = DirettaNotificationParser.parseNotification("Inter 1 - 0 Milan", "22' Gol!").first()
        val m2 = DirettaNotificationParser.parseNotification("Real Madrid 2 - 1 Barcellona", "41' Gol!").first()

        MatchStateRepository.ingestParsedUpdate(m1, nowMs = t0)
        MatchStateRepository.ingestParsedUpdate(m2, nowMs = t0 + 1000L)

        val all = MatchStateRepository.getSnapshotMatches()
        assertEquals(2, all.size)

        val firstActive = MatchStateRepository.getActiveMatch()
        assertNotNull(firstActive)

        val cycled = MatchStateRepository.cycleActiveMatch()
        assertNotNull(cycled)
        assertTrue(cycled!!.id != firstActive!!.id)

        val cycledBack = MatchStateRepository.cycleActiveMatch()
        assertEquals(firstActive.id, cycledBack?.id)
    }

    @Test
    fun `aliases resolve to the same live match`() {
        val t0 = 4_000_000L
        val u1 = DirettaNotificationParser.parseNotification("Inter - Milan", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(u1, nowMs = t0)

        val u2 = DirettaNotificationParser.parseNotification(
            title = "Inter Milan 1 - 0 AC Milan",
            text = "33' Gol! Barella",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        MatchStateRepository.ingestParsedUpdate(u2, nowMs = t0 + 5000L)

        assertEquals(1, MatchStateRepository.getSnapshotMatches().size)
        assertEquals(1, MatchStateRepository.getSnapshotMatches().first().homeScore)
    }

    @Test
    fun `full-time matches expire after 5 minutes retention`() {
        val t0 = 5_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Inter - Milan", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0 - 95 * 60_000L)

        val ft = DirettaNotificationParser.parseNotification(
            title = "Inter 2 - 1 Milan",
            text = "FT • Fine partita",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        MatchStateRepository.ingestParsedUpdate(ft, nowMs = t0)

        val earlyCleanup = MatchStateRepository.cleanupExpiredFullTimeMatches(t0 + 299_000L)
        assertTrue(earlyCleanup.isEmpty())
        assertEquals(1, MatchStateRepository.getSnapshotMatches().size)

        val expiredCleanup = MatchStateRepository.cleanupExpiredFullTimeMatches(t0 + 300_000L)
        assertEquals(1, expiredCleanup.size)
        assertTrue(MatchStateRepository.getSnapshotMatches().isEmpty())
    }

    @Test
    fun `serializes and deserializes state snapshot including competition and ranks cleanly`() {
        val t0 = 6_000_000L
        val u1 = DirettaNotificationParser.parseNotification(
            title = "Roma 2 - 0 Lazio",
            text = "55' Gol! Pellegrini",
            subText = "Serie A • Giornata 14"
        ).first()
        val res = MatchStateRepository.ingestParsedUpdate(u1, nowMs = t0)
        MatchStateRepository.updateMatchLeagueMetadata(
            matchId = res.match.id,
            competitionName = "Serie A",
            matchdayOrRound = "Giornata 14",
            competitionAccentHex = "#0EA5E9",
            homeRank = 6,
            awayRank = 5,
            isKnockout = false
        )

        val json = MatchStateRepository.serializeToJson(
            MatchStateRepository.getSnapshotMatches(),
            MatchStateRepository.activeMatchId.value
        )
        val (restored, activeId) = MatchStateRepository.deserializeFromJson(json)
        assertEquals(1, restored.size)
        assertEquals(activeId, restored.first().id)
        assertEquals("Roma", restored.first().homeTeam)
        assertEquals(2, restored.first().homeScore)
        assertEquals(MatchPeriod.SECOND_HALF, restored.first().period)
        assertEquals(EventSide.HOME, restored.first().timeline.first().side)
        assertEquals("Serie A", restored.first().competitionName)
        assertEquals("Giornata 14", restored.first().matchdayOrRound)
        assertEquals(6, restored.first().homeRank)
        assertEquals(5, restored.first().awayRank)
    }

    @Test
    fun `promotes newly arrived live match and advances simulator clock cleanly`() {
        val t0 = 7_000_000L
        val first = DirettaNotificationParser.parseNotification("Arsenal 1 - 0 Chelsea", "15' Gol!").first()
        val second = DirettaNotificationParser.parseNotification("Inter 0 - 1 Milan", "22' Gol! Leao").first()

        MatchStateRepository.ingestParsedUpdate(first, nowMs = t0)
        val secondIngest = MatchStateRepository.ingestParsedUpdate(second, nowMs = t0 + 2000L)

        assertEquals(secondIngest.match.id, MatchStateRepository.getActiveMatch()?.id)

        val advanced = MatchStateRepository.advanceMatchClockForSimulation(secondIngest.match.id, 5, nowMs = t0 + 3000L)
        assertEquals(27, advanced?.anchorMinute)
    }

    @Test
    fun `clears active goal highlight when subsequent yellow card event arrives`() {
        val t0 = 8_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Napoli 0 - 0 Milan", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0)

        val goal = DirettaNotificationParser.parseNotification(
            title = "GOL! Napoli 2 - 1 Milan",
            text = "74' Osimhen",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val goalRes = MatchStateRepository.ingestParsedUpdate(goal, nowMs = t0 + 10_000L, goalHighlightDurationMs = 6000L)
        assertTrue(goalRes.match.isGoalHighlightActive(t0 + 11_000L))

        val yellowWithin6s = DirettaNotificationParser.parseNotification(
            title = "Napoli 2 - 1 Milan",
            text = "🟨 74' Ammonizione Barella (Milan)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val cardRes = MatchStateRepository.ingestParsedUpdate(yellowWithin6s, nowMs = t0 + 11_000L, goalHighlightDurationMs = 6000L)
        assertFalse(cardRes.match.isGoalHighlightActive(t0 + 11_500L))
        assertEquals(null, cardRes.match.goalHighlightSide)
        assertEquals(0L, cardRes.match.goalHighlightUntilMs)
    }

    @Test
    fun `Caso C Voto + Finale updates score and closes match as FULLTIME without triggering GOAL`() {
        val t0 = 9_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Columbus Crew - Inter Miami", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0)

        val finaleWithScore = DirettaNotificationParser.parseNotification(
            title = "Columbus Crew - Inter Miami",
            text = "Voto 6.5 ★ Messi L. Finale. [1-0]",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()

        val ftRes = MatchStateRepository.ingestParsedUpdate(finaleWithScore, nowMs = t0 + 95 * 60_000L)
        assertEquals(1, ftRes.match.homeScore)
        assertEquals(0, ftRes.match.awayScore)
        assertEquals(MatchPeriod.FULL_TIME, ftRes.match.period)
        assertEquals(MatchEventType.FULLTIME, ftRes.match.timeline.first().type)
        assertEquals("FT • Risultato finale", ftRes.match.latestEventSummary())
        assertFalse(ftRes.goalHighlightTriggered)
        assertNull(ftRes.match.goalHighlightSide)
        assertNotNull(ftRes.match.finishedAtMs)

        assertTrue(MatchStateRepository.cleanupExpiredMatches(t0 + 95 * 60_000L + 299_000L).isEmpty())
        assertEquals(1, MatchStateRepository.cleanupExpiredMatches(t0 + 95 * 60_000L + 300_000L).size)
        assertTrue(MatchStateRepository.getSnapshotMatches().isEmpty())
    }

    @Test
    fun `zombie protection removes match after 135m inactivity or 165m total lifetime`() {
        val t0 = 10_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Inter - Milan", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0)

        // Still active at 134m without updates
        assertTrue(MatchStateRepository.cleanupExpiredMatches(t0 + 134L * 60_000L).isEmpty())
        // Expired at 135m inactivity
        val expiredInactive = MatchStateRepository.cleanupExpiredMatches(t0 + 135L * 60_000L)
        assertEquals(1, expiredInactive.size)
        assertTrue(MatchStateRepository.getSnapshotMatches().isEmpty())

        // Even if updated periodically, exceeding 165m from startedAtMs expires the zombie match
        val kickoff2 = DirettaNotificationParser.parseNotification("Roma - Lazio", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff2, nowMs = t0)
        val ht = DirettaNotificationParser.parseNotification(
            title = "Roma 1 - 0 Lazio",
            text = "46' Inizio 2° tempo",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        MatchStateRepository.ingestParsedUpdate(ht, nowMs = t0 + 60L * 60_000L)

        assertTrue(MatchStateRepository.cleanupExpiredMatches(t0 + 164L * 60_000L).isEmpty())
        val expiredLifetime = MatchStateRepository.cleanupExpiredMatches(t0 + 165L * 60_000L)
        assertEquals(1, expiredLifetime.size)
        assertTrue(MatchStateRepository.getSnapshotMatches().isEmpty())
    }

    @Test
    fun `syncs event timeline minute with stoppage time clock instead of stale 45`() {
        val t0 = 11_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Inter - Milan", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0)

        // 46 minutes later -> clock displays 45+2'
        val lateYellow = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "🟨 Ammonizione Barella (Inter)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val res = MatchStateRepository.ingestParsedUpdate(lateYellow, nowMs = t0 + 46L * 60_000L)
        assertEquals("45+1'", res.match.timeline.first().minuteDisplay)
    }

    @Test
    fun `separates Demo from Real matches and never leaks fake league or rank metadata`() {
        val t0 = 12_000_000L
        val demoGoal = DirettaNotificationParser.parseNotification("GOL! Inter 2 - 1 Milan", "68' Lautaro").first()
        val demoRes = MatchStateRepository.ingestParsedUpdate(demoGoal, nowMs = t0, isDemo = true)
        MatchStateRepository.updateMatchLeagueMetadata(
            matchId = demoRes.match.id,
            competitionName = "Serie A",
            matchdayOrRound = "Giornata 14",
            competitionAccentHex = "#0EA5E9",
            homeRank = 1,
            awayRank = 4,
            isKnockout = false
        )
        assertTrue(MatchStateRepository.getActiveMatch()?.isDemo == true)

        // Real match arrives with same teams: must clear demo match and start clean 0-0 with no fake league/rank
        val realKickoff = DirettaNotificationParser.parseNotification("Inter - Milan", "1' Calcio d'inizio").first()
        val realRes = MatchStateRepository.ingestParsedUpdate(realKickoff, nowMs = t0 + 5000L, isDemo = false)
        assertFalse(realRes.match.isDemo)
        assertEquals(0, realRes.match.homeScore)
        assertEquals(0, realRes.match.awayScore)
        assertEquals("", realRes.match.competitionName)
        assertEquals(null, realRes.match.homeRank)
        assertEquals(null, realRes.match.awayRank)
        assertEquals(1, MatchStateRepository.getSnapshotMatches().size)
    }

    @Test
    fun `populates PillEventAlert for card, sub, VAR, added time, fulltime and clears properly`() {
        val t0 = 13_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Inter - Milan", "1' Calcio d'inizio").first()
        val res0 = MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0, isDemo = true)

        val yellow = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "🟨 22' Ammonizione Barella (Inter)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val yellowRes = MatchStateRepository.ingestParsedUpdate(yellow, nowMs = t0 + 1000L, isDemo = true)
        assertEquals("GIALLO", yellowRes.match.activeAlertAt(t0 + 1500L)?.label)
        assertEquals("#FACC15", yellowRes.match.activeAlertAt(t0 + 1500L)?.colorHex)
        assertEquals(MatchEventType.YELLOW_CARD, yellowRes.match.activeAlertAt(t0 + 1500L)?.type)
        assertEquals(t0 + 1000L + 4000L, yellowRes.match.activeAlertAt(t0 + 1500L)?.expiresAtMs)
        assertFalse(MatchIslandPayloadBuilder.buildPayload(yellowRes.match, t0 + 1500L, false).enableFloat)

        val red = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "🟥 35' Espulsione Theo Hernandez (Milan)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val redRes = MatchStateRepository.ingestParsedUpdate(red, nowMs = t0 + 2000L, isDemo = true)
        assertEquals("ROSSO", redRes.match.activeAlertAt(t0 + 2500L)?.label)
        assertEquals(EventSide.AWAY, redRes.match.activeAlertAt(t0 + 2500L)?.side)

        val sub = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "🔄 60' Sostituzione Frattesi per Mkhitaryan (Inter)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val subRes = MatchStateRepository.ingestParsedUpdate(sub, nowMs = t0 + 3000L, isDemo = true)
        assertEquals("CAMBIO", subRes.match.activeAlertAt(t0 + 3500L)?.label)
        assertEquals("#38BDF8", subRes.match.activeAlertAt(t0 + 3500L)?.colorHex)

        val varOff = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 0:0",
            text = "❌ 70' Gol annullato (VAR)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val varRes = MatchStateRepository.ingestParsedUpdate(varOff, nowMs = t0 + 4000L, isDemo = true)
        assertEquals("NO GOL", varRes.match.activeAlertAt(t0 + 4500L)?.label)
        assertEquals("#F97316", varRes.match.activeAlertAt(t0 + 4500L)?.colorHex)

        val advanced = MatchStateRepository.advanceMatchClockForSimulation(res0.match.id, 5, nowMs = t0 + 5000L)
        assertEquals("+5'", advanced?.activeAlertAt(t0 + 5500L)?.label)
        assertEquals("#14B8A6", advanced?.activeAlertAt(t0 + 5500L)?.colorHex)

        // Advancing second half from 86' by +5 min produces 90+1' in SECOND_HALF (never 91')
        val secondHalf86 = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "86' Passaggio",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        MatchStateRepository.ingestParsedUpdate(secondHalf86, nowMs = t0 + 5600L, isDemo = true)
        val advStoppage = MatchStateRepository.advanceMatchClockForSimulation(res0.match.id, 5, nowMs = t0 + 5700L)
        assertEquals(MatchPeriod.SECOND_HALF, advStoppage?.period)
        assertEquals("90+1'", MatchClock.computeDisplay(advStoppage!!, t0 + 5700L).label)

        val ft = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "FT • Fine partita",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val ftRes = MatchStateRepository.ingestParsedUpdate(ft, nowMs = t0 + 6000L, isDemo = true)
        assertEquals("FT", ftRes.match.activeAlertAt(t0 + 6500L)?.label)
        assertEquals("#E2E8F0", ftRes.match.activeAlertAt(t0 + 6500L)?.colorHex)

        MatchStateRepository.clearGoalHighlight(res0.match.id)
        assertNull(MatchStateRepository.getActiveMatch()?.activeAlertAt(t0 + 6600L))
    }

    @Test
    fun `Diretta yellow card still alerts when its score is older than the tracked match`() {
        val t0 = 13_500_000L
        val goal = DirettaNotificationParser.parseNotification("Inter 1 - 0 Milan", "68' Gol!").first()
        MatchStateRepository.ingestParsedUpdate(goal, nowMs = t0)

        val olderScoreYellow = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "🟨 70' Ammonizione Barella (Inter)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val result = MatchStateRepository.ingestParsedUpdate(olderScoreYellow, nowMs = t0 + 1000L)

        assertEquals(1, result.match.homeScore)
        assertEquals(MatchEventType.YELLOW_CARD, result.match.activeAlertAt(t0 + 1500L)?.type)
        assertTrue(result.isCriticalEvent)
    }

    @Test
    fun `ESPN polling yellow card creates a short-lived pill alert with unique alert id`() {
        val t0 = 16_500_000L
        val live = EspnLiveMatchCandidate(
            espnEventId = "yellow_poll_1",
            leagueCode = "esp.1",
            competitionName = "La Liga",
            matchdayOrRound = "Giornata 12",
            competitionAccentHex = "#F43F5E",
            homeTeam = "Barcelona",
            awayTeam = "Deportivo La Coruna",
            homeScore = 0,
            awayScore = 0,
            minuteDisplay = "20'",
            minute = 20,
            addedMinute = 0,
            period = MatchPeriod.FIRST_HALF,
            homeRank = 1,
            awayRank = 8,
            isKnockout = false,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = "#A50044",
            awayColorHex = "#FFFFFF",
            events = emptyList()
        )
        val attached = MatchStateRepository.ingestEspnLiveCandidate(live, nowMs = t0)
        val withYellow = live.copy(
            events = listOf(EspnLiveScorer(EventSide.AWAY, "21'", 21, "Player", isYellowCard = true))
        )

        assertTrue(MatchStateRepository.applyEspnPollUpdate(attached.id, withYellow, nowMs = t0 + 1000L))
        val cardAlert = MatchStateRepository.getActiveMatch()!!.activeAlertAt(t0 + 1500L)!!
        assertEquals(MatchEventType.YELLOW_CARD, cardAlert.type)
        assertEquals(EventSide.AWAY, cardAlert.side)
        assertEquals("GIALLO", cardAlert.label)
        assertEquals(t0 + 1000L + 4000L, cardAlert.expiresAtMs)
        assertFalse(MatchIslandPayloadBuilder.buildPayload(MatchStateRepository.getActiveMatch()!!, t0 + 1500L, false).enableFloat)

        val secondYellow = withYellow.copy(
            events = withYellow.events + EspnLiveScorer(EventSide.HOME, "22'", 22, "Other", isYellowCard = true)
        )
        assertTrue(MatchStateRepository.applyEspnPollUpdate(attached.id, secondYellow, nowMs = t0 + 2000L))
        val secondAlert = MatchStateRepository.getActiveMatch()!!.activeAlertAt(t0 + 2500L)!!
        assertEquals(MatchEventType.YELLOW_CARD, secondAlert.type)
        assertTrue(secondAlert.alertId != cardAlert.alertId)
    }

    @Test
    fun `ESPN polling imports and deduplicates substitutions while showing compact alert`() {
        val t0 = 16_600_000L
        val candidate = EspnLiveMatchCandidate(
            espnEventId = "sub_poll_1",
            leagueCode = "eng.1",
            competitionName = "Premier League",
            matchdayOrRound = "Giornata 12",
            competitionAccentHex = "#8B5CF6",
            homeTeam = "Everton",
            awayTeam = "Liverpool",
            homeScore = 0,
            awayScore = 0,
            minuteDisplay = "72'",
            minute = 72,
            addedMinute = 0,
            period = MatchPeriod.SECOND_HALF,
            homeRank = null,
            awayRank = null,
            isKnockout = false,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = "#003399",
            awayColorHex = "#C8102E",
            events = listOf(
                EspnLiveScorer(
                    side = EventSide.HOME,
                    minuteDisplay = "72'",
                    minuteSortValue = 72,
                    description = "Beto for Calvert-Lewin",
                    isSubstitution = true
                )
            )
        )
        val attached = MatchStateRepository.ingestEspnLiveCandidate(candidate, nowMs = t0)

        assertTrue(MatchStateRepository.applyEspnPollUpdate(attached.id, candidate, nowMs = t0 + 1000L))
        val match = MatchStateRepository.getActiveMatch()!!
        assertEquals(1, match.timeline.count { it.type == MatchEventType.SUBSTITUTION })
        assertEquals(MatchEventType.SUBSTITUTION, match.activeAlertAt(t0 + 1500L)?.type)
        assertEquals("CAMBIO", match.activeAlertAt(t0 + 1500L)?.label)
        assertFalse(MatchIslandPayloadBuilder.buildPayload(match, t0 + 1500L, false).enableFloat)

        assertFalse(MatchStateRepository.applyEspnPollUpdate(attached.id, candidate, nowMs = t0 + 2000L))
        assertEquals(1, MatchStateRepository.getActiveMatch()!!.timeline.count { it.type == MatchEventType.SUBSTITUTION })

        val secondSub = candidate.copy(
            events = candidate.events + EspnLiveScorer(
                side = EventSide.HOME,
                minuteDisplay = "72'",
                minuteSortValue = 72,
                description = "Iwobi for Harrison",
                isSubstitution = true
            )
        )
        assertTrue(MatchStateRepository.applyEspnPollUpdate(attached.id, secondSub, nowMs = t0 + 3000L))
        assertEquals(2, MatchStateRepository.getActiveMatch()!!.timeline.count { it.type == MatchEventType.SUBSTITUTION })
    }

    @Test
    fun `expires active pill alerts strictly when expiresAtMs elapses`() {
        val t0 = 14_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Inter - Milan", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0, isDemo = true)

        val red = DirettaNotificationParser.parseNotification(
            title = "Inter 0 - 0 Milan",
            text = "🟥 52' Espulsione Bastoni (Inter)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val redRes = MatchStateRepository.ingestParsedUpdate(red, nowMs = t0 + 1000L, isDemo = true)
        assertNotNull(redRes.match.activeAlertAt(t0 + 5000L))
        assertFalse(MatchStateRepository.expireAlertsIfNeeded(t0 + 5000L))

        // At 5001ms after alert start (> 5000ms), expireAlertsIfNeeded clears alert completely
        assertTrue(MatchStateRepository.expireAlertsIfNeeded(t0 + 6000L))
        assertNull(MatchStateRepository.getActiveMatch()?.activePillAlert)
        assertNull(MatchStateRepository.getActiveMatch()?.activeAlertAt(t0 + 6000L))
    }

    @Test
    fun `attaches live ESPN candidate and seamlessly updates via subsequent Diretta push`() {
        val t0 = 15_000_000L
        val candidate = EspnLiveMatchCandidate(
            espnEventId = "999",
            leagueCode = "ita.2",
            competitionName = "Serie B",
            matchdayOrRound = "Giornata 14",
            competitionAccentHex = "#38BDF8",
            homeTeam = "Frosinone",
            awayTeam = "Parma",
            homeScore = 0,
            awayScore = 0,
            minuteDisplay = "8'",
            minute = 8,
            addedMinute = 0,
            period = MatchPeriod.FIRST_HALF,
            homeRank = null,
            awayRank = null,
            isKnockout = false,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = "#EAB308",
            awayColorHex = "#2563EB",
            events = listOf(
                EspnLiveScorer(
                    side = EventSide.HOME,
                    minuteDisplay = "5'",
                    minuteSortValue = 5,
                    description = "Marchizza",
                    isRedCard = false
                )
            )
        )
        val attached = MatchStateRepository.ingestEspnLiveCandidate(candidate, nowMs = t0)
        assertEquals("frosinone__vs__parma", attached.id)
        assertEquals(0, attached.homeScore)
        assertEquals("Serie B", attached.competitionName)
        assertFalse(attached.isDemo)

        // Later Diretta push updates exact same matchId seamlessly
        val goalPush = DirettaNotificationParser.parseNotification(
            title = "GOL! Frosinone 1 - 0 Parma",
            text = "22' Ambrosino",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val updated = MatchStateRepository.ingestParsedUpdate(goalPush, nowMs = t0 + 14 * 60_000L, isDemo = false)
        assertEquals(attached.id, updated.match.id)
        assertEquals(1, updated.match.homeScore)
        assertEquals(1, MatchStateRepository.getSnapshotMatches().size)
    }

    @Test
    fun `grouped InboxStyle updates HT Torino-Lazio to SECOND_HALF and enriches follow-up scorer without duplicate goal`() {
        val t0 = 16_000_000L
        val htInit = DirettaNotificationParser.parseNotification(
            title = "Torino - Lazio 0:2",
            text = "HT • Fine 1° tempo"
        ).first()
        MatchStateRepository.ingestParsedUpdate(htInit, nowMs = t0)

        val groupUpdates = DirettaNotificationParser.parseNotification(
            title = "Diretta",
            textLines = listOf(
                "Torino - Lazio ⚽ Gol! [1] - 2",
                "Charlotte - Chicago Fire ★ Lewandowski R. è nella formazione iniziale",
                "Frosinone - Parma 3 - 0 Frosinone, Bobc..."
            ),
            existingMatches = MatchStateRepository.getSnapshotMatches()
        )
        assertEquals(2, groupUpdates.size)
        groupUpdates.forEachIndexed { idx, upd ->
            MatchStateRepository.ingestParsedUpdate(upd, nowMs = t0 + 5_000L + idx * 100L)
        }

        val all = MatchStateRepository.getSnapshotMatches()
        assertEquals(2, all.size)
        val torinoAfterGoal = all.first { it.homeTeam == "Torino" }
        assertEquals(1, torinoAfterGoal.homeScore)
        assertEquals(2, torinoAfterGoal.awayScore)
        assertEquals(MatchPeriod.SECOND_HALF, torinoAfterGoal.period)
        assertEquals(46, torinoAfterGoal.anchorMinute)
        assertEquals(2, torinoAfterGoal.timeline.size) // HT + GOAL

        // Follow-up notification 10s later with exact minute & scorer enriches same goal without duplicating it
        val enrichedGoal = DirettaNotificationParser.parseNotification(
            title = "Torino - Lazio",
            text = "⚽ 48' Gol! [1] - 2 Zapata",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val enrichedRes = MatchStateRepository.ingestParsedUpdate(enrichedGoal, nowMs = t0 + 15_000L)
        assertTrue(enrichedRes.isEnrichmentOnly)
        assertFalse(enrichedRes.goalHighlightTriggered)
        assertEquals(48, enrichedRes.match.anchorMinute)
        assertEquals(2, enrichedRes.match.timeline.size)
        assertTrue(enrichedRes.match.timeline.first().description.contains("Zapata"))
    }

    @Test
    fun `selective poll update transitions manual ESPN match to FULL_TIME and preserves metadata`() {
        val t0 = 17_000_000L
        val attachedCandidate = EspnLiveMatchCandidate(
            espnEventId = "777001",
            leagueCode = "esp.super_cup",
            competitionName = "Supercoppa Spagnola",
            matchdayOrRound = "Finale",
            competitionAccentHex = "#F59E0B",
            homeTeam = "Real Madrid",
            awayTeam = "Barcelona",
            homeScore = 1,
            awayScore = 1,
            minuteDisplay = "88'",
            minute = 88,
            addedMinute = 0,
            period = MatchPeriod.SECOND_HALF,
            homeRank = null,
            awayRank = null,
            isKnockout = true,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = "#FFFFFF",
            awayColorHex = "#A50044",
            events = emptyList(),
            competitionLogoUrl = "https://example.com/supercup-dark.png"
        )
        val attached = MatchStateRepository.ingestEspnLiveCandidate(attachedCandidate, nowMs = t0)
        assertEquals("777001", attached.scoreboardEventId)
        assertEquals("esp.super_cup", attached.scoreboardLeagueSlug)
        assertEquals("https://example.com/supercup-dark.png", attached.competitionLogoUrl)

        val pollFullTime = attachedCandidate.copy(
            homeScore = 2,
            awayScore = 1,
            minuteDisplay = "FT",
            minute = 90,
            addedMinute = 0,
            period = MatchPeriod.FULL_TIME,
            events = listOf(
                EspnLiveScorer(EventSide.HOME, "90+2'", 92, "Bellingham", isRedCard = false)
            )
        )
        val updatedFlag = MatchStateRepository.applyEspnPollUpdate(attached.id, pollFullTime, nowMs = t0 + 120_000L)
        assertTrue(updatedFlag)
        val polled = MatchStateRepository.getActiveMatch()!!
        assertEquals(MatchPeriod.FULL_TIME, polled.period)
        assertEquals(2, polled.homeScore)
        assertEquals(1, polled.awayScore)
        assertEquals("FT", polled.activeAlertAt(t0 + 121_000L)?.label)
        assertNotNull(polled.finishedAtMs)
    }

    @Test
    fun `auto enrichment closes a tracked match immediately when ESPN reports final`() {
        val t0 = 17_200_000L
        val liveCandidate = EspnLiveMatchCandidate(
            espnEventId = "final_enrichment_1",
            leagueCode = "eng.1",
            competitionName = "Premier League",
            matchdayOrRound = "Giornata 12",
            competitionAccentHex = "#8B5CF6",
            homeTeam = "Everton",
            awayTeam = "Liverpool",
            homeScore = 1,
            awayScore = 1,
            minuteDisplay = "90+4'",
            minute = 90,
            addedMinute = 4,
            period = MatchPeriod.SECOND_HALF,
            homeRank = 15,
            awayRank = 1,
            isKnockout = false,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = null,
            awayColorHex = null,
            events = emptyList()
        )
        val attached = MatchStateRepository.ingestEspnLiveCandidate(liveCandidate, nowMs = t0)
        val finalCandidate = liveCandidate.copy(
            minuteDisplay = "FT",
            period = MatchPeriod.FULL_TIME,
            homeScore = 1,
            awayScore = 1
        )

        assertTrue(MatchStateRepository.applyAutoEnrichment(attached.id, finalCandidate, nowMs = t0 + 1_000L))
        val finished = MatchStateRepository.getActiveMatch()!!
        assertEquals(MatchPeriod.FULL_TIME, finished.period)
        assertNotNull(finished.finishedAtMs)
        assertEquals(MatchEventType.FULLTIME, finished.timeline.first().type)
    }

    @Test
    fun `un-timed goal starts at LIVE never 1 then 50 enriched notification updates goal in-place without duplicate`() {
        val t0 = 18_000_000L
        val push1 = DirettaNotificationParser.parseNotification(
            title = "Diretta",
            text = "Inter - Genoa ⚽ Gol! [1] - 0"
        ).first()
        val res1 = MatchStateRepository.ingestParsedUpdate(push1, nowMs = t0)
        assertTrue(res1.changed)
        assertTrue(res1.goalHighlightTriggered)
        assertEquals(0, res1.match.anchorMinute)
        assertFalse(res1.match.hasExplicitMinute)
        assertEquals("LIVE", MatchClock.computeDisplay(res1.match, t0).label)
        assertEquals("LIVE", MatchClock.computeDisplay(res1.match, t0 + 10_000L).label)
        assertEquals(1, res1.match.timeline.size)

        val push2 = DirettaNotificationParser.parseNotification(
            title = "Diretta",
            text = "Inter - Genoa ⚽ 50' Gol! [1] - 0 Lautaro Martinez",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val res2 = MatchStateRepository.ingestParsedUpdate(push2, nowMs = t0 + 25_000L)
        assertTrue(res2.changed)
        assertTrue(res2.isEnrichmentOnly)
        assertFalse(res2.goalHighlightTriggered)
        assertEquals(50, res2.match.anchorMinute)
        assertTrue(res2.match.hasExplicitMinute)
        assertEquals(MatchPeriod.SECOND_HALF, res2.match.period)
        assertEquals("50'", MatchClock.computeDisplay(res2.match, t0 + 25_000L).label)
        assertEquals(1, res2.match.timeline.size)
        assertEquals("50'", res2.match.timeline.first().minuteDisplay)
        assertEquals("Lautaro Martinez", res2.match.timeline.first().description)
    }

    @Test
    fun `anti-resurrection ignores FULLTIME update for unknown match but closes tracked match`() {
        val t0 = 19_000_000L
        assertTrue(DirettaNotificationParser.parseNotification("Roma 2 - 0 Lazio", "Finale.").isEmpty())

        val directFt = ParsedMatchUpdate(
            homeTeam = "Roma",
            awayTeam = "Lazio",
            homeScore = 2,
            awayScore = 0,
            hasExplicitScore = true,
            minute = null,
            addedMinute = 0,
            period = MatchPeriod.FULL_TIME,
            eventType = MatchEventType.FULLTIME,
            eventSide = EventSide.NEUTRAL,
            scorerOrDetail = "Risultato finale",
            rawSummary = "Roma 2 - 0 Lazio • Finale."
        )
        val ignoredRes = MatchStateRepository.ingestParsedUpdate(directFt, nowMs = t0, isDemo = false)
        assertFalse(ignoredRes.changed)
        assertTrue(MatchStateRepository.getSnapshotMatches().isEmpty())

        // Known match transitions to FULL_TIME properly
        val kickoff = DirettaNotificationParser.parseNotification("Roma - Lazio", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0)
        val trackedFt = DirettaNotificationParser.parseNotification(
            title = "Roma 2 - 0 Lazio",
            text = "Finale.",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        val appliedRes = MatchStateRepository.ingestParsedUpdate(trackedFt, nowMs = t0 + 95 * 60_000L, isDemo = false)
        assertTrue(appliedRes.changed)
        assertEquals(MatchPeriod.FULL_TIME, appliedRes.match.period)
        assertEquals(2, appliedRes.match.homeScore)
        assertEquals(1, MatchStateRepository.getSnapshotMatches().size)
    }

    @Test
    fun `stacked historical goals never regress active score or duplicate timeline`() {
        val t0 = 20_000_000L
        val live2_0 = DirettaNotificationParser.parseNotification(
            title = "Guidonia - Campobasso 2 - 0",
            bigText = """
                ⚽ 53' Gol! [2] - 0 Tonetto M.
                ⚽ 23' Gol! [1] - 0 Vertainen E.
                Le Formazioni sono disponibili.
            """.trimIndent()
        )
        assertEquals(2, live2_0.size)
        live2_0.forEach { MatchStateRepository.ingestParsedUpdate(it, nowMs = t0) }

        val midMatch = MatchStateRepository.getActiveMatch()!!
        assertEquals(2, midMatch.homeScore)
        assertEquals(53, midMatch.anchorMinute)
        assertEquals(2, midMatch.timeline.size)

        // Stacked 1-0 goal re-posted 30 mins later -> never drops 2-0 back to 1-0 or duplicates
        val stale1_0 = DirettaNotificationParser.parseNotification(
            title = "Guidonia - Campobasso",
            text = "⚽ 23' Gol! [1] - 0 Vertainen E."
        ).first()
        val staleRes = MatchStateRepository.ingestParsedUpdate(stale1_0, nowMs = t0 + 30 * 60_000L)
        assertFalse(staleRes.changed)
        assertEquals(2, MatchStateRepository.getActiveMatch()!!.homeScore)

        // Stacked FT notification arrives 42 mins later -> adds 75' goal & FT cleanly
        val ftUpdates = DirettaNotificationParser.parseNotification(
            title = "Guidonia - Campobasso 3 - 0",
            bigText = """
                Finale. 3 - 0
                ⚽ 75' Gol! [3] - 0 Mastrantonio V.
                ⚽ 53' Gol! [2] - 0 Tonetto M.
                ⚽ 23' Gol! [1] - 0 Vertainen E.
                Le Formazioni sono disponibili.
            """.trimIndent(),
            existingMatches = MatchStateRepository.getSnapshotMatches()
        )
        ftUpdates.forEach { MatchStateRepository.ingestParsedUpdate(it, nowMs = t0 + 42 * 60_000L) }
        val finalMatch = MatchStateRepository.getActiveMatch()!!
        assertEquals(3, finalMatch.homeScore)
        assertEquals(MatchPeriod.FULL_TIME, finalMatch.period)
        val goalScorers = finalMatch.timeline.filter { it.type == MatchEventType.GOAL }.map { it.description }
        assertEquals(listOf("Mastrantonio V.", "Tonetto M.", "Vertainen E."), goalScorers)
    }

    @Test
    fun `sentinel 5 monotonic clock keeps Real Madrid-Alaves at 69 and EventMerger fuses 61 Perez without duplicate`() {
        val t0 = 25_000_000L
        val secondHalfInit = DirettaNotificationParser.parseNotification(
            title = "Real Madrid - Alavés 0 - 2",
            text = "⚽ 61' Gol! 0 - [2] A. Perez"
        ).first()
        MatchStateRepository.ingestParsedUpdate(secondHalfInit, nowMs = t0)
        // Advance clock conservatively to 68' (8 minutes later with 38s boundary offset)
        val at69Ms = t0 + 8 * 60_000L
        assertEquals("68'", MatchClock.computeDisplay(MatchStateRepository.getActiveMatch()!!, at69Ms).label)

        // Stacked notification arrives at 68': top line has NO minute (1-2), second line echoes 61' Perez A.
        val stackedUpdates = DirettaNotificationParser.parseNotification(
            title = "Real Madrid - Alavés 1 - 2",
            bigText = """
                ⚽ Gol! [1] - 2
                ⚽ 61' Gol! 0 - [2] Perez A.
            """.trimIndent(),
            existingMatches = MatchStateRepository.getSnapshotMatches()
        )
        assertEquals(2, stackedUpdates.size)
        assertNull(stackedUpdates[0].minute)
        assertEquals(EventSide.HOME, stackedUpdates[0].eventSide)
        assertTrue(stackedUpdates[1].isTimelineOnly)

        stackedUpdates.forEach { MatchStateRepository.ingestParsedUpdate(it, nowMs = at69Ms) }

        val updated = MatchStateRepository.getActiveMatch()!!
        assertEquals(1, updated.homeScore)
        assertEquals(2, updated.awayScore)
        // Monotonic clock stays at 68' (NEVER drops back to 61')
        assertEquals("68'", MatchClock.computeDisplay(updated, at69Ms).label)

        // Even if an explicit 61' event arrived as non-timelineOnly, monotonic guard preserves >= 68'
        val lateOldMinuteEvent = DirettaNotificationParser.parseNotification(
            title = "Real Madrid - Alavés 1 - 2",
            text = "🟨 61' Cartellino giallo Valverde (Real Madrid)",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).first()
        MatchStateRepository.ingestParsedUpdate(lateOldMinuteEvent, nowMs = at69Ms + 1000L)
        val afterOldCard = MatchStateRepository.getActiveMatch()!!
        assertEquals("68'", MatchClock.computeDisplay(afterOldCard, at69Ms + 1000L).label)

        // 61' A. Perez + 61' Perez A. fused cleanly into 1 single AWAY goal (never 2!)
        val awayGoals = afterOldCard.timeline.filter { it.type == MatchEventType.GOAL && it.side == EventSide.AWAY }
        assertEquals(1, awayGoals.size)
        assertEquals("perez", EventMerger.normalizeSurnameKey(awayGoals.first().description))
    }

    @Test
    fun `sentinel 6 Columbus Crew Voto + Finale + Gol on active match triggers FT alert never GOAL highlight`() {
        val t0 = 30_000_000L
        val kickoff = DirettaNotificationParser.parseNotification("Columbus Crew - Inter Miami", "1' Calcio d'inizio").first()
        MatchStateRepository.ingestParsedUpdate(kickoff, nowMs = t0)

        val updates = DirettaNotificationParser.parseNotification(
            title = "Columbus Crew - Inter Miami 1 - 0",
            bigText = """
                Voto 6.5 ★ Messi L.
                Finale. 1 - 0
                ⚽ Gol! [1] - 0
            """.trimIndent(),
            existingMatches = MatchStateRepository.getSnapshotMatches()
        )
        updates.forEach { MatchStateRepository.ingestParsedUpdate(it, nowMs = t0 + 95 * 60_000L) }

        val m = MatchStateRepository.getActiveMatch()!!
        assertEquals(MatchPeriod.FULL_TIME, m.period)
        assertEquals(1, m.homeScore)
        assertEquals(0, m.awayScore)
        assertEquals("FT", m.activeAlertAt(t0 + 95 * 60_000L + 1000L)?.label)
        assertNull(m.goalHighlightSide)
    }

    @Test
    fun `EventMerger normalizes surnames, deduplicates nameless goals at exact minute, and strips card prefixes`() {
        assertEquals("perez", EventMerger.normalizeSurnameKey("Perez A."))
        assertEquals("perez", EventMerger.normalizeSurnameKey("A. Perez"))
        assertEquals("martinez", EventMerger.normalizeSurnameKey("L. Martínez"))

        val merged = EventMerger.mergeEvents(
            existing = listOf(
                EventMerger.newEvent(MatchEventType.GOAL, EventSide.AWAY, "61'", "A. Perez", 1000L),
                EventMerger.newEvent(MatchEventType.GOAL, EventSide.HOME, "74'", "Gol Inter", 2000L),
                EventMerger.newEvent(MatchEventType.YELLOW_CARD, EventSide.HOME, "35'", "Ammonito C. Augusto", 1500L)
            ),
            incoming = listOf(
                EventMerger.newEvent(MatchEventType.GOAL, EventSide.AWAY, "61'", "Perez A.", 3000L),
                EventMerger.newEvent(MatchEventType.GOAL, EventSide.HOME, "74'", "L. Martínez", 3100L),
                EventMerger.newEvent(MatchEventType.YELLOW_CARD, EventSide.AWAY, "80'", "", 3200L)
            )
        )
        assertEquals(4, merged.size)
        val perezGoals = merged.filter { it.type == MatchEventType.GOAL && it.side == EventSide.AWAY }
        assertEquals(1, perezGoals.size)
        val interGoal = merged.first { it.type == MatchEventType.GOAL && it.side == EventSide.HOME }
        assertEquals("L. Martínez", interGoal.description)
        val homeCard = merged.first { it.type == MatchEventType.YELLOW_CARD && it.side == EventSide.HOME }
        assertEquals("C. Augusto", homeCard.description)
        assertFalse(homeCard.description.contains("Ammonito", ignoreCase = true))
        val benchCard = merged.first { it.type == MatchEventType.YELLOW_CARD && it.side == EventSide.AWAY }
        assertEquals("Panchina", benchCard.description)
    }

    @Test
    fun `ESPN polling transitions half-time to second-half promptly`() {
        val t0 = 31_000_000L
        val ht = EspnLiveMatchCandidate(
            espnEventId = "ht_poll",
            leagueCode = "eng.1",
            competitionName = "Premier League",
            matchdayOrRound = "Giornata 12",
            competitionAccentHex = "#38BDF8",
            homeTeam = "Everton",
            awayTeam = "Liverpool",
            homeScore = 0,
            awayScore = 0,
            minuteDisplay = "HT",
            minute = 45,
            addedMinute = 0,
            period = MatchPeriod.HALF_TIME,
            homeRank = null,
            awayRank = null,
            isKnockout = false,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = "#003399",
            awayColorHex = "#C8102E",
            events = emptyList(),
            competitionLogoUrl = null
        )
        val ingested = MatchStateRepository.ingestEspnLiveCandidate(ht, nowMs = t0)
        assertEquals(MatchPeriod.HALF_TIME, ingested.period)

        val secondHalf = ht.copy(
            minuteDisplay = "46'",
            minute = 46,
            period = MatchPeriod.SECOND_HALF
        )
        assertTrue(MatchStateRepository.applyEspnPollUpdate(ingested.id, secondHalf, nowMs = t0 + 13 * 60_000L))
        assertEquals(MatchPeriod.SECOND_HALF, MatchStateRepository.getActiveMatch()?.period)
        assertEquals(46, MatchStateRepository.getActiveMatch()?.anchorMinute)
    }

    @Test
    fun `deduplicates raw notification logs within 5 second window during rescan`() {
        val entry = RawNotificationLogEntry(
            timestampMs = 100_000L,
            packageName = "eu.livesport.FlashScore_com",
            title = "Inter - Milan 1 - 0",
            text = "⚽ 23' Gol! [1] - 0 Lautaro Martinez",
            details = "",
            parseOutcome = "GOAL"
        )
        MatchStateRepository.recordRawNotificationLog(entry)
        MatchStateRepository.recordRawNotificationLog(entry.copy(timestampMs = 102_000L, packageName = "eu.livesport.FlashScore_com (Tendina)"))
        assertEquals(1, MatchStateRepository.rawLogs.value.size)

        MatchStateRepository.recordRawNotificationLog(entry.copy(timestampMs = 105_000L))
        assertEquals(2, MatchStateRepository.rawLogs.value.size)
    }
}
