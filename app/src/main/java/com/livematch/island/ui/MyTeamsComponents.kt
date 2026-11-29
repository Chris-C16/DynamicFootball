package com.livematch.island.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

data class CompetitionPreset(
    val name: String,
    val defaultRound: String,
    val leagueSlug: String,
    val defaultHomeTeam: String,
    val defaultAwayTeam: String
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

    val competitionPresets = listOf(
        CompetitionPreset("Serie A", "Giornata 14", "ita.1", "Inter", "Milan"),
        CompetitionPreset("Champions League", "Giornata 5", "uefa.champions", "Real Madrid", "Manchester City"),
        CompetitionPreset("Premier League", "Giornata 13", "eng.1", "Liverpool", "Arsenal"),
        CompetitionPreset("La Liga", "Giornata 15", "esp.1", "Real Madrid", "Barcellona"),
        CompetitionPreset("Coppa Italia", "Ottavi", "ita.coppa_italia", "Inter", "Juventus")
    )

    val competitions: List<Pair<String, String>> =
        competitionPresets.map { it.name to it.defaultRound }

    fun indexOfTeam(name: String, fallback: Int): Int {
        val idx = teams.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        return if (idx >= 0) idx else fallback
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
    var simCustomRound by remember { mutableStateOf(ClubCatalog.competitionPresets[0].defaultRound) }
    var selectedEventSide by remember { mutableStateOf(EventSide.HOME) }

    val homeEntry = ClubCatalog.teams[simHomeIdx % ClubCatalog.teams.size]
    val awayEntry = ClubCatalog.teams[simAwayIdx % ClubCatalog.teams.size]
    val compPreset = ClubCatalog.competitionPresets[simCompIdx % ClubCatalog.competitionPresets.size]
    val simHomeCode = TeamIdentityHelper.generateTeamCode(homeEntry.name)
    val simAwayCode = TeamIdentityHelper.generateTeamCode(awayEntry.name)

    val simConfig = remember(homeEntry, awayEntry, compPreset, simCustomRound) {
        SimulatorConfig(
            homeTeam = homeEntry.name,
            awayTeam = awayEntry.name,
            competitionName = compPreset.name,
            matchdayOrRound = simCustomRound,
            homeRank = homeEntry.defaultRank.takeIf { it > 0 },
            awayRank = awayEntry.defaultRank.takeIf { it > 0 },
            leagueSlug = compPreset.leagueSlug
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
            text = "TESTA LA PILLOLA (SIMULATORE 13 EVENTI)",
            fontFamily = font,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
            color = Color(0xFF94A3B8)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Scegli competizione e squadre per testare tutti i 13 alert HyperIsland, i loghi ufficiali dei campionati e l'orologio monotono.",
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

        // Selectors Competizione & Giornata (imposta anche squadre e slug competizione coerenti)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ClubCatalog.competitionPresets.forEachIndexed { idx, preset ->
                val selected = idx == simCompIdx
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) Color(0xFF0EA5E9).copy(alpha = 0.36f) else Color.White.copy(alpha = 0.07f))
                        .border(0.8.dp, if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .clickable {
                            simCompIdx = idx
                            simCustomRound = preset.defaultRound
                            simHomeIdx = ClubCatalog.indexOfTeam(preset.defaultHomeTeam, simHomeIdx)
                            simAwayIdx = ClubCatalog.indexOfTeam(preset.defaultAwayTeam, simAwayIdx)
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${preset.name} • ${preset.defaultRound}",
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

        // 13 eventi completi + fasi di gara
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            SimActionChip("▶ Calcio d'inizio", Color(0xFF0EA5E9), font) {
                MatchSimulator.simulateKickoff(context, scope, simConfig)
            }
            SimActionChip("⚽ Gol Casa", Color(0xFF22C55E), font) {
                MatchSimulator.simulateGoalHome(context, scope, simConfig)
            }
            SimActionChip("⚽ Gol Trasferta", Color(0xFF10B981), font) {
                MatchSimulator.simulateGoalAway(context, scope, simConfig)
            }
            SimActionChip("❌ Gol Annullato", Color(0xFFF97316), font) {
                MatchSimulator.simulateVarDisallowed(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🎯 Rigore Assegnato", Color(0xFFF59E0B), font) {
                MatchSimulator.simulatePenaltyAwarded(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("⚽ Rigore Segnato", Color(0xFF16A34A), font) {
                MatchSimulator.simulatePenaltyScored(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🧤 Rigore Sbagliato", Color(0xFFFB7185), font) {
                MatchSimulator.simulatePenaltyMissed(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🟨 Giallo", Color(0xFFEAB308), font) {
                MatchSimulator.simulateYellowCard(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🟨🟥 Doppio Giallo", Color(0xFFDC2626), font) {
                MatchSimulator.simulateDoubleYellow(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🟥 Rosso Diretto", Color(0xFFEF4444), font) {
                MatchSimulator.simulateRedCard(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🟣 Check VAR", Color(0xFFA855F7), font) {
                MatchSimulator.simulateVarCheck(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🩷 Rigore VAR", Color(0xFFEC4899), font) {
                MatchSimulator.simulateVarPenalty(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("🔄 Sostituzione", Color(0xFF38BDF8), font) {
                MatchSimulator.simulateSubstitution(context, scope, simConfig, selectedEventSide)
            }
            SimActionChip("⏸ Fine 1° Tempo", Color(0xFF6366F1), font) {
                MatchSimulator.simulateHalfTime(context, scope, simConfig)
            }
            SimActionChip("▶ Inizio 2° Tempo", Color(0xFF14B8A6), font) {
                MatchSimulator.simulateSecondHalf(context, scope, simConfig)
            }
            SimActionChip("+5 min", Color(0xFF8B5CF6), font) {
                MatchSimulator.simulateAdvanceMinutes(context, scope, 5, simConfig)
            }
            SimActionChip("🏁 Fine Partita", Color(0xFF64748B), font) {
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