package com.livematch.island.engine

import com.livematch.island.model.EventSide
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Deduplicates and merges match timeline events across Diretta stacked pushes and ESPN polling.
 * Uses normalized surname comparison (stripping accents, punctuation, and 1-letter initials),
 * removes card prefix clutter ("Ammonito", "Espulso", "Yellow card"), and guarantees "Panchina"
 * fallback for nameless cards.
 */
object EventMerger {

    const val DEFAULT_MAX_EVENTS = 25

    private val stripCardPrefixRegex = Regex(
        """^(?:ammonizion[ei]|ammonit[oa]|yellow\s+card|booked|cartellino\s+giallo|giallo|espulsion[ei]|espuls[oa]|red\s+card|sent\s+off|cartellino\s+rosso|rosso|doppio\s+giallo|secondo\s+giallo|2°?\s+giallo|second\s+yellow)\s*[:\-–]?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val trailingParensRegex = Regex("""\s*\([^)]*\)\s*$""")
    private val minuteRegex = Regex("""(\d{1,3})(?:\+(\d{1,2}))?""")

    private val cardNoiseTokens = setOf(
        "ammonito", "ammonita", "ammonizione", "espulso", "espulsa", "espulsione",
        "yellow", "red", "card", "booked", "sent", "off", "cartellino", "giallo", "rosso",
        "gol", "goal", "rig", "pen", "aut", "var", "non", "dal", "campo"
    )

    data class NameSignature(
        val surnameKey: String,
        val initial: Char?,
        val fullNameTokens: List<String>,
        val isGeneric: Boolean
    )

    /**
     * Normalizes player names to a lowercase surname key:
     * `"Perez A."` -> `"perez"`, `"A. Perez"` -> `"perez"`, `"L. Martínez"` -> `"martinez"`.
     */
    fun normalizeSurnameKey(rawName: String): String {
        return parseNameSignature(rawName).surnameKey
    }

    internal fun parseNameSignature(rawName: String): NameSignature {
        var cleaned = rawName.trim()
        repeat(3) {
            cleaned = stripCardPrefixRegex.replace(cleaned, "").trim()
            cleaned = trailingParensRegex.replace(cleaned, "").trim()
        }
        val ascii = Normalizer.normalize(cleaned.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (ascii.isBlank()) {
            return NameSignature("", null, emptyList(), isGeneric = true)
        }

        val isExplicitGenericGoal = ascii == "gol" ||
            ascii == "goal" ||
            ascii == "rete" ||
            ascii.startsWith("gol ") ||
            ascii.startsWith("goal ") ||
            ascii.startsWith("rete ")
        val isGenericDescriptor = isExplicitGenericGoal ||
            ascii == "panchina" ||
            ascii == "aggiornamento live" ||
            ascii == "rigore" ||
            ascii == "tempo di recupero" ||
            ascii == "risultato finale" ||
            ascii.startsWith("calcio ") ||
            ascii.startsWith("controllo ")

        if (isGenericDescriptor) {
            return NameSignature("", null, emptyList(), isGeneric = true)
        }

        val rawTokens = ascii.split(' ').filter { it.isNotBlank() && it !in cardNoiseTokens }
        if (rawTokens.isEmpty()) {
            return NameSignature("", null, emptyList(), isGeneric = true)
        }

        val initialToken = rawTokens.firstOrNull { it.length == 1 }?.firstOrNull()
        val multiCharTokens = rawTokens.filter { it.length >= 2 }

        if (multiCharTokens.isEmpty()) {
            return NameSignature("", initialToken, emptyList(), isGeneric = true)
        }

        // Convention supports both "Perez A." (surname first when single initial at end)
        // and "A. Perez" / "Lautaro Martinez" (surname last)
        val surname = if (rawTokens.last().length == 1 && multiCharTokens.size == 1) {
            multiCharTokens.first()
        } else {
            multiCharTokens.last()
        }
        val inferredInitial = initialToken ?: multiCharTokens.dropLast(1).firstOrNull()?.firstOrNull()
        return NameSignature(
            surnameKey = surname,
            initial = inferredInitial,
            fullNameTokens = multiCharTokens,
            isGeneric = false
        )
    }

    fun sanitizeDescription(type: MatchEventType, rawDescription: String): String {
        var s = rawDescription.trim()
        if (type == MatchEventType.YELLOW_CARD ||
            type == MatchEventType.RED_CARD ||
            type == MatchEventType.DOUBLE_YELLOW
        ) {
            repeat(3) {
                val stripped = stripCardPrefixRegex.replace(s, "").trim(' ', ':', '-', '–', '•')
                if (stripped == s) return@repeat
                s = stripped
            }
            s = s.replace(Regex("""\((?:non\s+dal\s+campo|not\s+on\s+pitch|panchina|allenatore)\)""", RegexOption.IGNORE_CASE), "").trim()
            if (s.isBlank()) return "Panchina"
        }
        return s
    }

    fun mergeEvents(
        existing: List<MatchEvent>,
        incoming: List<MatchEvent>,
        maxEvents: Int = DEFAULT_MAX_EVENTS
    ): List<MatchEvent> {
        val result = existing.map { ev ->
            ev.copy(description = sanitizeDescription(ev.type, ev.description))
        }.toMutableList()

        for (rawInc in incoming) {
            val inc = rawInc.copy(description = sanitizeDescription(rawInc.type, rawInc.description))
            val matchIdx = findMergeTargetIndex(result, inc)
            if (matchIdx >= 0) {
                result[matchIdx] = chooseBetterMergedEvent(result[matchIdx], inc)
            } else {
                result.add(inc)
            }
        }

        return sortNewestFirst(result, maxEvents)
    }

    fun sortNewestFirst(
        events: List<MatchEvent>,
        maxEvents: Int = DEFAULT_MAX_EVENTS
    ): List<MatchEvent> {
        return events
            .sortedWith(
                compareByDescending<MatchEvent> { eventSortOrder(it) }
                    .thenByDescending { it.timestampMs }
            )
            .take(maxEvents)
    }

    fun mergeSingleEvent(
        existing: List<MatchEvent>,
        incoming: MatchEvent,
        maxEvents: Int = DEFAULT_MAX_EVENTS
    ): List<MatchEvent> = mergeEvents(existing, listOf(incoming), maxEvents)

    private fun findMergeTargetIndex(current: List<MatchEvent>, inc: MatchEvent): Int {
        val incMin = parseMinuteSort(inc.minuteDisplay)
        val incSig = parseNameSignature(inc.description)

        if (inc.type == MatchEventType.SUBSTITUTION) {
            return current.indexOfFirst { ex ->
                if (ex.type != MatchEventType.SUBSTITUTION || ex.side != inc.side) return@indexOfFirst false
                val exMin = parseMinuteSort(ex.minuteDisplay)
                if (exMin != incMin) return@indexOfFirst false
                normalizeEventDescription(ex.description) == normalizeEventDescription(inc.description)
            }
        }

        // Phase / Fulltime singletons deduplicate per type
        if (inc.type == MatchEventType.FULLTIME ||
            inc.type == MatchEventType.HALFTIME ||
            inc.type == MatchEventType.KICKOFF ||
            inc.type == MatchEventType.PENALTIES
        ) {
            val phaseIdx = current.indexOfFirst { it.type == inc.type }
            if (phaseIdx >= 0) return phaseIdx
        }

        return current.indexOfFirst { ex ->
            if (ex.type != inc.type) return@indexOfFirst false
            val sideCompatible = ex.side == inc.side ||
                ex.side == EventSide.NEUTRAL ||
                inc.side == EventSide.NEUTRAL
            if (!sideCompatible) return@indexOfFirst false

            val exMin = parseMinuteSort(ex.minuteDisplay)
            val exSig = parseNameSignature(ex.description)

            // Same explicit minute when at least one is nameless/generic -> merge cleanly
            if (incMin != null && exMin != null && incMin == exMin && (incSig.isGeneric || exSig.isGeneric)) {
                return@indexOfFirst true
            }

            // Generic goal without explicit minute (e.g. "LIVE" or within same phase) being enriched with ESPN/Diretta minute
            if (inc.type == MatchEventType.GOAL && !incSig.isGeneric && exSig.isGeneric &&
                (ex.minuteDisplay == "LIVE" || inc.minuteDisplay == "LIVE")
            ) {
                return@indexOfFirst true
            }

            // Within +-2 minutes with matching normalized surname
            if (incMin != null && exMin != null && abs(incMin - exMin) <= 2) {
                if (!incSig.isGeneric && !exSig.isGeneric &&
                    incSig.surnameKey.isNotBlank() &&
                    incSig.surnameKey == exSig.surnameKey
                ) {
                    val initialsCompatible = incSig.initial == null ||
                        exSig.initial == null ||
                        incSig.initial == exSig.initial
                    val fullNamesCompatible = if (incSig.fullNameTokens.size >= 2 && exSig.fullNameTokens.size >= 2) {
                        incSig.fullNameTokens == exSig.fullNameTokens
                    } else {
                        true
                    }
                    return@indexOfFirst initialsCompatible && fullNamesCompatible
                }
            }

            // Two un-timed goals or identical literal descriptions at same minute
            if (incMin == exMin && inc.description.equals(ex.description, ignoreCase = true) &&
                inc.description.isNotBlank() && (ex.minuteDisplay == inc.minuteDisplay)
            ) {
                return@indexOfFirst true
            }

            false
        }
    }

    private fun chooseBetterMergedEvent(existing: MatchEvent, incoming: MatchEvent): MatchEvent {
        val exSig = parseNameSignature(existing.description)
        val incSig = parseNameSignature(incoming.description)

        val resolvedSide = if (existing.side == EventSide.NEUTRAL && incoming.side != EventSide.NEUTRAL) {
            incoming.side
        } else {
            existing.side
        }
        val resolvedMinute = when {
            existing.minuteDisplay == "LIVE" && incoming.minuteDisplay.isNotBlank() && incoming.minuteDisplay != "LIVE" ->
                incoming.minuteDisplay
            existing.minuteDisplay.isBlank() && incoming.minuteDisplay.isNotBlank() ->
                incoming.minuteDisplay
            else -> existing.minuteDisplay
        }
        val resolvedDesc = when {
            exSig.isGeneric && !incSig.isGeneric -> incoming.description
            !exSig.isGeneric && incSig.isGeneric -> existing.description
            incoming.description.length > existing.description.length -> incoming.description
            else -> existing.description
        }

        return existing.copy(
            side = resolvedSide,
            minuteDisplay = resolvedMinute,
            description = resolvedDesc
        )
    }

    fun eventSortOrder(ev: MatchEvent): Int {
        return when (ev.type) {
            MatchEventType.FULLTIME -> 9999
            MatchEventType.PENALTIES -> 9500
            MatchEventType.HALFTIME -> 458
            MatchEventType.SECOND_HALF -> parseMinuteScoreScaled(ev.minuteDisplay) ?: 459
            MatchEventType.KICKOFF -> 0
            else -> parseMinuteScoreScaled(ev.minuteDisplay) ?: 1300
        }
    }

    private fun parseMinuteScoreScaled(display: String): Int? {
        val m = minuteRegex.find(display) ?: return null
        val base = m.groupValues[1].toIntOrNull() ?: return null
        val added = m.groupValues[2].toIntOrNull() ?: 0
        return base * 10 + added.coerceIn(0, 7)
    }

    fun parseMinuteSort(display: String): Int? {
        val m = minuteRegex.find(display) ?: return null
        val base = m.groupValues[1].toIntOrNull() ?: return null
        val added = m.groupValues[2].toIntOrNull() ?: 0
        return base + added
    }

    private fun normalizeEventDescription(description: String): String =
        Normalizer.normalize(description.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    fun newEvent(
        type: MatchEventType,
        side: EventSide,
        minuteDisplay: String,
        description: String,
        timestampMs: Long,
        id: String = UUID.randomUUID().toString()
    ): MatchEvent {
        return MatchEvent(
            id = id,
            type = type,
            side = side,
            minuteDisplay = minuteDisplay,
            description = sanitizeDescription(type, description),
            timestampMs = timestampMs
        )
    }
}
