package com.livematch.island.island

import com.livematch.island.PillDisplayMode
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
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
    fun `builds valid HyperOS 3 param_v2 JSON with crests mode, order, timeout and smallIslandArea combinePicInfo`() {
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
        assertFalse(paramV2.getBoolean("enableFloat"))
        assertFalse(paramV2.getBoolean("islandFirstFloat"))
        assertTrue(paramV2.getBoolean("isShowNotification"))
        assertTrue(paramV2.getBoolean("updatable"))

        val paramIsland = paramV2.getJSONObject("param_island")
        assertEquals(1, paramIsland.getInt("islandProperty"))
        assertEquals(1, paramIsland.getInt("islandOrder"))
        assertEquals(0, paramIsland.getInt("islandTimeout"))

        val bigArea = paramIsland.getJSONObject("bigIslandArea")
        val left = bigArea.getJSONObject("imageTextInfoLeft")
        val right = bigArea.getJSONObject("imageTextInfoRight")

        assertEquals(1, left.getInt("type"))
        assertEquals(1, right.getInt("type"))
        assertEquals("miui.focus.pic_home", left.getJSONObject("picInfo").getString("pic"))
        assertEquals("miui.focus.pic_away", right.getJSONObject("picInfo").getString("pic"))
        assertEquals("2", left.getJSONObject("textInfo").getString("title"))
        assertEquals("1", right.getJSONObject("textInfo").getString("title"))

        val smallArea = paramIsland.getJSONObject("smallIslandArea")
        val smallPic = smallArea.getJSONObject("combinePicInfo")
            .getJSONObject("picInfo")
            .getString("pic")
        val smallText = smallArea.getJSONObject("textInfo")
        assertTrue(smallPic.startsWith("miui.focus.pic_"))
        assertEquals("miui.focus.pic_home", smallPic)
        assertEquals("2-1", smallText.getString("title"))
        assertFalse(smallText.getBoolean("showHighlightColor"))
    }

    @Test
    fun `applies goal highlight color, GOL plus score, islandFirstFloat and smallIslandArea for away goal`() {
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
        assertTrue(paramV2.getBoolean("enableFloat"))
        assertTrue(paramV2.getBoolean("islandFirstFloat"))

        val paramIsland = paramV2.getJSONObject("param_island")
        assertEquals("#DC2626", paramIsland.getString("highlightColor"))

        val bigArea = paramIsland.getJSONObject("bigIslandArea")
        val leftText = bigArea.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo")
        val rightText = bigArea.getJSONObject("imageTextInfoRight").getJSONObject("textInfo")

        assertEquals("2", leftText.getString("title"))
        assertFalse(leftText.getBoolean("showHighlightColor"))
        assertEquals("1 GOL!", rightText.getString("title"))
        assertTrue(rightText.getBoolean("showHighlightColor"))

        val smallArea = paramIsland.getJSONObject("smallIslandArea")
        val smallPic = smallArea.getJSONObject("combinePicInfo").getJSONObject("picInfo").getString("pic")
        assertEquals("miui.focus.pic_away", smallPic)
        assertEquals("2-1", smallArea.getJSONObject("textInfo").getString("title"))
        assertTrue(smallArea.getJSONObject("textInfo").getBoolean("showHighlightColor"))
    }

    @Test
    fun `builds pure text teams mode TEXT_TEAMS_AND_SCORE cleanly for maximum HyperOS 3 compatibility`() {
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

        assertEquals(2, leftSteady.getInt("type"))
        assertEquals(2, rightSteady.getInt("type"))
        assertFalse(leftSteady.has("picInfo"))
        assertFalse(rightSteady.has("picInfo"))
        assertEquals("INT 2", leftSteady.getJSONObject("textInfo").getString("title"))
        assertEquals("1 MIL", rightSteady.getJSONObject("textInfo").getString("title"))

        val homeGoalMatch = sampleMatch(now, highlightSide = EventSide.HOME, highlightUntilMs = now + 6000L)
        val goalPayload = MatchIslandPayloadBuilder.buildPayload(
            match = homeGoalMatch,
            nowMs = now + 500L,
            rightSideNoCrestFallback = false,
            enableFloat = true,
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
            enableFloat = true
        )
        val rightGoal = JSONObject(goalFallback.jsonString)
            .getJSONObject("param_v2")
            .getJSONObject("param_island")
            .getJSONObject("bigIslandArea")
            .getJSONObject("imageTextInfoRight")
        assertEquals("1 GOL! • 74'", rightGoal.getJSONObject("textInfo").getString("title"))
        assertTrue(rightGoal.getJSONObject("textInfo").getBoolean("showHighlightColor"))
    }
}
