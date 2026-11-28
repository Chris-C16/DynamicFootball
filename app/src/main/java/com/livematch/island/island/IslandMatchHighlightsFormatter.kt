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
        """^(?:espulsion[ei]|espulso|red\s+card|sent\s+off|doppio\s+giallo|secondo\s+giallo|2°\s+giallo|second\s+yellow)\s*[:\-–]?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val stripYellowPrefixRegex = Regex(
        """^(?:ammonizione|ammonito|cartellino\s+giallo|yellow\s+card|booked|giallo)\s*[:\-–]?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val trailingTeamRegex = Regex("""\s*\([^)]*\)\s*$""")

    private const val MAX_LINES_PER_SIDE = 4

    fun formatTeamHighlights(match: LiveMatch): TeamHighlightsSummary {
        val chronological = match.timeline.asReversed()
        val homeLines = ArrayList<String>()
        val awayLines = ArrayList<String>()

        for (ev in chronological) {
            if (ev.side != EventSide.HOME && ev.side != EventSide.AWAY) continue
            val formattedLine = formatEventLine(ev) ?: continue
            when (ev.side) {
                EventSide.HOME -> homeLines += formattedLine
                EventSide.AWAY -> awayLines += formattedLine
                EventSide.NEUTRAL -> Unit
            }
        }

        return TeamHighlightsSummary(
            homeText = homeLines.takeLast(MAX_LINES_PER_SIDE).joinToString("\n"),
            awayText = awayLines.takeLast(MAX_LINES_PER_SIDE).joinToString("\n")
        )
    }

    private fun formatEventLine(ev: MatchEvent): String? {
        val min = ev.minuteDisplay.trim()
        return when (ev.type) {
            MatchEventType.GOAL -> {
                val player = cleanPlayerLabel(ev.description, fallback = "Gol")
                listOf("⚽", min, player).filter { it.isNotBlank() }.joinToString(" ")
            }
            MatchEventType.YELLOW_CARD -> {
                val cleanDesc = stripYellowPrefixRegex.replace(ev.description.trim(), "").trim()
                val player = cleanPlayerLabel(cleanDesc, fallback = "Ammonito")
                listOf("🟨", min, player).filter { it.isNotBlank() }.joinToString(" ")
            }
            MatchEventType.RED_CARD, MatchEventType.DOUBLE_YELLOW -> {
                val cleanDesc = stripRedPrefixRegex.replace(ev.description.trim(), "").trim()
                val player = cleanPlayerLabel(cleanDesc, fallback = "Espulso")
                listOf("🟥", min, player).filter { it.isNotBlank() }.joinToString(" ")
            }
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

    private fun cleanPlayerLabel(raw: String, fallback: String): String {
        val stripped = trailingTeamRegex.replace(raw.trim(), "").trim()
        return if (stripped.isBlank()) fallback else stripped
    }
}
