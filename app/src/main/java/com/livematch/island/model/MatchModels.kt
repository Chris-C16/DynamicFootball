package com.livematch.island.model

import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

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
    PENALTY_SCORED("⚽", true),
    PENALTY_MISSED("❌", true),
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

object AlertIdGenerator {
    private val sequence = AtomicLong(System.nanoTime())

    fun next(): Long = sequence.incrementAndGet()
}

data class PillEventAlert(
    val type: MatchEventType,
    val side: EventSide,
    val label: String,
    val colorHex: String,
    val untilMs: Long,
    val alertId: Long = AlertIdGenerator.next()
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
        return "$minutePart${cleanSummaryDescription()}".trim()
    }

    fun formatCleanSummaryForIsland(): String {
        val minutePart = minuteDisplay.takeIf { it.isNotBlank() }?.let { "$it • " }.orEmpty()
        return "$minutePart${cleanSummaryDescription()}".trim()
    }

    private fun cleanSummaryDescription(): String {
        if (type != MatchEventType.YELLOW_CARD &&
            type != MatchEventType.RED_CARD &&
            type != MatchEventType.DOUBLE_YELLOW
        ) {
            return description
        }
        val stripped = description.trim()
            .replace(
                Regex(
                    """^(?:ammonizion[ei]|ammonit[oa]|cartellino\s+giallo|yellow\s+card|booked|espulsion[ei]|espuls[oa]|cartellino\s+rosso|red\s+card|sent\s+off|doppio\s+giallo|secondo\s+giallo|second\s+yellow)\s*[:\-–]?\s*""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .trim()
        return stripped.ifBlank { "Panchina" }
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
                untilMs = goalHighlightUntilMs,
                alertId = goalHighlightUntilMs
            )
        }
        return null
    }

    fun isGoalHighlightActive(nowMs: Long): Boolean {
        val alert = activeAlertAt(nowMs)
        return alert?.type == MatchEventType.GOAL || alert?.type == MatchEventType.PENALTY_SCORED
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
        "fc", "cf", "ac", "as", "ss", "ssc", "us", "uc", "acf", "cd", "rc", "rcd", "ca",
        "real", "atletico", "atlético", "sporting", "dynamo", "dinamo", "rb", "sv", "vfb", "tsg"
    )

    private val priorityCodeOverrides: Map<String, String> = mapOf(
        "inter" to "INT",
        "inter milan" to "INT",
        "inter milano" to "INT",
        "fc inter" to "INT",
        "internazionale" to "INT",
        "internazionale milano" to "INT",
        "fc internazionale" to "INT",
        "fc internazionale milano" to "INT",
        "inter miami" to "MIA",
        "inter miami cf" to "MIA",
        "real madrid" to "RMA",
        "real madrid cf" to "RMA",
        "ac milan" to "MIL",
        "milan" to "MIL",
        "as roma" to "ROM",
        "roma" to "ROM",
        "fc barcelona" to "BAR",
        "barcelona" to "BAR",
        "barcellona" to "BAR",
        "juventus" to "JUV",
        "juventus fc" to "JUV",
        "juve" to "JUV",
        "ssc napoli" to "NAP",
        "napoli" to "NAP",
        "atletico madrid" to "ATM",
        "atletico de madrid" to "ATM",
        "atl madrid" to "ATM",
        "club atletico de madrid" to "ATM",
        "manchester united" to "MUN",
        "man united" to "MUN",
        "man utd" to "MUN",
        "manchester city" to "MCI",
        "man city" to "MCI",
        "paris saint germain" to "PSG",
        "paris sg" to "PSG",
        "psg" to "PSG",
        "bayern munich" to "BAY",
        "bayern monaco" to "BAY",
        "bayern munchen" to "BAY",
        "fc bayern munich" to "BAY",
        "fc bayern munchen" to "BAY",
        "bayern" to "BAY"
    )

    private val secondaryCodeOverrides: Map<String, String> = mapOf(
        "hellas verona" to "VER",
        "verona" to "VER",
        "borussia dortmund" to "BVB",
        "dortmund" to "BVB",
        "tottenham hotspur" to "TOT",
        "tottenham" to "TOT",
        "newcastle united" to "NEW",
        "aston villa" to "AVL",
        "west ham united" to "WHU",
        "crystal palace" to "CRY",
        "nottingham forest" to "NFO",
        "wolverhampton wanderers" to "WOL",
        "bayer leverkusen" to "LEV",
        "rb leipzig" to "RBL",
        "eintracht frankfurt" to "SGE",
        "ss lazio" to "LAZ",
        "lazio" to "LAZ",
        "acf fiorentina" to "FIO",
        "fiorentina" to "FIO",
        "atalanta" to "ATA",
        "bologna" to "BOL",
        "torino" to "TOR",
        "athletic club" to "ATH",
        "athletic bilbao" to "ATH",
        "real betis" to "BET",
        "real sociedad" to "RSO",
        "sporting cp" to "SCP",
        "fc porto" to "POR",
        "sl benfica" to "BEN",
        "benfica" to "BEN",
        "guidonia" to "GUI",
        "guidonia montecelio" to "GUI"
    )

    private val espnAbbrRegex = Regex("^[A-Z0-9]{2,4}$")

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

    private fun normalizeCodeLookupKey(teamName: String): String {
        return Normalizer.normalize(teamName.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^A-Za-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    fun resolvePriorityOverrideCode(teamName: String): String? {
        val cleaned = normalizeCodeLookupKey(teamName)
        if (cleaned.isBlank()) return null
        return priorityCodeOverrides[cleaned]
    }

    fun resolvePreferredCode(teamName: String, espnAbbreviation: String? = null): String {
        resolvePriorityOverrideCode(teamName)?.let { return it }
        val espnClean = espnAbbreviation?.trim()?.uppercase(Locale.ROOT)
        if (espnClean != null && espnAbbrRegex.matches(espnClean)) {
            return espnClean
        }
        return generateTeamCode(teamName)
    }

    fun generateTeamCode(teamName: String): String {
        val cleaned = Normalizer.normalize(teamName.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^A-Za-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank()) return "TEA"

        val lower = cleaned.lowercase(Locale.ROOT)
        priorityCodeOverrides[lower]?.let { return it }
        secondaryCodeOverrides[lower]?.let { return it }

        val words = cleaned.split(' ').filter { it.isNotBlank() }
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
