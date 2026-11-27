package com.livematch.island.crests

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs

object CrestBitmapProcessor {

    const val CREST_SIZE_PX = 112

    fun normalizeCrestBitmap(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(CREST_SIZE_PX, CREST_SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val padding = 6f
        val targetSize = CREST_SIZE_PX - padding * 2f
        val scale = minOf(targetSize / srcW.toFloat(), targetSize / srcH.toFloat())
        val drawW = srcW * scale
        val drawH = srcH * scale
        val left = ((CREST_SIZE_PX - drawW) / 2f).toInt()
        val top = ((CREST_SIZE_PX - drawH) / 2f).toInt()
        val dst = Rect(left, top, (left + drawW).toInt(), (top + drawH).toInt())

        canvas.drawBitmap(source, null, dst, paint)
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

            // Filter grays, near-whites, near-blacks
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

        // Ensure highlight color remains punchy on dark HyperIsland surfaces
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
