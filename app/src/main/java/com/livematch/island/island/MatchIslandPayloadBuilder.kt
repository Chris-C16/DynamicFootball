package com.livematch.island.island

import com.livematch.island.engine.MatchClock
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import org.json.JSONObject

data class IslandPayloadResult(
    val jsonString: String,
    val ticker: String,
    val aodTitle: String,
    val leftTitle: String,
    val rightTitle: String,
    val highlightColorHex: String,
    val isHomeHighlight: Boolean,
    val isAwayHighlight: Boolean,
    val smallIslandPicKey: String,
    val isFirstFloat: Boolean,
    val dedupKey: String
)

object MatchIslandPayloadBuilder {

    const val EXTRA_FOCUS_PARAM = "miui.focus.param"
    const val EXTRA_FOCUS_PICS = "miui.focus.pics"
    const val EXTRA_FOCUS_RV = "miui.focus.rv"
    const val PIC_HOME_KEY = "miui.focus.pic_home"
    const val PIC_AWAY_KEY = "miui.focus.pic_away"
    const val PIC_SMALL_KEY = "miui.focus.pic_small"

    fun buildPayload(
        match: LiveMatch,
        nowMs: Long,
        rightSideNoCrestFallback: Boolean,
        enableFloat: Boolean,
        totalMatchCount: Int = 1
    ): IslandPayloadResult {
        val clock = MatchClock.computeDisplay(match, nowMs)
        val minuteText = clock.label

        val isGoalHighlight = match.isGoalHighlightActive(nowMs)
        val homeHighlight = isGoalHighlight && match.goalHighlightSide == EventSide.HOME
        val awayHighlight = isGoalHighlight && match.goalHighlightSide == EventSide.AWAY
        val floatActive = enableFloat || isGoalHighlight

        val highlightColorHex = when {
            awayHighlight -> match.awayColorHex
            homeHighlight -> match.homeColorHex
            match.lastGoalSide == EventSide.AWAY -> match.awayColorHex
            else -> match.homeColorHex
        }

        // Durante i 6s di alert gol mostra "GOL! <punteggio>", poi ripristina il numero gol pulito
        val leftTitle = if (homeHighlight) "GOL! ${match.homeScore}" else match.homeScore.toString()
        val rightTitle = when {
            rightSideNoCrestFallback && awayHighlight -> "GOL! ${match.awayScore} • $minuteText"
            rightSideNoCrestFallback -> "${match.awayScore} • $minuteText"
            awayHighlight -> "GOL! ${match.awayScore}"
            else -> match.awayScore.toString()
        }

        // In stato normale smallIslandArea mostra i due mini-stemmi affiancati; al gol evidenzia la squadra che segna
        val smallIslandPicKey = when {
            awayHighlight -> PIC_AWAY_KEY
            homeHighlight -> PIC_HOME_KEY
            else -> PIC_SMALL_KEY
        }

        val aodTitle = "${match.homeTeam} ${match.homeScore} - ${match.awayScore} ${match.awayTeam}"
        val ticker = if (isGoalHighlight) {
            "GOL! $aodTitle • ${match.latestEventSummary()}"
        } else {
            "$aodTitle • $minuteText"
        }

        val leftNode = JSONObject().apply {
            put("type", 1)
            put(
                "picInfo",
                JSONObject().apply {
                    put("type", 1)
                    put("pic", PIC_HOME_KEY)
                }
            )
            put(
                "textInfo",
                JSONObject().apply {
                    put("title", leftTitle)
                    put("showHighlightColor", homeHighlight)
                }
            )
        }

        val rightNode = if (rightSideNoCrestFallback) {
            JSONObject().apply {
                put("type", 2)
                put(
                    "textInfo",
                    JSONObject().apply {
                        put("title", rightTitle)
                        put("showHighlightColor", awayHighlight)
                    }
                )
            }
        } else {
            JSONObject().apply {
                put("type", 1)
                put(
                    "picInfo",
                    JSONObject().apply {
                        put("type", 1)
                        put("pic", PIC_AWAY_KEY)
                    }
                )
                put(
                    "textInfo",
                    JSONObject().apply {
                        put("title", rightTitle)
                        put("showHighlightColor", awayHighlight)
                    }
                )
            }
        }

        val bigIslandArea = JSONObject().apply {
            put("imageTextInfoLeft", leftNode)
            put("imageTextInfoRight", rightNode)
        }

        val smallIslandArea = JSONObject().apply {
            put(
                "picInfo",
                JSONObject().apply {
                    put("type", 1)
                    put("pic", smallIslandPicKey)
                }
            )
        }

        val paramIsland = JSONObject().apply {
            put("islandProperty", 1)
            put("highlightColor", highlightColorHex)
            put("bigIslandArea", bigIslandArea)
            put("smallIslandArea", smallIslandArea)
        }

        val paramV2 = JSONObject().apply {
            put("protocol", 1)
            put("business", "sport")
            put("islandFirstFloat", floatActive)
            put("enableFloat", floatActive)
            put("updatable", true)
            put("ticker", ticker)
            put("aodTitle", aodTitle)
            put("param_island", paramIsland)
        }

        val root = JSONObject().apply {
            put("param_v2", paramV2)
        }

        val dedupKey = listOf(
            match.id,
            "${match.homeScore}-${match.awayScore}",
            minuteText,
            homeHighlight.toString(),
            awayHighlight.toString(),
            rightSideNoCrestFallback.toString(),
            floatActive.toString(),
            (totalMatchCount >= 2).toString(),
            match.latestEventSummary(),
            match.latestEvent()?.type?.name.orEmpty(),
            match.competitionHeaderText(),
            match.homeRank?.toString().orEmpty(),
            match.awayRank?.toString().orEmpty(),
            match.isKnockout.toString(),
            match.homeColorHex,
            match.awayColorHex
        ).joinToString("|")

        return IslandPayloadResult(
            jsonString = root.toString(),
            ticker = ticker,
            aodTitle = aodTitle,
            leftTitle = leftTitle,
            rightTitle = rightTitle,
            highlightColorHex = highlightColorHex,
            isHomeHighlight = homeHighlight,
            isAwayHighlight = awayHighlight,
            smallIslandPicKey = smallIslandPicKey,
            isFirstFloat = floatActive,
            dedupKey = dedupKey
        )
    }
}
