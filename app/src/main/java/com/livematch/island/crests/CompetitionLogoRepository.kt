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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object CompetitionLogoRepository {

    private const val DISK_CACHE_DIR = "league_logos_v1"
    private const val LOGO_SIZE_PX = 64
    private const val NEGATIVE_CACHE_TTL_MS = 30L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 3000
    private const val READ_TIMEOUT_MS = 3500

    private val ramCache = ConcurrentHashMap<String, Bitmap>()
    private val negativeCache = ConcurrentHashMap<String, Long>()

    fun resetMemoryCachesForTests() {
        ramCache.clear()
        negativeCache.clear()
    }

    fun resolveCacheSlug(leagueSlug: String?, competitionName: String): String? {
        val cleanSlug = leagueSlug?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() && it != "soccer.unknown" }
            ?: LiveScoreboardClient.slugForCompetitionName(competitionName)
        if (!cleanSlug.isNullOrBlank()) {
            return sanitizeFileSlug(cleanSlug)
        }
        val cleanName = competitionName.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        return cleanName.takeIf { it.length >= 3 }
    }

    fun getBestAvailableLogoInstant(
        context: Context,
        leagueSlug: String?,
        competitionName: String
    ): Bitmap? {
        val key = resolveCacheSlug(leagueSlug, competitionName) ?: return null
        ramCache[key]?.takeIf { !it.isRecycled }?.let { return it }

        val file = File(File(context.applicationContext.filesDir, DISK_CACHE_DIR), "$key.png")
        if (!file.exists() || file.length() <= 80L) return null

        return runCatching {
            val decoded = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val normalized = ensureNormalizedLogo(decoded)
            ramCache[key] = normalized
            normalized
        }.getOrNull()
    }

    fun isLogoResolvedOrNegativeCached(
        context: Context,
        leagueSlug: String?,
        competitionName: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val key = resolveCacheSlug(leagueSlug, competitionName) ?: return true
        ramCache[key]?.takeIf { !it.isRecycled }?.let { return true }
        val negTs = negativeCache[key]
        if (negTs != null && (nowMs - negTs) < NEGATIVE_CACHE_TTL_MS) return true
        val file = File(File(context.applicationContext.filesDir, DISK_CACHE_DIR), "$key.png")
        return file.exists() && file.length() > 80L
    }

    suspend fun getOrFetchLogo(
        context: Context,
        leagueSlug: String?,
        competitionName: String,
        preferredLogoUrl: String? = null
    ): Bitmap? {
        val key = resolveCacheSlug(leagueSlug, competitionName) ?: return null
        ramCache[key]?.takeIf { !it.isRecycled }?.let { return it }

        val appCtx = context.applicationContext
        val nowMs = System.currentTimeMillis()
        val negTs = negativeCache[key]
        if (preferredLogoUrl.isNullOrBlank() && negTs != null && (nowMs - negTs) < NEGATIVE_CACHE_TTL_MS) {
            return null
        }

        return withContext(Dispatchers.IO) {
            ramCache[key]?.takeIf { !it.isRecycled }?.let { return@withContext it }

            val diskBitmap = getBestAvailableLogoInstant(appCtx, leagueSlug, competitionName)
            if (diskBitmap != null) return@withContext diskBitmap

            val candidateUrl = preferredLogoUrl?.takeIf {
                it.startsWith("http", ignoreCase = true) && !it.endsWith(".svg", ignoreCase = true)
            } ?: LiveScoreboardClient.fallbackLogoUrlForSlug(
                leagueSlug?.takeIf { it.isNotBlank() } ?: LiveScoreboardClient.slugForCompetitionName(competitionName)
            )

            if (candidateUrl.isNullOrBlank()) {
                negativeCache[key] = System.currentTimeMillis()
                return@withContext null
            }

            val downloaded = httpGetBitmap(candidateUrl)
            if (downloaded != null) {
                negativeCache.remove(key)
                val normalized = ensureNormalizedLogo(downloaded)
                if (normalized !== downloaded) {
                    downloaded.recycle()
                }
                saveToDisk(appCtx, key, normalized)
                ramCache[key] = normalized
                return@withContext normalized
            }

            negativeCache[key] = System.currentTimeMillis()
            null
        }
    }

    private fun saveToDisk(context: Context, key: String, bitmap: Bitmap) {
        runCatching {
            val dir = File(context.applicationContext.filesDir, DISK_CACHE_DIR)
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "$key.png")
            file.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }

    private fun ensureNormalizedLogo(source: Bitmap): Bitmap {
        if (source.width == LOGO_SIZE_PX &&
            source.height == LOGO_SIZE_PX &&
            source.config == Bitmap.Config.ARGB_8888
        ) {
            return source
        }
        val out = Bitmap.createBitmap(LOGO_SIZE_PX, LOGO_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val avgLum = CrestBitmapProcessor.computeAverageOpaqueLuminance(source)
        val needsHalo = avgLum < 0.22f
        if (needsHalo) {
            val center = LOGO_SIZE_PX / 2f
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.parseColor("#38FFFFFF")
            }
            canvas.drawCircle(center, center, LOGO_SIZE_PX * 0.47f, bgPaint)
        }

        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val pad = if (needsHalo) LOGO_SIZE_PX * 0.12f else LOGO_SIZE_PX * 0.06f
        val inner = LOGO_SIZE_PX - pad * 2f
        val scale = minOf(inner / srcW.toFloat(), inner / srcH.toFloat())
        val drawW = srcW * scale
        val drawH = srcH * scale
        val left = ((LOGO_SIZE_PX - drawW) / 2f).toInt()
        val top = ((LOGO_SIZE_PX - drawH) / 2f).toInt()
        val dst = Rect(left, top, (left + drawW).toInt(), (top + drawH).toInt())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, null, dst, paint)
        return out
    }

    private fun sanitizeFileSlug(raw: String): String {
        return raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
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
