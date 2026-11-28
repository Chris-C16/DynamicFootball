package com.livematch.island.model

import java.text.Normalizer
import java.util.Locale

enum class EventSide {
    HOME,
    AWAY,
    NEUTRAL
}

enum class MatchPeriod {
    PRE_MATCH,
    FIRST_HALF,
    HALF_TIME,
    SECOND_HALF,
    EXTRA_TIME,
    PENALTIES,
    FULL_TIME
}

enum class MatchEventType(
    val iconEmoji: String,
    val isCritical: Boolean
) {
    KICKOFF("▶", true),
    GOAL("⚽", true),
    VAR_CHECK("VAR?", true),
    VAR_DISALLOWED("VAR", true),
    PENALTY_AWARDED("PEN!", true),
    VAR_PENALTY("VAR!", true),
    YELLOW_CARD("YC", false),
    DOUBLE_YELLOW("2Y", true),
    RED_CARD("RC", true),
    SUBSTITUTION("SUB", false),
    ADDED_TIME("+", false),
    HALFTIME("HT", true),
    SECOND_HALF("▶", true),
    EXTRA_TIME("ET", true),
    PENALTIES("PEN", true),
    FULLTIME("FT", true),
    SCORE_UPDATE("•", false)
}

data class PillEventAlert(
    val type: MatchEventType,
    val side: EventSide,
    val label: String,
    val colorHex: String,
    val untilMs: Long
) {
    val expiresAtMs: Long
        get() = untilMs

    fun isActive(nowMs: Long): Boolean = untilMs > nowMs
}

data class MatchEvent(
    val id: String,
    val type: MatchEventType,
    val side: EventSide,
    val minuteDisplay: String,
    val description: String,
    val timestampMs: Long
) {
    fun formatSummary(): String {
        val minutePart = minuteDisplay.takeIf { it.isNotBlank() }?.let { "$it " }.orEmpty()
        return "$minutePart$description".trim()
    }

    fun formatCleanSummaryForIsland(): String {
        val minutePart = minuteDisplay.takeIf { it.isNotBlank() }?.let { "$it • " }.orEmpty()
        return "$minutePart$description".trim()
    }
}

data class LiveMatch(
    val id: String,
    val homeTeam: String,
    val awayTeam: String,
    val homeCode: String,
    val awayCode: String,
    val homeScore: Int,
    val awayScore: Int,
    val period: MatchPeriod,
    val anchorMinute: Int,
    val anchorAddedMinute: Int,
    val anchorTimestampMs: Long,
    val hasExplicitMinute: Boolean,
    val timeline: List<MatchEvent> = emptyList(),
    val lastGoalSide: EventSide? = null,
    val goalHighlightSide: EventSide? = null,
    val goalHighlightUntilMs: Long = 0L,
    val activePillAlert: PillEventAlert? = null,
    val fullTimeReachedAtMs: Long? = null,
    val homeColorHex: String = "#38BDF8",
    val awayColorHex: String = "#F43F5E",
    val competitionName: String = "",
    val matchdayOrRound: String = "",
    val competitionAccentHex: String = "#38BDF8",
    val competitionLogoUrl: String? = null,
    val scoreboardLeagueSlug: String? = null,
    val scoreboardEventId: String? = null,
    val homeRank: Int? = null,
    val awayRank: Int? = null,
    val isKnockout: Boolean = false,
    val isDemo: Boolean = false,
    val updatedAtMs: Long = anchorTimestampMs,
    val startedAtMs: Long = anchorTimestampMs
) {
    val finishedAtMs: Long?
        get() = fullTimeReachedAtMs

    fun activeAlertAt(nowMs: Long): PillEventAlert? {
        val explicit = activePillAlert
        if (explicit != null && explicit.isActive(nowMs)) {
            return explicit
        }
        val legacySide = goalHighlightSide
        if (legacySide != null && goalHighlightUntilMs > nowMs) {
            val teamColor = when (legacySide) {
                EventSide.AWAY -> awayColorHex
                else -> homeColorHex
            }
            return PillEventAlert(
                type = MatchEventType.GOAL,
                side = legacySide,
                label = "GOL!",
                colorHex = teamColor,
                untilMs = goalHighlightUntilMs
            )
        }
        return null
    }

    fun isGoalHighlightActive(nowMs: Long): Boolean {
        val alert = activeAlertAt(nowMs)
        return alert?.type == MatchEventType.GOAL
    }

    fun isAnyAlertActive(nowMs: Long): Boolean = activeAlertAt(nowMs) != null

    fun latestEvent(): MatchEvent? = timeline.firstOrNull()

    fun latestEventSummary(): String {
        return timeline.firstOrNull()?.formatCleanSummaryForIsland() ?: when (period) {
            MatchPeriod.HALF_TIME -> "Intervallo"
            MatchPeriod.FULL_TIME -> "Fine partita"
            MatchPeriod.PENALTIES -> "Calci di rigore"
            MatchPeriod.EXTRA_TIME -> "Tempi supplementari"
            else -> "Partita in corso"
        }
    }

    fun competitionHeaderText(): String {
        val parts = listOf(competitionName.trim(), matchdayOrRound.trim()).filter { it.isNotBlank() }
        return parts.joinToString(" • ")
    }
}

data class RawNotificationLogEntry(
    val timestampMs: Long,
    val packageName: String,
    val title: String,
    val text: String,
    val details: String,
    val parseOutcome: String
)

object TeamIdentityHelper {
    private val ignoredPrefixes = setOf(
        "fc", "ac", "as", "ss", "ssc", "us", "uc", "acf", "cd", "cf", "rc",
        "real", "atletico", "atlético", "sporting", "dynamo", "dinamo", "rb", "sv", "vfb", "tsg"
    )

    fun normalizeTeamSlug(raw: String): String {
        val normalized = Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        return normalized.ifBlank { "team" }
    }

    fun buildMatchId(homeTeam: String, awayTeam: String, isDemo: Boolean = false): String {
        val base = "${normalizeTeamSlug(homeTeam)}__vs__${normalizeTeamSlug(awayTeam)}"
        return if (isDemo) "demo__$base" else base
    }

    fun generateTeamCode(teamName: String): String {
        val cleaned = Normalizer.normalize(teamName.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^A-Za-z0-9\\s]"), " ")
            .trim()
        if (cleaned.isBlank()) return "TEA"

        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        val significant = words.filterNot { it.lowercase(Locale.ROOT) in ignoredPrefixes }
            .ifEmpty { words }

        val target = when {
            significant.size >= 3 -> "${significant[0].first()}${significant[1].first()}${significant[2].first()}"
            significant.size == 2 && significant[0].length >= 2 -> {
                if (significant[0].equals("Paris", true) && significant[1].contains("Saint", true)) {
                    "PSG"
                } else if (significant[0].equals("Manchester", true)) {
                    "M${significant[1].take(2)}"
                } else {
                    "${significant[0].take(2)}${significant[1].first()}"
                }
            }
            significant.size == 1 -> significant[0].take(3)
            else -> cleaned.replace(" ", "").take(3)
        }
        return target.uppercase(Locale.ROOT).padEnd(3, 'X').take(3)
    }
}
