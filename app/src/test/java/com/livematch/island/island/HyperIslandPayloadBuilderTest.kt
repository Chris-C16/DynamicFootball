package com.livematch.island.island

import com.livematch.island.PillDisplayMode
import com.livematch.island.engine.MatchClock
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.PillEventAlert
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperIslandPayloadBuilderTest {

    private fun sampleMatch(
        nowMs: Long,
        highlightSide: EventSide? = null,
        highlightUntilMs: Long = 0L
    ): LiveMatch {
        return LiveMatch(
            id = "inter__vs__milan",
            homeTeam = "Inter",
            awayTeam = "Milan",
            homeCode = "INT",
            awayCode = "MIL",
            homeScore = 2,
            awayScore = 1,
            period = MatchPeriod.SECOND_HALF,
            anchorMinute = 74,
            anchorAddedMinute = 0,
            anchorTimestampMs = nowMs,
            hasExplicitMinute = true,
            timeline = listOf(
                MatchEvent(
                    id = "ev1",
                    type = MatchEventType.GOAL,
                    side = highlightSide ?: EventSide.HOME,
                    minuteDisplay = "74'",
                    description = "Lautaro Martinez",
                    timestampMs = nowMs
                )
            ),
            lastGoalSide = highlightSide ?: EventSide.HOME,
            goalHighlightSide = highlightSide,
            goalHighlightUntilMs = highlightUntilMs,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            competitionName = "Serie A",
            matchdayOrRound = "Giornata 14",
            homeRank = 1,
            awayRank = 4
        )
    }

    @Test
    fun `builds valid HyperOS 3 payload with left type 1 crest, right type 2 crest, no banner float, and custom mirror`() {
        val now = 1_000_000L
        val match = sampleMatch(now)
        val result = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = now,
            rightSideNoCrestFallback = false,
            enableFloat = false,
            totalMatchCount = 1,
            pillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
        )

        val root = JSONObject(result.jsonString)
        val paramV2 = root.getJSONObject("param_v2")
        assertEquals(1, paramV2.getInt("protocol"))
        assertEquals("livematch_football", paramV2.getString("business"))
        assertEquals("INT 2-1 MIL", paramV2.getString("ticker"))
        assertEquals("miui.focus.pic_home", paramV2.getString("tickerPic"))
        assertEquals("miui.focus.pic_small", paramV2.getString("aodPic"))
        assertFalse(paramV2.getBoolean("enableFloat"))
        assertFalse(paramV2.getBoolean("islandFirstFloat"))
        assertTrue(paramV2.getBoolean("isShowNotification"))
        assertTrue(paramV2.getBoolean("updatable"))
        assertTrue(paramV2.getBoolean("reopen"))

        val paramIsland = paramV2.getJSONObject("param_island")
        assertEquals(1, paramIsland.getInt("islandProperty"))
        assertFalse(paramIsland.has("islandOrder"))
        assertFalse(paramIsland.has("islandTimeout"))

        val bigArea = paramIsland.getJSONObject("bigIslandArea")
        val left = bigArea.getJSONObject("imageTextInfoLeft")
        val right = bigArea.getJSONObject("imageTextInfoRight")

        // Cruciale HyperOS 3: imageTextInfoLeft = type 1, imageTextInfoRight = type 2 ([testo] + [stemma a destra])
        assertEquals(1, left.getInt("type"))
        assertEquals(2, right.getInt("type"))
        assertEquals("miui.focus.pic_home", left.getJSONObject("picInfo").getString("pic"))
        assertEquals("miui.focus.pic_away", right.getJSONObject("picInfo").getString("pic"))
        assertEquals("2", left.getJSONObject("textInfo").getString("title"))
        assertEquals("1", right.getJSONObject("textInfo").getString("title"))

        val smallArea = paramIsland.getJSONObject("smallIslandArea")
        assertFalse(smallArea.has("textInfo"))
        assertEquals("miui.focus.pic_small", smallArea.getJSONObject("picInfo").getString("pic"))
        assertEquals(
            "miui.focus.pic_small",
            smallArea.getJSONObject("combinePicInfo").getJSONObject("picInfo").getString("pic")
        )

        val customObj = JSONObject(result.customJsonString)
        assertEquals("livematch_football", customObj.getString("business"))
        assertEquals("INT 2-1 MIL", customObj.getString("ticker"))
        assertFalse(customObj.getBoolean("islandFirstFloat"))
        assertTrue(customObj.has("param_island"))
    }

    @Test
    fun `keeps event highlight compact without enabling automatic float`() {
        val now = 1_000_000L
        val match = sampleMatch(now, highlightSide = EventSide.AWAY, highlightUntilMs = now + 6000L)
        val result = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = now + 1000L,
            rightSideNoCrestFallback = false,
            enableFloat = true,
            totalMatchCount = 2,
            pillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
        )

        val root = JSONObject(result.jsonString)
        val paramV2 = root.getJSONObject("param_v2")
        assertFalse(paramV2.getBoolean("enableFloat"))
        assertFalse(result.enableFloat)
        assertFalse(paramV2.getBoolean("islandFirstFloat"))

        val paramIsland = paramV2.getJSONObject("param_island")
        assertEquals("#DC2626", paramIsland.getString("highlightColor"))

        val bigArea = paramIsland.getJSONObject("bigIslandArea")
        val leftText = bigArea.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo")
        val right = bigArea.getJSONObject("imageTextInfoRight")
        val rightText = right.getJSONObject("textInfo")

        assertEquals(2, right.getInt("type"))
        assertEquals("2", leftText.getString("title"))
        assertFalse(leftText.getBoolean("showHighlightColor"))
        assertEquals("1 GOL!", rightText.getString("title"))
        assertTrue(rightText.getBoolean("showHighlightColor"))

        val smallArea = paramIsland.getJSONObject("smallIslandArea")
        assertEquals("miui.focus.pic_away", smallArea.getJSONObject("picInfo").getString("pic"))
        assertEquals(
            "miui.focus.pic_away",
            smallArea.getJSONObject("combinePicInfo").getJSONObject("picInfo").getString("pic")
        )
    }

    @Test
    fun `builds pure text teams mode TEXT_TEAMS_AND_SCORE using valid HyperOS A and B types`() {
        val now = 1_000_000L
        val steadyMatch = sampleMatch(now)
        val steady = MatchIslandPayloadBuilder.buildPayload(
            match = steadyMatch,
            nowMs = now,
            rightSideNoCrestFallback = false,
            enableFloat = false,
            pillDisplayMode = PillDisplayMode.TEXT_TEAMS_AND_SCORE
        )

        val steadyBig = JSONObject(steady.jsonString)
            .getJSONObject("param_v2")
            .getJSONObject("param_island")
            .getJSONObject("bigIslandArea")
        val leftSteady = steadyBig.getJSONObject("imageTextInfoLeft")
        val rightSteady = steadyBig.getJSONObject("imageTextInfoRight")

        assertEquals(1, leftSteady.getInt("type"))
        assertEquals("miui.focus.pic_blank", leftSteady.getJSONObject("picInfo").getString("pic"))
        assertEquals(2, rightSteady.getInt("type"))
        assertFalse(rightSteady.has("picInfo"))
        assertEquals("INT 2", leftSteady.getJSONObject("textInfo").getString("title"))
        assertEquals("1 MIL", rightSteady.getJSONObject("textInfo").getString("title"))

        val homeGoalMatch = sampleMatch(now, highlightSide = EventSide.HOME, highlightUntilMs = now + 6000L)
        val goalPayload = MatchIslandPayloadBuilder.buildPayload(
            match = homeGoalMatch,
            nowMs = now + 500L,
            rightSideNoCrestFallback = false,
            enableFloat = false,
            pillDisplayMode = PillDisplayMode.TEXT_TEAMS_AND_SCORE
        )
        val goalBig = JSONObject(goalPayload.jsonString)
            .getJSONObject("param_v2")
            .getJSONObject("param_island")
            .getJSONObject("bigIslandArea")
        assertEquals("GOL! 2", goalBig.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo").getString("title"))
        assertTrue(goalBig.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo").getBoolean("showHighlightColor"))
        assertEquals("1 MIL", goalBig.getJSONObject("imageTextInfoRight").getJSONObject("textInfo").getString("title"))
    }

    @Test
    fun `supports right-side type 2 text fallback when enabled`() {
        val now = 1_000_000L
        val match = sampleMatch(now)
        val steady = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = now,
            rightSideNoCrestFallback = true,
            enableFloat = false
        )

        val rightSteady = JSONObject(steady.jsonString)
            .getJSONObject("param_v2")
            .getJSONObject("param_island")
            .getJSONObject("bigIslandArea")
            .getJSONObject("imageTextInfoRight")

        assertEquals(2, rightSteady.getInt("type"))
        assertFalse(rightSteady.has("picInfo"))
        assertEquals("1 • 74'", rightSteady.getJSONObject("textInfo").getString("title"))

        val awayGoalMatch = sampleMatch(now, highlightSide = EventSide.AWAY, highlightUntilMs = now + 6000L)
        val goalFallback = MatchIslandPayloadBuilder.buildPayload(
            match = awayGoalMatch,
            nowMs = now + 500L,
            rightSideNoCrestFallback = true,
            enableFloat = false
        )
        val rightGoal = JSONObject(goalFallback.jsonString)
            .getJSONObject("param_v2")
            .getJSONObject("param_island")
            .getJSONObject("bigIslandArea")
            .getJSONObject("imageTextInfoRight")
        assertEquals("1 GOL! • 74'", rightGoal.getJSONObject("textInfo").getString("title"))
        assertTrue(rightGoal.getJSONObject("textInfo").getBoolean("showHighlightColor"))
    }

    @Test
    fun `renders symmetrical EventAlertSpec mirroring for all 13 events with unique alertId in stateKey`() {
        val now = 2_000_000L
        data class ExpectedSpecCase(
            val type: MatchEventType,
            val side: EventSide,
            val expectedLabel: String,
            val expectedColor: String,
            val expectedDurationMs: Long,
            val addedMins: Int = 0
        )

        val cases = listOf(
            ExpectedSpecCase(MatchEventType.GOAL, EventSide.HOME, "GOL!", "#1D4ED8", 6_000L),
            ExpectedSpecCase(MatchEventType.GOAL, EventSide.AWAY, "GOL!", "#DC2626", 6_000L),
            ExpectedSpecCase(MatchEventType.PENALTY_AWARDED, EventSide.HOME, "RIGORE", "#F59E0B", 5_000L),
            ExpectedSpecCase(MatchEventType.PENALTY_AWARDED, EventSide.AWAY, "RIGORE", "#F59E0B", 5_000L),
            ExpectedSpecCase(MatchEventType.PENALTY_SCORED, EventSide.HOME, "GOL RIG!", "#1D4ED8", 6_000L),
            ExpectedSpecCase(MatchEventType.PENALTY_SCORED, EventSide.AWAY, "GOL RIG!", "#DC2626", 6_000L),
            ExpectedSpecCase(MatchEventType.PENALTY_MISSED, EventSide.HOME, "RIG NO", "#FB7185", 5_000L),
            ExpectedSpecCase(MatchEventType.PENALTY_MISSED, EventSide.AWAY, "RIG NO", "#FB7185", 5_000L),
            ExpectedSpecCase(MatchEventType.VAR_CHECK, EventSide.HOME, "VAR?", "#A855F7", 5_000L),
            ExpectedSpecCase(MatchEventType.VAR_CHECK, EventSide.AWAY, "VAR?", "#A855F7", 5_000L),
            ExpectedSpecCase(MatchEventType.VAR_CHECK, EventSide.NEUTRAL, "VAR?", "#A855F7", 5_000L),
            ExpectedSpecCase(MatchEventType.VAR_DISALLOWED, EventSide.HOME, "NO GOL", "#F97316", 5_000L),
            ExpectedSpecCase(MatchEventType.VAR_DISALLOWED, EventSide.AWAY, "NO GOL", "#F97316", 5_000L),
            ExpectedSpecCase(MatchEventType.VAR_PENALTY, EventSide.HOME, "RIG VAR", "#EC4899", 5_000L),
            ExpectedSpecCase(MatchEventType.VAR_PENALTY, EventSide.AWAY, "RIG VAR", "#EC4899", 5_000L),
            ExpectedSpecCase(MatchEventType.YELLOW_CARD, EventSide.HOME, "GIALLO", "#FACC15", 4_000L),
            ExpectedSpecCase(MatchEventType.YELLOW_CARD, EventSide.AWAY, "GIALLO", "#FACC15", 4_000L),
            ExpectedSpecCase(MatchEventType.RED_CARD, EventSide.HOME, "ROSSO", "#EF4444", 5_000L),
            ExpectedSpecCase(MatchEventType.RED_CARD, EventSide.AWAY, "ROSSO", "#EF4444", 5_000L),
            ExpectedSpecCase(MatchEventType.SUBSTITUTION, EventSide.HOME, "CAMBIO", "#38BDF8", 4_000L),
            ExpectedSpecCase(MatchEventType.SUBSTITUTION, EventSide.AWAY, "CAMBIO", "#38BDF8", 4_000L),
            ExpectedSpecCase(MatchEventType.ADDED_TIME, EventSide.NEUTRAL, "+5'", "#14B8A6", 4_000L, addedMins = 5),
            ExpectedSpecCase(MatchEventType.HALFTIME, EventSide.NEUTRAL, "HT", "#38BDF8", 5_000L),
            ExpectedSpecCase(MatchEventType.FULLTIME, EventSide.NEUTRAL, "FT", "#E2E8F0", 6_000L)
        )

        assertEquals(13, MatchIslandPayloadBuilder.EVENT_ALERT_SPECS.size)

        cases.forEach { spec ->
            val alert = MatchIslandPayloadBuilder.createPillEventAlert(
                eventType = spec.type,
                side = spec.side,
                homeColorHex = "#1D4ED8",
                awayColorHex = "#DC2626",
                addedMinutes = spec.addedMins,
                goalDurationMs = 6_000L,
                nowMs = now
            )!!
            assertEquals(spec.expectedLabel, alert.label)
            assertEquals(spec.expectedColor, alert.colorHex)
            assertEquals(now + spec.expectedDurationMs, alert.expiresAtMs)

            val match = sampleMatch(now).copy(activePillAlert = alert)
            val activePayload = MatchIslandPayloadBuilder.buildPayload(
                match = match,
                nowMs = now + 500L,
                rightSideNoCrestFallback = false,
                enableFloat = false,
                pillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
            )
            assertFalse(activePayload.enableFloat)
            assertTrue(activePayload.dedupKey.contains(alert.alertId.toString()))

            val paramV2 = JSONObject(activePayload.jsonString).getJSONObject("param_v2")
            assertFalse("enableFloat must stay false during ${spec.type} (${spec.side})", paramV2.getBoolean("enableFloat"))
            assertFalse("islandFirstFloat must stay false for ${spec.type}", paramV2.getBoolean("islandFirstFloat"))

            val paramIsland = paramV2.getJSONObject("param_island")
            assertEquals(spec.expectedColor, paramIsland.getString("highlightColor"))
            assertEquals(spec.expectedLabel, activePayload.activeAlertLabel)

            val bigArea = paramIsland.getJSONObject("bigIslandArea")
            val leftText = bigArea.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo")
            val rightText = bigArea.getJSONObject("imageTextInfoRight").getJSONObject("textInfo")

            when (spec.side) {
                EventSide.HOME -> {
                    assertEquals("${spec.expectedLabel} 2", leftText.getString("title"))
                    assertEquals("1", rightText.getString("title"))
                    assertTrue(leftText.getBoolean("showHighlightColor"))
                    assertFalse(rightText.getBoolean("showHighlightColor"))
                }
                EventSide.AWAY -> {
                    assertEquals("2", leftText.getString("title"))
                    assertEquals("1 ${spec.expectedLabel}", rightText.getString("title"))
                    assertFalse(leftText.getBoolean("showHighlightColor"))
                    assertTrue(rightText.getBoolean("showHighlightColor"))
                }
                EventSide.NEUTRAL -> {
                    assertEquals("${spec.expectedLabel} 2", leftText.getString("title"))
                    assertEquals("1 ${spec.expectedLabel}", rightText.getString("title"))
                    assertTrue(leftText.getBoolean("showHighlightColor"))
                    assertTrue(rightText.getBoolean("showHighlightColor"))
                }
            }

            // Expired alert auto-reverts to clean score without float
            val expiredPayload = MatchIslandPayloadBuilder.buildPayload(
                match = match,
                nowMs = now + spec.expectedDurationMs + 500L,
                rightSideNoCrestFallback = false,
                enableFloat = false,
                pillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
            )
            val expiredV2 = JSONObject(expiredPayload.jsonString).getJSONObject("param_v2")
            assertFalse(expiredPayload.enableFloat)
            assertFalse(expiredV2.getBoolean("enableFloat"))
            assertEquals("2", expiredPayload.leftTitle)
            assertEquals("1", expiredPayload.rightTitle)
            assertEquals(null, expiredPayload.activeAlertLabel)
        }
    }

    @Test
    fun `unique alertId forces distinct stateKey across rapid back-to-back alerts like RIGORE then RIG VAR`() {
        val now = 3_000_000L
        val penAwarded = MatchIslandPayloadBuilder.createPillEventAlert(
            eventType = MatchEventType.PENALTY_AWARDED,
            side = EventSide.HOME,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            nowMs = now
        )!!
        val varPenaltySameTs = MatchIslandPayloadBuilder.createPillEventAlert(
            eventType = MatchEventType.VAR_PENALTY,
            side = EventSide.HOME,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            nowMs = now
        )!!
        val repeatedVarSameTs = MatchIslandPayloadBuilder.createPillEventAlert(
            eventType = MatchEventType.VAR_PENALTY,
            side = EventSide.HOME,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            nowMs = now
        )!!

        assertNotEquals(penAwarded.alertId, varPenaltySameTs.alertId)
        assertNotEquals(varPenaltySameTs.alertId, repeatedVarSameTs.alertId)

        val payload1 = MatchIslandPayloadBuilder.buildPayload(
            match = sampleMatch(now).copy(activePillAlert = penAwarded),
            nowMs = now + 200L,
            rightSideNoCrestFallback = false
        )
        val payload2 = MatchIslandPayloadBuilder.buildPayload(
            match = sampleMatch(now).copy(activePillAlert = varPenaltySameTs),
            nowMs = now + 200L,
            rightSideNoCrestFallback = false
        )
        val payload3 = MatchIslandPayloadBuilder.buildPayload(
            match = sampleMatch(now).copy(activePillAlert = repeatedVarSameTs),
            nowMs = now + 200L,
            rightSideNoCrestFallback = false
        )
        assertNotEquals(payload1.dedupKey, payload2.dedupKey)
        assertNotEquals(payload2.dedupKey, payload3.dedupKey)
    }

    @Test
    fun `includes substitution player and minute in expanded team event highlights`() {
        val now = 5_000_000L
        val match = sampleMatch(now).copy(
            timeline = listOf(
                MatchEvent(
                    id = "sub_1",
                    type = MatchEventType.SUBSTITUTION,
                    side = EventSide.HOME,
                    minuteDisplay = "72'",
                    description = "Beto for Calvert-Lewin",
                    timestampMs = now
                )
            )
        )

        val highlights = IslandMatchHighlightsFormatter.formatTeamHighlights(match)

        assertTrue(highlights.homeText.contains("🔄 72' Beto for Calvert-Lewin"))
    }

    @Test
    fun `pill highlights sort recent goals cards and substitutions before first half events`() {
        val now = 5_500_000L
        val match = sampleMatch(now).copy(
            timeline = listOf(
                MatchEvent("old_goal", MatchEventType.GOAL, EventSide.HOME, "32'", "Lautaro", now + 5),
                MatchEvent("recent_yellow", MatchEventType.YELLOW_CARD, EventSide.HOME, "85'", "Barella", now + 4),
                MatchEvent("recent_sub", MatchEventType.SUBSTITUTION, EventSide.HOME, "86'", "Frattesi", now + 3),
                MatchEvent("old_away_goal", MatchEventType.GOAL, EventSide.AWAY, "18'", "Leao", now + 2),
                MatchEvent("recent_red", MatchEventType.RED_CARD, EventSide.AWAY, "84'", "Theo Hernandez", now + 1)
            )
        )

        val highlights = IslandMatchHighlightsFormatter.formatTeamHighlights(match)
        val payload = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = now,
            rightSideNoCrestFallback = false
        )

        assertEquals("🔄 86' Frattesi\n🟨 85' Barella", highlights.homeText)
        assertEquals("🟥 84' Theo Hernandez\n⚽ 18' Leao", highlights.awayText)
        assertTrue(payload.dedupKey.contains(highlights.homeText))
        assertTrue(payload.dedupKey.contains(highlights.awayText))
    }

    @Test
    fun `expanded center badge never duplicates FT into FT bull FT or HT into HT bull HT`() {
        val now = 4_000_000L
        val ftAlert = MatchIslandPayloadBuilder.createPillEventAlert(
            eventType = MatchEventType.FULLTIME,
            side = EventSide.NEUTRAL,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            nowMs = now
        )!!
        val ftMatch = sampleMatch(now).copy(
            period = MatchPeriod.FULL_TIME,
            anchorMinute = 90,
            activePillAlert = ftAlert
        )
        val ftClock = MatchClock.computeDisplay(ftMatch, now + 500L)
        val ftBadge = MatchIslandNotifier.formatCenterBadgeText(ftMatch, ftAlert, ftClock)
        assertEquals("FT", ftBadge)
        assertFalse(ftBadge.contains("FT • FT"))

        val htAlert = MatchIslandPayloadBuilder.createPillEventAlert(
            eventType = MatchEventType.HALFTIME,
            side = EventSide.NEUTRAL,
            homeColorHex = "#1D4ED8",
            awayColorHex = "#DC2626",
            nowMs = now
        )!!
        val htMatch = sampleMatch(now).copy(
            period = MatchPeriod.HALF_TIME,
            anchorMinute = 45,
            activePillAlert = htAlert
        )
        val htClock = MatchClock.computeDisplay(htMatch, now + 500L)
        val htBadge = MatchIslandNotifier.formatCenterBadgeText(htMatch, htAlert, htClock)
        assertEquals("HT", htBadge)
        assertFalse(htBadge.contains("HT • HT"))
    }

    @Test
    fun `sliding window 2-line highlights keeps newest on top without Ammonito and formats penalty missed cleanly`() {
        val now = 5_000_000L
        val match = sampleMatch(now).copy(
            timeline = listOf(
                MatchEvent("3", MatchEventType.GOAL, EventSide.HOME, "54'", "M. Thuram", now + 3),
                MatchEvent("2", MatchEventType.YELLOW_CARD, EventSide.HOME, "35'", "Ammonito C. Augusto", now + 2),
                MatchEvent("1", MatchEventType.GOAL, EventSide.HOME, "20'", "Lautaro", now + 1),
                MatchEvent("4", MatchEventType.PENALTY_MISSED, EventSide.AWAY, "72'", "Rigore sbagliato (Lautaro)", now + 4),
                MatchEvent("5", MatchEventType.PENALTY_SCORED, EventSide.AWAY, "45+3'", "P. Sucic", now + 1)
            )
        )
        val highlights = IslandMatchHighlightsFormatter.formatTeamHighlights(match)
        assertEquals("⚽ 54' M. Thuram\n🟨 35' C. Augusto", highlights.homeText)
        assertFalse(highlights.homeText.contains("Ammonito", ignoreCase = true))
        assertFalse(highlights.homeText.contains("Lautaro"))
        assertEquals("❌ 72' Rig. Lautaro\n⚽ 45+3' P. Sucic (Rig.)", highlights.awayText)
    }
}
