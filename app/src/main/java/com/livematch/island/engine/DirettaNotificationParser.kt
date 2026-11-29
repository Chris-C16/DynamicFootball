package com.livematch.island.engine

import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod

data class ParsedMatchUpdate(
    val homeTeam: String,
    val awayTeam: String,
    val homeScore: Int,
    val awayScore: Int,
    val hasExplicitScore: Boolean,
    val minute: Int?,
    val addedMinute: Int,
    val period: MatchPeriod?,
    val eventType: MatchEventType,
    val eventSide: EventSide,
    val scorerOrDetail: String,
    val competitionName: String = "",
    val matchdayOrRound: String = "",
    val competitionAccentHex: String = "#38BDF8",
    val rawSummary: String,
    val isTimelineOnly: Boolean = false
)

data class NotificationParseReport(
    val updates: List<ParsedMatchUpdate>,
    val ignoreReason: String? = null,
    val lineOutcomes: List<String> = emptyList(),
    val lineupPairsForKickoff: List<Pair<String, String>> = emptyList()
)

/**
 * Facade delegating notification parsing to the 3-stage pure pipeline:
 * [NotificationSplitter] -> [LineClassifier] -> [MatchIngestionEngine].
 */
object DirettaNotificationParser {

    const val IGNORE_REASON_PREMATCH_OR_RATING = "Ignorata (Pre-partita / Formazione / Voto)"
    const val IGNORE_REASON_ALREADY_FINISHED = "Ignorata (Partita già terminata)"
    const val IGNORE_REASON_EDITORIAL_HIGHLIGHTS = "Editoriale / Highlights"

    fun parseNotification(
        title: String,
        bigText: String = "",
        text: String = "",
        subText: String = "",
        textLines: List<String> = emptyList(),
        existingMatches: Collection<LiveMatch> = emptyList()
    ): List<ParsedMatchUpdate> {
        return parseNotificationWithReport(
            title = title,
            bigText = bigText,
            text = text,
            subText = subText,
            textLines = textLines,
            existingMatches = existingMatches
        ).updates
    }

    fun parseNotificationWithReport(
        title: String,
        bigText: String = "",
        text: String = "",
        subText: String = "",
        textLines: List<String> = emptyList(),
        existingMatches: Collection<LiveMatch> = emptyList(),
        isGroupSummary: Boolean = false
    ): NotificationParseReport {
        val rawNotificationLines = sequenceOf(title, bigText, text, subText)
            .flatMap { it.lineSequence() }
            .plus(textLines.asSequence())
        if (isGroupSummary && rawNotificationLines.any(LineClassifier::isPostMatchNotificationMarker)) {
            return NotificationParseReport(
                updates = emptyList(),
                ignoreReason = IGNORE_REASON_ALREADY_FINISHED
            )
        }

        val packets = NotificationSplitter.split(
            title = title,
            bigText = bigText,
            text = text,
            subText = subText,
            textLines = textLines,
            isGroupSummary = isGroupSummary
        )
        val decisions = MatchIngestionEngine.evaluatePackets(packets, existingMatches)

        val validUpdates = ArrayList<ParsedMatchUpdate>()
        val allOutcomes = ArrayList<String>()
        val queuedLineups = LinkedHashSet<Pair<String, String>>()
        var firstIgnoreReason: String? = null

        for (decision in decisions) {
            allOutcomes.addAll(decision.lineOutcomes)
            when (decision) {
                is PacketIngestionDecision.ApplyUpdates -> {
                    validUpdates.addAll(decision.updates)
                }
                is PacketIngestionDecision.QueueLineups -> {
                    queuedLineups.addAll(decision.lineupPairs)
                    if (firstIgnoreReason == null) {
                        firstIgnoreReason = IGNORE_REASON_PREMATCH_OR_RATING
                    }
                }
                is PacketIngestionDecision.Ignored -> {
                    if (firstIgnoreReason == null) {
                        firstIgnoreReason = decision.ignoreReason
                    }
                }
            }
        }

        return NotificationParseReport(
            updates = validUpdates,
            ignoreReason = if (validUpdates.isEmpty()) (firstIgnoreReason ?: IGNORE_REASON_PREMATCH_OR_RATING) else null,
            lineOutcomes = allOutcomes,
            lineupPairsForKickoff = queuedLineups.toList()
        )
    }

    fun parseSingleSegment(
        header: String,
        body: String,
        existingMatches: Collection<LiveMatch> = emptyList()
    ): ParsedMatchUpdate? {
        return parseNotification(
            title = header,
            bigText = body,
            text = body,
            existingMatches = existingMatches
        ).firstOrNull()
    }

    fun extractLineupMatchesForKickoff(
        title: String,
        bigText: String = "",
        text: String = "",
        textLines: List<String> = emptyList()
    ): List<Pair<String, String>> {
        val packets = NotificationSplitter.split(
            title = title,
            bigText = bigText,
            text = text,
            textLines = textLines
        )
        val pairs = LinkedHashSet<Pair<String, String>>()
        for (packet in packets) {
            when (val decision = MatchIngestionEngine.evaluatePacket(packet, emptyList())) {
                is PacketIngestionDecision.QueueLineups -> pairs.addAll(decision.lineupPairs)
                else -> Unit
            }
        }
        return pairs.toList()
    }

    internal fun classifyDiscardDetail(rawText: String, parserReason: String?): String {
        return when (val cl = LineClassifier.classify(rawText)) {
            is ClassifiedLine.LineupLine -> "Formazione"
            is ClassifiedLine.RatingLine -> "Voto"
            is ClassifiedLine.EditorialLine -> {
                if (parserReason == IGNORE_REASON_ALREADY_FINISHED) "Già terminata"
                else if (parserReason == IGNORE_REASON_PREMATCH_OR_RATING) "Pre-partita / Formazione / Voto"
                else IGNORE_REASON_EDITORIAL_HIGHLIGHTS
            }
            else -> when (parserReason) {
                IGNORE_REASON_ALREADY_FINISHED -> "Già terminata"
                IGNORE_REASON_PREMATCH_OR_RATING -> "Pre-partita / Formazione / Voto"
                else -> "Formato non riconosciuto"
            }
        }
    }
}
