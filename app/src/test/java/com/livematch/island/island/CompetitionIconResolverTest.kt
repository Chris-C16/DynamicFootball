package com.livematch.island.island

import com.livematch.island.R
import org.junit.Assert.assertEquals
import org.junit.Test

class CompetitionIconResolverTest {

    @Test
    fun `resolves congruent differentiated competition icon type and drawable`() {
        assertEquals(CompetitionIconType.SERIE_A, CompetitionIconResolver.resolveType("Serie A"))
        assertEquals(R.drawable.ic_comp_serie_a, CompetitionIconResolver.resolveDrawableRes("Serie A"))

        assertEquals(CompetitionIconType.SERIE_B, CompetitionIconResolver.resolveType("Serie B"))
        assertEquals(R.drawable.ic_comp_serie_b, CompetitionIconResolver.resolveDrawableRes("Serie B"))

        assertEquals(CompetitionIconType.LA_LIGA, CompetitionIconResolver.resolveType("La Liga"))
        assertEquals(R.drawable.ic_comp_laliga, CompetitionIconResolver.resolveDrawableRes("LaLiga"))

        assertEquals(CompetitionIconType.UCL, CompetitionIconResolver.resolveType("Champions League"))
        assertEquals(R.drawable.ic_comp_ucl, CompetitionIconResolver.resolveDrawableRes("UEFA Champions League"))

        assertEquals(CompetitionIconType.UEL, CompetitionIconResolver.resolveType("Europa League"))
        assertEquals(R.drawable.ic_comp_uel, CompetitionIconResolver.resolveDrawableRes("Conference League"))

        assertEquals(CompetitionIconType.NATIONAL_CUP, CompetitionIconResolver.resolveType("Coppa Italia"))
        assertEquals(R.drawable.ic_comp_cup, CompetitionIconResolver.resolveDrawableRes("Supercoppa Italiana"))
        assertEquals(R.drawable.ic_comp_cup, CompetitionIconResolver.resolveDrawableRes("Copa del Rey"))
        assertEquals(R.drawable.ic_comp_cup, CompetitionIconResolver.resolveDrawableRes("FA Cup"))

        assertEquals(CompetitionIconType.LEAGUE, CompetitionIconResolver.resolveType("Premier League"))
        assertEquals(R.drawable.ic_comp_league, CompetitionIconResolver.resolveDrawableRes("Premier League"))
        assertEquals(R.drawable.ic_comp_league, CompetitionIconResolver.resolveDrawableRes("Bundesliga"))
        assertEquals(R.drawable.ic_comp_league, CompetitionIconResolver.resolveDrawableRes("Ligue 1"))
    }
}
