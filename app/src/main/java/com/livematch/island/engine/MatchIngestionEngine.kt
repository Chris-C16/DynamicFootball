package com.livematch.island.engine

import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import java.util.Locale

sealed interface PacketIngestionDecision {
    val lineOutcomes: List<String>

    data class ApplyUpdates(
        val homeTeam: String,
        val awayTeam: String,
        val updates: List<ParsedMatchUpdate>,
        override val lineOutcomes: List<String>
    ) : PacketIngestionDecision

    data class QueueLineups(
        val lineupPairs: List<Pair<String, String>>,
        override val lineOutcomes: List<String>
    ) : PacketIngestionDecision

    data class Ignored(
        val ignoreReason: String,
        override val lineOutcomes: List<String>
    ) : PacketIngestionDecision
}

/**
 * Stage 3 of the 3-stage Diretta parsing pipeline.
 * Deterministically evaluates a [RawMatchPacket] top-to-bottom against currently active matches.
 */
object MatchIngestionEngine {

    private data class CompetitionSpec(
        val keywords: List<String>,
        val displayName: String,
        val accentHex: String
    )

    private val knownCompetitions = listOf(
        CompetitionSpec(listOf("champions league", "ucl"), "Champions League", "#2563EB"),
        CompetitionSpec(listOf("europa league", "uel"), "Europa League", "#F97316"),
        CompetitionSpec(listOf("conference league", "uecl"), "Conference League", "#10B981"),
        CompetitionSpec(listOf("serie a"), "Serie A", "#0EA5E9"),
        CompetitionSpec(listOf("serie b"), "Serie B", "#38BDF8"),
        CompetitionSpec(listOf("coppa italia"), "Coppa Italia", "#10B981"),
        CompetitionSpec(listOf("supercoppa"), "Supercoppa", "#F59E0B"),
        CompetitionSpec(listOf("la liga", "laliga", "primera division"), "La Liga", "#F43F5E"),
        CompetitionSpec(listOf("copa del rey"), "Copa del Rey", "#E11D48"),
        CompetitionSpec(listOf("premier league", "epl"), "Premier League", "#8B5CF6"),
        CompetitionSpec(listOf("fa cup"), "FA Cup", "#EF4444"),
        CompetitionSpec(listOf("bundesliga"), "Bundesliga", "#EF4444"),
        CompetitionSpec(listOf("ligue 1"), "Ligue 1", "#14B8A6")
    )

    fun evaluatePackets(
        packets: List<RawMatchPacket>,
        existingMatches: Collection<LiveMatch>
    ): List<PacketIngestionDecision> {
        return packets.map { packet -> evaluatePacket(packet, existingMatches) }
    }

    fun evaluatePacket(
        packet: RawMatchPacket,
        existingMatches: Collection<LiveMatch>
    ): PacketIngestionDecision {
        val titleTeams = packet.parsedTitleTeams
            ?: NotificationSplitter.parseTitleTeamsAndScore(packet.title)
            ?: packet.lines.firstNotNullOfOrNull { NotificationSplitter.parseLineTeamsAndScore(it) }

        if (titleTeams == null) {
            val outcomes = packet.lines.mapIndexed { idx, line ->
                "L${idx + 1} [${classifyOutcomeTag(LineClassifier.classify(line))}]: $line"
            }
            return PacketIngestionDecision.Ignored(
                ignoreReason = DirettaNotificationParser.IGNORE_REASON_PREMATCH_OR_RATING,
                lineOutcomes = outcomes
            )
        }

        val homeTeam = titleTeams.homeTeam
        val awayTeam = titleTeams.awayTeam
        val prevMatch = findMatchingExisting(homeTeam, awayTeam, existingMatches)

        val metaText = listOf(packet.title, packet.subText).filter { it.isNotBlank() }.joinToString(" • ")
        val (compName, compAccent) = extractCompetition(metaText)
        val roundStr = extractMatchdayOrRound(metaText)

        // If body has no lines, check title itself only when title carries explicit score/event/phase
        val candidateLines = if (packet.lines.isNotEmpty()) {
            packet.lines
        } else {
            val titleClassified = LineClassifier.classify(packet.title, homeTeam, awayTeam)
            when {
                titleClassified is ClassifiedLine.PhaseLine -> listOf(packet.title)
                titleClassified is ClassifiedLine.EventLine && titleClassified.eventType != MatchEventType.SCORE_UPDATE -> listOf(packet.title)
                else -> emptyList()
            }
        }

        val classifiedList = candidateLines.map { LineClassifier.classify(it, homeTeam, awayTeam) }
        val lineOutcomes = ArrayList<String>(classifiedList.size)

        val lineupPairs = LinkedHashSet<Pair<String, String>>()
        val validLiveOrPhaseItems = ArrayList<ClassifiedLine>()

        classifiedList.forEachIndexed { idx, cl ->
            when (cl) {
                is ClassifiedLine.LineupLine -> {
                    lineupPairs.add((cl.homeTeamHint ?: homeTeam) to (cl.awayTeamHint ?: awayTeam))
                    lineOutcomes.add("L${idx + 1} [Formazione]: ${cl.rawText}")
                }
                is ClassifiedLine.EditorialLine -> {
                    lineOutcomes.add("L${idx + 1} [Editoriale / Pre-partita]: ${cl.rawText}")
                }
                is ClassifiedLine.RatingLine -> {
                    if (cl.embeddedFullTime != null) {
                        validLiveOrPhaseItems.add(cl.embeddedFullTime)
                        lineOutcomes.add("L${idx + 1} [Voto + Finale]: ${cl.rawText}")
                    } else {
                        lineOutcomes.add("L${idx + 1} [Voto]: ${cl.rawText}")
                    }
                }
                is ClassifiedLine.PhaseLine, is ClassifiedLine.EventLine -> {
                    validLiveOrPhaseItems.add(cl)
                    lineOutcomes.add("L${idx + 1} [Evento]: ${cl.rawText}")
                }
            }
        }

        // Case 1: Only LineupLine(s), no PhaseLine/EventLine -> QueueLineups (never open pill)
        if (validLiveOrPhaseItems.isEmpty()) {
            if (lineupPairs.isNotEmpty()) {
                return PacketIngestionDecision.QueueLineups(
                    lineupPairs = lineupPairs.toList(),
                    lineOutcomes = lineOutcomes
                )
            }
            return PacketIngestionDecision.Ignored(
                ignoreReason = DirettaNotificationParser.IGNORE_REASON_PREMATCH_OR_RATING,
                lineOutcomes = lineOutcomes
            )
        }

        // Case 2: Packet contains FULLTIME (PhaseLine.FULLTIME or RatingLine.embeddedFullTime)
        val fullTimePhase = validLiveOrPhaseItems
            .filterIsInstance<ClassifiedLine.PhaseLine>()
            .firstOrNull { it.eventType == MatchEventType.FULLTIME }

        if (fullTimePhase != null) {
            if (prevMatch == null) {
                return PacketIngestionDecision.Ignored(
                    ignoreReason = DirettaNotificationParser.IGNORE_REASON_ALREADY_FINISHED,
                    lineOutcomes = lineOutcomes
                )
            }
            val finalHomeScore = fullTimePhase.homeScore ?: titleTeams.homeScore ?: prevMatch.homeScore
            val finalAwayScore = fullTimePhase.awayScore ?: titleTeams.awayScore ?: prevMatch.awayScore
            val hasExplicit = (fullTimePhase.homeScore != null && fullTimePhase.awayScore != null) ||
                (titleTeams.homeScore != null && titleTeams.awayScore != null)

            val updates = ArrayList<ParsedMatchUpdate>(validLiveOrPhaseItems.size)
            updates.add(
                ParsedMatchUpdate(
                    homeTeam = homeTeam,
                    awayTeam = awayTeam,
                    homeScore = finalHomeScore,
                    awayScore = finalAwayScore,
                    hasExplicitScore = hasExplicit,
                    minute = fullTimePhase.minute,
                    addedMinute = 0,
                    period = MatchPeriod.FULL_TIME,
                    eventType = MatchEventType.FULLTIME,
                    eventSide = EventSide.NEUTRAL,
                    scorerOrDetail = "Risultato finale",
                    competitionName = compName,
                    matchdayOrRound = roundStr,
                    competitionAccentHex = compAccent,
                    rawSummary = "$homeTeam - $awayTeam • ${fullTimePhase.rawText}",
                    isTimelineOnly = false
                )
            )
            // Keep historical goals/cards from below Finale. strictly as timeline-only enrichment (never trigger GOAL)
            for (item in validLiveOrPhaseItems) {
                if (item === fullTimePhase) continue
                if (item is ClassifiedLine.EventLine && item.eventType != MatchEventType.SCORE_UPDATE) {
                    updates.add(
                        buildHistoricalTimelineUpdate(
                            eventLine = item,
                            homeTeam = homeTeam,
                            awayTeam = awayTeam,
                            compName = compName,
                            roundStr = roundStr,
                            compAccent = compAccent
                        )
                    )
                }
            }
            return PacketIngestionDecision.ApplyUpdates(
                homeTeam = homeTeam,
                awayTeam = awayTeam,
                updates = updates,
                lineOutcomes = lineOutcomes
            )
        }

        // Case 3: Active Phase/Event lines — top item determines current match state/alert;
        // older items below top populate/merge timeline via EventMerger only.
        val topItem = validLiveOrPhaseItems.first()
        val topUpdate = buildPrimaryUpdate(
            topItem = topItem,
            packetTitle = packet.title,
            titleTeams = titleTeams,
            prevMatch = prevMatch,
            compName = compName,
            roundStr = roundStr,
            compAccent = compAccent,
            fallbackMetaText = metaText
        ) ?: return PacketIngestionDecision.Ignored(
            ignoreReason = DirettaNotificationParser.IGNORE_REASON_PREMATCH_OR_RATING,
            lineOutcomes = lineOutcomes
        )

        val updates = ArrayList<ParsedMatchUpdate>(validLiveOrPhaseItems.size)
        updates.add(topUpdate)

        // Annotate OK outcome on top item
        if (lineOutcomes.isNotEmpty()) {
            val firstIdx = lineOutcomes.indexOfFirst { it.contains("[Evento]") }
            if (firstIdx >= 0) {
                lineOutcomes[firstIdx] = "L${firstIdx + 1} [OK -> ${topUpdate.eventType.name} $homeTeam ${topUpdate.homeScore}-${topUpdate.awayScore} $awayTeam]: ${topItem.rawText}"
            }
        }

        // Add remaining older EventLines strictly as isTimelineOnly = true
        for (i in 1 until validLiveOrPhaseItems.size) {
            val older = validLiveOrPhaseItems[i]
            if (older is ClassifiedLine.EventLine && older.eventType != MatchEventType.SCORE_UPDATE) {
                updates.add(
                    buildHistoricalTimelineUpdate(
                        eventLine = older,
                        homeTeam = homeTeam,
                        awayTeam = awayTeam,
                        compName = compName,
                        roundStr = roundStr,
                        compAccent = compAccent
                    )
                )
            }
        }

        return PacketIngestionDecision.ApplyUpdates(
            homeTeam = homeTeam,
            awayTeam = awayTeam,
            updates = updates,
            lineOutcomes = lineOutcomes
        )
    }

    private fun buildPrimaryUpdate(
        topItem: ClassifiedLine,
        packetTitle: String,
        titleTeams: ParsedTitleTeams,
        prevMatch: LiveMatch?,
        compName: String,
        roundStr: String,
        compAccent: String,
        fallbackMetaText: String
    ): ParsedMatchUpdate? {
        val homeTeam = titleTeams.homeTeam
        val awayTeam = titleTeams.awayTeam
        val (lineComp, lineCompAccent) = extractCompetition("${topItem.rawText} • $fallbackMetaText")
        val finalComp = lineComp.ifBlank { compName }
        val finalAccent = if (lineComp.isNotBlank()) lineCompAccent else compAccent
        val finalRound = extractMatchdayOrRound(topItem.rawText).ifBlank { roundStr }

        when (topItem) {
            is ClassifiedLine.PhaseLine -> {
                val hScore = topItem.homeScore ?: titleTeams.homeScore ?: prevMatch?.homeScore ?: 0
                val aScore = topItem.awayScore ?: titleTeams.awayScore ?: prevMatch?.awayScore ?: 0
                val hasScore = (topItem.homeScore != null && topItem.awayScore != null) ||
                    (titleTeams.homeScore != null && titleTeams.awayScore != null)
                return ParsedMatchUpdate(
                    homeTeam = homeTeam,
                    awayTeam = awayTeam,
                    homeScore = hScore,
                    awayScore = aScore,
                    hasExplicitScore = hasScore,
                    minute = topItem.minute,
                    addedMinute = topItem.addedMinute,
                    period = topItem.period,
                    eventType = topItem.eventType,
                    eventSide = EventSide.NEUTRAL,
                    scorerOrDetail = topItem.detail,
                    competitionName = finalComp,
                    matchdayOrRound = finalRound,
                    competitionAccentHex = finalAccent,
                    rawSummary = "$homeTeam - $awayTeam • ${topItem.rawText}",
                    isTimelineOnly = false
                )
            }
            is ClassifiedLine.EventLine -> {
                val hScore = topItem.homeScore ?: titleTeams.homeScore ?: prevMatch?.homeScore ?: 0
                val aScore = topItem.awayScore ?: titleTeams.awayScore ?: prevMatch?.awayScore ?: 0
                val hasExplicitScore = topItem.hasExplicitScore ||
                    (titleTeams.homeScore != null && titleTeams.awayScore != null)

                val titleLower = packetTitle.lowercase(Locale.ROOT)
                val titleHasGoalKeyword = (titleLower.contains("⚽") || titleLower.contains("autogol") ||
                    Regex("""\b(?:gol|goal|rete)\b""").containsMatchIn(titleLower)) &&
                    !titleLower.contains("annullat") && !titleLower.contains("disallowed")

                val scoreIncreased = prevMatch != null && (hScore > prevMatch.homeScore || aScore > prevMatch.awayScore)
                val scoreDecreased = prevMatch != null && (hScore < prevMatch.homeScore || aScore < prevMatch.awayScore)

                val resolvedType = when {
                    scoreDecreased && (topItem.eventType == MatchEventType.SCORE_UPDATE || topItem.eventType == MatchEventType.VAR_DISALLOWED) ->
                        MatchEventType.VAR_DISALLOWED
                    scoreIncreased && titleHasGoalKeyword -> MatchEventType.GOAL
                    scoreIncreased && (topItem.eventType == MatchEventType.SCORE_UPDATE || topItem.hasGoalKeyword) ->
                        MatchEventType.GOAL
                    topItem.eventType == MatchEventType.SCORE_UPDATE &&
                        (topItem.hasGoalKeyword || titleHasGoalKeyword || titleTeams.bracketSide != EventSide.NEUTRAL) ->
                        MatchEventType.GOAL
                    else -> topItem.eventType
                }

                // Ignore blank untracked non-score updates with no minute
                if (prevMatch == null && resolvedType == MatchEventType.SCORE_UPDATE && !hasExplicitScore && topItem.minute == null) {
                    return null
                }

                val autoSecondHalfFromHt = prevMatch?.period == MatchPeriod.HALF_TIME &&
                    topItem.minute == null &&
                    (resolvedType == MatchEventType.GOAL ||
                        resolvedType == MatchEventType.PENALTY_SCORED ||
                        resolvedType == MatchEventType.SCORE_UPDATE ||
                        resolvedType == MatchEventType.RED_CARD ||
                        resolvedType == MatchEventType.DOUBLE_YELLOW)

                val resolvedMinute = when {
                    topItem.minute != null -> topItem.minute
                    autoSecondHalfFromHt -> 46
                    else -> null
                }

                val resolvedPeriod = when {
                    autoSecondHalfFromHt -> MatchPeriod.SECOND_HALF
                    resolvedMinute != null && (resolvedMinute > 100 || (resolvedMinute > 90 && prevMatch?.period == MatchPeriod.EXTRA_TIME)) && topItem.addedMinute == 0 ->
                        MatchPeriod.EXTRA_TIME
                    resolvedMinute != null && resolvedMinute >= 46 && topItem.addedMinute == 0 ->
                        if (prevMatch?.period == MatchPeriod.EXTRA_TIME || resolvedMinute > 100) MatchPeriod.EXTRA_TIME else MatchPeriod.SECOND_HALF
                    resolvedMinute != null && resolvedMinute in 1..45 ->
                        if (prevMatch?.period == MatchPeriod.SECOND_HALF && resolvedMinute >= 45) prevMatch.period else MatchPeriod.FIRST_HALF
                    else -> prevMatch?.period ?: MatchPeriod.FIRST_HALF
                }

                val resolvedSide = inferSideWithHistory(
                    topItem = topItem,
                    resolvedType = resolvedType,
                    homeScore = hScore,
                    awayScore = aScore,
                    prevMatch = prevMatch,
                    titleBracketSide = titleTeams.bracketSide
                )

                val detail = if (resolvedType != topItem.eventType || (resolvedSide != topItem.teamMentionSide)) {
                    LineClassifier.extractCleanDetail(
                        eventType = resolvedType,
                        side = resolvedSide,
                        homeTeam = homeTeam,
                        awayTeam = awayTeam,
                        rawSource = topItem.rawText,
                        hasOwnGoal = topItem.isOwnGoal,
                        hasPenaltyTag = topItem.isPenaltyTag
                    )
                } else {
                    topItem.detail
                }

                return ParsedMatchUpdate(
                    homeTeam = homeTeam,
                    awayTeam = awayTeam,
                    homeScore = hScore,
                    awayScore = aScore,
                    hasExplicitScore = hasExplicitScore,
                    minute = resolvedMinute,
                    addedMinute = topItem.addedMinute,
                    period = resolvedPeriod,
                    eventType = resolvedType,
                    eventSide = resolvedSide,
                    scorerOrDetail = detail,
                    competitionName = finalComp,
                    matchdayOrRound = finalRound,
                    competitionAccentHex = finalAccent,
                    rawSummary = "$homeTeam - $awayTeam • ${topItem.rawText}",
                    isTimelineOnly = false
                )
            }
            else -> return null
        }
    }

    private fun buildHistoricalTimelineUpdate(
        eventLine: ClassifiedLine.EventLine,
        homeTeam: String,
        awayTeam: String,
        compName: String,
        roundStr: String,
        compAccent: String
    ): ParsedMatchUpdate {
        val hScore = eventLine.homeScore ?: 0
        val aScore = eventLine.awayScore ?: 0
        val side = when {
            eventLine.bracketSide != EventSide.NEUTRAL -> eventLine.bracketSide
            eventLine.teamMentionSide != EventSide.NEUTRAL -> eventLine.teamMentionSide
            eventLine.eventType == MatchEventType.GOAL && hScore > 0 && aScore == 0 -> EventSide.HOME
            eventLine.eventType == MatchEventType.GOAL && aScore > 0 && hScore == 0 -> EventSide.AWAY
            else -> EventSide.NEUTRAL
        }
        return ParsedMatchUpdate(
            homeTeam = homeTeam,
            awayTeam = awayTeam,
            homeScore = hScore,
            awayScore = aScore,
            hasExplicitScore = eventLine.hasExplicitScore,
            minute = eventLine.minute,
            addedMinute = eventLine.addedMinute,
            period = eventLine.periodHint,
            eventType = eventLine.eventType,
            eventSide = side,
            scorerOrDetail = eventLine.detail,
            competitionName = compName,
            matchdayOrRound = roundStr,
            competitionAccentHex = compAccent,
            rawSummary = "$homeTeam - $awayTeam • ${eventLine.rawText}",
            isTimelineOnly = true
        )
    }

    private fun inferSideWithHistory(
        topItem: ClassifiedLine.EventLine,
        resolvedType: MatchEventType,
        homeScore: Int,
        awayScore: Int,
        prevMatch: LiveMatch?,
        titleBracketSide: EventSide
    ): EventSide {
        if (prevMatch != null) {
            if (homeScore > prevMatch.homeScore && awayScore == prevMatch.awayScore) return EventSide.HOME
            if (awayScore > prevMatch.awayScore && homeScore == prevMatch.homeScore) return EventSide.AWAY
            if (homeScore < prevMatch.homeScore && awayScore == prevMatch.awayScore) return EventSide.HOME
            if (awayScore < prevMatch.awayScore && homeScore == prevMatch.homeScore) return EventSide.AWAY
        }
        if (topItem.bracketSide != EventSide.NEUTRAL) return topItem.bracketSide
        if (titleBracketSide != EventSide.NEUTRAL) return titleBracketSide
        if (topItem.teamMentionSide != EventSide.NEUTRAL) return topItem.teamMentionSide
        if (prevMatch == null && (resolvedType == MatchEventType.GOAL || resolvedType == MatchEventType.PENALTY_SCORED)) {
            if (homeScore > 0 && awayScore == 0) return EventSide.HOME
            if (awayScore > 0 && homeScore == 0) return EventSide.AWAY
        }
        return EventSide.NEUTRAL
    }

    private fun findMatchingExisting(
        homeTeam: String,
        awayTeam: String,
        existingMatches: Collection<LiveMatch>
    ): LiveMatch? {
        if (existingMatches.isEmpty()) return null
        val hSlug = TeamAliasRegistry.canonicalMatchSlug(homeTeam)
        val aSlug = TeamAliasRegistry.canonicalMatchSlug(awayTeam)
        return existingMatches.firstOrNull { m ->
            TeamAliasRegistry.canonicalMatchSlug(m.homeTeam) == hSlug &&
                TeamAliasRegistry.canonicalMatchSlug(m.awayTeam) == aSlug
        }
    }

    private fun extractCompetition(text: String): Pair<String, String> {
        val lower = text.lowercase(Locale.ROOT)
        for (spec in knownCompetitions) {
            if (spec.keywords.any { kw -> Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(lower) }) {
                return spec.displayName to spec.accentHex
            }
        }
        return "" to "#38BDF8"
    }

    private fun extractMatchdayOrRound(text: String): String {
        val giornataMatch = Regex(
            """\b(?:giornata|round|matchday|turn[o]?)\s*(\d{1,2})\b|\b(\d{1,2})[ª°]?\s*giornata\b""",
            RegexOption.IGNORE_CASE
        ).find(text)
        if (giornataMatch != null) {
            val num = giornataMatch.groupValues[1].ifBlank { giornataMatch.groupValues[2] }
            if (num.isNotBlank()) return "Giornata $num"
        }
        val koRegex = listOf(
            Regex("""\b(?:ottavi(?:\s+di\s+finale)?|round\s+of\s+16)\b""", RegexOption.IGNORE_CASE) to "Ottavi",
            Regex("""\b(?:quarti(?:\s+di\s+finale)?|quarter[\s-]?finals?)\b""", RegexOption.IGNORE_CASE) to "Quarti",
            Regex("""\b(?:semifinal[ie]|semi[\s-]?finals?)\b""", RegexOption.IGNORE_CASE) to "Semifinale",
            Regex("""\b(?:finalissima|gran\s+finale)\b""", RegexOption.IGNORE_CASE) to "Finale"
        )
        for ((regex, label) in koRegex) {
            if (regex.containsMatchIn(text)) return label
        }
        return ""
    }

    private fun classifyOutcomeTag(cl: ClassifiedLine): String = when (cl) {
        is ClassifiedLine.LineupLine -> "Formazione"
        is ClassifiedLine.RatingLine -> "Voto"
        is ClassifiedLine.EditorialLine -> "Editoriale"
        is ClassifiedLine.PhaseLine -> cl.eventType.name
        is ClassifiedLine.EventLine -> cl.eventType.name
    }
}
