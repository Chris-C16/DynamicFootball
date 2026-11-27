package com.livematch.island.engine

import android.content.Context
import com.livematch.island.AppPreferences
import com.livematch.island.crests.LeagueStandingsRepository
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.RawNotificationLogEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class SimulatorConfig(
    val homeTeam: String = "Inter",
    val awayTeam: String = "Milan",
    val competitionName: String = "Serie A",
    val matchdayOrRound: String = "Giornata 14",
    val homeRank: Int? = 1,
    val awayRank: Int? = 4
)

object MatchSimulator {

    private const val SECONDARY_HOME = "Real Madrid"
    private const val SECONDARY_AWAY = "Barcellona"

    fun simulateKickoff(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        simulateNotification(
            context = context,
            scope = scope,
            config = config,
            title = "${config.homeTeam} - ${config.awayTeam}",
            body = "1' Calcio d'inizio! (${config.competitionName} ${config.matchdayOrRound})"
        )
    }

    fun simulateGoalHome(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val nextH = (current?.homeScore ?: 0) + 1
        val nextA = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 68)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "GOL! $home $nextH - $nextA $away",
            body = "$min' Lautaro Martinez"
        )
    }

    fun simulateGoalAway(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val nextH = current?.homeScore ?: 0
        val nextA = (current?.awayScore ?: 0) + 1
        val min = currentMinuteOr(current, 74)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "GOL! $home $nextH - $nextA $away",
            body = "$min' Rafael Leao"
        )
    }

    fun simulateYellowCard(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 42)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🟨 $min' Ammonizione Barella ($home)"
        )
    }

    fun simulateRedCard(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 52)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🟥 $min' Espulsione Theo Hernandez ($away)"
        )
    }

    fun simulateSubstitution(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 1
        val min = currentMinuteOr(current, 64)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🔄 $min' Sostituzione Frattesi per Mkhitaryan ($home)"
        )
    }

    fun simulateVarDisallowed(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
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
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $newH - $newA $away",
            body = "❌ $min' Gol annullato (VAR)"
        )
    }

    fun simulateAdvanceMinutes(
        context: Context,
        scope: CoroutineScope,
        deltaMinutes: Int = 5,
        config: SimulatorConfig = SimulatorConfig()
    ) {
        val appCtx = context.applicationContext
        val current = matchingOrActive(config)
        if (current == null) {
            simulateKickoff(appCtx, scope, config)
            return
        }
        scope.launch(Dispatchers.IO) {
            MatchStateRepository.advanceMatchClockForSimulation(current.id, deltaMinutes)
            MatchIslandForegroundService.syncNow(
                context = appCtx,
                forceFloat = false,
                isCriticalEvent = true,
                forceNotify = true
            )
        }
    }

    fun simulateHalfTime(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "HT • Fine 1° tempo"
        )
    }

    fun simulateFullTime(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 2
        val a = current?.awayScore ?: 1
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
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
            config = SimulatorConfig(
                homeTeam = SECONDARY_HOME,
                awayTeam = SECONDARY_AWAY,
                competitionName = "La Liga",
                matchdayOrRound = "Giornata 15",
                homeRank = 2,
                awayRank = 1
            ),
            title = "GOL! $SECONDARY_HOME $h - $a $SECONDARY_AWAY",
            body = "$min' Bellingham"
        )
    }

    private fun matchingOrActive(config: SimulatorConfig): LiveMatch? {
        return MatchStateRepository.getActiveMatch()
            ?: MatchStateRepository.getSnapshotMatches().firstOrNull {
                it.homeTeam.equals(config.homeTeam, ignoreCase = true) &&
                    it.awayTeam.equals(config.awayTeam, ignoreCase = true)
            }
            ?: MatchStateRepository.getSnapshotMatches().firstOrNull()
    }

    private fun currentMinuteOr(match: LiveMatch?, fallback: Int): Int {
        if (match == null) return fallback
        val current = MatchClock.computeDisplay(match, System.currentTimeMillis()).minute
        return maxOf(current, fallback).coerceIn(1, 120)
    }

    private fun simulateNotification(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig,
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
                details = "Simulatore: ${config.competitionName} ${config.matchdayOrRound}",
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

                // Apply simulator competition, matchday & standings rank immediately
                val isKo = config.matchdayOrRound.contains("Ottavi", true) ||
                    config.matchdayOrRound.contains("Quarti", true) ||
                    config.matchdayOrRound.contains("Semifinale", true) ||
                    config.matchdayOrRound.contains("Finale", true)
                MatchStateRepository.updateMatchLeagueMetadata(
                    matchId = res.match.id,
                    competitionName = config.competitionName,
                    matchdayOrRound = config.matchdayOrRound,
                    competitionAccentHex = LeagueStandingsRepository.accentForCompetition(config.competitionName),
                    homeRank = config.homeRank,
                    awayRank = config.awayRank,
                    isKnockout = isKo
                )

                val espnEnrich = LeagueStandingsRepository.enrichMatchFromEspn(
                    context = appCtx,
                    homeTeam = u.homeTeam,
                    awayTeam = u.awayTeam,
                    preferredCompetition = config.competitionName
                )
                val hc = TeamCrestRepository.getOrFetchCrest(appCtx, u.homeTeam, espnEnrich?.homeLogoUrl)
                val ac = TeamCrestRepository.getOrFetchCrest(appCtx, u.awayTeam, espnEnrich?.awayLogoUrl)
                MatchStateRepository.updateTeamCrestColors(
                    matchId = res.match.id,
                    homeColorHex = hc.dominantColorHex,
                    awayColorHex = ac.dominantColorHex
                )
                if (espnEnrich != null) {
                    MatchStateRepository.updateMatchLeagueMetadata(
                        matchId = res.match.id,
                        competitionName = espnEnrich.competitionName,
                        matchdayOrRound = espnEnrich.matchdayOrRound.ifBlank { config.matchdayOrRound },
                        competitionAccentHex = espnEnrich.competitionAccentHex,
                        homeRank = espnEnrich.homeRank ?: config.homeRank,
                        awayRank = espnEnrich.awayRank ?: config.awayRank,
                        isKnockout = espnEnrich.isKnockout
                    )
                }
            }

            MatchIslandForegroundService.syncNow(
                context = appCtx,
                forceFloat = anyGoal || anyCritical,
                isCriticalEvent = anyCritical || anyGoal,
                forceNotify = true
            )
        }
    }
}
