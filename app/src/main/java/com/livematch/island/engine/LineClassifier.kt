package com.livematch.island.engine

import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.model.EventSide
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import java.util.Locale

sealed interface ClassifiedLine {
    val rawText: String

    data class LineupLine(
        override val rawText: String,
        val homeTeamHint: String? = null,
        val awayTeamHint: String? = null
    ) : ClassifiedLine

    data class RatingLine(
        override val rawText: String,
        val embeddedFullTime: PhaseLine? = null
    ) : ClassifiedLine

    data class EditorialLine(
        override val rawText: String
    ) : ClassifiedLine

    data class PhaseLine(
        override val rawText: String,
        val eventType: MatchEventType,
        val period: MatchPeriod,
        val minute: Int?,
        val addedMinute: Int,
        val homeScore: Int?,
        val awayScore: Int?,
        val bracketSide: EventSide,
        val detail: String
    ) : ClassifiedLine

    data class EventLine(
        override val rawText: String,
        val eventType: MatchEventType,
        val periodHint: MatchPeriod?,
        val minute: Int?,
        val addedMinute: Int,
        val homeScore: Int?,
        val awayScore: Int?,
        val hasExplicitScore: Boolean,
        val bracketSide: EventSide,
        val teamMentionSide: EventSide,
        val detail: String,
        val hasGoalKeyword: Boolean,
        val isOwnGoal: Boolean,
        val isPenaltyTag: Boolean
    ) : ClassifiedLine
}

/**
 * Stage 2 of the 3-stage Diretta parsing pipeline.
 * Assigns every individual notification line to an exclusive [ClassifiedLine] variant using ONLY
 * that single line's content (isolated minute & bracket score extraction).
 */
object LineClassifier {

    private val lineupRegex = Regex(
        """\b(?:le\s+formazioni\s+sono\s+disponibili|formazioni|formazione(?:\s+(?:iniziale|ufficiale))?|sono\s+disponibili|in\s+panchina|non\s+convocat[oi]|probabili|starting\s+xi|line[\s-]?ups?|on\s+the\s+bench)\b""",
        RegexOption.IGNORE_CASE
    )

    private val preMatchPromoRegex = Regex(
        """\b(?:inizia\s+tra|sta\s+per\s+iniziare|starts\s+in|tra\s+poco|partita\s+in\s+programma|in\s+programma\s+ore|quote|pronostic[oi]|scommesse|bonus)\b""",
        RegexOption.IGNORE_CASE
    )

    private val ratingRegex = Regex(
        """\b(?:voto|rating|valutazione)(?:\s*\d+(?:[.,]\d+)?)?\b|\b(?:mvp|migliore\s+in\s+campo|man\s+of\s+the\s+match)\b""",
        RegexOption.IGNORE_CASE
    )

    private val editorialKeywordRegex = Regex(
        """\b(?:highlights?|pagelle|tabellino|cronaca\s+live|dove\s+vedere|video\s+gol|intervista|conferenza)\b""",
        RegexOption.IGNORE_CASE
    )

    private val knockoutRoundMaskRegex = Regex(
        """\b(?:ottavi|quarti|sedicesimi|trentaduesimi)\s+di\s+finale\b""",
        RegexOption.IGNORE_CASE
    )
    private val postMatchStatusRegex = Regex(
        """\b(?:finale|terminata|finished|full[\s-]?time|FT|AET|DCR|DTS|risultato\s+finale|fine\s+partita)\b""",
        RegexOption.IGNORE_CASE
    )
    private val postMatchRatingRegex = Regex(
        """\bvoto\s+\d+(?:[.,]\d+)?\s*[★⭐]|\b(?:migliore\s+in\s+campo|man\s+of\s+the\s+match|MVP)\b""",
        RegexOption.IGNORE_CASE
    )

    private val addedMinuteRegex = Regex(
        """\b(\d{1,3})\s*(?:['’′]\s*\+\s*|\+\s*)(\d{1,2})(?:\s*['’′]|\s*min\.?\b)?""",
        RegexOption.IGNORE_CASE
    )
    private val regularMinuteRegex = Regex(
        """\b(\d{1,3})(?:\+(\d{1,2}))?\s*(?:['’′]|min\.?\b)""",
        RegexOption.IGNORE_CASE
    )
    private val prefixMinRegex = Regex(
        """\bmin\.?\s*(\d{1,3})\b""",
        RegexOption.IGNORE_CASE
    )

    private val bracketScoreRegex = Regex(
        """(?:\[(\d{1,2})\]\s*[-–:]\s*(\d{1,2})|(\d{1,2})\s*[-–:]\s*\[(\d{1,2})\]|\[\s*(\d{1,2})\s*[-–:]\s*(\d{1,2})\s*\]|(?<!\+)(\b\d{1,2}\b)\s*[-–:]\s*(\b\d{1,2}\b)(?!\s*['’′]))"""
    )
    private val timePrefixGuardRegex = Regex(
        """\b(?:ore|at|alle|start|kickoff\s+at)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val closedBracketAnnotationRegex = Regex("""\[[^\]]*]""")
    private val unclosedTrailingBracketRegex = Regex("""\[[^\]]*$""")

    private val liveEventSignalRegex = Regex(
        """⚽|🟥|🟨|🔄|❌|\bgol!?|\bgoal!?|\brete!?|\bautogol|\bown\s+goal|\brigore|\bpenalty|\bafter\s+penalties|\bvar\b|\bammonizion[ei]|\bammonit[oa]|\bcartellino\s+giallo|\byellow\s+card|\bbooked|\bespulsion[ei]|\bespuls[oa]|\bcartellino\s+rosso|\bred\s+card|\bsent\s+off|\bdoppio\s+giallo|\bsecondo\s+giallo|\bsostituzion[ei]|\bsostituit[oa]|\bcambio|\bsubstitution|\bcalcio\s+d['’]?\s*inizio|\bkick[\s-]?off|\bintervallo|\bfine\s+1°?\s*tempo|\bhalf[\s-]?time|\bsecondo\s+tempo|\bsecond\s+half|\bsupplementari|\bextra\s+time|\bfinale\b|\bfine\s+partita|\brisultato\s+finale|\bterminata|\bfinished|\bfinal\s+score|\bfull[\s-]?time|d\.c\.r\.|d\.t\.s\.|dopo\s+t\.s\.|dopo\s+i\s+rigori|\b(?:HT|FT|AET|DCR|DTS|RIG|PEN|ET)\b""",
        RegexOption.IGNORE_CASE
    )

    fun classify(
        rawLine: String,
        homeTeam: String = "",
        awayTeam: String = ""
    ): ClassifiedLine {
        val line = rawLine.trim()
        if (line.isBlank()) return ClassifiedLine.EditorialLine(rawLine)

        val normalized = NotificationTextExtractor.normalizeForKeywordFilter(line)

        // 1. Lineup detection (exclusive when pre-match lineup / bench text is present)
        if (lineupRegex.containsMatchIn(line) || lineupRegex.containsMatchIn(normalized)) {
            val pair = NotificationSplitter.parseLineTeamsAndScore(line)
            return ClassifiedLine.LineupLine(
                rawText = line,
                homeTeamHint = pair?.homeTeam,
                awayTeamHint = pair?.awayTeam
            )
        }

        // 2. Editorial & pre-match promo detection
        if (preMatchPromoRegex.containsMatchIn(line) || preMatchPromoRegex.containsMatchIn(normalized)) {
            return ClassifiedLine.EditorialLine(line)
        }
        if (editorialKeywordRegex.containsMatchIn(line)) {
            return ClassifiedLine.EditorialLine(line)
        }
        val lower = line.lowercase(Locale.ROOT)
        val hasLiveIndicator = liveEventSignalRegex.containsMatchIn(line)
        if (line.count { it == '|' } >= 2 && !hasLiveIndicator) {
            return ClassifiedLine.EditorialLine(line)
        }

        // Extract teams context if line itself contains "TeamA - TeamB ..." (Case A grouped)
        val lineTeams = NotificationSplitter.parseLineTeamsAndScore(line)
        val effectiveHome = homeTeam.ifBlank { lineTeams?.homeTeam.orEmpty() }
        val effectiveAway = awayTeam.ifBlank { lineTeams?.awayTeam.orEmpty() }

        // Isolated minute & isolated score strictly from THIS line only
        val (minute, addedMinute) = extractIsolatedMinute(line)
        val scoreInfo = extractIsolatedScore(line, lineTeams)
        val homeScore = scoreInfo?.first
        val awayScore = scoreInfo?.second
        val bracketSide = scoreInfo?.third ?: EventSide.NEUTRAL

        // Fulltime check (masking knockout round names like "Ottavi di finale")
        val maskedLower = knockoutRoundMaskRegex.replace(lower, " ")
        val maskedRaw = knockoutRoundMaskRegex.replace(line, " ")
        val isFullTime = containsAny(
            maskedLower,
            "fine partita", "risultato finale", "terminata", "dopo i rigori",
            "d.c.r.", "d.t.s.", "dopo t.s.", "full time", "full-time",
            "final score", "finished", "after penalties"
        ) || Regex("""\bfinale\b""", RegexOption.IGNORE_CASE).containsMatchIn(maskedLower) ||
            Regex("""\b(?:FT|AET|DCR|DTS)\b""", RegexOption.IGNORE_CASE).containsMatchIn(maskedRaw)

        // 3. Rating / MVP / Favorite-star detection
        val isRating = ratingRegex.containsMatchIn(lower) || ratingRegex.containsMatchIn(normalized)
        val hasGoalKeyword = containsGoalKeyword(lower)
        val isRedCard = line.contains("🟥") || containsAny(lower, "espulsione", "espulso", "espulsa", "cartellino rosso", "red card", "sent off")
        val isDoubleYellow = containsAny(lower, "doppio giallo", "secondo giallo", "2° giallo", "second yellow", "two yellow")
        val hasStarMarker = line.contains("★") || line.contains("⭐")

        val isSubstitutionForRating = line.contains("🔄") || containsAny(
            lower,
            "sostituzione", "sostituito", "sostituita", "subentrato", "subentrata",
            "cambio", "substitution", "substituted", "subbed"
        )
        if (isRating || (hasStarMarker && !hasGoalKeyword && !isFullTime && !isRedCard && !isDoubleYellow && !isSubstitutionForRating)) {
            val embeddedFt = if (isRating && isFullTime) {
                ClassifiedLine.PhaseLine(
                    rawText = line,
                    eventType = MatchEventType.FULLTIME,
                    period = MatchPeriod.FULL_TIME,
                    minute = minute,
                    addedMinute = 0,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    bracketSide = EventSide.NEUTRAL,
                    detail = "Risultato finale"
                )
            } else {
                null
            }
            return ClassifiedLine.RatingLine(rawText = line, embeddedFullTime = embeddedFt)
        }

        // Check prose editorial sentences with no score, no minute, and no live event/phase keyword
        val hasExplicitScore = homeScore != null && awayScore != null
        if (!hasExplicitScore && minute == null && !hasLiveIndicator) {
            return ClassifiedLine.EditorialLine(line)
        }

        // 4. Phase lines
        val isHalfTime = containsAny(
            lower,
            "fine 1° tempo", "fine 1 tempo", "fine primo tempo", "intervallo", "half-time", "half time"
        ) || Regex("""\bHT\b""").containsMatchIn(line)

        val isSecondHalf = containsAny(
            lower,
            "inizio 2° tempo", "inizio 2 tempo", "inizio secondo tempo", "2° tempo", "secondo tempo",
            "second half", "2nd half"
        )

        val isExtraTime = containsAny(
            lower,
            "tempi supplementari", "supplementari", "extra time"
        ) || Regex("""\b(?:ET|SUP)\b""").containsMatchIn(line)

        val isPenaltiesShootout = containsAny(
            lower,
            "calci di rigore", "ai rigori", "penalty shootout", "penalties"
        ) || Regex("""\b(?:RIG|PEN)\b""").containsMatchIn(line) ||
            (Regex("""\brigori\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower) && !hasGoalKeyword && !isFullTime)

        val isKickoff = containsAny(
            lower,
            "calcio d'inizio", "calcio d’inizio", "calcio d inizio",
            "inizio partita", "partita iniziata", "kick-off", "kick off", "match started"
        )

        val isDisallowKeyword = containsAny(
            lower,
            "gol annullato", "rete annullata", "annullato", "annullata",
            "disallowed", "no goal", "no gol", "overturned", "cancelled"
        )
        val isVar = Regex("""\bvar\b""").containsMatchIn(lower)
        val isVarPenalty = containsAny(
            lower,
            "rigore var", "rigore confermato", "rigore dopo var",
            "var penalty", "penalty confirmed", "var: rigore", "var rigore"
        )
        val isVarCheck = !isVarPenalty && !isDisallowKeyword && (
            containsAny(
                lower,
                "controllo var", "verifica var", "check var", "var check",
                "var in corso", "revisione var", "on-field review", "on field review"
            ) || (isVar && !hasGoalKeyword)
        )

        val isYellowCard = !isDoubleYellow && !isRedCard && (
            line.contains("🟨") || containsAny(
                lower,
                "ammonizione", "ammonito", "ammonita", "cartellino giallo", "yellow card", "booked"
            )
        )

        val isSubstitution = line.contains("🔄") || containsAny(
            lower,
            "sostituzione", "sostituito", "sostituita", "subentrato", "subentrata",
            "entra in campo", "esce dal campo",
            "cambio", "substitution", "substituted", "subbed", "entra ", "esce ", "sub:"
        )

        val isPenaltyMissed = containsAny(
            lower,
            "rigore sbagliato", "rigore fallito", "rigore parato", "errore dal dischetto",
            "penalty missed", "missed penalty", "penalty saved"
        )
        val isPenaltyScoredExplicit = !isPenaltyMissed && !isVarPenalty && !hasGoalKeyword && containsAny(
            lower,
            "rigore segnato", "rigore trasformato", "trasforma il rigore", "penalty scored", "scored penalty"
        )
        val isPenaltyAwarded = !isPenaltyMissed && !isPenaltyScoredExplicit && !isVarPenalty && !isPenaltiesShootout && !hasGoalKeyword && !isFullTime && (
            containsAny(lower, "calcio di rigore", "rigore assegnato", "rigore per", "penalty awarded") ||
                Regex("""\b(?:penalty!?|rigore!?)\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
        )
        val isAddedTime = !hasGoalKeyword && !isRedCard && !isYellowCard && !isSubstitution && !isFullTime &&
            containsAny(lower, "tempo di recupero", "minuti di recupero", "min. di recupero", "recupero")

        // Emit PhaseLine when phase keyword dominates (no overriding card/goal/VAR event)
        val hasPrimaryEventOverride = isVarPenalty || isDisallowKeyword || isVarCheck ||
            isPenaltyMissed || isPenaltyScoredExplicit || isPenaltyAwarded ||
            isDoubleYellow || isRedCard || (isYellowCard && !hasGoalKeyword) ||
            (isSubstitution && !hasGoalKeyword) || hasGoalKeyword ||
            (bracketSide != EventSide.NEUTRAL && !isHalfTime && !isPenaltiesShootout && !isFullTime)

        if (!hasPrimaryEventOverride) {
            when {
                isFullTime -> return ClassifiedLine.PhaseLine(
                    rawText = line,
                    eventType = MatchEventType.FULLTIME,
                    period = MatchPeriod.FULL_TIME,
                    minute = minute,
                    addedMinute = 0,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    bracketSide = EventSide.NEUTRAL,
                    detail = "Risultato finale"
                )
                isPenaltiesShootout -> return ClassifiedLine.PhaseLine(
                    rawText = line,
                    eventType = MatchEventType.PENALTIES,
                    period = MatchPeriod.PENALTIES,
                    minute = minute,
                    addedMinute = 0,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    bracketSide = EventSide.NEUTRAL,
                    detail = "Calci di rigore"
                )
                isHalfTime -> return ClassifiedLine.PhaseLine(
                    rawText = line,
                    eventType = MatchEventType.HALFTIME,
                    period = MatchPeriod.HALF_TIME,
                    minute = minute,
                    addedMinute = 0,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    bracketSide = EventSide.NEUTRAL,
                    detail = "Fine 1° tempo"
                )
                isSecondHalf -> return ClassifiedLine.PhaseLine(
                    rawText = line,
                    eventType = MatchEventType.SECOND_HALF,
                    period = MatchPeriod.SECOND_HALF,
                    minute = minute,
                    addedMinute = 0,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    bracketSide = EventSide.NEUTRAL,
                    detail = "Inizio 2° tempo"
                )
                isExtraTime -> return ClassifiedLine.PhaseLine(
                    rawText = line,
                    eventType = MatchEventType.EXTRA_TIME,
                    period = MatchPeriod.EXTRA_TIME,
                    minute = minute,
                    addedMinute = 0,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    bracketSide = EventSide.NEUTRAL,
                    detail = "Tempi supplementari"
                )
                isKickoff || (minute == 1 && !hasExplicitScore && !isAddedTime) -> return ClassifiedLine.PhaseLine(
                    rawText = line,
                    eventType = MatchEventType.KICKOFF,
                    period = MatchPeriod.FIRST_HALF,
                    minute = minute ?: 1,
                    addedMinute = 0,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    bracketSide = EventSide.NEUTRAL,
                    detail = "Calcio d'inizio"
                )
            }
        }

        // Fulltime + goal word edge case is handled in MatchIngestionEngine as FULLTIME phase;
        // if standalone isFullTime even alongside score, prioritize FULLTIME when isFullTime is explicit:
        if (isFullTime && !isDisallowKeyword && !isVarCheck) {
            return ClassifiedLine.PhaseLine(
                rawText = line,
                eventType = MatchEventType.FULLTIME,
                period = MatchPeriod.FULL_TIME,
                minute = minute,
                addedMinute = 0,
                homeScore = homeScore,
                awayScore = awayScore,
                bracketSide = EventSide.NEUTRAL,
                detail = "Risultato finale"
            )
        }

        val eventType = when {
            isVarPenalty -> MatchEventType.VAR_PENALTY
            isDisallowKeyword -> MatchEventType.VAR_DISALLOWED
            isVarCheck -> MatchEventType.VAR_CHECK
            isPenaltyMissed -> MatchEventType.PENALTY_MISSED
            isPenaltyScoredExplicit -> MatchEventType.PENALTY_SCORED
            isPenaltyAwarded -> MatchEventType.PENALTY_AWARDED
            isDoubleYellow -> MatchEventType.DOUBLE_YELLOW
            isRedCard -> MatchEventType.RED_CARD
            isYellowCard && !hasGoalKeyword -> MatchEventType.YELLOW_CARD
            isSubstitution && !hasGoalKeyword -> MatchEventType.SUBSTITUTION
            isAddedTime -> MatchEventType.ADDED_TIME
            hasGoalKeyword || bracketSide != EventSide.NEUTRAL -> MatchEventType.GOAL
            else -> MatchEventType.SCORE_UPDATE
        }

        val mentionSide = inferSideFromLine(line, lineTeams, bracketSide, effectiveHome, effectiveAway)
        val detailSource = lineTeams?.trailingDetail?.ifBlank { line } ?: line
        val hasOwnGoal = Regex("""\b(?:autogol|own\s+goal|aut\.?)\b""", RegexOption.IGNORE_CASE).containsMatchIn(line)
        val hasPenTag = Regex("""\((?:rig\.?|pen\.?)\)|\brigore\b|\bpenalty\b""", RegexOption.IGNORE_CASE).containsMatchIn(line)

        val cleanedDetail = extractCleanDetail(
            eventType = eventType,
            side = mentionSide,
            homeTeam = effectiveHome,
            awayTeam = effectiveAway,
            rawSource = detailSource,
            hasOwnGoal = hasOwnGoal,
            hasPenaltyTag = hasPenTag
        )

        val periodHint = when {
            isExtraTime || (minute != null && minute > 100 && addedMinute == 0) -> MatchPeriod.EXTRA_TIME
            minute != null && minute >= 46 && addedMinute == 0 -> MatchPeriod.SECOND_HALF
            minute != null && minute in 1..45 -> MatchPeriod.FIRST_HALF
            else -> null
        }

        return ClassifiedLine.EventLine(
            rawText = line,
            eventType = eventType,
            periodHint = periodHint,
            minute = minute,
            addedMinute = addedMinute,
            homeScore = homeScore,
            awayScore = awayScore,
            hasExplicitScore = hasExplicitScore,
            bracketSide = bracketSide,
            teamMentionSide = mentionSide,
            detail = cleanedDetail,
            hasGoalKeyword = hasGoalKeyword,
            isOwnGoal = hasOwnGoal,
            isPenaltyTag = hasPenTag
        )
    }

    internal fun extractIsolatedMinute(text: String): Pair<Int?, Int> {
        val addedMatch = addedMinuteRegex.find(text)
        if (addedMatch != null) {
            val base = addedMatch.groupValues[1].toIntOrNull()
            val added = addedMatch.groupValues[2].toIntOrNull() ?: 0
            if (base != null && base in 1..130 && added in 1..30) {
                return base to added
            }
        }
        for (regMatch in regularMinuteRegex.findAll(text)) {
            val min = regMatch.groupValues[1].toIntOrNull()
            val added = regMatch.groupValues[2].toIntOrNull() ?: 0
            if (min != null && min in 1..130) {
                return min to added
            }
        }
        prefixMinRegex.find(text)?.let { pref ->
            val min = pref.groupValues[1].toIntOrNull()
            if (min != null && min in 1..130) {
                return min to 0
            }
        }
        return null to 0
    }

    internal fun extractIsolatedScore(
        line: String,
        lineTeams: ParsedTitleTeams? = null
    ): Triple<Int, Int, EventSide>? {
        if (lineTeams?.homeScore != null && lineTeams.awayScore != null) {
            return Triple(lineTeams.homeScore, lineTeams.awayScore, lineTeams.bracketSide)
        }
        if (line.isBlank()) return null
        for (match in bracketScoreRegex.findAll(line)) {
            val prefix = line.substring(0, match.range.first)
            if (timePrefixGuardRegex.containsMatchIn(prefix)) continue

            val (s1Str, s2Str, side) = when {
                match.groupValues[1].isNotBlank() -> Triple(match.groupValues[1], match.groupValues[2], EventSide.HOME)
                match.groupValues[3].isNotBlank() -> Triple(match.groupValues[3], match.groupValues[4], EventSide.AWAY)
                match.groupValues[5].isNotBlank() -> Triple(match.groupValues[5], match.groupValues[6], EventSide.NEUTRAL)
                else -> Triple(match.groupValues[7], match.groupValues[8], EventSide.NEUTRAL)
            }
            val s1 = s1Str.toIntOrNull() ?: continue
            val s2 = s2Str.toIntOrNull() ?: continue
            if (s1 in 0..25 && s2 in 0..25) {
                return Triple(s1, s2, side)
            }
        }
        return null
    }

    fun isPostMatchNotificationMarker(rawLine: String): Boolean {
        val maskedLine = knockoutRoundMaskRegex.replace(rawLine, " ")
        return postMatchStatusRegex.containsMatchIn(maskedLine) ||
            postMatchRatingRegex.containsMatchIn(maskedLine)
    }

    private fun inferSideFromLine(
        line: String,
        lineTeams: ParsedTitleTeams?,
        bracketSide: EventSide,
        homeTeam: String,
        awayTeam: String
    ): EventSide {
        if (bracketSide != EventSide.NEUTRAL) return bracketSide
        if (homeTeam.isBlank() || awayTeam.isBlank()) return EventSide.NEUTRAL

        val detailToScan = lineTeams?.trailingDetail?.ifBlank { "" } ?: line
        if (detailToScan.isBlank()) return EventSide.NEUTRAL

        val homeTokens = teamSearchTokens(homeTeam)
        val awayTokens = teamSearchTokens(awayTeam)
        val detailLower = detailToScan.lowercase(Locale.ROOT)
        val homeMatched = homeTokens.any { tok -> Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(detailLower) }
        val awayMatched = awayTokens.any { tok -> Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(detailLower) }
        return when {
            homeMatched && !awayMatched -> EventSide.HOME
            awayMatched && !homeMatched -> EventSide.AWAY
            else -> EventSide.NEUTRAL
        }
    }

    private fun teamSearchTokens(teamName: String): List<String> {
        val raw = teamName.trim().lowercase(Locale.ROOT)
        val alias = TeamAliasRegistry.resolveSearchAlias(teamName).lowercase(Locale.ROOT)
        val tokens = LinkedHashSet<String>()
        if (raw.length >= 3) tokens.add(raw)
        if (alias.length >= 3) tokens.add(alias)
        raw.split(Regex("\\s+")).filter { it.length >= 4 }.forEach { tokens.add(it) }
        return tokens.toList()
    }

    internal fun extractCleanDetail(
        eventType: MatchEventType,
        side: EventSide,
        homeTeam: String,
        awayTeam: String,
        rawSource: String,
        hasOwnGoal: Boolean,
        hasPenaltyTag: Boolean
    ): String {
        var cleaned = rawSource
        if (cleaned.isNotBlank()) {
            if (homeTeam.isNotBlank()) cleaned = cleaned.replace(homeTeam, "", ignoreCase = true)
            if (awayTeam.isNotBlank()) cleaned = cleaned.replace(awayTeam, "", ignoreCase = true)
            cleaned = cleaned.replace(bracketScoreRegex, "")
            cleaned = cleaned.replace(Regex("""\((?:non\s+dal\s+campo|not\s+on\s+pitch|panchina|allenatore)\)""", RegexOption.IGNORE_CASE), "")
            cleaned = cleaned.replace(closedBracketAnnotationRegex, "")
            cleaned = cleaned.replace(unclosedTrailingBracketRegex, "")
            cleaned = cleaned.replace(addedMinuteRegex, "")
            cleaned = cleaned.replace(regularMinuteRegex, "")
            cleaned = cleaned.replace(prefixMinRegex, "")
            cleaned = cleaned.replace(ratingRegex, "")
            cleaned = cleaned.replace(Regex("""[⚽🟥🟨🔄❌▶️⏸️🏁⏱️🎯★⭐]"""), "")
            cleaned = cleaned.replace(
                Regex(
                    """\b(?:gol!?|goal!?|rete!?|espulsion[ei]|espuls[oa]|cartellino\s+rosso|red\s+card|sent\s+off|ammonizion[ei]|ammonit[oa]|cartellino\s+giallo|yellow\s+card|booked|doppio\s+giallo|second\s+yellow|sostituzion[ei]|entra\s+in\s+campo|esce\s+dal\s+campo|cambio|substitution|substituted|subbed|gol\s+annullato|annullat[oa]|disallowed|no\s+goal|no\s+gol|var|rigore\s+(?:segnato|trasformato|sbagliato|fallito|parato|assegnato|confermato)|penalty\s+(?:scored|missed|saved|awarded|confirmed)|calcio\s+d['’]?\s*inizio|kick[\s-]?off|fine\s+1°?\s*tempo|intervallo|half[\s-]?time|inizio\s+2°?\s*tempo|second\s+half|fine\s+partita|risultato\s+finale|finale|finished|d\.c\.r\.|d\.t\.s\.|dopo\s+t\.s\.|dopo\s+i\s+rigori|after\s+penalties|full[\s-]?time|tempi\s+supplementari|extra\s+time|calci\s+di\s+rigore|penalties|live)\b""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            cleaned = cleaned.replace(Regex("""\(\s*\)"""), "")
            val keepInitialPeriod = Regex(""".*\s[A-Za-z]\.$""").matches(
                cleaned.replace(Regex("""\s+"""), " ").trim()
            )
            cleaned = cleaned.replace(Regex("""\s+"""), " ")
                .trim(' ', ':', '-', '–', '—', '•', ',', '!', '?', '(', ')', '[', ']', '★', '⭐')
            if (!keepInitialPeriod) {
                cleaned = cleaned.trimEnd('.').trim()
            }
        }

        val sideTeam = when (side) {
            EventSide.HOME -> homeTeam
            EventSide.AWAY -> awayTeam
            EventSide.NEUTRAL -> ""
        }
        val looksLikeCardOrFoul = Regex(
            """\b(?:ammonit[oa]|ammonizion[ei]|giallo|yellow|fallo|foul|espuls[oa]|espulsion[ei]|rosso|red\s+card|booked|sostituz\w*|cambio|substitution)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(rawSource)

        return when (eventType) {
            MatchEventType.GOAL, MatchEventType.PENALTY_SCORED -> {
                val validScorer = !looksLikeCardOrFoul && cleaned.length >= 2
                val base = if (validScorer) cleaned else if (sideTeam.isNotBlank()) "Gol $sideTeam" else "Gol!"
                val suffix = when {
                    hasOwnGoal && !base.contains("autogol", true) && !base.contains("own", true) -> " (Aut.)"
                    (hasPenaltyTag || eventType == MatchEventType.PENALTY_SCORED) &&
                        !base.contains("rig", true) && !base.contains("pen", true) -> " (Rig.)"
                    else -> ""
                }
                (base + suffix).trim()
            }
            MatchEventType.PENALTY_MISSED -> {
                if (cleaned.length >= 2) "Rigore sbagliato ($cleaned)" else if (sideTeam.isNotBlank()) "Rigore sbagliato ($sideTeam)" else "Rigore sbagliato"
            }
            MatchEventType.VAR_CHECK -> if (sideTeam.isNotBlank()) "Controllo VAR $sideTeam" else "Controllo VAR"
            MatchEventType.VAR_DISALLOWED -> if (cleaned.length >= 2) "Gol annullato VAR ($cleaned)" else "Gol annullato (VAR)"
            MatchEventType.PENALTY_AWARDED -> if (sideTeam.isNotBlank()) "Calcio di rigore $sideTeam" else "Calcio di rigore"
            MatchEventType.VAR_PENALTY -> if (sideTeam.isNotBlank()) "Rigore VAR $sideTeam" else "Rigore confermato (VAR)"
            MatchEventType.YELLOW_CARD, MatchEventType.DOUBLE_YELLOW, MatchEventType.RED_CARD -> {
                if (cleaned.length >= 2) cleaned else "Panchina"
            }
            MatchEventType.SUBSTITUTION -> if (cleaned.length >= 2) cleaned else if (sideTeam.isNotBlank()) "Sostituzione $sideTeam" else "Sostituzione"
            MatchEventType.KICKOFF -> "Calcio d'inizio"
            MatchEventType.HALFTIME -> "Fine 1° tempo"
            MatchEventType.SECOND_HALF -> "Inizio 2° tempo"
            MatchEventType.EXTRA_TIME -> "Tempi supplementari"
            MatchEventType.PENALTIES -> "Calci di rigore"
            MatchEventType.ADDED_TIME -> if (cleaned.length >= 2) cleaned else "Tempo di recupero"
            MatchEventType.FULLTIME -> "Risultato finale"
            MatchEventType.SCORE_UPDATE -> if (cleaned.length >= 2) cleaned else "Aggiornamento live"
        }
    }

    private fun containsGoalKeyword(lower: String): Boolean {
        if (lower.contains("⚽") || lower.contains("autogol") || lower.contains("own goal")) return true
        if (Regex("""\b(?:gol|goal|rete)\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
            return !containsAny(lower, "gol annullato", "rete annullata", "no goal", "no gol", "disallowed")
        }
        return false
    }

    private fun containsAny(lower: String, vararg terms: String): Boolean = terms.any { lower.contains(it) }
}
