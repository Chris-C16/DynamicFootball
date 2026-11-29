package com.livematch.island.island

import androidx.annotation.DrawableRes
import com.livematch.island.R
import java.util.Locale

enum class CompetitionIconType {
    SERIE_A,
    SERIE_B,
    LA_LIGA,
    PREMIER_LEAGUE,
    BUNDESLIGA,
    LIGUE_1,
    MLS,
    UCL,
    UEL,
    NATIONAL_CUP,
    LEAGUE
}

object CompetitionIconResolver {

    fun resolveType(competitionName: String, leagueSlug: String? = null): CompetitionIconType {
        val slug = leagueSlug?.trim()?.lowercase(Locale.ROOT).orEmpty()
        when (slug) {
            "ita.1" -> return CompetitionIconType.SERIE_A
            "ita.2" -> return CompetitionIconType.SERIE_B
            "esp.1", "esp.2" -> return CompetitionIconType.LA_LIGA
            "eng.1", "eng.2" -> return CompetitionIconType.PREMIER_LEAGUE
            "ger.1" -> return CompetitionIconType.BUNDESLIGA
            "fra.1" -> return CompetitionIconType.LIGUE_1
            "usa.1" -> return CompetitionIconType.MLS
            "uefa.champions" -> return CompetitionIconType.UCL
            "uefa.europa", "uefa.europa.conf" -> return CompetitionIconType.UEL
            "ita.coppa_italia", "ita.super_cup", "esp.super_cup", "esp.copa_del_rey",
            "eng.fa", "eng.league_cup", "eng.charity", "ger.dfb_pokal", "ger.super_cup",
            "fra.coupe_de_france", "fra.super_cup", "uefa.super_cup" -> return CompetitionIconType.NATIONAL_CUP
        }

        val lower = competitionName.trim().lowercase(Locale.ROOT)
        return when {
            lower.contains("serie a") -> CompetitionIconType.SERIE_A
            lower.contains("serie b") -> CompetitionIconType.SERIE_B
            lower.contains("la liga") || lower.contains("laliga") ||
                lower.contains("primera division") -> CompetitionIconType.LA_LIGA
            lower.contains("premier league") -> CompetitionIconType.PREMIER_LEAGUE
            lower.contains("bundesliga") -> CompetitionIconType.BUNDESLIGA
            lower.contains("ligue 1") -> CompetitionIconType.LIGUE_1
            lower.contains("major league soccer") || Regex("""\bmls\b""").containsMatchIn(lower) -> CompetitionIconType.MLS
            lower.contains("champions") || lower.contains("ucl") -> CompetitionIconType.UCL
            lower.contains("europa") || lower.contains("conference") ||
                lower.contains("uel") || lower.contains("uecl") -> CompetitionIconType.UEL
            lower.contains("coppa") || lower.contains("cup") ||
                lower.contains("copa") || lower.contains("pokal") ||
                lower.contains("supercoppa") || lower.contains("supercup") ||
                lower.contains("supercopa") || lower.contains("coupe") ||
                lower.contains("shield") || lower.contains("trofeo") -> CompetitionIconType.NATIONAL_CUP
            else -> CompetitionIconType.LEAGUE
        }
    }

    @DrawableRes
    fun resolveDrawableRes(competitionName: String, leagueSlug: String? = null): Int {
        return when (resolveType(competitionName, leagueSlug)) {
            CompetitionIconType.SERIE_A -> R.drawable.ic_comp_serie_a
            CompetitionIconType.SERIE_B -> R.drawable.ic_comp_serie_b
            CompetitionIconType.LA_LIGA -> R.drawable.ic_comp_la_liga
            CompetitionIconType.PREMIER_LEAGUE -> R.drawable.ic_comp_premier_league
            CompetitionIconType.BUNDESLIGA -> R.drawable.ic_comp_bundesliga
            CompetitionIconType.LIGUE_1 -> R.drawable.ic_comp_ligue_1
            CompetitionIconType.MLS -> R.drawable.ic_comp_mls
            CompetitionIconType.UCL -> R.drawable.ic_comp_ucl
            CompetitionIconType.UEL -> R.drawable.ic_comp_uel
            CompetitionIconType.NATIONAL_CUP -> R.drawable.ic_comp_cup
            CompetitionIconType.LEAGUE -> R.drawable.ic_comp_league
        }
    }
}
