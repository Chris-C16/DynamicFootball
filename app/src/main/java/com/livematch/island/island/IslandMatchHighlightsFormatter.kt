package com.livematch.island.island

import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType

data class TeamHighlightsSummary(
    val homeText: String,
    val awayText: String
) {
    val hasAnyHighlights: Boolean
        get() = homeText.isNotBlank() || awayText.isNotBlank()
}

object IslandMatchHighlightsFormatter {

    private val stripRedPrefixRegex = Regex(
        """^(?:espulsion[ei]|espuls[oa]|cartellino\s+rosso|red\s+card|sent\s+off|doppio\s+giallo|secondo\s+giallo|2°?\s+giallo|second\s+yellow)\s*[:\-–]?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val stripYellowPrefixRegex = Regex(
        """^(?:ammonizion[ei]|ammonit[oa]|cartellino\s+giallo|yellow\s+card|booked|giallo)\s*[:\-–]?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val trailingTeamRegex = Regex("""\s*\([^)]*\)\s*$""")

    private const val MAX_LINES_PER_SIDE = 2

    /**
     * Builds the 2-line sliding summary per team from [LiveMatch.timeline] (stored newest-first).
     * Never includes words such as "Ammonito" or "Yellow card" on card chips.
     */
    fun formatTeamHighlights(match: LiveMatch): TeamHighlightsSummary {
        val homeLines = ArrayList<String>()
        val awayLines = ArrayList<String>()

        for (ev in match.timeline) {
            if (ev.side != EventSide.HOME && ev.side != EventSide.AWAY) continue
            val formattedLine = formatEventLine(ev) ?: continue
            when (ev.side) {
                EventSide.HOME -> if (homeLines.size < MAX_LINES_PER_SIDE) homeLines += formattedLine
                EventSide.AWAY -> if (awayLines.size < MAX_LINES_PER_SIDE) awayLines += formattedLine
                EventSide.NEUTRAL -> Unit
            }
            if (homeLines.size >= MAX_LINES_PER_SIDE && awayLines.size >= MAX_LINES_PER_SIDE) break
        }

        return TeamHighlightsSummary(
            homeText = homeLines.joinToString("\n"),
            awayText = awayLines.joinToString("\n")
        )
    }

    private fun formatEventLine(ev: MatchEvent): String? {
        val min = ev.minuteDisplay.trim()
        return when (ev.type) {
            MatchEventType.GOAL, MatchEventType.PENALTY_SCORED -> formatGoalChip(min, ev.description)
            MatchEventType.PENALTY_MISSED -> listOf("❌", min, cleanPlayerLabel(ev.description, fallback = "Rig. sbagliato"))
                .filter { it.isNotBlank() }.joinToString(" ")
            MatchEventType.YELLOW_CARD -> formatYellowChip(min, ev.description)
            MatchEventType.RED_CARD, MatchEventType.DOUBLE_YELLOW -> formatRedChip(min, ev.description)
            MatchEventType.PENALTY_AWARDED, MatchEventType.VAR_PENALTY -> {
                listOf("🎯", min, "Rigore").filter { it.isNotBlank() }.joinToString(" ")
            }
            MatchEventType.VAR_DISALLOWED -> {
                listOf("❌", min, "Gol ann. VAR").filter { it.isNotBlank() }.joinToString(" ")
            }
            MatchEventType.VAR_CHECK -> {
                listOf("📺", min, "VAR").filter { it.isNotBlank() }.joinToString(" ")
            }
            else -> null
        }
    }

    private fun formatGoalChip(min: String, description: String): String {
        val player = cleanPlayerLabel(description, fallback = "Gol")
        return listOf("⚽", min, player).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun formatYellowChip(min: String, description: String): String {
        val player = stripPrefixesAndTeam(description, stripYellowPrefixRegex)
        return listOf("🟨", min, player).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun formatRedChip(min: String, description: String): String {
        val player = stripPrefixesAndTeam(description, stripRedPrefixRegex)
        return listOf("🟥", min, player).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun stripPrefixesAndTeam(raw: String, prefixRegex: Regex): String {
        var s = trailingTeamRegex.replace(raw.trim(), "").trim()
        repeat(3) {
            val next = prefixRegex.replace(s, "").trim()
            if (next == s) return@repeat
            s = trailingTeamRegex.replace(next, "").trim()
        }
        return s.trim(':', '-', '–', '•', ' ')
    }

    private fun cleanPlayerLabel(raw: String, fallback: String): String {
        val stripped = trailingTeamRegex.replace(raw.trim(), "").trim()
        return if (stripped.isBlank()) fallback else stripped
    }
}
