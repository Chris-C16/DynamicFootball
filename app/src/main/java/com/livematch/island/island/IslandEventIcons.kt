package com.livematch.island.island

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.livematch.island.model.MatchEventType
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object IslandEventIcons {

    private const val MICRO_ICON_PX = 48
    private const val LIVE_DOT_PX = 24
    private const val COMP_ICON_PX = 36

    private val frameCache = ConcurrentHashMap<String, List<Bitmap>>()
    private val singleCache = ConcurrentHashMap<String, Bitmap>()

    fun getLiveDotFrames(): List<Bitmap> {
        return frameCache.getOrPut("live_dot") {
            val alphas = listOf(50, 120, 180, 95)
            val radii = listOf(0.28f, 0.36f, 0.44f, 0.34f)
            List(4) { idx ->
                val bmp = Bitmap.createBitmap(LIVE_DOT_PX, LIVE_DOT_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val c = LIVE_DOT_PX / 2f
                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(alphas[idx], 74, 222, 128)
                }
                canvas.drawCircle(c, c, LIVE_DOT_PX * radii[idx], haloPaint)

                val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FF22C55E")
                }
                canvas.drawCircle(c, c, LIVE_DOT_PX * 0.22f, corePaint)
                bmp
            }
        }
    }

    fun getGoalBallFrames(): List<Bitmap> {
        return frameCache.getOrPut("goal_ball_6") {
            List(6) { idx ->
                val angleDeg = idx * 12f
                val pulseScale = 1f + if (idx % 2 == 1) 0.06f else 0f
                drawFootballFrame(angleDeg, pulseScale, highlightGlow = true)
            }
        }
    }

    fun getCompetitionIcon(accentHex: String): Bitmap {
        return singleCache.getOrPut("comp_$accentHex") {
            val bmp = Bitmap.createBitmap(COMP_ICON_PX, COMP_ICON_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val s = COMP_ICON_PX.toFloat()
            val accent = runCatching { Color.parseColor(accentHex) }.getOrDefault(Color.parseColor("#38BDF8"))

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                alpha = 52
            }
            canvas.drawCircle(s / 2f, s / 2f, s * 0.44f, bgPaint)

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.0f
                color = accent
            }
            canvas.drawCircle(s / 2f, s / 2f, s * 0.42f, strokePaint)

            // Trophy cup silhouette inside badge
            val cupPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            val cup = Path().apply {
                moveTo(s * 0.34f, s * 0.30f)
                lineTo(s * 0.66f, s * 0.30f)
                lineTo(s * 0.61f, s * 0.54f)
                lineTo(s * 0.53f, s * 0.59f)
                lineTo(s * 0.53f, s * 0.68f)
                lineTo(s * 0.62f, s * 0.72f)
                lineTo(s * 0.38f, s * 0.72f)
                lineTo(s * 0.47f, s * 0.68f)
                lineTo(s * 0.47f, s * 0.59f)
                lineTo(s * 0.39f, s * 0.54f)
                close()
            }
            canvas.drawPath(cup, cupPaint)
            bmp
        }
    }

    fun getEventFrames6(type: MatchEventType, isGoalHighlight: Boolean): List<Bitmap> {
        val frames = when (type) {
            MatchEventType.GOAL, MatchEventType.PENALTY_SCORED ->
                if (isGoalHighlight) getGoalBallFrames() else listOf(drawFootballFrame(0f, 1f, false))
            MatchEventType.YELLOW_CARD -> getCardFrames("#FEF08A", "#EAB308", "yellow_card")
            MatchEventType.RED_CARD -> getCardFrames("#FCA5A5", "#DC2626", "red_card")
            MatchEventType.DOUBLE_YELLOW -> getDoubleYellowFrames()
            MatchEventType.SUBSTITUTION -> getSubstitutionFrames()
            MatchEventType.VAR_CHECK -> getVarMonitorFrames()
            MatchEventType.VAR_DISALLOWED -> getVarMonitorFrames()
            MatchEventType.PENALTY_AWARDED, MatchEventType.VAR_PENALTY, MatchEventType.PENALTIES, MatchEventType.PENALTY_MISSED ->
                getPenaltyFrames()
            MatchEventType.KICKOFF, MatchEventType.SECOND_HALF -> getPlayWhistleFrames("#22C55E", "#15803D", "kickoff")
            MatchEventType.HALFTIME -> getPauseFrames()
            MatchEventType.EXTRA_TIME, MatchEventType.ADDED_TIME -> getExtraTimeFrames()
            MatchEventType.FULLTIME -> getFullTimeFinishFrames()
            MatchEventType.SCORE_UPDATE -> listOf(drawFootballFrame(0f, 1f, false))
        }
        return expandToSixFrames(frames)
    }

    private fun expandToSixFrames(src: List<Bitmap>): List<Bitmap> {
        if (src.size >= 6) return src.take(6)
        if (src.size == 1) return List(6) { src[0] }
        if (src.size == 4) return listOf(src[0], src[1], src[2], src[3], src[2], src[1])
        return List(6) { idx -> src[idx % src.size] }
    }

    private fun drawFootballFrame(angleDeg: Float, scale: Float, highlightGlow: Boolean): Bitmap {
        val key = "ball_v2_${angleDeg.toInt()}_${(scale * 100).toInt()}_$highlightGlow"
        return singleCache.getOrPut(key) {
            val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val c = MICRO_ICON_PX / 2f
            val r = (MICRO_ICON_PX * 0.37f) * scale

            if (highlightGlow) {
                val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(90, 250, 204, 21)
                }
                canvas.drawCircle(c, c, r * 1.24f, glow)
            }

            val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    c - r * 0.7f, c - r * 0.7f, c + r * 0.8f, c + r * 0.8f,
                    Color.WHITE,
                    Color.parseColor("#FFE2E8F0"),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(c, c, r, ballPaint)

            val clipCircle = Path().apply {
                addCircle(c, c, r, Path.Direction.CW)
            }
            val seamColor = Color.parseColor("#FF0F172A")
            val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = seamColor
                style = Paint.Style.FILL
            }
            val spokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = seamColor
                strokeWidth = 1.6f
                strokeCap = Paint.Cap.ROUND
            }

            canvas.save()
            canvas.clipPath(clipCircle)
            canvas.rotate(angleDeg, c, c)

            // Center pentagon
            val pr = r * 0.37f
            val centerPent = Path()
            for (i in 0 until 5) {
                val rad = Math.toRadians((i * 72.0) - 90.0)
                val px = c + (pr * cos(rad)).toFloat()
                val py = c + (pr * sin(rad)).toFloat()
                if (i == 0) centerPent.moveTo(px, py) else centerPent.lineTo(px, py)
            }
            centerPent.close()
            canvas.drawPath(centerPent, darkPaint)

            // 5 symmetrical spokes + outer perimeter pentagon triangles
            for (i in 0 until 5) {
                val angle = (i * 72.0) - 90.0
                val rad = Math.toRadians(angle)
                val x1 = c + (pr * 0.90f * cos(rad)).toFloat()
                val y1 = c + (pr * 0.90f * sin(rad)).toFloat()
                val x2 = c + (r * 0.76f * cos(rad)).toFloat()
                val y2 = c + (r * 0.76f * sin(rad)).toFloat()
                canvas.drawLine(x1, y1, x2, y2, spokePaint)

                val radLeft = Math.toRadians(angle - 20.0)
                val radRight = Math.toRadians(angle + 20.0)
                val outerPatch = Path().apply {
                    moveTo(c + (r * 0.72f * cos(rad)).toFloat(), c + (r * 0.72f * sin(rad)).toFloat())
                    lineTo(c + (r * 1.06f * cos(radLeft)).toFloat(), c + (r * 1.06f * sin(radLeft)).toFloat())
                    lineTo(c + (r * 1.06f * cos(radRight)).toFloat(), c + (r * 1.06f * sin(radRight)).toFloat())
                    close()
                }
                canvas.drawPath(outerPatch, darkPaint)
            }

            canvas.restore()

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.8f
                color = seamColor
            }
            canvas.drawCircle(c, c, r, borderPaint)

            bmp
        }
    }

    private fun getCardFrames(topHex: String, bottomHex: String, key: String): List<Bitmap> {
        return frameCache.getOrPut(key) {
            val tilts = listOf(-10f, -4f, 6f, -2f)
            tilts.map { tilt ->
                val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val c = MICRO_ICON_PX / 2f
                canvas.save()
                canvas.rotate(tilt, c, c)

                val rect = RectF(c - 10f, c - 14f, c + 10f, c + 14f)
                val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        rect.left, rect.top, rect.right, rect.bottom,
                        Color.parseColor(topHex),
                        Color.parseColor(bottomHex),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, 4.5f, 4.5f, cardPaint)

                val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.6f
                    color = Color.argb(200, 255, 255, 255)
                }
                canvas.drawRoundRect(rect, 4.5f, 4.5f, rimPaint)
                canvas.restore()
                bmp
            }
        }
    }

    private fun getDoubleYellowFrames(): List<Bitmap> {
        return frameCache.getOrPut("double_yellow") {
            val offsets = listOf(0f, 1.5f, 2.5f, 1.2f)
            offsets.map { shift ->
                val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val c = MICRO_ICON_PX / 2f

                // Yellow card behind
                canvas.save()
                canvas.rotate(-14f, c - 3f, c)
                val yRect = RectF(c - 13f - shift, c - 13f, c + 3f - shift, c + 11f)
                val yPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFACC15") }
                canvas.drawRoundRect(yRect, 3.8f, 3.8f, yPaint)
                canvas.restore()

                // Red card in front
                canvas.save()
                canvas.rotate(10f, c + 4f, c)
                val rRect = RectF(c - 2f + shift, c - 11f, c + 14f + shift, c + 13f)
                val rPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFEF4444") }
                canvas.drawRoundRect(rRect, 3.8f, 3.8f, rPaint)
                val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.4f
                    color = Color.WHITE
                }
                canvas.drawRoundRect(rRect, 3.8f, 3.8f, rim)
                canvas.restore()
                bmp
            }
        }
    }

    private fun getSubstitutionFrames(): List<Bitmap> {
        return frameCache.getOrPut("substitution") {
            val shifts = listOf(-2.5f, 0f, 2.5f, 0f)
            shifts.map { dy ->
                val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val s = MICRO_ICON_PX.toFloat()

                // Green IN arrow (left, pointing up)
                val inPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FF22C55E")
                    strokeWidth = 4.2f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    style = Paint.Style.STROKE
                }
                val inX = s * 0.34f
                canvas.drawLine(inX, s * 0.74f + dy, inX, s * 0.28f + dy, inPaint)
                val inHead = Path().apply {
                    moveTo(inX - 6f, s * 0.38f + dy)
                    lineTo(inX, s * 0.25f + dy)
                    lineTo(inX + 6f, s * 0.38f + dy)
                }
                canvas.drawPath(inHead, inPaint)

                // Red OUT arrow (right, pointing down)
                val outPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FFEF4444")
                    strokeWidth = 4.2f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    style = Paint.Style.STROKE
                }
                val outX = s * 0.66f
                canvas.drawLine(outX, s * 0.26f - dy, outX, s * 0.72f - dy, outPaint)
                val outHead = Path().apply {
                    moveTo(outX - 6f, s * 0.62f - dy)
                    lineTo(outX, s * 0.75f - dy)
                    lineTo(outX + 6f, s * 0.62f - dy)
                }
                canvas.drawPath(outHead, outPaint)
                bmp
            }
        }
    }

    private fun getVarMonitorFrames(): List<Bitmap> {
        return frameCache.getOrPut("var_monitor") {
            val alphas = listOf(140, 215, 255, 190)
            alphas.map { pulseAlpha ->
                val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val s = MICRO_ICON_PX.toFloat()

                // Monitor screen
                val screenRect = RectF(6f, 9f, s - 6f, s - 13f)
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FF111827")
                }
                canvas.drawRoundRect(screenRect, 6f, 6f, bgPaint)

                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 2.4f
                    color = Color.argb(pulseAlpha, 245, 158, 11)
                }
                canvas.drawRoundRect(screenRect, 6f, 6f, borderPaint)

                // Monitor stand
                val standPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FF94A3B8")
                    strokeWidth = 2.6f
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(s * 0.5f, s - 13f, s * 0.5f, s - 7f, standPaint)
                canvas.drawLine(s * 0.32f, s - 7f, s * 0.68f, s - 7f, standPaint)

                // "VAR" text inside screen
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textAlign = Paint.Align.CENTER
                    textSize = 11.5f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                }
                canvas.drawText("VAR", s * 0.5f, s * 0.50f, textPaint)

                // Crisp red corner disallow badge
                val badgeCenter = OffsetF(s - 9f, 11f)
                val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(pulseAlpha, 239, 68, 68)
                }
                canvas.drawCircle(badgeCenter.x, badgeCenter.y, 7f, badgeBg)
                val slashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    strokeWidth = 2.0f
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(badgeCenter.x - 3f, badgeCenter.y - 3f, badgeCenter.x + 3f, badgeCenter.y + 3f, slashPaint)
                canvas.drawLine(badgeCenter.x + 3f, badgeCenter.y - 3f, badgeCenter.x - 3f, badgeCenter.y + 3f, slashPaint)
                bmp
            }
        }
    }

    private fun getPenaltyFrames(): List<Bitmap> {
        return frameCache.getOrPut("penalty") {
            val scales = listOf(0.95f, 1.03f, 1.08f, 1.00f)
            scales.map { sc ->
                val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val s = MICRO_ICON_PX.toFloat()

                val postPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3.0f
                    strokeCap = Paint.Cap.ROUND
                    color = Color.WHITE
                }
                canvas.drawLine(10f, 34f, 10f, 12f, postPaint)
                canvas.drawLine(10f, 12f, s - 10f, 12f, postPaint)
                canvas.drawLine(s - 10f, 12f, s - 10f, 34f, postPaint)

                val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FF22C55E")
                }
                canvas.drawCircle(s * 0.5f, 27f, 6.2f * sc, ballPaint)
                val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                canvas.drawCircle(s * 0.5f, 27f, 3.6f * sc, inner)
                bmp
            }
        }
    }

    private fun getPlayWhistleFrames(c1: String, c2: String, key: String): List<Bitmap> {
        return frameCache.getOrPut(key) {
            val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val c = MICRO_ICON_PX / 2f
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, MICRO_ICON_PX.toFloat(), MICRO_ICON_PX.toFloat(), Color.parseColor(c1), Color.parseColor(c2), Shader.TileMode.CLAMP)
            }
            canvas.drawCircle(c, c, 17f, bg)
            val tri = Path().apply {
                moveTo(c - 5f, c - 8f)
                lineTo(c + 9f, c)
                lineTo(c - 5f, c + 8f)
                close()
            }
            val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawPath(tri, fg)
            listOf(bmp)
        }
    }

    private fun getPauseFrames(): List<Bitmap> {
        return frameCache.getOrPut("halftime") {
            val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val c = MICRO_ICON_PX / 2f
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF6366F1") }
            canvas.drawCircle(c, c, 17f, bg)
            val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawRoundRect(RectF(c - 7f, c - 8f, c - 2f, c + 8f), 2f, 2f, bar)
            canvas.drawRoundRect(RectF(c + 2f, c - 8f, c + 7f, c + 8f), 2f, 2f, bar)
            listOf(bmp)
        }
    }

    private fun getExtraTimeFrames(): List<Bitmap> {
        return frameCache.getOrPut("extratime") {
            val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val c = MICRO_ICON_PX / 2f
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3.2f
                color = Color.parseColor("#FF38BDF8")
            }
            canvas.drawCircle(c, c + 1f, 14f, ring)
            val hand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                strokeWidth = 2.6f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(c, c + 1f, c, c - 7f, hand)
            canvas.drawLine(c, c + 1f, c + 6f, c + 3f, hand)
            listOf(bmp)
        }
    }

    private fun getFullTimeFinishFrames(): List<Bitmap> {
        return frameCache.getOrPut("fulltime") {
            val bmp = Bitmap.createBitmap(MICRO_ICON_PX, MICRO_ICON_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val c = MICRO_ICON_PX / 2f
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF334155") }
            canvas.drawCircle(c, c, 17f, bg)
            val check = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = Color.parseColor("#FF4ADE80")
            }
            val path = Path().apply {
                moveTo(c - 7f, c)
                lineTo(c - 2f, c + 6f)
                lineTo(c + 8f, c - 6f)
            }
            canvas.drawPath(path, check)
            listOf(bmp)
        }
    }

    private data class OffsetF(val x: Float, val y: Float)
}
