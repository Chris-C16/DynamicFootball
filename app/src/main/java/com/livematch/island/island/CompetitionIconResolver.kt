package com.livematch.island.island

import androidx.annotation.DrawableRes
import com.livematch.island.R
import java.util.Locale

enum class CompetitionIconType {
    SERIE_A,
    UCL,
    UEL,
    NATIONAL_CUP,
    LEAGUE
}

object CompetitionIconResolver {

    fun resolveType(competitionName: String): CompetitionIconType {
        val lower = competitionName.trim().lowercase(Locale.ROOT)
        return when {
            lower.contains("serie a") || lower.contains("serie b") -> CompetitionIconType.SERIE_A
            lower.contains("champions") || lower.contains("ucl") -> CompetitionIconType.UCL
            lower.contains("europa") || lower.contains("conference") ||
                lower.contains("uel") || lower.contains("uecl") -> CompetitionIconType.UEL
            lower.contains("coppa") || lower.contains("cup") ||
                lower.contains("copa") || lower.contains("pokal") ||
                lower.contains("supercoppa") || lower.contains("trofeo") -> CompetitionIconType.NATIONAL_CUP
            else -> CompetitionIconType.LEAGUE
        }
    }

    @DrawableRes
    fun resolveDrawableRes(competitionName: String): Int {
        return when (resolveType(competitionName)) {
            CompetitionIconType.SERIE_A -> R.drawable.ic_comp_serie_a
            CompetitionIconType.UCL -> R.drawable.ic_comp_ucl
            CompetitionIconType.UEL -> R.drawable.ic_comp_uel
            CompetitionIconType.NATIONAL_CUP -> R.drawable.ic_comp_cup
            CompetitionIconType.LEAGUE -> R.drawable.ic_comp_league
        }
    }
}
