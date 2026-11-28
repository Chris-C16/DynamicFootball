package com.livematch.island.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.livematch.island.AppPreferences
import com.livematch.island.PillDisplayMode
import com.livematch.island.crests.CompetitionLogoRepository
import com.livematch.island.crests.EspnLiveMatchCandidate
import com.livematch.island.crests.LeagueStandingsRepository
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.engine.ClockDisplay
import com.livematch.island.engine.DirettaListenerService
import com.livematch.island.engine.MatchClock
import com.livematch.island.engine.MatchStateRepository
import com.livematch.island.island.CompetitionIconResolver
import com.livematch.island.island.IslandEventIcons
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEvent
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    font: FontFamily
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val matches by MatchStateRepository.matches.collectAsState()
    val activeMatchId by MatchStateRepository.activeMatchId.collectAsState()
    val activeMatch = remember(matches, activeMatchId) {
        matches.firstOrNull { it.id == activeMatchId } ?: matches.firstOrNull()
    }

    val serviceConnected by DirettaListenerService.isServiceConnected.collectAsState()
    val rightNoCrestFallback by AppPreferences.rightSideNoCrestFallback.collectAsState()
    val pillDisplayMode by AppPreferences.pillDisplayMode.collectAsState()
    val shaderStatus by LiquidGlassDiagnostics.shaderStatus.collectAsState()
    val shaderSafeMode by AppPreferences.shaderSafeMode.collectAsState()
    val shaderFailed = shaderSafeMode ||
        (shaderStatus != "AGSL Vogel16 OK" && shaderStatus != "AGSL non inizializzato")

    var showSettingsSheet by remember { mutableStateOf(false) }
    var showMyTeamsSheet by remember { mutableStateOf(false) }
    var liveEspnCandidates by remember { mutableStateOf<List<EspnLiveMatchCandidate>?>(null) }
    var isLoadingLiveEspn by remember { mutableStateOf(false) }
    var liveEspnError by remember { mutableStateOf<String?>(null) }

    fun triggerOnDemandLiveSearch() {
        if (isLoadingLiveEspn) return
        isLoadingLiveEspn = true
        liveEspnError = null
        scope.launch {
            val found = runCatching { LeagueStandingsRepository.fetchLiveScoreboardMatches(context) }
            found.onSuccess { list ->
                liveEspnCandidates = list
                if (list.isEmpty()) {
                    liveEspnError = "Nessuna partita attualmente in corso."
                }
            }.onFailure {
                liveEspnError = "Errore di rete durante il recupero delle partite live."
            }
            isLoadingLiveEspn = false
        }
    }

    fun attachEspnLiveCandidate(candidate: EspnLiveMatchCandidate) {
        val nowAttach = System.currentTimeMillis()
        val liveMatch = MatchStateRepository.ingestEspnLiveCandidate(candidate, nowAttach)
        MatchIslandForegroundService.syncNow(
            context = context,
            forceFloat = false,
            isCriticalEvent = true,
            forceNotify = true
        )
        scope.launch(Dispatchers.IO) {
            val (hc, ac) = coroutineScope {
                val hDef = async {
                    TeamCrestRepository.getOrFetchCrest(context, candidate.homeTeam, candidate.homeLogoUrl)
                }
                val aDef = async {
                    TeamCrestRepository.getOrFetchCrest(context, candidate.awayTeam, candidate.awayLogoUrl)
                }
                val cDef = async {
                    CompetitionLogoRepository.getOrFetchLogo(
                        context = context,
                        leagueSlug = candidate.leagueCode,
                        competitionName = candidate.competitionName,
                        preferredLogoUrl = candidate.competitionLogoUrl
                    )
                }
                cDef.await()
                hDef.await() to aDef.await()
            }
            MatchStateRepository.updateTeamCrestColors(
                matchId = liveMatch.id,
                homeColorHex = candidate.homeColorHex ?: hc.dominantColorHex,
                awayColorHex = candidate.awayColorHex ?: ac.dominantColorHex
            )
            MatchIslandForegroundService.syncNow(
                context = context,
                forceFloat = false,
                isCriticalEvent = false,
                forceNotify = true
            )
        }
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activeMatch?.id, activeMatch?.updatedAtMs) {
        while (isActive) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val activeMatchKey = activeMatch?.id ?: "empty"
    val homeTeamName = activeMatch?.homeTeam ?: "Inter"
    val awayTeamName = activeMatch?.awayTeam ?: "Milan"
    val homeCrestKey = "$activeMatchKey|$homeTeamName"
    val awayCrestKey = "$activeMatchKey|$awayTeamName"

    val instantHomeBitmap = remember(homeCrestKey) {
        TeamCrestRepository.getBestAvailableCrestInstant(context, homeTeamName).bitmap
    }
    var fetchedHomePair by remember(homeCrestKey) {
        mutableStateOf<Pair<String, Bitmap>?>(null)
    }
    LaunchedEffect(homeCrestKey) {
        val fetched = TeamCrestRepository.getOrFetchCrest(context, homeTeamName).bitmap
        fetchedHomePair = homeCrestKey to fetched
    }
    val homeCrestBitmap = fetchedHomePair
        ?.takeIf { it.first == homeCrestKey }
        ?.second
        ?: instantHomeBitmap

    val instantAwayBitmap = remember(awayCrestKey) {
        TeamCrestRepository.getBestAvailableCrestInstant(context, awayTeamName).bitmap
    }
    var fetchedAwayPair by remember(awayCrestKey) {
        mutableStateOf<Pair<String, Bitmap>?>(null)
    }
    LaunchedEffect(awayCrestKey) {
        val fetched = TeamCrestRepository.getOrFetchCrest(context, awayTeamName).bitmap
        fetchedAwayPair = awayCrestKey to fetched
    }
    val awayCrestBitmap = fetchedAwayPair
        ?.takeIf { it.first == awayCrestKey }
        ?.second
        ?: instantAwayBitmap

    val compSlugKey = activeMatch?.scoreboardLeagueSlug.orEmpty()
    val compNameKey = activeMatch?.competitionName.orEmpty()
    val compUrlKey = activeMatch?.competitionLogoUrl
    val compLogoCacheKey = "$activeMatchKey|$compSlugKey|$compNameKey"
    val instantCompLogo = remember(compLogoCacheKey) {
        CompetitionLogoRepository.getBestAvailableLogoInstant(context, compSlugKey.ifBlank { null }, compNameKey)
    }
    var fetchedCompLogoPair by remember(compLogoCacheKey) {
        mutableStateOf<Pair<String, Bitmap?>?>(null)
    }
    LaunchedEffect(compLogoCacheKey, compUrlKey) {
        if (compNameKey.isNotBlank() || compSlugKey.isNotBlank()) {
            val fetched = CompetitionLogoRepository.getOrFetchLogo(
                context = context,
                leagueSlug = compSlugKey.ifBlank { null },
                competitionName = compNameKey,
                preferredLogoUrl = compUrlKey
            )
            fetchedCompLogoPair = compLogoCacheKey to fetched
        }
    }
    val competitionLogoBitmap = fetchedCompLogoPair
        ?.takeIf { it.first == compLogoCacheKey }
        ?.second
        ?: instantCompLogo

    var rootTopLeft by remember { mutableStateOf(Offset.Zero) }
    var topBarBounds by remember { mutableStateOf(Rect.Zero) }
    var menuBtnBounds by remember { mutableStateOf(Rect.Zero) }
    var pillPreviewBounds by remember { mutableStateOf(Rect.Zero) }
    var heroCardBounds by remember { mutableStateOf(Rect.Zero) }
    var myTeamsBounds by remember { mutableStateOf(Rect.Zero) }
    var simPanelBounds by remember { mutableStateOf(Rect.Zero) }

    val menuInteraction = remember { MutableInteractionSource() }
    val menuPressed by menuInteraction.collectIsPressedAsState()

    val renderEffect = rememberLiquidGlassRenderEffect(
        shape0 = if (topBarBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(topBarBounds.translate(-rootTopLeft.x, -rootTopLeft.y), with(density) { 26.dp.toPx() }, 1.0f),
        shape1 = if (menuBtnBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(menuBtnBounds.translate(-rootTopLeft.x, -rootTopLeft.y), with(density) { 24.dp.toPx() }, if (menuPressed) 1.5f else 1.0f),
        shape2 = if (pillPreviewBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(pillPreviewBounds.translate(-rootTopLeft.x, -rootTopLeft.y), with(density) { 28.dp.toPx() }, 1.25f),
        shape3 = if (heroCardBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(heroCardBounds.translate(-rootTopLeft.x, -rootTopLeft.y), with(density) { 28.dp.toPx() }, 1.0f),
        shape4 = if (myTeamsBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(myTeamsBounds.translate(-rootTopLeft.x, -rootTopLeft.y), with(density) { 26.dp.toPx() }, 1.0f),
        shape5 = if (simPanelBounds.isEmpty) GlassShapeSpec() else GlassShapeSpec(simPanelBounds.translate(-rootTopLeft.x, -rootTopLeft.y), with(density) { 26.dp.toPx() }, 1.0f),
        densityPx = density.density
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootTopLeft = it.boundsInRoot().topLeft }
    ) {
        // Layer 0: Sfondo sotto AGSL Liquid Glass (testi e stemmi sopra restano nitidissimi)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { this.renderEffect = renderEffect }
        ) {
            LiquidFootballBackdrop(
                homeAccentHex = activeMatch?.homeColorHex ?: "#2563EB",
                awayAccentHex = activeMatch?.awayColorHex ?: "#EF4444"
            )
        }

        // Layer 1: UI completamente nitida
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            // Top Bar + Hamburger Menu
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .reportBoundsInRoot { topBarBounds = it }
                        .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(26.dp), tintAlpha = 0.44f)
                        .iosGlassSurfaceBorder(RoundedCornerShape(26.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (serviceConnected) Color(0xFF22C55E) else Color(0xFFF59E0B))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "LiveMatch Island",
                            fontFamily = font,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp,
                            letterSpacing = (-0.4).sp,
                            color = Color.White
                        )
                        Text(
                            text = if (serviceConnected) "Diretta Listener Attivo" else "Tocca menu per riagganciare",
                            fontFamily = font,
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .reportBoundsInRoot { menuBtnBounds = it }
                        .iosGlassFallbackSurface(shaderFailed, CircleShape, tintAlpha = 0.48f)
                        .iosGlassSurfaceBorder(CircleShape, elevated = true, pressed = menuPressed)
                        .clickable(
                            interactionSource = menuInteraction,
                            indication = null,
                            onClick = { showSettingsSheet = true }
                        )
                ) {
                    HamburgerGlyph()
                }
            }

            Spacer(Modifier.height(16.dp))

            // Anteprima Live della Pillola Chiusa HyperOS 3 attorno al foro fotocamera
            Text(
                text = "ANTEPRIMA PILLOLA CHIUSA HYPERISLAND",
                fontFamily = font,
                fontWeight = FontWeight.Bold,
                fontSize = 10.5.sp,
                letterSpacing = 0.8.sp,
                color = Color(0xFF94A3B8),
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
            )
            ClosedPillPreview(
                match = activeMatch,
                homeCrest = homeCrestBitmap,
                awayCrest = awayCrestBitmap,
                pillDisplayMode = pillDisplayMode,
                rightNoCrestFallback = rightNoCrestFallback,
                nowMs = nowMs,
                font = font,
                modifier = Modifier
                    .fillMaxWidth()
                    .reportBoundsInRoot { pillPreviewBounds = it }
            )

            // Selettore rapido Multi-Partita a chip scorrevoli
            if (matches.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    matches.forEach { m ->
                        val selected = m.id == activeMatch?.id
                        val clk = MatchClock.computeDisplay(m, nowMs)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (selected) Color(0xFF2563EB).copy(alpha = 0.42f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                                .border(
                                    1.dp,
                                    if (selected) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.22f),
                                    RoundedCornerShape(50)
                                )
                                .clickable {
                                    MatchStateRepository.switchActiveMatch(m.id)
                                    MatchIslandForegroundService.syncNow(
                                        context = context,
                                        forceFloat = false,
                                        isCriticalEvent = true,
                                        forceNotify = true
                                    )
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "${m.homeCode} ${m.homeScore}-${m.awayScore} ${m.awayCode} • ${clk.label}",
                                fontFamily = font,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp,
                                color = Color.White
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Hero Card Partita Attiva
            ActiveMatchHeroCard(
                match = activeMatch,
                homeCrest = homeCrestBitmap,
                awayCrest = awayCrestBitmap,
                competitionLogo = competitionLogoBitmap,
                nowMs = nowMs,
                shaderFailed = shaderFailed,
                font = font,
                onBounds = { heroCardBounds = it },
                onCloseMatch = { matchId ->
                    MatchStateRepository.removeMatch(matchId)
                    MatchIslandForegroundService.syncNow(context, forceFloat = false)
                }
            )

            Spacer(Modifier.height(12.dp))

            // Aggancio on-demand Partite Live Ora (ESPN Scoreboard - zero polling in background)
            LiveEspnFinderCard(
                candidates = liveEspnCandidates,
                isLoading = isLoadingLiveEspn,
                errorMessage = liveEspnError,
                shaderFailed = shaderFailed,
                font = font,
                onSearchClick = { triggerOnDemandLiveSearch() },
                onSelectCandidate = { candidate -> attachEspnLiveCandidate(candidate) },
                onClearResults = {
                    liveEspnCandidates = null
                    liveEspnError = null
                }
            )

            Spacer(Modifier.height(14.dp))

            // Sezione "Le mie Squadre"
            MyTeamsSummaryCard(
                font = font,
                shaderFailed = shaderFailed,
                onBounds = { myTeamsBounds = it },
                onOpenManageSheet = { showMyTeamsSheet = true }
            )

            Spacer(Modifier.height(14.dp))

            // Pannello Simulatore Live "Testa la Pillola"
            LiveSimulatorPanelCard(
                font = font,
                shaderFailed = shaderFailed,
                scope = scope,
                onBounds = { simPanelBounds = it }
            )

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSettingsSheet) {
        SettingsDiagnosticsSheet(
            font = font,
            onOpenMyTeams = {
                showSettingsSheet = false
                showMyTeamsSheet = true
            },
            onDismiss = { showSettingsSheet = false }
        )
    }

    if (showMyTeamsSheet) {
        MyTeamsBottomSheet(
            font = font,
            onDismiss = { showMyTeamsSheet = false }
        )
    }
}

@Composable
private fun ClosedPillPreview(
    match: LiveMatch?,
    homeCrest: Bitmap?,
    awayCrest: Bitmap?,
    pillDisplayMode: PillDisplayMode,
    rightNoCrestFallback: Boolean,
    nowMs: Long,
    font: FontFamily,
    modifier: Modifier = Modifier
) {
    val activeAlert = match?.activeAlertAt(nowMs)
    val isHighlight = activeAlert != null
    val homeHl = activeAlert != null &&
        (activeAlert.side == EventSide.HOME || activeAlert.side == EventSide.NEUTRAL)
    val awayHl = activeAlert != null &&
        (activeAlert.side == EventSide.AWAY || activeAlert.side == EventSide.NEUTRAL)
    val hlLabel = activeAlert?.label ?: "GOL!"
    val clockLabel = if (match != null) MatchClock.computeDisplay(match, nowMs).label else "74'"
    val homeCode = match?.homeCode ?: "INT"
    val awayCode = match?.awayCode ?: "MIL"
    val homeScore = match?.homeScore ?: 2
    val awayScore = match?.awayScore ?: 1

    val hlColorHex = activeAlert?.colorHex ?: "#38BDF8"
    val parsedHlColor = remember(hlColorHex) {
        runCatching { Color(android.graphics.Color.parseColor(hlColorHex)) }
            .getOrDefault(Color(0xFF38BDF8))
    }
    val borderColor by animateColorAsState(
        targetValue = if (isHighlight) parsedHlColor else Color.White.copy(alpha = 0.28f),
        label = "pillBorder"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xF005070E))
            .border(1.4.dp, borderColor, RoundedCornerShape(50))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (pillDisplayMode == PillDisplayMode.CRESTS_AND_SCORE) {
                CrestImage(bitmap = homeCrest, size = 26.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (homeHl) "$hlLabel $homeScore" else homeScore.toString(),
                    fontFamily = font,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.5.sp,
                    color = if (homeHl) parsedHlColor else Color.White
                )
            } else {
                Text(
                    text = if (homeHl) "$hlLabel $homeScore" else "$homeCode $homeScore",
                    fontFamily = font,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp,
                    color = if (homeHl) parsedHlColor else Color.White
                )
            }

            Spacer(Modifier.width(14.dp))

            // Camera Punch-Hole Simulation
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.Black)
                    .border(1.dp, Color(0xFF1E293B), CircleShape)
            )

            Spacer(Modifier.width(14.dp))

            if (rightNoCrestFallback) {
                val rightText = if (awayHl) {
                    "$awayScore $hlLabel • $clockLabel"
                } else {
                    "$awayScore • $clockLabel"
                }
                Text(
                    text = rightText,
                    fontFamily = font,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp,
                    color = if (awayHl) parsedHlColor else Color.White
                )
            } else if (pillDisplayMode == PillDisplayMode.TEXT_TEAMS_AND_SCORE) {
                Text(
                    text = if (awayHl) "$awayScore $hlLabel" else "$awayScore $awayCode",
                    fontFamily = font,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp,
                    color = if (awayHl) parsedHlColor else Color.White
                )
            } else {
                Text(
                    text = if (awayHl) "$awayScore $hlLabel" else awayScore.toString(),
                    fontFamily = font,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.5.sp,
                    color = if (awayHl) parsedHlColor else Color.White
                )
                Spacer(Modifier.width(8.dp))
                CrestImage(bitmap = awayCrest, size = 26.dp)
            }
        }
    }
}

@Composable
private fun ActiveMatchHeroCard(
    match: LiveMatch?,
    homeCrest: Bitmap?,
    awayCrest: Bitmap?,
    competitionLogo: Bitmap?,
    nowMs: Long,
    shaderFailed: Boolean,
    font: FontFamily,
    onBounds: (Rect) -> Unit,
    onCloseMatch: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .reportBoundsInRoot(onBounds)
            .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(28.dp), tintAlpha = 0.46f)
            .iosGlassSurfaceBorder(RoundedCornerShape(28.dp), elevated = true)
            .padding(18.dp)
    ) {
        if (match == null) {
            Text(
                text = "In attesa di una partita live",
                fontFamily = font,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = Color.White
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Ricevi una notifica da Diretta / Flashscore, aggancia una partita live qui sotto oppure usa il Simulatore.",
                fontFamily = font,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = Color(0xFFCBD5E1)
            )
            return@Column
        }

        val clock: ClockDisplay = MatchClock.computeDisplay(match, nowMs)
        val progressFraction = (clock.progress.toFloat() / clock.maxProgress.coerceAtLeast(1).toFloat())
            .coerceIn(0f, 1f)
        val compHeader = match.competitionHeaderText()
        val compAccent = remember(match.competitionAccentHex) {
            runCatching { Color(android.graphics.Color.parseColor(match.competitionAccentHex)) }
                .getOrDefault(Color(0xFF38BDF8))
        }

        if (compHeader.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(50))
                    .background(compAccent.copy(alpha = 0.18f))
                    .border(0.8.dp, compAccent.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 11.dp, vertical = 4.dp)
            ) {
                val compImgBitmap = remember(competitionLogo) {
                    competitionLogo?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.asImageBitmap()
                }
                if (compImgBitmap != null) {
                    Image(
                        bitmap = compImgBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Image(
                        painter = painterResource(id = CompetitionIconResolver.resolveDrawableRes(match.competitionName)),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = compHeader,
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = Color.White
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            // Home Team
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                CrestImage(bitmap = homeCrest, size = 56.dp)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = match.homeTeam,
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = match.homeCode,
                        fontFamily = font,
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8)
                    )
                    if (!match.isKnockout && match.homeRank != null) {
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "${match.homeRank}°",
                            fontFamily = font,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            color = Color(0xFFCBD5E1),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            // Center Scoreboard
            val heroAlert = match.activeAlertAt(nowMs)
            val heroAlertColor = remember(heroAlert?.colorHex) {
                heroAlert?.colorHex?.let { hex ->
                    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
                } ?: Color(0xFF4ADE80)
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 10.dp)
            ) {
                Text(
                    text = "${match.homeScore} - ${match.awayScore}",
                    fontFamily = font,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 36.sp,
                    letterSpacing = (-0.5).sp,
                    color = if (heroAlert != null) heroAlertColor else Color.White
                )
                Spacer(Modifier.height(4.dp))
                val badgeBg = when {
                    heroAlert != null -> heroAlertColor.copy(alpha = 0.28f)
                    match.period == MatchPeriod.HALF_TIME -> Color(0xFF6366F1).copy(alpha = 0.24f)
                    else -> Color(0xFF22C55E).copy(alpha = 0.18f)
                }
                val badgeBorder = when {
                    heroAlert != null -> heroAlertColor
                    match.period == MatchPeriod.HALF_TIME -> Color(0xFF818CF8)
                    else -> Color(0xFF4ADE80)
                }
                val badgeText = when {
                    heroAlert != null -> {
                        val prefix = if (heroAlert.type == MatchEventType.GOAL) "⚽ " else ""
                        "$prefix${heroAlert.label} • ${clock.label}"
                    }
                    match.period == MatchPeriod.HALF_TIME -> "⏸ ${clock.label}"
                    else -> clock.label
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeBg)
                        .border(0.9.dp, badgeBorder, RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = badgeText,
                        fontFamily = font,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = if (heroAlert != null) Color.White else Color(0xFF86EFAC)
                    )
                }
            }

            // Away Team
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                CrestImage(bitmap = awayCrest, size = 56.dp)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = match.awayTeam,
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = match.awayCode,
                        fontFamily = font,
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8)
                    )
                    if (!match.isKnockout && match.awayRank != null) {
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "${match.awayRank}°",
                            fontFamily = font,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            color = Color(0xFFCBD5E1),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Match Progress Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.12f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progressFraction)
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF38BDF8), Color(0xFF22C55E))
                        )
                    )
            )
        }

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "CRONOLOGIA EVENTI DIRETTA",
                fontFamily = font,
                fontWeight = FontWeight.Bold,
                fontSize = 10.5.sp,
                letterSpacing = 0.7.sp,
                color = Color(0xFF94A3B8)
            )
            Text(
                text = "Chiudi",
                fontFamily = font,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = Color(0xFFFCA5A5),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFFEF4444).copy(alpha = 0.18f))
                    .clickable { onCloseMatch(match.id) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        Spacer(Modifier.height(8.dp))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            match.timeline.take(8).forEach { ev ->
                TimelineEventRow(event = ev, match = match, font = font)
            }
        }
    }
}

@Composable
private fun TimelineEventRow(
    event: MatchEvent,
    match: LiveMatch,
    font: FontFamily
) {
    val sideTag = when (event.side) {
        EventSide.HOME -> match.homeCode
        EventSide.AWAY -> match.awayCode
        EventSide.NEUTRAL -> "LIVE"
    }
    val accent = when (event.type) {
        MatchEventType.GOAL -> Color(0xFF4ADE80)
        MatchEventType.VAR_CHECK -> Color(0xFFC084FC)
        MatchEventType.VAR_DISALLOWED -> Color(0xFFF97316)
        MatchEventType.PENALTY_AWARDED -> Color(0xFFF59E0B)
        MatchEventType.VAR_PENALTY -> Color(0xFFEC4899)
        MatchEventType.YELLOW_CARD -> Color(0xFFFACC15)
        MatchEventType.RED_CARD, MatchEventType.DOUBLE_YELLOW -> Color(0xFFF87171)
        MatchEventType.SUBSTITUTION -> Color(0xFF38BDF8)
        MatchEventType.ADDED_TIME -> Color(0xFF14B8A6)
        else -> Color(0xFF93C5FD)
    }
    val eventIconBitmap = remember(event.type) {
        IslandEventIcons.getEventFrames6(event.type, isGoalHighlight = false).first().asImageBitmap()
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = event.minuteDisplay.ifBlank { "•" },
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = accent,
            modifier = Modifier.width(42.dp)
        )
        Image(
            bitmap = eventIconBitmap,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = event.description,
            fontFamily = font,
            fontWeight = FontWeight.Medium,
            fontSize = 12.5.sp,
            color = Color.White,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = sideTag,
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 10.5.sp,
            color = Color(0xFFCBD5E1)
        )
    }
}

@Composable
private fun CrestImage(bitmap: Bitmap?, size: Dp) {
    val imageBitmap = remember(bitmap) {
        bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.asImageBitmap()
    }
    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.High,
            modifier = Modifier.size(size)
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
        )
    }
}

@Composable
private fun LiveEspnFinderCard(
    candidates: List<EspnLiveMatchCandidate>?,
    isLoading: Boolean,
    errorMessage: String?,
    shaderFailed: Boolean,
    font: FontFamily,
    onSearchClick: () -> Unit,
    onSelectCandidate: (EspnLiveMatchCandidate) -> Unit,
    onClearResults: () -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember(candidates == null) { mutableStateOf("") }

    val filteredCandidates = remember(candidates, searchQuery) {
        val list = candidates.orEmpty()
        val q = searchQuery.trim().lowercase()
        if (q.isBlank()) {
            list
        } else {
            list.filter { c ->
                c.homeTeam.lowercase().contains(q) ||
                    c.awayTeam.lowercase().contains(q) ||
                    c.competitionName.lowercase().contains(q) ||
                    c.matchdayOrRound.lowercase().contains(q)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(24.dp), tintAlpha = 0.42f)
            .iosGlassSurfaceBorder(RoundedCornerShape(24.dp))
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PARTITE LIVE ORA (ON-DEMAND)",
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp,
                    letterSpacing = 0.8.sp,
                    color = Color(0xFF94A3B8)
                )
                Text(
                    text = "Campionati, coppe e supercoppe globali",
                    fontFamily = font,
                    fontSize = 11.5.sp,
                    color = Color(0xFFCBD5E1)
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF2563EB).copy(alpha = 0.36f))
                    .border(1.dp, Color(0xFF60A5FA), RoundedCornerShape(50))
                    .clickable(enabled = !isLoading, onClick = onSearchClick)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = if (isLoading) "Ricerca..." else if (candidates == null) "Cerca partite già iniziate" else "↻ Aggiorna",
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp,
                    color = Color.White
                )
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = errorMessage,
                fontFamily = font,
                fontSize = 12.sp,
                color = Color(0xFFFDE68A)
            )
        }

        if (!candidates.isNullOrEmpty()) {
            Spacer(Modifier.height(10.dp))
            // Barra ricerca rapida squadra / torneo
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "🔍",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
                Spacer(Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Filtra squadra o torneo...",
                            fontFamily = font,
                            fontSize = 12.5.sp,
                            color = Color(0xFF64748B)
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        cursorBrush = SolidColor(Color(0xFF60A5FA)),
                        textStyle = TextStyle(
                            fontFamily = font,
                            fontSize = 12.5.sp,
                            color = Color.White,
                            fontWeight = FontWeight.Medium
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "✕",
                        fontFamily = font,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = Color(0xFF94A3B8),
                        modifier = Modifier
                            .clickable { searchQuery = "" }
                            .padding(horizontal = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (searchQuery.isBlank()) {
                        "${candidates.size} partite live trovate — tocca per agganciare:"
                    } else {
                        "${filteredCandidates.size} su ${candidates.size} partite:"
                    },
                    fontFamily = font,
                    fontSize = 11.sp,
                    color = Color(0xFF94A3B8)
                )
                Text(
                    text = "Chiudi elenco",
                    fontFamily = font,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    color = Color(0xFF93C5FD),
                    modifier = Modifier.clickable(onClick = {
                        searchQuery = ""
                        onClearResults()
                    })
                )
            }
            Spacer(Modifier.height(8.dp))
            if (filteredCandidates.isEmpty()) {
                Text(
                    text = "Nessuna partita trovata per \"$searchQuery\".",
                    fontFamily = font,
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filteredCandidates.forEach { c ->
                        val scorersSummary = c.events.joinToString(" • ") { ev ->
                            val icon = if (ev.isRedCard) "🟥" else "⚽"
                            "$icon ${ev.minuteDisplay} ${ev.description}"
                        }
                        val cachedCompBitmap = remember(c.leagueCode, c.competitionName, c.competitionLogoUrl) {
                            CompetitionLogoRepository.getBestAvailableLogoInstant(
                                context = context,
                                leagueSlug = c.leagueCode,
                                competitionName = c.competitionName
                            )?.takeIf { !it.isRecycled && it.width > 0 }?.asImageBitmap()
                        }
                        val homeRankSuffix = if (!c.isKnockout && c.homeRank != null) " (${c.homeRank}°)" else ""
                        val awayRankSuffix = if (!c.isKnockout && c.awayRank != null) " (${c.awayRank}°)" else ""
                        val scoreLine = "${c.homeTeam}$homeRankSuffix ${c.homeScore} - ${c.awayScore} ${c.awayTeam}$awayRankSuffix"
                        val minuteBadgeText = if (c.period == MatchPeriod.HALF_TIME) "⏸ ${c.minuteDisplay}" else c.minuteDisplay

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                                .clickable { onSelectCandidate(c) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            if (cachedCompBitmap != null) {
                                Image(
                                    bitmap = cachedCompBitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    filterQuality = FilterQuality.High,
                                    modifier = Modifier.size(22.dp)
                                )
                            } else {
                                Image(
                                    painter = painterResource(id = CompetitionIconResolver.resolveDrawableRes(c.competitionName)),
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(9.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = listOf(c.competitionName, c.matchdayOrRound).filter { it.isNotBlank() }.joinToString(" • "),
                                    fontFamily = font,
                                    fontSize = 10.5.sp,
                                    color = Color(0xFF94A3B8),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = scoreLine,
                                    fontFamily = font,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (scorersSummary.isNotBlank()) {
                                    Text(
                                        text = scorersSummary,
                                        fontFamily = font,
                                        fontSize = 11.sp,
                                        color = Color(0xFFCBD5E1),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = minuteBadgeText,
                                    fontFamily = font,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 12.sp,
                                    color = if (c.period == MatchPeriod.HALF_TIME) Color(0xFFA5B4FC) else Color(0xFF4ADE80)
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "Aggancia",
                                    fontFamily = font,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.5.sp,
                                    color = Color(0xFF93C5FD)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HamburgerGlyph() {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        repeat(3) {
            Box(
                modifier = Modifier
                    .size(width = 18.dp, height = 2.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White)
            )
        }
    }
}
