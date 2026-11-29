package com.livematch.island.crests

import android.content.Context
import com.livematch.island.engine.MatchClock
import com.livematch.island.model.EventSide
import com.livematch.island.model.MatchPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class EspnLiveScorer(
    val side: EventSide,
    val minuteDisplay: String,
    val minuteSortValue: Int,
    val description: String,
    val isRedCard: Boolean = false,
    val isYellowCard: Boolean = false,
    val isSubstitution: Boolean = false
)

data class EspnLiveMatchCandidate(
    val espnEventId: String,
    val leagueCode: String,
    val competitionName: String,
    val matchdayOrRound: String,
    val competitionAccentHex: String,
    val homeTeam: String,
    val awayTeam: String,
    val homeScore: Int,
    val awayScore: Int,
    val minuteDisplay: String,
    val minute: Int,
    val addedMinute: Int,
    val period: MatchPeriod,
    val homeRank: Int?,
    val awayRank: Int?,
    val isKnockout: Boolean,
    val homeLogoUrl: String?,
    val awayLogoUrl: String?,
    val homeColorHex: String?,
    val awayColorHex: String?,
    val events: List<EspnLiveScorer>,
    val competitionLogoUrl: String? = null,
    val homeAbbreviation: String? = null,
    val awayAbbreviation: String? = null
)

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

data class StandingsMatchEnrichment(
    val homeRank: Int?,
    val awayRank: Int?,
    val matchdayLabel: String
)

data class SupportedLeague(
    val espnCode: String,
    val displayName: String,
    val accentHex: String,
    val isKnockoutDefault: Boolean = false,
    val sortPriority: Int = 50
)

object LeagueStandingsRepository {

    private const val CACHE_DIR = "espn_league_cache_v1"
    private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L // Cache 6 ore per classifiche e loghi
    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 5500

    val supportedLeagues = listOf(
        SupportedLeague("ita.1", "Serie A", "#0EA5E9", sortPriority = 1),
        SupportedLeague("ita.2", "Serie B", "#38BDF8", sortPriority = 2),
        SupportedLeague("ita.coppa_italia", "Coppa Italia", "#10B981", isKnockoutDefault = true, sortPriority = 3),
        SupportedLeague("ita.super_cup", "Supercoppa Italiana", "#10B981", isKnockoutDefault = true, sortPriority = 4),
        SupportedLeague("uefa.champions", "Champions League", "#2563EB", sortPriority = 5),
        SupportedLeague("uefa.europa", "Europa League", "#F97316", sortPriority = 6),
        SupportedLeague("uefa.europa.conf", "Conference League", "#10B981", sortPriority = 7),
        SupportedLeague("uefa.super_cup", "Supercoppa UEFA", "#3B82F6", isKnockoutDefault = true, sortPriority = 8),
        SupportedLeague("uefa.nations", "UEFA Nations League", "#2563EB", sortPriority = 9),
        SupportedLeague("esp.1", "La Liga", "#F43F5E", sortPriority = 10),
        SupportedLeague("esp.copa_del_rey", "Copa del Rey", "#E11D48", isKnockoutDefault = true, sortPriority = 11),
        SupportedLeague("esp.super_cup", "Supercoppa Spagnola", "#F59E0B", isKnockoutDefault = true, sortPriority = 12),
        SupportedLeague("esp.2", "LaLiga 2", "#FB7185", sortPriority = 13),
        SupportedLeague("eng.1", "Premier League", "#8B5CF6", sortPriority = 14),
        SupportedLeague("eng.fa", "FA Cup", "#EF4444", isKnockoutDefault = true, sortPriority = 15),
        SupportedLeague("eng.league_cup", "EFL Cup", "#10B981", isKnockoutDefault = true, sortPriority = 16),
        SupportedLeague("ger.1", "Bundesliga", "#EF4444", sortPriority = 19),
        SupportedLeague("ger.dfb_pokal", "DFB-Pokal", "#10B981", isKnockoutDefault = true, sortPriority = 20),
        SupportedLeague("fra.1", "Ligue 1", "#14B8A6", sortPriority = 22),
        SupportedLeague("fra.coupe_de_france", "Coppa di Francia", "#2563EB", isKnockoutDefault = true, sortPriority = 23),
        SupportedLeague("por.1", "Primeira Liga", "#16A34A", sortPriority = 25),
        SupportedLeague("ned.1", "Eredivisie", "#F97316", sortPriority = 26),
        SupportedLeague("usa.1", "MLS", "#EC4899", sortPriority = 30),
        SupportedLeague("arg.1", "Liga Profesional", "#0EA5E9", sortPriority = 31),
        SupportedLeague("bra.1", "Brasileirão", "#22C55E", sortPriority = 32),
        SupportedLeague("ksa.1", "Saudi Pro League", "#10B981", sortPriority = 33)
    )

    private data class CachedLeagueData(
        val fetchedAtMs: Long,
        val scoreboardJson: String?,
        val standingsJson: String?
    )

    private data class ParsedStandingsEntry(
        val rank: Int,
        val logoUrl: String?,
        val gamesPlayed: Int = 0
    )

    private val memoryCache = ConcurrentHashMap<String, CachedLeagueData>()

    fun accentForCompetition(name: String): String {
        val lower = name.lowercase()
        return supportedLeagues.firstOrNull { lower.contains(it.displayName.lowercase()) }?.accentHex
            ?: when {
                lower.contains("serie b") -> "#38BDF8"
                lower.contains("conference") -> "#10B981"
                lower.contains("supercoppa") || lower.contains("super") -> "#F59E0B"
                lower.contains("coppa") || lower.contains("copa") || lower.contains("cup") -> "#10B981"
                lower.contains("la liga") || lower.contains("laliga") -> "#F43F5E"
                lower.contains("mls") -> "#EC4899"
                else -> "#38BDF8"
            }
    }

    suspend fun fetchLiveScoreboardMatches(): List<EspnLiveMatchCandidate> {
        return LiveScoreboardClient.fetchAllLiveMatches()
    }

    suspend fun fetchStandingsEnrichment(
        context: Context,
        leagueSlug: String,
        homeTeam: String,
        awayTeam: String,
        isKnockout: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): StandingsMatchEnrichment? = withContext(Dispatchers.IO) {
        if (leagueSlug.isBlank() || leagueSlug == "all") return@withContext null
        val standingsRaw = getOrFetchStandingsJson(context, leagueSlug, nowMs) ?: return@withContext null
        val index = buildStandingsIndex(standingsRaw)
        if (index.isEmpty()) return@withContext null

        val hSlug = TeamAliasRegistry.canonicalMatchSlug(homeTeam)
        val aSlug = TeamAliasRegistry.canonicalMatchSlug(awayTeam)
        val hEntry = index[hSlug]
        val aEntry = index[aSlug]
        val maxPlayed = maxOf(hEntry?.gamesPlayed ?: 0, aEntry?.gamesPlayed ?: 0)
        val matchdayLabel = if (!isKnockout && maxPlayed > 0) "Giornata ${maxPlayed + 1}" else ""

        StandingsMatchEnrichment(
            homeRank = if (isKnockout) null else hEntry?.rank,
            awayRank = if (isKnockout) null else aEntry?.rank,
            matchdayLabel = matchdayLabel
        )
    }

    internal fun parseLiveMatchesFromGlobalScoreboardJson(
        scoreboardRaw: String,
        includeFinished: Boolean = false
    ): List<EspnLiveMatchCandidate> {
        if (scoreboardRaw.isBlank()) return emptyList()
        val results = ArrayList<EspnLiveMatchCandidate>()
        try {
            val root = JSONObject(scoreboardRaw)
            val weekNum = root.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }

            val leaguesArr = root.optJSONArray("leagues")
            val leagueSlugById = HashMap<String, String>()
            val leagueNameBySlug = HashMap<String, String>()
            val leagueLogoBySlug = HashMap<String, String>()
            if (leaguesArr != null) {
                for (lIdx in 0 until leaguesArr.length()) {
                    val lObj = leaguesArr.optJSONObject(lIdx) ?: continue
                    val lId = lObj.optString("id").trim()
                    val lSlug = lObj.optString("slug").trim()
                    val lName = lObj.optString("name").trim()
                    val lLogo = LiveScoreboardClient.extractPreferredLogoUrl(lObj.optJSONArray("logos"))
                    if (lId.isNotBlank() && lSlug.isNotBlank()) {
                        leagueSlugById[lId] = lSlug
                    }
                    if (lSlug.isNotBlank()) {
                        if (lName.isNotBlank()) leagueNameBySlug[lSlug] = lName
                        if (lLogo != null) leagueLogoBySlug[lSlug] = lLogo
                    }
                }
            }

            val events = root.optJSONArray("events") ?: return emptyList()

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val eventId = ev.optString("id").ifBlank { "global_$i" }
                val uid = ev.optString("uid")
                val seasonSlug = ev.optJSONObject("season")?.optString("slug").orEmpty()
                val uidLeagueId = Regex("""~l:(\d+)""").find(uid)?.groupValues?.get(1)
                val evLeagueObj = ev.optJSONObject("league")
                val inferredSlug = evLeagueObj?.optString("slug")?.takeIf { it.isNotBlank() }
                    ?: uidLeagueId?.let { leagueSlugById[it] }
                    ?: LiveScoreboardClient.inferSlugFromUidOrSeason(uid, seasonSlug)
                val knownLeague = supportedLeagues.firstOrNull { it.espnCode == inferredSlug }

                val rawLeagueName = knownLeague?.displayName
                    ?: leagueNameBySlug[inferredSlug]
                    ?: evLeagueObj?.optString("name")?.takeIf { it.isNotBlank() }
                    ?: seasonSlug.substringAfterLast('-', seasonSlug).ifBlank { "" }
                val compName = if (knownLeague != null) {
                    knownLeague.displayName
                } else {
                    LiveScoreboardClient.translateTournamentName(rawLeagueName, inferredSlug)
                }
                val accentHex = knownLeague?.accentHex ?: accentForCompetition(compName)
                val isKoDefault = knownLeague?.isKnockoutDefault
                    ?: LiveScoreboardClient.isKnockoutTournament(inferredSlug, compName, "")
                val resolvedLogoUrl = leagueLogoBySlug[inferredSlug]
                    ?: LiveScoreboardClient.extractPreferredLogoUrl(evLeagueObj?.optJSONArray("logos"))
                    ?: LeagueLogoRepository.fallbackLogoUrlForSlug(inferredSlug)

                val comps = ev.optJSONArray("competitions") ?: continue
                val comp = comps.optJSONObject(0) ?: continue
                parseSingleCompetitionObject(
                    eventId = eventId,
                    comp = comp,
                    leagueCode = inferredSlug,
                    competitionName = compName,
                    accentHex = accentHex,
                    competitionLogoUrl = resolvedLogoUrl,
                    weekNum = weekNum,
                    isKnockoutDefault = isKoDefault,
                    includeFinished = includeFinished
                )?.let { results.add(it) }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    internal fun parseLiveMatchesFromScoreboardJson(
        league: SupportedLeague,
        scoreboardRaw: String,
        includeFinished: Boolean = false
    ): List<EspnLiveMatchCandidate> {
        if (scoreboardRaw.isBlank()) return emptyList()
        val results = ArrayList<EspnLiveMatchCandidate>()
        try {
            val root = JSONObject(scoreboardRaw)
            val leagueObj = root.optJSONArray("leagues")?.optJSONObject(0)
            val compLogoUrl = LiveScoreboardClient.extractPreferredLogoUrl(leagueObj?.optJSONArray("logos"))
                ?: LeagueLogoRepository.fallbackLogoUrlForSlug(league.espnCode)
            val rawLeagueName = leagueObj?.optString("name").orEmpty().trim()
            val compName = LiveScoreboardClient.translateTournamentName(rawLeagueName, league.espnCode)
                .ifBlank { league.displayName }
            val weekNum = root.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }
            val events = root.optJSONArray("events") ?: return emptyList()

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val eventId = ev.optString("id").ifBlank { "${league.espnCode}_$i" }
                val comps = ev.optJSONArray("competitions") ?: continue
                val comp = comps.optJSONObject(0) ?: continue
                parseSingleCompetitionObject(
                    eventId = eventId,
                    comp = comp,
                    leagueCode = league.espnCode,
                    competitionName = compName,
                    accentHex = league.accentHex,
                    competitionLogoUrl = compLogoUrl,
                    weekNum = weekNum,
                    isKnockoutDefault = league.isKnockoutDefault,
                    includeFinished = includeFinished
                )?.let { results.add(it) }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    internal fun parseSingleCompetitionObject(
        eventId: String,
        comp: JSONObject,
        leagueCode: String,
        competitionName: String,
        accentHex: String,
        competitionLogoUrl: String?,
        weekNum: Int?,
        isKnockoutDefault: Boolean,
        includeFinished: Boolean = false
    ): EspnLiveMatchCandidate? {
        val statusObj = comp.optJSONObject("status") ?: return null
        val typeObj = statusObj.optJSONObject("type") ?: return null
        val state = typeObj.optString("state").lowercase(Locale.ROOT)
        val statusName = typeObj.optString("name").uppercase(Locale.ROOT)
        val isPost = state == "post" || statusName.contains("FINAL") || statusName.contains("FULL_TIME")
        if (state == "pre") return null
        if (!includeFinished && (state != "in" || isPost)) return null
        if (includeFinished && state != "in" && !isPost) return null

        val competitors = comp.optJSONArray("competitors") ?: return null
        if (competitors.length() < 2) return null

        var homeObj: JSONObject? = null
        var awayObj: JSONObject? = null
        for (c in 0 until competitors.length()) {
            val item = competitors.optJSONObject(c) ?: continue
            when (item.optString("homeAway")) {
                "home" -> homeObj = item
                "away" -> awayObj = item
            }
        }
        if (homeObj == null || awayObj == null) return null

        val hTeamObj = homeObj.optJSONObject("team") ?: return null
        val aTeamObj = awayObj.optJSONObject("team") ?: return null
        val homeName = hTeamObj.optString("shortDisplayName")
            .ifBlank { hTeamObj.optString("displayName") }
            .ifBlank { hTeamObj.optString("name") }
            .trim()
        val awayName = aTeamObj.optString("shortDisplayName")
            .ifBlank { aTeamObj.optString("displayName") }
            .ifBlank { aTeamObj.optString("name") }
            .trim()
        if (homeName.isBlank() || awayName.isBlank()) return null

        val homeId = homeObj.optString("id").ifBlank { hTeamObj.optString("id") }
        val awayId = awayObj.optString("id").ifBlank { aTeamObj.optString("id") }
        val homeScore = homeObj.optString("score").toIntOrNull() ?: homeObj.optInt("score", 0)
        val awayScore = awayObj.optString("score").toIntOrNull() ?: awayObj.optInt("score", 0)

        val (period, min, added) = if (isPost) {
            Triple(MatchPeriod.FULL_TIME, 90, 0)
        } else {
            val displayClock = statusObj.optString("displayClock").trim()
            val clockSecs = statusObj.optDouble("clock", 0.0)
            parseEspnClockAndPeriod(statusName, displayClock, clockSecs)
        }
        val minuteDisplay = MatchClock.formatMinuteLabel(min, added, period)

        val roundText = comp.optJSONObject("type")?.optString("text").orEmpty()
        val noteHeadline = comp.optJSONArray("notes")?.optJSONObject(0)?.optString("headline").orEmpty()
        val matchdayLabel = when {
            noteHeadline.isNotBlank() -> translateRoundLabel(noteHeadline)
            roundText.isNotBlank() && !roundText.equals("Standard", true) -> translateRoundLabel(roundText)
            weekNum != null -> "Giornata $weekNum"
            else -> ""
        }
        val isKnockout = isKnockoutDefault ||
            LiveScoreboardClient.isKnockoutTournament(leagueCode, competitionName, matchdayLabel)

        val homeRank = homeObj.optJSONObject("curatedRank")?.optInt("current", 0)?.takeIf { it > 0 }
            ?: homeObj.optInt("rank", 0).takeIf { it > 0 }
        val awayRank = awayObj.optJSONObject("curatedRank")?.optInt("current", 0)?.takeIf { it > 0 }
            ?: awayObj.optInt("rank", 0).takeIf { it > 0 }

        val hLogo = optNonNullString(hTeamObj, "logo").takeIf { it.startsWith("http") }
            ?: LiveScoreboardClient.extractPreferredLogoUrl(hTeamObj.optJSONArray("logos"))
        val aLogo = optNonNullString(aTeamObj, "logo").takeIf { it.startsWith("http") }
            ?: LiveScoreboardClient.extractPreferredLogoUrl(aTeamObj.optJSONArray("logos"))
        val hColor = normalizeEspnHexColor(optNonNullString(hTeamObj, "color"))
        val aColor = normalizeEspnHexColor(optNonNullString(aTeamObj, "color"))
        val hAbbr = optNonNullString(hTeamObj, "abbreviation")
            .uppercase(Locale.ROOT)
            .takeIf { it.matches(Regex("^[A-Z0-9]{2,4}$")) }
        val aAbbr = optNonNullString(aTeamObj, "abbreviation")
            .uppercase(Locale.ROOT)
            .takeIf { it.matches(Regex("^[A-Z0-9]{2,4}$")) }

        val parsedEvents = parseEspnDetails(comp, homeId, awayId)

        return EspnLiveMatchCandidate(
            espnEventId = eventId,
            leagueCode = leagueCode,
            competitionName = competitionName,
            matchdayOrRound = matchdayLabel,
            competitionAccentHex = accentHex,
            homeTeam = homeName,
            awayTeam = awayName,
            homeScore = homeScore,
            awayScore = awayScore,
            minuteDisplay = minuteDisplay,
            minute = min,
            addedMinute = added,
            period = period,
            homeRank = if (isKnockout) null else homeRank,
            awayRank = if (isKnockout) null else awayRank,
            isKnockout = isKnockout,
            homeLogoUrl = hLogo,
            awayLogoUrl = aLogo,
            homeColorHex = hColor,
            awayColorHex = aColor,
            events = parsedEvents,
            competitionLogoUrl = competitionLogoUrl,
            homeAbbreviation = hAbbr,
            awayAbbreviation = aAbbr
        )
    }

    private fun parseEspnClockAndPeriod(
        statusName: String,
        displayClock: String,
        clockSecs: Double
    ): Triple<MatchPeriod, Int, Int> {
        if (statusName.contains("HALFTIME") || displayClock.equals("HT", true)) {
            return Triple(MatchPeriod.HALF_TIME, 45, 0)
        }
        if (statusName.contains("SHOOTOUT") || displayClock.equals("PEN", true)) {
            return Triple(MatchPeriod.PENALTIES, 120, 0)
        }
        val cleanClock = displayClock.replace("'+", "+").replace("’+", "+").trim()
        val addedMatch = Regex("""(\d{1,3})\+(\d{1,2})""").find(cleanClock)
        val regMatch = Regex("""(\d{1,3})""").find(cleanClock)
        val parsedMin = addedMatch?.groupValues?.get(1)?.toIntOrNull()
            ?: regMatch?.groupValues?.get(1)?.toIntOrNull()
            ?: (clockSecs / 60.0).toInt().coerceAtLeast(1)
        val parsedAdded = addedMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0

        val isExtraTime = statusName.contains("OVERTIME") || statusName.contains("EXTRA")
        if (isExtraTime) {
            return Triple(MatchPeriod.EXTRA_TIME, parsedMin.coerceIn(91, 125), parsedAdded)
        }
        val isSecondHalf = statusName.contains("SECOND_HALF") || parsedMin >= 46
        if (isSecondHalf) {
            return if (parsedMin > 90 && parsedAdded == 0) {
                Triple(MatchPeriod.SECOND_HALF, 90, (parsedMin - 90).coerceAtLeast(1))
            } else {
                Triple(MatchPeriod.SECOND_HALF, parsedMin.coerceIn(46, 90), parsedAdded)
            }
        }
        return if (parsedMin > 45 && parsedAdded == 0) {
            Triple(MatchPeriod.FIRST_HALF, 45, (parsedMin - 45).coerceAtLeast(1))
        } else {
            Triple(MatchPeriod.FIRST_HALF, parsedMin.coerceIn(1, 45), parsedAdded)
        }
    }

    private fun parseEspnDetails(
        comp: JSONObject,
        homeId: String,
        awayId: String
    ): List<EspnLiveScorer> {
        val details = comp.optJSONArray("details") ?: return emptyList()
        val list = ArrayList<EspnLiveScorer>()
        for (i in 0 until details.length()) {
            val d = details.optJSONObject(i) ?: continue
            val isGoal = d.optBoolean("scoringPlay", false)
            val isRed = d.optBoolean("redCard", false)
            val isYellow = !isRed && !isGoal && d.optBoolean("yellowCard", false)
            val typeText = optNonNullString(d.optJSONObject("type"), "text").lowercase(Locale.ROOT)
            val eventText = "${optNonNullString(d, "shortText")} ${optNonNullString(d, "text")}"
            val isSubstitution = !isGoal && (
                d.optBoolean("substitution", false) ||
                    typeText.contains("sub") ||
                    Regex("""\b(?:substitution|substituted|subbed)\b""", RegexOption.IGNORE_CASE).containsMatchIn(eventText)
                )
            if (!isGoal && !isRed && !isYellow && !isSubstitution) continue

            val teamId = d.optJSONObject("team")?.optString("id").orEmpty()
            val side = when (teamId) {
                homeId -> EventSide.HOME
                awayId -> EventSide.AWAY
                else -> EventSide.NEUTRAL
            }
            if (side == EventSide.NEUTRAL) continue

            val clockObj = d.optJSONObject("clock")
            val rawClock = clockObj?.optString("displayValue").orEmpty().replace("'+", "+").trim()
            val secs = clockObj?.optDouble("value", 0.0) ?: 0.0
            val sortMin = Regex("""\d{1,3}""").find(rawClock)?.value?.toIntOrNull()
                ?: (secs / 60.0).toInt().coerceAtLeast(1)
            val displayMin = rawClock.ifBlank { "${sortMin}'" }.let {
                if (it.endsWith("'")) it else "$it'"
            }

            val playerName = if (isSubstitution) {
                extractEspnSubstitutionDescription(d)
            } else {
                extractEspnDetailPlayerName(d)
            }.ifBlank {
                if (isGoal) "Gol" else "Panchina"
            }
            val tags = buildString {
                if (isGoal && d.optBoolean("ownGoal", false)) append(" (Aut.)")
                if (isGoal && d.optBoolean("penaltyKick", false)) append(" (Rig.)")
            }

            list.add(
                EspnLiveScorer(
                    side = side,
                    minuteDisplay = displayMin,
                    minuteSortValue = sortMin,
                    description = "$playerName$tags".trim(),
                    isRedCard = isRed && !isGoal,
                    isYellowCard = isYellow,
                    isSubstitution = isSubstitution
                )
            )
        }
        return list.sortedBy { it.minuteSortValue }
    }

    internal fun optNonNullString(obj: JSONObject?, key: String): String {
        if (obj == null || obj.isNull(key)) return ""
        val raw = obj.optString(key, "").trim()
        return if (raw.equals("null", ignoreCase = true)) "" else raw
    }

    private fun extractAthleteNameFromObj(obj: JSONObject?): String {
        if (obj == null) return ""
        val direct = listOf("shortName", "displayName", "fullName", "lastName", "name")
            .firstNotNullOfOrNull { k -> optNonNullString(obj, k).takeIf { it.isNotBlank() } }
        if (!direct.isNullOrBlank()) return direct

        val nested = obj.optJSONObject("athlete") ?: return ""
        return listOf("shortName", "displayName", "fullName", "lastName", "name")
            .firstNotNullOfOrNull { k -> optNonNullString(nested, k).takeIf { it.isNotBlank() } }
            .orEmpty()
    }

    internal fun extractEspnDetailPlayerName(d: JSONObject): String {
        val involved = d.optJSONArray("athletesInvolved")
        if (involved != null) {
            for (i in 0 until involved.length()) {
                val name = extractAthleteNameFromObj(involved.optJSONObject(i))
                if (name.isNotBlank()) return name
            }
        }
        val participants = d.optJSONArray("participants")
        if (participants != null) {
            for (i in 0 until participants.length()) {
                val name = extractAthleteNameFromObj(participants.optJSONObject(i))
                if (name.isNotBlank()) return name
            }
        }
        val rawText = optNonNullString(d, "shortText").ifBlank { optNonNullString(d, "text") }
        if (rawText.isNotBlank()) {
            val cleanedCoachText = rawText
                .replace(Regex("""\((?:non\s+dal\s+campo|not\s+on\s+pitch|panchina|allenatore|manager|coach)\)""", RegexOption.IGNORE_CASE), "")
                .trim()
            Regex("""^(.+?)\s*(?:\([^)]+\))?\s+is\s+shown\s+the\s+(?:yellow|red)\s+card""", RegexOption.IGNORE_CASE)
                .find(cleanedCoachText)?.groupValues?.get(1)?.trim()?.takeIf { it.length in 2..40 }?.let { return it }
            Regex("""(?:yellow|red)\s+card\s*[:\-–]\s*([^,(]+)""", RegexOption.IGNORE_CASE)
                .find(cleanedCoachText)?.groupValues?.get(1)?.trim()?.takeIf { it.length in 2..40 }?.let { return it }
            if (rawText.contains("Non Dal Campo", ignoreCase = true) || rawText.contains("Not on pitch", ignoreCase = true)) {
                val stripped = cleanedCoachText.replace(Regex("""^\s*(?:🟨|🟥)\s*\d*['’]?\s*"""), "").trim()
                if (stripped.length in 2..40) return stripped
            }
        }
        return ""
    }

    private fun extractEspnSubstitutionDescription(d: JSONObject): String {
        val names = ArrayList<String>()
        for (key in listOf("athletesInvolved", "participants")) {
            val involved = d.optJSONArray(key) ?: continue
            for (i in 0 until involved.length()) {
                extractAthleteNameFromObj(involved.optJSONObject(i))
                    .takeIf { it.isNotBlank() && it !in names }
                    ?.let(names::add)
            }
        }
        if (names.isNotEmpty()) return names.joinToString(" ↔ ")

        return optNonNullString(d, "shortText")
            .ifBlank { optNonNullString(d, "text") }
            .replace(Regex("""^\s*(?:substitution|subbed|substituted)\s*[:\-–]?\s*""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    internal fun parseEspnKeyEvents(
        keyEvents: org.json.JSONArray?,
        homeId: String,
        awayId: String
    ): List<EspnLiveScorer> {
        if (keyEvents == null || keyEvents.length() == 0) return emptyList()
        val list = ArrayList<EspnLiveScorer>()
        for (i in 0 until keyEvents.length()) {
            val ev = keyEvents.optJSONObject(i) ?: continue
            val typeText = optNonNullString(ev.optJSONObject("type"), "text").lowercase(Locale.ROOT)
            val isGoal = ev.optBoolean("scoringPlay", false) || typeText.contains("goal")
            val isRed = ev.optBoolean("redCard", false) || typeText.contains("red card")
            val isYellow = !isRed && !isGoal && (ev.optBoolean("yellowCard", false) || typeText.contains("yellow card"))
            val eventText = "${optNonNullString(ev, "shortText")} ${optNonNullString(ev, "text")}"
            val isSubstitution = !isGoal && (
                ev.optBoolean("substitution", false) ||
                    typeText.contains("sub") ||
                    Regex("""\b(?:substitution|substituted|subbed)\b""", RegexOption.IGNORE_CASE).containsMatchIn(eventText)
                )
            if (!isGoal && !isRed && !isYellow && !isSubstitution) continue

            val teamId = optNonNullString(ev.optJSONObject("team"), "id")
            val side = when (teamId) {
                homeId -> EventSide.HOME
                awayId -> EventSide.AWAY
                else -> EventSide.NEUTRAL
            }
            if (side == EventSide.NEUTRAL) continue

            val clockObj = ev.optJSONObject("clock")
            val rawClock = optNonNullString(clockObj, "displayValue").replace("'+", "+")
            val secs = clockObj?.optDouble("value", 0.0) ?: 0.0
            val sortMin = Regex("""\d{1,3}""").find(rawClock)?.value?.toIntOrNull()
                ?: (secs / 60.0).toInt().coerceAtLeast(1)
            val displayMin = rawClock.ifBlank { "${sortMin}'" }.let {
                if (it.endsWith("'")) it else "$it'"
            }
            val playerName = (if (isSubstitution) extractEspnSubstitutionDescription(ev) else extractEspnDetailPlayerName(ev)).ifBlank {
                if (isGoal) "Gol" else "Panchina"
            }
            val tags = buildString {
                if (isGoal && (ev.optBoolean("ownGoal", false) || typeText.contains("own goal"))) append(" (Aut.)")
                if (isGoal && (ev.optBoolean("penalty", false) || typeText.contains("penalty"))) append(" (Rig.)")
            }
            list.add(
                EspnLiveScorer(
                    side = side,
                    minuteDisplay = displayMin,
                    minuteSortValue = sortMin,
                    description = "$playerName$tags".trim(),
                    isRedCard = isRed && !isGoal,
                    isYellowCard = isYellow,
                    isSubstitution = isSubstitution
                )
            )
        }
        return list.sortedBy { it.minuteSortValue }
    }

    internal fun parseScheduledMatchesFromScoreboardJson(
        scoreboardRaw: String,
        leagueSlugOverride: String? = null
    ): List<EspnScheduledMatchInfo> {
        if (scoreboardRaw.isBlank()) return emptyList()
        val results = ArrayList<EspnScheduledMatchInfo>()
        try {
            val root = JSONObject(scoreboardRaw)
            val leagueObj = root.optJSONArray("leagues")?.optJSONObject(0)
            val rootCompName = optNonNullString(leagueObj, "name")
            val events = root.optJSONArray("events") ?: return emptyList()
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val eventId = optNonNullString(ev, "id")
                if (eventId.isBlank()) continue
                val uid = optNonNullString(ev, "uid")
                val seasonSlug = optNonNullString(ev.optJSONObject("season"), "slug")
                val inferredSlug = leagueSlugOverride
                    ?: LiveScoreboardClient.inferSlugFromUidOrSeason(uid, seasonSlug)
                val knownLeague = supportedLeagues.firstOrNull { it.espnCode == inferredSlug }
                val compName = knownLeague?.displayName
                    ?: LiveScoreboardClient.translateTournamentName(rootCompName, inferredSlug)
                val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val statusType = comp.optJSONObject("status")?.optJSONObject("type") ?: continue
                val state = optNonNullString(statusType, "state").lowercase(Locale.ROOT)
                if (state != "pre" && state != "in") continue

                val competitors = comp.optJSONArray("competitors") ?: continue
                var homeTeam = ""
                var awayTeam = ""
                for (c in 0 until competitors.length()) {
                    val item = competitors.optJSONObject(c) ?: continue
                    val teamObj = item.optJSONObject("team") ?: continue
                    val name = optNonNullString(teamObj, "shortDisplayName")
                        .ifBlank { optNonNullString(teamObj, "displayName") }
                        .ifBlank { optNonNullString(teamObj, "name") }
                    when (optNonNullString(item, "homeAway")) {
                        "home" -> homeTeam = name
                        "away" -> awayTeam = name
                    }
                }
                if (homeTeam.isBlank() || awayTeam.isBlank()) continue

                val dateIso = optNonNullString(comp, "date").ifBlank { optNonNullString(ev, "date") }
                val kickoffMs = parseEspnIsoTimestampMs(dateIso) ?: continue

                val liveCandidate = if (state == "in") {
                    val cLogo = LiveScoreboardClient.extractPreferredLogoUrl(leagueObj?.optJSONArray("logos"))
                        ?: LeagueLogoRepository.fallbackLogoUrlForSlug(inferredSlug)
                    parseSingleCompetitionObject(
                        eventId = eventId,
                        comp = comp,
                        leagueCode = inferredSlug,
                        competitionName = compName,
                        accentHex = knownLeague?.accentHex ?: accentForCompetition(compName),
                        competitionLogoUrl = cLogo,
                        weekNum = null,
                        isKnockoutDefault = knownLeague?.isKnockoutDefault ?: false,
                        includeFinished = false
                    )
                } else {
                    null
                }

                results.add(
                    EspnScheduledMatchInfo(
                        espnEventId = eventId,
                        leagueCode = inferredSlug,
                        competitionName = compName,
                        homeTeam = homeTeam,
                        awayTeam = awayTeam,
                        kickoffAtMs = kickoffMs,
                        isLiveNow = state == "in",
                        liveCandidate = liveCandidate
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return results
    }

    internal fun parseEspnIsoTimestampMs(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val normalized = when {
            Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}Z$""").matches(trimmed) ->
                trimmed.dropLast(1) + ":00Z"
            Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}[+-]\d{2}:\d{2}$""").matches(trimmed) ->
                trimmed.substring(0, 16) + ":00" + trimmed.substring(16)
            else -> trimmed
        }
        return runCatching { java.time.Instant.parse(normalized).toEpochMilli() }.getOrNull()
    }

    private fun normalizeEspnHexColor(raw: String): String? {
        val hex = raw.trim().removePrefix("#")
        if (hex.length != 6) return null
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return "#${hex.uppercase(Locale.ROOT)}"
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

    private fun getOrFetchStandingsJson(
        context: Context,
        leagueCode: String,
        nowMs: Long
    ): String? {
        val mem = memoryCache[leagueCode]
        if (mem?.standingsJson != null && (nowMs - mem.fetchedAtMs) < CACHE_TTL_MS) {
            return mem.standingsJson
        }
        val dir = File(context.applicationContext.filesDir, CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        val stFile = File(dir, "${leagueCode}_standings.json")
        val tsFile = File(dir, "${leagueCode}_standings_ts.txt")
        if (tsFile.exists() && stFile.exists()) {
            val diskTs = tsFile.readText().trim().toLongOrNull() ?: 0L
            if (nowMs - diskTs < CACHE_TTL_MS) {
                val cached = stFile.readText()
                memoryCache[leagueCode] = CachedLeagueData(diskTs, mem?.scoreboardJson, cached)
                return cached
            }
        }
        val fetched = httpGet("https://site.api.espn.com/apis/v2/sports/soccer/$leagueCode/standings")
        if (fetched == null) {
            return stFile.takeIf { it.exists() }?.readText()
        }
        runCatching {
            stFile.writeText(fetched)
            tsFile.writeText(nowMs.toString())
        }
        memoryCache[leagueCode] = CachedLeagueData(nowMs, mem?.scoreboardJson, fetched)
        return fetched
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

                    val gamesPlayedMax = maxOf(hStanding?.gamesPlayed ?: 0, aStanding?.gamesPlayed ?: 0)
                    val matchdayLabel = when {
                        noteHeadline.isNotBlank() -> translateRoundLabel(noteHeadline)
                        roundText.isNotBlank() && !roundText.equals("Standard", true) -> translateRoundLabel(roundText)
                        weekNum != null -> "Giornata $weekNum"
                        gamesPlayedMax > 0 -> "Giornata ${gamesPlayedMax + 1}"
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
            var gamesPlayed = 0
            val stats = entry.optJSONArray("stats")
            if (stats != null) {
                for (s in 0 until stats.length()) {
                    val stat = stats.optJSONObject(s) ?: continue
                    when (stat.optString("name")) {
                        "rank" -> rank = stat.optInt("value", 0).takeIf { it > 0 }
                        "gamesPlayed" -> gamesPlayed = stat.optInt("value", 0).coerceAtLeast(0)
                    }
                }
            }
            val resolvedRank = rank ?: (i + 1)
            val logos = team.optJSONArray("logos")
            val logoUrl = logos?.optJSONObject(0)?.optString("href")?.takeIf { it.startsWith("http") }
            val slugs = collectCandidateSlugs(team)
            val parsed = ParsedStandingsEntry(resolvedRank, logoUrl, gamesPlayed)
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

    internal fun translateRoundLabel(raw: String): String {
        val lower = raw.lowercase()
        return when {
            lower.contains("round of 16") || lower.contains("eighth") -> "Ottavi"
            lower.contains("quarter") -> "Quarti"
            lower.contains("semifinal") || lower.contains("semi-final") -> "Semifinale"
            lower.contains("third place") || lower.contains("3rd place") -> "Finale 3° posto"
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
