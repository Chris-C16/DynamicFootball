package com.livematch.island.crests

import android.content.Context
import com.livematch.island.engine.MatchStateRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

object MatchAutoEnricher {

    private const val ATTEMPT_COOLDOWN_MS = 18_000L
    private val inFlightMatches = ConcurrentHashMap.newKeySet<String>()
    private val lastAttemptMsByMatch = ConcurrentHashMap<String, Long>()

    fun teamsMatchFuzzy(direttaName: String, espnName: String): Boolean {
        val slugA = TeamAliasRegistry.canonicalMatchSlug(direttaName)
        val slugB = TeamAliasRegistry.canonicalMatchSlug(espnName)
        if (slugA.isBlank() || slugB.isBlank()) return false
        if (slugA == slugB) return true

        val tokensA = TeamAliasRegistry.normalizedTokens(direttaName)
        val tokensB = TeamAliasRegistry.normalizedTokens(espnName)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return false

        val shorter = if (tokensA.size <= tokensB.size) tokensA else tokensB
        val longer = if (tokensA.size <= tokensB.size) tokensB else tokensA

        // Guardia anti-collisione: "Inter" non deve mai combaciare con "Inter Miami"
        if (shorter == listOf("inter") && longer.contains("miami")) return false

        if (shorter.all { t -> longer.any { lt -> lt == t || (t.length >= 4 && (lt.startsWith(t) || t.startsWith(lt))) } }) {
            return shorter.size >= 2 || shorter.first().length >= 4
        }
        return false
    }

    fun findMatchingCandidate(
        homeTeam: String,
        awayTeam: String,
        pool: Collection<EspnLiveMatchCandidate>
    ): EspnLiveMatchCandidate? {
        return pool.firstOrNull { c ->
            teamsMatchFuzzy(homeTeam, c.homeTeam) && teamsMatchFuzzy(awayTeam, c.awayTeam)
        }
    }

    suspend fun enrichCandidateMetadata(
        context: Context,
        homeTeam: String,
        awayTeam: String
    ): EspnLiveMatchCandidate? = withContext(Dispatchers.IO) {
        val globalPool = LiveScoreboardClient.fetchGlobalScoreboardQuickPool(includeFinished = true)
        val baseCandidate = findMatchingCandidate(homeTeam, awayTeam, globalPool)
            ?: findMatchingCandidate(homeTeam, awayTeam, LiveScoreboardClient.fetchPriorityFallbackPool(includeFinished = true))
            ?: return@withContext null

        enrichCandidateMetadata(context, baseCandidate, homeTeam, awayTeam)
    }

    suspend fun enrichCandidateMetadata(
        context: Context,
        candidate: EspnLiveMatchCandidate
    ): EspnLiveMatchCandidate = withContext(Dispatchers.IO) {
        enrichCandidateMetadata(context, candidate, candidate.homeTeam, candidate.awayTeam)
    }

    private suspend fun enrichCandidateMetadata(
        context: Context,
        baseCandidate: EspnLiveMatchCandidate,
        homeTeam: String,
        awayTeam: String
    ): EspnLiveMatchCandidate {
        val summary = LiveScoreboardClient.fetchEventSummary(baseCandidate.espnEventId, includeFinished = true)

        val resolvedSlug = summary?.leagueSlug?.takeIf { it.isNotBlank() } ?: baseCandidate.leagueCode
        val resolvedCompName = summary?.competitionName?.takeIf { it.isNotBlank() } ?: baseCandidate.competitionName
        val resolvedCompLogo = summary?.competitionLogoUrl
            ?: baseCandidate.competitionLogoUrl
            ?: LeagueLogoRepository.fallbackLogoUrlForSlug(resolvedSlug)
        val resolvedRound = summary?.matchdayOrRound?.takeIf { it.isNotBlank() }
            ?: baseCandidate.matchdayOrRound
        val resolvedKnockout = summary?.isKnockout ?: baseCandidate.isKnockout
        val summaryCandidate = summary?.candidate

        val baseNamedCount = baseCandidate.events.count { it.description.isNotBlank() && it.description != "Gol" }
        val summaryNamedCount = summaryCandidate?.events?.count { it.description.isNotBlank() && it.description != "Gol" } ?: 0
        val mergedEvents = if (summaryCandidate != null && summaryCandidate.events.isNotEmpty() &&
            (summaryCandidate.events.size > baseCandidate.events.size || summaryNamedCount >= baseNamedCount)
        ) {
            summaryCandidate.events
        } else {
            baseCandidate.events
        }

        val standings = if (!resolvedKnockout && resolvedSlug.isNotBlank() && resolvedSlug != "all") {
            LeagueStandingsRepository.fetchStandingsEnrichment(
                context = context,
                leagueSlug = resolvedSlug,
                homeTeam = baseCandidate.homeTeam,
                awayTeam = baseCandidate.awayTeam,
                isKnockout = false
            )
        } else {
            null
        }

        return coroutineScope {
            val hCrestDef = async {
                TeamCrestRepository.getOrFetchCrest(context, homeTeam, baseCandidate.homeLogoUrl ?: summaryCandidate?.homeLogoUrl)
            }
            val aCrestDef = async {
                TeamCrestRepository.getOrFetchCrest(context, awayTeam, baseCandidate.awayLogoUrl ?: summaryCandidate?.awayLogoUrl)
            }
            val logoDef = async {
                LeagueLogoRepository.getOrFetchLogo(
                    context = context,
                    leagueSlug = resolvedSlug,
                    competitionName = resolvedCompName,
                    logoUrl = resolvedCompLogo
                )
            }
            val hc = hCrestDef.await()
            val ac = aCrestDef.await()
            logoDef.await()

            baseCandidate.copy(
                leagueCode = resolvedSlug,
                competitionName = resolvedCompName,
                matchdayOrRound = resolvedRound.ifBlank { standings?.matchdayLabel.orEmpty() },
                competitionAccentHex = LeagueStandingsRepository.accentForCompetition(resolvedCompName),
                minute = summaryCandidate?.minute ?: baseCandidate.minute,
                addedMinute = summaryCandidate?.addedMinute ?: baseCandidate.addedMinute,
                minuteDisplay = summaryCandidate?.minuteDisplay ?: baseCandidate.minuteDisplay,
                period = summaryCandidate?.period ?: baseCandidate.period,
                homeScore = summaryCandidate?.homeScore ?: baseCandidate.homeScore,
                awayScore = summaryCandidate?.awayScore ?: baseCandidate.awayScore,
                homeRank = if (resolvedKnockout) null else (baseCandidate.homeRank ?: summaryCandidate?.homeRank ?: standings?.homeRank),
                awayRank = if (resolvedKnockout) null else (baseCandidate.awayRank ?: summaryCandidate?.awayRank ?: standings?.awayRank),
                isKnockout = resolvedKnockout,
                homeLogoUrl = baseCandidate.homeLogoUrl ?: summaryCandidate?.homeLogoUrl,
                awayLogoUrl = baseCandidate.awayLogoUrl ?: summaryCandidate?.awayLogoUrl,
                homeColorHex = baseCandidate.homeColorHex ?: summaryCandidate?.homeColorHex ?: hc.dominantColorHex,
                awayColorHex = baseCandidate.awayColorHex ?: summaryCandidate?.awayColorHex ?: ac.dominantColorHex,
                events = mergedEvents,
                competitionLogoUrl = resolvedCompLogo
            )
        }
    }

    suspend fun enrichLiveMatchIfNeeded(
        context: Context,
        matchId: String,
        homeTeam: String,
        awayTeam: String,
        force: Boolean = false
    ): Boolean {
        val now = System.currentTimeMillis()
        if (!force) {
            val last = lastAttemptMsByMatch[matchId] ?: 0L
            if ((now - last) < ATTEMPT_COOLDOWN_MS) return false
        }
        if (!inFlightMatches.add(matchId)) return false
        lastAttemptMsByMatch[matchId] = now
        return try {
            val enriched = enrichCandidateMetadata(context, homeTeam, awayTeam) ?: return false
            MatchStateRepository.applyAutoEnrichment(matchId, enriched, nowMs = System.currentTimeMillis())
        } finally {
            inFlightMatches.remove(matchId)
        }
    }
}
