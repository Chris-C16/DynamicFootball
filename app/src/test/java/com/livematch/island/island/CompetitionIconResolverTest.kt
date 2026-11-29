package com.livematch.island.island

import com.livematch.island.R
import com.livematch.island.crests.LeagueLogoRepository
import com.livematch.island.crests.LiveScoreboardClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompetitionIconResolverTest {

    @Test
    fun `resolves distinct offline vector drawables for every major competition never collapsing into generic shield`() {
        assertEquals(CompetitionIconType.SERIE_A, CompetitionIconResolver.resolveType("Serie A"))
        assertEquals(R.drawable.ic_comp_serie_a, CompetitionIconResolver.resolveDrawableRes("Serie A"))

        assertEquals(CompetitionIconType.SERIE_B, CompetitionIconResolver.resolveType("Serie B"))
        assertEquals(R.drawable.ic_comp_serie_b, CompetitionIconResolver.resolveDrawableRes("Serie B"))

        assertEquals(CompetitionIconType.LA_LIGA, CompetitionIconResolver.resolveType("La Liga"))
        assertEquals(R.drawable.ic_comp_la_liga, CompetitionIconResolver.resolveDrawableRes("La Liga"))

        assertEquals(CompetitionIconType.PREMIER_LEAGUE, CompetitionIconResolver.resolveType("Premier League"))
        assertEquals(R.drawable.ic_comp_premier_league, CompetitionIconResolver.resolveDrawableRes("Premier League"))

        assertEquals(CompetitionIconType.BUNDESLIGA, CompetitionIconResolver.resolveType("Bundesliga"))
        assertEquals(R.drawable.ic_comp_bundesliga, CompetitionIconResolver.resolveDrawableRes("Bundesliga"))

        assertEquals(CompetitionIconType.LIGUE_1, CompetitionIconResolver.resolveType("Ligue 1"))
        assertEquals(R.drawable.ic_comp_ligue_1, CompetitionIconResolver.resolveDrawableRes("Ligue 1"))

        assertEquals(CompetitionIconType.MLS, CompetitionIconResolver.resolveType("MLS", "usa.1"))
        assertEquals(R.drawable.ic_comp_mls, CompetitionIconResolver.resolveDrawableRes("MLS", "usa.1"))

        assertEquals(CompetitionIconType.UCL, CompetitionIconResolver.resolveType("Champions League"))
        assertEquals(R.drawable.ic_comp_ucl, CompetitionIconResolver.resolveDrawableRes("UEFA Champions League"))

        assertEquals(CompetitionIconType.UEL, CompetitionIconResolver.resolveType("Europa League"))
        assertEquals(R.drawable.ic_comp_uel, CompetitionIconResolver.resolveDrawableRes("Conference League"))

        assertEquals(CompetitionIconType.NATIONAL_CUP, CompetitionIconResolver.resolveType("Coppa Italia"))
        assertEquals(R.drawable.ic_comp_cup, CompetitionIconResolver.resolveDrawableRes("Supercoppa Italiana"))
        assertEquals(R.drawable.ic_comp_cup, CompetitionIconResolver.resolveDrawableRes("Supercoppa Spagnola"))
        assertEquals(R.drawable.ic_comp_cup, CompetitionIconResolver.resolveDrawableRes("Copa del Rey"))
        assertEquals(R.drawable.ic_comp_cup, CompetitionIconResolver.resolveDrawableRes("FA Cup"))

        val majorLeagueIcons = setOf(
            CompetitionIconResolver.resolveDrawableRes("Serie A"),
            CompetitionIconResolver.resolveDrawableRes("Serie B"),
            CompetitionIconResolver.resolveDrawableRes("La Liga"),
            CompetitionIconResolver.resolveDrawableRes("Premier League"),
            CompetitionIconResolver.resolveDrawableRes("Bundesliga"),
            CompetitionIconResolver.resolveDrawableRes("Ligue 1"),
            CompetitionIconResolver.resolveDrawableRes("Champions League"),
            CompetitionIconResolver.resolveDrawableRes("Europa League"),
            CompetitionIconResolver.resolveDrawableRes("Coppa Italia"),
            CompetitionIconResolver.resolveDrawableRes("MLS")
        )
        assertEquals(10, majorLeagueIcons.size)
        assertTrue(R.drawable.ic_comp_league !in majorLeagueIcons)
    }

    @Test
    fun `LeagueLogoRepository resolves official slugs and HTTPS URLs for all 15 competitions`() {
        val expectedSlugs = listOf(
            "Serie A" to "ita.1",
            "Serie B" to "ita.2",
            "La Liga" to "esp.1",
            "Premier League" to "eng.1",
            "Bundesliga" to "ger.1",
            "Ligue 1" to "fra.1",
            "Champions League" to "uefa.champions",
            "Europa League" to "uefa.europa",
            "Conference League" to "uefa.europa.conf",
            "Coppa Italia" to "ita.coppa_italia",
            "Supercoppa Italiana" to "ita.super_cup",
            "Supercoppa Spagnola" to "esp.super_cup",
            "Copa del Rey" to "esp.copa_del_rey",
            "FA Cup" to "eng.fa",
            "MLS" to "usa.1"
        )
        expectedSlugs.forEach { (name, slug) ->
            assertEquals(slug, LeagueLogoRepository.resolveSlug(null, name))
            val url = LeagueLogoRepository.fallbackLogoUrlForSlug(slug)
            assertNotNull("Missing fallback logo URL for $slug", url)
            assertTrue("Expected HTTPS logo URL for $slug, got $url", url!!.startsWith("https://"))
        }

        // Verify corrected ESPN UID numeric mappings (730 = Serie A, 740 = La Liga, 720 = Bundesliga)
        assertEquals("ita.1", LiveScoreboardClient.inferSlugFromUidOrSeason("s:600~l:730~e:1", ""))
        assertEquals("esp.1", LiveScoreboardClient.inferSlugFromUidOrSeason("s:600~l:740~e:1", ""))
        assertEquals("ger.1", LiveScoreboardClient.inferSlugFromUidOrSeason("s:600~l:720~e:1", ""))
        assertNotEquals("http://", LeagueLogoRepository.normalizeLogoUrl("http://a.espncdn.com/i/leaguelogos/soccer/500/99.png")?.take(7))
        assertEquals("https://a.espncdn.com/i/leaguelogos/soccer/500/99.png", LeagueLogoRepository.normalizeLogoUrl("http://a.espncdn.com/i/leaguelogos/soccer/500/99.png"))
    }
}
