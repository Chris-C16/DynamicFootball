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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

    @Volatile
    private var nextYellowHome = true

    @Volatile
    private var nextRedHome = false

    @Volatile
    private var nextSubHome = true

    @Volatile
    private var nextVarStep = 0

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
        val isHome = nextYellowHome
        nextYellowHome = !isHome
        val body = if (isHome) {
            "🟨 $min' Ammonizione Barella ($home)"
        } else {
            "🟨 $min' Ammonizione Tomori ($away)"
        }
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = body,
            sideTag = if (isHome) "CASA" else "OSPITE"
        )
    }

    fun simulateRedCard(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 52)
        val isHome = nextRedHome
        nextRedHome = !isHome
        val body = if (isHome) {
            "🟥 $min' Espulsione Bastoni ($home)"
        } else {
            "🟥 $min' Espulsione Theo Hernandez ($away)"
        }
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = body,
            sideTag = if (isHome) "CASA" else "OSPITE"
        )
    }

    fun simulateSubstitution(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 1
        val min = currentMinuteOr(current, 64)
        val isHome = nextSubHome
        nextSubHome = !isHome
        val body = if (isHome) {
            "🔄 $min' Sostituzione Frattesi per Mkhitaryan ($home)"
        } else {
            "🔄 $min' Sostituzione Pulisic per Chukwueze ($away)"
        }
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = body,
            sideTag = if (isHome) "CASA" else "OSPITE"
        )
    }

    fun simulateVarDisallowed(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val step = nextVarStep % 3
        nextVarStep = (step + 1) % 3
        val (newH, newA, body, sideTag) = when (step) {
            0 -> {
                val adjH = if (h > 0 && a == 0) h - 1 else if (h > 0 && current?.lastGoalSide?.name == "HOME") h - 1 else h
                Quadruple(adjH, a, "❌ ${currentMinuteOr(current, 76)}' Gol annullato VAR ($home)", "CASA")
            }
            1 -> {
                val adjA = if (a > 0) a - 1 else a
                Quadruple(h, adjA, "❌ ${currentMinuteOr(current, 76)}' Gol annullato VAR ($away)", "OSPITE")
            }
            else -> {
                Quadruple(h, a, "❌ ${currentMinuteOr(current, 76)}' Gol annullato (VAR)", "NEUTRAL")
            }
        }
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $newH - $newA $away",
            body = body,
            sideTag = sideTag
        )
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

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
        MatchStateRepository.advanceMatchClockForSimulation(current.id, deltaMinutes)
        MatchIslandForegroundService.syncNow(
            context = appCtx,
            forceFloat = true,
            isCriticalEvent = true,
            forceNotify = true
        )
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
            it.isDemo && it.homeTeam.equals(SECONDARY_HOME, ignoreCase = true)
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
        return MatchStateRepository.getActiveMatch()?.takeIf { it.isDemo }
            ?: MatchStateRepository.getSnapshotMatches().firstOrNull {
                it.isDemo &&
                    it.homeTeam.equals(config.homeTeam, ignoreCase = true) &&
                    it.awayTeam.equals(config.awayTeam, ignoreCase = true)
            }
            ?: MatchStateRepository.getSnapshotMatches().firstOrNull { it.isDemo }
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
        body: String,
        sideTag: String = ""
    ) {
        val appCtx = context.applicationContext
        AppPreferences.init(appCtx)
        MatchStateRepository.init(appCtx)

        val nowMs = System.currentTimeMillis()
        val demoMatches = MatchStateRepository.getSnapshotMatches().filter { it.isDemo }
        val parsed = DirettaNotificationParser.parseNotification(
            title = title,
            bigText = body,
            text = body,
            existingMatches = demoMatches
        )
        val outcome = parsed.joinToString(" | ") { u ->
            "${u.eventType.name} [${u.eventSide.name}] ${u.homeTeam} ${u.homeScore}-${u.awayScore} ${u.awayTeam} (${u.scorerOrDetail})"
        }.ifBlank { "Simulazione non valida" }

        val sideInfo = sideTag.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
        MatchStateRepository.recordRawNotificationLog(
            RawNotificationLogEntry(
                timestampMs = nowMs,
                packageName = "eu.livesport.Diretta_com (Simulatore)",
                title = title,
                text = body,
                details = "Simulatore: ${config.competitionName} ${config.matchdayOrRound}$sideInfo",
                parseOutcome = outcome
            )
        )

        if (parsed.isEmpty()) return

        val highlightDurationMs = AppPreferences.goalHighlightSeconds.value * 1000L
        var anyAlert = false
        var anyCritical = false
        val ingestedMatches = mutableListOf<LiveMatch>()

        val isKo = config.matchdayOrRound.contains("Ottavi", true) ||
            config.matchdayOrRound.contains("Quarti", true) ||
            config.matchdayOrRound.contains("Semifinale", true) ||
            config.matchdayOrRound.contains("Finale", true)

        for (u in parsed) {
            val res = MatchStateRepository.ingestParsedUpdate(
                parsed = u,
                nowMs = nowMs,
                goalHighlightDurationMs = highlightDurationMs,
                isDemo = true
            )
            if (res.goalHighlightTriggered || res.match.isAnyAlertActive(nowMs)) anyAlert = true
            if (res.isCriticalEvent) anyCritical = true

            // Keep Simulator catalog metadata consistent (never overwrite from external API)
            MatchStateRepository.updateMatchLeagueMetadata(
                matchId = res.match.id,
                competitionName = config.competitionName,
                matchdayOrRound = config.matchdayOrRound,
                competitionAccentHex = LeagueStandingsRepository.accentForCompetition(config.competitionName),
                homeRank = config.homeRank,
                awayRank = config.awayRank,
                isKnockout = isKo
            )
            ingestedMatches += res.match
        }

        // Instant start (< 50ms) with cached/vector crests before any background download
        MatchIslandForegroundService.syncNow(
            context = appCtx,
            forceFloat = anyAlert || anyCritical,
            isCriticalEvent = anyCritical || anyAlert,
            forceNotify = true
        )

        scope.launch(Dispatchers.IO) {
            for (match in ingestedMatches) {
                val (hc, ac) = coroutineScope {
                    val hDef = async { TeamCrestRepository.getOrFetchCrest(appCtx, match.homeTeam) }
                    val aDef = async { TeamCrestRepository.getOrFetchCrest(appCtx, match.awayTeam) }
                    hDef.await() to aDef.await()
                }
                MatchStateRepository.updateTeamCrestColors(
                    matchId = match.id,
                    homeColorHex = hc.dominantColorHex,
                    awayColorHex = ac.dominantColorHex
                )
                if (!hc.isFallbackShield || !ac.isFallbackShield) {
                    MatchIslandForegroundService.syncNow(
                        context = appCtx,
                        forceFloat = false,
                        isCriticalEvent = false,
                        forceNotify = true
                    )
                }
            }
        }
    }
}
