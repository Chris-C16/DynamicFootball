package com.livematch.island.island

import androidx.annotation.DrawableRes
import com.livematch.island.R
import java.util.Locale

enum class CompetitionIconType {
    SERIE_A,
    SERIE_B,
    LA_LIGA,
    UCL,
    UEL,
    NATIONAL_CUP,
    LEAGUE
}

object CompetitionIconResolver {

    fun resolveType(competitionName: String): CompetitionIconType {
        val lower = competitionName.trim().lowercase(Locale.ROOT)
        return when {
            lower.contains("serie b") -> CompetitionIconType.SERIE_B
            lower.contains("serie a") -> CompetitionIconType.SERIE_A
            lower.contains("laliga") || lower.contains("la liga") || lower.contains("primera division") -> CompetitionIconType.LA_LIGA
            lower.contains("champions") || lower.contains("ucl") -> CompetitionIconType.UCL
            lower.contains("europa") || lower.contains("conference") ||
                lower.contains("uel") || lower.contains("uecl") -> CompetitionIconType.UEL
            lower.contains("coppa") || lower.contains("cup") ||
                lower.contains("copa") || lower.contains("pokal") ||
                lower.contains("coupe") || lower.contains("supercoppa") ||
                lower.contains("super cup") || lower.contains("supercup") ||
                lower.contains("charity") || lower.contains("shield") ||
                lower.contains("trofeo") -> CompetitionIconType.NATIONAL_CUP
            else -> CompetitionIconType.LEAGUE
        }
    }

    @DrawableRes
    fun resolveDrawableRes(competitionName: String): Int {
        return when (resolveType(competitionName)) {
            CompetitionIconType.SERIE_A -> R.drawable.ic_comp_serie_a
            CompetitionIconType.SERIE_B -> R.drawable.ic_comp_serie_b
            CompetitionIconType.LA_LIGA -> R.drawable.ic_comp_laliga
            CompetitionIconType.UCL -> R.drawable.ic_comp_ucl
            CompetitionIconType.UEL -> R.drawable.ic_comp_uel
            CompetitionIconType.NATIONAL_CUP -> R.drawable.ic_comp_cup
            CompetitionIconType.LEAGUE -> R.drawable.ic_comp_league
        }
    }
}
