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
import java.util.Locale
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
    private const val NEGATIVE_CACHE_TTL_MS = 30L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 2500
    private const val READ_TIMEOUT_MS = 2500

    private val ramCache = ConcurrentHashMap<String, CachedTeamCrest>()
    private val negativeCache = ConcurrentHashMap<String, Long>()

    fun resetMemoryCachesForTests() {
        ramCache.clear()
        negativeCache.clear()
    }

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

    /**
     * Risolve lo stemma immediatamente (< 5ms) da RAM, disco o scudetto locale senza alcuna chiamata HTTP.
     */
    fun getBestAvailableCrestInstant(context: Context, teamName: String): CachedTeamCrest {
        val cleanName = teamName.trim().ifBlank { "Team" }
        val slug = TeamAliasRegistry.canonicalMatchSlug(cleanName)
        ramCache[slug]?.takeIf { !it.bitmap.isRecycled }?.let { return it }

        val fromDisk = runCatching { tryReadDiskCache(context, cleanName, slug) }.getOrNull()
        if (fromDisk != null) {
            ramCache[slug] = fromDisk
            return fromDisk
        }

        return getOrGenerateFallbackInstant(cleanName)
    }

    fun isCrestResolvedOrNegativeCached(
        context: Context,
        teamName: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val cleanName = teamName.trim().ifBlank { "Team" }
        val slug = TeamAliasRegistry.canonicalMatchSlug(cleanName)
        val mem = ramCache[slug]
        if (mem != null && !mem.bitmap.isRecycled && !mem.isFallbackShield) return true

        val negTs = negativeCache[slug]
        if (negTs != null && (nowMs - negTs) < NEGATIVE_CACHE_TTL_MS) return true

        val cacheDir = File(context.applicationContext.filesDir, DISK_CACHE_DIR)
        val pngFile = File(cacheDir, "$slug.png")
        return pngFile.exists() && pngFile.length() > 100L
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

        val nowMs = System.currentTimeMillis()
        val negTs = negativeCache[slug]
        if (preferredLogoUrl.isNullOrBlank() && negTs != null && (nowMs - negTs) < NEGATIVE_CACHE_TTL_MS) {
            return getOrGenerateFallbackInstant(cleanName)
        }

        return withContext(Dispatchers.IO) {
            ramCache[slug]?.let { cached ->
                if (!cached.bitmap.isRecycled && (!cached.isFallbackShield || preferredLogoUrl.isNullOrBlank())) {
                    return@withContext cached
                }
            }

            tryReadDiskCache(context, cleanName, slug)?.let { diskEntry ->
                ramCache[slug] = diskEntry
                return@withContext diskEntry
            }

            val resolvedAlias = TeamAliasRegistry.resolveSearchAlias(cleanName)
            val downloadedBitmap = preferredLogoUrl?.takeIf { it.startsWith("http") }?.let { httpGetBitmap(it) }
                ?: fetchCrestFromNetworkChain(cleanName, resolvedAlias)

            if (downloadedBitmap != null) {
                negativeCache.remove(slug)
                val normalized = CrestBitmapProcessor.normalizeCrestBitmap(downloadedBitmap)
                if (normalized !== downloadedBitmap) {
                    downloadedBitmap.recycle()
                }
                val colorHex = CrestBitmapProcessor.extractDominantVibrantColorHex(
                    normalized,
                    CrestBitmapProcessor.deterministicTeamColorHex(cleanName)
                )
                saveToDiskCache(context, slug, normalized, colorHex)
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

            negativeCache[slug] = System.currentTimeMillis()
            getOrGenerateFallbackInstant(cleanName)
        }
    }

    suspend fun clearCache(context: Context) {
        withContext(Dispatchers.IO) {
            ramCache.clear()
            negativeCache.clear()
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

    private fun tryReadDiskCache(context: Context, cleanName: String, slug: String): CachedTeamCrest? {
        val cacheDir = File(context.applicationContext.filesDir, DISK_CACHE_DIR)
        val pngFile = File(cacheDir, "$slug.png")
        val colorFile = File(cacheDir, "$slug.color")
        if (!pngFile.exists() || pngFile.length() <= 100L) return null

        return try {
            val decoded = BitmapFactory.decodeFile(pngFile.absolutePath) ?: return null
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

            CachedTeamCrest(
                teamName = cleanName,
                slug = slug,
                bitmap = normalized,
                dominantColorHex = colorHex,
                isFallbackShield = false
            )
        } catch (_: Throwable) {
            runCatching { pngFile.delete() }
            null
        }
    }

    private fun saveToDiskCache(context: Context, slug: String, bitmap: Bitmap, colorHex: String) {
        runCatching {
            val cacheDir = File(context.applicationContext.filesDir, DISK_CACHE_DIR)
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val pngFile = File(cacheDir, "$slug.png")
            val colorFile = File(cacheDir, "$slug.color")
            pngFile.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            colorFile.writeText(colorHex)
        }
    }

    private fun fetchCrestFromNetworkChain(cleanName: String, resolvedAlias: String): Bitmap? {
        val candidateQueries = buildMinorAndStandardQueries(cleanName, resolvedAlias)

        // Livello 1: TheSportsDB (incluse varianti leghe minori)
        for (q in candidateQueries.take(4)) {
            val bmp = fetchFromTheSportsDb(q, cleanName)
            if (bmp != null) return bmp
        }

        // Livello 2: ESPN public soccer teams search
        fetchFromEspn(resolvedAlias)?.let { return it }
        if (!resolvedAlias.equals(cleanName, ignoreCase = true)) {
            fetchFromEspn(cleanName)?.let { return it }
        }

        // Livello 3: Wikipedia / Wikimedia Commons REST API (IT -> EN) per club minori (es. Serie C/D)
        fetchFromWikipedia(cleanName, resolvedAlias, lang = "it")?.let { return it }
        fetchFromWikipedia(cleanName, resolvedAlias, lang = "en")?.let { return it }

        return null
    }

    internal fun buildMinorAndStandardQueries(cleanName: String, resolvedAlias: String): List<String> {
        val base = cleanName.trim()
        val list = LinkedHashSet<String>()
        if (resolvedAlias.isNotBlank()) list.add(resolvedAlias)
        if (base.isNotBlank()) {
            list.add(base)
            list.add("$base FC")
            list.add("$base Calcio")
            list.add("$base 1937")
            list.add("US $base")
            list.add("SS $base")
        }
        return list.toList()
    }

    internal fun isLikelyTeamCrestUrlOrTitle(raw: String): Boolean {
        val lower = raw.lowercase(Locale.ROOT)
        if (lower.isBlank()) return false
        val uiJunk = listOf("commons-logo", "wikidata", "edit-icon", "ambox", "crystal_clear")
        if (uiJunk.any { lower.contains(it) }) return false

        val nonCrestTokenRegex = Regex(
            """(?:^|[^a-z0-9])(?:stadium|stadio|campo|ground|aerial|player|coach|manager|jersey|maglia|divisa|tifosi|supporters)(?:$|[^a-z0-9])"""
        )
        if (nonCrestTokenRegex.containsMatchIn(lower)) return false

        val crestHints = listOf("logo", "crest", "stemma", "badge", "scudetto", "emblem", "coat", "flag")
        val hasCrestHint = crestHints.any { lower.contains(it) }
        val isVectorOrPng = lower.endsWith(".svg") || lower.endsWith(".png") ||
            lower.contains(".svg/") || lower.contains(".png")
        val isPhotoJpg = (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) && !hasCrestHint
        if (isPhotoJpg) return false

        return hasCrestHint || isVectorOrPng
    }

    private fun fetchFromTheSportsDb(teamQuery: String, expectedTeamName: String): Bitmap? {
        return try {
            val encoded = URLEncoder.encode(teamQuery, "UTF-8")
            val url = "https://www.thesportsdb.com/api/v1/json/3/searchteams.php?t=$encoded"
            val body = httpGetString(url) ?: return null
            val json = JSONObject(body)
            val teams = json.optJSONArray("teams") ?: return null
            val expectedTokens = TeamAliasRegistry.canonicalMatchSlug(expectedTeamName)
                .split('_').filter { it.length >= 3 }.toSet()

            for (i in 0 until teams.length()) {
                val obj = teams.optJSONObject(i) ?: continue
                val sport = obj.optString("strSport")
                if (sport.isNotBlank() && !sport.equals("Soccer", ignoreCase = true)) {
                    continue
                }
                val candidateName = obj.optString("strTeam")
                if (expectedTokens.isNotEmpty() && candidateName.isNotBlank()) {
                    val candidateSlug = TeamAliasRegistry.canonicalMatchSlug(candidateName)
                    if (expectedTokens.none { tok -> candidateSlug.contains(tok) }) continue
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

    private fun fetchFromWikipedia(cleanName: String, resolvedAlias: String, lang: String): Bitmap? {
        val querySuffix = if (lang == "it") "calcio" else "football club"
        val queries = listOf("$cleanName $querySuffix", resolvedAlias).distinct()
        for (q in queries) {
            val pageTitles = searchWikipediaPages(lang, q, cleanName)
            for (title in pageTitles.take(2)) {
                val bmp = fetchCrestFromWikipediaPage(lang, title)
                if (bmp != null) return bmp
            }
        }
        return null
    }

    private fun searchWikipediaPages(lang: String, query: String, teamName: String): List<String> {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val apiUrl = "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=4&format=json"
            val raw = httpGetString(apiUrl) ?: return emptyList()
            val arr = JSONObject(raw).optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
            val teamTokens = TeamAliasRegistry.canonicalMatchSlug(teamName)
                .split('_').filter { it.length >= 3 }
            val matches = ArrayList<String>(2)
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                val snippet = item.optString("snippet").lowercase(Locale.ROOT)
                val titleLower = title.lowercase(Locale.ROOT)
                val mentionsTeam = teamTokens.isEmpty() || teamTokens.any { titleLower.contains(it) || snippet.contains(it) }
                val looksFootball = listOf("calcio", "f.c.", "fc", "a.s.", "s.s.", "u.s.", "football", "soccer", "club", "squadra")
                    .any { titleLower.contains(it) || snippet.contains(it) }
                if (title.isNotBlank() && mentionsTeam && looksFootball) {
                    matches.add(title)
                }
            }
            matches
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun fetchCrestFromWikipediaPage(lang: String, pageTitle: String): Bitmap? {
        return try {
            val encodedTitle = URLEncoder.encode(pageTitle, "UTF-8")
            val url = "https://$lang.wikipedia.org/w/api.php?action=query&titles=$encodedTitle&prop=pageimages|images&pithumbsize=256&imlimit=15&format=json"
            val raw = httpGetString(url) ?: return null
            val pages = JSONObject(raw).optJSONObject("query")?.optJSONObject("pages") ?: return null
            val keys = pages.keys()
            while (keys.hasNext()) {
                val pageObj = pages.optJSONObject(keys.next()) ?: continue
                val thumbUrl = pageObj.optJSONObject("thumbnail")?.optString("source").orEmpty()
                if (thumbUrl.startsWith("http") && isLikelyTeamCrestUrlOrTitle(thumbUrl)) {
                    httpGetBitmap(thumbUrl)?.let { return it }
                }

                val images = pageObj.optJSONArray("images") ?: continue
                val prioritizedFiles = ArrayList<String>()
                for (i in 0 until images.length()) {
                    val fileTitle = images.optJSONObject(i)?.optString("title").orEmpty()
                    if (fileTitle.isNotBlank() && isLikelyTeamCrestUrlOrTitle(fileTitle)) {
                        prioritizedFiles.add(fileTitle)
                    }
                }
                val sorted = prioritizedFiles.sortedByDescending {
                    val l = it.lowercase(Locale.ROOT)
                    when {
                        l.contains("stemma") || l.contains("crest") || l.contains("scudetto") -> 3
                        l.contains("logo") || l.contains("emblem") || l.contains("badge") -> 2
                        else -> 1
                    }
                }
                for (fileTitle in sorted.take(2)) {
                    val imageUrl = resolveWikipediaFileThumbUrl(lang, fileTitle) ?: continue
                    httpGetBitmap(imageUrl)?.let { return it }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveWikipediaFileThumbUrl(lang: String, fileTitle: String): String? {
        return try {
            val encodedFile = URLEncoder.encode(fileTitle, "UTF-8")
            val url = "https://$lang.wikipedia.org/w/api.php?action=query&titles=$encodedFile&prop=imageinfo&iiprop=url&iiurlwidth=256&format=json"
            val raw = httpGetString(url) ?: return null
            val pages = JSONObject(raw).optJSONObject("query")?.optJSONObject("pages") ?: return null
            val keys = pages.keys()
            while (keys.hasNext()) {
                val pageObj = pages.optJSONObject(keys.next()) ?: continue
                val infoArr = pageObj.optJSONArray("imageinfo") ?: continue
                val info = infoArr.optJSONObject(0) ?: continue
                val thumb = info.optString("thumburl")
                if (thumb.startsWith("http")) return thumb
                val orig = info.optString("url")
                if (orig.startsWith("http") && (orig.endsWith(".png", true))) return orig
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
                setRequestProperty("User-Agent", "LiveMatchIsland/1.0 (https://github.com/Chris-C16/DynamicFootball)")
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
                setRequestProperty("User-Agent", "LiveMatchIsland/1.0 (https://github.com/Chris-C16/DynamicFootball)")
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
