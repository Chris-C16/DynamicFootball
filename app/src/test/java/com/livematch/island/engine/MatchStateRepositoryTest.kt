package com.livematch.island.engine

import com.livematch.island.crests.EspnLiveMatchCandidate
import com.livematch.island.crests.EspnLiveScorer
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
        val ft = DirettaNotificationParser.parseNotification("Inter 2 - 1 Milan", "FT • Fine partita").first()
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
    fun `prioritizes favorite team match automatically and advances simulator clock`() {
        val t0 = 7_000_000L
        val favSet = setOf("ac_milan")
        val other = DirettaNotificationParser.parseNotification("Arsenal 1 - 0 Chelsea", "15' Gol!").first()
        val favMatch = DirettaNotificationParser.parseNotification("Inter 0 - 1 Milan", "22' Gol! Leao").first()

        MatchStateRepository.ingestParsedUpdate(other, nowMs = t0, favoriteTeamSlugs = favSet)
        val favIngest = MatchStateRepository.ingestParsedUpdate(favMatch, nowMs = t0 + 2000L, favoriteTeamSlugs = favSet)

        assertEquals(favIngest.match.id, MatchStateRepository.getActiveMatch()?.id)

        val advanced = MatchStateRepository.advanceMatchClockForSimulation(favIngest.match.id, 5, nowMs = t0 + 3000L)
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
        assertEquals("45+2'", res.match.timeline.first().minuteDisplay)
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
        assertEquals("VAR", varRes.match.activeAlertAt(t0 + 4500L)?.label)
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
    fun `auto transitions HALF_TIME to SECOND_HALF at 46 and enriches scorer without duplicate goal`() {
        val t0 = 20_000_000L
        val ht = DirettaNotificationParser.parseNotification(
            title = "Torino - Lazio 0:2",
            text = "HT • Fine 1° tempo"
        ).single()
        val resHt = MatchStateRepository.ingestParsedUpdate(ht, nowMs = t0)
        assertEquals(MatchPeriod.HALF_TIME, resHt.match.period)
        assertEquals("HT", MatchClock.computeDisplay(resHt.match, t0).label)

        // Immediate goal without minute during HALF_TIME -> jumps to SECOND_HALF 46'
        val instantGoal = DirettaNotificationParser.parseNotification(
            title = "Torino - Lazio ⚽ Gol! [1] - 2",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).single()
        val resGoal = MatchStateRepository.ingestParsedUpdate(
            instantGoal,
            nowMs = t0 + 15_000L,
            goalHighlightDurationMs = 6000L
        )
        assertEquals(MatchPeriod.SECOND_HALF, resGoal.match.period)
        assertEquals(46, resGoal.match.anchorMinute)
        assertEquals("46'", MatchClock.computeDisplay(resGoal.match, t0 + 15_000L).label)
        assertTrue(resGoal.goalHighlightTriggered)
        assertEquals(2, resGoal.match.timeline.size)

        // Follow-up 10s later with minute & scorer enriches existing goal without duplicating it
        val enrich = DirettaNotificationParser.parseNotification(
            title = "Torino - Lazio 1:2",
            text = "48' Zapata",
            existingMatches = MatchStateRepository.getSnapshotMatches()
        ).single()
        val resEnrich = MatchStateRepository.ingestParsedUpdate(
            enrich,
            nowMs = t0 + 25_000L,
            goalHighlightDurationMs = 6000L
        )
        assertTrue(resEnrich.isEnrichmentOnly)
        assertFalse(resEnrich.goalHighlightTriggered)
        assertEquals(2, resEnrich.match.timeline.size)
        assertEquals("Zapata", resEnrich.match.timeline.first().description)
        assertEquals("48'", resEnrich.match.timeline.first().minuteDisplay)
        assertEquals(48, resEnrich.match.anchorMinute)
    }

    @Test
    fun `persists scoreboard identifiers and applies scoreboard sync updates including FT auto cleanup`() {
        val t0 = 30_000_000L
        val candidate = EspnLiveMatchCandidate(
            espnEventId = "ev_coppa_77",
            leagueCode = "ita.coppa_italia",
            competitionName = "Coppa Italia",
            matchdayOrRound = "Semifinale",
            competitionAccentHex = "#10B981",
            homeTeam = "Inter",
            awayTeam = "Milan",
            homeScore = 1,
            awayScore = 0,
            minuteDisplay = "62'",
            minute = 62,
            addedMinute = 0,
            period = MatchPeriod.SECOND_HALF,
            homeRank = null,
            awayRank = null,
            isKnockout = true,
            homeLogoUrl = null,
            awayLogoUrl = null,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            events = emptyList(),
            competitionLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2192.png"
        )
        val attached = MatchStateRepository.ingestEspnLiveCandidate(candidate, nowMs = t0)
        assertEquals("ita.coppa_italia", attached.scoreboardLeagueSlug)
        assertEquals("ev_coppa_77", attached.scoreboardEventId)
        assertEquals(
            "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2192.png",
            attached.competitionLogoUrl
        )

        // JSON serialization round-trip preserves scoreboard metadata
        val json = MatchStateRepository.serializeToJson(listOf(attached), attached.id)
        val (restoredList, restoredActive) = MatchStateRepository.deserializeFromJson(json)
        assertEquals(attached.id, restoredActive)
        val restored = restoredList.single()
        assertEquals("ita.coppa_italia", restored.scoreboardLeagueSlug)
        assertEquals("ev_coppa_77", restored.scoreboardEventId)
        assertEquals(attached.competitionLogoUrl, restored.competitionLogoUrl)

        // Scoreboard sync detects goal + scorer + red card
        val syncGoal = candidate.copy(
            homeScore = 2,
            minute = 78,
            minuteDisplay = "78'",
            events = listOf(
                EspnLiveScorer(EventSide.HOME, "78'", 78, "Barella", isRedCard = false)
            )
        )
        val resGoal = MatchStateRepository.applyScoreboardSyncUpdate(attached.id, syncGoal, nowMs = t0 + 35_000L)
        assertNotNull(resGoal)
        assertTrue(resGoal!!.changed)
        assertTrue(resGoal.goalHighlightTriggered)
        assertEquals("GOL!", resGoal.match.activeAlertAt(t0 + 36_000L)?.label)

        // Scoreboard sync detects FULL_TIME and schedules 5-min cleanup
        val syncFt = syncGoal.copy(
            period = MatchPeriod.FULL_TIME,
            minute = 90,
            minuteDisplay = "FT"
        )
        val resFt = MatchStateRepository.applyScoreboardSyncUpdate(attached.id, syncFt, nowMs = t0 + 180_000L)
        assertEquals(MatchPeriod.FULL_TIME, resFt?.match?.period)
        assertEquals(t0 + 180_000L, resFt?.match?.fullTimeReachedAtMs)
        assertTrue(MatchStateRepository.cleanupExpiredMatches(t0 + 180_000L + 299_000L).isEmpty())
        val removed = MatchStateRepository.cleanupExpiredMatches(t0 + 180_000L + 300_000L)
        assertEquals(listOf(attached.id), removed)
    }
}
