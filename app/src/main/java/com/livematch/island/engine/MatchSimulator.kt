package com.livematch.island.engine

import android.content.Context
import com.livematch.island.AppPreferences
import com.livematch.island.crests.LeagueLogoRepository
import com.livematch.island.crests.LeagueStandingsRepository
import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.RawNotificationLogEntry
import com.livematch.island.model.TeamIdentityHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

data class SimulatorConfig(
    val homeTeam: String = "Inter",
    val awayTeam: String = "Milan",
    val competitionName: String = "Serie A",
    val matchdayOrRound: String = "Giornata 14",
    val homeRank: Int? = 1,
    val awayRank: Int? = 4,
    val leagueSlug: String = MatchSimulator.resolveLeagueSlug(competitionName)
)

data class SimulatedPayload(
    val title: String,
    val body: String,
    val sideTag: String = ""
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

    fun resolveLeagueSlug(competitionName: String): String {
        val c = competitionName.lowercase(Locale.ROOT)
        return when {
            c.contains("serie a") -> "ita.1"
            c.contains("serie b") -> "ita.2"
            c.contains("coppa italia") -> "ita.coppa_italia"
            c.contains("supercoppa") -> "ita.super_cup"
            c.contains("champions") -> "uefa.champions"
            c.contains("europa league") -> "uefa.europa"
            c.contains("conference") -> "uefa.europa.conf"
            c.contains("la liga") || c.contains("laliga") -> "esp.1"
            c.contains("copa del rey") -> "esp.copa_del_rey"
            c.contains("premier") -> "eng.1"
            c.contains("fa cup") -> "eng.fa"
            c.contains("bundesliga") -> "ger.1"
            c.contains("ligue 1") -> "fra.1"
            else -> "ita.1"
        }
    }

    private fun pickPlayer(teamName: String, index: Int): String {
        val canonical = TeamAliasRegistry.resolveSearchAlias(teamName).lowercase(Locale.ROOT)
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

    internal fun nextSimulatedMinute(
        match: LiveMatch?,
        fallback: Int,
        stepMinutes: Int = 2,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        if (match == null) return fallback.coerceIn(1, 120)
        val display = MatchClock.computeDisplay(match, nowMs)
        val base = when (match.period) {
            MatchPeriod.HALF_TIME -> 46
            MatchPeriod.PRE_MATCH -> 1
            else -> maxOf(display.minute, match.anchorMinute, 1)
        }
        return (base + stepMinutes).coerceIn(1, 120)
    }

    internal fun buildEventPayload(
        eventType: MatchEventType,
        current: LiveMatch?,
        config: SimulatorConfig,
        targetSide: EventSide = EventSide.HOME,
        nowMs: Long = System.currentTimeMillis()
    ): SimulatedPayload {
        val home = if (eventType == MatchEventType.KICKOFF) config.homeTeam else (current?.homeTeam ?: config.homeTeam)
        val away = if (eventType == MatchEventType.KICKOFF) config.awayTeam else (current?.awayTeam ?: config.awayTeam)
        val h = current?.homeScore ?: 0
        val a = current?.awayScore ?: 0
        val effectiveSide = if (targetSide == EventSide.AWAY) EventSide.AWAY else EventSide.HOME
        val sideTeam = if (effectiveSide == EventSide.AWAY) away else home
        val sideTag = if (effectiveSide == EventSide.AWAY) "OSPITE" else "CASA"

        return when (eventType) {
            MatchEventType.KICKOFF -> SimulatedPayload(
                title = "${config.homeTeam} - ${config.awayTeam}",
                body = "1' Calcio d'inizio! (${config.competitionName} ${config.matchdayOrRound})"
            )

            MatchEventType.GOAL -> {
                val nextH = if (effectiveSide == EventSide.HOME) h + 1 else h
                val nextA = if (effectiveSide == EventSide.AWAY) a + 1 else a
                val min = nextSimulatedMinute(current, if (effectiveSide == EventSide.HOME) 24 else 38, nowMs = nowMs)
                val scorerIdx = if (effectiveSide == EventSide.HOME) (nextH - 1).coerceAtLeast(0) else (nextA - 1).coerceAtLeast(0)
                val scorer = pickPlayer(sideTeam, scorerIdx)
                SimulatedPayload(
                    title = "GOL! $home $nextH - $nextA $away",
                    body = "$min' $scorer ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.PENALTY_AWARDED -> {
                val min = nextSimulatedMinute(current, 58, nowMs = nowMs)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "🎯 $min' Calcio di rigore per $sideTeam",
                    sideTag = sideTag
                )
            }

            MatchEventType.PENALTY_SCORED -> {
                val nextH = if (effectiveSide == EventSide.HOME) h + 1 else h
                val nextA = if (effectiveSide == EventSide.AWAY) a + 1 else a
                val min = nextSimulatedMinute(current, 60, nowMs = nowMs)
                val scorerIdx = if (effectiveSide == EventSide.HOME) (nextH - 1).coerceAtLeast(0) else (nextA - 1).coerceAtLeast(0)
                val scorer = pickPlayer(sideTeam, scorerIdx)
                SimulatedPayload(
                    title = "$home $nextH - $nextA $away",
                    body = "$min' Rigore segnato $scorer ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.PENALTY_MISSED -> {
                val min = nextSimulatedMinute(current, 62, nowMs = nowMs)
                val player = pickPlayer(sideTeam, 0)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "❌ $min' Rigore sbagliato $player ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.YELLOW_CARD -> {
                val min = nextSimulatedMinute(current, 34, nowMs = nowMs)
                val player = pickPlayer(sideTeam, 1)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "🟨 $min' Ammonizione $player ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.DOUBLE_YELLOW -> {
                val min = nextSimulatedMinute(current, 66, nowMs = nowMs)
                val player = pickPlayer(sideTeam, 1)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "🟨🟥 $min' Doppio giallo $player ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.RED_CARD -> {
                val min = nextSimulatedMinute(current, 52, nowMs = nowMs)
                val player = pickPlayer(sideTeam, 2)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "🟥 $min' Espulsione $player ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.SUBSTITUTION -> {
                val min = nextSimulatedMinute(current, 64, nowMs = nowMs)
                val pIn = pickPlayer(sideTeam, 4)
                val pOut = pickPlayer(sideTeam, 5)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "🔄 $min' Sostituzione $pIn per $pOut ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.VAR_CHECK -> {
                val min = nextSimulatedMinute(current, 69, nowMs = nowMs)
                val (body, tag) = when (targetSide) {
                    EventSide.HOME -> "🟣 $min' Controllo VAR ($home)" to "CASA"
                    EventSide.AWAY -> "🟣 $min' Controllo VAR ($away)" to "OSPITE"
                    EventSide.NEUTRAL -> "🟣 $min' Controllo VAR" to "NEUTRAL"
                }
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = body,
                    sideTag = tag
                )
            }

            MatchEventType.VAR_DISALLOWED -> {
                val min = nextSimulatedMinute(current, 76, nowMs = nowMs)
                when (targetSide) {
                    EventSide.HOME -> {
                        val adjH = if (h > 0) h - 1 else h
                        SimulatedPayload("$home $adjH - $a $away", "❌ $min' Gol annullato VAR ($home)", "CASA")
                    }
                    EventSide.AWAY -> {
                        val adjA = if (a > 0) a - 1 else a
                        SimulatedPayload("$home $h - $adjA $away", "❌ $min' Gol annullato VAR ($away)", "OSPITE")
                    }
                    EventSide.NEUTRAL -> {
                        SimulatedPayload("$home $h - $a $away", "❌ $min' Gol annullato (VAR)", "NEUTRAL")
                    }
                }
            }

            MatchEventType.VAR_PENALTY -> {
                val min = nextSimulatedMinute(current, 73, nowMs = nowMs)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "🩷 $min' Rigore confermato dal VAR ($sideTeam)",
                    sideTag = sideTag
                )
            }

            MatchEventType.HALFTIME -> SimulatedPayload(
                title = "$home $h - $a $away",
                body = "HT • Fine 1° tempo"
            )

            MatchEventType.SECOND_HALF -> SimulatedPayload(
                title = "$home $h - $a $away",
                body = "46' Inizio 2° tempo"
            )

            MatchEventType.FULLTIME -> SimulatedPayload(
                title = "$home $h - $a $away",
                body = "FT • Fine partita"
            )

            else -> {
                val min = nextSimulatedMinute(current, 45, nowMs = nowMs)
                SimulatedPayload(
                    title = "$home $h - $a $away",
                    body = "⏱️ $min' +5 minuti di recupero"
                )
            }
        }
    }

    internal fun ingestSimulatedPayload(
        payload: SimulatedPayload,
        config: SimulatorConfig,
        nowMs: Long = System.currentTimeMillis(),
        goalHighlightDurationMs: Long = 6000L
    ): List<IngestResult> {
        val demoMatches = MatchStateRepository.getSnapshotMatches().filter { it.isDemo }
        val parsed = DirettaNotificationParser.parseNotification(
            title = payload.title,
            bigText = payload.body,
            text = payload.body,
            existingMatches = demoMatches
        )
        val outcome = parsed.joinToString(" | ") { u ->
            "${u.eventType.name} [${u.eventSide.name}] ${u.homeTeam} ${u.homeScore}-${u.awayScore} ${u.awayTeam} (${u.scorerOrDetail})"
        }.ifBlank { "Simulazione non valida" }

        val sideInfo = payload.sideTag.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
        MatchStateRepository.recordRawNotificationLog(
            RawNotificationLogEntry(
                timestampMs = nowMs,
                packageName = "eu.livesport.Diretta_com (Simulatore)",
                title = payload.title,
                text = payload.body,
                details = "Simulatore: ${config.competitionName} ${config.matchdayOrRound}$sideInfo",
                parseOutcome = outcome
            )
        )

        if (parsed.isEmpty()) return emptyList()

        val isKo = config.matchdayOrRound.contains("Ottavi", true) ||
            config.matchdayOrRound.contains("Quarti", true) ||
            config.matchdayOrRound.contains("Semifinale", true) ||
            config.matchdayOrRound.contains("Finale", true)
        val effectiveSlug = config.leagueSlug.ifBlank { resolveLeagueSlug(config.competitionName) }

        val results = ArrayList<IngestResult>(parsed.size)
        for (u in parsed) {
            val res = MatchStateRepository.ingestParsedUpdate(
                parsed = u,
                nowMs = nowMs,
                goalHighlightDurationMs = goalHighlightDurationMs,
                isDemo = true
            )
            MatchStateRepository.updateMatchLeagueMetadata(
                matchId = res.match.id,
                competitionName = config.competitionName,
                matchdayOrRound = config.matchdayOrRound,
                competitionAccentHex = LeagueStandingsRepository.accentForCompetition(config.competitionName),
                homeRank = if (isKo) null else config.homeRank,
                awayRank = if (isKo) null else config.awayRank,
                isKnockout = isKo,
                scoreboardLeagueSlug = effectiveSlug
            )
            val refreshed = MatchStateRepository.getSnapshotMatches().firstOrNull { it.id == res.match.id } ?: res.match
            results += res.copy(match = refreshed)
        }
        return results
    }

    fun simulateKickoff(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val payload = buildEventPayload(MatchEventType.KICKOFF, null, config)
        simulateNotification(context, scope, config, payload)
    }

    fun simulateGoalHome(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.GOAL, current, effectiveConfig, EventSide.HOME)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateGoalAway(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.GOAL, current, effectiveConfig, EventSide.AWAY)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulatePenaltyAwarded(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.PENALTY_AWARDED, current, effectiveConfig, targetSide)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulatePenaltyScored(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.PENALTY_SCORED, current, effectiveConfig, targetSide)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulatePenaltyMissed(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.PENALTY_MISSED, current, effectiveConfig, targetSide)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateYellowCard(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val side = targetSide ?: if (nextYellowHome.also { nextYellowHome = !it }) EventSide.HOME else EventSide.AWAY
        val payload = buildEventPayload(MatchEventType.YELLOW_CARD, current, effectiveConfig, side)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateDoubleYellow(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.DOUBLE_YELLOW, current, effectiveConfig, targetSide)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateRedCard(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val side = targetSide ?: if (nextRedHome.also { nextRedHome = !it }) EventSide.HOME else EventSide.AWAY
        val payload = buildEventPayload(MatchEventType.RED_CARD, current, effectiveConfig, side)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateSubstitution(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val side = targetSide ?: if (nextSubHome.also { nextSubHome = !it }) EventSide.HOME else EventSide.AWAY
        val payload = buildEventPayload(MatchEventType.SUBSTITUTION, current, effectiveConfig, side)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateVarCheck(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.VAR_CHECK, current, effectiveConfig, targetSide)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateVarDisallowed(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide? = null
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val effectiveSide = targetSide ?: when (nextVarStep.also { nextVarStep = (it + 1) % 3 }) {
            0 -> EventSide.HOME
            1 -> EventSide.AWAY
            else -> EventSide.NEUTRAL
        }
        val payload = buildEventPayload(MatchEventType.VAR_DISALLOWED, current, effectiveConfig, effectiveSide)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateVarPenalty(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig = SimulatorConfig(),
        targetSide: EventSide = EventSide.HOME
    ) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.VAR_PENALTY, current, effectiveConfig, targetSide)
        simulateNotification(context, scope, effectiveConfig, payload)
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
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.HALFTIME, current, effectiveConfig)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateSecondHalf(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.SECOND_HALF, current, effectiveConfig)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateFullTime(context: Context, scope: CoroutineScope, config: SimulatorConfig = SimulatorConfig()) {
        val current = matchingOrActive(config)
        val effectiveConfig = resolvedConfig(current, config)
        val payload = buildEventPayload(MatchEventType.FULLTIME, current, effectiveConfig)
        simulateNotification(context, scope, effectiveConfig, payload)
    }

    fun simulateSecondMatch(context: Context, scope: CoroutineScope) {
        val existing = MatchStateRepository.getSnapshotMatches().firstOrNull {
            it.isDemo && it.homeTeam.equals(SECONDARY_HOME, ignoreCase = true)
        }
        val secondaryConfig = SimulatorConfig(
            homeTeam = SECONDARY_HOME,
            awayTeam = SECONDARY_AWAY,
            competitionName = "La Liga",
            matchdayOrRound = "Giornata 15",
            homeRank = 2,
            awayRank = 1,
            leagueSlug = "esp.1"
        )
        val payload = buildEventPayload(MatchEventType.GOAL, existing, secondaryConfig, EventSide.HOME)
        simulateNotification(context, scope, secondaryConfig, payload)
    }

    private fun resolvedConfig(current: LiveMatch?, fallback: SimulatorConfig): SimulatorConfig {
        if (current == null) return fallback
        val sameTeams = current.homeTeam.equals(fallback.homeTeam, ignoreCase = true) &&
            current.awayTeam.equals(fallback.awayTeam, ignoreCase = true)
        return if (sameTeams) {
            fallback
        } else {
            val comp = current.competitionName.ifBlank { fallback.competitionName }
            fallback.copy(
                homeTeam = current.homeTeam,
                awayTeam = current.awayTeam,
                competitionName = comp,
                matchdayOrRound = current.matchdayOrRound.ifBlank { fallback.matchdayOrRound },
                homeRank = current.homeRank,
                awayRank = current.awayRank,
                leagueSlug = current.scoreboardLeagueSlug?.takeIf { it.isNotBlank() } ?: resolveLeagueSlug(comp)
            )
        }
    }

    private fun matchingOrActive(config: SimulatorConfig): LiveMatch? {
        val activeDemo = MatchStateRepository.getActiveMatch()?.takeIf { it.isDemo }
        if (activeDemo != null &&
            activeDemo.homeTeam.equals(config.homeTeam, ignoreCase = true) &&
            activeDemo.awayTeam.equals(config.awayTeam, ignoreCase = true)
        ) {
            return activeDemo
        }
        return MatchStateRepository.getSnapshotMatches().firstOrNull {
            it.isDemo &&
                it.homeTeam.equals(config.homeTeam, ignoreCase = true) &&
                it.awayTeam.equals(config.awayTeam, ignoreCase = true)
        } ?: activeDemo ?: MatchStateRepository.getSnapshotMatches().firstOrNull { it.isDemo }
    }

    private fun simulateNotification(
        context: Context,
        scope: CoroutineScope,
        config: SimulatorConfig,
        payload: SimulatedPayload
    ) {
        val appCtx = context.applicationContext
        AppPreferences.init(appCtx)
        MatchStateRepository.init(appCtx)

        val nowMs = System.currentTimeMillis()
        val highlightDurationMs = AppPreferences.goalHighlightSeconds.value * 1000L
        val results = ingestSimulatedPayload(
            payload = payload,
            config = config,
            nowMs = nowMs,
            goalHighlightDurationMs = highlightDurationMs
        )
        if (results.isEmpty()) return

        val anyAlert = results.any { it.goalHighlightTriggered || it.match.isAnyAlertActive(nowMs) }
        val anyCritical = results.any { it.isCriticalEvent }
        val ingestedMatches = results.map { it.match }

        // Instant start (< 50ms) with cached/vector crests & league icon before any background download
        MatchIslandForegroundService.syncNow(
            context = appCtx,
            forceFloat = anyAlert || anyCritical,
            isCriticalEvent = anyCritical || anyAlert,
            forceNotify = true
        )

        val effectiveSlug = config.leagueSlug.ifBlank { resolveLeagueSlug(config.competitionName) }
        scope.launch(Dispatchers.IO) {
            for (match in ingestedMatches) {
                val (hc, ac, leagueLogo) = coroutineScope {
                    val hDef = async { TeamCrestRepository.getOrFetchCrest(appCtx, match.homeTeam) }
                    val aDef = async { TeamCrestRepository.getOrFetchCrest(appCtx, match.awayTeam) }
                    val lDef = async {
                        LeagueLogoRepository.getOrFetchLogo(
                            context = appCtx,
                            leagueSlug = match.scoreboardLeagueSlug ?: effectiveSlug,
                            competitionName = match.competitionName.ifBlank { config.competitionName },
                            logoUrl = match.competitionLogoUrl
                        )
                    }
                    Triple(hDef.await(), aDef.await(), lDef.await())
                }
                MatchStateRepository.updateTeamCrestColors(
                    matchId = match.id,
                    homeColorHex = hc.dominantColorHex,
                    awayColorHex = ac.dominantColorHex
                )
                if (!hc.isFallbackShield || !ac.isFallbackShield || leagueLogo != null) {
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