package com.livematch.island.crests

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class EspnMatchEnrichment(
    val competitionName: String,
    val matchdayOrRound: String,
    val competitionAccentHex: String,
    val homeRank: Int?,
    val awayRank: Int?,
    val isKnockout: Boolean,
    val homeLogoUrl: String?,
    val awayLogoUrl: String?,
    val leagueSlug: String? = null,
    val competitionLogoUrl: String? = null
)

data class StandingsTeamEntry(
    val rank: Int,
    val gamesPlayed: Int?,
    val logoUrl: String?
)

data class StandingsTableSnapshot(
    val bySlug: Map<String, StandingsTeamEntry>,
    val maxGamesPlayed: Int
) {
    fun findTeam(teamName: String): StandingsTeamEntry? {
        val slug = TeamAliasRegistry.canonicalMatchSlug(teamName)
        return bySlug[slug]
    }

    fun inferMatchdayLabel(homeGamesPlayed: Int?, awayGamesPlayed: Int?): String? {
        val base = listOfNotNull(homeGamesPlayed, awayGamesPlayed)
            .minOrNull()
            ?: maxGamesPlayed.takeIf { it > 0 }
            ?: return null
        val round = (base + 1).coerceIn(1, 60)
        return "Giornata $round"
    }
}

object LeagueStandingsRepository {

    private const val CACHE_DIR = "espn_league_cache_v1"
    private const val SCOREBOARD_CACHE_TTL_MS = 25L * 60L * 1000L
    const val STANDINGS_CACHE_TTL_MS = 6L * 60L * 60L * 1000L // 6 ore per classifiche
    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 5500

    val supportedLeagues: List<SupportedLeague>
        get() = LiveScoreboardClient.supportedLeagues

    private data class CachedStandingsData(
        val fetchedAtMs: Long,
        val rawJson: String,
        val snapshot: StandingsTableSnapshot
    )

    private data class CachedScoreboardData(
        val fetchedAtMs: Long,
        val rawJson: String
    )

    private val standingsMemoryCache = ConcurrentHashMap<String, CachedStandingsData>()
    private val scoreboardMemoryCache = ConcurrentHashMap<String, CachedScoreboardData>()

    fun accentForCompetition(name: String, slug: String? = null): String {
        return LiveScoreboardClient.accentForCompetition(name, slug)
    }

    suspend fun fetchLiveScoreboardMatches(context: Context? = null): List<EspnLiveMatchCandidate> {
        return LiveScoreboardClient.fetchAllLiveMatches(context)
    }

    internal fun parseLiveMatchesFromScoreboardJson(
        league: SupportedLeague,
        scoreboardRaw: String
    ): List<EspnLiveMatchCandidate> {
        return LiveScoreboardClient.parseLiveMatchesFromScoreboardJson(league, scoreboardRaw, includeFinal = false)
    }

    suspend fun getStandingsSnapshotIfApplicable(
        context: Context,
        leagueSlug: String,
        nowMs: Long = System.currentTimeMillis()
    ): StandingsTableSnapshot? = withContext(Dispatchers.IO) {
        val league = LiveScoreboardClient.leagueForSlug(leagueSlug)
        if (league?.isKnockoutDefault == true) return@withContext null
        val cleanSlug = leagueSlug.trim().lowercase(Locale.ROOT)
        if (cleanSlug.isBlank() || cleanSlug == "soccer.unknown") return@withContext null

        val cached = getOrFetchStandings(context.applicationContext, cleanSlug, nowMs)
        cached?.snapshot
    }

    suspend fun enrichMatchFromEspn(
        context: Context,
        homeTeam: String,
        awayTeam: String,
        preferredCompetition: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): EspnMatchEnrichment? = withContext(Dispatchers.IO) {
        val homeSlug = TeamAliasRegistry.canonicalMatchSlug(homeTeam)
        val awaySlug = TeamAliasRegistry.canonicalMatchSlug(awayTeam)

        val orderedLeagues = if (preferredCompetition.isNotBlank()) {
            supportedLeagues.sortedByDescending {
                preferredCompetition.contains(it.displayName, ignoreCase = true)
            }
        } else {
            supportedLeagues
        }

        for (league in orderedLeagues) {
            val sbRaw = getOrFetchScoreboardForEnrichment(context, league.espnCode, nowMs)
            val standings = if (league.isKnockoutDefault) null else getOrFetchStandings(context, league.espnCode, nowMs)?.snapshot

            val scoreboardEnrichment = parseFromScoreboard(
                league = league,
                scoreboardRaw = sbRaw,
                standings = standings,
                homeSlug = homeSlug,
                awaySlug = awaySlug
            )
            if (scoreboardEnrichment != null) return@withContext scoreboardEnrichment

            val tableEnrichment = parseFromStandingsOnly(
                league = league,
                standings = standings,
                homeSlug = homeSlug,
                awaySlug = awaySlug
            )
            if (tableEnrichment != null) return@withContext tableEnrichment
        }
        null
    }

    private fun getOrFetchStandings(
        context: Context,
        leagueCode: String,
        nowMs: Long
    ): CachedStandingsData? {
        standingsMemoryCache[leagueCode]?.let { mem ->
            if ((nowMs - mem.fetchedAtMs) < STANDINGS_CACHE_TTL_MS) {
                return mem
            }
        }

        val dir = File(context.applicationContext.filesDir, CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        val safeCode = sanitizeSlugForFile(leagueCode)
        val stFile = File(dir, "${safeCode}_standings.json")
        val tsFile = File(dir, "${safeCode}_standings_ts.txt")

        if (tsFile.exists() && stFile.exists()) {
            val diskTs = tsFile.readText().trim().toLongOrNull() ?: 0L
            if ((nowMs - diskTs) < STANDINGS_CACHE_TTL_MS) {
                val raw = runCatching { stFile.readText() }.getOrNull()
                if (!raw.isNullOrBlank()) {
                    val parsed = parseStandingsSnapshot(raw)
                    if (parsed.bySlug.isNotEmpty()) {
                        val entry = CachedStandingsData(diskTs, raw, parsed)
                        standingsMemoryCache[leagueCode] = entry
                        return entry
                    }
                }
            }
        }

        val stJson = httpGet("https://site.api.espn.com/apis/v2/sports/soccer/$leagueCode/standings")
            ?: httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/$leagueCode/standings")

        if (stJson.isNullOrBlank()) {
            val staleRaw = stFile.takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }
            if (!staleRaw.isNullOrBlank()) {
                val parsed = parseStandingsSnapshot(staleRaw)
                if (parsed.bySlug.isNotEmpty()) {
                    return CachedStandingsData(nowMs - STANDINGS_CACHE_TTL_MS + 60_000L, staleRaw, parsed)
                }
            }
            return null
        }

        val parsed = parseStandingsSnapshot(stJson)
        if (parsed.bySlug.isEmpty()) return null

        runCatching {
            stFile.writeText(stJson)
            tsFile.writeText(nowMs.toString())
        }
        val fresh = CachedStandingsData(nowMs, stJson, parsed)
        standingsMemoryCache[leagueCode] = fresh
        return fresh
    }

    private fun getOrFetchScoreboardForEnrichment(
        context: Context,
        leagueCode: String,
        nowMs: Long
    ): String? {
        scoreboardMemoryCache[leagueCode]?.let { mem ->
            if ((nowMs - mem.fetchedAtMs) < SCOREBOARD_CACHE_TTL_MS) {
                return mem.rawJson
            }
        }

        val dir = File(context.applicationContext.filesDir, CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        val safeCode = sanitizeSlugForFile(leagueCode)
        val sbFile = File(dir, "${safeCode}_scoreboard.json")
        val tsFile = File(dir, "${safeCode}_sb_ts.txt")

        if (tsFile.exists() && sbFile.exists()) {
            val diskTs = tsFile.readText().trim().toLongOrNull() ?: 0L
            if ((nowMs - diskTs) < SCOREBOARD_CACHE_TTL_MS) {
                val raw = runCatching { sbFile.readText() }.getOrNull()
                if (!raw.isNullOrBlank()) {
                    scoreboardMemoryCache[leagueCode] = CachedScoreboardData(diskTs, raw)
                    return raw
                }
            }
        }

        val sbJson = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/$leagueCode/scoreboard")
        if (sbJson.isNullOrBlank()) {
            return sbFile.takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }
        }

        runCatching {
            sbFile.writeText(sbJson)
            tsFile.writeText(nowMs.toString())
        }
        scoreboardMemoryCache[leagueCode] = CachedScoreboardData(nowMs, sbJson)
        return sbJson
    }

    private fun parseFromScoreboard(
        league: SupportedLeague,
        scoreboardRaw: String?,
        standings: StandingsTableSnapshot?,
        homeSlug: String,
        awaySlug: String
    ): EspnMatchEnrichment? {
        if (scoreboardRaw.isNullOrBlank()) return null
        return try {
            val root = JSONObject(scoreboardRaw)
            val weekNum = root.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }
            val leagueLogoUrl = LiveScoreboardClient.extractBestLogoUrl(root.optJSONArray("leagues")?.optJSONObject(0))
            val events = root.optJSONArray("events") ?: return null

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val comps = ev.optJSONArray("competitions") ?: continue
                val comp = comps.optJSONObject(0) ?: continue
                val competitors = comp.optJSONArray("competitors") ?: continue
                if (competitors.length() < 2) continue

                var homeObj: JSONObject? = null
                var awayObj: JSONObject? = null
                for (c in 0 until competitors.length()) {
                    val item = competitors.optJSONObject(c) ?: continue
                    when (item.optString("homeAway")) {
                        "home" -> homeObj = item
                        "away" -> awayObj = item
                    }
                }
                if (homeObj == null || awayObj == null) continue

                val hTeamObj = homeObj.optJSONObject("team") ?: continue
                val aTeamObj = awayObj.optJSONObject("team") ?: continue

                val hNames = collectCandidateSlugs(hTeamObj)
                val aNames = collectCandidateSlugs(aTeamObj)

                if (homeSlug in hNames && awaySlug in aNames) {
                    val hStanding = standings?.bySlug?.get(homeSlug)
                        ?: hNames.firstNotNullOfOrNull { standings?.bySlug?.get(it) }
                    val aStanding = standings?.bySlug?.get(awaySlug)
                        ?: aNames.firstNotNullOfOrNull { standings?.bySlug?.get(it) }

                    val roundText = comp.optJSONObject("type")?.optString("text").orEmpty()
                    val notes = comp.optJSONArray("notes")
                    val noteHeadline = notes?.optJSONObject(0)?.optString("headline").orEmpty()
                    val rawRound = when {
                        noteHeadline.isNotBlank() -> noteHeadline
                        roundText.isNotBlank() && !roundText.equals("Standard", true) -> roundText
                        else -> ""
                    }
                    val translatedRound = if (rawRound.isNotBlank()) {
                        LiveScoreboardClient.translateRoundLabel(rawRound, weekNum)
                    } else {
                        ""
                    }
                    val isKnockout = league.isKnockoutDefault ||
                        LiveScoreboardClient.isKnockoutStageLabel(translatedRound) ||
                        LiveScoreboardClient.isKnockoutStageLabel(rawRound)

                    val matchdayLabel = when {
                        translatedRound.isNotBlank() -> translatedRound
                        !isKnockout && weekNum != null -> "Giornata $weekNum"
                        !isKnockout && standings != null -> standings.inferMatchdayLabel(
                            hStanding?.gamesPlayed,
                            aStanding?.gamesPlayed
                        ).orEmpty()
                        else -> ""
                    }

                    val hLogo = LiveScoreboardClient.extractBestLogoUrl(hTeamObj) ?: hStanding?.logoUrl
                    val aLogo = LiveScoreboardClient.extractBestLogoUrl(aTeamObj) ?: aStanding?.logoUrl

                    return EspnMatchEnrichment(
                        competitionName = league.displayName,
                        matchdayOrRound = matchdayLabel,
                        competitionAccentHex = league.accentHex,
                        homeRank = if (isKnockout) null else hStanding?.rank,
                        awayRank = if (isKnockout) null else aStanding?.rank,
                        isKnockout = isKnockout,
                        homeLogoUrl = hLogo,
                        awayLogoUrl = aLogo,
                        leagueSlug = league.espnCode,
                        competitionLogoUrl = leagueLogoUrl
                    )
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseFromStandingsOnly(
        league: SupportedLeague,
        standings: StandingsTableSnapshot?,
        homeSlug: String,
        awaySlug: String
    ): EspnMatchEnrichment? {
        if (standings == null) return null
        val h = standings.bySlug[homeSlug] ?: return null
        val a = standings.bySlug[awaySlug] ?: return null
        val roundLabel = if (league.isKnockoutDefault) {
            ""
        } else {
            standings.inferMatchdayLabel(h.gamesPlayed, a.gamesPlayed).orEmpty()
        }
        return EspnMatchEnrichment(
            competitionName = league.displayName,
            matchdayOrRound = roundLabel,
            competitionAccentHex = league.accentHex,
            homeRank = if (league.isKnockoutDefault) null else h.rank,
            awayRank = if (league.isKnockoutDefault) null else a.rank,
            isKnockout = league.isKnockoutDefault,
            homeLogoUrl = h.logoUrl,
            awayLogoUrl = a.logoUrl,
            leagueSlug = league.espnCode,
            competitionLogoUrl = null
        )
    }

    internal fun parseStandingsSnapshot(standingsRaw: String?): StandingsTableSnapshot {
        if (standingsRaw.isNullOrBlank()) return StandingsTableSnapshot(emptyMap(), 0)
        val result = HashMap<String, StandingsTeamEntry>()
        var maxPlayed = 0
        try {
            val root = JSONObject(standingsRaw)
            val children = root.optJSONArray("children")
            if (children != null) {
                for (i in 0 until children.length()) {
                    val child = children.optJSONObject(i) ?: continue
                    val entries = child.optJSONObject("standings")?.optJSONArray("entries") ?: continue
                    maxPlayed = maxOf(maxPlayed, parseEntriesArray(entries, result))
                }
            }
            val directEntries = root.optJSONObject("standings")?.optJSONArray("entries")
            if (directEntries != null) {
                maxPlayed = maxOf(maxPlayed, parseEntriesArray(directEntries, result))
            }
        } catch (_: Throwable) {
        }
        return StandingsTableSnapshot(result, maxPlayed)
    }

    private fun parseEntriesArray(
        entries: JSONArray,
        out: MutableMap<String, StandingsTeamEntry>
    ): Int {
        var maxPlayed = 0
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val team = entry.optJSONObject("team") ?: continue
            var rank: Int? = null
            var gamesPlayed: Int? = null
            val stats = entry.optJSONArray("stats")
            if (stats != null) {
                for (s in 0 until stats.length()) {
                    val stat = stats.optJSONObject(s) ?: continue
                    when (stat.optString("name")) {
                        "rank" -> rank = stat.optInt("value", 0).takeIf { it > 0 }
                        "gamesPlayed" -> gamesPlayed = stat.optInt("value", -1).takeIf { it >= 0 }
                    }
                }
            }
            if (gamesPlayed != null && gamesPlayed > maxPlayed) {
                maxPlayed = gamesPlayed
            }
            val resolvedRank = rank ?: (i + 1)
            val logoUrl = LiveScoreboardClient.extractBestLogoUrl(team)
            val slugs = collectCandidateSlugs(team)
            val parsed = StandingsTeamEntry(resolvedRank, gamesPlayed, logoUrl)
            for (slug in slugs) {
                out[slug] = parsed
            }
        }
        return maxPlayed
    }

    private fun collectCandidateSlugs(teamObj: JSONObject): Set<String> {
        val candidates = listOf(
            teamObj.optString("displayName"),
            teamObj.optString("shortDisplayName"),
            teamObj.optString("name"),
            teamObj.optString("location")
        ).filter { it.isNotBlank() }

        val slugs = LinkedHashSet<String>()
        for (c in candidates) {
            slugs.add(TeamAliasRegistry.canonicalMatchSlug(c))
        }
        return slugs
    }

    private fun sanitizeSlugForFile(raw: String): String {
        return raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]+"), "_")
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LiveMatchIsland/1.0")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
