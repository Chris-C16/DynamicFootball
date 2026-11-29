package com.livematch.island.engine

import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.TeamIdentityHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirettaNotificationParserTest {

    private fun existingMatch(
        home: String = "Inter",
        away: String = "Milan",
        homeScore: Int = 1,
        awayScore: Int = 1,
        period: MatchPeriod = MatchPeriod.SECOND_HALF
    ): LiveMatch {
        return LiveMatch(
            id = "inter_milan__vs__ac_milan",
            homeTeam = home,
            awayTeam = away,
            homeCode = "INT",
            awayCode = "MIL",
            homeScore = homeScore,
            awayScore = awayScore,
            period = period,
            anchorMinute = 60,
            anchorAddedMinute = 0,
            anchorTimestampMs = 1_000_000L,
            hasExplicitMinute = true
        )
    }

    @Test
    fun `parses italian kickoff notification`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan",
            text = "1' Calcio d'inizio!"
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals("Inter", u.homeTeam)
        assertEquals("Milan", u.awayTeam)
        assertEquals(0, u.homeScore)
        assertEquals(0, u.awayScore)
        assertEquals(1, u.minute)
        assertEquals(MatchEventType.KICKOFF, u.eventType)
        assertEquals(MatchPeriod.FIRST_HALF, u.period)
    }

    @Test
    fun `parses english kickoff notification`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Arsenal vs Chelsea",
            text = "Kick-off"
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals("Arsenal", u.homeTeam)
        assertEquals("Chelsea", u.awayTeam)
        assertEquals(MatchEventType.KICKOFF, u.eventType)
    }

    @Test
    fun `parses Everton Liverpool score without stripping the live prefix from Liverpool`() {
        val teams = NotificationSplitter.parseTitleTeamsAndScore("Everton - Liverpool 1 - 1")

        assertNotNull(teams)
        assertEquals("Everton", teams?.homeTeam)
        assertEquals("Liverpool", teams?.awayTeam)
        assertEquals("EVE", TeamIdentityHelper.generateTeamCode(teams!!.homeTeam))
        assertEquals("LIV", TeamIdentityHelper.generateTeamCode(teams.awayTeam))
    }

    @Test
    fun `parses hyphen score 2-1 with scorer and minute`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "GOL! Inter 2-1 Milan",
            bigText = "68' Lautaro Martinez",
            existingMatches = listOf(existingMatch(homeScore = 1, awayScore = 1))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals("Inter", u.homeTeam)
        assertEquals("Milan", u.awayTeam)
        assertEquals(2, u.homeScore)
        assertEquals(1, u.awayScore)
        assertEquals(68, u.minute)
        assertEquals(MatchEventType.GOAL, u.eventType)
        assertEquals(EventSide.HOME, u.eventSide)
        assertTrue(u.scorerOrDetail.contains("Lautaro Martinez"))
    }

    @Test
    fun `parses colon score 2-1 format with emoji and scorer`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Roma - Lazio 2:1",
            text = "⚽ 74' Dybala",
            existingMatches = listOf(existingMatch(home = "Roma", away = "Lazio", homeScore = 1, awayScore = 1))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals("Roma", u.homeTeam)
        assertEquals("Lazio", u.awayTeam)
        assertEquals(2, u.homeScore)
        assertEquals(1, u.awayScore)
        assertEquals(74, u.minute)
        assertEquals(MatchEventType.GOAL, u.eventType)
        assertEquals(EventSide.HOME, u.eventSide)
        assertTrue(u.scorerOrDetail.contains("Dybala"))
    }

    @Test
    fun `parses spaced hyphen score with added time 45+2`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Juventus 2 - 1 Napoli",
            text = "45+2' Gol! Vlahovic",
            existingMatches = listOf(existingMatch(home = "Juventus", away = "Napoli", homeScore = 1, awayScore = 1, period = MatchPeriod.FIRST_HALF))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals(45, u.minute)
        assertEquals(2, u.addedMinute)
        assertEquals(MatchEventType.GOAL, u.eventType)
        assertEquals(EventSide.HOME, u.eventSide)
        assertEquals(MatchPeriod.FIRST_HALF, u.period)
    }

    @Test
    fun `infers away goal side from score delta without team mention`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 1:2",
            text = "Goal! 79'",
            existingMatches = listOf(existingMatch(homeScore = 1, awayScore = 1))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals(MatchEventType.GOAL, u.eventType)
        assertEquals(EventSide.AWAY, u.eventSide)
    }

    @Test
    fun `infers side from bracketed score without prior state`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Liverpool 1-[2] Arsenal",
            text = "84' Saka"
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals(1, u.homeScore)
        assertEquals(2, u.awayScore)
        assertEquals(EventSide.AWAY, u.eventSide)
        assertEquals(MatchEventType.GOAL, u.eventType)
    }

    @Test
    fun `preserves hyphenated team names like Paris Saint-Germain`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Paris Saint-Germain 3 - 1 Bayern Munich",
            text = "78' Goal! Dembele",
            existingMatches = listOf(existingMatch(home = "Paris Saint-Germain", away = "Bayern Munich", homeScore = 2, awayScore = 1))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals("Paris Saint-Germain", u.homeTeam)
        assertEquals("Bayern Munich", u.awayTeam)
        assertEquals(3, u.homeScore)
        assertEquals(1, u.awayScore)
        assertEquals(EventSide.HOME, u.eventSide)
    }

    @Test
    fun `parses VAR disallowed goal with explicit keyword and score drop`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 1:1",
            text = "❌ 71' Gol annullato (VAR)",
            existingMatches = listOf(existingMatch(homeScore = 2, awayScore = 1))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals(1, u.homeScore)
        assertEquals(1, u.awayScore)
        assertEquals(MatchEventType.VAR_DISALLOWED, u.eventType)
        assertEquals(EventSide.HOME, u.eventSide)
    }

    @Test
    fun `parses english disallowed goal VAR notification`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Real Madrid - Barcelona 1:2",
            text = "82' Disallowed goal - VAR",
            existingMatches = listOf(existingMatch(home = "Real Madrid", away = "Barcelona", homeScore = 2, awayScore = 2))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals(MatchEventType.VAR_DISALLOWED, u.eventType)
        assertEquals(EventSide.HOME, u.eventSide)
    }

    @Test
    fun `detects VAR disallowed automatically when score decreases`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 1 Milan",
            text = "72'",
            existingMatches = listOf(existingMatch(homeScore = 2, awayScore = 1))
        )
        assertEquals(1, res.size)
        assertEquals(MatchEventType.VAR_DISALLOWED, res.first().eventType)
        assertEquals(EventSide.HOME, res.first().eventSide)
    }

    @Test
    fun `parses italian red card notification`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 1:1",
            text = "🟥 52' Espulsione Theo Hernandez (Milan)",
            existingMatches = listOf(existingMatch(homeScore = 1, awayScore = 1))
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals(MatchEventType.RED_CARD, u.eventType)
        assertEquals(EventSide.AWAY, u.eventSide)
        assertEquals(52, u.minute)
    }

    @Test
    fun `parses english red card notification`() {
        val res = DirettaNotificationParser.parseNotification(
            title = "Liverpool 1-0 Arsenal",
            text = "61' Red card: Saliba (Arsenal)"
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals(MatchEventType.RED_CARD, u.eventType)
        assertEquals(EventSide.AWAY, u.eventSide)
    }

    @Test
    fun `parses half-time italian and english`() {
        val itRes = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 1:0",
            text = "HT • Fine 1° tempo"
        )
        assertEquals(1, itRes.size)
        assertEquals(MatchEventType.HALFTIME, itRes.first().eventType)
        assertEquals(MatchPeriod.HALF_TIME, itRes.first().period)

        val enRes = DirettaNotificationParser.parseNotification(
            title = "Chelsea 0 - 2 Arsenal",
            text = "Half-time"
        )
        assertEquals(1, enRes.size)
        assertEquals(MatchEventType.HALFTIME, enRes.first().eventType)
        assertEquals(MatchPeriod.HALF_TIME, enRes.first().period)
    }

    @Test
    fun `parses second half start italian and english`() {
        val itRes = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 1:0",
            text = "46' Inizio 2° tempo"
        )
        assertEquals(1, itRes.size)
        assertEquals(MatchEventType.SECOND_HALF, itRes.first().eventType)
        assertEquals(MatchPeriod.SECOND_HALF, itRes.first().period)
        assertEquals(46, itRes.first().minute)

        val enRes = DirettaNotificationParser.parseNotification(
            title = "Chelsea 0 - 2 Arsenal",
            text = "Second half started"
        )
        assertEquals(1, enRes.size)
        assertEquals(MatchEventType.SECOND_HALF, enRes.first().eventType)
        assertEquals(MatchPeriod.SECOND_HALF, enRes.first().period)
    }

    @Test
    fun `parses extra time goal at 105 and added time 90+4`() {
        val etGoal = DirettaNotificationParser.parseNotification(
            title = "Inter 3 - 2 Barcellona",
            text = "105' Gol! Frattesi",
            existingMatches = listOf(existingMatch(home = "Inter", away = "Barcellona", homeScore = 2, awayScore = 2, period = MatchPeriod.EXTRA_TIME))
        )
        assertEquals(1, etGoal.size)
        assertEquals(MatchEventType.GOAL, etGoal.first().eventType)
        assertEquals(MatchPeriod.EXTRA_TIME, etGoal.first().period)
        assertEquals(105, etGoal.first().minute)

        val stoppageGoal = DirettaNotificationParser.parseNotification(
            title = "Atalanta - Roma 2:2",
            text = "90+4' Goal! Lookman",
            existingMatches = listOf(existingMatch(home = "Atalanta", away = "Roma", homeScore = 1, awayScore = 2))
        )
        assertEquals(1, stoppageGoal.size)
        assertEquals(90, stoppageGoal.first().minute)
        assertEquals(4, stoppageGoal.first().addedMinute)
    }

    @Test
    fun `parses penalties and full-time IT and EN`() {
        val penRes = DirettaNotificationParser.parseNotification(
            title = "Inter - Atletico Madrid 2:1",
            text = "Calci di rigore"
        )
        assertEquals(1, penRes.size)
        assertEquals(MatchEventType.PENALTIES, penRes.first().eventType)
        assertEquals(MatchPeriod.PENALTIES, penRes.first().period)

        val ftIt = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan 2:1",
            text = "FT • Risultato finale",
            existingMatches = listOf(existingMatch())
        )
        assertEquals(1, ftIt.size)
        assertEquals(MatchEventType.FULLTIME, ftIt.first().eventType)
        assertEquals(MatchPeriod.FULL_TIME, ftIt.first().period)

        val ftEn = DirettaNotificationParser.parseNotification(
            title = "Arsenal 3 - 1 Chelsea",
            text = "Full-time",
            existingMatches = listOf(existingMatch(home = "Arsenal", away = "Chelsea"))
        )
        assertEquals(1, ftEn.size)
        assertEquals(MatchEventType.FULLTIME, ftEn.first().eventType)
        assertEquals(MatchPeriod.FULL_TIME, ftEn.first().period)
    }

    @Test
    fun `parses InboxStyle multi-line notification and ignores promo lines`() {
        val inboxRes = DirettaNotificationParser.parseNotification(
            title = "Diretta Live",
            textLines = listOf(
                "Inter 2 - 1 Milan (68')",
                "Real Madrid 1 - 1 Barcellona (HT)"
            )
        )
        assertEquals(2, inboxRes.size)
        assertEquals("Inter", inboxRes[0].homeTeam)
        assertEquals("Real Madrid", inboxRes[1].homeTeam)

        val promo = DirettaNotificationParser.parseNotification(
            title = "Diretta.it",
            text = "Scopri tutte le partite di stasera in programma!"
        )
        assertTrue(promo.isEmpty())

        val scheduleTime = DirettaNotificationParser.parseNotificationWithReport(
            title = "Inter - Milan",
            text = "Partita in programma ore 20:45"
        )
        assertTrue(scheduleTime.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_PREMATCH_OR_RATING, scheduleTime.ignoreReason)
    }

    @Test
    fun `parses yellow card, double yellow, substitution and competition round`() {
        val yellow = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 0 Milan",
            text = "🟨 42' Ammonizione Barella (Inter)",
            subText = "Serie A • Giornata 14"
        ).first()
        assertEquals(MatchEventType.YELLOW_CARD, yellow.eventType)
        assertEquals(EventSide.HOME, yellow.eventSide)
        assertEquals("Serie A", yellow.competitionName)
        assertEquals("Giornata 14", yellow.matchdayOrRound)

        val doubleYellow = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 0 Milan",
            text = "65' Doppio giallo Theo Hernandez (Milan)"
        ).first()
        assertEquals(MatchEventType.DOUBLE_YELLOW, doubleYellow.eventType)
        assertEquals(EventSide.AWAY, doubleYellow.eventSide)

        val sub = DirettaNotificationParser.parseNotification(
            title = "Real Madrid 2 - 1 Barcellona",
            text = "🔄 71' Sostituzione Modric per Camavinga",
            subText = "Champions League • Ottavi"
        ).first()
        assertEquals(MatchEventType.SUBSTITUTION, sub.eventType)
        assertEquals("Champions League", sub.competitionName)
        assertEquals("Ottavi", sub.matchdayOrRound)
    }

    @Test
    fun `never leaks yellow card text into a GOAL scorer detail`() {
        val mixedGoal = DirettaNotificationParser.parseNotification(
            title = "GOL! Napoli 2 - 1 Milan",
            text = "74' Ammonito Barella",
            existingMatches = listOf(existingMatch(home = "Napoli", away = "Milan", homeScore = 1, awayScore = 1))
        ).first()
        assertEquals(MatchEventType.GOAL, mixedGoal.eventType)
        assertFalse(mixedGoal.scorerOrDetail.contains("Ammonit", ignoreCase = true))
        assertFalse(mixedGoal.scorerOrDetail.contains("Barella", ignoreCase = true))
        assertEquals("Gol Napoli", mixedGoal.scorerOrDetail)
    }

    @Test
    fun `ignores Caso A lineup pre-match notification and does not start match at 1`() {
        val report = DirettaNotificationParser.parseNotificationWithReport(
            title = "Columbus Crew - Inter Miami",
            text = "★ Messi L. è nella formazione iniziale"
        )
        assertTrue(report.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_PREMATCH_OR_RATING, report.ignoreReason)

        val betPromo = DirettaNotificationParser.parseNotification(
            title = "Inter - Milan",
            text = "Inizia tra 20 min • Quote e formazioni ufficiali"
        )
        assertTrue(betPromo.isEmpty())

        val teamsOnly = DirettaNotificationParser.parseNotification(
            title = "Columbus Crew - Inter Miami",
            text = ""
        )
        assertTrue(teamsOnly.isEmpty())
    }

    @Test
    fun `ignores Caso B pure rating MVP notifications even with score`() {
        val tracked = existingMatch(home = "Ajax", away = "Thun", homeScore = 4, awayScore = 0)
        val report = DirettaNotificationParser.parseNotificationWithReport(
            title = "Ajax - Thun 4 - 0",
            text = "Voto 7.9 ★ ter Stegen M.",
            existingMatches = listOf(tracked)
        )
        assertTrue(report.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_PREMATCH_OR_RATING, report.ignoreReason)

        val mvp = DirettaNotificationParser.parseNotification(
            title = "Ajax - Thun 4 - 0",
            text = "Migliore in campo: Brobbey"
        )
        assertTrue(mvp.isEmpty())
    }

    @Test
    fun `Caso C converts Voto + Finale on tracked match into FULLTIME with clean label, ignores if untracked`() {
        val tracked = existingMatch(home = "Columbus Crew", away = "Inter Miami", homeScore = 0, awayScore = 0)
        val parsed = DirettaNotificationParser.parseNotification(
            title = "Columbus Crew - Inter Miami",
            text = "Voto 6.5 ★ Messi L. Finale. [1-0]",
            existingMatches = listOf(tracked)
        )
        assertEquals(1, parsed.size)
        val u = parsed.first()
        assertEquals(MatchEventType.FULLTIME, u.eventType)
        assertEquals(MatchPeriod.FULL_TIME, u.period)
        assertEquals(1, u.homeScore)
        assertEquals(0, u.awayScore)
        assertEquals("Risultato finale", u.scorerOrDetail)

        val truncated = DirettaNotificationParser.parseNotification(
            title = "Columbus Crew - Inter Miami",
            text = "Voto 6.5 ★ Messi L. Finale. [...",
            existingMatches = listOf(tracked)
        )
        assertEquals(1, truncated.size)
        assertEquals(MatchEventType.FULLTIME, truncated.first().eventType)
        assertEquals("Risultato finale", truncated.first().scorerOrDetail)

        val untracked = DirettaNotificationParser.parseNotificationWithReport(
            title = "Columbus Crew - Inter Miami",
            text = "Voto 6.5 ★ Messi L. Finale. [0-0]",
            existingMatches = emptyList()
        )
        assertTrue(untracked.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_ALREADY_FINISHED, untracked.ignoreReason)
    }

    @Test
    fun `recognizes all italian and english FULLTIME variants while not misclassifying Ottavi di finale`() {
        val variants = listOf("Finale.", "Terminata", "d.c.r.", "d.t.s.", "dopo t.s.", "Finished", "AET", "After penalties")
        val trackedInter = listOf(existingMatch(home = "Inter", away = "Milan"))
        variants.forEach { v ->
            val u = DirettaNotificationParser.parseNotification(
                title = "Inter 2 - 1 Milan",
                text = v,
                existingMatches = trackedInter
            ).first()
            assertEquals("Expected FULLTIME for '$v'", MatchEventType.FULLTIME, u.eventType)
            assertEquals("Risultato finale", u.scorerOrDetail)
        }

        val knockoutGoal = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 0 Milan",
            text = "23' Gol! Vlahovic",
            subText = "Coppa Italia • Ottavi di finale",
            existingMatches = listOf(existingMatch(homeScore = 0, awayScore = 0, period = MatchPeriod.FIRST_HALF))
        ).first()
        assertEquals(MatchEventType.GOAL, knockoutGoal.eventType)
        assertEquals("Ottavi", knockoutGoal.matchdayOrRound)
    }

    @Test
    fun `blocks single and grouped InboxStyle lineup notifications completely`() {
        val existingGuidonia = existingMatch(home = "Guidonia", away = "Campobasso", homeScore = 0, awayScore = 0)

        // Single notification: Guidonia - Campobasso | Le Formazioni sono disponibili.
        val singleReport = DirettaNotificationParser.parseNotificationWithReport(
            title = "Guidonia - Campobasso",
            text = "Le Formazioni sono disponibili.",
            existingMatches = listOf(existingGuidonia)
        )
        assertTrue(singleReport.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_PREMATCH_OR_RATING, singleReport.ignoreReason)

        // Grouped InboxStyle (EXTRA_TEXT_LINES) with lineups across multiple matches
        val groupedReport = DirettaNotificationParser.parseNotificationWithReport(
            title = "2 nuovi aggiornamenti",
            text = "Frosinone - Parma Le Formazioni sono disponibili.",
            textLines = listOf(
                "Frosinone - Parma Le Formazioni sono disponibili.",
                "Guidonia - Campobasso Le Formazioni sono disponibili."
            ),
            existingMatches = listOf(existingGuidonia)
        )
        assertTrue(groupedReport.updates.isEmpty())

        // Accent / case / punctuation / synonym variations
        val variants = listOf(
            "Inter - Milan" to "Le FORMAZIONI ufficiali!",
            "Frosinone - Parma" to "Line-up disponibile",
            "Guidonia - Campobasso" to "Starting XI confermato • in panchina Rossi",
            "Napoli - Roma" to "Probabili formazioni e quote"
        )
        variants.forEach { (title, body) ->
            val res = DirettaNotificationParser.parseNotification(title = title, text = body)
            assertTrue("Expected empty updates for '$title | $body'", res.isEmpty())
        }
    }

    @Test
    fun `parses VAR_CHECK, PENALTY_AWARDED and VAR_PENALTY in IT and EN without collisions`() {
        val existing = existingMatch(homeScore = 1, awayScore = 1)

        // VAR_CHECK IT + EN
        val varCheckHome = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 1 Milan",
            text = "69' Controllo VAR (Inter)",
            existingMatches = listOf(existing)
        ).first()
        assertEquals(MatchEventType.VAR_CHECK, varCheckHome.eventType)
        assertEquals(EventSide.HOME, varCheckHome.eventSide)

        val varCheckEn = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 1 Milan",
            text = "69' On-field review",
            existingMatches = listOf(existing)
        ).first()
        assertEquals(MatchEventType.VAR_CHECK, varCheckEn.eventType)
        assertEquals(EventSide.NEUTRAL, varCheckEn.eventSide)

        // PENALTY_AWARDED IT + EN (not shootout, not scored goal)
        val penAway = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 1 Milan",
            text = "72' Calcio di rigore per Milan",
            existingMatches = listOf(existing)
        ).first()
        assertEquals(MatchEventType.PENALTY_AWARDED, penAway.eventType)
        assertEquals(EventSide.AWAY, penAway.eventSide)

        val penEn = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 1 Milan",
            text = "72' Penalty awarded Inter",
            existingMatches = listOf(existing)
        ).first()
        assertEquals(MatchEventType.PENALTY_AWARDED, penEn.eventType)
        assertEquals(EventSide.HOME, penEn.eventSide)

        // VAR_PENALTY IT + EN
        val varPenHome = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 1 Milan",
            text = "73' Rigore confermato dal VAR (Inter)",
            existingMatches = listOf(existing)
        ).first()
        assertEquals(MatchEventType.VAR_PENALTY, varPenHome.eventType)
        assertEquals(EventSide.HOME, varPenHome.eventSide)

        val varPenEn = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 1 Milan",
            text = "73' VAR penalty (Milan)",
            existingMatches = listOf(existing)
        ).first()
        assertEquals(MatchEventType.VAR_PENALTY, varPenEn.eventType)
        assertEquals(EventSide.AWAY, varPenEn.eventSide)

        // Scored penalty stays GOAL
        val scoredPen = DirettaNotificationParser.parseNotification(
            title = "GOL! Inter 2 - 1 Milan",
            text = "74' Calhanoglu (Rig.)",
            existingMatches = listOf(existing)
        ).first()
        assertEquals(MatchEventType.GOAL, scoredPen.eventType)
        assertEquals(EventSide.HOME, scoredPen.eventSide)
    }

    @Test
    fun `parses single-line bracket goal without minute on HT and auto-transitions to SECOND_HALF`() {
        val torinoHt = existingMatch(
            home = "Torino",
            away = "Lazio",
            homeScore = 0,
            awayScore = 2,
            period = MatchPeriod.HALF_TIME
        )
        val res = DirettaNotificationParser.parseNotification(
            title = "Diretta",
            text = "Torino - Lazio ⚽ Gol! [1] - 2",
            existingMatches = listOf(torinoHt)
        )
        assertEquals(1, res.size)
        val u = res.first()
        assertEquals("Torino", u.homeTeam)
        assertEquals("Lazio", u.awayTeam)
        assertEquals(1, u.homeScore)
        assertEquals(2, u.awayScore)
        assertEquals(MatchEventType.GOAL, u.eventType)
        assertEquals(EventSide.HOME, u.eventSide)
        assertEquals(MatchPeriod.SECOND_HALF, u.period)
        assertEquals(46, u.minute)
    }

    @Test
    fun `parses 3-line InboxStyle group filtering only lineup line and preserving both valid matches`() {
        val report = DirettaNotificationParser.parseNotificationWithReport(
            title = "Diretta",
            text = "3 nuovi aggiornamenti",
            textLines = listOf(
                "Torino - Lazio ⚽ Gol! [1] - 2",
                "Charlotte - Chicago Fire ★ Lewandowski R. è nella formazione iniziale",
                "Frosinone - Parma 3 - 0 Frosinone, Bobc..."
            )
        )
        assertEquals(2, report.updates.size)
        val torino = report.updates[0]
        assertEquals("Torino", torino.homeTeam)
        assertEquals("Lazio", torino.awayTeam)
        assertEquals(1, torino.homeScore)
        assertEquals(2, torino.awayScore)
        assertEquals(EventSide.HOME, torino.eventSide)
        assertEquals(MatchEventType.GOAL, torino.eventType)

        val frosinone = report.updates[1]
        assertEquals("Frosinone", frosinone.homeTeam)
        assertEquals("Parma", frosinone.awayTeam)
        assertEquals(3, frosinone.homeScore)
        assertEquals(0, frosinone.awayScore)
        assertTrue(report.lineOutcomes.size == 3)
        assertTrue(report.lineOutcomes[1].contains("Formazione"))

        // Group 2: instant goal with minute and scorer + blocked lineup line
        val group2 = DirettaNotificationParser.parseNotificationWithReport(
            title = "Diretta",
            textLines = listOf(
                "Guidonia - Campobasso ⚽ 75' Gol! [3] - 0 Marcatore",
                "Frosinone - Parma Le Formazioni sono disponibili."
            )
        )
        assertEquals(1, group2.updates.size)
        val guidonia = group2.updates.first()
        assertEquals("Guidonia", guidonia.homeTeam)
        assertEquals("Campobasso", guidonia.awayTeam)
        assertEquals(3, guidonia.homeScore)
        assertEquals(0, guidonia.awayScore)
        assertEquals(75, guidonia.minute)
        assertEquals(EventSide.HOME, guidonia.eventSide)
        assertEquals(MatchEventType.GOAL, guidonia.eventType)
        assertTrue(guidonia.scorerOrDetail.contains("Marcatore"))
        assertTrue(group2.lineOutcomes[1].contains("Formazione"))
    }

    @Test
    fun `parses 54 minute without truncating to 5 and leaves un-timed goal minute null`() {
        val noMinuteGoal = DirettaNotificationParser.parseNotification(
            title = "Diretta",
            text = "Inter - Genoa ⚽ Gol! [1] - 0"
        )
        assertEquals(1, noMinuteGoal.size)
        assertEquals(null, noMinuteGoal.first().minute)
        assertEquals(EventSide.HOME, noMinuteGoal.first().eventSide)
        assertEquals(MatchEventType.GOAL, noMinuteGoal.first().eventType)

        val twoDigitMinuteGoal = DirettaNotificationParser.parseNotification(
            title = "Diretta",
            text = "Inter - Genoa ⚽ 54' Gol! [1] - 0 Lautaro Martinez"
        )
        assertEquals(1, twoDigitMinuteGoal.size)
        assertEquals(54, twoDigitMinuteGoal.first().minute)
        assertEquals(MatchPeriod.SECOND_HALF, twoDigitMinuteGoal.first().period)
        assertEquals("Lautaro Martinez", twoDigitMinuteGoal.first().scorerOrDetail)
    }

    @Test
    fun `parses Guidonia-Campobasso stacked FT notification with all 3 scorers when active and discards when untracked`() {
        val realStackedBody = """
            Finale. 3 - 0
            ⚽ 75' Gol! [3] - 0 Mastrantonio V.
            ⚽ 53' Gol! [2] - 0 Tonetto M.
            ⚽ 23' Gol! [1] - 0 Vertainen E.
            Le Formazioni sono disponibili.
        """.trimIndent()

        // Untracked match -> anti-resurrection discards entire stacked FT notification
        val untrackedReport = DirettaNotificationParser.parseNotificationWithReport(
            title = "Guidonia - Campobasso 3 - 0",
            bigText = realStackedBody,
            existingMatches = emptyList()
        )
        assertTrue(untrackedReport.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_ALREADY_FINISHED, untrackedReport.ignoreReason)

        // Tracked match -> primary update is FULLTIME, followed by 3 timeline-only scorers (75', 53', 23')
        val active = existingMatch(home = "Guidonia", away = "Campobasso", homeScore = 2, awayScore = 0)
        val trackedUpdates = DirettaNotificationParser.parseNotification(
            title = "Guidonia - Campobasso 3 - 0",
            bigText = realStackedBody,
            existingMatches = listOf(active)
        )
        assertEquals(4, trackedUpdates.size)
        assertEquals(MatchEventType.FULLTIME, trackedUpdates[0].eventType)
        assertEquals(MatchPeriod.FULL_TIME, trackedUpdates[0].period)
        assertEquals(3, trackedUpdates[0].homeScore)
        assertEquals(0, trackedUpdates[0].awayScore)
        assertFalse(trackedUpdates[0].isTimelineOnly)

        val goalUpdates = trackedUpdates.drop(1)
        assertEquals(listOf(75, 53, 23), goalUpdates.map { it.minute })
        assertEquals(listOf("Mastrantonio V.", "Tonetto M.", "Vertainen E."), goalUpdates.map { it.scorerOrDetail })
        assertTrue(goalUpdates.all { it.eventType == MatchEventType.GOAL && it.isTimelineOnly })
    }

    @Test
    fun `parses Frosinone-Parma stacked FT with editorial prose or HIGHLIGHTS headline and hattrick Bobcek T`() {
        val stackedEditorialBody = """
            Frosinone, Bobcek firma la tripletta in 24 minuti: Parma battuto
            Finale. 3 - 0
            ⚽ 88' Gol! [3] - 0 Bobcek T.
            ⚽ 74' Gol! [2] - 0 Bobcek T.
            ⚽ 12' Gol! [1] - 0 Bobcek T.
            Le Formazioni sono disponibili.
        """.trimIndent()

        // Untracked -> anti-resurrection blocks it
        val untracked = DirettaNotificationParser.parseNotification(
            title = "Frosinone - Parma 3 - 0",
            bigText = stackedEditorialBody,
            existingMatches = emptyList()
        )
        assertTrue(untracked.isEmpty())

        // Tracked -> ignores editorial headline & lineup, returns FULLTIME + 3 Bobcek T. goals (timeline-only)
        val tracked = existingMatch(home = "Frosinone", away = "Parma", homeScore = 2, awayScore = 0)
        val report = DirettaNotificationParser.parseNotificationWithReport(
            title = "Frosinone - Parma 3 - 0",
            bigText = stackedEditorialBody,
            existingMatches = listOf(tracked)
        )
        assertEquals(4, report.updates.size)
        assertTrue(report.lineOutcomes[0].contains("Editoriale"))
        assertEquals(MatchEventType.FULLTIME, report.updates[0].eventType)
        val goalUpdates = report.updates.drop(1)
        assertEquals(listOf(88, 74, 12), goalUpdates.map { it.minute })
        assertTrue(goalUpdates.all { it.scorerOrDetail == "Bobcek T." && it.eventSide == EventSide.HOME && it.isTimelineOnly })
    }

    @Test
    fun `parses Guidonia-Campobasso live stacked 2-0 with 2 goals and trailing lineup line`() {
        val liveStackedBody = """
            ⚽ 53' Gol! [2] - 0 Tonetto M.
            ⚽ 23' Gol! [1] - 0 Vertainen E.
            Le Formazioni sono disponibili.
        """.trimIndent()

        val updates = DirettaNotificationParser.parseNotification(
            title = "Guidonia - Campobasso 2 - 0",
            bigText = liveStackedBody,
            existingMatches = emptyList()
        )
        assertEquals(2, updates.size)
        assertEquals(53, updates[0].minute)
        assertEquals(2, updates[0].homeScore)
        assertEquals(0, updates[0].awayScore)
        assertEquals("Tonetto M.", updates[0].scorerOrDetail)
        assertFalse(updates[0].isTimelineOnly)

        assertEquals(23, updates[1].minute)
        assertEquals(1, updates[1].homeScore)
        assertEquals("Vertainen E.", updates[1].scorerOrDetail)
        assertTrue(updates[1].isTimelineOnly)
    }

    @Test
    fun `sentinel 6 Columbus Crew-Inter Miami Voto + Finale + Gol closes FULLTIME when tracked and discards when untracked`() {
        val body = """
            Voto 6.5 ★ Messi L.
            Finale. 1 - 0
            ⚽ Gol! [1] - 0
        """.trimIndent()

        // Untracked -> anti-resurrection discards
        val untracked = DirettaNotificationParser.parseNotificationWithReport(
            title = "Columbus Crew - Inter Miami 1 - 0",
            bigText = body,
            existingMatches = emptyList()
        )
        assertTrue(untracked.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_ALREADY_FINISHED, untracked.ignoreReason)

        // Tracked -> FULLTIME (never promoted to GOAL alert)
        val tracked = existingMatch(home = "Columbus Crew", away = "Inter Miami", homeScore = 0, awayScore = 0)
        val trackedRes = DirettaNotificationParser.parseNotification(
            title = "Columbus Crew - Inter Miami 1 - 0",
            bigText = body,
            existingMatches = listOf(tracked)
        )
        assertTrue(trackedRes.isNotEmpty())
        assertEquals(MatchEventType.FULLTIME, trackedRes[0].eventType)
        assertEquals(MatchPeriod.FULL_TIME, trackedRes[0].period)
        assertEquals(1, trackedRes[0].homeScore)
        assertEquals(0, trackedRes[0].awayScore)
        assertFalse(trackedRes[0].isTimelineOnly)
    }

    @Test
    fun `extracts lineup team pairs cleanly for PendingKickoffScheduler while ignoring promo and removes Ammonito prefix`() {
        val singlePairs = DirettaNotificationParser.extractLineupMatchesForKickoff(
            title = "Guidonia - Campobasso",
            text = "Le Formazioni sono disponibili."
        )
        assertEquals(listOf("Guidonia" to "Campobasso"), singlePairs)

        val starPairs = DirettaNotificationParser.extractLineupMatchesForKickoff(
            title = "Columbus Crew - Inter Miami",
            text = "★ Messi L. è nella formazione iniziale"
        )
        assertEquals(listOf("Columbus Crew" to "Inter Miami"), starPairs)

        val groupedPairs = DirettaNotificationParser.extractLineupMatchesForKickoff(
            title = "2 nuovi aggiornamenti",
            textLines = listOf(
                "Frosinone - Parma Le Formazioni sono disponibili.",
                "Guidonia - Campobasso Le Formazioni sono disponibili."
            )
        )
        assertEquals(listOf("Frosinone" to "Parma", "Guidonia" to "Campobasso"), groupedPairs)
    }

    @Test
    fun `recognizes Flashscore substitutions including favorite star markers`() {
        val subOn = LineClassifier.classify("74' Subentrato ★ Araujo R.")
        assertTrue(subOn is ClassifiedLine.EventLine)
        assertEquals(MatchEventType.SUBSTITUTION, (subOn as ClassifiedLine.EventLine).eventType)
        assertEquals(
            "Subentrato Araujo R.",
            LineClassifier.extractCleanDetail(
                eventType = MatchEventType.SUBSTITUTION,
                side = EventSide.NEUTRAL,
                homeTeam = "",
                awayTeam = "",
                rawSource = "74' Subentrato ★ Araujo R.",
                hasOwnGoal = false,
                hasPenaltyTag = false
            )
        )

        val subOff = LineClassifier.classify("84' Sostituito ★ Gordon A.")
        assertTrue(subOff is ClassifiedLine.EventLine)
        assertEquals(MatchEventType.SUBSTITUTION, (subOff as ClassifiedLine.EventLine).eventType)

        val yellow = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 0 Milan",
            text = "🟨 35' Ammonito Barella (Inter)"
        ).first()
        assertEquals(MatchEventType.YELLOW_CARD, yellow.eventType)
        assertFalse(yellow.scorerOrDetail.contains("Ammonit", ignoreCase = true))
        assertEquals("Barella", yellow.scorerOrDetail)

        val coachCard = DirettaNotificationParser.parseNotification(
            title = "Inter 1 - 0 Milan",
            text = "🟨 67' Mourinho J. (Non Dal Campo)"
        ).first()
        assertEquals(MatchEventType.YELLOW_CARD, coachCard.eventType)
        assertEquals("Mourinho J.", coachCard.scorerOrDetail)
    }

    @Test
    fun `grouped post-match rating blocks historical substitution and goal rows`() {
        val report = DirettaNotificationParser.parseNotificationWithReport(
            title = "Everton - Liverpool 1 - 1",
            textLines = listOf(
                "Voto 6.5 ★ Araujo R.",
                "74' Subentrato ★ Araujo R.",
                "68' Gol! Salah M."
            ),
            isGroupSummary = true
        )

        assertTrue(report.updates.isEmpty())
        assertEquals(DirettaNotificationParser.IGNORE_REASON_ALREADY_FINISHED, report.ignoreReason)
    }
}
