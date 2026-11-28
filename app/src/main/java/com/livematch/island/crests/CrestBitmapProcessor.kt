package com.livematch.island.crests

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.livematch.island.model.EventSide
import kotlin.math.abs

object CrestBitmapProcessor {

    const val CREST_SIZE_PX = 112
    const val ISLAND_ICON_SIZE_PX = 96
    const val FOCUS_PICS_SIZE_PX = 64
    const val DARK_CREST_LUMINANCE_THRESHOLD = 0.24f

    fun computeAverageOpaqueLuminance(source: Bitmap): Float {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return 1f
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        return computeAverageOpaqueLuminanceFromArgb(pixels)
    }

    fun computeAverageOpaqueLuminanceFromArgb(pixels: IntArray): Float {
        var sumLum = 0.0
        var count = 0
        for (px in pixels) {
            val alpha = (px ushr 24) and 0xFF
            if (alpha < 48) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            sumLum += lum
            count++
        }
        return if (count == 0) 1f else (sumLum / count).toFloat()
    }

    fun needsDarkCrestContrastHalo(pixels: IntArray): Boolean {
        return computeAverageOpaqueLuminanceFromArgb(pixels) < DARK_CREST_LUMINANCE_THRESHOLD
    }

    fun normalizeCrestBitmap(source: Bitmap, targetSizePx: Int = CREST_SIZE_PX): Bitmap {
        val out = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val avgLuminance = computeAverageOpaqueLuminance(source)
        val needsDarkHalo = avgLuminance < DARK_CREST_LUMINANCE_THRESHOLD

        if (needsDarkHalo) {
            val center = targetSizePx / 2f
            val radius = targetSizePx * 0.47f
            val haloFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.parseColor("#2EFFFFFF")
            }
            val haloStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (targetSizePx * 0.02f).coerceAtLeast(1.2f)
                color = Color.parseColor("#44FFFFFF")
            }
            canvas.drawCircle(center, center, radius, haloFillPaint)
            canvas.drawCircle(center, center, radius - haloStrokePaint.strokeWidth / 2f, haloStrokePaint)
        }

        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val padding = if (needsDarkHalo) {
            (targetSizePx * 0.11f).coerceAtLeast(6f)
        } else {
            (targetSizePx * 0.05f).coerceAtLeast(3f)
        }
        val targetSize = targetSizePx - padding * 2f
        val scale = minOf(targetSize / srcW.toFloat(), targetSize / srcH.toFloat())
        val drawW = srcW * scale
        val drawH = srcH * scale
        val left = ((targetSizePx - drawW) / 2f).toInt()
        val top = ((targetSizePx - drawH) / 2f).toInt()
        val dst = Rect(left, top, (left + drawW).toInt(), (top + drawH).toInt())

        canvas.drawBitmap(source, null, dst, paint)
        return out
    }

    private fun resizeBitmapPreserveContent(source: Bitmap, targetSizePx: Int): Bitmap {
        if (source.width == targetSizePx &&
            source.height == targetSizePx &&
            source.config == Bitmap.Config.ARGB_8888
        ) {
            return source
        }
        val out = Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val scale = minOf(targetSizePx / srcW.toFloat(), targetSizePx / srcH.toFloat())
        val drawW = srcW * scale
        val drawH = srcH * scale
        val left = ((targetSizePx - drawW) / 2f).toInt()
        val top = ((targetSizePx - drawH) / 2f).toInt()
        val dst = Rect(left, top, (left + drawW).toInt(), (top + drawH).toInt())
        canvas.drawBitmap(source, null, dst, paint)
        return out
    }

    fun scaleForIslandIcon(source: Bitmap): Bitmap {
        return resizeBitmapPreserveContent(source, ISLAND_ICON_SIZE_PX)
    }

    fun scaleForFocusPicsIcon(source: Bitmap): Bitmap {
        return resizeBitmapPreserveContent(source, FOCUS_PICS_SIZE_PX)
    }

    fun buildDualSmallIslandBitmap(
        homeBitmap: Bitmap,
        awayBitmap: Bitmap,
        goalSide: EventSide? = null,
        highlightHex: String = "#22C55E"
    ): Bitmap {
        val size = ISLAND_ICON_SIZE_PX
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val w = size.toFloat()
        val h = size.toFloat()

        // Crisp dark glass capsule backdrop so smallIslandArea circle/pill is clear over any wallpaper
        val bgRect = RectF(2f, 16f, w - 2f, h - 16f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, bgRect.top,
                w, bgRect.bottom,
                Color.parseColor("#FF101829"),
                Color.parseColor("#FF060911"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(bgRect, h * 0.34f, h * 0.34f, bgPaint)

        val borderColor = if (goalSide != null && goalSide != EventSide.NEUTRAL) {
            runCatching { Color.parseColor(highlightHex) }.getOrDefault(Color.parseColor("#FF22C55E"))
        } else {
            Color.argb(95, 255, 255, 255)
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = if (goalSide != null) 3.0f else 1.8f
            color = borderColor
        }
        canvas.drawRoundRect(bgRect, h * 0.34f, h * 0.34f, borderPaint)

        // Draw home mini-crest on left & away mini-crest on right
        val crestBox = (size * 0.42f).toInt()
        val cy = (size - crestBox) / 2
        val leftDst = Rect(6, cy, 6 + crestBox, cy + crestBox)
        val rightDst = Rect(size - 6 - crestBox, cy, size - 6, cy + crestBox)

        canvas.drawBitmap(homeBitmap, null, leftDst, paint)
        canvas.drawBitmap(awayBitmap, null, rightDst, paint)

        // Subtle center divider dot
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 148, 163, 184)
        }
        canvas.drawCircle(w * 0.5f, h * 0.5f, 2.2f, dotPaint)

        return out
    }

    fun extractDominantVibrantColorHex(bitmap: Bitmap, fallbackHex: String = "#38BDF8"): String {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return fallbackHex

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val hsv = FloatArray(3)
        val bucketScores = HashMap<Int, Float>()
        val bucketRed = HashMap<Int, Long>()
        val bucketGreen = HashMap<Int, Long>()
        val bucketBlue = HashMap<Int, Long>()
        val bucketCount = HashMap<Int, Int>()

        val step = if (pixels.size > 4096) 2 else 1
        var i = 0
        while (i < pixels.size) {
            val px = pixels[i]
            i += step
            val alpha = Color.alpha(px)
            if (alpha < 140) continue

            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            Color.RGBToHSV(r, g, b, hsv)
            val hue = hsv[0]
            val sat = hsv[1]
            val value = hsv[2]

            if (sat < 0.25f) continue
            if (value < 0.16f) continue
            if (value > 0.94f && sat < 0.35f) continue

            val hueBucket = (hue / 15f).toInt().coerceIn(0, 23)
            val weight = (sat * 1.6f + (1f - abs(value - 0.58f)) * 0.8f) * (alpha / 255f)
            bucketScores[hueBucket] = (bucketScores[hueBucket] ?: 0f) + weight
            bucketRed[hueBucket] = (bucketRed[hueBucket] ?: 0L) + r
            bucketGreen[hueBucket] = (bucketGreen[hueBucket] ?: 0L) + g
            bucketBlue[hueBucket] = (bucketBlue[hueBucket] ?: 0L) + b
            bucketCount[hueBucket] = (bucketCount[hueBucket] ?: 0) + 1
        }

        val bestBucket = bucketScores.maxByOrNull { it.value }?.key ?: return fallbackHex
        val count = bucketCount[bestBucket] ?: return fallbackHex
        if (count <= 0) return fallbackHex

        val avgR = ((bucketRed[bestBucket] ?: 0L) / count).toInt().coerceIn(0, 255)
        val avgG = ((bucketGreen[bestBucket] ?: 0L) / count).toInt().coerceIn(0, 255)
        val avgB = ((bucketBlue[bestBucket] ?: 0L) / count).toInt().coerceIn(0, 255)

        val finalHsv = FloatArray(3)
        Color.RGBToHSV(avgR, avgG, avgB, finalHsv)
        finalHsv[1] = finalHsv[1].coerceAtLeast(0.55f)
        finalHsv[2] = finalHsv[2].coerceIn(0.62f, 0.96f)
        val boosted = Color.HSVToColor(finalHsv)
        return String.format("#%06X", boosted and 0xFFFFFF)
    }

    fun deterministicTeamColorHex(teamName: String): String {
        val palette = listOf(
            "#2563EB",
            "#EF4444",
            "#10B981",
            "#F59E0B",
            "#8B5CF6",
            "#06B6D4",
            "#EC4899",
            "#F97316",
            "#3B82F6",
            "#14B8A6"
        )
        val hash = abs(teamName.trim().lowercase().hashCode())
        return palette[hash % palette.size]
    }
}
