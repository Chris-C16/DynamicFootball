package com.livematch.island.engine

import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import java.util.Locale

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
    val rawSummary: String
)

data class NotificationParseReport(
    val updates: List<ParsedMatchUpdate>,
    val ignoreReason: String? = null,
    val lineOutcomes: List<String> = emptyList()
)

object DirettaNotificationParser {

    const val IGNORE_REASON_PREMATCH_OR_RATING = "Ignorata (Pre-partita / Formazione / Voto)"
    const val IGNORE_REASON_ALREADY_FINISHED = "Ignorata (Partita già terminata)"
    const val IGNORE_REASON_EDITORIAL_HIGHLIGHTS = "Editoriale / Highlights"

    private val leadingTagRegex = Regex(
        """^(?:⚽|🟥|🟨|🔄|❌|▶️|⏸️|🏁|⏱️|🎯|★|⭐|\s)*(?:gol!?|goal!?|rete!?|live|var|ft|ht|rig|pen|espulsione|cartellino\s+rosso|red\s+card|ammonizione|cartellino\s+giallo|yellow\s+card|doppio\s+giallo|second\s+yellow|sostituzione|cambio|substitution|calcio\s+d['’]?inizio|kick[\s-]?off|intervallo|fine\s+partita|risultato\s+finale|finale|full[\s-]?time|half[\s-]?time|inizio\s+2°?\s*tempo|second\s+half)\s*[:\-–—!]?\s*""",
        RegexOption.IGNORE_CASE
    )

    private val lineupSignalRegex = Regex(
        """\b(?:formazioni|formazione(?:\s+(?:iniziale|ufficiale))?|sono\s+disponibili|starting\s+xi|line[\s-]?ups?|on\s+the\s+bench|in\s+panchina)\b""",
        RegexOption.IGNORE_CASE
    )

    private val editorialPromoRegex = Regex(
        """\b(?:highlights?|pagelle|tabellino|cronaca\s+live|dove\s+vedere|video\s+gol|intervista|conferenza)\b""",
        RegexOption.IGNORE_CASE
    )

    private val liveEventIndicatorRegex = Regex(
        """⚽|🟥|🟨|🔄|❌|\bgol!?|\bgoal!?|\brete!?|\bammoniz\w*|\bespuls\w*|\bcartellino\s+(?:giallo|rosso)|\bfinale\b|\bintervallo\b""",
        RegexOption.IGNORE_CASE
    )

    private val lineupSuffixStripRegex = Regex(
        """\s*(?:[★⭐].*|(?:le\s+)?formazion[ei]\b.*|starting\s+xi\b.*|line[\s-]?ups?\b.*|sono\s+disponibili\b.*)$""",
        RegexOption.IGNORE_CASE
    )

    private val preMatchOrLineupRegex = Regex(
        """\b(?:formazioni|formazione(?:\s+(?:iniziale|ufficiale))?|sono\s+disponibili|disponibili|ufficiali|in\s+panchina|non\s+convocat[oi]|probabili|starting\s+xi|line[\s-]?ups?|on\s+the\s+bench|inizia\s+tra|sta\s+per\s+iniziare|starts\s+in|tra\s+poco|partita\s+in\s+programma|in\s+programma\s+ore|quote|pronostic[oi]|scommesse|bonus)\b""",
        RegexOption.IGNORE_CASE
    )

    private val ratingOrAwardRegex = Regex(
        """\b(?:voto|rating|valutazione)(?:\s*\d+(?:[.,]\d+)?)?\b|\b(?:mvp|migliore\s+in\s+campo|man\s+of\s+the\s+match)\b""",
        RegexOption.IGNORE_CASE
    )

    private val knockoutRoundMaskRegex = Regex(
        """\b(?:ottavi|quarti|sedicesimi|trentaduesimi)\s+di\s+finale\b""",
        RegexOption.IGNORE_CASE
    )

    private val closedBracketAnnotationRegex = Regex("""\[[^\]]*]""")
    private val unclosedTrailingBracketRegex = Regex("""\[[^\]]*$""")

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
    private val formatASingleLineRegex = Regex(
        """^(.+?)\s+[-–—]\s+(.+?)\s+(?:[⚽🟥🟨❌⏱️🔄🎯▶️⏸️🏁]+\s*)?(?:(\d{1,3}(?:\+\d{1,2})?)['’′]\s*)?(?:(?:Gol|Goal|Rete)!?\s*)?(\[)?(\d{1,2})(\])?\s*[-–:]\s*(\[)?(\d{1,2})(\])?(?:\s+(.*))?$""",
        RegexOption.IGNORE_CASE
    )
    private val scoreBetweenTeamsRegex = Regex(
        """^(.+?)\s+(\[?\d{1,2}\]?)\s*[:\-–]\s*(\[?\d{1,2}\]?)\s+(.+?)$"""
    )
    private val teamsSeparatedRegex = Regex(
        """^(.+?)\s+(?:-|–|—|vs\.?)\s+(.+?)(?:\s+\(?(\[?\d{1,2}\]?)\s*[:\-–]\s*(\[?\d{1,2}\]?)\)?)?$""",
        RegexOption.IGNORE_CASE
    )
    private val standaloneScoreRegex = Regex(
        """(?:\[(\d{1,2})\]\s*[:\-–]\s*(\d{1,2})|(\d{1,2})\s*[:\-–]\s*\[(\d{1,2})\]|\[\s*(\d{1,2})\s*[:\-–]\s*(\d{1,2})\s*\]|(?<!\+)(\b\d{1,2}\b)\s*[:\-–]\s*(\b\d{1,2}\b)(?!\s*['’′]))"""
    )
    private val timePrefixGuardRegex = Regex(
        """\b(?:ore|at|alle|start|kickoff\s+at)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private data class TeamScoreExtraction(
        val homeTeam: String,
        val awayTeam: String,
        val homeScore: Int?,
        val awayScore: Int?,
        val bracketSide: EventSide,
        val trailingDetail: String = ""
    )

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
        existingMatches: Collection<LiveMatch> = emptyList()
    ): NotificationParseReport {
        val cleanTitle = title.trim()
        val bodyCandidates = listOf(bigText, text, subText)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        // Always split multiline bigText/text into lines so Diretta stacked notifications
        // can be parsed line-by-line even when EXTRA_TEXT_LINES is empty.
        val effectiveLines: List<String> = when {
            textLines.isNotEmpty() -> textLines.map { it.trim() }.filter { it.isNotBlank() }
            bigText.contains('\n') -> bigText.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            text.contains('\n') -> text.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }

        if (effectiveLines.isNotEmpty()) {
            val titleExt = extractTeamsAndScore(cleanTitle)
            val isSingleMatchStacked = titleExt != null && !linesContainDistinctMatch(titleExt, effectiveLines)
            if (isSingleMatchStacked) {
                return parseSingleMatchStackedNotification(
                    cleanTitle = cleanTitle,
                    titleExt = titleExt!!,
                    lines = effectiveLines,
                    subText = subText,
                    existingMatches = existingMatches
                )
            }
            return parseInboxGroupNotification(
                cleanTitle = cleanTitle,
                bodyCandidates = bodyCandidates,
                lines = effectiveLines,
                subText = subText,
                existingMatches = existingMatches
            )
        }

        val fullNotificationText = (listOf(cleanTitle) + bodyCandidates)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (containsBlockedLineupOrPromo(fullNotificationText) || containsEditorialOrArticlePromo(fullNotificationText)) {
            return NotificationParseReport(emptyList(), IGNORE_REASON_PREMATCH_OR_RATING)
        }

        val combinedBody = bodyCandidates.joinToString(" • ")
        val (single, reason) = parseSingleSegmentWithReason(
            header = cleanTitle,
            body = combinedBody,
            existingMatches = existingMatches
        )
        return if (single != null) {
            NotificationParseReport(listOf(single))
        } else {
            NotificationParseReport(emptyList(), reason)
        }
    }

    private fun linesContainDistinctMatch(titleExt: TeamScoreExtraction, lines: List<String>): Boolean {
        val titleHomeSlug = TeamAliasRegistry.canonicalMatchSlug(titleExt.homeTeam)
        val titleAwaySlug = TeamAliasRegistry.canonicalMatchSlug(titleExt.awayTeam)
        for (line in lines) {
            if (containsBlockedLineupOrPromo(line) || containsEditorialOrArticlePromo(line)) continue
            val cand = extractTeamsAndScore(line) ?: continue
            val cHome = TeamAliasRegistry.canonicalMatchSlug(cand.homeTeam)
            val cAway = TeamAliasRegistry.canonicalMatchSlug(cand.awayTeam)
            if (cHome != titleHomeSlug || cAway != titleAwaySlug) {
                return true
            }
        }
        return false
    }

    private fun parseSingleMatchStackedNotification(
        cleanTitle: String,
        titleExt: TeamScoreExtraction,
        lines: List<String>,
        subText: String,
        existingMatches: Collection<LiveMatch>
    ): NotificationParseReport {
        val lineOutcomes = ArrayList<String>(lines.size)
        val parsedTopDown = ArrayList<ParsedMatchUpdate>(lines.size)
        var firstIgnoreReason: String? = null
        val prevMatch = findMatchingExisting(titleExt.homeTeam, titleExt.awayTeam, existingMatches)
        val baseTeamHeader = "${titleExt.homeTeam} - ${titleExt.awayTeam}"
        val metaText = listOf(cleanTitle, subText).filter { it.isNotBlank() }.joinToString(" • ")
        val (titleCompName, titleCompAccent) = extractCompetition(metaText)
        val titleRound = extractMatchdayOrRound(metaText)

        lines.forEachIndexed { idx, line ->
            if (containsBlockedLineupOrPromo(line)) {
                val detailReason = classifyDiscardDetail(line, IGNORE_REASON_PREMATCH_OR_RATING)
                lineOutcomes.add("L${idx + 1} [$detailReason]: $line")
                if (firstIgnoreReason == null) firstIgnoreReason = IGNORE_REASON_PREMATCH_OR_RATING
                return@forEachIndexed
            }
            if (containsEditorialOrArticlePromo(line)) {
                lineOutcomes.add("L${idx + 1} [$IGNORE_REASON_EDITORIAL_HIGHLIGHTS]: $line")
                return@forEachIndexed
            }

            val lineHasTeams = extractTeamsAndScore(line) != null
            val segHeader = if (lineHasTeams) line else baseTeamHeader
            val segBody = if (lineHasTeams) "" else line
            // Pass existingMatches only when rating+Finale needs tracked-match check;
            // otherwise pass emptyList() so older goals (e.g. [1]-0) never regress vs 2-0/3-0 and trigger VAR_DISALLOWED.
            val segExisting = if (ratingOrAwardRegex.containsMatchIn(line) && prevMatch != null) {
                listOf(prevMatch)
            } else {
                emptyList()
            }

            val (parsedRaw, reason) = parseSingleSegmentWithReason(
                header = segHeader,
                body = segBody,
                existingMatches = segExisting
            )

            if (parsedRaw != null) {
                val resolvedHomeScore = if (parsedRaw.hasExplicitScore) parsedRaw.homeScore else (titleExt.homeScore ?: parsedRaw.homeScore)
                val resolvedAwayScore = if (parsedRaw.hasExplicitScore) parsedRaw.awayScore else (titleExt.awayScore ?: parsedRaw.awayScore)
                val resolvedExplicit = parsedRaw.hasExplicitScore || (titleExt.homeScore != null && titleExt.awayScore != null)
                val finalCompName = parsedRaw.competitionName.ifBlank { titleCompName }
                val finalRound = parsedRaw.matchdayOrRound.ifBlank { titleRound }
                val finalAccent = if (parsedRaw.competitionName.isNotBlank()) parsedRaw.competitionAccentHex else titleCompAccent
                val enriched = parsedRaw.copy(
                    homeScore = resolvedHomeScore,
                    awayScore = resolvedAwayScore,
                    hasExplicitScore = resolvedExplicit,
                    competitionName = finalCompName,
                    matchdayOrRound = finalRound,
                    competitionAccentHex = finalAccent,
                    rawSummary = "$baseTeamHeader • $line"
                )
                parsedTopDown.add(enriched)
                lineOutcomes.add("L${idx + 1} [OK -> ${enriched.eventType.name} ${enriched.homeTeam} ${enriched.homeScore}-${enriched.awayScore} ${enriched.awayTeam}]: $line")
            } else {
                if (firstIgnoreReason == null && reason != null) {
                    firstIgnoreReason = reason
                }
                val detailReason = classifyDiscardDetail(line, reason)
                lineOutcomes.add("L${idx + 1} [$detailReason]: $line")
            }
        }

        if (parsedTopDown.isEmpty()) {
            return NotificationParseReport(
                updates = emptyList(),
                ignoreReason = firstIgnoreReason ?: IGNORE_REASON_PREMATCH_OR_RATING,
                lineOutcomes = lineOutcomes
            )
        }

        // Anti-resurrection rule: if the newest event on a stacked notification is FULLTIME
        // and the match is NOT currently tracked, ignore the entire notification so old results
        // never create or flash dead matches in the island pill.
        if (parsedTopDown.first().eventType == MatchEventType.FULLTIME && prevMatch == null) {
            return NotificationParseReport(
                updates = emptyList(),
                ignoreReason = IGNORE_REASON_ALREADY_FINISHED,
                lineOutcomes = lineOutcomes
            )
        }

        // Deduplicate identical lines and return in chronological order (oldest -> newest)
        // so sequential ingestion populates every scorer and ends with the latest score/period.
        val distinctChronological = parsedTopDown
            .asReversed()
            .distinctBy { u ->
                "${u.eventType.name}|${u.eventSide.name}|${u.minute}|${u.addedMinute}|${u.homeScore}-${u.awayScore}|${u.scorerOrDetail}"
            }

        return NotificationParseReport(
            updates = distinctChronological,
            ignoreReason = null,
            lineOutcomes = lineOutcomes
        )
    }

    private fun parseInboxGroupNotification(
        cleanTitle: String,
        bodyCandidates: List<String>,
        lines: List<String>,
        subText: String,
        existingMatches: Collection<LiveMatch>
    ): NotificationParseReport {
        val lineOutcomes = ArrayList<String>(lines.size + 1)
        val validUpdates = ArrayList<ParsedMatchUpdate>()
        var firstIgnoreReason: String? = null
        val seenPairs = HashSet<String>()

        lines.forEachIndexed { idx, line ->
            if (containsBlockedLineupOrPromo(line)) {
                val detailReason = classifyDiscardDetail(line, IGNORE_REASON_PREMATCH_OR_RATING)
                lineOutcomes.add("L${idx + 1} [$detailReason]: $line")
                if (firstIgnoreReason == null) firstIgnoreReason = IGNORE_REASON_PREMATCH_OR_RATING
                return@forEachIndexed
            }
            if (containsEditorialOrArticlePromo(line)) {
                lineOutcomes.add("L${idx + 1} [$IGNORE_REASON_EDITORIAL_HIGHLIGHTS]: $line")
                return@forEachIndexed
            }

            val (parsed, reason) = parseSingleSegmentWithReason(
                header = line,
                body = subText,
                existingMatches = existingMatches
            )
            if (parsed != null) {
                val pairKey = "${TeamAliasRegistry.canonicalMatchSlug(parsed.homeTeam)}__${TeamAliasRegistry.canonicalMatchSlug(parsed.awayTeam)}"
                seenPairs.add(pairKey)
                validUpdates.add(parsed)
                lineOutcomes.add("L${idx + 1} [OK -> ${parsed.eventType.name} ${parsed.homeTeam} ${parsed.homeScore}-${parsed.awayScore} ${parsed.awayTeam}]: $line")
            } else {
                if (firstIgnoreReason == null && reason != null) {
                    firstIgnoreReason = reason
                }
                val detailReason = classifyDiscardDetail(line, reason)
                lineOutcomes.add("L${idx + 1} [$detailReason]: $line")
            }
        }

        // Check title fallback for single-summary header not yet seen
        val firstEventLine = lines.firstOrNull { !containsBlockedLineupOrPromo(it) && !containsEditorialOrArticlePromo(it) }.orEmpty()
        if (cleanTitle.isNotBlank() &&
            !containsBlockedLineupOrPromo(cleanTitle) &&
            !containsEditorialOrArticlePromo(cleanTitle)
        ) {
            val (singleHeader, _) = parseSingleSegmentWithReason(
                header = cleanTitle,
                body = firstEventLine.ifBlank { bodyCandidates.firstOrNull().orEmpty() },
                existingMatches = existingMatches
            )
            if (singleHeader != null) {
                val pairKey = "${TeamAliasRegistry.canonicalMatchSlug(singleHeader.homeTeam)}__${TeamAliasRegistry.canonicalMatchSlug(singleHeader.awayTeam)}"
                if (seenPairs.add(pairKey)) {
                    validUpdates.add(singleHeader)
                }
            }
        }

        if (validUpdates.isNotEmpty()) {
            return NotificationParseReport(
                updates = validUpdates,
                ignoreReason = null,
                lineOutcomes = lineOutcomes
            )
        }
        return NotificationParseReport(
            updates = emptyList(),
            ignoreReason = firstIgnoreReason ?: IGNORE_REASON_PREMATCH_OR_RATING,
            lineOutcomes = lineOutcomes
        )
    }

    /**
     * Extracts (homeTeam, awayTeam) pairs from lineup notifications (single or grouped InboxStyle)
     * so [PendingKickoffScheduler] can arm an automatic 1' kickoff sync via ESPN.
     */
    fun extractLineupMatchesForKickoff(
        title: String,
        bigText: String = "",
        text: String = "",
        textLines: List<String> = emptyList()
    ): List<Pair<String, String>> {
        val cleanTitle = title.trim()
        val effectiveLines: List<String> = when {
            textLines.isNotEmpty() -> textLines.map { it.trim() }.filter { it.isNotBlank() }
            bigText.contains('\n') -> bigText.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            text.contains('\n') -> text.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }

        val pairs = LinkedHashSet<Pair<String, String>>()
        val titleTeams = extractTeamsFromLineupSegment(cleanTitle)

        if (effectiveLines.isNotEmpty()) {
            for (line in effectiveLines) {
                val normalized = NotificationTextExtractor.normalizeForKeywordFilter(line)
                if (!lineupSignalRegex.containsMatchIn(line) && !lineupSignalRegex.containsMatchIn(normalized)) {
                    continue
                }
                if (ratingOrAwardRegex.containsMatchIn(normalized)) continue
                val lineTeams = extractTeamsFromLineupSegment(line) ?: titleTeams
                if (lineTeams != null) {
                    pairs.add(lineTeams)
                }
            }
            return pairs.toList()
        }

        val combined = listOf(cleanTitle, bigText, text).filter { it.isNotBlank() }.joinToString(" ")
        val normalizedAll = NotificationTextExtractor.normalizeForKeywordFilter(combined)
        if ((lineupSignalRegex.containsMatchIn(combined) || lineupSignalRegex.containsMatchIn(normalizedAll)) &&
            !ratingOrAwardRegex.containsMatchIn(normalizedAll) &&
            titleTeams != null
        ) {
            pairs.add(titleTeams)
        }
        return pairs.toList()
    }

    private fun extractTeamsFromLineupSegment(segment: String): Pair<String, String>? {
        if (segment.isBlank()) return null
        val stripped = lineupSuffixStripRegex.replace(segment.trim(), "").trim()
        val ext = extractTeamsAndScore(stripped) ?: return null
        if (looksLikeGenericPhrase(ext.homeTeam, ext.awayTeam)) return null
        return ext.homeTeam to ext.awayTeam
    }

    private fun containsEditorialOrArticlePromo(rawText: String): Boolean {
        if (rawText.isBlank()) return false
        if (editorialPromoRegex.containsMatchIn(rawText)) return true
        val pipeCount = rawText.count { it == '|' }
        return pipeCount >= 2 && !liveEventIndicatorRegex.containsMatchIn(rawText)
    }

    private fun containsBlockedLineupOrPromo(rawText: String): Boolean {
        if (rawText.isBlank()) return false
        val normalized = NotificationTextExtractor.normalizeForKeywordFilter(rawText)
        return preMatchOrLineupRegex.containsMatchIn(rawText) ||
            preMatchOrLineupRegex.containsMatchIn(normalized)
    }

    internal fun classifyDiscardDetail(rawText: String, parserReason: String?): String {
        val lower = NotificationTextExtractor.normalizeForKeywordFilter(rawText)
        return when {
            parserReason == IGNORE_REASON_ALREADY_FINISHED -> "Già terminata"
            containsEditorialOrArticlePromo(rawText) -> IGNORE_REASON_EDITORIAL_HIGHLIGHTS
            Regex("""\b(?:formazion[ei]|sono\s+disponibili|line[\s-]?ups?|starting\s+xi|in\s+panchina|non\s+convocat)\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower) -> "Formazione"
            ratingOrAwardRegex.containsMatchIn(lower) -> "Voto"
            parserReason == IGNORE_REASON_PREMATCH_OR_RATING || containsBlockedLineupOrPromo(rawText) -> "Pre-partita / Formazione / Voto"
            else -> "Formato non riconosciuto"
        }
    }

    fun parseSingleSegment(
        header: String,
        body: String,
        existingMatches: Collection<LiveMatch> = emptyList()
    ): ParsedMatchUpdate? {
        return parseSingleSegmentWithReason(header, body, existingMatches).first
    }

    private fun parseSingleSegmentWithReason(
        header: String,
        body: String,
        existingMatches: Collection<LiveMatch> = emptyList()
    ): Pair<ParsedMatchUpdate?, String?> {
        val h = header.trim()
        val b = body.trim()
        if (h.isBlank() && b.isBlank()) return null to null

        val allText = listOf(h, b).filter { it.isNotBlank() }.joinToString(" • ")
        if (containsBlockedLineupOrPromo(allText)) {
            return null to IGNORE_REASON_PREMATCH_OR_RATING
        }

        var extraction = extractTeamsAndScore(h)
        var scoreSourceFromBody = false
        if (extraction == null && b.isNotBlank()) {
            val chunks = b.split(" • ", "\n")
            for (chunk in chunks) {
                val cand = extractTeamsAndScore(chunk.trim())
                if (cand != null) {
                    extraction = cand
                    break
                }
            }
        }

        if (extraction == null) return null to null

        var homeScore = extraction.homeScore
        var awayScore = extraction.awayScore
        var bracketSide = extraction.bracketSide

        if (homeScore == null || awayScore == null) {
            val bodyScore = extractStandaloneScore(b) ?: extractStandaloneScore(h)
            if (bodyScore != null) {
                homeScore = bodyScore.first
                awayScore = bodyScore.second
                if (bracketSide == EventSide.NEUTRAL) {
                    bracketSide = bodyScore.third
                }
                scoreSourceFromBody = true
            }
        }

        val prevMatch = findMatchingExisting(extraction.homeTeam, extraction.awayTeam, existingMatches)
        val hasExplicitScore = homeScore != null && awayScore != null

        val finalHomeScore = homeScore ?: prevMatch?.homeScore ?: 0
        val finalAwayScore = awayScore ?: prevMatch?.awayScore ?: 0

        val (minute, addedMinute) = extractMinuteAndAdded(allText)
        val lower = allText.lowercase(Locale.ROOT)
        val maskedKnockoutLower = knockoutRoundMaskRegex.replace(lower, " ")
        val maskedKnockoutAll = knockoutRoundMaskRegex.replace(allText, " ")

        val isFullTime = containsAny(
            maskedKnockoutLower,
            "fine partita", "risultato finale", "terminata", "dopo i rigori",
            "d.c.r.", "d.t.s.", "dopo t.s.", "full time", "full-time",
            "final score", "finished", "after penalties"
        ) || Regex("""\bfinale\b""", RegexOption.IGNORE_CASE).containsMatchIn(maskedKnockoutLower) ||
            Regex("""\b(?:FT|AET|DCR|DTS)\b""", RegexOption.IGNORE_CASE).containsMatchIn(maskedKnockoutAll)

        val hasRatingOrAward = ratingOrAwardRegex.containsMatchIn(lower)
        if (hasRatingOrAward) {
            if (!isFullTime || prevMatch == null) {
                return null to IGNORE_REASON_PREMATCH_OR_RATING
            }
            val (compName, compAccent) = extractCompetition(allText)
            val roundStr = extractMatchdayOrRound(allText)
            return ParsedMatchUpdate(
                homeTeam = extraction.homeTeam,
                awayTeam = extraction.awayTeam,
                homeScore = finalHomeScore,
                awayScore = finalAwayScore,
                hasExplicitScore = hasExplicitScore,
                minute = minute,
                addedMinute = 0,
                period = MatchPeriod.FULL_TIME,
                eventType = MatchEventType.FULLTIME,
                eventSide = EventSide.NEUTRAL,
                scorerOrDetail = "Risultato finale",
                competitionName = compName,
                matchdayOrRound = roundStr,
                competitionAccentHex = compAccent,
                rawSummary = allText
            ) to null
        }

        val scoreIncreased = prevMatch != null &&
            (finalHomeScore > prevMatch.homeScore || finalAwayScore > prevMatch.awayScore)
        val scoreDecreased = prevMatch != null &&
            (finalHomeScore < prevMatch.homeScore || finalAwayScore < prevMatch.awayScore)

        val isDisallowKeyword = containsAny(
            lower,
            "gol annullato", "rete annullata", "annullato", "annullata",
            "disallowed", "no goal", "no gol", "overturned", "cancelled"
        )
        val hasGoalKeyword = containsGoalKeyword(lower)
        val isVar = Regex("""\bvar\b""").containsMatchIn(lower)
        val isVarPenalty = containsAny(
            lower,
            "rigore var", "rigore confermato", "rigore dopo var",
            "var penalty", "penalty confirmed", "var: rigore", "var rigore"
        )
        val isVarDisallowed = isDisallowKeyword || (scoreDecreased && !isFullTime)
        val isVarCheck = !isVarPenalty && !isVarDisallowed && (
            containsAny(
                lower,
                "controllo var", "verifica var", "check var", "var check",
                "var in corso", "revisione var", "on-field review", "on field review"
            ) || (isVar && !hasGoalKeyword && !scoreIncreased)
        )

        val isDoubleYellow = containsAny(
            lower,
            "doppio giallo", "secondo giallo", "2° giallo", "second yellow", "two yellow"
        )

        val isRedCard = allText.contains("🟥") || containsAny(
            lower,
            "espulsione", "espulso", "cartellino rosso", "red card", "sent off"
        )

        val isYellowCard = !isDoubleYellow && !isRedCard && (
            allText.contains("🟨") || containsAny(
                lower,
                "ammonizione", "ammonito", "cartellino giallo", "yellow card", "booked"
            )
        )

        val isSubstitution = allText.contains("🔄") || containsAny(
            lower,
            "sostituzione", "sostituito", "entra in campo", "esce dal campo",
            "cambio", "substitution", "substituted", "subbed", "entra ", "esce ", "sub:"
        )

        val isPenalties = containsAny(
            lower,
            "calci di rigore", "ai rigori", "penalty shootout", "penalties"
        ) || Regex("""\b(?:RIG|PEN)\b""").containsMatchIn(allText) ||
            (Regex("""\brigori\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower) && !hasGoalKeyword && !isFullTime)

        val isPenaltyAwarded = !isVarPenalty && !isPenalties && !hasGoalKeyword && !scoreIncreased && !isFullTime && (
            containsAny(lower, "calcio di rigore", "rigore assegnato", "rigore per", "penalty awarded") ||
                Regex("""\b(?:penalty!?|rigore!?)\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower)
        )

        val isHalfTime = containsAny(
            lower,
            "fine 1° tempo", "fine 1 tempo", "fine primo tempo", "intervallo", "half-time", "half time"
        ) || Regex("""\bHT\b""").containsMatchIn(allText)

        val isSecondHalf = containsAny(
            lower,
            "inizio 2° tempo", "inizio 2 tempo", "inizio secondo tempo", "2° tempo", "secondo tempo",
            "second half", "2nd half"
        )

        val isExtraTime = containsAny(
            lower,
            "tempi supplementari", "supplementari", "extra time"
        ) || Regex("""\b(?:ET|SUP)\b""").containsMatchIn(allText)

        val isKickoff = containsAny(
            lower,
            "calcio d'inizio", "calcio d’inizio", "calcio d inizio",
            "inizio partita", "partita iniziata", "kick-off", "kick off", "match started"
        )

        val hasStarPlayerMarker = allText.contains("★") || allText.contains("⭐")
        if (prevMatch == null && hasStarPlayerMarker && !hasGoalKeyword && !isFullTime && !isRedCard && !isDoubleYellow) {
            return null to IGNORE_REASON_PREMATCH_OR_RATING
        }

        val eventType = when {
            isVarPenalty -> MatchEventType.VAR_PENALTY
            isVarDisallowed -> MatchEventType.VAR_DISALLOWED
            isVarCheck -> MatchEventType.VAR_CHECK
            scoreIncreased && hasGoalKeyword -> MatchEventType.GOAL
            isPenaltyAwarded -> MatchEventType.PENALTY_AWARDED
            isDoubleYellow -> MatchEventType.DOUBLE_YELLOW
            isRedCard -> MatchEventType.RED_CARD
            isYellowCard && !hasGoalKeyword -> MatchEventType.YELLOW_CARD
            isSubstitution && !hasGoalKeyword -> MatchEventType.SUBSTITUTION
            isFullTime -> MatchEventType.FULLTIME
            scoreIncreased -> MatchEventType.GOAL
            hasGoalKeyword || (bracketSide != EventSide.NEUTRAL && !isHalfTime && !isPenalties) -> MatchEventType.GOAL
            isPenalties -> MatchEventType.PENALTIES
            isHalfTime -> MatchEventType.HALFTIME
            isSecondHalf -> MatchEventType.SECOND_HALF
            isExtraTime -> MatchEventType.EXTRA_TIME
            isKickoff || (prevMatch == null && minute == 1 && !isYellowCard && !isSubstitution) -> MatchEventType.KICKOFF
            else -> MatchEventType.SCORE_UPDATE
        }

        if (prevMatch == null && eventType == MatchEventType.SCORE_UPDATE && !hasExplicitScore && minute == null) {
            return null to IGNORE_REASON_PREMATCH_OR_RATING
        }

        val autoSecondHalfFromHt = prevMatch?.period == MatchPeriod.HALF_TIME &&
            minute == null &&
            !isHalfTime &&
            !isFullTime &&
            !isPenalties &&
            (eventType == MatchEventType.GOAL ||
                eventType == MatchEventType.SCORE_UPDATE ||
                eventType == MatchEventType.RED_CARD ||
                eventType == MatchEventType.DOUBLE_YELLOW)

        val resolvedPeriod = when {
            eventType == MatchEventType.FULLTIME || isFullTime -> MatchPeriod.FULL_TIME
            eventType == MatchEventType.PENALTIES || isPenalties -> MatchPeriod.PENALTIES
            eventType == MatchEventType.HALFTIME || isHalfTime -> MatchPeriod.HALF_TIME
            eventType == MatchEventType.SECOND_HALF || isSecondHalf -> MatchPeriod.SECOND_HALF
            autoSecondHalfFromHt -> MatchPeriod.SECOND_HALF
            isExtraTime || (minute != null && (minute > 100 || (minute > 90 && prevMatch?.period == MatchPeriod.EXTRA_TIME)) && addedMinute == 0) -> MatchPeriod.EXTRA_TIME
            eventType == MatchEventType.KICKOFF -> MatchPeriod.FIRST_HALF
            minute != null && minute >= 46 && addedMinute == 0 -> {
                if (prevMatch?.period == MatchPeriod.EXTRA_TIME || minute > 100) {
                    MatchPeriod.EXTRA_TIME
                } else {
                    MatchPeriod.SECOND_HALF
                }
            }
            minute != null && minute in 1..45 -> {
                if (prevMatch?.period == MatchPeriod.SECOND_HALF && minute >= 45) {
                    prevMatch.period
                } else {
                    MatchPeriod.FIRST_HALF
                }
            }
            else -> prevMatch?.period ?: MatchPeriod.FIRST_HALF
        }

        val resolvedMinute = when {
            minute != null -> minute
            autoSecondHalfFromHt -> 46
            else -> null
        }

        val eventSide = inferEventSide(
            homeTeam = extraction.homeTeam,
            awayTeam = extraction.awayTeam,
            homeScore = finalHomeScore,
            awayScore = finalAwayScore,
            prevMatch = prevMatch,
            bracketSide = bracketSide,
            eventType = eventType,
            bodyText = b,
            allText = allText
        )

        val detailSourceBody = extraction.trailingDetail.ifBlank { b }
        val detail = extractScorerOrDetail(
            eventType = eventType,
            eventSide = eventSide,
            homeTeam = extraction.homeTeam,
            awayTeam = extraction.awayTeam,
            body = detailSourceBody,
            header = h,
            scoreFromBody = scoreSourceFromBody
        )

        val (compName, compAccent) = extractCompetition(allText)
        val roundStr = extractMatchdayOrRound(allText)

        return ParsedMatchUpdate(
            homeTeam = extraction.homeTeam,
            awayTeam = extraction.awayTeam,
            homeScore = finalHomeScore,
            awayScore = finalAwayScore,
            hasExplicitScore = hasExplicitScore,
            minute = resolvedMinute,
            addedMinute = addedMinute,
            period = resolvedPeriod,
            eventType = eventType,
            eventSide = eventSide,
            scorerOrDetail = detail,
            competitionName = compName,
            matchdayOrRound = roundStr,
            competitionAccentHex = compAccent,
            rawSummary = allText
        ) to null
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

    private fun extractTeamsAndScore(segment: String): TeamScoreExtraction? {
        if (segment.isBlank()) return null

        var cleaned = segment.trim()
        repeat(3) {
            cleaned = leadingTagRegex.replace(cleaned, "").trim()
        }

        // Formato A: riga unica squadre + evento/minuto/Gol! + [1] - 2 + dettaglio
        // Esempi: "Torino - Lazio ⚽ Gol! [1] - 2", "Guidonia - Campobasso ⚽ 75' Gol! [3] - 0 Marcatore", "Frosinone - Parma 3 - 0 Frosinone, Bobc..."
        val mA = formatASingleLineRegex.matchEntire(cleaned)
        if (mA != null) {
            val rawHomeA = mA.groupValues[1].trim()
            val rawAwayA = mA.groupValues[2].trim()
            val looksLikeFormatBWithTrailingScore = rawHomeA.matches(Regex(""".*\s\[?\d{1,2}\]?$""")) &&
                rawAwayA.matches(Regex("""^\[?\d{1,2}\]?\s+.*"""))
            if (!looksLikeFormatBWithTrailingScore) {
                val hRaw = cleanTeamName(rawHomeA)
                val aRaw = cleanTeamName(rawAwayA)
                val s1 = mA.groupValues[5].toIntOrNull()
                val s2 = mA.groupValues[8].toIntOrNull()
                val trailing = mA.groupValues[10].trim()
                if (hRaw.length >= 2 && aRaw.length >= 2 && s1 != null && s2 != null &&
                    s1 <= 25 && s2 <= 25 && !looksLikeGenericPhrase(hRaw, aRaw)
                ) {
                    val leftBracket = mA.groupValues[4] == "[" && mA.groupValues[6] == "]"
                    val rightBracket = mA.groupValues[7] == "[" && mA.groupValues[9] == "]"
                    val bSide = when {
                        leftBracket && !rightBracket -> EventSide.HOME
                        rightBracket && !leftBracket -> EventSide.AWAY
                        else -> EventSide.NEUTRAL
                    }
                    return TeamScoreExtraction(
                        homeTeam = hRaw,
                        awayTeam = aRaw,
                        homeScore = s1,
                        awayScore = s2,
                        bracketSide = bSide,
                        trailingDetail = trailing
                    )
                }
            }
        }

        val strippedForMatch = stripTrailingAnnotations(cleaned)

        // Formato B: punteggio nel mezzo ("Roma [2] - 1 Milan", "Inter 2 - [1] Milan")
        val m1 = scoreBetweenTeamsRegex.matchEntire(strippedForMatch)
        if (m1 != null) {
            val hRaw = cleanTeamName(m1.groupValues[1])
            val s1Raw = m1.groupValues[2]
            val s2Raw = m1.groupValues[3]
            val aRaw = cleanTeamName(m1.groupValues[4])
            val s1 = s1Raw.trim('[', ']').toIntOrNull()
            val s2 = s2Raw.trim('[', ']').toIntOrNull()
            if (hRaw.length >= 2 && aRaw.length >= 2 && s1 != null && s2 != null && s1 <= 25 && s2 <= 25) {
                val bSide = when {
                    s1Raw.startsWith("[") -> EventSide.HOME
                    s2Raw.startsWith("[") -> EventSide.AWAY
                    else -> EventSide.NEUTRAL
                }
                return TeamScoreExtraction(hRaw, aRaw, s1, s2, bSide)
            }
        }

        // Formato C: titolo squadre separate ("Torino - Lazio" + body separato)
        val m2 = teamsSeparatedRegex.matchEntire(strippedForMatch)
        if (m2 != null) {
            val hRaw = cleanTeamName(m2.groupValues[1])
            val aRaw = cleanTeamName(m2.groupValues[2])
            val s1Raw = m2.groupValues[3]
            val s2Raw = m2.groupValues[4]
            val s1 = s1Raw.trim('[', ']').toIntOrNull()
            val s2 = s2Raw.trim('[', ']').toIntOrNull()
            val validScore = s1 != null && s2 != null && s1 <= 25 && s2 <= 25
            if (hRaw.length >= 2 && aRaw.length >= 2 && !looksLikeGenericPhrase(hRaw, aRaw)) {
                val bSide = when {
                    s1Raw.startsWith("[") -> EventSide.HOME
                    s2Raw.startsWith("[") -> EventSide.AWAY
                    else -> EventSide.NEUTRAL
                }
                return TeamScoreExtraction(
                    homeTeam = hRaw,
                    awayTeam = aRaw,
                    homeScore = if (validScore) s1 else null,
                    awayScore = if (validScore) s2 else null,
                    bracketSide = bSide
                )
            }
        }

        return null
    }

    private fun stripTrailingAnnotations(text: String): String {
        var result = text.trim()
        val sepIdx = listOf(" • ", " | ", ", ").mapNotNull { sep ->
            result.indexOf(sep).takeIf { it > 3 }
        }.minOrNull()
        if (sepIdx != null) {
            result = result.substring(0, sepIdx).trim()
        }
        result = result.replace(
            Regex("""\s*\((?:\d{1,3}(?:\+\d{1,2})?['’′]?|HT|FT|RIG|PEN|LIVE|VAR|ET|SUP)\)\s*$""", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        result = result.replace(
            Regex("""\s+\d{1,3}(?:\+\d{1,2})?['’′]\s*$"""),
            ""
        ).trim()
        result = result.replace(
            Regex("""\s+(?:HT|FT|RIG|PEN|LIVE)\s*$"""),
            ""
        ).trim()
        return result
    }

    private fun cleanTeamName(raw: String): String {
        var t = raw.trim()
        repeat(2) {
            t = leadingTagRegex.replace(t, "").trim()
        }
        t = t.replace(Regex("""\s*\((?:\d{1,3}(?:\+\d{1,2})?['’′]?|HT|FT|RIG|PEN|LIVE)\)\s*$""", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("""\s+\d{1,3}(?:\+\d{1,2})?['’′].*$"""), "")
        t = t.replace(closedBracketAnnotationRegex, "")
        t = t.replace(unclosedTrailingBracketRegex, "")
        t = t.replace("★", "").replace("⭐", "")
        t = t.trim(':', '-', '–', '—', '•', ',', '.', '!', '(', ')', '[', ']')
        return t.trim()
    }

    private fun looksLikeGenericPhrase(home: String, away: String): Boolean {
        val hLower = home.lowercase(Locale.ROOT)
        val aLower = away.lowercase(Locale.ROOT)
        val stopWords = setOf(
            "diretta", "flashscore", "livesport", "risultato", "calcio", "partita",
            "gol annullato", "cartellino rosso", "espulsione", "fine partita"
        )
        return hLower in stopWords || aLower in stopWords
    }

    private fun extractStandaloneScore(text: String): Triple<Int, Int, EventSide>? {
        if (text.isBlank()) return null
        for (match in standaloneScoreRegex.findAll(text)) {
            val start = match.range.first
            val prefix = text.substring(0, start)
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

    private fun extractMinuteAndAdded(text: String): Pair<Int?, Int> {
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

    private fun containsGoalKeyword(lower: String): Boolean {
        if (lower.contains("⚽") || lower.contains("autogol") || lower.contains("own goal")) return true
        if (Regex("""\b(?:gol|goal|rete)\b""", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
            return !containsAny(lower, "gol annullato", "rete annullata", "no goal", "no gol", "disallowed")
        }
        return false
    }

    private fun containsAny(lower: String, vararg terms: String): Boolean {
        return terms.any { lower.contains(it) }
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

    private fun inferEventSide(
        homeTeam: String,
        awayTeam: String,
        homeScore: Int,
        awayScore: Int,
        prevMatch: LiveMatch?,
        bracketSide: EventSide,
        eventType: MatchEventType,
        bodyText: String,
        allText: String
    ): EventSide {
        if (prevMatch != null) {
            if (homeScore > prevMatch.homeScore && awayScore == prevMatch.awayScore) return EventSide.HOME
            if (awayScore > prevMatch.awayScore && homeScore == prevMatch.homeScore) return EventSide.AWAY
            if (homeScore < prevMatch.homeScore && awayScore == prevMatch.awayScore) return EventSide.HOME
            if (awayScore < prevMatch.awayScore && homeScore == prevMatch.homeScore) return EventSide.AWAY
        }
        if (bracketSide != EventSide.NEUTRAL) return bracketSide

        val homeTokens = teamSearchTokens(homeTeam)
        val awayTokens = teamSearchTokens(awayTeam)
        val bodyLower = bodyText.lowercase(Locale.ROOT)

        val homeInBody = homeTokens.any { token -> Regex("""\b${Regex.escape(token)}\b""").containsMatchIn(bodyLower) }
        val awayInBody = awayTokens.any { token -> Regex("""\b${Regex.escape(token)}\b""").containsMatchIn(bodyLower) }
        if (homeInBody && !awayInBody) return EventSide.HOME
        if (awayInBody && !homeInBody) return EventSide.AWAY

        val allLower = allText.lowercase(Locale.ROOT)
        val tagPatternHome = homeTokens.any { token ->
            Regex("""(?:gol!?|goal!?|espulsione|red card|ammonizione|yellow card|sostituzione|cambio)\s+(?:\w+\s+)?${Regex.escape(token)}\b""").containsMatchIn(allLower)
        }
        val tagPatternAway = awayTokens.any { token ->
            Regex("""(?:gol!?|goal!?|espulsione|red card|ammonizione|yellow card|sostituzione|cambio)\s+(?:\w+\s+)?${Regex.escape(token)}\b""").containsMatchIn(allLower)
        }
        if (tagPatternHome && !tagPatternAway) return EventSide.HOME
        if (tagPatternAway && !tagPatternHome) return EventSide.AWAY

        if (prevMatch == null && eventType == MatchEventType.GOAL) {
            if (homeScore > 0 && awayScore == 0) return EventSide.HOME
            if (awayScore > 0 && homeScore == 0) return EventSide.AWAY
        }

        return EventSide.NEUTRAL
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

    private fun extractScorerOrDetail(
        eventType: MatchEventType,
        eventSide: EventSide,
        homeTeam: String,
        awayTeam: String,
        body: String,
        header: String,
        scoreFromBody: Boolean
    ): String {
        val candidateSource = body.ifBlank {
            if (scoreFromBody) "" else header
        }
        var cleaned = candidateSource

        if (cleaned.isNotBlank()) {
            cleaned = cleaned.replace(homeTeam, "", ignoreCase = true)
            cleaned = cleaned.replace(awayTeam, "", ignoreCase = true)
            cleaned = cleaned.replace(standaloneScoreRegex, "")
            cleaned = cleaned.replace(closedBracketAnnotationRegex, "")
            cleaned = cleaned.replace(unclosedTrailingBracketRegex, "")
            cleaned = cleaned.replace(addedMinuteRegex, "")
            cleaned = cleaned.replace(regularMinuteRegex, "")
            cleaned = cleaned.replace(ratingOrAwardRegex, "")
            cleaned = cleaned.replace(Regex("""[⚽🟥🟨🔄❌▶️⏸️🏁⏱️🎯★⭐]"""), "")
            cleaned = cleaned.replace(
                Regex(
                    """\b(?:gol!?|goal!?|rete!?|espulsion[ei]|espuls[oa]|cartellino\s+rosso|red\s+card|sent\s+off|ammonizion[ei]|ammonit[oa]|cartellino\s+giallo|yellow\s+card|booked|doppio\s+giallo|second\s+yellow|sostituzione|sostituito|entra\s+in\s+campo|esce\s+dal\s+campo|cambio|substitution|substituted|subbed|gol\s+annullato|annullato|disallowed|no\s+goal|var|calcio\s+d['’]?inizio|kick[\s-]?off|fine\s+1°?\s*tempo|intervallo|half[\s-]?time|inizio\s+2°?\s*tempo|second\s+half|fine\s+partita|risultato\s+finale|finale|finished|d\.c\.r\.|d\.t\.s\.|dopo\s+t\.s\.|dopo\s+i\s+rigori|after\s+penalties|full[\s-]?time|tempi\s+supplementari|extra\s+time|calci\s+di\s+rigore|penalties|live)\b""",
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

        val hasPenaltyTag = Regex("""\((?:rig\.?|pen\.?)\)|\brigore\b|\bpenalty\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(candidateSource)
        val hasOwnGoalTag = Regex("""\b(?:autogol|own\s+goal|aut\.?)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(candidateSource)

        val sideTeam = when (eventSide) {
            EventSide.HOME -> homeTeam
            EventSide.AWAY -> awayTeam
            EventSide.NEUTRAL -> ""
        }

        val looksLikeCardOrFoul = Regex(
            """\b(?:ammonit[oa]|ammonizione|giallo|yellow|fallo|foul|espuls[oa]|espulsione|rosso|red\s+card|booked|sostituz\w*|cambio|substitution)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(candidateSource)

        return when (eventType) {
            MatchEventType.GOAL -> {
                val validScorer = !looksLikeCardOrFoul && cleaned.length >= 2
                val base = if (validScorer) cleaned else if (sideTeam.isNotBlank()) "Gol $sideTeam" else "Gol!"
                val suffix = when {
                    hasOwnGoalTag && !base.contains("autogol", true) && !base.contains("own", true) -> " (Aut.)"
                    hasPenaltyTag && !base.contains("rig", true) && !base.contains("pen", true) -> " (Rig.)"
                    else -> ""
                }
                (base + suffix).trim()
            }
            MatchEventType.VAR_CHECK -> {
                if (sideTeam.isNotBlank()) "Controllo VAR $sideTeam" else "Controllo VAR"
            }
            MatchEventType.VAR_DISALLOWED -> {
                if (cleaned.length >= 2) "Gol annullato VAR ($cleaned)" else "Gol annullato (VAR)"
            }
            MatchEventType.PENALTY_AWARDED -> {
                if (sideTeam.isNotBlank()) "Calcio di rigore $sideTeam" else "Calcio di rigore"
            }
            MatchEventType.VAR_PENALTY -> {
                if (sideTeam.isNotBlank()) "Rigore VAR $sideTeam" else "Rigore confermato (VAR)"
            }
            MatchEventType.YELLOW_CARD -> {
                if (cleaned.length >= 2) cleaned else if (sideTeam.isNotBlank()) "Cartellino giallo ($sideTeam)" else "Cartellino giallo"
            }
            MatchEventType.DOUBLE_YELLOW -> {
                if (cleaned.length >= 2) cleaned else if (sideTeam.isNotBlank()) "Doppio giallo ($sideTeam)" else "Doppio giallo"
            }
            MatchEventType.RED_CARD -> {
                if (cleaned.length >= 2) cleaned else if (sideTeam.isNotBlank()) "Cartellino rosso ($sideTeam)" else "Cartellino rosso"
            }
            MatchEventType.SUBSTITUTION -> {
                if (cleaned.length >= 2) "Cambio: $cleaned" else if (sideTeam.isNotBlank()) "Sostituzione $sideTeam" else "Sostituzione"
            }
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
}
