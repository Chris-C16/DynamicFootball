package com.livematch.island.engine

import android.app.Notification
import android.service.notification.StatusBarNotification
import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.model.EventSide
import java.util.Locale

data class ParsedTitleTeams(
    val homeTeam: String,
    val awayTeam: String,
    val homeScore: Int?,
    val awayScore: Int?,
    val bracketSide: EventSide,
    val trailingDetail: String = ""
)

data class RawMatchPacket(
    val title: String,
    val lines: List<String>,
    val subText: String = "",
    val parsedTitleTeams: ParsedTitleTeams? = null,
    val isGroupedPacket: Boolean = false
)

/**
 * Stage 1 of the 3-stage Diretta parsing pipeline.
 * Pure, side-effect-free splitter converting a notification (either grouped multi-match or single
 * stacked match) into independent [RawMatchPacket] units.
 */
object NotificationSplitter {

    private val leadingTagRegex = Regex(
        """^(?:⚽|🟥|🟨|🔄|❌|▶️|⏸️|🏁|⏱️|🎯|★|⭐|\s)*(?:gol!?|goal!?|rete!?|live|var|ft|ht|rig|pen|espulsione|cartellino\s+rosso|red\s+card|ammonizione|cartellino\s+giallo|yellow\s+card|doppio\s+giallo|second\s+yellow|sostituzione|cambio|substitution|calcio\s+d['’]?inizio|kick[\s-]?off|intervallo|fine\s+partita|risultato\s+finale|finale|full[\s-]?time|half[\s-]?time|inizio\s+2°?\s*tempo|second\s+half)\b\s*[:\-–—!]?\s*""",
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
    private val lineupSuffixStripRegex = Regex(
        """\s*(?:[★⭐].*|(?:le\s+)?formazion[ei]\b.*|starting\s+xi\b.*|line[\s-]?ups?\b.*|sono\s+disponibili\b.*|in\s+panchina\b.*|non\s+convocat[oi]\b.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val closedBracketAnnotationRegex = Regex("""\[[^\]]*]""")
    private val unclosedTrailingBracketRegex = Regex("""\[[^\]]*$""")

    private val genericStopWords = setOf(
        "diretta", "flashscore", "livesport", "risultato", "calcio", "partita",
        "gol annullato", "cartellino rosso", "espulsione", "fine partita"
    )

    fun fromStatusBarNotification(
        sbn: StatusBarNotification,
        ownPackageName: String,
        sourcePackageFilter: String
    ): List<RawMatchPacket> {
        val notif = sbn.notification ?: return emptyList()
        val pkg = sbn.packageName.orEmpty()
        val extracted = NotificationTextExtractor.extractFromNotification(notif)
        if (NotificationTextExtractor.shouldIgnoreNotification(
                notificationFlags = notif.flags,
                packageName = pkg,
                ownPackageName = ownPackageName,
                hasTextLines = extracted.textLines.isNotEmpty()
            )
        ) {
            return emptyList()
        }
        if (!SourceAppMatcher.isSupportedSourcePackage(pkg, sourcePackageFilter)) {
            return emptyList()
        }
        val isGroupSummary = (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        return split(extracted, isGroupSummary = isGroupSummary)
    }

    fun split(
        extracted: ExtractedNotificationText,
        isGroupSummary: Boolean = false
    ): List<RawMatchPacket> {
        return split(
            title = extracted.title,
            bigText = extracted.bigText,
            text = extracted.text,
            subText = extracted.subText,
            textLines = extracted.textLines,
            isGroupSummary = isGroupSummary
        )
    }

    fun split(
        title: String,
        bigText: String = "",
        text: String = "",
        subText: String = "",
        textLines: List<String> = emptyList(),
        isGroupSummary: Boolean = false
    ): List<RawMatchPacket> {
        val cleanTitle = title.trim()
        val rawBodyLines: List<String> = when {
            textLines.isNotEmpty() -> textLines.flatMap { it.split('\n') }.map { it.trim() }.filter { it.isNotBlank() }
            bigText.contains('\n') -> bigText.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            text.contains('\n') -> text.split('\n').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }

        val titleTeams = parseTitleTeamsAndScore(cleanTitle)

        if (rawBodyLines.isNotEmpty()) {
            val isMultiMatchGroup = shouldTreatAsGroupedMultiMatch(
                titleTeams = titleTeams,
                lines = rawBodyLines,
                isGroupSummary = isGroupSummary
            )
            if (isMultiMatchGroup) {
                val packets = ArrayList<RawMatchPacket>(rawBodyLines.size + 1)
                val seenPairKeys = HashSet<String>()
                for (line in rawBodyLines) {
                    val lineTeams = parseLineTeamsAndScore(line)
                    lineTeams?.let {
                        seenPairKeys.add("${TeamAliasRegistry.canonicalMatchSlug(it.homeTeam)}__${TeamAliasRegistry.canonicalMatchSlug(it.awayTeam)}")
                    }
                    packets.add(
                        RawMatchPacket(
                            title = line,
                            lines = listOf(line),
                            subText = subText,
                            parsedTitleTeams = lineTeams,
                            isGroupedPacket = true
                        )
                    )
                }
                // Preserve standalone title match if it wasn't just a summary header and wasn't duplicated in lines
                if (titleTeams != null) {
                    val titleKey = "${TeamAliasRegistry.canonicalMatchSlug(titleTeams.homeTeam)}__${TeamAliasRegistry.canonicalMatchSlug(titleTeams.awayTeam)}"
                    if (seenPairKeys.add(titleKey)) {
                        val firstLineForTitle = rawBodyLines.firstOrNull().orEmpty()
                        packets.add(
                            RawMatchPacket(
                                title = cleanTitle,
                                lines = if (firstLineForTitle.isNotBlank() && parseLineTeamsAndScore(firstLineForTitle) == null) {
                                    listOf(firstLineForTitle)
                                } else {
                                    emptyList()
                                },
                                subText = subText,
                                parsedTitleTeams = titleTeams,
                                isGroupedPacket = true
                            )
                        )
                    }
                }
                return packets
            }

            // Case B: Single-match stacked notification (newest line on top, lineup at bottom)
            return listOf(
                RawMatchPacket(
                    title = cleanTitle,
                    lines = rawBodyLines,
                    subText = subText,
                    parsedTitleTeams = titleTeams,
                    isGroupedPacket = false
                )
            )
        }

        // Single-line / non-newline notification
        val singleBodyCandidates = listOf(bigText, text)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        // If title has teams, keep single packet with clean lines
        if (titleTeams != null) {
            return listOf(
                RawMatchPacket(
                    title = cleanTitle,
                    lines = singleBodyCandidates,
                    subText = subText,
                    parsedTitleTeams = titleTeams,
                    isGroupedPacket = false
                )
            )
        }

        // Otherwise check if body itself starts with "TeamA - TeamB ..." (e.g. title="Diretta", text="Torino - Lazio ⚽ Gol! [1] - 2")
        val bodyTeams = singleBodyCandidates.firstNotNullOfOrNull { parseLineTeamsAndScore(it) }
        if (bodyTeams != null) {
            val primaryBody = singleBodyCandidates.first()
            return listOf(
                RawMatchPacket(
                    title = primaryBody,
                    lines = singleBodyCandidates,
                    subText = subText,
                    parsedTitleTeams = bodyTeams,
                    isGroupedPacket = false
                )
            )
        }

        if (cleanTitle.isBlank() && singleBodyCandidates.isEmpty()) return emptyList()

        return listOf(
            RawMatchPacket(
                title = cleanTitle,
                lines = singleBodyCandidates,
                subText = subText,
                parsedTitleTeams = null,
                isGroupedPacket = false
            )
        )
    }

    private fun shouldTreatAsGroupedMultiMatch(
        titleTeams: ParsedTitleTeams?,
        lines: List<String>,
        isGroupSummary: Boolean
    ): Boolean {
        if (titleTeams == null) return true
        val titleHomeSlug = TeamAliasRegistry.canonicalMatchSlug(titleTeams.homeTeam)
        val titleAwaySlug = TeamAliasRegistry.canonicalMatchSlug(titleTeams.awayTeam)
        var distinctMatchCount = 0
        for (line in lines) {
            if (isEditorialOrHighlightsLine(line)) continue
            val cand = parseLineTeamsAndScore(line) ?: continue
            val cHome = TeamAliasRegistry.canonicalMatchSlug(cand.homeTeam)
            val cAway = TeamAliasRegistry.canonicalMatchSlug(cand.awayTeam)
            if (cHome != titleHomeSlug || cAway != titleAwaySlug) {
                return true
            }
            distinctMatchCount++
        }
        return isGroupSummary && distinctMatchCount > 1
    }

    private fun isEditorialOrHighlightsLine(line: String): Boolean {
        if (Regex("""\b(?:highlights?|pagelle|tabellino|cronaca\s+live|dove\s+vedere|video\s+gol|intervista|conferenza)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(line)
        ) {
            return true
        }
        return line.count { it == '|' } >= 2
    }

    internal fun parseLineTeamsAndScore(rawLine: String): ParsedTitleTeams? {
        val strippedLineup = lineupSuffixStripRegex.replace(rawLine.trim(), "").trim()
        return parseTitleTeamsAndScore(strippedLineup) ?: parseTitleTeamsAndScore(rawLine)
    }

    internal fun parseTitleTeamsAndScore(segment: String): ParsedTitleTeams? {
        if (segment.isBlank()) return null

        var cleaned = segment.trim()
        repeat(3) {
            cleaned = leadingTagRegex.replace(cleaned, "").trim()
        }

        // Format A: "Torino - Lazio ⚽ Gol! [1] - 2", "Guidonia - Campobasso 3 - 0", "Frosinone - Parma 3 - 0 Frosinone, Bobc..."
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
                    return ParsedTitleTeams(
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

        // Format B: score in middle ("Roma [2] - 1 Milan")
        val m1 = scoreBetweenTeamsRegex.matchEntire(strippedForMatch)
        if (m1 != null) {
            val hRaw = cleanTeamName(m1.groupValues[1])
            val s1Raw = m1.groupValues[2]
            val s2Raw = m1.groupValues[3]
            val aRaw = cleanTeamName(m1.groupValues[4])
            val s1 = s1Raw.trim('[', ']').toIntOrNull()
            val s2 = s2Raw.trim('[', ']').toIntOrNull()
            if (hRaw.length >= 2 && aRaw.length >= 2 && s1 != null && s2 != null && s1 <= 25 && s2 <= 25 &&
                !looksLikeGenericPhrase(hRaw, aRaw)
            ) {
                val bSide = when {
                    s1Raw.startsWith("[") -> EventSide.HOME
                    s2Raw.startsWith("[") -> EventSide.AWAY
                    else -> EventSide.NEUTRAL
                }
                return ParsedTitleTeams(hRaw, aRaw, s1, s2, bSide)
            }
        }

        // Format C: separated teams ("Guidonia - Campobasso", "Inter - Milan (HT)")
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
                return ParsedTitleTeams(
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

    internal fun stripTrailingAnnotations(text: String): String {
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
        result = result.replace(Regex("""\s+\d{1,3}(?:\+\d{1,2})?['’′]\s*$"""), "").trim()
        result = result.replace(Regex("""\s+(?:HT|FT|RIG|PEN|LIVE)\s*$"""), "").trim()
        return result
    }

    internal fun cleanTeamName(raw: String): String {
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

    internal fun looksLikeGenericPhrase(home: String, away: String): Boolean {
        val hLower = home.lowercase(Locale.ROOT)
        val aLower = away.lowercase(Locale.ROOT)
        return hLower in genericStopWords || aLower in genericStopWords
    }
}
