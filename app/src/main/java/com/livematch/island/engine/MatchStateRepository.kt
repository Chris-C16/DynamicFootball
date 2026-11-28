package com.livematch.island.engine

import android.content.Context
import com.livematch.island.AppPreferences
import com.livematch.island.crests.CrestBitmapProcessor
import com.livematch.island.crests.EspnLiveMatchCandidate
import com.livematch.island.crests.LeagueStandingsRepository
import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.PillEventAlert
import com.livematch.island.model.RawNotificationLogEntry
import com.livematch.island.model.TeamIdentityHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class IngestResult(
    val match: LiveMatch,
    val changed: Boolean,
    val isCriticalEvent: Boolean,
    val goalHighlightTriggered: Boolean,
    val isEnrichmentOnly: Boolean
)

object MatchStateRepository {

    private const val STATE_FILE_NAME = "matches_state.json"
    const val GOAL_ENRICHMENT_WINDOW_MS = 90_000L
    const val FULL_TIME_RETENTION_MS = 300_000L
    const val ZOMBIE_INACTIVITY_TTL_MS = 135L * 60_000L
    const val ZOMBIE_MAX_LIFETIME_MS = 165L * 60_000L
    private const val MAX_RAW_LOGS = 10
    private const val MAX_TIMELINE_EVENTS = 25

    private val lock = Any()
    private val matchesMap = LinkedHashMap<String, LiveMatch>()
    private var appContext: Context? = null

    private val _matches = MutableStateFlow<List<LiveMatch>>(emptyList())
    val matches: StateFlow<List<LiveMatch>> = _matches.asStateFlow()

    private val _activeMatchId = MutableStateFlow<String?>(null)
    val activeMatchId: StateFlow<String?> = _activeMatchId.asStateFlow()

    private val _rawLogs = MutableStateFlow<List<RawNotificationLogEntry>>(emptyList())
    val rawLogs: StateFlow<List<RawNotificationLogEntry>> = _rawLogs.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (appContext != null) return
            appContext = context.applicationContext
            restoreSnapshotLocked()
        }
    }

    fun resetForTests() {
        synchronized(lock) {
            appContext = null
            matchesMap.clear()
            _matches.value = emptyList()
            _activeMatchId.value = null
            _rawLogs.value = emptyList()
        }
    }

    fun getSnapshotMatches(): List<LiveMatch> = synchronized(lock) { matchesMap.values.toList() }

    fun getActiveMatch(): LiveMatch? = synchronized(lock) {
        val id = _activeMatchId.value
        if (id != null && matchesMap.containsKey(id)) {
            matchesMap[id]
        } else {
            matchesMap.values.firstOrNull()
        }
    }

    fun recordRawNotificationLog(entry: RawNotificationLogEntry) {
        synchronized(lock) {
            val updated = listOf(entry) + _rawLogs.value.take(MAX_RAW_LOGS - 1)
            _rawLogs.value = updated
        }
    }

    fun ingestParsedUpdate(
        parsed: ParsedMatchUpdate,
        nowMs: Long = System.currentTimeMillis(),
        goalHighlightDurationMs: Long = 6000L,
        favoriteTeamSlugs: Set<String> = defaultFavoriteSlugs(),
        isDemo: Boolean = false
    ): IngestResult {
        synchronized(lock) {
            if (!isDemo) {
                val hadDemos = matchesMap.entries.removeAll { it.value.isDemo }
                if (hadDemos && _activeMatchId.value !in matchesMap) {
                    _activeMatchId.value = null
                }
            }

            val existing = findExistingMatchLocked(parsed.homeTeam, parsed.awayTeam, isDemo)
            val matchId = existing?.id ?: TeamIdentityHelper.buildMatchId(
                TeamAliasRegistry.resolveSearchAlias(parsed.homeTeam),
                TeamAliasRegistry.resolveSearchAlias(parsed.awayTeam),
                isDemo = isDemo
            )

            val liveClock = existing?.let { MatchClock.computeDisplay(it, nowMs) }
            val resolvedPeriod = parsed.period ?: existing?.period ?: MatchPeriod.FIRST_HALF
            val periodChanged = existing != null && resolvedPeriod != existing.period
            val resolvedMinute = when {
                parsed.minute != null -> parsed.minute
                resolvedPeriod == MatchPeriod.FULL_TIME -> (liveClock?.minute ?: existing?.anchorMinute ?: 90).coerceAtLeast(90)
                resolvedPeriod == MatchPeriod.SECOND_HALF && (existing?.anchorMinute ?: 0) < 46 -> 46
                parsed.eventType == MatchEventType.KICKOFF -> 1
                liveClock != null -> liveClock.minute
                else -> 1
            }
            val resolvedAdded = when {
                parsed.minute != null -> parsed.addedMinute
                periodChanged || resolvedPeriod == MatchPeriod.FULL_TIME || resolvedPeriod == MatchPeriod.HALF_TIME -> 0
                liveClock != null -> liveClock.addedMinute
                else -> existing?.anchorAddedMinute ?: 0
            }
            val minuteLabel = MatchClock.formatMinuteLabel(resolvedMinute, resolvedAdded, resolvedPeriod)

            val nextCompName = parsed.competitionName.ifBlank { existing?.competitionName.orEmpty() }
            val nextRound = parsed.matchdayOrRound.ifBlank { existing?.matchdayOrRound.orEmpty() }
            val nextCompAccent = if (parsed.competitionName.isNotBlank()) {
                parsed.competitionAccentHex
            } else if (nextCompName.isNotBlank()) {
                existing?.competitionAccentHex ?: LeagueStandingsRepository.accentForCompetition(nextCompName)
            } else {
                existing?.competitionAccentHex ?: "#38BDF8"
            }

            val cleanDetail = if (parsed.eventType == MatchEventType.GOAL) {
                sanitizeGoalDescription(parsed.scorerOrDetail, parsed.homeTeam, parsed.awayTeam, parsed.eventSide)
            } else {
                parsed.scorerOrDetail
            }

            if (existing == null) {
                val initHomeColor = CrestBitmapProcessor.deterministicTeamColorHex(parsed.homeTeam)
                val initAwayColor = CrestBitmapProcessor.deterministicTeamColorHex(parsed.awayTeam)
                val initTimeline = listOf(
                    MatchEvent(
                        id = UUID.randomUUID().toString(),
                        type = parsed.eventType,
                        side = parsed.eventSide,
                        minuteDisplay = minuteLabel,
                        description = cleanDetail,
                        timestampMs = nowMs
                    )
                )
                val initAlert = buildPillEventAlert(
                    eventType = parsed.eventType,
                    side = parsed.eventSide,
                    homeColorHex = initHomeColor,
                    awayColorHex = initAwayColor,
                    addedMinutes = resolvedAdded,
                    goalDurationMs = goalHighlightDurationMs,
                    nowMs = nowMs
                )
                val highlightSide = if (initAlert?.type == MatchEventType.GOAL) initAlert.side else null
                val highlightUntil = if (highlightSide != null) initAlert!!.untilMs else 0L
                val created = LiveMatch(
                    id = matchId,
                    homeTeam = parsed.homeTeam,
                    awayTeam = parsed.awayTeam,
                    homeCode = TeamIdentityHelper.generateTeamCode(parsed.homeTeam),
                    awayCode = TeamIdentityHelper.generateTeamCode(parsed.awayTeam),
                    homeScore = parsed.homeScore,
                    awayScore = parsed.awayScore,
                    period = resolvedPeriod,
                    anchorMinute = resolvedMinute.coerceAtLeast(1),
                    anchorAddedMinute = resolvedAdded,
                    anchorTimestampMs = nowMs,
                    hasExplicitMinute = parsed.minute != null,
                    timeline = initTimeline,
                    lastGoalSide = if (parsed.eventType == MatchEventType.GOAL) parsed.eventSide else null,
                    goalHighlightSide = highlightSide,
                    goalHighlightUntilMs = highlightUntil,
                    activePillAlert = initAlert,
                    fullTimeReachedAtMs = if (resolvedPeriod == MatchPeriod.FULL_TIME) nowMs else null,
                    homeColorHex = initHomeColor,
                    awayColorHex = initAwayColor,
                    competitionName = nextCompName,
                    matchdayOrRound = nextRound,
                    competitionAccentHex = nextCompAccent,
                    isDemo = isDemo,
                    updatedAtMs = nowMs,
                    startedAtMs = nowMs
                )
                matchesMap[matchId] = created
                maybePromoteActiveMatchLocked(created, parsed.eventType.isCritical, favoriteTeamSlugs)
                emitAndPersistLocked()
                return IngestResult(
                    match = created,
                    changed = true,
                    isCriticalEvent = parsed.eventType.isCritical,
                    goalHighlightTriggered = highlightSide != null,
                    isEnrichmentOnly = false
                )
            }

            // Existing match: handle 90s Goal Enrichment without false duplicates
            val sameScore = parsed.homeScore == existing.homeScore && parsed.awayScore == existing.awayScore
            val lastGoalEvent = existing.timeline.firstOrNull { it.type == MatchEventType.GOAL }
            val withinEnrichmentWindow = lastGoalEvent != null &&
                (nowMs - lastGoalEvent.timestampMs) in 0L..GOAL_ENRICHMENT_WINDOW_MS

            if (sameScore && withinEnrichmentWindow &&
                (parsed.eventType == MatchEventType.GOAL || parsed.eventType == MatchEventType.SCORE_UPDATE)
            ) {
                val incomingDetail = sanitizeGoalDescription(
                    raw = parsed.scorerOrDetail,
                    homeTeam = existing.homeTeam,
                    awayTeam = existing.awayTeam,
                    side = parsed.eventSide
                )
                val oldDesc = lastGoalEvent!!.description
                val isGenericOld = oldDesc.startsWith("Gol", ignoreCase = true) || oldDesc == "Aggiornamento live"
                val isGenericNew = incomingDetail.startsWith("Gol ", ignoreCase = true) ||
                    incomingDetail == "Gol!" || incomingDetail == "Aggiornamento live"

                val shouldEnrich = incomingDetail.isNotBlank() &&
                    !isGenericNew &&
                    !containsCardOrFoulKeyword(parsed.scorerOrDetail) &&
                    !oldDesc.contains(incomingDetail, ignoreCase = true) &&
                    (isGenericOld || incomingDetail.length > oldDesc.length)

                if (shouldEnrich) {
                    val updatedTimeline = existing.timeline.map { ev ->
                        if (ev.id == lastGoalEvent.id) {
                            ev.copy(
                                description = incomingDetail,
                                minuteDisplay = if (parsed.minute != null) minuteLabel else ev.minuteDisplay
                            )
                        } else {
                            ev
                        }
                    }
                    val updatedMatch = existing.copy(
                        period = resolvedPeriod,
                        anchorMinute = if (parsed.minute != null) resolvedMinute else existing.anchorMinute,
                        anchorAddedMinute = if (parsed.minute != null) resolvedAdded else existing.anchorAddedMinute,
                        anchorTimestampMs = if (parsed.minute != null) nowMs else existing.anchorTimestampMs,
                        hasExplicitMinute = existing.hasExplicitMinute || parsed.minute != null,
                        timeline = updatedTimeline,
                        competitionName = nextCompName,
                        matchdayOrRound = nextRound,
                        competitionAccentHex = nextCompAccent,
                        updatedAtMs = nowMs
                    )
                    matchesMap[matchId] = updatedMatch
                    emitAndPersistLocked()
                    return IngestResult(
                        match = updatedMatch,
                        changed = true,
                        isCriticalEvent = false,
                        goalHighlightTriggered = false,
                        isEnrichmentOnly = true
                    )
                }

                if (parsed.minute == null) {
                    return IngestResult(
                        match = existing,
                        changed = false,
                        isCriticalEvent = false,
                        goalHighlightTriggered = false,
                        isEnrichmentOnly = false
                    )
                }
            }

            // VAR / Disallowed goal handling
            if (parsed.eventType == MatchEventType.VAR_DISALLOWED) {
                val newHome = if (parsed.hasExplicitScore) parsed.homeScore else existing.homeScore
                val newAway = if (parsed.hasExplicitScore) parsed.awayScore else existing.awayScore
                val varEvent = MatchEvent(
                    id = UUID.randomUUID().toString(),
                    type = MatchEventType.VAR_DISALLOWED,
                    side = parsed.eventSide,
                    minuteDisplay = minuteLabel,
                    description = parsed.scorerOrDetail,
                    timestampMs = nowMs
                )
                val varAlert = buildPillEventAlert(
                    eventType = MatchEventType.VAR_DISALLOWED,
                    side = parsed.eventSide,
                    homeColorHex = existing.homeColorHex,
                    awayColorHex = existing.awayColorHex,
                    addedMinutes = 0,
                    goalDurationMs = goalHighlightDurationMs,
                    nowMs = nowMs
                )
                val updated = existing.copy(
                    homeScore = newHome,
                    awayScore = newAway,
                    period = resolvedPeriod,
                    anchorMinute = if (parsed.minute != null) resolvedMinute else existing.anchorMinute,
                    anchorAddedMinute = if (parsed.minute != null) resolvedAdded else existing.anchorAddedMinute,
                    anchorTimestampMs = if (parsed.minute != null) nowMs else existing.anchorTimestampMs,
                    timeline = (listOf(varEvent) + existing.timeline).take(MAX_TIMELINE_EVENTS),
                    goalHighlightSide = null,
                    goalHighlightUntilMs = 0L,
                    activePillAlert = varAlert,
                    competitionName = nextCompName,
                    matchdayOrRound = nextRound,
                    competitionAccentHex = nextCompAccent,
                    updatedAtMs = nowMs,
                    startedAtMs = nowMs
                )
                matchesMap[matchId] = updated
                maybePromoteActiveMatchLocked(updated, true, favoriteTeamSlugs)
                emitAndPersistLocked()
                return IngestResult(
                    match = updated,
                    changed = true,
                    isCriticalEvent = true,
                    goalHighlightTriggered = false,
                    isEnrichmentOnly = false
                )
            }

            val scoreIncreased = parsed.homeScore > existing.homeScore || parsed.awayScore > existing.awayScore
            val allowScoreDeltaGoal = parsed.eventType == MatchEventType.GOAL ||
                parsed.eventType == MatchEventType.SCORE_UPDATE
            val newGoalTriggered = (parsed.eventType == MatchEventType.GOAL && (scoreIncreased || !withinEnrichmentWindow)) ||
                (scoreIncreased && allowScoreDeltaGoal)
            val resolvedTimelineType = if (parsed.eventType == MatchEventType.SCORE_UPDATE && scoreIncreased) {
                MatchEventType.GOAL
            } else {
                parsed.eventType
            }

            val shouldAddTimelineEvent = parsed.eventType != MatchEventType.SCORE_UPDATE ||
                !sameScore ||
                (existing.timeline.firstOrNull()?.type == null)

            val updatedTimeline = if (shouldAddTimelineEvent) {
                val duplicateTop = existing.timeline.firstOrNull()?.let { top ->
                    top.type == resolvedTimelineType &&
                        top.description == cleanDetail &&
                        (nowMs - top.timestampMs) < GOAL_ENRICHMENT_WINDOW_MS
                } ?: false
                if (duplicateTop) {
                    existing.timeline
                } else {
                    val ev = MatchEvent(
                        id = UUID.randomUUID().toString(),
                        type = resolvedTimelineType,
                        side = parsed.eventSide,
                        minuteDisplay = minuteLabel,
                        description = cleanDetail,
                        timestampMs = nowMs
                    )
                    (listOf(ev) + existing.timeline).take(MAX_TIMELINE_EVENTS)
                }
            } else {
                existing.timeline
            }

            val nextAlert = buildPillEventAlert(
                eventType = resolvedTimelineType,
                side = parsed.eventSide,
                homeColorHex = existing.homeColorHex,
                awayColorHex = existing.awayColorHex,
                addedMinutes = resolvedAdded,
                goalDurationMs = goalHighlightDurationMs,
                nowMs = nowMs
            )

            val nextHighlightSide = when {
                newGoalTriggered -> parsed.eventSide
                resolvedTimelineType != MatchEventType.GOAL &&
                    resolvedTimelineType != MatchEventType.SCORE_UPDATE -> null
                else -> existing.goalHighlightSide
            }
            val nextHighlightUntil = when {
                newGoalTriggered -> nowMs + goalHighlightDurationMs
                resolvedTimelineType != MatchEventType.GOAL &&
                    resolvedTimelineType != MatchEventType.SCORE_UPDATE -> 0L
                else -> existing.goalHighlightUntilMs
            }

            val resolvedActiveAlert = when {
                newGoalTriggered -> buildPillEventAlert(
                    eventType = MatchEventType.GOAL,
                    side = parsed.eventSide,
                    homeColorHex = existing.homeColorHex,
                    awayColorHex = existing.awayColorHex,
                    addedMinutes = 0,
                    goalDurationMs = goalHighlightDurationMs,
                    nowMs = nowMs
                )
                nextAlert != null -> nextAlert
                else -> existing.activePillAlert?.takeIf { it.isActive(nowMs) }
            }

            val scoreChanged = !sameScore
            val isCritical = resolvedTimelineType.isCritical || scoreChanged || periodChanged || (resolvedActiveAlert != null && nextAlert != null)

            val updated = existing.copy(
                homeScore = parsed.homeScore,
                awayScore = parsed.awayScore,
                period = resolvedPeriod,
                anchorMinute = if (parsed.minute != null || periodChanged) resolvedMinute else existing.anchorMinute,
                anchorAddedMinute = if (parsed.minute != null) resolvedAdded else if (periodChanged) 0 else existing.anchorAddedMinute,
                anchorTimestampMs = if (parsed.minute != null || periodChanged) nowMs else existing.anchorTimestampMs,
                hasExplicitMinute = existing.hasExplicitMinute || parsed.minute != null,
                timeline = updatedTimeline,
                lastGoalSide = if (newGoalTriggered) parsed.eventSide else existing.lastGoalSide,
                goalHighlightSide = nextHighlightSide,
                goalHighlightUntilMs = nextHighlightUntil,
                activePillAlert = resolvedActiveAlert,
                fullTimeReachedAtMs = if (resolvedPeriod == MatchPeriod.FULL_TIME) {
                    existing.fullTimeReachedAtMs ?: nowMs
                } else {
                    null
                },
                competitionName = nextCompName,
                matchdayOrRound = nextRound,
                competitionAccentHex = nextCompAccent,
                updatedAtMs = nowMs
            )

            matchesMap[matchId] = updated
            if (_activeMatchId.value == null || newGoalTriggered) {
                maybePromoteActiveMatchLocked(updated, newGoalTriggered, favoriteTeamSlugs)
            }
            emitAndPersistLocked()
            return IngestResult(
                match = updated,
                changed = true,
                isCriticalEvent = isCritical,
                goalHighlightTriggered = newGoalTriggered,
                isEnrichmentOnly = false
            )
        }
    }

    fun updateMatchLeagueMetadata(
        matchId: String,
        competitionName: String,
        matchdayOrRound: String,
        competitionAccentHex: String,
        homeRank: Int?,
        awayRank: Int?,
        isKnockout: Boolean
    ): Boolean {
        synchronized(lock) {
            val current = matchesMap[matchId] ?: return false
            val nextComp = competitionName.ifBlank { current.competitionName }
            val nextRound = matchdayOrRound.ifBlank { current.matchdayOrRound }
            val nextAccent = competitionAccentHex.ifBlank { current.competitionAccentHex }
            val nextHomeRank = if (isKnockout) null else (homeRank ?: current.homeRank)
            val nextAwayRank = if (isKnockout) null else (awayRank ?: current.awayRank)

            val updated = current.copy(
                competitionName = nextComp,
                matchdayOrRound = nextRound,
                competitionAccentHex = nextAccent,
                homeRank = nextHomeRank,
                awayRank = nextAwayRank,
                isKnockout = isKnockout
            )
            if (updated == current) return false
            matchesMap[matchId] = updated
            emitAndPersistLocked()
            return true
        }
    }

    fun advanceMatchClockForSimulation(matchId: String, deltaMinutes: Int, nowMs: Long = System.currentTimeMillis()): LiveMatch? {
        synchronized(lock) {
            val current = matchesMap[matchId] ?: return null
            val display = MatchClock.computeDisplay(current, nowMs)
            val currentTotalMin = display.minute + display.addedMinute
            val targetTotalMin = (currentTotalMin + deltaMinutes).coerceIn(1, 130)
            val nextPeriod = when {
                current.period == MatchPeriod.HALF_TIME || current.period == MatchPeriod.PRE_MATCH -> MatchPeriod.FIRST_HALF
                current.period == MatchPeriod.FIRST_HALF && targetTotalMin >= 46 -> MatchPeriod.SECOND_HALF
                current.period == MatchPeriod.SECOND_HALF -> MatchPeriod.SECOND_HALF
                else -> current.period
            }
            val (nextAnchorMin, nextAnchorAdded) = when (nextPeriod) {
                MatchPeriod.SECOND_HALF -> {
                    if (targetTotalMin > 90) 90 to (targetTotalMin - 90) else targetTotalMin to 0
                }
                MatchPeriod.FIRST_HALF -> {
                    if (targetTotalMin > 45) 45 to (targetTotalMin - 45) else targetTotalMin to 0
                }
                MatchPeriod.EXTRA_TIME -> {
                    if (targetTotalMin > 120) 120 to (targetTotalMin - 120) else targetTotalMin to 0
                }
                else -> targetTotalMin to 0
            }
            val minuteLabel = MatchClock.formatMinuteLabel(nextAnchorMin, nextAnchorAdded, nextPeriod)
            val addedEvent = MatchEvent(
                id = UUID.randomUUID().toString(),
                type = MatchEventType.ADDED_TIME,
                side = EventSide.NEUTRAL,
                minuteDisplay = minuteLabel,
                description = "Recupero +${deltaMinutes}'",
                timestampMs = nowMs
            )
            val addedAlert = buildPillEventAlert(
                eventType = MatchEventType.ADDED_TIME,
                side = EventSide.NEUTRAL,
                homeColorHex = current.homeColorHex,
                awayColorHex = current.awayColorHex,
                addedMinutes = deltaMinutes,
                goalDurationMs = 4000L,
                nowMs = nowMs
            )
            val updated = current.copy(
                period = nextPeriod,
                anchorMinute = nextAnchorMin,
                anchorAddedMinute = nextAnchorAdded,
                anchorTimestampMs = nowMs,
                hasExplicitMinute = true,
                timeline = (listOf(addedEvent) + current.timeline).take(MAX_TIMELINE_EVENTS),
                activePillAlert = addedAlert,
                updatedAtMs = nowMs
            )
            matchesMap[matchId] = updated
            emitAndPersistLocked()
            return updated
        }
    }

    fun updateTeamCrestColors(matchId: String, homeColorHex: String?, awayColorHex: String?) {
        synchronized(lock) {
            val current = matchesMap[matchId] ?: return
            val nextHome = homeColorHex?.takeIf { it.startsWith("#") } ?: current.homeColorHex
            val nextAway = awayColorHex?.takeIf { it.startsWith("#") } ?: current.awayColorHex
            if (nextHome == current.homeColorHex && nextAway == current.awayColorHex) return
            val refreshedAlert = current.activePillAlert?.let { alert ->
                if (alert.type == MatchEventType.GOAL) {
                    val newColor = if (alert.side == EventSide.AWAY) nextAway else nextHome
                    alert.copy(colorHex = newColor)
                } else {
                    alert
                }
            }
            matchesMap[matchId] = current.copy(
                homeColorHex = nextHome,
                awayColorHex = nextAway,
                activePillAlert = refreshedAlert
            )
            emitAndPersistLocked()
        }
    }

    fun expireAlertsIfNeeded(nowMs: Long = System.currentTimeMillis()): Boolean {
        synchronized(lock) {
            var changed = false
            matchesMap.entries.forEach { entry ->
                val m = entry.value
                val alertExpired = m.activePillAlert != null && !m.activePillAlert.isActive(nowMs)
                val legacyExpired = (m.goalHighlightSide != null || m.goalHighlightUntilMs > 0L) &&
                    m.goalHighlightUntilMs <= nowMs
                if (alertExpired || legacyExpired) {
                    entry.setValue(
                        m.copy(
                            goalHighlightSide = null,
                            goalHighlightUntilMs = 0L,
                            activePillAlert = null
                        )
                    )
                    changed = true
                }
            }
            if (changed) {
                emitAndPersistLocked()
            }
            return changed
        }
    }

    fun ingestEspnLiveCandidate(
        candidate: EspnLiveMatchCandidate,
        nowMs: Long = System.currentTimeMillis()
    ): LiveMatch {
        synchronized(lock) {
            matchesMap.entries.removeAll { it.value.isDemo }

            val canonicalHome = TeamAliasRegistry.resolveSearchAlias(candidate.homeTeam)
            val canonicalAway = TeamAliasRegistry.resolveSearchAlias(candidate.awayTeam)
            val matchId = TeamIdentityHelper.buildMatchId(canonicalHome, canonicalAway, isDemo = false)
            val existing = matchesMap[matchId]

            val homeColor = candidate.homeColorHex ?: existing?.homeColorHex
                ?: CrestBitmapProcessor.deterministicTeamColorHex(candidate.homeTeam)
            val awayColor = candidate.awayColorHex ?: existing?.awayColorHex
                ?: CrestBitmapProcessor.deterministicTeamColorHex(candidate.awayTeam)

            val espnEventsNewestFirst = candidate.events
                .sortedByDescending { it.minuteSortValue }
                .map { ev ->
                    MatchEvent(
                        id = UUID.randomUUID().toString(),
                        type = if (ev.isRedCard) MatchEventType.RED_CARD else MatchEventType.GOAL,
                        side = ev.side,
                        minuteDisplay = ev.minuteDisplay,
                        description = if (ev.isRedCard) "Espulsione ${ev.description}" else ev.description,
                        timestampMs = nowMs
                    )
                }

            val timeline = if (espnEventsNewestFirst.isNotEmpty()) {
                (espnEventsNewestFirst + MatchEvent(
                    id = UUID.randomUUID().toString(),
                    type = MatchEventType.KICKOFF,
                    side = EventSide.NEUTRAL,
                    minuteDisplay = "1'",
                    description = "Calcio d'inizio",
                    timestampMs = nowMs
                )).take(MAX_TIMELINE_EVENTS)
            } else {
                listOf(
                    MatchEvent(
                        id = UUID.randomUUID().toString(),
                        type = if (candidate.period == MatchPeriod.HALF_TIME) MatchEventType.HALFTIME else MatchEventType.KICKOFF,
                        side = EventSide.NEUTRAL,
                        minuteDisplay = candidate.minuteDisplay,
                        description = if (candidate.period == MatchPeriod.HALF_TIME) "Intervallo" else "Agganciata live da ESPN",
                        timestampMs = nowMs
                    )
                )
            }

            val liveMatch = LiveMatch(
                id = matchId,
                homeTeam = candidate.homeTeam,
                awayTeam = candidate.awayTeam,
                homeCode = TeamIdentityHelper.generateTeamCode(candidate.homeTeam),
                awayCode = TeamIdentityHelper.generateTeamCode(candidate.awayTeam),
                homeScore = candidate.homeScore,
                awayScore = candidate.awayScore,
                period = candidate.period,
                anchorMinute = candidate.minute,
                anchorAddedMinute = candidate.addedMinute,
                anchorTimestampMs = nowMs,
                hasExplicitMinute = true,
                timeline = timeline,
                lastGoalSide = espnEventsNewestFirst.firstOrNull { it.type == MatchEventType.GOAL }?.side ?: existing?.lastGoalSide,
                homeColorHex = homeColor,
                awayColorHex = awayColor,
                competitionName = candidate.competitionName,
                matchdayOrRound = candidate.matchdayOrRound,
                competitionAccentHex = candidate.competitionAccentHex,
                homeRank = candidate.homeRank,
                awayRank = candidate.awayRank,
                isKnockout = candidate.isKnockout,
                scoreboardLeagueSlug = candidate.leagueCode.takeIf { it.isNotBlank() },
                scoreboardEventId = candidate.espnEventId.takeIf { it.isNotBlank() },
                competitionLogoUrl = candidate.competitionLogoUrl ?: existing?.competitionLogoUrl,
                isDemo = false,
                updatedAtMs = nowMs,
                startedAtMs = existing?.startedAtMs ?: nowMs
            )
            matchesMap[matchId] = liveMatch
            _activeMatchId.value = matchId
            emitAndPersistLocked()
            return liveMatch
        }
    }

    fun applyScoreboardSyncUpdate(
        matchId: String,
        candidate: EspnLiveMatchCandidate,
        goalHighlightDurationMs: Long = 6000L,
        nowMs: Long = System.currentTimeMillis()
    ): IngestResult? {
        synchronized(lock) {
            val existing = matchesMap[matchId] ?: return null
            if (existing.isDemo) return null

            val oldTotalGoals = existing.homeScore + existing.awayScore
            val newTotalGoals = candidate.homeScore + candidate.awayScore
            val homeDelta = candidate.homeScore - existing.homeScore
            val awayDelta = candidate.awayScore - existing.awayScore
            val scoreIncreased = homeDelta > 0 || awayDelta > 0
            val scoreDecreased = homeDelta < 0 || awayDelta < 0
            val periodChanged = candidate.period != existing.period

            val oldRedCount = existing.timeline.count { it.type == MatchEventType.RED_CARD || it.type == MatchEventType.DOUBLE_YELLOW }
            val espnRedEvents = candidate.events.filter { it.isRedCard }.sortedByDescending { it.minuteSortValue }
            val newRedDetected = espnRedEvents.size > oldRedCount

            val espnTimelineEvents = candidate.events
                .sortedByDescending { it.minuteSortValue }
                .map { ev ->
                    MatchEvent(
                        id = UUID.randomUUID().toString(),
                        type = if (ev.isRedCard) MatchEventType.RED_CARD else MatchEventType.GOAL,
                        side = ev.side,
                        minuteDisplay = ev.minuteDisplay,
                        description = if (ev.isRedCard) "Espulsione ${ev.description}" else ev.description,
                        timestampMs = nowMs
                    )
                }

            val goalSideFromDelta = when {
                homeDelta > 0 && awayDelta <= 0 -> EventSide.HOME
                awayDelta > 0 && homeDelta <= 0 -> EventSide.AWAY
                else -> espnTimelineEvents.firstOrNull { it.type == MatchEventType.GOAL }?.side ?: EventSide.NEUTRAL
            }
            val redSide = espnRedEvents.firstOrNull()?.side ?: EventSide.NEUTRAL

            val detectedEventType: MatchEventType? = when {
                scoreIncreased -> MatchEventType.GOAL
                scoreDecreased -> MatchEventType.VAR_DISALLOWED
                newRedDetected -> MatchEventType.RED_CARD
                periodChanged && candidate.period == MatchPeriod.FULL_TIME -> MatchEventType.FULLTIME
                periodChanged && candidate.period == MatchPeriod.HALF_TIME -> MatchEventType.HALFTIME
                periodChanged && candidate.period == MatchPeriod.SECOND_HALF -> MatchEventType.SECOND_HALF
                periodChanged && candidate.period == MatchPeriod.EXTRA_TIME -> MatchEventType.EXTRA_TIME
                periodChanged && candidate.period == MatchPeriod.PENALTIES -> MatchEventType.PENALTIES
                else -> null
            }

            val mergedTimeline = if (espnTimelineEvents.isNotEmpty()) {
                val baseNonEspn = existing.timeline.filter {
                    it.type != MatchEventType.GOAL && it.type != MatchEventType.RED_CARD && it.type != MatchEventType.DOUBLE_YELLOW
                }
                val periodHeader = when {
                    periodChanged && candidate.period == MatchPeriod.FULL_TIME -> listOf(
                        MatchEvent(
                            id = UUID.randomUUID().toString(),
                            type = MatchEventType.FULLTIME,
                            side = EventSide.NEUTRAL,
                            minuteDisplay = "FT",
                            description = "Risultato finale",
                            timestampMs = nowMs
                        )
                    )
                    periodChanged && candidate.period == MatchPeriod.HALF_TIME -> listOf(
                        MatchEvent(
                            id = UUID.randomUUID().toString(),
                            type = MatchEventType.HALFTIME,
                            side = EventSide.NEUTRAL,
                            minuteDisplay = "HT",
                            description = "Fine 1° tempo",
                            timestampMs = nowMs
                        )
                    )
                    else -> emptyList()
                }
                (periodHeader + espnTimelineEvents + baseNonEspn).take(MAX_TIMELINE_EVENTS)
            } else if (detectedEventType != null) {
                val statusEv = MatchEvent(
                    id = UUID.randomUUID().toString(),
                    type = detectedEventType,
                    side = if (detectedEventType == MatchEventType.GOAL) goalSideFromDelta else if (detectedEventType == MatchEventType.RED_CARD) redSide else EventSide.NEUTRAL,
                    minuteDisplay = candidate.minuteDisplay,
                    description = when (detectedEventType) {
                        MatchEventType.FULLTIME -> "Risultato finale"
                        MatchEventType.HALFTIME -> "Intervallo"
                        MatchEventType.SECOND_HALF -> "Inizio 2° tempo"
                        else -> "${candidate.homeTeam} ${candidate.homeScore}-${candidate.awayScore} ${candidate.awayTeam}"
                    },
                    timestampMs = nowMs
                )
                (listOf(statusEv) + existing.timeline).take(MAX_TIMELINE_EVENTS)
            } else {
                existing.timeline
            }

            val triggeredAlert = when (detectedEventType) {
                MatchEventType.GOAL -> buildPillEventAlert(
                    eventType = MatchEventType.GOAL,
                    side = goalSideFromDelta,
                    homeColorHex = existing.homeColorHex,
                    awayColorHex = existing.awayColorHex,
                    addedMinutes = 0,
                    goalDurationMs = goalHighlightDurationMs,
                    nowMs = nowMs
                )
                MatchEventType.RED_CARD -> buildPillEventAlert(
                    eventType = MatchEventType.RED_CARD,
                    side = redSide,
                    homeColorHex = existing.homeColorHex,
                    awayColorHex = existing.awayColorHex,
                    addedMinutes = 0,
                    goalDurationMs = goalHighlightDurationMs,
                    nowMs = nowMs
                )
                MatchEventType.VAR_DISALLOWED, MatchEventType.FULLTIME -> buildPillEventAlert(
                    eventType = detectedEventType,
                    side = if (detectedEventType == MatchEventType.VAR_DISALLOWED) goalSideFromDelta else EventSide.NEUTRAL,
                    homeColorHex = existing.homeColorHex,
                    awayColorHex = existing.awayColorHex,
                    addedMinutes = 0,
                    goalDurationMs = goalHighlightDurationMs,
                    nowMs = nowMs
                )
                else -> null
            }

            val minuteAdvanced = candidate.minute != existing.anchorMinute ||
                candidate.addedMinute != existing.anchorAddedMinute ||
                periodChanged
            val ranksChanged = (!candidate.isKnockout) &&
                ((candidate.homeRank != null && candidate.homeRank != existing.homeRank) ||
                    (candidate.awayRank != null && candidate.awayRank != existing.awayRank))
            val timelineSignatureChanged = mergedTimeline.map { it.type.name + it.minuteDisplay + it.description } !=
                existing.timeline.map { it.type.name + it.minuteDisplay + it.description }
            val metaChanged = candidate.matchdayOrRound.isNotBlank() && candidate.matchdayOrRound != existing.matchdayOrRound

            val anyChange = scoreIncreased || scoreDecreased || periodChanged || newRedDetected ||
                minuteAdvanced || ranksChanged || timelineSignatureChanged || metaChanged ||
                (newTotalGoals != oldTotalGoals)

            if (!anyChange) {
                return IngestResult(
                    match = existing,
                    changed = false,
                    isCriticalEvent = false,
                    goalHighlightTriggered = false,
                    isEnrichmentOnly = false
                )
            }

            val resolvedAlert = triggeredAlert ?: existing.activePillAlert?.takeIf { it.isActive(nowMs) }
            val nextHighlightSide = when {
                scoreIncreased -> goalSideFromDelta
                scoreDecreased -> null
                else -> existing.goalHighlightSide
            }
            val nextHighlightUntil = when {
                scoreIncreased -> nowMs + goalHighlightDurationMs
                scoreDecreased -> 0L
                else -> existing.goalHighlightUntilMs
            }

            val updated = existing.copy(
                homeScore = candidate.homeScore,
                awayScore = candidate.awayScore,
                period = candidate.period,
                anchorMinute = candidate.minute,
                anchorAddedMinute = candidate.addedMinute,
                anchorTimestampMs = if (minuteAdvanced) nowMs else existing.anchorTimestampMs,
                hasExplicitMinute = true,
                timeline = mergedTimeline,
                lastGoalSide = if (scoreIncreased) goalSideFromDelta else existing.lastGoalSide,
                goalHighlightSide = nextHighlightSide,
                goalHighlightUntilMs = nextHighlightUntil,
                activePillAlert = resolvedAlert,
                fullTimeReachedAtMs = if (candidate.period == MatchPeriod.FULL_TIME) {
                    existing.fullTimeReachedAtMs ?: nowMs
                } else {
                    null
                },
                competitionName = candidate.competitionName.ifBlank { existing.competitionName },
                matchdayOrRound = candidate.matchdayOrRound.ifBlank { existing.matchdayOrRound },
                competitionAccentHex = candidate.competitionAccentHex.ifBlank { existing.competitionAccentHex },
                homeRank = if (candidate.isKnockout) null else (candidate.homeRank ?: existing.homeRank),
                awayRank = if (candidate.isKnockout) null else (candidate.awayRank ?: existing.awayRank),
                isKnockout = candidate.isKnockout,
                scoreboardLeagueSlug = candidate.leagueCode.ifBlank { existing.scoreboardLeagueSlug },
                scoreboardEventId = candidate.espnEventId.ifBlank { existing.scoreboardEventId },
                competitionLogoUrl = candidate.competitionLogoUrl ?: existing.competitionLogoUrl,
                updatedAtMs = nowMs
            )

            matchesMap[matchId] = updated
            emitAndPersistLocked()
            val isCrit = scoreIncreased || scoreDecreased || newRedDetected ||
                (periodChanged && (candidate.period == MatchPeriod.HALF_TIME || candidate.period == MatchPeriod.FULL_TIME))
            return IngestResult(
                match = updated,
                changed = true,
                isCriticalEvent = isCrit,
                goalHighlightTriggered = scoreIncreased,
                isEnrichmentOnly = false
            )
        }
    }

    fun clearGoalHighlight(matchId: String) {
        synchronized(lock) {
            val current = matchesMap[matchId] ?: return
            if (current.goalHighlightSide == null &&
                current.goalHighlightUntilMs == 0L &&
                current.activePillAlert == null
            ) return
            matchesMap[matchId] = current.copy(
                goalHighlightSide = null,
                goalHighlightUntilMs = 0L,
                activePillAlert = null
            )
            emitAndPersistLocked()
        }
    }

    fun switchActiveMatch(matchId: String): LiveMatch? {
        synchronized(lock) {
            val match = matchesMap[matchId] ?: return null
            _activeMatchId.value = matchId
            emitAndPersistLocked()
            return match
        }
    }

    fun cycleActiveMatch(): LiveMatch? {
        synchronized(lock) {
            val keys = matchesMap.keys.toList()
            if (keys.isEmpty()) return null
            if (keys.size == 1) {
                _activeMatchId.value = keys.first()
                return matchesMap[keys.first()]
            }
            val currentIdx = keys.indexOf(_activeMatchId.value)
            val nextIdx = if (currentIdx == -1) 0 else (currentIdx + 1) % keys.size
            val nextId = keys[nextIdx]
            _activeMatchId.value = nextId
            emitAndPersistLocked()
            return matchesMap[nextId]
        }
    }

    fun removeMatch(matchId: String) {
        synchronized(lock) {
            if (matchesMap.remove(matchId) == null) return
            if (_activeMatchId.value == matchId) {
                _activeMatchId.value = matchesMap.keys.firstOrNull()
            }
            emitAndPersistLocked()
        }
    }

    fun clearAllMatches() {
        synchronized(lock) {
            matchesMap.clear()
            _activeMatchId.value = null
            emitAndPersistLocked()
        }
    }

    fun cleanupExpiredFullTimeMatches(nowMs: Long = System.currentTimeMillis()): List<String> {
        return cleanupExpiredMatches(nowMs)
    }

    fun cleanupExpiredMatches(nowMs: Long = System.currentTimeMillis()): List<String> {
        synchronized(lock) {
            val expiredIds = matchesMap.values
                .filter { m ->
                    val isFullTimeExpired = m.period == MatchPeriod.FULL_TIME &&
                        m.fullTimeReachedAtMs != null &&
                        (nowMs - m.fullTimeReachedAtMs) >= FULL_TIME_RETENTION_MS
                    val isInactiveZombie = (nowMs - m.updatedAtMs) >= ZOMBIE_INACTIVITY_TTL_MS
                    val isTotalLifetimeZombie = (nowMs - m.startedAtMs) >= ZOMBIE_MAX_LIFETIME_MS
                    isFullTimeExpired || isInactiveZombie || isTotalLifetimeZombie
                }
                .map { it.id }

            if (expiredIds.isEmpty()) return emptyList()
            expiredIds.forEach { matchesMap.remove(it) }
            if (_activeMatchId.value in expiredIds || _activeMatchId.value !in matchesMap) {
                _activeMatchId.value = matchesMap.keys.firstOrNull()
            }
            emitAndPersistLocked()
            return expiredIds
        }
    }

    fun nextCleanupTimestampMs(nowMs: Long = System.currentTimeMillis()): Long? {
        synchronized(lock) {
            if (matchesMap.isEmpty()) return null
            return matchesMap.values.minOfOrNull { m ->
                val zombieAt = minOf(
                    m.updatedAtMs + ZOMBIE_INACTIVITY_TTL_MS,
                    m.startedAtMs + ZOMBIE_MAX_LIFETIME_MS
                )
                val fullTimeAt = if (m.period == MatchPeriod.FULL_TIME && m.fullTimeReachedAtMs != null) {
                    m.fullTimeReachedAtMs + FULL_TIME_RETENTION_MS
                } else {
                    Long.MAX_VALUE
                }
                minOf(zombieAt, fullTimeAt).coerceAtLeast(nowMs + 1000L)
            }
        }
    }

    private fun maybePromoteActiveMatchLocked(
        candidate: LiveMatch,
        forcePromote: Boolean,
        favoriteSlugs: Set<String>
    ) {
        val currentId = _activeMatchId.value
        val currentActive = currentId?.let { matchesMap[it] }
        if (currentActive == null) {
            _activeMatchId.value = candidate.id
            return
        }
        val candidateIsFav = isMatchFavorite(candidate, favoriteSlugs)
        val currentIsFav = isMatchFavorite(currentActive, favoriteSlugs)

        if (favoriteSlugs.isNotEmpty() && !currentIsFav && candidateIsFav) {
            _activeMatchId.value = candidate.id
            return
        }
        if (forcePromote && (candidateIsFav || !currentIsFav)) {
            _activeMatchId.value = candidate.id
        }
    }

    private fun isMatchFavorite(match: LiveMatch, favoriteSlugs: Set<String>): Boolean {
        if (favoriteSlugs.isEmpty()) return false
        val h = TeamAliasRegistry.canonicalMatchSlug(match.homeTeam)
        val a = TeamAliasRegistry.canonicalMatchSlug(match.awayTeam)
        return h in favoriteSlugs || a in favoriteSlugs
    }

    private fun defaultFavoriteSlugs(): Set<String> {
        return AppPreferences.favoriteTeams.value
            .map { TeamAliasRegistry.canonicalMatchSlug(it) }
            .toSet()
    }

    private fun findExistingMatchLocked(
        homeTeam: String,
        awayTeam: String,
        isDemo: Boolean = false
    ): LiveMatch? {
        val hSlug = TeamAliasRegistry.canonicalMatchSlug(homeTeam)
        val aSlug = TeamAliasRegistry.canonicalMatchSlug(awayTeam)
        return matchesMap.values.firstOrNull { m ->
            m.isDemo == isDemo &&
                TeamAliasRegistry.canonicalMatchSlug(m.homeTeam) == hSlug &&
                TeamAliasRegistry.canonicalMatchSlug(m.awayTeam) == aSlug
        }
    }

    private fun emitAndPersistLocked() {
        _matches.value = matchesMap.values.toList()
        persistSnapshotLocked()
    }

    private fun persistSnapshotLocked() {
        val ctx = appContext ?: return
        try {
            val json = serializeToJson(matchesMap.values.toList(), _activeMatchId.value)
            File(ctx.filesDir, STATE_FILE_NAME).writeText(json)
        } catch (_: Throwable) {
        }
    }

    private fun restoreSnapshotLocked() {
        val ctx = appContext ?: return
        try {
            val file = File(ctx.filesDir, STATE_FILE_NAME)
            if (!file.exists()) return
            val raw = file.readText()
            if (raw.isBlank()) return
            val (restoredMatches, restoredActiveId) = deserializeFromJson(raw)
            matchesMap.clear()
            restoredMatches.forEach { m -> matchesMap[m.id] = m }
            _activeMatchId.value = restoredActiveId?.takeIf { matchesMap.containsKey(it) }
                ?: matchesMap.keys.firstOrNull()
            _matches.value = matchesMap.values.toList()
        } catch (_: Throwable) {
        }
    }

    fun serializeToJson(matches: List<LiveMatch>, activeId: String?): String {
        val root = JSONObject()
        root.put("activeMatchId", activeId ?: JSONObject.NULL)
        val arr = JSONArray()
        for (m in matches) {
            val obj = JSONObject()
            obj.put("id", m.id)
            obj.put("homeTeam", m.homeTeam)
            obj.put("awayTeam", m.awayTeam)
            obj.put("homeCode", m.homeCode)
            obj.put("awayCode", m.awayCode)
            obj.put("homeScore", m.homeScore)
            obj.put("awayScore", m.awayScore)
            obj.put("period", m.period.name)
            obj.put("anchorMinute", m.anchorMinute)
            obj.put("anchorAddedMinute", m.anchorAddedMinute)
            obj.put("anchorTimestampMs", m.anchorTimestampMs)
            obj.put("hasExplicitMinute", m.hasExplicitMinute)
            obj.put("lastGoalSide", m.lastGoalSide?.name ?: JSONObject.NULL)
            obj.put("goalHighlightSide", m.goalHighlightSide?.name ?: JSONObject.NULL)
            obj.put("goalHighlightUntilMs", m.goalHighlightUntilMs)
            obj.put("fullTimeReachedAtMs", m.fullTimeReachedAtMs ?: JSONObject.NULL)
            obj.put("homeColorHex", m.homeColorHex)
            obj.put("awayColorHex", m.awayColorHex)
            obj.put("competitionName", m.competitionName)
            obj.put("matchdayOrRound", m.matchdayOrRound)
            obj.put("competitionAccentHex", m.competitionAccentHex)
            obj.put("homeRank", m.homeRank ?: JSONObject.NULL)
            obj.put("awayRank", m.awayRank ?: JSONObject.NULL)
            obj.put("isKnockout", m.isKnockout)
            obj.put("scoreboardLeagueSlug", m.scoreboardLeagueSlug ?: JSONObject.NULL)
            obj.put("scoreboardEventId", m.scoreboardEventId ?: JSONObject.NULL)
            obj.put("competitionLogoUrl", m.competitionLogoUrl ?: JSONObject.NULL)
            obj.put("isDemo", m.isDemo)
            obj.put("updatedAtMs", m.updatedAtMs)
            obj.put("startedAtMs", m.startedAtMs)

            val evArr = JSONArray()
            for (ev in m.timeline) {
                val evObj = JSONObject()
                evObj.put("id", ev.id)
                evObj.put("type", ev.type.name)
                evObj.put("side", ev.side.name)
                evObj.put("minuteDisplay", ev.minuteDisplay)
                evObj.put("description", ev.description)
                evObj.put("timestampMs", ev.timestampMs)
                evArr.put(evObj)
            }
            obj.put("timeline", evArr)
            arr.put(obj)
        }
        root.put("matches", arr)
        return root.toString()
    }

    fun deserializeFromJson(raw: String): Pair<List<LiveMatch>, String?> {
        val root = JSONObject(raw)
        val activeId = if (root.isNull("activeMatchId")) null else root.optString("activeMatchId").takeIf { it.isNotBlank() }
        val arr = root.optJSONArray("matches") ?: JSONArray()
        val list = ArrayList<LiveMatch>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val evArr = obj.optJSONArray("timeline") ?: JSONArray()
            val timeline = ArrayList<MatchEvent>(evArr.length())
            for (j in 0 until evArr.length()) {
                val evObj = evArr.optJSONObject(j) ?: continue
                timeline.add(
                    MatchEvent(
                        id = evObj.optString("id"),
                        type = runCatching { MatchEventType.valueOf(evObj.optString("type")) }
                            .getOrDefault(MatchEventType.SCORE_UPDATE),
                        side = runCatching { EventSide.valueOf(evObj.optString("side")) }
                            .getOrDefault(EventSide.NEUTRAL),
                        minuteDisplay = evObj.optString("minuteDisplay"),
                        description = evObj.optString("description"),
                        timestampMs = evObj.optLong("timestampMs")
                    )
                )
            }

            val lastGoalSide = if (obj.isNull("lastGoalSide")) null else runCatching {
                EventSide.valueOf(obj.optString("lastGoalSide"))
            }.getOrNull()
            val highlightSide = if (obj.isNull("goalHighlightSide")) null else runCatching {
                EventSide.valueOf(obj.optString("goalHighlightSide"))
            }.getOrNull()
            val fullTimeAt = if (obj.isNull("fullTimeReachedAtMs")) null else obj.optLong("fullTimeReachedAtMs")
            val homeRank = if (obj.isNull("homeRank")) null else obj.optInt("homeRank").takeIf { it > 0 }
            val awayRank = if (obj.isNull("awayRank")) null else obj.optInt("awayRank").takeIf { it > 0 }

            list.add(
                LiveMatch(
                    id = obj.optString("id"),
                    homeTeam = obj.optString("homeTeam"),
                    awayTeam = obj.optString("awayTeam"),
                    homeCode = obj.optString("homeCode"),
                    awayCode = obj.optString("awayCode"),
                    homeScore = obj.optInt("homeScore"),
                    awayScore = obj.optInt("awayScore"),
                    period = runCatching { MatchPeriod.valueOf(obj.optString("period")) }
                        .getOrDefault(MatchPeriod.FIRST_HALF),
                    anchorMinute = obj.optInt("anchorMinute", 1),
                    anchorAddedMinute = obj.optInt("anchorAddedMinute", 0),
                    anchorTimestampMs = obj.optLong("anchorTimestampMs"),
                    hasExplicitMinute = obj.optBoolean("hasExplicitMinute"),
                    timeline = timeline,
                    lastGoalSide = lastGoalSide,
                    goalHighlightSide = highlightSide,
                    goalHighlightUntilMs = obj.optLong("goalHighlightUntilMs", 0L),
                    fullTimeReachedAtMs = fullTimeAt,
                    homeColorHex = obj.optString("homeColorHex", "#38BDF8"),
                    awayColorHex = obj.optString("awayColorHex", "#F43F5E"),
                    competitionName = obj.optString("competitionName", ""),
                    matchdayOrRound = obj.optString("matchdayOrRound", ""),
                    competitionAccentHex = obj.optString("competitionAccentHex", "#38BDF8"),
                    homeRank = homeRank,
                    awayRank = awayRank,
                    isKnockout = obj.optBoolean("isKnockout", false),
                    scoreboardLeagueSlug = if (obj.isNull("scoreboardLeagueSlug")) null else obj.optString("scoreboardLeagueSlug").takeIf { it.isNotBlank() },
                    scoreboardEventId = if (obj.isNull("scoreboardEventId")) null else obj.optString("scoreboardEventId").takeIf { it.isNotBlank() },
                    competitionLogoUrl = if (obj.isNull("competitionLogoUrl")) null else obj.optString("competitionLogoUrl").takeIf { it.isNotBlank() },
                    isDemo = obj.optBoolean("isDemo", false),
                    updatedAtMs = obj.optLong("updatedAtMs"),
                    startedAtMs = obj.optLong("startedAtMs", obj.optLong("anchorTimestampMs"))
                )
            )
        }
        return list to activeId
    }

    fun buildPillEventAlert(
        eventType: MatchEventType,
        side: EventSide,
        homeColorHex: String,
        awayColorHex: String,
        addedMinutes: Int,
        goalDurationMs: Long,
        nowMs: Long
    ): PillEventAlert? {
        return when (eventType) {
            MatchEventType.GOAL -> PillEventAlert(
                type = MatchEventType.GOAL,
                side = side,
                label = "GOL!",
                colorHex = if (side == EventSide.AWAY) awayColorHex else homeColorHex,
                untilMs = nowMs + goalDurationMs.coerceAtLeast(1000L)
            )
            MatchEventType.YELLOW_CARD -> PillEventAlert(
                type = MatchEventType.YELLOW_CARD,
                side = side,
                label = "GIALLO",
                colorHex = "#FACC15",
                untilMs = nowMs + 4000L
            )
            MatchEventType.RED_CARD, MatchEventType.DOUBLE_YELLOW -> PillEventAlert(
                type = eventType,
                side = side,
                label = "ROSSO",
                colorHex = "#EF4444",
                untilMs = nowMs + 5000L
            )
            MatchEventType.SUBSTITUTION -> PillEventAlert(
                type = MatchEventType.SUBSTITUTION,
                side = side,
                label = "CAMBIO",
                colorHex = "#38BDF8",
                untilMs = nowMs + 4000L
            )
            MatchEventType.VAR_CHECK -> PillEventAlert(
                type = MatchEventType.VAR_CHECK,
                side = side,
                label = "VAR?",
                colorHex = "#A855F7",
                untilMs = nowMs + 5000L
            )
            MatchEventType.VAR_DISALLOWED -> PillEventAlert(
                type = MatchEventType.VAR_DISALLOWED,
                side = side,
                label = "VAR",
                colorHex = "#F97316",
                untilMs = nowMs + 5000L
            )
            MatchEventType.PENALTY_AWARDED -> PillEventAlert(
                type = MatchEventType.PENALTY_AWARDED,
                side = side,
                label = "RIGORE",
                colorHex = "#F59E0B",
                untilMs = nowMs + 5000L
            )
            MatchEventType.VAR_PENALTY -> PillEventAlert(
                type = MatchEventType.VAR_PENALTY,
                side = side,
                label = "RIG VAR",
                colorHex = "#EC4899",
                untilMs = nowMs + 5000L
            )
            MatchEventType.ADDED_TIME -> PillEventAlert(
                type = MatchEventType.ADDED_TIME,
                side = EventSide.NEUTRAL,
                label = "+${addedMinutes.coerceAtLeast(1)}'",
                colorHex = "#14B8A6",
                untilMs = nowMs + 4000L
            )
            MatchEventType.FULLTIME -> PillEventAlert(
                type = MatchEventType.FULLTIME,
                side = EventSide.NEUTRAL,
                label = "FT",
                colorHex = "#E2E8F0",
                untilMs = nowMs + 6000L
            )
            else -> null
        }
    }

    private fun containsCardOrFoulKeyword(raw: String): Boolean {
        if (raw.isBlank()) return false
        return Regex(
            """\b(?:ammonit[oa]|ammonizione|giallo|yellow|fallo|foul|espuls[oa]|espulsione|rosso|red\s+card|booked|sostituz\w*|cambio|substitution)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(raw)
    }

    private fun sanitizeGoalDescription(
        raw: String,
        homeTeam: String,
        awayTeam: String,
        side: EventSide
    ): String {
        val trimmed = raw.trim()
        val sideTeam = when (side) {
            EventSide.HOME -> homeTeam.trim()
            EventSide.AWAY -> awayTeam.trim()
            EventSide.NEUTRAL -> ""
        }
        if (trimmed.isBlank() || containsCardOrFoulKeyword(trimmed)) {
            return if (sideTeam.isNotBlank()) "Gol $sideTeam" else "Gol!"
        }
        return trimmed
    }
}
