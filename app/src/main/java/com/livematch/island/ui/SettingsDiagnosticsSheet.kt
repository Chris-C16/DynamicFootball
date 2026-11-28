package com.livematch.island.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.livematch.island.AppPreferences
import com.livematch.island.PillDisplayMode
import com.livematch.island.TargetFps
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.engine.DirettaListenerService
import com.livematch.island.engine.InstalledAppInfo
import com.livematch.island.engine.MatchStateRepository
import com.livematch.island.engine.SourceAppMatcher
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.island.MatchIslandPayloadBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDiagnosticsSheet(
    font: FontFamily,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val composeView = LocalView.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val serviceConnected by DirettaListenerService.isServiceConnected.collectAsState()
    val sourceFilter by AppPreferences.sourcePackageFilter.collectAsState()
    val targetFps by AppPreferences.targetFps.collectAsState()
    val silenceDuplicate by AppPreferences.silenceDuplicate.collectAsState()
    val rightNoCrest by AppPreferences.rightSideNoCrestFallback.collectAsState()
    val pillDisplayMode by AppPreferences.pillDisplayMode.collectAsState()
    val goalHighlightSecs by AppPreferences.goalHighlightSeconds.collectAsState()
    val shaderStatus by LiquidGlassDiagnostics.shaderStatus.collectAsState()
    val shaderSafeMode by AppPreferences.shaderSafeMode.collectAsState()
    val lastCrash by AppPreferences.lastUncaughtCrash.collectAsState()
    val rawLogs by MatchStateRepository.rawLogs.collectAsState()
    val activeMatches by MatchStateRepository.matches.collectAsState()
    val liveJsonPreview by AppPreferences.lastIslandJsonPreview.collectAsState()

    val postNotifOk = DirettaListenerService.areNotificationsEnabled(context)
    val listenerGranted = DirettaListenerService.isNotificationAccessGranted(context)
    val batteryOk = DirettaListenerService.isIgnoringBatteryOptimizations(context)
    val (appFps, displayHz) = rememberFrameRateTelemetry(targetFps)

    var cacheRefreshTick by remember { mutableIntStateOf(0) }
    val cachedCrestCount = remember(cacheRefreshTick, activeMatches) {
        TeamCrestRepository.cacheCount(context)
    }

    val installedApps by produceState<List<InstalledAppInfo>>(initialValue = emptyList()) {
        value = withContext(Dispatchers.IO) {
            SourceAppMatcher.listInstalledCandidateApps(context)
        }
    }

    val formattedJsonPreview = remember(liveJsonPreview, activeMatches, rightNoCrest, pillDisplayMode) {
        val raw = liveJsonPreview.ifBlank {
            val active = MatchStateRepository.getActiveMatch()
            if (active != null) {
                val now = System.currentTimeMillis()
                MatchIslandPayloadBuilder.buildPayload(
                    match = active,
                    nowMs = now,
                    rightSideNoCrestFallback = rightNoCrest,
                    enableFloat = false,
                    totalMatchCount = activeMatches.size,
                    pillDisplayMode = pillDisplayMode
                ).jsonString
            } else {
                ""
            }
        }
        if (raw.isBlank()) {
            "Nessun payload HyperIsland ancora generato. Avvia o simula una partita."
        } else {
            runCatching { JSONObject(raw).toString(2) }.getOrDefault(raw)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF20A101E),
        contentColor = Color.White,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.38f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            // Header + Green Service Check
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Impostazioni & Diagnostica",
                        fontFamily = font,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        letterSpacing = (-0.5).sp,
                        color = Color.White
                    )
                    Text(
                        text = "HyperOS 3 • Motore Diretta & Liquid Glass",
                        fontFamily = font,
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (serviceConnected) Color(0xFF22C55E).copy(alpha = 0.22f)
                            else Color(0xFFF59E0B).copy(alpha = 0.22f)
                        )
                        .border(
                            1.dp,
                            if (serviceConnected) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                            RoundedCornerShape(50)
                        )
                        .clickable {
                            if (serviceConnected) {
                                DirettaListenerService.ensureConnected(context)
                                Toast.makeText(context, "Servizio connesso e sincronizzato", Toast.LENGTH_SHORT).show()
                            } else {
                                DirettaListenerService.forceHardRebind(context)
                                Toast.makeText(context, "Riaggancio NotificationListener inviato", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = if (serviceConnected) "✓ Servizio OK" else "↻ Riaggancia",
                        fontFamily = font,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = if (serviceConnected) Color(0xFF86EFAC) else Color(0xFFFDE68A)
                    )
                }
            }

            if (lastCrash.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Ultimo crash catturato (tocca per pulire):\n$lastCrash",
                    fontFamily = font,
                    fontSize = 11.sp,
                    color = Color(0xFFFEE2E2),
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFDC2626).copy(alpha = 0.28f))
                        .border(1.dp, Color(0xFFF87171).copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .clickable { AppPreferences.clearLastCrash(context) }
                        .padding(12.dp)
                )
            }

            Spacer(Modifier.height(18.dp))
            SectionTitle("STILE PILLOLA CHIUSA (HYPEROS 3)", font)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    Triple(
                        PillDisplayMode.CRESTS_AND_SCORE,
                        "Stemmi + Gol",
                        "[Stemma] 2  |  1 [Stemma]"
                    ),
                    Triple(
                        PillDisplayMode.TEXT_TEAMS_AND_SCORE,
                        "Sigle + Gol",
                        "NAP 2  |  1 MIL (100% HyperOS)"
                    )
                ).forEach { (mode, title, subtitle) ->
                    val selected = pillDisplayMode == mode
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selected) Color(0xFF2563EB).copy(alpha = 0.34f)
                                else Color.White.copy(alpha = 0.06f)
                            )
                            .border(
                                if (selected) 1.2.dp else 0.8.dp,
                                if (selected) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.16f),
                                RoundedCornerShape(16.dp)
                            )
                            .clickable {
                                AppPreferences.setPillDisplayMode(context, mode)
                                MatchIslandForegroundService.syncNow(
                                    context = context,
                                    forceFloat = false,
                                    isCriticalEvent = true,
                                    forceNotify = true
                                )
                                Toast.makeText(
                                    context,
                                    "Stile pillola aggiornato: $title",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = if (selected) "✓ $title" else title,
                            fontFamily = font,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                            color = Color.White
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            fontFamily = font,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (selected) Color(0xFFBAE6FD) else Color(0xFF94A3B8)
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionTitle("STATO PERMESSI & SISTEMA", font)
            Spacer(Modifier.height(8.dp))

            SheetDiagnosticRow(
                label = "Notifiche & HyperIsland",
                status = if (postNotifOk) "Attivo" else "Richiesto",
                ok = postNotifOk,
                font = font,
                onClick = { SystemSettingsNavigator.openAppNotificationSettings(context) }
            )
            Spacer(Modifier.height(6.dp))
            SheetDiagnosticRow(
                label = "Accesso alle Notifiche",
                status = if (listenerGranted) "Attivo" else "Richiesto",
                ok = listenerGranted,
                font = font,
                onClick = { SystemSettingsNavigator.openNotificationListenerSettings(context) }
            )
            Spacer(Modifier.height(6.dp))
            SheetDiagnosticRow(
                label = "Batteria senza restrizioni",
                status = if (batteryOk) "Ottimizzata OFF" else "Imposta",
                ok = batteryOk,
                font = font,
                onClick = { SystemSettingsNavigator.requestIgnoreBatteryOptimizations(context) }
            )
            Spacer(Modifier.height(6.dp))
            SheetDiagnosticRow(
                label = "Avvio Automatico Xiaomi",
                status = "Apri AutoStart",
                ok = AppPreferences.autoStartStepDone.collectAsState().value,
                font = font,
                onClick = {
                    AppPreferences.markAutoStartStepDone(context, true)
                    SystemSettingsNavigator.openXiaomiAutoStartOrAppInfo(context)
                }
            )
            Spacer(Modifier.height(6.dp))
            SheetDiagnosticRow(
                label = "Motore Liquid Glass AGSL",
                status = if (shaderSafeMode) "Safe Mode (tocca per riattivare)" else shaderStatus,
                ok = !shaderSafeMode && shaderStatus == "AGSL Vogel16 OK",
                font = font,
                onClick = {
                    if (shaderSafeMode) {
                        LiquidGlassDiagnostics.shaderFrameVerified = false
                        AppPreferences.setShaderSafeMode(context, false)
                    }
                }
            )

            Spacer(Modifier.height(20.dp))
            SectionTitle("APP SORGENTE (DIRETTA / FLASHSCORE)", font)
            Spacer(Modifier.height(6.dp))
                Text(
                    text = if (sourceFilter.isBlank()) {
                        "Modalità Auto: intercetta Diretta / Flashscore / LiveSport (elenco filtrato solo su app live score)."
                    } else {
                        "Filtro manuale attivo: $sourceFilter"
                    },
                    fontFamily = font,
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SourceChip(
                    label = "Automatico",
                    selected = sourceFilter.isBlank(),
                    font = font,
                    onClick = { AppPreferences.setSourcePackageFilter(context, "") }
                )
                installedApps.take(20).forEach { app ->
                    SourceChip(
                        label = if (app.isRecommendedSportApp) "★ ${app.label}" else app.label,
                        selected = sourceFilter.equals(app.packageName, ignoreCase = true),
                        font = font,
                        onClick = { AppPreferences.setSourcePackageFilter(context, app.packageName) }
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            SectionTitle("BLOCCO FRAME RATE (30 / 60 / 120 FPS)", font)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TargetFps.entries.forEach { option ->
                    val selected = option == targetFps
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .iosGlassSurfaceBorder(
                                shape = RoundedCornerShape(50),
                                elevated = selected,
                                tintColor = if (selected) Color(0xFF3B82F6).copy(alpha = 0.42f) else Color.White.copy(alpha = 0.05f)
                            )
                            .clickable {
                                AppPreferences.setTargetFps(context, option)
                                (context as? Activity)?.let { act ->
                                    applyFrameRateToComposeView(composeView, act, option.fps)
                                }
                            }
                            .padding(vertical = 10.dp)
                    ) {
                        Text(
                            text = option.label,
                            fontFamily = font,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.sp,
                            color = Color.White
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (appFps > 0 && abs(appFps - targetFps.fps) <= 6) Color(0xFF4ADE80)
                                else Color(0xFF60A5FA)
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Display: ${displayHz} Hz • App: ${if (appFps > 0) "$appFps FPS" else "…"}",
                        fontFamily = font,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = Color.White
                    )
                }
                Text(
                    text = "Target ${targetFps.fps} FPS",
                    fontFamily = font,
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8)
                )
            }

            Spacer(Modifier.height(20.dp))
            SectionTitle("COMPORTAMENTO HYPERISLAND & STEMMI", font)
            Spacer(Modifier.height(8.dp))

            SheetSwitchRow(
                title = "Silenzia duplicato Diretta",
                subtitle = "Cancella la notifica originale Diretta dopo averla elaborata così resta solo la pillola.",
                checked = silenceDuplicate,
                font = font,
                onCheckedChange = { AppPreferences.setSilenceDuplicate(context, it) }
            )
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0EA5E9).copy(alpha = 0.10f))
                    .border(0.8.dp, Color(0xFF38BDF8).copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                    .clickable {
                        val targetPkg = sourceFilter.takeIf { it.isNotBlank() }
                            ?: installedApps.firstOrNull { it.isRecommendedSportApp }?.packageName
                            ?: "eu.livesport.FlashScore_com"
                        val opened = runCatching {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, targetPkg)
                            }
                            context.startActivity(intent)
                        }.isSuccess
                        if (!opened) {
                            runCatching {
                                val fallbackIntent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", targetPkg, null)
                                )
                                context.startActivity(fallbackIntent)
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    "Apri manualmente Impostazioni → App → Diretta → Notifiche",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "Impostazioni Notifiche Diretta →",
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = Color(0xFF7DD3FC)
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Per il miglior risultato: mantieni notifiche Diretta attive, ma disattiva banner fluttuanti, suono e vibrazione.",
                    fontFamily = font,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    color = Color(0xFF94A3B8)
                )
            }
            Spacer(Modifier.height(8.dp))
            SheetSwitchRow(
                title = "Fallback lato destro senza stemma",
                subtitle = "Usa testo compatto \"1 • 74'\" (type 2) se la build HyperOS non disegna l'icona destra.",
                checked = rightNoCrest,
                font = font,
                onCheckedChange = { enabled ->
                    AppPreferences.setRightSideNoCrestFallback(context, enabled)
                    MatchIslandForegroundService.syncNow(
                        context = context,
                        forceFloat = false,
                        isCriticalEvent = true,
                        forceNotify = true
                    )
                }
            )
            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Durata highlight Gol",
                        fontFamily = font,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = Color.White
                    )
                    Text(
                        text = "${goalHighlightSecs}s",
                        fontFamily = font,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFF4ADE80)
                    )
                }
                Slider(
                    value = goalHighlightSecs.toFloat(),
                    onValueChange = { v ->
                        AppPreferences.setGoalHighlightSeconds(context, v.roundToInt())
                    },
                    valueRange = AppPreferences.MIN_GOAL_HIGHLIGHT_SECONDS.toFloat()..AppPreferences.MAX_GOAL_HIGHLIGHT_SECONDS.toFloat(),
                    steps = AppPreferences.MAX_GOAL_HIGHLIGHT_SECONDS - AppPreferences.MIN_GOAL_HIGHLIGHT_SECONDS - 1,
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFF4ADE80),
                        activeTrackColor = Color(0xFF22C55E),
                        inactiveTrackColor = Color.White.copy(alpha = 0.20f)
                    )
                )
            }

            Spacer(Modifier.height(10.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFEF4444).copy(alpha = 0.18f))
                    .border(0.9.dp, Color(0xFFF87171).copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .clickable {
                        scope.launch {
                            TeamCrestRepository.clearCache(context)
                            cacheRefreshTick++
                            Toast.makeText(context, "Cache stemmi svuotata", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(vertical = 12.dp)
            ) {
                Text(
                    text = "Svuota cache stemmi ($cachedCrestCount in cache)",
                    fontFamily = font,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    color = Color(0xFFFCA5A5)
                )
            }

            Spacer(Modifier.height(22.dp))

            // RAW NOTIFICATION LOGS (Last 10)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle("LOG NOTIFICHE GREZZE (ULTIME 10)", font)
                CopyChip(
                    label = "Copia Log",
                    font = font,
                    onClick = {
                        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                        val textToCopy = if (rawLogs.isEmpty()) {
                            "Nessuna notifica ricevuta."
                        } else {
                            rawLogs.joinToString("\n---\n") { e ->
                                "[${timeFmt.format(Date(e.timestampMs))}] ${e.packageName}\nTitle: ${e.title}\nText: ${e.text}\nDetails: ${e.details}\nParser: ${e.parseOutcome}"
                            }
                        }
                        copyToClipboard(context, "LiveMatch Notification Logs", textToCopy)
                    }
                )
            }
            Spacer(Modifier.height(8.dp))

            if (rawLogs.isEmpty()) {
                Text(
                    text = "Nessuna notifica ancora intercettata. Avvia una partita su Diretta o usa il Pannello Simulazione.",
                    fontFamily = font,
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(12.dp)
                )
            } else {
                val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rawLogs.forEach { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(0.7.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "${timeFmt.format(Date(entry.timestampMs))} • ${entry.packageName}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = Color(0xFF60A5FA)
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Title: ${entry.title}",
                                fontFamily = font,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = Color.White
                            )
                            if (entry.text.isNotBlank()) {
                                Text(
                                    text = "Text: ${entry.text}",
                                    fontFamily = font,
                                    fontSize = 11.5.sp,
                                    color = Color(0xFFCBD5E1)
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "Parser → ${entry.parseOutcome}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = Color(0xFF86EFAC)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // JSON PREVIEW miui.focus.param
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle("ANTEPRIMA JSON MIUI.FOCUS.PARAM", font)
                CopyChip(
                    label = "Copia JSON",
                    font = font,
                    onClick = {
                        copyToClipboard(context, "miui.focus.param", formattedJsonPreview)
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = formattedJsonPreview,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                color = Color(0xFFBAE6FD),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF050811))
                    .border(0.8.dp, Color(0x3338BDF8), RoundedCornerShape(14.dp))
                    .padding(12.dp)
            )
            Spacer(Modifier.height(22.dp))
        }
    }
}

@Composable
private fun SectionTitle(title: String, font: FontFamily) {
    Text(
        text = title,
        fontFamily = font,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
        color = Color(0xFF94A3B8)
    )
}

@Composable
private fun SheetDiagnosticRow(
    label: String,
    status: String,
    ok: Boolean,
    font: FontFamily,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            fontFamily = font,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            color = Color.White
        )
        Text(
            text = status,
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = if (ok) Color(0xFF4ADE80) else Color(0xFFFBBF24),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SourceChip(
    label: String,
    selected: Boolean,
    font: FontFamily,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) Color(0xFF2563EB).copy(alpha = 0.45f)
                else Color.White.copy(alpha = 0.08f)
            )
            .border(
                1.dp,
                if (selected) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.22f),
                RoundedCornerShape(50)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            fontFamily = font,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 12.sp,
            color = Color.White,
            maxLines = 1
        )
    }
}

@Composable
private fun SheetSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    font: FontFamily,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                fontFamily = font,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                color = Color.White
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontFamily = font,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = Color(0xFF94A3B8)
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF22C55E),
                uncheckedThumbColor = Color(0xFFCBD5E1),
                uncheckedTrackColor = Color.White.copy(alpha = 0.18f)
            )
        )
    }
}

@Composable
private fun CopyChip(
    label: String,
    font: FontFamily,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xFF2563EB).copy(alpha = 0.45f), Color(0xFF38BDF8).copy(alpha = 0.35f))
                )
            )
            .border(0.8.dp, Color(0xFF60A5FA), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            color = Color.White
        )
    }
}

private fun copyToClipboard(context: Context, label: String, content: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, content))
        Toast.makeText(context, "$label copiato negli appunti", Toast.LENGTH_SHORT).show()
    }
}
