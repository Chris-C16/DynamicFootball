package com.livematch.island.crests

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class CachedTeamCrest(
    val teamName: String,
    val slug: String,
    val bitmap: Bitmap,
    val dominantColorHex: String,
    val isFallbackShield: Boolean
)

object TeamCrestRepository {

    private const val DISK_CACHE_DIR = "team_crests_v2"
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 6000

    private val ramCache = ConcurrentHashMap<String, CachedTeamCrest>()

    fun getCachedInstant(teamName: String): CachedTeamCrest? {
        val slug = TeamAliasRegistry.canonicalMatchSlug(teamName)
        return ramCache[slug]
    }

    fun getOrGenerateFallbackInstant(teamName: String): CachedTeamCrest {
        val slug = TeamAliasRegistry.canonicalMatchSlug(teamName)
        ramCache[slug]?.let { return it }
        val (shield, color) = ShieldCrestGenerator.generateShield(teamName)
        return CachedTeamCrest(
            teamName = teamName,
            slug = slug,
            bitmap = shield,
            dominantColorHex = color,
            isFallbackShield = true
        )
    }

    suspend fun getOrFetchCrest(
        context: Context,
        teamName: String,
        preferredLogoUrl: String? = null
    ): CachedTeamCrest {
        val cleanName = teamName.trim().ifBlank { "Team" }
        val slug = TeamAliasRegistry.canonicalMatchSlug(cleanName)
        ramCache[slug]?.let { cached ->
            if (!cached.bitmap.isRecycled && (!cached.isFallbackShield || preferredLogoUrl.isNullOrBlank())) {
                return cached
            }
        }

        return withContext(Dispatchers.IO) {
            ramCache[slug]?.let { cached ->
                if (!cached.bitmap.isRecycled && (!cached.isFallbackShield || preferredLogoUrl.isNullOrBlank())) {
                    return@withContext cached
                }
            }

            val cacheDir = File(context.applicationContext.filesDir, DISK_CACHE_DIR)
            if (!cacheDir.exists()) cacheDir.mkdirs()

            val pngFile = File(cacheDir, "$slug.png")
            val colorFile = File(cacheDir, "$slug.color")

            if (pngFile.exists() && pngFile.length() > 100L) {
                try {
                    val decoded = BitmapFactory.decodeFile(pngFile.absolutePath)
                    if (decoded != null) {
                        val normalized = if (decoded.width == CrestBitmapProcessor.CREST_SIZE_PX &&
                            decoded.height == CrestBitmapProcessor.CREST_SIZE_PX &&
                            decoded.config == Bitmap.Config.ARGB_8888
                        ) {
                            decoded
                        } else {
                            CrestBitmapProcessor.normalizeCrestBitmap(decoded).also {
                                decoded.recycle()
                            }
                        }
                        val colorHex = if (colorFile.exists()) {
                            colorFile.readText().trim().takeIf { it.startsWith("#") && it.length == 7 }
                        } else {
                            null
                        } ?: CrestBitmapProcessor.extractDominantVibrantColorHex(
                            normalized,
                            CrestBitmapProcessor.deterministicTeamColorHex(cleanName)
                        ).also { hex ->
                            runCatching { colorFile.writeText(hex) }
                        }

                        val entry = CachedTeamCrest(
                            teamName = cleanName,
                            slug = slug,
                            bitmap = normalized,
                            dominantColorHex = colorHex,
                            isFallbackShield = false
                        )
                        ramCache[slug] = entry
                        return@withContext entry
                    }
                } catch (_: Throwable) {
                    runCatching { pngFile.delete() }
                }
            }

            val resolvedAlias = TeamAliasRegistry.resolveSearchAlias(cleanName)
            val downloadedBitmap = preferredLogoUrl?.takeIf { it.startsWith("http") }?.let { httpGetBitmap(it) }
                ?: fetchCrestFromNetwork(resolvedAlias)
                ?: if (!resolvedAlias.equals(cleanName, ignoreCase = true)) {
                    fetchCrestFromNetwork(cleanName)
                } else {
                    null
                }

            if (downloadedBitmap != null) {
                val normalized = CrestBitmapProcessor.normalizeCrestBitmap(downloadedBitmap)
                if (normalized !== downloadedBitmap) {
                    downloadedBitmap.recycle()
                }
                val colorHex = CrestBitmapProcessor.extractDominantVibrantColorHex(
                    normalized,
                    CrestBitmapProcessor.deterministicTeamColorHex(cleanName)
                )
                runCatching {
                    pngFile.outputStream().use { out ->
                        normalized.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    colorFile.writeText(colorHex)
                }
                val entry = CachedTeamCrest(
                    teamName = cleanName,
                    slug = slug,
                    bitmap = normalized,
                    dominantColorHex = colorHex,
                    isFallbackShield = false
                )
                ramCache[slug] = entry
                return@withContext entry
            }

            val (shield, shieldColor) = ShieldCrestGenerator.generateShield(cleanName)
            val entry = CachedTeamCrest(
                teamName = cleanName,
                slug = slug,
                bitmap = shield,
                dominantColorHex = shieldColor,
                isFallbackShield = true
            )
            ramCache[slug] = entry
            entry
        }
    }

    suspend fun clearCache(context: Context) {
        withContext(Dispatchers.IO) {
            ramCache.clear()
            val cacheDir = File(context.applicationContext.filesDir, DISK_CACHE_DIR)
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
    }

    fun cacheCount(context: Context): Int {
        val diskCount = File(context.applicationContext.filesDir, DISK_CACHE_DIR)
            .listFiles { file -> file.extension == "png" }?.size ?: 0
        return maxOf(ramCache.size, diskCount)
    }

    private fun fetchCrestFromNetwork(teamQuery: String): Bitmap? {
        val fromSportsDb = fetchFromTheSportsDb(teamQuery)
        if (fromSportsDb != null) return fromSportsDb
        return fetchFromEspn(teamQuery)
    }

    private fun fetchFromTheSportsDb(teamQuery: String): Bitmap? {
        return try {
            val encoded = URLEncoder.encode(teamQuery, "UTF-8")
            val url = "https://www.thesportsdb.com/api/v1/json/3/searchteams.php?t=$encoded"
            val body = httpGetString(url) ?: return null
            val json = JSONObject(body)
            val teams = json.optJSONArray("teams") ?: return null
            for (i in 0 until teams.length()) {
                val obj = teams.optJSONObject(i) ?: continue
                val sport = obj.optString("strSport")
                if (sport.isNotBlank() && !sport.equals("Soccer", ignoreCase = true)) {
                    continue
                }
                val badgeUrl = obj.optString("strBadge").ifBlank {
                    obj.optString("strTeamBadge")
                }
                if (badgeUrl.startsWith("http")) {
                    val bmp = httpGetBitmap(badgeUrl)
                    if (bmp != null) return bmp
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchFromEspn(teamQuery: String): Bitmap? {
        return try {
            val encoded = URLEncoder.encode(teamQuery, "UTF-8")
            val searchUrl = "https://site.web.api.espn.com/apis/common/v3/search?query=$encoded&limit=5&type=team&sport=soccer"
            val body = httpGetString(searchUrl) ?: return null
            val root = JSONObject(body)
            val items = root.optJSONArray("items") ?: return null
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val logos = item.optJSONArray("logos")
                val logoUrl = if (logos != null && logos.length() > 0) {
                    logos.optJSONObject(0)?.optString("href").orEmpty()
                } else {
                    item.optString("logo")
                }
                if (logoUrl.startsWith("http")) {
                    val bmp = httpGetBitmap(logoUrl)
                    if (bmp != null) return bmp
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun httpGetString(urlStr: String): String? {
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
                conn.inputStream.use { input ->
                    BitmapFactory.decodeStream(input)
                }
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
