package com.livematch.island.island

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
    fun `builds valid param_v2 JSON with mandatory miui_focus_pic prefix and small dual crest`() {
        val now = 1_000_000L
        val match = sampleMatch(now)
        val result = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = now,
            rightSideNoCrestFallback = false,
            enableFloat = false,
            totalMatchCount = 1
        )

        val root = JSONObject(result.jsonString)
        val paramV2 = root.getJSONObject("param_v2")
        assertFalse(paramV2.getBoolean("enableFloat"))
        assertFalse(paramV2.getBoolean("islandFirstFloat"))
        assertTrue(paramV2.getBoolean("updatable"))

        val paramIsland = paramV2.getJSONObject("param_island")
        val bigArea = paramIsland.getJSONObject("bigIslandArea")
        val left = bigArea.getJSONObject("imageTextInfoLeft")
        val right = bigArea.getJSONObject("imageTextInfoRight")

        assertEquals(1, left.getInt("type"))
        assertEquals(1, right.getInt("type"))

        val leftPic = left.getJSONObject("picInfo").getString("pic")
        val rightPic = right.getJSONObject("picInfo").getString("pic")
        val smallPic = paramIsland.getJSONObject("smallIslandArea").getJSONObject("picInfo").getString("pic")

        assertTrue(leftPic.startsWith("miui.focus.pic_"))
        assertTrue(rightPic.startsWith("miui.focus.pic_"))
        assertTrue(smallPic.startsWith("miui.focus.pic_"))
        assertEquals("miui.focus.pic_home", leftPic)
        assertEquals("miui.focus.pic_away", rightPic)
        assertEquals("miui.focus.pic_small", smallPic)
        assertEquals("2", left.getJSONObject("textInfo").getString("title"))
        assertEquals("1", right.getJSONObject("textInfo").getString("title"))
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
            totalMatchCount = 2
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
        assertEquals("GOL! 1", rightText.getString("title"))
        assertTrue(rightText.getBoolean("showHighlightColor"))

        val smallPic = paramIsland.getJSONObject("smallIslandArea").getJSONObject("picInfo").getString("pic")
        assertEquals("miui.focus.pic_away", smallPic)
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
        assertEquals("GOL! 1 • 74'", rightGoal.getJSONObject("textInfo").getString("title"))
        assertTrue(rightGoal.getJSONObject("textInfo").getBoolean("showHighlightColor"))
    }
}
