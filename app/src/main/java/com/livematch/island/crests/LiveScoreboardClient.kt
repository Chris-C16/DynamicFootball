package com.livematch.island.crests

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class EspnSingleSummaryMetadata(
    val leagueSlug: String,
    val competitionName: String,
    val competitionLogoUrl: String?,
    val matchdayOrRound: String,
    val isKnockout: Boolean,
    val candidate: EspnLiveMatchCandidate?
)

data class EspnScheduledMatchInfo(
    val espnEventId: String,
    val leagueCode: String,
    val competitionName: String,
    val homeTeam: String,
    val awayTeam: String,
    val kickoffAtMs: Long,
    val isLiveNow: Boolean,
    val liveCandidate: EspnLiveMatchCandidate?
)

object LiveScoreboardClient {

    private const val CONNECT_TIMEOUT_MS = 2800
    private const val READ_TIMEOUT_MS = 3200
    private const val ALL_SCOREBOARD_URL = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/scoreboard"
    private const val GLOBAL_SNAPSHOT_CACHE_MS = 15_000L

    @Volatile
    private var cachedGlobalAtMs: Long = 0L

    @Volatile
    private var cachedGlobalMatchesLive: List<EspnLiveMatchCandidate> = emptyList()

    @Volatile
    private var cachedGlobalMatchesAll: List<EspnLiveMatchCandidate> = emptyList()

    private val priorityFallbackLeagues = listOf(
        // Campionati & coppe italiane
        SupportedLeague("ita.1", "Serie A", "#0EA5E9", sortPriority = 1),
        SupportedLeague("ita.2", "Serie B", "#38BDF8", sortPriority = 2),
        SupportedLeague("ita.coppa_italia", "Coppa Italia", "#10B981", isKnockoutDefault = true, sortPriority = 3),
        SupportedLeague("ita.super_cup", "Supercoppa Italiana", "#10B981", isKnockoutDefault = true, sortPriority = 4),

        // Coppe europee & nazionali UEFA
        SupportedLeague("uefa.champions", "Champions League", "#2563EB", sortPriority = 5),
        SupportedLeague("uefa.europa", "Europa League", "#F97316", sortPriority = 6),
        SupportedLeague("uefa.europa.conf", "Conference League", "#10B981", sortPriority = 7),
        SupportedLeague("uefa.super_cup", "Supercoppa UEFA", "#3B82F6", isKnockoutDefault = true, sortPriority = 8),
        SupportedLeague("uefa.nations", "UEFA Nations League", "#2563EB", sortPriority = 9),

        // Top leghe europee + coppe/supercoppe nazionali
        SupportedLeague("esp.1", "La Liga", "#F43F5E", sortPriority = 10),
        SupportedLeague("esp.copa_del_rey", "Copa del Rey", "#E11D48", isKnockoutDefault = true, sortPriority = 11),
        SupportedLeague("esp.super_cup", "Supercoppa Spagnola", "#F59E0B", isKnockoutDefault = true, sortPriority = 12),
        SupportedLeague("esp.2", "LaLiga 2", "#FB7185", sortPriority = 13),

        SupportedLeague("eng.1", "Premier League", "#8B5CF6", sortPriority = 14),
        SupportedLeague("eng.fa", "FA Cup", "#EF4444", isKnockoutDefault = true, sortPriority = 15),
        SupportedLeague("eng.league_cup", "EFL Cup", "#10B981", isKnockoutDefault = true, sortPriority = 16),
        SupportedLeague("eng.charity", "Community Shield", "#EF4444", isKnockoutDefault = true, sortPriority = 17),
        SupportedLeague("eng.2", "Championship", "#A78BFA", sortPriority = 18),

        SupportedLeague("ger.1", "Bundesliga", "#EF4444", sortPriority = 19),
        SupportedLeague("ger.dfb_pokal", "DFB-Pokal", "#10B981", isKnockoutDefault = true, sortPriority = 20),
        SupportedLeague("ger.super_cup", "Supercoppa Tedesca", "#F59E0B", isKnockoutDefault = true, sortPriority = 21),

        SupportedLeague("fra.1", "Ligue 1", "#14B8A6", sortPriority = 22),
        SupportedLeague("fra.coupe_de_france", "Coppa di Francia", "#2563EB", isKnockoutDefault = true, sortPriority = 23),
        SupportedLeague("fra.super_cup", "Supercoppa Francese", "#38BDF8", isKnockoutDefault = true, sortPriority = 24),

        SupportedLeague("por.1", "Primeira Liga", "#16A34A", sortPriority = 25),
        SupportedLeague("ned.1", "Eredivisie", "#F97316", sortPriority = 26),

        // Resto del mondo & competizioni FIFA/CONMEBOL
        SupportedLeague("fifa.world", "Mondiali FIFA", "#F59E0B", isKnockoutDefault = true, sortPriority = 27),
        SupportedLeague("fifa.cwc", "Mondiale per Club", "#F59E0B", isKnockoutDefault = true, sortPriority = 28),
        SupportedLeague("conmebol.libertadores", "Copa Libertadores", "#EAB308", isKnockoutDefault = true, sortPriority = 29),
        SupportedLeague("usa.1", "MLS", "#EC4899", sortPriority = 30),
        SupportedLeague("arg.1", "Liga Profesional", "#0EA5E9", sortPriority = 31),
        SupportedLeague("bra.1", "Brasileirão", "#22C55E", sortPriority = 32),
        SupportedLeague("ksa.1", "Saudi Pro League", "#10B981", sortPriority = 33),
        SupportedLeague("fifa.friendly", "Amichevoli Internazionali", "#64748B", isKnockoutDefault = true, sortPriority = 34)
    )

    suspend fun fetchGlobalScoreboardQuickPool(includeFinished: Boolean = true): List<EspnLiveMatchCandidate> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if ((now - cachedGlobalAtMs) < GLOBAL_SNAPSHOT_CACHE_MS) {
            val cached = if (includeFinished) cachedGlobalMatchesAll else cachedGlobalMatchesLive
            if (cached.isNotEmpty()) return@withContext cached
        }
        val raw = httpGet(ALL_SCOREBOARD_URL) ?: return@withContext emptyList()
        val liveOnly = LeagueStandingsRepository.parseLiveMatchesFromGlobalScoreboardJson(raw, includeFinished = false)
        val withFinished = LeagueStandingsRepository.parseLiveMatchesFromGlobalScoreboardJson(raw, includeFinished = true)
        cachedGlobalMatchesLive = liveOnly
        cachedGlobalMatchesAll = withFinished
        cachedGlobalAtMs = System.currentTimeMillis()
        if (includeFinished) withFinished else liveOnly
    }

    suspend fun fetchPriorityFallbackPool(includeFinished: Boolean = true): List<EspnLiveMatchCandidate> = withContext(Dispatchers.IO) {
        coroutineScope {
            priorityFallbackLeagues.map { league ->
                async {
                    val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/${league.espnCode}/scoreboard")
                    if (raw.isNullOrBlank()) emptyList()
                    else LeagueStandingsRepository.parseLiveMatchesFromScoreboardJson(league, raw, includeFinished = includeFinished)
                }
            }.awaitAll().flatten()
        }
    }

    suspend fun fetchAllLiveMatches(): List<EspnLiveMatchCandidate> = withContext(Dispatchers.IO) {
        coroutineScope {
            val globalDeferred = async {
                fetchGlobalScoreboardQuickPool(includeFinished = false)
            }
            val perLeagueDeferreds = priorityFallbackLeagues.map { league ->
                async {
                    val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/${league.espnCode}/scoreboard")
                    if (raw.isNullOrBlank()) emptyList()
                    else LeagueStandingsRepository.parseLiveMatchesFromScoreboardJson(league, raw, includeFinished = false)
                }
            }

            val globalMatches = globalDeferred.await()
            val leagueMatches = perLeagueDeferreds.awaitAll().flatten()

            // Merge per-league (più dettagliato con logos/slug reali) + eventi extra da all/scoreboard
            val merged = LinkedHashMap<String, EspnLiveMatchCandidate>()
            for (m in leagueMatches) {
                merged[m.espnEventId] = m
            }
            val needsSummary = ArrayList<EspnLiveMatchCandidate>()
            for (gm in globalMatches) {
                if (!merged.containsKey(gm.espnEventId)) {
                    merged[gm.espnEventId] = gm
                    if (gm.competitionLogoUrl == null || gm.leagueCode == "all") {
                        needsSummary.add(gm)
                    }
                }
            }

            // Arricchisci eventuali gare extra da all/scoreboard tramite summary?event=<id>
            if (needsSummary.isNotEmpty()) {
                needsSummary.take(12).map { candidate ->
                    async {
                        val summary = fetchEventSummary(candidate.espnEventId, includeFinished = false)
                        if (summary != null) {
                            merged[candidate.espnEventId] = summary.candidate ?: candidate.copy(
                                leagueCode = summary.leagueSlug.ifBlank { candidate.leagueCode },
                                competitionName = summary.competitionName.ifBlank { candidate.competitionName },
                                competitionLogoUrl = summary.competitionLogoUrl ?: candidate.competitionLogoUrl,
                                matchdayOrRound = summary.matchdayOrRound.ifBlank { candidate.matchdayOrRound },
                                isKnockout = summary.isKnockout
                            )
                        }
                    }
                }.awaitAll()
            }

            merged.values.sortedWith(
                compareBy<EspnLiveMatchCandidate> { priorityForLeagueSlug(it.leagueCode, it.competitionName) }
                    .thenBy { it.competitionName }
                    .thenBy { it.homeTeam }
            )
        }
    }

    suspend fun fetchEventSummary(
        eventId: String,
        includeFinished: Boolean = true
    ): EspnSingleSummaryMetadata? = withContext(Dispatchers.IO) {
        val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/all/summary?event=$eventId")
            ?: return@withContext null
        try {
            val root = JSONObject(raw)
            val header = root.optJSONObject("header") ?: return@withContext null
            val leagueObj = header.optJSONObject("league")
            val slug = leagueObj?.optString("slug").orEmpty().trim()
            val rawName = leagueObj?.optString("name").orEmpty().trim()
            val translatedName = translateTournamentName(rawName, slug)
            val resolvedSlug = slug.ifBlank { LeagueLogoRepository.resolveSlug(null, translatedName).orEmpty() }
            val logoUrl = extractPreferredLogoUrl(leagueObj?.optJSONArray("logos"))
                ?: LeagueLogoRepository.fallbackLogoUrlForSlug(resolvedSlug)
            val weekNum = header.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }
                ?: root.optJSONObject("gameInfo")?.optInt("week", 0)?.takeIf { it > 0 }

            val comps = header.optJSONArray("competitions")
            val comp = comps?.optJSONObject(0)
            val roundText = comp?.optJSONObject("type")?.optString("text").orEmpty()
            val noteHeadline = comp?.optJSONArray("notes")?.optJSONObject(0)?.optString("headline").orEmpty()
            val roundLabel = when {
                noteHeadline.isNotBlank() -> LeagueStandingsRepository.translateRoundLabel(noteHeadline)
                roundText.isNotBlank() && !roundText.equals("Standard", true) ->
                    LeagueStandingsRepository.translateRoundLabel(roundText)
                weekNum != null -> "Giornata $weekNum"
                else -> ""
            }
            val isKo = isKnockoutTournament(slug, translatedName, roundLabel)
            val parsedCandidateRaw = comp?.let {
                LeagueStandingsRepository.parseSingleCompetitionObject(
                    eventId = eventId,
                    comp = it,
                    leagueCode = slug.ifBlank { "all" },
                    competitionName = translatedName,
                    accentHex = LeagueStandingsRepository.accentForCompetition(translatedName),
                    competitionLogoUrl = logoUrl,
                    weekNum = weekNum,
                    isKnockoutDefault = isKo,
                    includeFinished = includeFinished
                )
            }
            val parsedCandidate = if (parsedCandidateRaw != null) {
                val hasBlankEvents = parsedCandidateRaw.events.isEmpty() ||
                    parsedCandidateRaw.events.any { it.description.isBlank() || it.description == "Gol" }
                if (hasBlankEvents) {
                    val competitors = comp.optJSONArray("competitors")
                    var hId = ""
                    var aId = ""
                    if (competitors != null) {
                        for (c in 0 until competitors.length()) {
                            val item = competitors.optJSONObject(c) ?: continue
                            val tid = item.optString("id").ifBlank { item.optJSONObject("team")?.optString("id").orEmpty() }
                            when (item.optString("homeAway")) {
                                "home" -> hId = tid
                                "away" -> aId = tid
                            }
                        }
                    }
                    val keyEvents = LeagueStandingsRepository.parseEspnKeyEvents(
                        keyEvents = root.optJSONArray("keyEvents"),
                        homeId = hId,
                        awayId = aId
                    )
                    val keyNamed = keyEvents.count { it.description.isNotBlank() && it.description != "Gol" }
                    val rawNamed = parsedCandidateRaw.events.count { it.description.isNotBlank() && it.description != "Gol" }
                    if (keyEvents.isNotEmpty() && (parsedCandidateRaw.events.isEmpty() || keyNamed > rawNamed)) {
                        parsedCandidateRaw.copy(events = keyEvents)
                    } else {
                        parsedCandidateRaw
                    }
                } else {
                    parsedCandidateRaw
                }
            } else {
                null
            }

            EspnSingleSummaryMetadata(
                leagueSlug = slug,
                competitionName = translatedName,
                competitionLogoUrl = logoUrl,
                matchdayOrRound = roundLabel,
                isKnockout = isKo,
                candidate = parsedCandidate
            )
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchSingleEventUpdate(
        leagueSlug: String?,
        eventId: String
    ): EspnLiveMatchCandidate? = withContext(Dispatchers.IO) {
        if (!leagueSlug.isNullOrBlank() && leagueSlug != "all") {
            val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/$leagueSlug/scoreboard")
            if (!raw.isNullOrBlank()) {
                val matchedLeague = priorityFallbackLeagues.firstOrNull { it.espnCode == leagueSlug }
                    ?: SupportedLeague(
                        espnCode = leagueSlug,
                        displayName = translateTournamentName("", leagueSlug),
                        accentHex = LeagueStandingsRepository.accentForCompetition(leagueSlug),
                        isKnockoutDefault = isKnockoutTournament(leagueSlug, "", "")
                    )
                val list = LeagueStandingsRepository.parseLiveMatchesFromScoreboardJson(
                    league = matchedLeague,
                    scoreboardRaw = raw,
                    includeFinished = true
                )
                list.firstOrNull { it.espnEventId == eventId }?.let { return@withContext it }
            }
        }
        fetchEventSummary(eventId, includeFinished = true)?.candidate
    }

    suspend fun findMatchScheduleForKickoff(
        homeTeam: String,
        awayTeam: String
    ): EspnScheduledMatchInfo? = withContext(Dispatchers.IO) {
        val globalRaw = httpGet(ALL_SCOREBOARD_URL)
        if (!globalRaw.isNullOrBlank()) {
            val scheduledGlobal = LeagueStandingsRepository.parseScheduledMatchesFromScoreboardJson(globalRaw)
            scheduledGlobal.firstOrNull { s ->
                MatchAutoEnricher.teamsMatchFuzzy(homeTeam, s.homeTeam) &&
                    MatchAutoEnricher.teamsMatchFuzzy(awayTeam, s.awayTeam)
            }?.let { return@withContext it }
        }

        // Fallback across top domestic/UEFA leagues if omitted from /all/scoreboard
        coroutineScope {
            val topLeagues = priorityFallbackLeagues.take(15)
            val hits = topLeagues.map { league ->
                async {
                    val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/${league.espnCode}/scoreboard")
                        ?: return@async null
                    val parsed = LeagueStandingsRepository.parseScheduledMatchesFromScoreboardJson(
                        scoreboardRaw = raw,
                        leagueSlugOverride = league.espnCode
                    )
                    parsed.firstOrNull { s ->
                        MatchAutoEnricher.teamsMatchFuzzy(homeTeam, s.homeTeam) &&
                            MatchAutoEnricher.teamsMatchFuzzy(awayTeam, s.awayTeam)
                    }
                }
            }.awaitAll()
            hits.firstOrNull { it != null }
        }
    }

    fun extractPreferredLogoUrl(logosArr: JSONArray?): String? {
        if (logosArr == null || logosArr.length() == 0) return null
        var firstHref: String? = null
        for (i in 0 until logosArr.length()) {
            val obj = logosArr.optJSONObject(i) ?: continue
            val href = LeagueLogoRepository.normalizeLogoUrl(obj.optString("href")) ?: continue
            if (LeagueLogoRepository.isGenericPlaceholderUrl(href)) continue
            if (firstHref == null) firstHref = href
            val relArr = obj.optJSONArray("rel")
            if (relArr != null) {
                for (r in 0 until relArr.length()) {
                    if (relArr.optString(r).equals("dark", ignoreCase = true)) {
                        return href
                    }
                }
            }
        }
        return firstHref
    }

    fun translateTournamentName(rawName: String, leagueSlug: String): String {
        val slugLower = leagueSlug.trim().lowercase(Locale.ROOT)
        priorityFallbackLeagues.firstOrNull { it.espnCode == slugLower }?.let { return it.displayName }

        val lower = rawName.lowercase(Locale.ROOT)
        return when {
            lower.contains("italian serie a") -> "Serie A"
            lower.contains("italian serie b") -> "Serie B"
            lower.contains("spanish laliga") || lower == "laliga" -> "La Liga"
            lower.contains("spanish supercop") || lower.contains("supercopa de espa") -> "Supercoppa Spagnola"
            lower.contains("italian supercup") || lower.contains("supercoppa italiana") -> "Supercoppa Italiana"
            lower.contains("english premier league") -> "Premier League"
            lower.contains("german bundesliga") -> "Bundesliga"
            lower.contains("french ligue 1") -> "Ligue 1"
            lower.contains("uefa champions") -> "Champions League"
            lower.contains("uefa europa conference") || lower.contains("uefa conference") -> "Conference League"
            lower.contains("uefa europa league") -> "Europa League"
            lower.contains("copa del rey") -> "Copa del Rey"
            lower.contains("coppa italia") -> "Coppa Italia"
            rawName.isNotBlank() -> rawName
            slugLower.isNotBlank() -> slugLower.replace('.', ' ').uppercase(Locale.ROOT)
            else -> "Calcio Live"
        }
    }

    fun isKnockoutTournament(leagueSlug: String, compName: String, roundLabel: String): Boolean {
        val slug = leagueSlug.lowercase(Locale.ROOT)
        val name = compName.lowercase(Locale.ROOT)
        val round = roundLabel.lowercase(Locale.ROOT)
        val slugIsCup = slug.contains("cup") || slug.contains("copa") ||
            slug.contains("coppa") || slug.contains("pokal") ||
            slug.contains("coupe") || slug.contains("charity") ||
            slug.contains("friendly") || slug.contains("cwc") ||
            slug.contains("libertadores")
        val nameIsCup = name.contains("coppa") || name.contains("supercop") ||
            name.contains("cup") || name.contains("copa") ||
            name.contains("pokal") || name.contains("coupe") ||
            name.contains("shield") || name.contains("amichevol")
        val roundIsKo = round.contains("ottavi") || round.contains("quarti") ||
            round.contains("semifinale") || round.contains("finale") ||
            round.contains("3°/4°") || round.contains("playoff")
        return slugIsCup || nameIsCup || roundIsKo
    }

    fun inferSlugFromUidOrSeason(uid: String, seasonSlug: String): String {
        val s = seasonSlug.lowercase(Locale.ROOT)
        val seasonSlugResult = when {
            s.contains("italian-serie-a") -> "ita.1"
            s.contains("italian-serie-b") -> "ita.2"
            s.contains("laliga2") || s.contains("segunda") -> "esp.2"
            s.contains("laliga") -> "esp.1"
            s.contains("english-premier-league") -> "eng.1"
            s.contains("german-bundesliga") -> "ger.1"
            s.contains("french-ligue-1") || s.contains("ligue-1") -> "fra.1"
            s.contains("champions-league") -> "uefa.champions"
            s.contains("europa-league") -> "uefa.europa"
            s.contains("conference-league") -> "uefa.europa.conf"
            s.contains("italian-supercup") || s.contains("supercoppa-italiana") -> "ita.super_cup"
            s.contains("supercopa") || s.contains("spanish-super") -> "esp.super_cup"
            s.contains("coppa-italia") -> "ita.coppa_italia"
            s.contains("copa-del-rey") -> "esp.copa_del_rey"
            s.contains("fa-cup") -> "eng.fa"
            s.contains("efl-cup") || s.contains("carabao-cup") -> "eng.league_cup"
            s.contains("dfb-pokal") -> "ger.dfb_pokal"
            s.contains("coupe-de-france") -> "fra.coupe_de_france"
            s.contains("mls") || s.contains("major-league-soccer") -> "usa.1"
            else -> ""
        }
        if (seasonSlugResult.isNotBlank()) return seasonSlugResult

        val leagueId = Regex("""~l:(\d+)""").find(uid)?.groupValues?.get(1)
        when (leagueId) {
            "730" -> return "ita.1"
            "3931" -> return "ita.2"
            "3956" -> return "ita.coppa_italia"
            "8103" -> return "ita.super_cup"
            "740" -> return "esp.1"
            "3921" -> return "esp.2"
            "3951" -> return "esp.copa_del_rey"
            "8102" -> return "esp.super_cup"
            "700" -> return "eng.1"
            "3914" -> return "eng.2"
            "3918" -> return "eng.fa"
            "3920" -> return "eng.league_cup"
            "720" -> return "ger.1"
            "3954" -> return "ger.dfb_pokal"
            "710" -> return "fra.1"
            "3952" -> return "fra.coupe_de_france"
            "775" -> return "uefa.champions"
            "776" -> return "uefa.europa"
            "20296" -> return "uefa.europa.conf"
            "5462" -> return "uefa.super_cup"
            "2395" -> return "uefa.nations"
            "715" -> return "por.1"
            "725" -> return "ned.1"
            "770" -> return "usa.1"
        }
        return "all"
    }

    fun priorityForLeagueSlug(slug: String, compName: String): Int {
        val cleanSlug = slug.lowercase(Locale.ROOT)
        priorityFallbackLeagues.firstOrNull { it.espnCode == cleanSlug }?.let { return it.sortPriority }
        val lower = compName.lowercase(Locale.ROOT)
        return when {
            lower.contains("serie a") -> 1
            lower.contains("serie b") -> 2
            lower.contains("coppa italia") -> 3
            lower.contains("supercoppa italiana") -> 4
            lower.contains("champions") -> 5
            lower.contains("europa league") -> 6
            lower.contains("conference") -> 7
            lower.contains("la liga") -> 10
            lower.contains("supercoppa spagnola") -> 12
            lower.contains("premier league") -> 14
            lower.contains("bundesliga") -> 19
            lower.contains("ligue 1") -> 22
            else -> 60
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
