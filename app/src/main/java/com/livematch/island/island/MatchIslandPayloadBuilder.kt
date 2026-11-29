package com.livematch.island.island

import com.livematch.island.PillDisplayMode
import com.livematch.island.engine.MatchClock
import com.livematch.island.model.AlertIdGenerator
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.PillEventAlert
import org.json.JSONObject

enum class PillMirrorSide {
    HOME,
    AWAY,
    BOTH
}

data class EventAlertSpec(
    val eventType: MatchEventType,
    val label: String,
    val fixedColorHex: String?,
    val durationMs: Long,
    val allowedSides: Set<PillMirrorSide>,
    val defaultSide: PillMirrorSide
)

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
    val enableFloat: Boolean,
    val dedupKey: String
)

object MatchIslandPayloadBuilder {

    const val EXTRA_FOCUS_PARAM = "miui.focus.param"
    const val EXTRA_FOCUS_PARAM_CUSTOM = "miui.focus.param.custom"
    const val EXTRA_FOCUS_ENABLE_FLOAT = "miui.focus.enableFloat"
    const val EXTRA_FOCUS_PICS = "miui.focus.pics"
    const val EXTRA_FOCUS_RV = "miui.focus.rv"
    const val EXTRA_FOCUS_RV_ISLAND_EXPAND = "miui.focus.rv.island.expand"
    const val PIC_HOME_KEY = "miui.focus.pic_home"
    const val PIC_AWAY_KEY = "miui.focus.pic_away"
    const val PIC_SMALL_KEY = "miui.focus.pic_small"
    const val PIC_BLANK_KEY = "miui.focus.pic_blank"

    val EVENT_ALERT_SPECS: Map<MatchEventType, EventAlertSpec> = listOf(
        EventAlertSpec(
            eventType = MatchEventType.GOAL,
            label = "GOL!",
            fixedColorHex = null,
            durationMs = 6_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.PENALTY_AWARDED,
            label = "RIGORE",
            fixedColorHex = "#F59E0B",
            durationMs = 5_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.PENALTY_SCORED,
            label = "GOL RIG!",
            fixedColorHex = null,
            durationMs = 6_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.PENALTY_MISSED,
            label = "RIG NO",
            fixedColorHex = "#FB7185",
            durationMs = 5_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.VAR_CHECK,
            label = "VAR?",
            fixedColorHex = "#A855F7",
            durationMs = 5_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY, PillMirrorSide.BOTH),
            defaultSide = PillMirrorSide.BOTH
        ),
        EventAlertSpec(
            eventType = MatchEventType.VAR_DISALLOWED,
            label = "NO GOL",
            fixedColorHex = "#F97316",
            durationMs = 5_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY, PillMirrorSide.BOTH),
            defaultSide = PillMirrorSide.BOTH
        ),
        EventAlertSpec(
            eventType = MatchEventType.VAR_PENALTY,
            label = "RIG VAR",
            fixedColorHex = "#EC4899",
            durationMs = 5_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.YELLOW_CARD,
            label = "GIALLO",
            fixedColorHex = "#FACC15",
            durationMs = 4_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.RED_CARD,
            label = "ROSSO",
            fixedColorHex = "#EF4444",
            durationMs = 5_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.SUBSTITUTION,
            label = "CAMBIO",
            fixedColorHex = "#38BDF8",
            durationMs = 4_000L,
            allowedSides = setOf(PillMirrorSide.HOME, PillMirrorSide.AWAY),
            defaultSide = PillMirrorSide.HOME
        ),
        EventAlertSpec(
            eventType = MatchEventType.ADDED_TIME,
            label = "+1'",
            fixedColorHex = "#14B8A6",
            durationMs = 4_000L,
            allowedSides = setOf(PillMirrorSide.BOTH),
            defaultSide = PillMirrorSide.BOTH
        ),
        EventAlertSpec(
            eventType = MatchEventType.HALFTIME,
            label = "HT",
            fixedColorHex = "#38BDF8",
            durationMs = 5_000L,
            allowedSides = setOf(PillMirrorSide.BOTH),
            defaultSide = PillMirrorSide.BOTH
        ),
        EventAlertSpec(
            eventType = MatchEventType.FULLTIME,
            label = "FT",
            fixedColorHex = "#E2E8F0",
            durationMs = 6_000L,
            allowedSides = setOf(PillMirrorSide.BOTH),
            defaultSide = PillMirrorSide.BOTH
        )
    ).associateBy { it.eventType }

    fun resolveEventAlertSpec(eventType: MatchEventType): EventAlertSpec? {
        return when (eventType) {
            MatchEventType.DOUBLE_YELLOW -> EVENT_ALERT_SPECS[MatchEventType.RED_CARD]
            else -> EVENT_ALERT_SPECS[eventType]
        }
    }

    fun createPillEventAlert(
        eventType: MatchEventType,
        side: EventSide,
        homeColorHex: String,
        awayColorHex: String,
        addedMinutes: Int = 0,
        goalDurationMs: Long = 6_000L,
        nowMs: Long = System.currentTimeMillis()
    ): PillEventAlert? {
        val spec = resolveEventAlertSpec(eventType) ?: return null
        val resolvedMirrorSide = when {
            spec.allowedSides == setOf(PillMirrorSide.BOTH) -> PillMirrorSide.BOTH
            side == EventSide.HOME -> PillMirrorSide.HOME
            side == EventSide.AWAY -> PillMirrorSide.AWAY
            PillMirrorSide.BOTH in spec.allowedSides -> PillMirrorSide.BOTH
            else -> PillMirrorSide.BOTH
        }
        val resolvedEventSide = when (resolvedMirrorSide) {
            PillMirrorSide.HOME -> EventSide.HOME
            PillMirrorSide.AWAY -> EventSide.AWAY
            PillMirrorSide.BOTH -> EventSide.NEUTRAL
        }
        val resolvedLabel = if (spec.eventType == MatchEventType.ADDED_TIME) {
            "+${addedMinutes.coerceAtLeast(1)}'"
        } else {
            spec.label
        }
        val resolvedColor = spec.fixedColorHex ?: if (resolvedEventSide == EventSide.AWAY) {
            awayColorHex
        } else {
            homeColorHex
        }
        val resolvedDuration = if (spec.eventType == MatchEventType.GOAL || spec.eventType == MatchEventType.PENALTY_SCORED) {
            goalDurationMs.coerceAtLeast(1_000L)
        } else {
            spec.durationMs
        }
        return PillEventAlert(
            type = if (eventType == MatchEventType.DOUBLE_YELLOW) MatchEventType.RED_CARD else eventType,
            side = resolvedEventSide,
            label = resolvedLabel,
            colorHex = resolvedColor,
            untilMs = nowMs + resolvedDuration,
            alertId = AlertIdGenerator.next()
        )
    }

    internal data class PillMirrorText(
        val leftTitle: String,
        val rightTitle: String,
        val homeHighlighted: Boolean,
        val awayHighlighted: Boolean
    )

    internal fun resolveMirrorSide(side: EventSide): PillMirrorSide = when (side) {
        EventSide.HOME -> PillMirrorSide.HOME
        EventSide.AWAY -> PillMirrorSide.AWAY
        EventSide.NEUTRAL -> PillMirrorSide.BOTH
    }

    internal fun buildSymmetricalMirrorText(
        match: LiveMatch,
        activeAlert: PillEventAlert?,
        minuteText: String,
        rightSideNoCrestFallback: Boolean,
        pillDisplayMode: PillDisplayMode
    ): PillMirrorText {
        val label = activeAlert?.label?.takeIf { it.isNotBlank() }
        val mirrorSide = activeAlert?.let { resolveMirrorSide(it.side) }
        val homeHl = activeAlert != null && label != null &&
            (mirrorSide == PillMirrorSide.HOME || mirrorSide == PillMirrorSide.BOTH)
        val awayHl = activeAlert != null && label != null &&
            (mirrorSide == PillMirrorSide.AWAY || mirrorSide == PillMirrorSide.BOTH)

        // Regola unica di specchiatura attorno alla fotocamera:
        // HOME -> Sinistra "$label $homeScore" (showHighlightColor=true), Destra "$awayScore" (false)
        // AWAY -> Sinistra "$homeScore" (false), Destra "$awayScore $label" (true)
        // BOTH -> Sinistra "$label $homeScore" (true), Destra "$awayScore $label" (true)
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
            activeAlert?.alertId?.toString().orEmpty(),
            activeAlert?.type?.name.orEmpty(),
            activeAlert?.side?.name.orEmpty(),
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
            enableFloat = floatActive,
            dedupKey = dedupKey
        )
    }
}
