package com.livematch.island.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(
    font: FontFamily,
    onFinished: () -> Unit
) {
    var appeared by remember { mutableStateOf(false) }
    var rootTopLeft by remember { mutableStateOf(Offset.Zero) }
    var emblemBounds by remember { mutableStateOf(Rect.Zero) }
    val density = LocalDensity.current

    val scale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.72f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "splashScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(420, easing = FastOutSlowInEasing),
        label = "splashAlpha"
    )

    val pulseTransition = rememberInfiniteTransition(label = "splashPulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseVal"
    )

    LaunchedEffect(Unit) {
        appeared = true
        delay(950L)
        onFinished()
    }

    val shape0 = if (emblemBounds.isEmpty) {
        GlassShapeSpec()
    } else {
        GlassShapeSpec(
            rect = emblemBounds.translate(-rootTopLeft.x, -rootTopLeft.y),
            cornerRadiusPx = with(density) { 30.dp.toPx() },
            style = 1.0f
        )
    }

    val renderEffect = rememberLiquidGlassRenderEffect(
        shape0 = shape0,
        densityPx = density.density
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootTopLeft = it.boundsInRoot().topLeft }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { this.renderEffect = renderEffect }
        ) {
            LiquidFootballBackdrop(
                homeAccentHex = "#2563EB",
                awayAccentHex = "#22C55E"
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                },
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(106.dp)
                    .reportBoundsInRoot { emblemBounds = it }
                    .iosGlassSurfaceBorder(RoundedCornerShape(30.dp), elevated = true)
            ) {
                LiveMatchGlassEmblem(pulse = pulse, modifier = Modifier.size(72.dp))
            }

            Spacer(Modifier.height(22.dp))

            Text(
                text = "LiveMatch Island",
                fontFamily = font,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 30.sp,
                letterSpacing = (-0.8).sp,
                color = Color.White
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = "HyperOS 3 • Diretta Live Scoreboard",
                fontFamily = font,
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
                letterSpacing = (-0.2).sp,
                color = Color(0xFF94A3B8)
            )
        }
    }
}

@Composable
fun LiveMatchGlassEmblem(
    pulse: Float = 1f,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Top HyperIsland Scoreboard Pill
        val pillW = w * 0.86f
        val pillH = h * 0.28f
        val pillLeft = (w - pillW) / 2f
        val pillTop = h * 0.12f

        drawRoundRect(
            color = Color(0xE6050811),
            topLeft = Offset(pillLeft, pillTop),
            size = Size(pillW, pillH),
            cornerRadius = CornerRadius(pillH / 2f, pillH / 2f)
        )
        drawRoundRect(
            brush = Brush.linearGradient(
                listOf(Color(0xCC38BDF8), Color(0x88FFFFFF), Color(0xCC22C55E))
            ),
            topLeft = Offset(pillLeft, pillTop),
            size = Size(pillW, pillH),
            cornerRadius = CornerRadius(pillH / 2f, pillH / 2f),
            style = Stroke(width = w * 0.025f)
        )

        // Pulsing live green dot
        drawCircle(
            color = Color(0xFF22C55E).copy(alpha = 0.28f),
            radius = pillH * 0.28f * pulse,
            center = Offset(pillLeft + pillW * 0.18f, pillTop + pillH / 2f)
        )
        drawCircle(
            color = Color(0xFF4ADE80),
            radius = pillH * 0.16f,
            center = Offset(pillLeft + pillW * 0.18f, pillTop + pillH / 2f)
        )

        // Score bars inside capsule
        val barH = pillH * 0.36f
        val barY = pillTop + (pillH - barH) / 2f
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(pillLeft + pillW * 0.36f, barY),
            size = Size(pillW * 0.11f, barH),
            cornerRadius = CornerRadius(3f, 3f)
        )
        drawRoundRect(
            color = Color(0xFF38BDF8),
            topLeft = Offset(pillLeft + pillW * 0.51f, pillTop + pillH * 0.44f),
            size = Size(pillW * 0.08f, pillH * 0.12f),
            cornerRadius = CornerRadius(2f, 2f)
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(pillLeft + pillW * 0.63f, barY),
            size = Size(pillW * 0.11f, barH),
            cornerRadius = CornerRadius(3f, 3f)
        )

        // Crisp Vector Football below capsule
        val ballCenter = Offset(w * 0.5f, h * 0.70f)
        val ballRadius = w * 0.23f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White, Color(0xFFCBD5E1)),
                center = Offset(ballCenter.x - ballRadius * 0.3f, ballCenter.y - ballRadius * 0.3f),
                radius = ballRadius * 1.4f
            ),
            radius = ballRadius,
            center = ballCenter
        )
        drawCircle(
            color = Color(0xFF0F172A),
            radius = ballRadius,
            center = ballCenter,
            style = Stroke(width = w * 0.025f)
        )

        val pentagon = Path().apply {
            val r = ballRadius * 0.42f
            moveTo(ballCenter.x, ballCenter.y - r)
            lineTo(ballCenter.x + r * 0.95f, ballCenter.y - r * 0.31f)
            lineTo(ballCenter.x + r * 0.59f, ballCenter.y + r * 0.81f)
            lineTo(ballCenter.x - r * 0.59f, ballCenter.y + r * 0.81f)
            lineTo(ballCenter.x - r * 0.95f, ballCenter.y - r * 0.31f)
            close()
        }
        drawPath(pentagon, color = Color(0xFF0F172A))

        val spokeWidth = w * 0.022f
        val rIn = ballRadius * 0.40f
        drawLine(
            color = Color(0xFF0F172A),
            start = Offset(ballCenter.x, ballCenter.y - rIn),
            end = Offset(ballCenter.x, ballCenter.y - ballRadius),
            strokeWidth = spokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color(0xFF0F172A),
            start = Offset(ballCenter.x + rIn * 0.95f, ballCenter.y - rIn * 0.31f),
            end = Offset(ballCenter.x + ballRadius * 0.95f, ballCenter.y - ballRadius * 0.31f),
            strokeWidth = spokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color(0xFF0F172A),
            start = Offset(ballCenter.x - rIn * 0.95f, ballCenter.y - rIn * 0.31f),
            end = Offset(ballCenter.x - ballRadius * 0.95f, ballCenter.y - ballRadius * 0.31f),
            strokeWidth = spokeWidth,
            cap = StrokeCap.Round
        )
    }
}
