package com.livematch.island.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.livematch.island.AppPreferences
import com.livematch.island.crests.TeamAliasRegistry
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.engine.MatchSimulator
import com.livematch.island.engine.SimulatorConfig
import com.livematch.island.model.EventSide
import com.livematch.island.model.TeamIdentityHelper
import kotlinx.coroutines.CoroutineScope

data class ClubCatalogEntry(
    val name: String,
    val league: String,
    val defaultRank: Int
)

object ClubCatalog {
    val teams = listOf(
        ClubCatalogEntry("Inter", "Serie A", 1),
        ClubCatalogEntry("Napoli", "Serie A", 2),
        ClubCatalogEntry("Atalanta", "Serie A", 3),
        ClubCatalogEntry("Milan", "Serie A", 4),
        ClubCatalogEntry("Juventus", "Serie A", 5),
        ClubCatalogEntry("Lazio", "Serie A", 6),
        ClubCatalogEntry("Fiorentina", "Serie A", 7),
        ClubCatalogEntry("Roma", "Serie A", 8),
        ClubCatalogEntry("Bologna", "Serie A", 9),
        ClubCatalogEntry("Torino", "Serie A", 10),
        ClubCatalogEntry("Real Madrid", "La Liga", 1),
        ClubCatalogEntry("Barcellona", "La Liga", 2),
        ClubCatalogEntry("Atletico Madrid", "La Liga", 3),
        ClubCatalogEntry("Athletic Bilbao", "La Liga", 4),
        ClubCatalogEntry("Villarreal", "La Liga", 5),
        ClubCatalogEntry("Liverpool", "Premier League", 1),
        ClubCatalogEntry("Arsenal", "Premier League", 2),
        ClubCatalogEntry("Chelsea", "Premier League", 3),
        ClubCatalogEntry("Manchester City", "Premier League", 4),
        ClubCatalogEntry("Manchester United", "Premier League", 6),
        ClubCatalogEntry("Tottenham", "Premier League", 7),
        ClubCatalogEntry("Bayern Monaco", "Bundesliga", 1),
        ClubCatalogEntry("Bayer Leverkusen", "Bundesliga", 2),
        ClubCatalogEntry("Borussia Dortmund", "Bundesliga", 4),
        ClubCatalogEntry("PSG", "Ligue 1", 1),
        ClubCatalogEntry("Marsiglia", "Ligue 1", 2),
        ClubCatalogEntry("Benfica", "Champions League", 10),
        ClubCatalogEntry("Porto", "Europa League", 12),
        ClubCatalogEntry("Ajax", "Europa League", 14)
    )

    val competitions = listOf(
        "Serie A" to "Giornata 14",
        "Champions League" to "Giornata 5",
        "La Liga" to "Giornata 15",
        "Premier League" to "Giornata 13",
        "Coppa Italia" to "Ottavi"
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyTeamsSummaryCard(
    font: FontFamily,
    shaderFailed: Boolean,
    onBounds: (Rect) -> Unit,
    onOpenManageSheet: () -> Unit
) {
    val context = LocalContext.current
    val favorites by AppPreferences.favoriteTeams.collectAsState()
    val onlyFavs by AppPreferences.onlyFavoriteTeamsFilter.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .reportBoundsInRoot(onBounds)
            .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(26.dp), tintAlpha = 0.46f)
            .iosGlassSurfaceBorder(RoundedCornerShape(26.dp))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "LE MIE SQUADRE",
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    letterSpacing = 0.8.sp,
                    color = Color(0xFF94A3B8)
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (favorites.isEmpty()) {
                        "Nessuna squadra preferita (mostra tutto)"
                    } else {
                        "${favorites.size} squadre seguite"
                    },
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = Color.White
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF2563EB).copy(alpha = 0.38f))
                    .border(1.dp, Color(0xFF60A5FA), RoundedCornerShape(50))
                    .clickable(onClick = onOpenManageSheet)
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "★ Gestisci",
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = Color.White
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        val showAllMatches = !onlyFavs || favorites.isEmpty()

        // Filtro rapido: Mostra tutte vs Solo le mie squadre preferite
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .clickable {
                    if (showAllMatches) {
                        if (favorites.isEmpty()) {
                            onOpenManageSheet()
                        } else {
                            AppPreferences.setOnlyFavoriteTeamsFilter(context, true)
                        }
                    } else {
                        AppPreferences.setOnlyFavoriteTeamsFilter(context, false)
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = if (showAllMatches) "Mostra tutte le partite da Diretta" else "Solo squadre preferite selezionate",
                    fontFamily = font,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = if (showAllMatches) Color.White else Color(0xFFFDE68A)
                )
                Text(
                    text = "Le notifiche live arrivano automaticamente dalle partite seguite su Diretta/Flashscore.",
                    fontFamily = font,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = Color(0xFF94A3B8)
                )
            }
            Switch(
                checked = showAllMatches,
                onCheckedChange = { wantShowAll ->
                    if (wantShowAll) {
                        AppPreferences.setOnlyFavoriteTeamsFilter(context, false)
                    } else if (favorites.isEmpty()) {
                        onOpenManageSheet()
                    } else {
                        AppPreferences.setOnlyFavoriteTeamsFilter(context, true)
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Color(0xFF22C55E),
                    uncheckedThumbColor = Color(0xFFCBD5E1),
                    uncheckedTrackColor = Color(0xFFF59E0B).copy(alpha = 0.45f)
                )
            )
        }

        if (favorites.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                favorites.take(10).forEach { fav ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFFF59E0B).copy(alpha = 0.22f))
                            .border(0.8.dp, Color(0xFFFBBF24).copy(alpha = 0.65f), RoundedCornerShape(50))
                            .clickable { AppPreferences.toggleFavoriteTeam(context, fav) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "★ $fav",
                            fontFamily = font,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.5.sp,
                            color = Color(0xFFFDE68A)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MyTeamsBottomSheet(
    font: FontFamily,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val favorites by AppPreferences.favoriteTeams.collectAsState()
    val onlyFavs by AppPreferences.onlyFavoriteTeamsFilter.collectAsState()

    var searchQuery by remember { mutableStateOf("") }

    fun submitCustomFavorite() {
        val candidate = searchQuery.trim()
        if (candidate.length >= 2) {
            AppPreferences.addFavoriteTeam(context, candidate, activateFilter = true)
            searchQuery = ""
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    val filteredCatalog = remember(searchQuery, favorites) {
        val q = searchQuery.trim().lowercase()
        val combinedNames = LinkedHashMap<String, ClubCatalogEntry>()
        favorites.forEach { fav ->
            val slug = TeamAliasRegistry.canonicalMatchSlug(fav)
            val knownLeague = ClubCatalog.teams.firstOrNull {
                TeamAliasRegistry.canonicalMatchSlug(it.name) == slug
            }?.league ?: "Personalizzata"
            combinedNames[slug] = ClubCatalogEntry(fav, knownLeague, 0)
        }
        ClubCatalog.teams.forEach { entry ->
            val slug = TeamAliasRegistry.canonicalMatchSlug(entry.name)
            if (!combinedNames.containsKey(slug)) {
                combinedNames[slug] = entry
            }
        }
        combinedNames.values.filter { entry ->
            q.isBlank() ||
                entry.name.lowercase().contains(q) ||
                entry.league.lowercase().contains(q)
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
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            Text(
                text = "Le mie Squadre",
                fontFamily = font,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 21.sp,
                color = Color.White
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Le notifiche live arrivano dalle partite che segui su Diretta/Flashscore.",
                fontFamily = font,
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )

            Spacer(Modifier.height(12.dp))

            val showAllInSheet = !onlyFavs || favorites.isEmpty()

            // Mode toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterModePill(
                    label = "Tutte le partite",
                    selected = showAllInSheet,
                    font = font,
                    modifier = Modifier.weight(1f),
                    onClick = { AppPreferences.setOnlyFavoriteTeamsFilter(context, false) }
                )
                FilterModePill(
                    label = "Solo preferite (${favorites.size})",
                    selected = !showAllInSheet,
                    font = font,
                    modifier = Modifier.weight(1f),
                    onClick = { AppPreferences.setOnlyFavoriteTeamsFilter(context, true) }
                )
            }

            Spacer(Modifier.height(12.dp))

            // Search bar + manual add
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(0.9.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 36.dp)
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Cerca o aggiungi squadra (es. Frosinone...)",
                            fontFamily = font,
                            fontSize = 13.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitCustomFavorite() }),
                        textStyle = TextStyle(
                            fontFamily = font,
                            fontSize = 13.5.sp,
                            color = Color.White
                        ),
                        cursorBrush = SolidColor(Color(0xFF38BDF8)),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.trim().length >= 2) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 34.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF22C55E).copy(alpha = 0.30f))
                            .border(1.dp, Color(0xFF4ADE80), RoundedCornerShape(50))
                            .clickable(role = Role.Button) { submitCustomFavorite() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "+ Aggiungi",
                            fontFamily = font,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = Color(0xFF86EFAC)
                        )
                    }
                }
            }

            if (favorites.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    favorites.forEach { fav ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFF59E0B).copy(alpha = 0.24f))
                                .border(0.8.dp, Color(0xFFFBBF24).copy(alpha = 0.70f), RoundedCornerShape(50))
                                .clickable { AppPreferences.toggleFavoriteTeam(context, fav) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "★ $fav ✕",
                                fontFamily = font,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp,
                                color = Color(0xFFFDE68A)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                filteredCatalog.forEach { entry ->
                    val isFav = favorites.any {
                        TeamAliasRegistry.canonicalMatchSlug(it) == TeamAliasRegistry.canonicalMatchSlug(entry.name)
                    }
                    TeamCatalogRow(
                        entry = entry,
                        isFavorite = isFav,
                        font = font,
                        onToggle = { AppPreferences.toggleFavoriteTeam(context, entry.name) }
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
        }
    }
}

@Composable
private fun FilterModePill(
    label: String,
    selected: Boolean,
    font: FontFamily,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color(0xFF2563EB).copy(alpha = 0.44f) else Color.White.copy(alpha = 0.07f))
            .border(1.dp, if (selected) Color(0xFF60A5FA) else Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp)
    ) {
        Text(
            text = label,
            fontFamily = font,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 12.sp,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TeamCatalogRow(
    entry: ClubCatalogEntry,
    isFavorite: Boolean,
    font: FontFamily,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    val crestBitmap by produceState<Bitmap?>(
        initialValue = TeamCrestRepository.getBestAvailableCrestInstant(context, entry.name).bitmap,
        key1 = entry.name
    ) {
        value = TeamCrestRepository.getOrFetchCrest(context, entry.name).bitmap
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isFavorite) Color(0xFFF59E0B).copy(alpha = 0.14f)
                else Color.White.copy(alpha = 0.05f)
            )
            .border(
                0.8.dp,
                if (isFavorite) Color(0xFFFBBF24).copy(alpha = 0.50f) else Color.White.copy(alpha = 0.12f),
                RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        SmallTeamCrest(bitmap = crestBitmap, size = 30.dp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                fontFamily = font,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = Color.White
            )
            Text(
                text = entry.league,
                fontFamily = font,
                fontSize = 11.sp,
                color = Color(0xFF94A3B8)
            )
        }
        Text(
            text = if (isFavorite) "★" else "☆",
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            color = if (isFavorite) Color(0xFFFBBF24) else Color(0xFF64748B)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveSimulatorPanelCard(
    font: FontFamily,
    shaderFailed: Boolean,
    scope: CoroutineScope,
    onBounds: (Rect) -> Unit
) {
    val context = LocalContext.current

    var simHomeIdx by remember { mutableStateOf(0) } // Inter
    var simAwayIdx by remember { mutableStateOf(3) } // Milan
    var simCompIdx by remember { mutableStateOf(0) } // Serie A
    var simCustomRound by remember { mutableStateOf(ClubCatalog.competitions[0].second) }
    var selectedEventSide by remember { mutableStateOf(EventSide.HOME) }

    val homeEntry = ClubCatalog.teams[simHomeIdx % ClubCatalog.teams.size]
    val awayEntry = ClubCatalog.teams[simAwayIdx % ClubCatalog.teams.size]
    val compEntry = ClubCatalog.competitions[simCompIdx % ClubCatalog.competitions.size]
    val simHomeCode = TeamIdentityHelper.generateTeamCode(homeEntry.name)
    val simAwayCode = TeamIdentityHelper.generateTeamCode(awayEntry.name)

    val simConfig = remember(homeEntry, awayEntry, compEntry, simCustomRound) {
        SimulatorConfig(
            homeTeam = homeEntry.name,
            awayTeam = awayEntry.name,
            competitionName = compEntry.first,
            matchdayOrRound = simCustomRound,
            homeRank = homeEntry.defaultRank.takeIf { it > 0 },
            awayRank = awayEntry.defaultRank.takeIf { it > 0 }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .reportBoundsInRoot(onBounds)
            .iosGlassFallbackSurface(shaderFailed, RoundedCornerShape(26.dp), tintAlpha = 0.46f)
            .iosGlassSurfaceBorder(RoundedCornerShape(26.dp))
            .padding(16.dp)
    ) {
        Text(
            text = "TESTA LA PILLOLA (SIMULATORE)",
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
            color = Color(0xFF94A3B8)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Scegli squadre, competizione e giornata per testare subito pop-up GOL!, icone HD e animazioni ViewFlipper.",
            fontFamily = font,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = Color(0xFFCBD5E1)
        )

        Spacer(Modifier.height(10.dp))

        // Selectors Casa / Trasferta
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SelectorCyclePill(
                prefix = "Casa",
                value = "${homeEntry.name} (${homeEntry.defaultRank}°)",
                font = font,
                modifier = Modifier.weight(1f),
                onClick = {
                    var next = (simHomeIdx + 1) % ClubCatalog.teams.size
                    if (next == simAwayIdx) next = (next + 1) % ClubCatalog.teams.size
                    simHomeIdx = next
                }
            )
            SelectorCyclePill(
                prefix = "Ospite",
                value = "${awayEntry.name} (${awayEntry.defaultRank}°)",
                font = font,
                modifier = Modifier.weight(1f),
                onClick = {
                    var next = (simAwayIdx + 1) % ClubCatalog.teams.size
                    if (next == simHomeIdx) next = (next + 1) % ClubCatalog.teams.size
                    simAwayIdx = next
                }
            )
        }

        Spacer(Modifier.height(8.dp))

        // Selectors Competizione & Giornata
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ClubCatalog.competitions.forEachIndexed { idx, pair ->
                val selected = idx == simCompIdx
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) Color(0xFF0EA5E9).copy(alpha = 0.36f) else Color.White.copy(alpha = 0.07f))
                        .border(0.8.dp, if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .clickable {
                            simCompIdx = idx
                            simCustomRound = pair.second
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${pair.first} • ${pair.second}",
                        fontFamily = font,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 11.5.sp,
                        color = Color.White
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Selettore compatto squadra target per eventi specchiati (Casa vs Ospite)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Evento per:",
                fontFamily = font,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp,
                color = Color(0xFFCBD5E1)
            )
            FilterModePill(
                label = "Casa ($simHomeCode)",
                selected = selectedEventSide == EventSide.HOME,
                font = font,
                modifier = Modifier.weight(1f),
                onClick = { selectedEventSide = EventSide.HOME }
            )
            FilterModePill(
                label = "Ospite ($simAwayCode)",
                selected = selectedEventSide == EventSide.AWAY,
                font = font,
                modifier = Modifier.weight(1f),
                onClick = { selectedEventSide = EventSide.AWAY }
            )
        }

        Spacer(Modifier.height(10.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            SimActionChip("Avvia Partita", Color(0xFF0EA5E9), font) {
                MatchSimulator.simulateKickoff(context, scope, simConfig)
            }
            SimActionChip("⚽ Gol Casa", Color(0xFF22C55E), font) {
                MatchSimulator.simulateGoalHome(context, scope, simConfig)
            }
            SimActionChip("⚽ Gol Trasferta", Color(0xFF10B981), font) {
                MatchSimulator.simulateGoalAway(context, scope, simConfig)
            }
            SimActionChip("🟨 Giallo", Color(0xFFEAB308), font) {
                MatchSimulator.simulateYellowCard(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🟥 Rosso", Color(0xFFEF4444), font) {
                MatchSimulator.simulateRedCard(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🔄 Cambio", Color(0xFF38BDF8), font) {
                MatchSimulator.simulateSubstitution(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🟣 Controllo VAR", Color(0xFFA855F7), font) {
                MatchSimulator.simulateVarCheck(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("📺 VAR Annullato", Color(0xFFF97316), font) {
                MatchSimulator.simulateVarDisallowed(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🎯 Rigore", Color(0xFFF59E0B), font) {
                MatchSimulator.simulatePenaltyAwarded(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🩷 Rigore VAR", Color(0xFFEC4899), font) {
                MatchSimulator.simulateVarPenalty(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("+5 min", Color(0xFF8B5CF6), font) {
                MatchSimulator.simulateAdvanceMinutes(context, scope, 5, simConfig)
            }
            SimActionChip("Fine Partita", Color(0xFF64748B), font) {
                MatchSimulator.simulateFullTime(context, scope, simConfig)
            }
            SimActionChip("2ª Partita", Color(0xFFEC4899), font) {
                MatchSimulator.simulateSecondMatch(context, scope)
            }
        }
    }
}

@Composable
private fun SelectorCyclePill(
    prefix: String,
    value: String,
    font: FontFamily,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(0.8.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp)
    ) {
        Text(
            text = "$prefix (tocca per cambiare)",
            fontFamily = font,
            fontSize = 10.sp,
            color = Color(0xFF94A3B8)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 12.5.sp,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SimActionChip(
    label: String,
    accent: Color,
    font: FontFamily,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 560f),
        label = "simChipScale"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .iosGlassSurfaceBorder(
                shape = RoundedCornerShape(50),
                elevated = false,
                pressed = pressed,
                tintColor = accent.copy(alpha = 0.24f)
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            fontFamily = font,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            color = Color.White
        )
    }
}

@Composable
private fun SmallTeamCrest(bitmap: Bitmap?, size: Dp) {
    val img = remember(bitmap) {
        bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.asImageBitmap()
    }
    if (img != null) {
        Image(
            bitmap = img,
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
