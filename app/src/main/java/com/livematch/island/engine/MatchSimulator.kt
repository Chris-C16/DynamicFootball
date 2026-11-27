package com.livematch.island.engine

import android.content.Context
import com.livematch.island.AppPreferences
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.RawNotificationLogEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object MatchSimulator {

    private const val PRIMARY_HOME = "Inter"
    private const val PRIMARY_AWAY = "Milan"
    private const val SECONDARY_HOME = "Real Madrid"
    private const val SECONDARY_AWAY = "Barcellona"

    fun simulateKickoff(context: Context, scope: CoroutineScope) {
        simulateNotification(
            context = context,
            scope = scope,
            title = "$PRIMARY_HOME - $PRIMARY_AWAY",
            body = "1' Calcio d'inizio!"
        )
    }

    fun simulateGoalHome(context: Context, scope: CoroutineScope) {
        val current = activeOrPrimaryMatch()
        val home = current?.homeTeam ?: PRIMARY_HOME
        val away = current?.awayTeam ?: PRIMARY_AWAY
        val nextH = (current?.homeScore ?: 0) + 1
        val nextA = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 68)
        simulateNotification(
            context = context,
            scope = scope,
            title = "GOL! $home $nextH - $nextA $away",
            body = "$min' Lautaro Martinez"
        )
    }

    fun simulateGoalAway(context: Context, scope: CoroutineScope) {
        val current = activeOrPrimaryMatch()
        val home = current?.homeTeam ?: PRIMARY_HOME
        val away = current?.awayTeam ?: PRIMARY_AWAY
        val nextH = current?.homeScore ?: 0
        val nextA = (current?.awayScore ?: 0) + 1
        val min = currentMinuteOr(current, 74)
        simulateNotification(
            context = context,
            scope = scope,
            title = "GOL! $home $nextH - $nextA $away",
            body = "$min' Rafael Leao"
        )
    }

    fun simulateRedCard(context: Context, scope: CoroutineScope) {
        val current = activeOrPrimaryMatch()
        val home = current?.homeTeam ?: PRIMARY_HOME
        val away = current?.awayTeam ?: PRIMARY_AWAY
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 52)
        simulateNotification(
            context = context,
            scope = scope,
            title = "$home $h - $a $away",
            body = "🟥 $min' Espulsione Theo Hernandez ($away)"
        )
    }

    fun simulateVarDisallowed(context: Context, scope: CoroutineScope) {
        val current = activeOrPrimaryMatch()
        val home = current?.homeTeam ?: PRIMARY_HOME
        val away = current?.awayTeam ?: PRIMARY_AWAY
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val (newH, newA) = when {
            h > 0 && (current?.lastGoalSide?.name == "HOME" || a == 0) -> (h - 1) to a
            a > 0 -> h to (a - 1)
            else -> h to a
        }
        val min = currentMinuteOr(current, 76)
        simulateNotification(
            context = context,
            scope = scope,
            title = "$home $newH - $newA $away",
            body = "❌ $min' Gol annullato (VAR)"
        )
    }

    fun simulateHalfTime(context: Context, scope: CoroutineScope) {
        val current = activeOrPrimaryMatch()
        val home = current?.homeTeam ?: PRIMARY_HOME
        val away = current?.awayTeam ?: PRIMARY_AWAY
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        simulateNotification(
            context = context,
            scope = scope,
            title = "$home $h - $a $away",
            body = "HT • Fine 1° tempo"
        )
    }

    fun simulateFullTime(context: Context, scope: CoroutineScope) {
        val current = activeOrPrimaryMatch()
        val home = current?.homeTeam ?: PRIMARY_HOME
        val away = current?.awayTeam ?: PRIMARY_AWAY
        val h = current?.homeScore ?: 2
        val a = current?.awayScore ?: 1
        simulateNotification(
            context = context,
            scope = scope,
            title = "$home $h - $a $away",
            body = "FT • Fine partita"
        )
    }

    fun simulateSecondMatch(context: Context, scope: CoroutineScope) {
        val existing = MatchStateRepository.getSnapshotMatches().firstOrNull {
            it.homeTeam.equals(SECONDARY_HOME, ignoreCase = true)
        }
        val h = if (existing == null) 1 else existing.homeScore + 1
        val a = existing?.awayScore ?: 1
        val min = if (existing == null) 39 else currentMinuteOr(existing, 63)
        simulateNotification(
            context = context,
            scope = scope,
            title = "GOL! $SECONDARY_HOME $h - $a $SECONDARY_AWAY",
            body = "$min' Bellingham"
        )
    }

    private fun activeOrPrimaryMatch(): LiveMatch? {
        return MatchStateRepository.getActiveMatch()
            ?: MatchStateRepository.getSnapshotMatches().firstOrNull()
    }

    private fun currentMinuteOr(match: LiveMatch?, fallback: Int): Int {
        if (match == null) return fallback
        val current = MatchClock.computeDisplay(match, System.currentTimeMillis()).minute
        return maxOf(current, fallback).coerceIn(1, 90)
    }

    private fun simulateNotification(
        context: Context,
        scope: CoroutineScope,
        title: String,
        body: String
    ) {
        val appCtx = context.applicationContext
        AppPreferences.init(appCtx)
        MatchStateRepository.init(appCtx)

        val nowMs = System.currentTimeMillis()
        val parsed = DirettaNotificationParser.parseNotification(
            title = title,
            bigText = body,
            text = body,
            existingMatches = MatchStateRepository.getSnapshotMatches()
        )
        val outcome = parsed.joinToString(" | ") { u ->
            "${u.eventType.name} ${u.homeTeam} ${u.homeScore}-${u.awayScore} ${u.awayTeam} (${u.scorerOrDetail})"
        }.ifBlank { "Simulazione non valida" }

        MatchStateRepository.recordRawNotificationLog(
            RawNotificationLogEntry(
                timestampMs = nowMs,
                packageName = "eu.livesport.Diretta_com (Simulatore)",
                title = title,
                text = body,
                details = "Simulazione manuale",
                parseOutcome = outcome
            )
        )

        val highlightDurationMs = AppPreferences.goalHighlightSeconds.value * 1000L
        var anyGoal = false
        var anyCritical = false

        scope.launch(Dispatchers.IO) {
            for (u in parsed) {
                val res = MatchStateRepository.ingestParsedUpdate(
                    parsed = u,
                    nowMs = nowMs,
                    goalHighlightDurationMs = highlightDurationMs
                )
                if (res.goalHighlightTriggered) anyGoal = true
                if (res.isCriticalEvent) anyCritical = true

                val hc = TeamCrestRepository.getOrFetchCrest(appCtx, u.homeTeam)
                val ac = TeamCrestRepository.getOrFetchCrest(appCtx, u.awayTeam)
                MatchStateRepository.updateTeamCrestColors(
                    matchId = res.match.id,
                    homeColorHex = hc.dominantColorHex,
                    awayColorHex = ac.dominantColorHex
                )
            }

            MatchIslandForegroundService.syncNow(
                context = appCtx,
                forceFloat = anyGoal,
                isCriticalEvent = anyCritical,
                forceNotify = true
            )
        }
    }
}
