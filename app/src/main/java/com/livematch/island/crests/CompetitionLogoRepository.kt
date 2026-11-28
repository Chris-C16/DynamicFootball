package com.livematch.island.crests

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object CompetitionLogoRepository {

    private const val CACHE_DIR = "league_logos_v1"
    private const val LOGO_SIZE_PX = 64
    private const val CONNECT_TIMEOUT_MS = 2500
    private const val READ_TIMEOUT_MS = 2500

    private val ramCache = ConcurrentHashMap<String, Bitmap>()
    private val negativeCache = ConcurrentHashMap<String, Long>()

    fun resetMemoryCachesForTests() {
        ramCache.clear()
        negativeCache.clear()
    }

    private fun buildCacheKey(leagueSlug: String?, competitionName: String): String {
        val raw = leagueSlug?.takeIf { it.isNotBlank() } ?: competitionName
        return raw.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9._-]+"), "_")
            .trim('_')
            .ifBlank { "default" }
    }

    fun getCachedLogoInstant(
        context: Context,
        leagueSlug: String?,
        competitionName: String
    ): Bitmap? {
        if (leagueSlug.isNullOrBlank() && competitionName.isBlank()) return null
        val key = buildCacheKey(leagueSlug, competitionName)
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

    suspend fun getOrFetchLogo(
        context: Context,
        leagueSlug: String?,
        competitionName: String,
        logoUrl: String?
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (logoUrl.isNullOrBlank() || !logoUrl.startsWith("http")) {
            return@withContext getCachedLogoInstant(context, leagueSlug, competitionName)
        }
        val key = buildCacheKey(leagueSlug, competitionName)
        getCachedLogoInstant(context, leagueSlug, competitionName)?.let { return@withContext it }

        val negAt = negativeCache[key]
        if (negAt != null && (System.currentTimeMillis() - negAt) < 15L * 60L * 1000L) {
            return@withContext null
        }

        val downloaded = httpGetBitmap(logoUrl)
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

    private fun normalizeLogoBitmap(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(LOGO_SIZE_PX, LOGO_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        val pad = 4f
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
