package com.livematch.island.engine

import android.content.Context
import com.livematch.island.AppPreferences
import com.livematch.island.crests.LeagueStandingsRepository
import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.RawNotificationLogEntry
import com.livematch.island.model.TeamIdentityHelper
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

    private val clubPlayers: Map<String, List<String>> = mapOf(
        "inter milan" to listOf("Lautaro Martinez", "Barella", "Bastoni", "Thuram", "Frattesi", "Mkhitaryan"),
        "ac milan" to listOf("Rafael Leao", "Pulisic", "Theo Hernandez", "Reijnders", "Fofana", "Chukwueze"),
        "ssc napoli" to listOf("Lukaku", "Kvaratskhelia", "Di Lorenzo", "McTominay", "Lobotka", "Politano"),
        "juventus" to listOf("Vlahovic", "Yildiz", "Bremer", "Koopmeiners", "Locatelli", "Conceicao"),
        "as roma" to listOf("Dybala", "Dovbyk", "Pellegrini", "Mancini", "Kone", "El Shaarawy"),
        "ss lazio" to listOf("Zaccagni", "Castellanos", "Rovella", "Guendouzi", "Romagnoli", "Isaksen"),
        "atalanta" to listOf("Lookman", "Retegui", "De Ketelaere", "Ederson", "De Roon", "Zappacosta"),
        "acf fiorentina" to listOf("Kean", "Gudmundsson", "Beltran", "Dodo", "Cataldi", "Colpani"),
        "bologna" to listOf("Orsolini", "Castro", "Ferguson", "Ndoye", "Beukema", "Freuler"),
        "torino" to listOf("Zapata", "Adams", "Ricci", "Vlasic", "Bellanova", "Coco"),
        "real madrid" to listOf("Bellingham", "Vinicius Jr", "Mbappe", "Valverde", "Rudiger", "Rodrygo"),
        "barcelona" to listOf("Pedri", "Lamine Yamal", "Lewandowski", "Raphinha", "Araujo", "Gavi"),
        "atletico madrid" to listOf("Griezmann", "Alvarez", "De Paul", "Gimenez", "Llorente", "Koke"),
        "liverpool" to listOf("Salah", "Luis Diaz", "Van Dijk", "Mac Allister", "Szoboszlai", "Nunez"),
        "arsenal" to listOf("Saka", "Odegaard", "Saliba", "Declan Rice", "Havertz", "Martinelli"),
        "chelsea" to listOf("Palmer", "Jackson", "Enzo Fernandez", "Caicedo", "James", "Neto"),
        "manchester city" to listOf("Haaland", "Foden", "De Bruyne", "Rodri", "Bernardo Silva", "Doku"),
        "manchester united" to listOf("Bruno Fernandes", "Rashford", "Hojlund", "Mainoo", "Martinez", "Garnacho"),
        "bayern munich" to listOf("Kane", "Musiala", "Kimmich", "Sane", "Upamecano", "Olise"),
        "paris saint germain" to listOf("Dembele", "Barcola", "Vitinha", "Hakimi", "Marquinhos", "Kolo Muani")
    )

    private fun pickPlayer(teamName: String, index: Int): String {
        val canonical = TeamAliasRegistry.resolveSearchAlias(teamName).lowercase()
        val slugKey = canonical.replace("-", " ").trim()
        val roster = clubPlayers[slugKey] ?: clubPlayers.entries.firstOrNull { (k, _) ->
            slugKey.contains(k) || k.contains(slugKey)
        }?.value
        if (roster != null && roster.isNotEmpty()) {
            return roster[index.mod(roster.size)]
        }
        val code = TeamIdentityHelper.generateTeamCode(teamName)
        return "Giocatore $code"
    }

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
        val scorer = pickPlayer(home, nextH - 1)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "GOL! $home $nextH - $nextA $away",
            body = "$min' $scorer",
            sideTag = "CASA"
        )
    }

    fun simulateGoalAway(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val nextH = current?.homeScore ?: 0
        val nextA = (current?.awayScore ?: 0) + 1
        val min = currentMinuteOr(current, 74)
        val scorer = pickPlayer(away, nextA - 1)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "GOL! $home $nextH - $nextA $away",
            body = "$min' $scorer",
            sideTag = "OSPITE"
        )
    }

    fun simulateYellowCard(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 42)
        val isHome = when (targetSide) {
            EventSide.HOME -> true
            EventSide.AWAY -> false
            else -> nextYellowHome.also { nextYellowHome = !it }
        }
        val team = if (isHome) home else away
        val player = pickPlayer(team, 1)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🟨 $min' Ammonizione $player ($team)",
            sideTag = if (isHome) "CASA" else "OSPITE"
        )
    }

    fun simulateRedCard(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val min = currentMinuteOr(current, 52)
        val isHome = when (targetSide) {
            EventSide.HOME -> true
            EventSide.AWAY -> false
            else -> nextRedHome.also { nextRedHome = !it }
        }
        val team = if (isHome) home else away
        val player = pickPlayer(team, 2)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🟥 $min' Espulsione $player ($team)",
            sideTag = if (isHome) "CASA" else "OSPITE"
        )
    }

    fun simulateSubstitution(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 1
        val min = currentMinuteOr(current, 64)
        val isHome = when (targetSide) {
            EventSide.HOME -> true
            EventSide.AWAY -> false
            else -> nextSubHome.also { nextSubHome = !it }
        }
        val team = if (isHome) home else away
        val pIn = pickPlayer(team, 4)
        val pOut = pickPlayer(team, 5)
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🔄 $min' Sostituzione $pIn per $pOut ($team)",
            sideTag = if (isHome) "CASA" else "OSPITE"
        )
    }

    fun simulateVarCheck(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 1
        val min = currentMinuteOr(current, 69)
        val (body, tag) = when (targetSide) {
            EventSide.HOME -> "🟣 $min' Controllo VAR ($home)" to "CASA"
            EventSide.AWAY -> "🟣 $min' Controllo VAR ($away)" to "OSPITE"
            EventSide.NEUTRAL -> "🟣 $min' Controllo VAR" to "NEUTRAL"
        }
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = body,
            sideTag = tag
        )
    }

    fun simulateVarDisallowed(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 0
        val effectiveSide = targetSide ?: when (nextVarStep.also { nextVarStep = (it + 1) % 3 }) {
            0 -> EventSide.HOME
            1 -> EventSide.AWAY
            else -> EventSide.NEUTRAL
        }
        val min = currentMinuteOr(current, 76)
        val (newH, newA, body, sideTag) = when (effectiveSide) {
            EventSide.HOME -> {
                val adjH = if (h > 0) h - 1 else h
                Quadruple(adjH, a, "❌ $min' Gol annullato VAR ($home)", "CASA")
            }
            EventSide.AWAY -> {
                val adjA = if (a > 0) a - 1 else a
                Quadruple(h, adjA, "❌ $min' Gol annullato VAR ($away)", "OSPITE")
            }
            EventSide.NEUTRAL -> {
                Quadruple(h, a, "❌ $min' Gol annullato (VAR)", "NEUTRAL")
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

    fun simulatePenaltyAwarded(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 1
        val min = currentMinuteOr(current, 72)
        val team = if (targetSide == EventSide.AWAY) away else home
        val sideTag = if (targetSide == EventSide.AWAY) "OSPITE" else "CASA"
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🎯 $min' Calcio di rigore per $team",
            sideTag = sideTag
        )
    }

    fun simulateVarPenalty(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val home = current?.homeTeam ?: config.homeTeam
        val away = current?.awayTeam ?: config.awayTeam
        val h = current?.homeScore ?: 1
        val a = current?.awayScore ?: 1
        val min = currentMinuteOr(current, 73)
        val team = if (targetSide == EventSide.AWAY) away else home
        val sideTag = if (targetSide == EventSide.AWAY) "OSPITE" else "CASA"
        simulateNotification(
            context = context,
            scope = scope,
            config = config.copy(homeTeam = home, awayTeam = away),
            title = "$home $h - $a $away",
            body = "🩷 $min' Rigore confermato dal VAR ($team)",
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
