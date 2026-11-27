package com.livematch.island.crests

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class EspnMatchEnrichment(
    val competitionName: String,
    val matchdayOrRound: String,
    val competitionAccentHex: String,
    val homeRank: Int?,
    val awayRank: Int?,
    val isKnockout: Boolean,
    val homeLogoUrl: String?,
    val awayLogoUrl: String?
)

data class SupportedLeague(
    val espnCode: String,
    val displayName: String,
    val accentHex: String,
    val isKnockoutDefault: Boolean = false
)

object LeagueStandingsRepository {

    private const val CACHE_DIR = "espn_league_cache_v1"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L // 30 minutes minimum cache
    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 5500

    val supportedLeagues = listOf(
        SupportedLeague("ita.1", "Serie A", "#0EA5E9"),
        SupportedLeague("uefa.champions", "Champions League", "#2563EB"),
        SupportedLeague("esp.1", "La Liga", "#F43F5E"),
        SupportedLeague("eng.1", "Premier League", "#8B5CF6"),
        SupportedLeague("ger.1", "Bundesliga", "#EF4444"),
        SupportedLeague("fra.1", "Ligue 1", "#14B8A6"),
        SupportedLeague("uefa.europa", "Europa League", "#F97316"),
        SupportedLeague("ita.coppa_italia", "Coppa Italia", "#10B981", isKnockoutDefault = true)
    )

    private data class CachedLeagueData(
        val fetchedAtMs: Long,
        val scoreboardJson: String?,
        val standingsJson: String?
    )

    private data class ParsedStandingsEntry(
        val rank: Int,
        val logoUrl: String?
    )

    private val memoryCache = ConcurrentHashMap<String, CachedLeagueData>()

    fun accentForCompetition(name: String): String {
        val lower = name.lowercase()
        return supportedLeagues.firstOrNull { lower.contains(it.displayName.lowercase()) }?.accentHex
            ?: when {
                lower.contains("conference") -> "#10B981"
                lower.contains("supercoppa") -> "#F59E0B"
                else -> "#38BDF8"
            }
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
            val cached = getOrFetchLeagueData(context, league.espnCode, nowMs) ?: continue
            val scoreboardEnrichment = parseFromScoreboard(
                league = league,
                scoreboardRaw = cached.scoreboardJson,
                standingsRaw = cached.standingsJson,
                homeSlug = homeSlug,
                awaySlug = awaySlug
            )
            if (scoreboardEnrichment != null) return@withContext scoreboardEnrichment

            // Fallback: check standings directly if both teams appear in the same league table
            val tableEnrichment = parseFromStandingsOnly(
                league = league,
                standingsRaw = cached.standingsJson,
                homeSlug = homeSlug,
                awaySlug = awaySlug
            )
            if (tableEnrichment != null) return@withContext tableEnrichment
        }
        null
    }

    private fun getOrFetchLeagueData(
        context: Context,
        leagueCode: String,
        nowMs: Long
    ): CachedLeagueData? {
        val mem = memoryCache[leagueCode]
        if (mem != null && (nowMs - mem.fetchedAtMs) < CACHE_TTL_MS) {
            return mem
        }

        val dir = File(context.applicationContext.filesDir, CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        val sbFile = File(dir, "${leagueCode}_scoreboard.json")
        val stFile = File(dir, "${leagueCode}_standings.json")
        val tsFile = File(dir, "${leagueCode}_ts.txt")

        if (tsFile.exists() && (sbFile.exists() || stFile.exists())) {
            val diskTs = tsFile.readText().trim().toLongOrNull() ?: 0L
            if (nowMs - diskTs < CACHE_TTL_MS) {
                val entry = CachedLeagueData(
                    fetchedAtMs = diskTs,
                    scoreboardJson = sbFile.takeIf { it.exists() }?.readText(),
                    standingsJson = stFile.takeIf { it.exists() }?.readText()
                )
                memoryCache[leagueCode] = entry
                return entry
            }
        }

        val sbJson = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/$leagueCode/scoreboard")
        val stJson = httpGet("https://site.api.espn.com/apis/v2/sports/soccer/$leagueCode/standings")
        if (sbJson == null && stJson == null) {
            // Return stale cache if offline rather than nothing
            if (sbFile.exists() || stFile.exists()) {
                return CachedLeagueData(
                    fetchedAtMs = nowMs - CACHE_TTL_MS + 60_000L,
                    scoreboardJson = sbFile.takeIf { it.exists() }?.readText(),
                    standingsJson = stFile.takeIf { it.exists() }?.readText()
                )
            }
            return null
        }

        runCatching {
            if (sbJson != null) sbFile.writeText(sbJson)
            if (stJson != null) stFile.writeText(stJson)
            tsFile.writeText(nowMs.toString())
        }

        val fresh = CachedLeagueData(nowMs, sbJson, stJson)
        memoryCache[leagueCode] = fresh
        return fresh
    }

    private fun parseFromScoreboard(
        league: SupportedLeague,
        scoreboardRaw: String?,
        standingsRaw: String?,
        homeSlug: String,
        awaySlug: String
    ): EspnMatchEnrichment? {
        if (scoreboardRaw.isNullOrBlank()) return null
        return try {
            val root = JSONObject(scoreboardRaw)
            val weekNum = root.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }
            val events = root.optJSONArray("events") ?: return null
            val standingsIndex = buildStandingsIndex(standingsRaw)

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
                    val hStanding = standingsIndex[homeSlug] ?: hNames.firstNotNullOfOrNull { standingsIndex[it] }
                    val aStanding = standingsIndex[awaySlug] ?: aNames.firstNotNullOfOrNull { standingsIndex[it] }

                    val roundText = comp.optJSONObject("type")?.optString("text").orEmpty()
                    val notes = comp.optJSONArray("notes")
                    val noteHeadline = notes?.optJSONObject(0)?.optString("headline").orEmpty()

                    val matchdayLabel = when {
                        noteHeadline.isNotBlank() -> translateRoundLabel(noteHeadline)
                        roundText.isNotBlank() && !roundText.equals("Standard", true) -> translateRoundLabel(roundText)
                        weekNum != null -> "Giornata $weekNum"
                        else -> ""
                    }

                    val isKnockout = league.isKnockoutDefault ||
                        matchdayLabel.contains("Ottavi", true) ||
                        matchdayLabel.contains("Quarti", true) ||
                        matchdayLabel.contains("Semifinale", true) ||
                        matchdayLabel.contains("Finale", true)

                    val hLogo = hTeamObj.optString("logo").takeIf { it.startsWith("http") } ?: hStanding?.logoUrl
                    val aLogo = aTeamObj.optString("logo").takeIf { it.startsWith("http") } ?: aStanding?.logoUrl

                    return EspnMatchEnrichment(
                        competitionName = league.displayName,
                        matchdayOrRound = matchdayLabel,
                        competitionAccentHex = league.accentHex,
                        homeRank = if (isKnockout) null else hStanding?.rank,
                        awayRank = if (isKnockout) null else aStanding?.rank,
                        isKnockout = isKnockout,
                        homeLogoUrl = hLogo,
                        awayLogoUrl = aLogo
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
        standingsRaw: String?,
        homeSlug: String,
        awaySlug: String
    ): EspnMatchEnrichment? {
        if (standingsRaw.isNullOrBlank()) return null
        val index = buildStandingsIndex(standingsRaw)
        val h = index[homeSlug] ?: return null
        val a = index[awaySlug] ?: return null
        return EspnMatchEnrichment(
            competitionName = league.displayName,
            matchdayOrRound = "",
            competitionAccentHex = league.accentHex,
            homeRank = if (league.isKnockoutDefault) null else h.rank,
            awayRank = if (league.isKnockoutDefault) null else a.rank,
            isKnockout = league.isKnockoutDefault,
            homeLogoUrl = h.logoUrl,
            awayLogoUrl = a.logoUrl
        )
    }

    private fun buildStandingsIndex(standingsRaw: String?): Map<String, ParsedStandingsEntry> {
        if (standingsRaw.isNullOrBlank()) return emptyMap()
        val result = HashMap<String, ParsedStandingsEntry>()
        try {
            val root = JSONObject(standingsRaw)
            val children = root.optJSONArray("children")
            if (children != null) {
                for (i in 0 until children.length()) {
                    val child = children.optJSONObject(i) ?: continue
                    val entries = child.optJSONObject("standings")?.optJSONArray("entries") ?: continue
                    parseEntriesArray(entries, result)
                }
            }
            val directEntries = root.optJSONObject("standings")?.optJSONArray("entries")
            if (directEntries != null) {
                parseEntriesArray(directEntries, result)
            }
        } catch (_: Throwable) {
        }
        return result
    }

    private fun parseEntriesArray(
        entries: org.json.JSONArray,
        out: MutableMap<String, ParsedStandingsEntry>
    ) {
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val team = entry.optJSONObject("team") ?: continue
            var rank: Int? = null
            val stats = entry.optJSONArray("stats")
            if (stats != null) {
                for (s in 0 until stats.length()) {
                    val stat = stats.optJSONObject(s) ?: continue
                    if (stat.optString("name") == "rank") {
                        rank = stat.optInt("value", 0).takeIf { it > 0 }
                        break
                    }
                }
            }
            val resolvedRank = rank ?: (i + 1)
            val logos = team.optJSONArray("logos")
            val logoUrl = logos?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
            val slugs = collectCandidateSlugs(team)
            val parsed = ParsedStandingsEntry(resolvedRank, logoUrl)
            for (slug in slugs) {
                out[slug] = parsed
            }
        }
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

    private fun translateRoundLabel(raw: String): String {
        val lower = raw.lowercase()
        return when {
            lower.contains("round of 16") -> "Ottavi"
            lower.contains("quarter") -> "Quarti"
            lower.contains("semifinal") || lower.contains("semi-final") -> "Semifinale"
            lower.contains("final") && !lower.contains("quarter") && !lower.contains("semi") -> "Finale"
            else -> {
                val num = Regex("""\b(\d{1,2})\b""").find(raw)?.groupValues?.get(1)
                if (num != null) "Giornata $num" else raw.take(24)
            }
        }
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
