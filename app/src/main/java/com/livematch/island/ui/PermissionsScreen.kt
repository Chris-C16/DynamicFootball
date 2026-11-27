package com.livematch.island.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.livematch.island.AppPreferences
import com.livematch.island.engine.DirettaListenerService

@Composable
fun PermissionsScreen(
    font: FontFamily,
    refreshTick: Int,
    onRequestNotifications: () -> Unit,
    onContinueToHome: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    val shaderStatus by LiquidGlassDiagnostics.shaderStatus.collectAsState()
    val shaderSafeMode by AppPreferences.shaderSafeMode.collectAsState()
    val shaderFailed = shaderSafeMode ||
        (shaderStatus != "AGSL Vogel16 OK" && shaderStatus != "AGSL non inizializzato")

    val autoStartDone by AppPreferences.autoStartStepDone.collectAsState()
    var postNotifOk by remember { mutableStateOf(DirettaListenerService.areNotificationsEnabled(context)) }
    var listenerGranted by remember { mutableStateOf(DirettaListenerService.isNotificationAccessGranted(context)) }
    var batteryOk by remember { mutableStateOf(DirettaListenerService.isIgnoringBatteryOptimizations(context)) }
    var awaitingAutoStartReturn by remember { mutableStateOf(false) }

    var rootTopLeft by remember { mutableStateOf(Offset.Zero) }
    var badgeBounds by remember { mutableStateOf(Rect.Zero) }
    var card1Bounds by remember { mutableStateOf(Rect.Zero) }
    var card2Bounds by remember { mutableStateOf(Rect.Zero) }
    var card3Bounds by remember { mutableStateOf(Rect.Zero) }
    var card4Bounds by remember { mutableStateOf(Rect.Zero) }
    var ctaBounds by remember { mutableStateOf(Rect.Zero) }

    fun recheckAll() {
        val pOk = DirettaListenerService.areNotificationsEnabled(context)
        val lOk = DirettaListenerService.isNotificationAccessGranted(context)
        val bOk = DirettaListenerService.isIgnoringBatteryOptimizations(context)
        postNotifOk = pOk
        listenerGranted = lOk
        batteryOk = bOk
        if (bOk) AppPreferences.markBatteryStepDone(context, true)
        if (pOk && lOk) {
            DirettaListenerService.ensureConnected(context)
        }
    }

    LaunchedEffect(refreshTick) { recheckAll() }

    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (awaitingAutoStartReturn) {
                    awaitingAutoStartReturn = false
                    AppPreferences.markAutoStartStepDone(context, true)
                }
                recheckAll()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    val badgeRad = with(density) { 24.dp.toPx() }
    val cardRad = with(density) { 26.dp.toPx() }
    val ctaRad = with(density) { 26.dp.toPx() }

    val renderEffect = rememberLiquidGlassRenderEffect(
        shape0 = if (badgeBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(badgeBounds.translate(-rootTopLeft.x, -rootTopLeft.y), badgeRad, 1.0f),
        shape1 = if (card1Bounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(card1Bounds.translate(-rootTopLeft.x, -rootTopLeft.y), cardRad, 1.0f),
        shape2 = if (card2Bounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(card2Bounds.translate(-rootTopLeft.x, -rootTopLeft.y), cardRad, 1.0f),
        shape3 = if (card3Bounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(card3Bounds.translate(-rootTopLeft.x, -rootTopLeft.y), cardRad, 1.0f),
        shape4 = if (card4Bounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(card4Bounds.translate(-rootTopLeft.x, -rootTopLeft.y), cardRad, 1.0f),
        shape5 = if (ctaBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(ctaBounds.translate(-rootTopLeft.x, -rootTopLeft.y), ctaRad, 1.35f),
        densityPx = density.density
    )

    val essentialReady = postNotifOk && listenerGranted

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootTopLeft = it.boundsInRoot().topLeft }
    ) {
        // Layer 0: Backdrop sotto shader AGSL
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { this.renderEffect = renderEffect }
        ) {
            LiquidFootballBackdrop(homeAccentHex = "#2563EB", awayAccentHex = "#22C55E")
        }

        // Layer 1: Contenuto cristallino non filtrato
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(72.dp)
                    .reportBoundsInRoot { badgeBounds = it }
                    .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(24.dp), tintAlpha = 0.42f)
                    .iosGlassSurfaceBorder(RoundedCornerShape(24.dp), elevated = true)
            ) {
                LiveMatchGlassEmblem(modifier = Modifier.size(50.dp))
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = "LiveMatch Island",
                fontFamily = font,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 27.sp,
                letterSpacing = (-0.7).sp,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = "Configura i permessi HyperOS 3 per gol istantanei nella pillola.",
                fontFamily = font,
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
                color = Color(0xFFCBD5E1),
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(22.dp))

            PermissionStepCard(
                stepNumber = "1",
                title = "Notifiche & HyperIsland",
                subtitle = "Obbligatorio per mostrare punteggi e gol live in tempo reale.",
                buttonLabel = if (postNotifOk) "Attivo" else "Consenti",
                completed = postNotifOk,
                shaderFailed = shaderFailed,
                font = font,
                onBounds = { card1Bounds = it },
                onClick = onRequestNotifications
            )

            Spacer(Modifier.height(12.dp))

            PermissionStepCard(
                stepNumber = "2",
                title = "Accesso alle Notifiche",
                subtitle = "Intercetta istantaneamente le notifiche push di Diretta / Flashscore.",
                buttonLabel = if (listenerGranted) "Attivo" else "Attiva",
                completed = listenerGranted,
                shaderFailed = shaderFailed,
                font = font,
                onBounds = { card2Bounds = it },
                onClick = { SystemSettingsNavigator.openNotificationListenerSettings(context) }
            )

            Spacer(Modifier.height(12.dp))

            PermissionStepCard(
                stepNumber = "3",
                title = "Batteria senza restrizioni",
                subtitle = "Evita che HyperOS sospenda l'orologio partita o i gol in background.",
                buttonLabel = if (batteryOk) "Attivo" else "Imposta",
                completed = batteryOk,
                shaderFailed = shaderFailed,
                font = font,
                onBounds = { card3Bounds = it },
                onClick = { SystemSettingsNavigator.requestIgnoreBatteryOptimizations(context) }
            )

            Spacer(Modifier.height(12.dp))

            PermissionStepCard(
                stepNumber = "4",
                title = "Avvio Automatico Xiaomi",
                subtitle = "Consente al listener di riagganciarsi automaticamente dopo il riavvio.",
                buttonLabel = if (autoStartDone) "Aperto" else "AutoStart",
                completed = autoStartDone,
                shaderFailed = shaderFailed,
                font = font,
                onBounds = { card4Bounds = it },
                onClick = {
                    awaitingAutoStartReturn = true
                    SystemSettingsNavigator.openXiaomiAutoStartOrAppInfo(context)
                }
            )

            Spacer(Modifier.height(22.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .reportBoundsInRoot { ctaBounds = it }
                    .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(26.dp), tintAlpha = 0.56f)
                    .iosGlassSurfaceBorder(
                        shape = RoundedCornerShape(26.dp),
                        elevated = essentialReady,
                        tintColor = if (essentialReady) {
                            Color(0xFF22C55E).copy(alpha = 0.34f)
                        } else {
                            Color.White.copy(alpha = 0.06f)
                        }
                    )
                    .clickable(enabled = essentialReady) {
                        DirettaListenerService.ensureConnected(context)
                        onContinueToHome()
                    }
            ) {
                Text(
                    text = if (essentialReady) "Entra in LiveMatch Island" else "Attiva almeno passi 1 e 2",
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = if (essentialReady) Color.White else Color.White.copy(alpha = 0.55f)
                )
            }
        }
    }
}

@Composable
private fun PermissionStepCard(
    stepNumber: String,
    title: String,
    subtitle: String,
    buttonLabel: String,
    completed: Boolean,
    shaderFailed: Boolean,
    font: FontFamily,
    onBounds: (Rect) -> Unit,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 520f),
        label = "permCardScale"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .reportBoundsInRoot(onBounds)
            .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(26.dp), tintAlpha = 0.44f)
            .iosGlassSurfaceBorder(RoundedCornerShape(26.dp), elevated = !completed, pressed = pressed)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(
                    if (completed) Color(0xFF22C55E).copy(alpha = 0.28f)
                    else Color.White.copy(alpha = 0.10f)
                )
                .border(
                    width = 1.dp,
                    color = if (completed) Color(0xFF86EFAC) else Color.White.copy(alpha = 0.35f),
                    shape = CircleShape
                )
        ) {
            Text(
                text = if (completed) "✓" else stepNumber,
                fontFamily = font,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = if (completed) Color(0xFF86EFAC) else Color.White
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = font,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = Color.White
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontFamily = font,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = Color(0xFFCBD5E1)
            )
        }

        Spacer(Modifier.width(10.dp))

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = 86.dp, height = 36.dp)
                .iosGlassSurfaceBorder(
                    shape = RoundedCornerShape(50),
                    elevated = !completed,
                    pressed = pressed,
                    tintColor = if (completed) Color(0xFF22C55E).copy(alpha = 0.25f) else Color.Transparent
                )
        ) {
            Text(
                text = buttonLabel,
                fontFamily = font,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.5.sp,
                color = if (completed) Color(0xFF86EFAC) else Color.White
            )
        }
    }
}
