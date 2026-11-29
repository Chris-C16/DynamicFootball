package com.livematch.island.crests

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class OfficialLeagueLogoSpec(
    val slug: String,
    val displayName: String,
    val aliases: List<String>,
    val darkLogoUrl: String?,
    val defaultLogoUrl: String
)

object LeagueLogoRepository {

    const val CACHE_DIR = "league_logos_v1"
    private const val LOGO_SIZE_PX = 64
    private const val CONNECT_TIMEOUT_MS = 3000
    private const val READ_TIMEOUT_MS = 3500
    private const val NEGATIVE_CACHE_TTL_MS = 15L * 60L * 1000L

    private val ramCache = ConcurrentHashMap<String, Bitmap>()
    private val negativeCache = ConcurrentHashMap<String, Long>()

    val officialLeagues: List<OfficialLeagueLogoSpec> = listOf(
        OfficialLeagueLogoSpec(
            slug = "ita.1",
            displayName = "Serie A",
            aliases = listOf("serie a", "italian serie a", "serie a tim", "serie a enilive"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/12.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/12.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "ita.2",
            displayName = "Serie B",
            aliases = listOf("serie b", "italian serie b", "serie bkt"),
            darkLogoUrl = null,
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/99.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "esp.1",
            displayName = "La Liga",
            aliases = listOf("la liga", "laliga", "spanish laliga", "primera division"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/15.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/15.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "eng.1",
            displayName = "Premier League",
            aliases = listOf("premier league", "english premier league", "epl"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/23.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/23.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "ger.1",
            displayName = "Bundesliga",
            aliases = listOf("bundesliga", "german bundesliga"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/10.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/10.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "fra.1",
            displayName = "Ligue 1",
            aliases = listOf("ligue 1", "french ligue 1"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/9.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/9.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "uefa.champions",
            displayName = "Champions League",
            aliases = listOf("champions league", "uefa champions league", "ucl"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/2.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "uefa.europa",
            displayName = "Europa League",
            aliases = listOf("europa league", "uefa europa league", "uel"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2310.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/2310.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "uefa.europa.conf",
            displayName = "Conference League",
            aliases = listOf("conference league", "uefa conference league", "uefa europa conference league", "uecl"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/20296.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/20296.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "ita.coppa_italia",
            displayName = "Coppa Italia",
            aliases = listOf("coppa italia"),
            darkLogoUrl = null,
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/2192.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "ita.super_cup",
            displayName = "Supercoppa Italiana",
            aliases = listOf("supercoppa italiana", "italian supercup", "italian supercoppa", "supercoppa"),
            darkLogoUrl = "https://a.espncdn.com/guid/9ac93c94-9f6b-4428-839d-1b8a5fdc7a6a/logos/default-dark.png",
            defaultLogoUrl = "https://a.espncdn.com/guid/9ac93c94-9f6b-4428-839d-1b8a5fdc7a6a/logos/default-dark.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "esp.super_cup",
            displayName = "Supercoppa Spagnola",
            aliases = listOf("supercoppa spagnola", "supercopa de espana", "spanish supercopa"),
            darkLogoUrl = "https://a.espncdn.com/guid/f3ea21b4-d55a-317d-9e8e-6dfd6cd7963a/logos/default-dark.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/431.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "esp.copa_del_rey",
            displayName = "Copa del Rey",
            aliases = listOf("copa del rey", "spanish copa del rey"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/80.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/80.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "eng.fa",
            displayName = "FA Cup",
            aliases = listOf("fa cup", "english fa cup"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/40.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/40.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "usa.1",
            displayName = "MLS",
            aliases = listOf("mls", "major league soccer"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/19.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/19.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "uefa.super_cup",
            displayName = "Supercoppa UEFA",
            aliases = listOf("supercoppa uefa", "uefa super cup"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/1272.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/1272.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "uefa.nations",
            displayName = "UEFA Nations League",
            aliases = listOf("nations league", "uefa nations league"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2395.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/2395.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "esp.2",
            displayName = "LaLiga 2",
            aliases = listOf("laliga 2", "laliga2", "segunda division"),
            darkLogoUrl = null,
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/107.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "eng.2",
            displayName = "Championship",
            aliases = listOf("championship", "english league championship"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/24.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/24.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "eng.league_cup",
            displayName = "EFL Cup",
            aliases = listOf("efl cup", "carabao cup"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/41.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/41.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "ger.dfb_pokal",
            displayName = "DFB-Pokal",
            aliases = listOf("dfb-pokal", "dfb pokal", "german cup"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/2061.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/2061.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "fra.coupe_de_france",
            displayName = "Coppa di Francia",
            aliases = listOf("coppa di francia", "coupe de france"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/182.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/182.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "por.1",
            displayName = "Primeira Liga",
            aliases = listOf("primeira liga", "portuguese primeira liga"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/14.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/14.png"
        ),
        OfficialLeagueLogoSpec(
            slug = "ned.1",
            displayName = "Eredivisie",
            aliases = listOf("eredivisie", "dutch eredivisie"),
            darkLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500-dark/11.png",
            defaultLogoUrl = "https://a.espncdn.com/i/leaguelogos/soccer/500/11.png"
        )
    )

    private val bySlug: Map<String, OfficialLeagueLogoSpec> =
        officialLeagues.associateBy { it.slug.lowercase(Locale.ROOT) }

    fun resetMemoryCachesForTests() {
        ramCache.clear()
        negativeCache.clear()
    }

    fun resolveSlug(leagueSlug: String?, competitionName: String): String? {
        val rawSlug = leagueSlug?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() && it != "all" && it != "soccer.unknown" }
        if (rawSlug != null) return rawSlug

        val compLower = competitionName.trim().lowercase(Locale.ROOT)
        if (compLower.isBlank()) return null

        bySlug[compLower]?.let { return it.slug }

        // Exact or unambiguous substring match ordered with specific cups before generic names
        val matched = officialLeagues.firstOrNull { spec ->
            compLower == spec.displayName.lowercase(Locale.ROOT) ||
                spec.aliases.any { alias -> compLower == alias }
        } ?: officialLeagues.firstOrNull { spec ->
            compLower.contains(spec.displayName.lowercase(Locale.ROOT)) ||
                spec.aliases.any { alias -> alias.length >= 5 && compLower.contains(alias) }
        }
        return matched?.slug
    }

    fun fallbackLogoUrlForSlug(slug: String?): String? {
        val cleanSlug = slug?.trim()?.lowercase(Locale.ROOT) ?: return null
        val spec = bySlug[cleanSlug] ?: return null
        return spec.darkLogoUrl ?: spec.defaultLogoUrl
    }

    fun resolveCandidateUrls(
        leagueSlug: String?,
        competitionName: String,
        preferredLogoUrl: String?
    ): List<String> {
        val resolvedSlug = resolveSlug(leagueSlug, competitionName)
        val spec = resolvedSlug?.let { bySlug[it] }
        val urls = LinkedHashSet<String>()

        normalizeLogoUrl(preferredLogoUrl)?.takeIf {
            !isGenericPlaceholderUrl(it)
        }?.let { urls.add(it) }

        spec?.darkLogoUrl?.let { urls.add(it) }
        spec?.defaultLogoUrl?.let { urls.add(it) }
        return urls.toList()
    }

    private fun buildCacheKey(leagueSlug: String?, competitionName: String): String? {
        val raw = resolveSlug(leagueSlug, competitionName)
            ?: competitionName.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
            ?: return null
        val sanitized = raw.lowercase(Locale.ROOT)
            .replace("..", "_")
            .replace(Regex("[^a-z0-9._-]+"), "_")
            .trim('_', '.')
        return sanitized.takeIf { it.isNotBlank() }
    }

    fun buildCacheFile(context: Context, leagueSlug: String?, competitionName: String): File? {
        val key = buildCacheKey(leagueSlug, competitionName) ?: return null
        return File(File(context.applicationContext.filesDir, CACHE_DIR), "$key.png")
    }

    fun getCachedLogoInstant(
        context: Context,
        leagueSlug: String?,
        competitionName: String
    ): Bitmap? {
        val key = buildCacheKey(leagueSlug, competitionName) ?: return null
        ramCache[key]?.takeIf { !it.isRecycled }?.let { return it }

        val pngFile = File(File(context.applicationContext.filesDir, CACHE_DIR), "$key.png")
        if (pngFile.exists() && pngFile.length() > 100L) {
            val decoded = runCatching { BitmapFactory.decodeFile(pngFile.absolutePath) }.getOrNull()
            if (decoded != null && decoded.width > 0 && decoded.height > 0) {
                ramCache[key] = decoded
                return decoded
            }
        }
        return null
    }

    fun isLogoResolvedOrNegativeCached(
        context: Context,
        leagueSlug: String?,
        competitionName: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val key = buildCacheKey(leagueSlug, competitionName) ?: return true
        ramCache[key]?.takeIf { !it.isRecycled }?.let { return true }
        val negAt = negativeCache[key]
        if (negAt != null && (nowMs - negAt) < NEGATIVE_CACHE_TTL_MS) return true
        val pngFile = File(File(context.applicationContext.filesDir, CACHE_DIR), "$key.png")
        return pngFile.exists() && pngFile.length() > 100L
    }

    suspend fun getOrFetchLogo(
        context: Context,
        leagueSlug: String?,
        competitionName: String,
        logoUrl: String? = null
    ): Bitmap? = withContext(Dispatchers.IO) {
        val key = buildCacheKey(leagueSlug, competitionName) ?: return@withContext null
        getCachedLogoInstant(context, leagueSlug, competitionName)?.let { return@withContext it }

        val candidateUrls = resolveCandidateUrls(leagueSlug, competitionName, logoUrl)
        val negAt = negativeCache[key]
        if (logoUrl.isNullOrBlank() && negAt != null && (System.currentTimeMillis() - negAt) < NEGATIVE_CACHE_TTL_MS) {
            return@withContext null
        }

        var downloaded: Bitmap? = null
        for (candidate in candidateUrls) {
            downloaded = httpGetBitmap(candidate)
            if (downloaded != null) break
        }

        if (downloaded == null) {
            val resolvedSlug = resolveSlug(leagueSlug, competitionName)
            if (!resolvedSlug.isNullOrBlank() && resolvedSlug != "all") {
                val dynamicUrl = fetchLogoUrlFromEspnScoreboard(resolvedSlug)
                if (!dynamicUrl.isNullOrBlank()) {
                    downloaded = httpGetBitmap(dynamicUrl)
                }
            }
        }

        if (downloaded == null) {
            negativeCache[key] = System.currentTimeMillis()
            return@withContext null
        }
        negativeCache.remove(key)

        val normalized = normalizeLogoBitmap(downloaded)
        if (normalized !== downloaded) {
            downloaded.recycle()
        }
        runCatching {
            val dir = File(context.applicationContext.filesDir, CACHE_DIR)
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, "$key.png")
            FileOutputStream(outFile).use { fos ->
                normalized.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        }
        ramCache[key] = normalized
        normalized
    }

    private fun fetchLogoUrlFromEspnScoreboard(slug: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = "https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/scoreboard"
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LiveMatchIsland/1.0")
            }
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val leagueObj = JSONObject(raw).optJSONArray("leagues")?.optJSONObject(0) ?: return null
            LiveScoreboardClient.extractPreferredLogoUrl(leagueObj.optJSONArray("logos"))
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    internal fun normalizeLogoUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (trimmed.endsWith(".svg", ignoreCase = true)) return null
        val upgraded = if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring("http://".length)
        } else {
            trimmed
        }
        return upgraded.takeIf { it.startsWith("https://", ignoreCase = true) }
    }

    internal fun isGenericPlaceholderUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return lower.contains("default-team-logo") || lower.contains("default-league-logo")
    }

    private fun normalizeLogoBitmap(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(LOGO_SIZE_PX, LOGO_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val avgLum = CrestBitmapProcessor.computeAverageOpaqueLuminance(src)
        val needsHalo = avgLum < 0.22f
        if (needsHalo) {
            val center = LOGO_SIZE_PX / 2f
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.parseColor("#38FFFFFF")
            }
            canvas.drawCircle(center, center, LOGO_SIZE_PX * 0.47f, bgPaint)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        val pad = if (needsHalo) 7f else 4f
        val avail = LOGO_SIZE_PX - 2f * pad
        val scale = minOf(avail / src.width.coerceAtLeast(1), avail / src.height.coerceAtLeast(1))
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val left = (LOGO_SIZE_PX - w) / 2
        val top = (LOGO_SIZE_PX - h) / 2
        canvas.drawBitmap(src, null, Rect(left, top, left + w, top + h), paint)
        return out
    }

    private fun httpGetBitmap(urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LiveMatchIsland/1.0")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { input -> BitmapFactory.decodeStream(input) }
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
