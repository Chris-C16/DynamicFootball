package com.livematch.island.island

import com.livematch.island.PillDisplayMode
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.PillEventAlert
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `keeps goal highlight inside collapsed pill without forcing external banner popup`() {
        val now = 1_000_000L
        val match = sampleMatch(now, highlightSide = EventSide.AWAY, highlightUntilMs = now + 6000L)
        val result = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = now + 1000L,
            rightSideNoCrestFallback = false,
            enableFloat = false,
            totalMatchCount = 2,
            pillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
        )

        val root = JSONObject(result.jsonString)
        val paramV2 = root.getJSONObject("param_v2")
        assertTrue(paramV2.getBoolean("enableFloat"))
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
    fun `renders symmetrical PillEventAlert mirroring for all 7 events on HOME, AWAY and NEUTRAL sides`() {
        val now = 2_000_000L
        data class AlertSpec(
            val type: MatchEventType,
            val side: EventSide,
            val label: String,
            val color: String
        )
        val specs = listOf(
            AlertSpec(MatchEventType.GOAL, EventSide.HOME, "GOL!", "#1D4ED8"),
            AlertSpec(MatchEventType.GOAL, EventSide.AWAY, "GOL!", "#DC2626"),
            AlertSpec(MatchEventType.YELLOW_CARD, EventSide.HOME, "GIALLO", "#FACC15"),
            AlertSpec(MatchEventType.YELLOW_CARD, EventSide.AWAY, "GIALLO", "#FACC15"),
            AlertSpec(MatchEventType.RED_CARD, EventSide.HOME, "ROSSO", "#EF4444"),
            AlertSpec(MatchEventType.RED_CARD, EventSide.AWAY, "ROSSO", "#EF4444"),
            AlertSpec(MatchEventType.DOUBLE_YELLOW, EventSide.HOME, "ROSSO", "#EF4444"),
            AlertSpec(MatchEventType.DOUBLE_YELLOW, EventSide.AWAY, "ROSSO", "#EF4444"),
            AlertSpec(MatchEventType.SUBSTITUTION, EventSide.HOME, "CAMBIO", "#38BDF8"),
            AlertSpec(MatchEventType.SUBSTITUTION, EventSide.AWAY, "CAMBIO", "#38BDF8"),
            AlertSpec(MatchEventType.VAR_CHECK, EventSide.HOME, "VAR?", "#A855F7"),
            AlertSpec(MatchEventType.VAR_CHECK, EventSide.AWAY, "VAR?", "#A855F7"),
            AlertSpec(MatchEventType.VAR_CHECK, EventSide.NEUTRAL, "VAR?", "#A855F7"),
            AlertSpec(MatchEventType.VAR_DISALLOWED, EventSide.HOME, "VAR", "#F97316"),
            AlertSpec(MatchEventType.VAR_DISALLOWED, EventSide.AWAY, "VAR", "#F97316"),
            AlertSpec(MatchEventType.VAR_DISALLOWED, EventSide.NEUTRAL, "VAR", "#F97316"),
            AlertSpec(MatchEventType.PENALTY_AWARDED, EventSide.HOME, "RIGORE", "#F59E0B"),
            AlertSpec(MatchEventType.PENALTY_AWARDED, EventSide.AWAY, "RIGORE", "#F59E0B"),
            AlertSpec(MatchEventType.VAR_PENALTY, EventSide.HOME, "RIG VAR", "#EC4899"),
            AlertSpec(MatchEventType.VAR_PENALTY, EventSide.AWAY, "RIG VAR", "#EC4899"),
            AlertSpec(MatchEventType.ADDED_TIME, EventSide.NEUTRAL, "+5'", "#14B8A6"),
            AlertSpec(MatchEventType.FULLTIME, EventSide.NEUTRAL, "FT", "#E2E8F0")
        )

        specs.forEach { spec ->
            val alert = PillEventAlert(
                type = spec.type,
                side = spec.side,
                label = spec.label,
                colorHex = spec.color,
                untilMs = now + 4000L
            )
            val match = sampleMatch(now).copy(activePillAlert = alert)
            val activePayload = MatchIslandPayloadBuilder.buildPayload(
                match = match,
                nowMs = now + 500L,
                rightSideNoCrestFallback = false,
                enableFloat = false,
                pillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
            )
            val paramV2 = JSONObject(activePayload.jsonString).getJSONObject("param_v2")
            assertTrue("enableFloat should be true during ${spec.type} (${spec.side})", paramV2.getBoolean("enableFloat"))
            assertFalse("islandFirstFloat must stay false for ${spec.type}", paramV2.getBoolean("islandFirstFloat"))

            val paramIsland = paramV2.getJSONObject("param_island")
            assertEquals(spec.color, paramIsland.getString("highlightColor"))
            assertEquals(spec.label, activePayload.activeAlertLabel)

            val bigArea = paramIsland.getJSONObject("bigIslandArea")
            val leftText = bigArea.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo")
            val rightText = bigArea.getJSONObject("imageTextInfoRight").getJSONObject("textInfo")

            when (spec.side) {
                EventSide.HOME -> {
                    assertEquals("${spec.label} 2", leftText.getString("title"))
                    assertEquals("1", rightText.getString("title"))
                    assertTrue(leftText.getBoolean("showHighlightColor"))
                    assertFalse(rightText.getBoolean("showHighlightColor"))
                }
                EventSide.AWAY -> {
                    assertEquals("2", leftText.getString("title"))
                    assertEquals("1 ${spec.label}", rightText.getString("title"))
                    assertFalse(leftText.getBoolean("showHighlightColor"))
                    assertTrue(rightText.getBoolean("showHighlightColor"))
                }
                EventSide.NEUTRAL -> {
                    assertEquals("${spec.label} 2", leftText.getString("title"))
                    assertEquals("1 ${spec.label}", rightText.getString("title"))
                    assertTrue(leftText.getBoolean("showHighlightColor"))
                    assertTrue(rightText.getBoolean("showHighlightColor"))
                }
            }

            // Expired alert auto-reverts to clean score without float
            val expiredPayload = MatchIslandPayloadBuilder.buildPayload(
                match = match,
                nowMs = now + 4500L,
                rightSideNoCrestFallback = false,
                enableFloat = false,
                pillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
            )
            val expiredV2 = JSONObject(expiredPayload.jsonString).getJSONObject("param_v2")
            assertFalse(expiredV2.getBoolean("enableFloat"))
            assertEquals("2", expiredPayload.leftTitle)
            assertEquals("1", expiredPayload.rightTitle)
            assertEquals(null, expiredPayload.activeAlertLabel)
        }
    }
}
