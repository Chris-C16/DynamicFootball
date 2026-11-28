package com.livematch.island.crests

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TeamCrestRepositoryTest {

    @Test
    fun `builds minor league club name variants for Guidonia and Campobasso`() {
        val guidonia = TeamCrestRepository.buildMinorAndStandardQueries("Guidonia", "Guidonia Montecelio 1937")
        assertTrue(guidonia.contains("Guidonia Montecelio 1937"))
        assertTrue(guidonia.contains("Guidonia"))
        assertTrue(guidonia.contains("Guidonia FC"))
        assertTrue(guidonia.contains("Guidonia Calcio"))
        assertTrue(guidonia.contains("Guidonia 1937"))
        assertTrue(guidonia.contains("US Guidonia"))

        val campobasso = TeamCrestRepository.buildMinorAndStandardQueries("Campobasso", "Campobasso 1919")
        assertTrue(campobasso.contains("Campobasso Calcio"))
        assertTrue(campobasso.contains("Campobasso FC"))
    }

    @Test
    fun `accepts Wikimedia SVG PNG team crests and rejects stadium or player photos`() {
        assertTrue(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle("File:Stemma_Guidonia_Montecelio_1937_FC.svg")
        )
        assertTrue(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle(
                "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/Campobasso_logo.svg/256px-Campobasso_logo.svg.png"
            )
        )
        assertTrue(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle("File:AS_Livorno_crest.png")
        )

        assertFalse(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle("File:Stadio_Nuovo_Romagnoli_Campobasso.jpg")
        )
        assertFalse(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle("File:Guidonia_stadium_aerial.jpg")
        )
        assertFalse(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle("File:Player_portrait_rossi.jpg")
        )
        assertFalse(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle("File:Commons-logo.svg")
        )
        assertFalse(
            TeamCrestRepository.isLikelyTeamCrestUrlOrTitle("File:Campo_sportivo_guidonia.jpg")
        )
    }
}
