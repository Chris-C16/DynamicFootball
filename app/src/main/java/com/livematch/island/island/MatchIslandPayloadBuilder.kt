package com.livematch.island.island

import com.livematch.island.PillDisplayMode
import com.livematch.island.engine.MatchClock
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.PillEventAlert
import org.json.JSONObject

data class IslandPayloadResult(
    val jsonString: String,
    val customJsonString: String,
    val ticker: String,
    val aodTitle: String,
    val leftTitle: String,
    val rightTitle: String,
    val highlightColorHex: String,
    val isHomeHighlight: Boolean,
    val isAwayHighlight: Boolean,
    val activeAlertLabel: String?,
    val smallIslandPicKey: String,
    val isFirstFloat: Boolean,
    val dedupKey: String
)

object MatchIslandPayloadBuilder {

    const val EXTRA_FOCUS_PARAM = "miui.focus.param"
    const val EXTRA_FOCUS_PARAM_CUSTOM = "miui.focus.param.custom"
    const val EXTRA_FOCUS_PICS = "miui.focus.pics"
    const val EXTRA_FOCUS_RV = "miui.focus.rv"
    const val EXTRA_FOCUS_RV_ISLAND_EXPAND = "miui.focus.rv.island.expand"
    const val PIC_HOME_KEY = "miui.focus.pic_home"
    const val PIC_AWAY_KEY = "miui.focus.pic_away"
    const val PIC_SMALL_KEY = "miui.focus.pic_small"
    const val PIC_BLANK_KEY = "miui.focus.pic_blank"

    internal data class PillMirrorText(
        val leftTitle: String,
        val rightTitle: String,
        val homeHighlighted: Boolean,
        val awayHighlighted: Boolean
    )

    internal fun buildSymmetricalMirrorText(
        match: LiveMatch,
        activeAlert: PillEventAlert?,
        minuteText: String,
        rightSideNoCrestFallback: Boolean,
        pillDisplayMode: PillDisplayMode
    ): PillMirrorText {
        val label = activeAlert?.label?.takeIf { it.isNotBlank() }
        val homeHl = activeAlert != null && label != null &&
            (activeAlert.side == EventSide.HOME || activeAlert.side == EventSide.NEUTRAL)
        val awayHl = activeAlert != null && label != null &&
            (activeAlert.side == EventSide.AWAY || activeAlert.side == EventSide.NEUTRAL)

        // Specchiatura simmetrica attorno alla fotocamera:
        // Sinistra (Casa): [StemmaCasa] + "$label $homeScore" verso la fotocamera
        // Destra (Ospite): "$awayScore $label" verso la fotocamera + [StemmaOspite]
        val leftTitle = when {
            homeHl -> "$label ${match.homeScore}"
            pillDisplayMode == PillDisplayMode.TEXT_TEAMS_AND_SCORE -> "${match.homeCode} ${match.homeScore}"
            else -> match.homeScore.toString()
        }

        val rightTitle = when {
            rightSideNoCrestFallback && awayHl -> "${match.awayScore} $label • $minuteText"
            rightSideNoCrestFallback -> "${match.awayScore} • $minuteText"
            awayHl -> "${match.awayScore} $label"
            pillDisplayMode == PillDisplayMode.TEXT_TEAMS_AND_SCORE -> "${match.awayScore} ${match.awayCode}"
            else -> match.awayScore.toString()
        }

        return PillMirrorText(
            leftTitle = leftTitle,
            rightTitle = rightTitle,
            homeHighlighted = homeHl,
            awayHighlighted = awayHl
        )
    }

    fun buildPayload(
        match: LiveMatch,
        nowMs: Long,
        rightSideNoCrestFallback: Boolean,
        enableFloat: Boolean = false,
        totalMatchCount: Int = 1,
        pillDisplayMode: PillDisplayMode = PillDisplayMode.CRESTS_AND_SCORE
    ): IslandPayloadResult {
        val clock = MatchClock.computeDisplay(match, nowMs)
        val minuteText = clock.label

        val activeAlert = match.activeAlertAt(nowMs)
        val mirror = buildSymmetricalMirrorText(
            match = match,
            activeAlert = activeAlert,
            minuteText = minuteText,
            rightSideNoCrestFallback = rightSideNoCrestFallback,
            pillDisplayMode = pillDisplayMode
        )
        val homeHighlight = mirror.homeHighlighted
        val awayHighlight = mirror.awayHighlighted

        // Mai aprire banner esterni full card: effetti e testo restano dentro la mini-pillola attorno alla fotocamera
        val islandFirstFloat = false
        val floatActive = enableFloat || activeAlert != null

        val highlightColorHex = activeAlert?.colorHex ?: when {
            match.lastGoalSide == EventSide.AWAY -> match.awayColorHex
            else -> match.homeColorHex
        }

        val leftTitle = mirror.leftTitle
        val rightTitle = mirror.rightTitle

        val smallIslandPicKey = when {
            activeAlert?.side == EventSide.AWAY -> PIC_AWAY_KEY
            activeAlert?.side == EventSide.HOME -> PIC_HOME_KEY
            else -> PIC_SMALL_KEY
        }

        val ticker = "${match.homeCode} ${match.homeScore}-${match.awayScore} ${match.awayCode}"
        val aodTitle = "${match.homeTeam} ${match.homeScore} - ${match.awayScore} ${match.awayTeam}"

        val leftNode = JSONObject().apply {
            put("type", 1)
            put(
                "picInfo",
                JSONObject().apply {
                    put("type", 1)
                    put(
                        "pic",
                        if (pillDisplayMode == PillDisplayMode.TEXT_TEAMS_AND_SCORE) PIC_BLANK_KEY else PIC_HOME_KEY
                    )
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

        val rightNode = when {
            rightSideNoCrestFallback || pillDisplayMode == PillDisplayMode.TEXT_TEAMS_AND_SCORE -> {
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
            }
            else -> {
                JSONObject().apply {
                    put("type", 2)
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
            put(
                "combinePicInfo",
                JSONObject().apply {
                    put(
                        "picInfo",
                        JSONObject().apply {
                            put("type", 1)
                            put("pic", smallIslandPicKey)
                        }
                    )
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
            put("business", "livematch_football")
            put("updatable", true)
            put("islandFirstFloat", islandFirstFloat)
            put("enableFloat", floatActive)
            put("isShowNotification", true)
            put("reopen", true)
            put("aodTitle", aodTitle)
            put("aodPic", smallIslandPicKey)
            put("ticker", ticker)
            put("tickerPic", PIC_HOME_KEY)
            put("param_island", paramIsland)
        }

        val root = JSONObject().apply {
            put("param_v2", paramV2)
        }

        val customRoot = JSONObject().apply {
            put("business", "livematch_football")
            put("ticker", ticker)
            put("tickerPic", PIC_HOME_KEY)
            put("aodTitle", aodTitle)
            put("aodPic", smallIslandPicKey)
            put("updatable", true)
            put("enableFloat", floatActive)
            put("islandFirstFloat", islandFirstFloat)
            put("isShowNotification", true)
            put("reopen", true)
            put("param_island", paramIsland)
        }

        val teamHighlights = IslandMatchHighlightsFormatter.formatTeamHighlights(match)

        val dedupKey = listOf(
            match.id,
            "${match.homeScore}-${match.awayScore}",
            minuteText,
            homeHighlight.toString(),
            awayHighlight.toString(),
            activeAlert?.type?.name.orEmpty(),
            activeAlert?.label.orEmpty(),
            activeAlert?.colorHex.orEmpty(),
            pillDisplayMode.id,
            rightSideNoCrestFallback.toString(),
            floatActive.toString(),
            (totalMatchCount >= 2).toString(),
            match.latestEventSummary(),
            match.latestEvent()?.type?.name.orEmpty(),
            teamHighlights.homeText,
            teamHighlights.awayText,
            match.competitionHeaderText(),
            match.competitionLogoUrl.orEmpty(),
            match.scoreboardLeagueSlug.orEmpty(),
            match.homeRank?.toString().orEmpty(),
            match.awayRank?.toString().orEmpty(),
            match.isKnockout.toString(),
            match.homeColorHex,
            match.awayColorHex
        ).joinToString("|")

        return IslandPayloadResult(
            jsonString = root.toString(),
            customJsonString = customRoot.toString(),
            ticker = ticker,
            aodTitle = aodTitle,
            leftTitle = leftTitle,
            rightTitle = rightTitle,
            highlightColorHex = highlightColorHex,
            isHomeHighlight = homeHighlight,
            isAwayHighlight = awayHighlight,
            activeAlertLabel = activeAlert?.label,
            smallIslandPicKey = smallIslandPicKey,
            isFirstFloat = islandFirstFloat,
            dedupKey = dedupKey
        )
    }
}
