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
    private val trailingTeamRegex = Regex("""\s*\([^)]*\)\s*$""")

    fun formatTeamHighlights(match: LiveMatch): TeamHighlightsSummary {
        val chronological = match.timeline.asReversed()
        val homeGoals = ArrayList<String>()
        val homeReds = ArrayList<String>()
        val awayGoals = ArrayList<String>()
        val awayReds = ArrayList<String>()

        for (ev in chronological) {
            when (ev.type) {
                MatchEventType.GOAL -> {
                    val label = formatGoalChip(ev)
                    when (ev.side) {
                        EventSide.HOME -> homeGoals += label
                        EventSide.AWAY -> awayGoals += label
                        EventSide.NEUTRAL -> Unit
                    }
                }
                MatchEventType.RED_CARD, MatchEventType.DOUBLE_YELLOW -> {
                    val label = formatRedChip(ev)
                    when (ev.side) {
                        EventSide.HOME -> homeReds += label
                        EventSide.AWAY -> awayReds += label
                        EventSide.NEUTRAL -> Unit
                    }
                }
                else -> Unit
            }
        }

        return TeamHighlightsSummary(
            homeText = formatSideLines(homeGoals, homeReds),
            awayText = formatSideLines(awayGoals, awayReds)
        )
    }

    private fun formatSideLines(goals: List<String>, reds: List<String>): String {
        val lines = ArrayList<String>(2)
        if (goals.isNotEmpty()) {
            val formatted = goals.joinToString(" • ") { it.removePrefix("⚽ ") }
            lines += "⚽ $formatted"
        }
        if (reds.isNotEmpty()) {
            val formatted = reds.joinToString(" • ") { it.removePrefix("🟥 ") }
            lines += "🟥 $formatted"
        }
        return lines.take(2).joinToString("\n")
    }

    private fun formatGoalChip(ev: MatchEvent): String {
        val min = ev.minuteDisplay.trim()
        val player = cleanPlayerLabel(ev.description, fallback = "Gol")
        return listOf("⚽", min, player).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun formatRedChip(ev: MatchEvent): String {
        val min = ev.minuteDisplay.trim()
        val cleanDesc = stripRedPrefixRegex.replace(ev.description.trim(), "").trim()
        val player = cleanPlayerLabel(cleanDesc, fallback = "Espulso")
        return listOf("🟥", min, player).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun cleanPlayerLabel(raw: String, fallback: String): String {
        val stripped = trailingTeamRegex.replace(raw.trim(), "").trim()
        return if (stripped.isBlank()) fallback else stripped
    }
}
