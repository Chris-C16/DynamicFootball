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
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class SupportedLeague(
    val espnCode: String,
    val displayName: String,
    val accentHex: String,
    val isKnockoutDefault: Boolean = false,
    val priority: Int = 50
)

data class EspnLiveScorer(
    val side: EventSide,
    val minuteDisplay: String,
    val minuteSortValue: Int,
    val description: String,
    val isRedCard: Boolean = false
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
    val competitionLogoUrl: String? = null
)

private data class GlobalLeagueMeta(
    val id: String,
    val slug: String,
    val displayName: String,
    val accentHex: String,
    val logoUrl: String?,
    val isKnockoutDefault: Boolean,
    val priority: Int,
    val weekNumber: Int?
)

object LiveScoreboardClient {

    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 6000
    private const val GLOBAL_SCOREBOARD_URL = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/scoreboard"

    val supportedLeagues = listOf(
        // Priorita 1: Italia (Campionati + Coppe)
        SupportedLeague("ita.1", "Serie A", "#0EA5E9", isKnockoutDefault = false, priority = 10),
        SupportedLeague("ita.2", "Serie B", "#38BDF8", isKnockoutDefault = false, priority = 11),
        SupportedLeague("ita.coppa_italia", "Coppa Italia", "#10B981", isKnockoutDefault = true, priority = 12),
        SupportedLeague("ita.super_cup", "Supercoppa Italiana", "#10B981", isKnockoutDefault = true, priority = 13),

        // Priorita 2: Coppe Europee per Club
        SupportedLeague("uefa.champions", "Champions League", "#2563EB", isKnockoutDefault = false, priority = 20),
        SupportedLeague("uefa.europa", "Europa League", "#F97316", isKnockoutDefault = false, priority = 21),
        SupportedLeague("uefa.europa.conf", "Conference League", "#10B981", isKnockoutDefault = false, priority = 22),
        SupportedLeague("uefa.super_cup", "Supercoppa UEFA", "#3B82F6", isKnockoutDefault = true, priority = 23),

        // Priorita 3: Top Campionati Europei e Seconde Divisioni
        SupportedLeague("eng.1", "Premier League", "#8B5CF6", isKnockoutDefault = false, priority = 30),
        SupportedLeague("esp.1", "La Liga", "#FF3B4E", isKnockoutDefault = false, priority = 31),
        SupportedLeague("ger.1", "Bundesliga", "#EF4444", isKnockoutDefault = false, priority = 32),
        SupportedLeague("fra.1", "Ligue 1", "#14B8A6", isKnockoutDefault = false, priority = 33),
        SupportedLeague("eng.2", "Championship", "#7C3AED", isKnockoutDefault = false, priority = 34),
        SupportedLeague("esp.2", "LaLiga 2", "#FB7185", isKnockoutDefault = false, priority = 35),
        SupportedLeague("por.1", "Primeira Liga", "#22C55E", isKnockoutDefault = false, priority = 36),
        SupportedLeague("ned.1", "Eredivisie", "#F97316", isKnockoutDefault = false, priority = 37),

        // Priorita 4: Coppe e Supercoppe Nazionali
        SupportedLeague("eng.fa", "FA Cup", "#EF4444", isKnockoutDefault = true, priority = 40),
        SupportedLeague("eng.league_cup", "EFL Cup", "#0EA5E9", isKnockoutDefault = true, priority = 41),
        SupportedLeague("eng.charity", "Community Shield", "#F59E0B", isKnockoutDefault = true, priority = 42),
        SupportedLeague("esp.copa_del_rey", "Copa del Rey", "#E11D48", isKnockoutDefault = true, priority = 43),
        SupportedLeague("esp.super_cup", "Supercopa de España", "#F59E0B", isKnockoutDefault = true, priority = 44),
        SupportedLeague("ger.dfb_pokal", "DFB-Pokal", "#16A34A", isKnockoutDefault = true, priority = 45),
        SupportedLeague("ger.super_cup", "DFL-Supercup", "#F59E0B", isKnockoutDefault = true, priority = 46),
        SupportedLeague("fra.coupe_de_france", "Coupe de France", "#2563EB", isKnockoutDefault = true, priority = 47),
        SupportedLeague("fra.super_cup", "Trophée des Champions", "#F59E0B", isKnockoutDefault = true, priority = 48),

        // Priorita 5: Nazionali, Mondiali, Altri Campionati
        SupportedLeague("fifa.world", "Mondiali", "#F59E0B", isKnockoutDefault = false, priority = 50),
        SupportedLeague("fifa.cwc", "Mondiale per Club", "#EAB308", isKnockoutDefault = true, priority = 51),
        SupportedLeague("uefa.nations", "Nations League", "#2563EB", isKnockoutDefault = false, priority = 52),
        SupportedLeague("conmebol.libertadores", "Copa Libertadores", "#EAB308", isKnockoutDefault = false, priority = 53),
        SupportedLeague("usa.1", "MLS", "#EC4899", isKnockoutDefault = false, priority = 60),
        SupportedLeague("bra.1", "Brasileirão", "#22C55E", isKnockoutDefault = false, priority = 61),
        SupportedLeague("arg.1", "Liga Profesional", "#38BDF8", isKnockoutDefault = false, priority = 62),
        SupportedLeague("ksa.1", "Saudi Pro League", "#16A34A", isKnockoutDefault = false, priority = 63),
        SupportedLeague("fifa.friendly", "Amichevole Internazionale", "#94A3B8", isKnockoutDefault = true, priority = 65)
    )

    private val leagueBySlug = supportedLeagues.associateBy { it.espnCode.lowercase(Locale.ROOT) }

    private val prioritySupplementSlugs = listOf(
        "ita.1", "ita.2", "ita.coppa_italia", "ita.super_cup",
        "uefa.champions", "uefa.europa", "uefa.europa.conf", "uefa.super_cup"
    )

    fun leagueForSlug(slug: String?): SupportedLeague? {
        val clean = slug?.trim()?.lowercase(Locale.ROOT) ?: return null
        return leagueBySlug[clean]
    }

    fun slugForCompetitionName(name: String): String? {
        val lower = name.trim().lowercase(Locale.ROOT)
        if (lower.isBlank()) return null
        return supportedLeagues.firstOrNull { lower.contains(it.displayName.lowercase(Locale.ROOT)) }?.espnCode
            ?: when {
                lower.contains("laliga") || lower.contains("la liga") -> "esp.1"
                lower.contains("supercoppa") && lower.contains("uefa") -> "uefa.super_cup"
                lower.contains("supercoppa") -> "ita.super_cup"
                lower.contains("fa cup") -> "eng.fa"
                lower.contains("efl") || lower.contains("carabao") -> "eng.league_cup"
                lower.contains("copa del rey") -> "esp.copa_del_rey"
                lower.contains("dfb") -> "ger.dfb_pokal"
                lower.contains("coupe de france") -> "fra.coupe_de_france"
                else -> null
            }
    }

    fun accentForCompetition(name: String, slug: String? = null): String {
        leagueForSlug(slug)?.let { return it.accentHex }
        val lower = name.lowercase(Locale.ROOT)
        return supportedLeagues.firstOrNull { lower.contains(it.displayName.lowercase(Locale.ROOT)) }?.accentHex
            ?: when {
                lower.contains("serie b") -> "#38BDF8"
                lower.contains("laliga") || lower.contains("la liga") -> "#FF3B4E"
                lower.contains("conference") -> "#10B981"
                lower.contains("champions") -> "#2563EB"
                lower.contains("europa") -> "#F97316"
                lower.contains("supercoppa") || lower.contains("super cup") || lower.contains("coppa") -> "#F59E0B"
                lower.contains("mls") -> "#EC4899"
                else -> "#38BDF8"
            }
    }

    fun fallbackLogoUrlForSlug(slug: String?): String? = null

    fun priorityForCandidate(leagueCode: String, competitionName: String): Int {
        leagueForSlug(leagueCode)?.let { return it.priority }
        slugForCompetitionName(competitionName)?.let { matched ->
            leagueForSlug(matched)?.let { return it.priority }
        }
        return 100
    }

    suspend fun fetchAllLiveMatches(context: Context? = null): List<EspnLiveMatchCandidate> = withContext(Dispatchers.IO) {
        val rawAll = httpGet(GLOBAL_SCOREBOARD_URL)
        val mergedByKey = LinkedHashMap<String, EspnLiveMatchCandidate>()

        if (!rawAll.isNullOrBlank()) {
            val globalParsed = parseLiveMatchesFromGlobalScoreboardJson(rawAll, includeFinal = false)
            for (c in globalParsed) {
                mergedByKey["${c.leagueCode}:${c.espnEventId}"] = c
            }

            // Alcuni tornei italiani/europei potrebbero mancare dal feed globale evidenziato da ESPN:
            // integriamo solo quelli assenti tra gli slug prioritari.
            val coveredSlugs = globalParsed.map { it.leagueCode.lowercase(Locale.ROOT) }.toSet()
            val missingPriority = prioritySupplementSlugs.mapNotNull { slug ->
                leagueBySlug[slug]?.takeIf { slug !in coveredSlugs }
            }
            if (missingPriority.isNotEmpty()) {
                val extras = coroutineScope {
                    missingPriority.map { league ->
                        async {
                            val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/${league.espnCode}/scoreboard")
                            if (raw.isNullOrBlank()) emptyList()
                            else parseLiveMatchesFromScoreboardJson(league, raw, includeFinal = false)
                        }
                    }.awaitAll().flatten()
                }
                for (c in extras) {
                    mergedByKey.putIfAbsent("${c.leagueCode}:${c.espnEventId}", c)
                }
            }
        }

        // Fallback esteso su tutti i campionati, coppe e supercoppe supportati se all/scoreboard fallisce o e vuoto
        if (mergedByKey.isEmpty()) {
            val fallbackList = coroutineScope {
                supportedLeagues.map { league ->
                    async {
                        val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/${league.espnCode}/scoreboard")
                        if (raw.isNullOrBlank()) emptyList()
                        else parseLiveMatchesFromScoreboardJson(league, raw, includeFinal = false)
                    }
                }.awaitAll().flatten()
            }
            for (c in fallbackList) {
                mergedByKey.putIfAbsent("${c.leagueCode}:${c.espnEventId}", c)
            }
        }

        val initialList = mergedByKey.values.toList()
        if (context == null || initialList.isEmpty()) {
            return@withContext initialList.sortedWith(
                compareBy<EspnLiveMatchCandidate>(
                    { priorityForCandidate(it.leagueCode, it.competitionName) },
                    { it.competitionName },
                    { it.homeTeam }
                )
            )
        }

        // Arricchisce con classifiche (cache 6h) per campionati non knockout e mette in cache i loghi torneo
        val appCtx = context.applicationContext
        val leagueSlugsNeedingData = initialList
            .mapNotNull { c -> c.leagueCode.takeIf { it.isNotBlank() && it != "soccer.unknown" } }
            .distinct()

        val standingsByLeague = coroutineScope {
            leagueSlugsNeedingData.map { slug ->
                async {
                    slug to LeagueStandingsRepository.getStandingsSnapshotIfApplicable(appCtx, slug)
                }
            }.awaitAll().toMap()
        }

        coroutineScope {
            initialList
                .distinctBy { it.leagueCode to it.competitionLogoUrl }
                .filter { !it.competitionLogoUrl.isNullOrBlank() }
                .take(12)
                .map { c ->
                    async {
                        CompetitionLogoRepository.getOrFetchLogo(
                            context = appCtx,
                            leagueSlug = c.leagueCode,
                            competitionName = c.competitionName,
                            preferredLogoUrl = c.competitionLogoUrl
                        )
                    }
                }.awaitAll()
        }

        val enriched = initialList.map { c ->
            val st = standingsByLeague[c.leagueCode]
            if (st == null || c.isKnockout) {
                c
            } else {
                val hEntry = st.findTeam(c.homeTeam)
                val aEntry = st.findTeam(c.awayTeam)
                val resolvedRound = c.matchdayOrRound.ifBlank {
                    st.inferMatchdayLabel(hEntry?.gamesPlayed, aEntry?.gamesPlayed).orEmpty()
                }
                c.copy(
                    homeRank = c.homeRank ?: hEntry?.rank,
                    awayRank = c.awayRank ?: aEntry?.rank,
                    matchdayOrRound = resolvedRound
                )
            }
        }

        enriched.sortedWith(
            compareBy<EspnLiveMatchCandidate>(
                { priorityForCandidate(it.leagueCode, it.competitionName) },
                { it.competitionName },
                { it.homeTeam }
            )
        )
    }

    suspend fun fetchMatchStatusByEvent(
        context: Context,
        leagueSlug: String,
        eventId: String
    ): EspnLiveMatchCandidate? = withContext(Dispatchers.IO) {
        val cleanSlug = leagueSlug.trim().ifBlank { "all" }
        val known = leagueForSlug(cleanSlug)

        val candidates: List<EspnLiveMatchCandidate> = if (cleanSlug != "all" && cleanSlug != "soccer.unknown") {
            val raw = httpGet("https://site.api.espn.com/apis/site/v2/sports/soccer/$cleanSlug/scoreboard")
            if (!raw.isNullOrBlank()) {
                if (known != null) {
                    parseLiveMatchesFromScoreboardJson(known, raw, includeFinal = true)
                } else {
                    parseLiveMatchesFromGlobalScoreboardJson(raw, includeFinal = true, defaultLeagueSlug = cleanSlug)
                }
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }.ifEmpty {
            val rawAll = httpGet(GLOBAL_SCOREBOARD_URL)
            if (!rawAll.isNullOrBlank()) {
                parseLiveMatchesFromGlobalScoreboardJson(rawAll, includeFinal = true)
            } else {
                emptyList()
            }
        }

        val found = candidates.firstOrNull { it.espnEventId == eventId } ?: return@withContext null
        if (found.isKnockout) return@withContext found

        val st = LeagueStandingsRepository.getStandingsSnapshotIfApplicable(context.applicationContext, found.leagueCode)
            ?: return@withContext found
        val hEntry = st.findTeam(found.homeTeam)
        val aEntry = st.findTeam(found.awayTeam)
        val resolvedRound = found.matchdayOrRound.ifBlank {
            st.inferMatchdayLabel(hEntry?.gamesPlayed, aEntry?.gamesPlayed).orEmpty()
        }
        found.copy(
            homeRank = found.homeRank ?: hEntry?.rank,
            awayRank = found.awayRank ?: aEntry?.rank,
            matchdayOrRound = resolvedRound
        )
    }

    internal fun parseLiveMatchesFromGlobalScoreboardJson(
        scoreboardRaw: String,
        includeFinal: Boolean = false,
        defaultLeagueSlug: String = "soccer.unknown"
    ): List<EspnLiveMatchCandidate> {
        if (scoreboardRaw.isBlank()) return emptyList()
        val results = ArrayList<EspnLiveMatchCandidate>()
        try {
            val root = JSONObject(scoreboardRaw)
            val leaguesArr = root.optJSONArray("leagues")
            val leaguesById = HashMap<String, GlobalLeagueMeta>()
            val leaguesBySlug = HashMap<String, GlobalLeagueMeta>()

            if (leaguesArr != null) {
                for (i in 0 until leaguesArr.length()) {
                    val lObj = leaguesArr.optJSONObject(i) ?: continue
                    val meta = buildLeagueMetaFromJson(lObj, fallbackSlug = defaultLeagueSlug, fallbackWeek = null)
                    if (meta.id.isNotBlank()) leaguesById[meta.id] = meta
                    if (meta.slug.isNotBlank()) leaguesBySlug[meta.slug.lowercase(Locale.ROOT)] = meta
                }
            }

            val rootWeek = root.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }
            val defaultMeta = leaguesBySlug.values.firstOrNull()
            val events = root.optJSONArray("events") ?: return emptyList()

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val comps = ev.optJSONArray("competitions") ?: continue
                val comp = comps.optJSONObject(0) ?: continue

                val evLeagueObj = ev.optJSONObject("league") ?: comp.optJSONObject("league")
                val uidLeagueId = Regex("""~l:(\d+)""").find(ev.optString("uid"))?.groupValues?.get(1)
                    ?: Regex("""~l:(\d+)""").find(comp.optString("uid"))?.groupValues?.get(1)

                val explicitSlug = evLeagueObj?.optString("slug")
                    ?.ifBlank { ev.optString("leagueSlug") }
                    ?.takeIf { it.isNotBlank() }

                val matchedMeta = explicitSlug?.let { leaguesBySlug[it.lowercase(Locale.ROOT)] }
                    ?: uidLeagueId?.let { leaguesById[it] }
                    ?: evLeagueObj?.let { buildLeagueMetaFromJson(it, explicitSlug ?: defaultLeagueSlug, rootWeek) }
                    ?: defaultMeta

                val resolvedSlug = matchedMeta?.slug ?: explicitSlug ?: defaultLeagueSlug
                val knownSpec = leagueForSlug(resolvedSlug)
                val compName = knownSpec?.displayName
                    ?: matchedMeta?.displayName
                    ?: evLeagueObj?.optString("name")
                    ?: "Calcio Live"
                val accentHex = knownSpec?.accentHex ?: accentForCompetition(compName, resolvedSlug)
                val isKoDefault = knownSpec?.isKnockoutDefault ?: matchedMeta?.isKnockoutDefault ?: false
                val compLogoUrl = matchedMeta?.logoUrl ?: extractBestLogoUrl(evLeagueObj) ?: extractBestLogoUrl(comp)

                parseEventCandidate(
                    ev = ev,
                    comp = comp,
                    leagueCode = resolvedSlug,
                    competitionName = compName,
                    competitionAccentHex = accentHex,
                    competitionLogoUrl = compLogoUrl,
                    isKnockoutDefault = isKoDefault,
                    weekNum = ev.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }
                        ?: matchedMeta?.weekNumber
                        ?: rootWeek,
                    includeFinal = includeFinal,
                    indexFallback = i
                )?.let { results.add(it) }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    internal fun parseLiveMatchesFromScoreboardJson(
        league: SupportedLeague,
        scoreboardRaw: String,
        includeFinal: Boolean = false
    ): List<EspnLiveMatchCandidate> {
        if (scoreboardRaw.isBlank()) return emptyList()
        val results = ArrayList<EspnLiveMatchCandidate>()
        try {
            val root = JSONObject(scoreboardRaw)
            val weekNum = root.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 }
            val leagueLogoUrl = extractBestLogoUrl(root.optJSONArray("leagues")?.optJSONObject(0))
            val events = root.optJSONArray("events") ?: return emptyList()

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val comps = ev.optJSONArray("competitions") ?: continue
                val comp = comps.optJSONObject(0) ?: continue

                parseEventCandidate(
                    ev = ev,
                    comp = comp,
                    leagueCode = league.espnCode,
                    competitionName = league.displayName,
                    competitionAccentHex = league.accentHex,
                    competitionLogoUrl = leagueLogoUrl ?: extractBestLogoUrl(comp),
                    isKnockoutDefault = league.isKnockoutDefault,
                    weekNum = ev.optJSONObject("week")?.optInt("number", 0)?.takeIf { it > 0 } ?: weekNum,
                    includeFinal = includeFinal,
                    indexFallback = i
                )?.let { results.add(it) }
            }
        } catch (_: Throwable) {
        }
        return results
    }

    private fun buildLeagueMetaFromJson(
        lObj: JSONObject,
        fallbackSlug: String,
        fallbackWeek: Int?
    ): GlobalLeagueMeta {
        val id = lObj.optString("id").trim()
        val slug = lObj.optString("slug").trim().ifBlank { fallbackSlug }
        val known = leagueForSlug(slug)
        val rawName = lObj.optString("shortName")
            .ifBlank { lObj.optString("name") }
            .ifBlank { lObj.optString("abbreviation") }
            .trim()
        val displayName = known?.displayName ?: rawName.ifBlank { slug }
        val accentHex = known?.accentHex ?: accentForCompetition(displayName, slug)
        val isTournament = lObj.optBoolean("isTournament", false)
        val week = lObj.optJSONObject("calendar")?.let { null }
            ?: fallbackWeek
        return GlobalLeagueMeta(
            id = id,
            slug = slug,
            displayName = displayName,
            accentHex = accentHex,
            logoUrl = extractBestLogoUrl(lObj),
            isKnockoutDefault = known?.isKnockoutDefault ?: isTournament,
            priority = known?.priority ?: 100,
            weekNumber = week
        )
    }

    private fun parseEventCandidate(
        ev: JSONObject,
        comp: JSONObject,
        leagueCode: String,
        competitionName: String,
        competitionAccentHex: String,
        competitionLogoUrl: String?,
        isKnockoutDefault: Boolean,
        weekNum: Int?,
        includeFinal: Boolean,
        indexFallback: Int
    ): EspnLiveMatchCandidate? {
        val eventId = ev.optString("id").ifBlank { "${leagueCode}_$indexFallback" }
        val statusObj = comp.optJSONObject("status") ?: ev.optJSONObject("status") ?: return null
        val typeObj = statusObj.optJSONObject("type") ?: return null
        val state = typeObj.optString("state").lowercase(Locale.ROOT)
        val statusName = typeObj.optString("name").uppercase(Locale.ROOT)

        val isFinalStatus = state == "post" || statusName.contains("FINAL") || statusName.contains("FULL_TIME")
        val isLiveStatus = state == "in" && !isFinalStatus
        if (!isLiveStatus && !(includeFinal && isFinalStatus)) {
            return null
        }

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

        val displayClock = statusObj.optString("displayClock").trim()
        val clockSecs = statusObj.optDouble("clock", 0.0)
        val (period, min, added) = parseEspnClockAndPeriod(state, statusName, displayClock, clockSecs)
        val minuteDisplay = MatchClock.formatMinuteLabel(min, added, period)

        val roundText = comp.optJSONObject("type")?.optString("text").orEmpty()
        val noteHeadline = comp.optJSONArray("notes")?.optJSONObject(0)?.optString("headline").orEmpty()
        val seasonTypeName = ev.optJSONObject("season")?.optString("type")?.takeIf {
            !it.equals("1", true) && !it.equals("2", true) && !it.contains("Regular", true)
        }.orEmpty()

        val rawRoundCandidate = when {
            noteHeadline.isNotBlank() -> noteHeadline
            roundText.isNotBlank() && !roundText.equals("Standard", true) -> roundText
            seasonTypeName.isNotBlank() -> seasonTypeName
            else -> ""
        }
        val translatedRound = if (rawRoundCandidate.isNotBlank()) translateRoundLabel(rawRoundCandidate, weekNum) else ""
        val isKnockoutRound = isKnockoutStageLabel(translatedRound) || isKnockoutStageLabel(rawRoundCandidate)
        val isKnockout = isKnockoutDefault || isKnockoutRound
        val matchdayLabel = when {
            translatedRound.isNotBlank() -> translatedRound
            !isKnockout && weekNum != null -> "Giornata $weekNum"
            else -> ""
        }

        val homeRank = homeObj.optJSONObject("curatedRank")?.optInt("current", 0)?.takeIf { it > 0 }
            ?: homeObj.optInt("rank", 0).takeIf { it > 0 }
        val awayRank = awayObj.optJSONObject("curatedRank")?.optInt("current", 0)?.takeIf { it > 0 }
            ?: awayObj.optInt("rank", 0).takeIf { it > 0 }

        val hLogo = extractTeamLogoUrl(hTeamObj)
        val aLogo = extractTeamLogoUrl(aTeamObj)
        val hColor = normalizeEspnHexColor(hTeamObj.optString("color"))
        val aColor = normalizeEspnHexColor(aTeamObj.optString("color"))

        val parsedEvents = parseEspnDetails(comp, homeId, awayId)

        return EspnLiveMatchCandidate(
            espnEventId = eventId,
            leagueCode = leagueCode,
            competitionName = competitionName,
            matchdayOrRound = matchdayLabel,
            competitionAccentHex = competitionAccentHex,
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
            competitionLogoUrl = competitionLogoUrl
        )
    }

    internal fun extractBestLogoUrl(obj: JSONObject?): String? {
        if (obj == null) return null
        val logos = obj.optJSONArray("logos")
        if (logos != null && logos.length() > 0) {
            var firstValid: String? = null
            for (i in 0 until logos.length()) {
                val logoObj = logos.optJSONObject(i) ?: continue
                val href = logoObj.optString("href").trim()
                if (!href.startsWith("http", ignoreCase = true) || href.endsWith(".svg", ignoreCase = true)) {
                    continue
                }
                if (firstValid == null) firstValid = href
                val relArr = logoObj.optJSONArray("rel")
                if (relArr != null) {
                    for (r in 0 until relArr.length()) {
                        if (relArr.optString(r).equals("dark", ignoreCase = true)) {
                            return href
                        }
                    }
                }
            }
            if (firstValid != null) return firstValid
        }
        val direct = obj.optString("logo").trim()
        return direct.takeIf { it.startsWith("http", ignoreCase = true) && !it.endsWith(".svg", ignoreCase = true) }
    }

    private fun extractTeamLogoUrl(teamObj: JSONObject): String? {
        return extractBestLogoUrl(teamObj)
    }

    private fun parseEspnClockAndPeriod(
        state: String,
        statusName: String,
        displayClock: String,
        clockSecs: Double
    ): Triple<MatchPeriod, Int, Int> {
        if (state == "post" || statusName.contains("FINAL") || statusName.contains("FULL_TIME")) {
            val isEt = statusName.contains("AET") || clockSecs > 5500.0
            return Triple(MatchPeriod.FULL_TIME, if (isEt) 120 else 90, 0)
        }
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
            if (!isGoal && !isRed) continue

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

            val athlete = d.optJSONArray("athletesInvolved")?.optJSONObject(0)
            val playerName = athlete?.optString("shortName")
                ?.ifBlank { athlete.optString("displayName") }
                ?.trim()
                .orEmpty()
                .ifBlank { if (isRed) "Espulsione" else "Gol" }
            val tags = buildString {
                if (isGoal && d.optBoolean("ownGoal", false)) append(" (Aut.)")
                if (isGoal && d.optBoolean("penaltyKick", false)) append(" (Rig.)")
            }

            list.add(
                EspnLiveScorer(
                    side = side,
                    minuteDisplay = displayMin,
                    minuteSortValue = sortMin,
                    description = "$playerName$tags",
                    isRedCard = isRed && !isGoal
                )
            )
        }
        return list.sortedBy { it.minuteSortValue }
    }

    internal fun translateRoundLabel(raw: String, weekNum: Int? = null): String {
        val lower = raw.trim().lowercase(Locale.ROOT)
        return when {
            lower.contains("round of 32") || lower.contains("32nd") || lower.contains("sedicesim") -> "Sedicesimi"
            lower.contains("round of 16") || lower.contains("ottavi") || lower.contains("last 16") -> "Ottavi"
            lower.contains("quarter") || lower.contains("quarti") -> "Quarti"
            lower.contains("semifinal") || lower.contains("semi-final") || lower.contains("semifinale") -> "Semifinale"
            lower.contains("3rd place") || lower.contains("third place") || lower.contains("3° posto") -> "Finale 3° posto"
            lower.contains("final") || lower.contains("finale") -> "Finale"
            lower.contains("playoff") || lower.contains("play-off") || lower.contains("sparegg") -> "Playoff"
            lower.contains("group") || lower.contains("giron") -> {
                if (weekNum != null) "Fase a gironi • G$weekNum" else "Fase a gironi"
            }
            lower.contains("league phase") -> {
                if (weekNum != null) "Giornata $weekNum" else "Fase Campionato"
            }
            else -> {
                val num = Regex("""\b(\d{1,2})\b""").find(raw)?.groupValues?.get(1)
                when {
                    num != null -> "Giornata $num"
                    weekNum != null -> "Giornata $weekNum"
                    else -> raw.trim().take(24)
                }
            }
        }
    }

    internal fun isKnockoutStageLabel(label: String): Boolean {
        val lower = label.lowercase(Locale.ROOT)
        return lower.contains("sedicesim") ||
            lower.contains("ottavi") ||
            lower.contains("round of 16") ||
            lower.contains("quarti") ||
            lower.contains("quarter") ||
            lower.contains("semifinal") ||
            lower.contains("semi-final") ||
            lower.contains("finale") ||
            lower.contains("final") ||
            lower.contains("playoff") ||
            lower.contains("play-off")
    }

    private fun normalizeEspnHexColor(raw: String): String? {
        val hex = raw.trim().removePrefix("#")
        if (hex.length != 6) return null
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return "#${hex.uppercase(Locale.ROOT)}"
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
