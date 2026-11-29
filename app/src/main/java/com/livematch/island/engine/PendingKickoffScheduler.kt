package com.livematch.island.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.livematch.island.AppPreferences
import com.livematch.island.crests.LiveScoreboardClient
import com.livematch.island.crests.MatchAutoEnricher
import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.TeamIdentityHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves lineup fixtures independently of the notification-listener lifecycle, then retries ESPN
 * briefly around kickoff until its scoreboard reports the match live.
 */
object PendingKickoffScheduler {

    const val MAX_LOOKAHEAD_MS = 2L * 3600_000L
    const val KICKOFF_OFFSET_MS = 60_000L
    const val MIN_ALARM_DELAY_MS = 10_000L
    const val STALE_ENTRY_TTL_MS = 3L * 3600_000L
    const val ACTION_CHECK_KICKOFF = "com.livematch.island.action.CHECK_PENDING_KICKOFF"
    const val EXTRA_HOME_TEAM = "extra_home_team"
    const val EXTRA_AWAY_TEAM = "extra_away_team"
    const val EXTRA_ESPN_EVENT_ID = "extra_espn_event_id"
    const val EXTRA_LEAGUE_SLUG = "extra_league_slug"
    const val EXTRA_MATCH_KEY = "extra_match_key"
    const val EXTRA_ATTEMPT = "extra_attempt"
    private const val MAX_RETRY_ATTEMPTS = 24
    private const val RETRY_DELAY_MS = 30_000L

    private val scheduledAlarms = ConcurrentHashMap<String, Long>()
    private val inFlightLookups = ConcurrentHashMap.newKeySet<String>()
    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun buildMatchKey(homeTeam: String, awayTeam: String): String {
        return TeamIdentityHelper.buildMatchId(
            TeamAliasRegistry.resolveSearchAlias(homeTeam),
            TeamAliasRegistry.resolveSearchAlias(awayTeam),
            isDemo = false
        )
    }

    /**
     * Computes delay until kickoff + 60s when kickoff is within [-15m .. +2h] of [nowMs].
     * Returns null when the fixture is too far in the future or already too old.
     */
    fun computeScheduleDelayMs(kickoffAtMs: Long, nowMs: Long): Long? {
        val delta = kickoffAtMs - nowMs
        if (delta > MAX_LOOKAHEAD_MS || delta < -KICKOFF_OFFSET_MS * 10L) {
            return null
        }
        val windowStart = kickoffAtMs - KICKOFF_OFFSET_MS
        val windowEnd = kickoffAtMs + KICKOFF_OFFSET_MS * 10L
        val targetMs = when {
            nowMs < windowStart -> windowStart
            nowMs <= windowEnd -> nowMs + RETRY_DELAY_MS
            else -> return null
        }
        return (targetMs - nowMs).coerceAtLeast(MIN_ALARM_DELAY_MS)
    }

    internal fun tryClaimScheduleSlot(
        matchKey: String,
        triggerAtMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        pruneStaleEntries(nowMs)
        val existingTrigger = scheduledAlarms[matchKey]
        if (existingTrigger != null && (nowMs - existingTrigger) < STALE_ENTRY_TTL_MS) {
            return false
        }
        scheduledAlarms[matchKey] = triggerAtMs
        return true
    }

    internal fun clearSlot(matchKey: String) {
        scheduledAlarms.remove(matchKey)
    }

    internal fun pruneStaleEntries(nowMs: Long) {
        scheduledAlarms.entries.removeIf { (nowMs - it.value) >= STALE_ENTRY_TTL_MS }
    }

    fun scheduledCountForTests(): Int = scheduledAlarms.size

    fun resetForTests() {
        scheduledAlarms.clear()
        inFlightLookups.clear()
    }

    private fun isMatchAlreadyTracked(homeTeam: String, awayTeam: String): Boolean {
        val hSlug = TeamAliasRegistry.canonicalMatchSlug(homeTeam)
        val aSlug = TeamAliasRegistry.canonicalMatchSlug(awayTeam)
        return MatchStateRepository.getSnapshotMatches().any { m ->
            !m.isDemo &&
                TeamAliasRegistry.canonicalMatchSlug(m.homeTeam) == hSlug &&
                TeamAliasRegistry.canonicalMatchSlug(m.awayTeam) == aSlug
        }
    }

    fun schedulePendingKickoff(
        context: Context,
        homeTeam: String,
        awayTeam: String
    ) {
        val appCtx = context.applicationContext
        val matchKey = buildMatchKey(homeTeam, awayTeam)
        val nowMs = System.currentTimeMillis()
        pruneStaleEntries(nowMs)

        if (isMatchAlreadyTracked(homeTeam, awayTeam)) return
        if (scheduledAlarms.containsKey(matchKey)) return
        if (!inFlightLookups.add(matchKey)) return

        lookupScope.launch {
            try {
                if (isMatchAlreadyTracked(homeTeam, awayTeam)) return@launch
                val schedule = LiveScoreboardClient.findMatchScheduleForKickoff(homeTeam, awayTeam)
                if (schedule == null) {
                    if (tryClaimScheduleSlot(matchKey, nowMs + RETRY_DELAY_MS, nowMs)) {
                        armAlarm(
                            context = appCtx,
                            matchKey = matchKey,
                            homeTeam = homeTeam,
                            awayTeam = awayTeam,
                            espnEventId = "",
                            leagueSlug = "",
                            delayMs = RETRY_DELAY_MS,
                            attempt = 0
                        )
                    }
                    return@launch
                }

                val resolveNow = System.currentTimeMillis()
                if (schedule.isLiveNow && schedule.liveCandidate != null) {
                    val enriched = MatchAutoEnricher.enrichCandidateMetadata(appCtx, homeTeam, awayTeam)
                        ?: schedule.liveCandidate
                    MatchStateRepository.ingestEspnLiveCandidate(enriched, resolveNow)
                    MatchIslandForegroundService.syncNow(
                        context = appCtx,
                        forceFloat = false,
                        isCriticalEvent = true,
                        forceNotify = true
                    )
                    return@launch
                }

                val delayMs = computeScheduleDelayMs(schedule.kickoffAtMs, resolveNow)
                    ?: return@launch
                val triggerAtMs = resolveNow + delayMs
                if (!tryClaimScheduleSlot(matchKey, triggerAtMs, resolveNow)) return@launch

                armAlarm(
                    context = appCtx,
                    matchKey = matchKey,
                    homeTeam = homeTeam,
                    awayTeam = awayTeam,
                    espnEventId = schedule.espnEventId,
                    leagueSlug = schedule.leagueCode,
                    delayMs = delayMs,
                    attempt = 0
                )
            } finally {
                inFlightLookups.remove(matchKey)
            }
        }
    }

    internal fun armAlarm(
        context: Context,
        matchKey: String,
        homeTeam: String,
        awayTeam: String,
        espnEventId: String,
        leagueSlug: String,
        delayMs: Long,
        attempt: Int
    ) {
        val appCtx = context.applicationContext
        val alarmManager = appCtx.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(appCtx, PendingKickoffReceiver::class.java).apply {
            action = ACTION_CHECK_KICKOFF
            putExtra(EXTRA_MATCH_KEY, matchKey)
            putExtra(EXTRA_HOME_TEAM, homeTeam)
            putExtra(EXTRA_AWAY_TEAM, awayTeam)
            putExtra(EXTRA_ESPN_EVENT_ID, espnEventId)
            putExtra(EXTRA_LEAGUE_SLUG, leagueSlug)
            putExtra(EXTRA_ATTEMPT, attempt)
        }
        val reqCode = 61000 + (matchKey.hashCode() and 0x7FFF)
        val pending = PendingIntent.getBroadcast(
            appCtx,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerElapsedMs = SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(MIN_ALARM_DELAY_MS)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerElapsedMs,
                pending
            )
        }
    }

    internal suspend fun handleKickoffAlarm(context: Context, intent: Intent) {
        val appCtx = context.applicationContext
        AppPreferences.init(appCtx)
        MatchStateRepository.init(appCtx)

        val homeTeam = intent.getStringExtra(EXTRA_HOME_TEAM).orEmpty()
        val awayTeam = intent.getStringExtra(EXTRA_AWAY_TEAM).orEmpty()
        val eventId = intent.getStringExtra(EXTRA_ESPN_EVENT_ID).orEmpty()
        val leagueSlug = intent.getStringExtra(EXTRA_LEAGUE_SLUG).orEmpty()
        val matchKey = intent.getStringExtra(EXTRA_MATCH_KEY).orEmpty()
            .ifBlank { buildMatchKey(homeTeam, awayTeam) }
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)

        if (homeTeam.isBlank() || awayTeam.isBlank()) {
            clearSlot(matchKey)
            return
        }
        if (isMatchAlreadyTracked(homeTeam, awayTeam)) {
            clearSlot(matchKey)
            return
        }

        val scheduleFallback = if (eventId.isNotBlank()) {
            null
        } else {
            LiveScoreboardClient.findMatchScheduleForKickoff(homeTeam, awayTeam)
        }
        val liveCandidate = if (eventId.isNotBlank()) {
            LiveScoreboardClient.fetchSingleEventUpdate(leagueSlug.ifBlank { null }, eventId)
        } else {
            scheduleFallback?.liveCandidate
        }

        if (liveCandidate != null && liveCandidate.period != MatchPeriod.PRE_MATCH && liveCandidate.period != MatchPeriod.FULL_TIME) {
            val enriched = MatchAutoEnricher.enrichCandidateMetadata(appCtx, homeTeam, awayTeam)
                ?: liveCandidate
            MatchStateRepository.ingestEspnLiveCandidate(enriched, System.currentTimeMillis())
            MatchIslandForegroundService.syncNow(
                context = appCtx,
                forceFloat = false,
                isCriticalEvent = true,
                forceNotify = true
            )
            clearSlot(matchKey)
            return
        }

        if (attempt < MAX_RETRY_ATTEMPTS) {
            val scheduledDelay = scheduleFallback?.let {
                computeScheduleDelayMs(it.kickoffAtMs, System.currentTimeMillis())
            }
            armAlarm(
                context = appCtx,
                matchKey = matchKey,
                homeTeam = homeTeam,
                awayTeam = awayTeam,
                espnEventId = scheduleFallback?.espnEventId ?: eventId,
                leagueSlug = scheduleFallback?.leagueCode ?: leagueSlug,
                delayMs = scheduledDelay ?: RETRY_DELAY_MS,
                attempt = attempt + 1
            )
        } else {
            clearSlot(matchKey)
        }
    }
}

class PendingKickoffReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != PendingKickoffScheduler.ACTION_CHECK_KICKOFF) return
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                PendingKickoffScheduler.handleKickoffAlarm(context.applicationContext, intent)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
