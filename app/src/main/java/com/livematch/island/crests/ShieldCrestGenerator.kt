package com.livematch.island.crests

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import com.livematch.island.model.TeamIdentityHelper
import kotlin.math.abs

object ShieldCrestGenerator {

    private data class ShieldColors(val topHex: String, val bottomHex: String, val accentHex: String)

    private val gradients = listOf(
        ShieldColors("#2563EB", "#1E3A8A", "#60A5FA"),
        ShieldColors("#DC2626", "#7F1D1D", "#F87171"),
        ShieldColors("#059669", "#064E3B", "#34D399"),
        ShieldColors("#7C3AED", "#4C1D95", "#A78BFA"),
        ShieldColors("#D97706", "#78350F", "#FBBF24"),
        ShieldColors("#0284C7", "#0C4A6E", "#38BDF8"),
        ShieldColors("#DB2777", "#831843", "#F472B6"),
        ShieldColors("#0D9488", "#134E4A", "#2DD4BF")
    )

    fun generateShield(teamName: String): Pair<Bitmap, String> {
        val size = CrestBitmapProcessor.CREST_SIZE_PX
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val colors = gradients[abs(teamName.trim().lowercase().hashCode()) % gradients.size]
        val w = size.toFloat()
        val h = size.toFloat()

        val shieldPath = Path().apply {
            moveTo(w * 0.50f, h * 0.08f)
            lineTo(w * 0.85f, h * 0.19f)
            cubicTo(w * 0.86f, h * 0.54f, w * 0.77f, h * 0.78f, w * 0.50f, h * 0.92f)
            cubicTo(w * 0.23f, h * 0.78f, w * 0.14f, h * 0.54f, w * 0.15f, h * 0.19f)
            close()
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, h * 0.08f,
                w, h * 0.92f,
                Color.parseColor(colors.topHex),
                Color.parseColor(colors.bottomHex),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawPath(shieldPath, fillPaint)

        // Subtle glass sheen across upper half
        canvas.save()
        canvas.clipPath(shieldPath)
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, h * 0.08f,
                0f, h * 0.54f,
                Color.argb(95, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h * 0.54f, sheenPaint)
        canvas.restore()

        // Crisp outer glass border
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
            color = Color.argb(210, 255, 255, 255)
        }
        canvas.drawPath(shieldPath, borderPaint)

        // Inner accent border
        val innerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            color = Color.parseColor(colors.accentHex)
            alpha = 180
        }
        canvas.save()
        canvas.scale(0.92f, 0.92f, w * 0.5f, h * 0.5f)
        canvas.drawPath(shieldPath, innerBorderPaint)
        canvas.restore()

        // 3-letter crisp monogram
        val code = TeamIdentityHelper.generateTeamCode(teamName)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 27f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.04f
            setShadowLayer(4f, 0f, 2f, Color.argb(140, 0, 0, 0))
        }
        val textY = h * 0.50f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(code, w * 0.5f, textY, textPaint)

        return bitmap to colors.accentHex
    }
}
