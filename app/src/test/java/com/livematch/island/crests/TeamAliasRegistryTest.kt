package com.livematch.island.crests

import com.livematch.island.model.TeamIdentityHelper
import org.junit.Assert.assertEquals
import org.junit.Test

class TeamAliasRegistryTest {

    @Test
    fun `applies priority club overrides cleanly across Inter Milan Inter Miami Real Madrid and European clubs`() {
        assertEquals("INT", TeamAliasRegistry.resolveTeamCode("Inter Milan"))
        assertEquals("INT", TeamAliasRegistry.resolveTeamCode("Internazionale"))
        assertEquals("INT", TeamAliasRegistry.resolveTeamCode("Inter"))
        assertEquals("MIA", TeamAliasRegistry.resolveTeamCode("Inter Miami"))
        assertEquals("MIA", TeamAliasRegistry.resolveTeamCode("Inter Miami CF"))
        assertEquals("RMA", TeamAliasRegistry.resolveTeamCode("Real Madrid"))
        assertEquals("MIL", TeamAliasRegistry.resolveTeamCode("AC Milan"))
        assertEquals("MIL", TeamAliasRegistry.resolveTeamCode("Milan"))
        assertEquals("ROM", TeamAliasRegistry.resolveTeamCode("AS Roma"))
        assertEquals("ROM", TeamAliasRegistry.resolveTeamCode("Roma"))
        assertEquals("BAR", TeamAliasRegistry.resolveTeamCode("FC Barcelona"))
        assertEquals("BAR", TeamAliasRegistry.resolveTeamCode("Barcellona"))
        assertEquals("JUV", TeamAliasRegistry.resolveTeamCode("Juventus"))
        assertEquals("NAP", TeamAliasRegistry.resolveTeamCode("Napoli"))
        assertEquals("ATM", TeamAliasRegistry.resolveTeamCode("Atletico Madrid"))
        assertEquals("MUN", TeamAliasRegistry.resolveTeamCode("Manchester United"))
        assertEquals("MCI", TeamAliasRegistry.resolveTeamCode("Manchester City"))
        assertEquals("PSG", TeamAliasRegistry.resolveTeamCode("Paris Saint-Germain"))
        assertEquals("PSG", TeamAliasRegistry.resolveTeamCode("PSG"))
        assertEquals("BAY", TeamAliasRegistry.resolveTeamCode("Bayern Munich"))
    }

    @Test
    fun `priority override wins before conflicting ESPN abbreviation while smaller clubs keep ESPN abbreviation`() {
        // ESPN sometimes tags Inter Miami as "INT" or Real Madrid as "RM" -> priority override wins
        assertEquals("MIA", TeamAliasRegistry.resolveTeamCode("Inter Miami", espnAbbreviation = "INT"))
        assertEquals("INT", TeamIdentityHelper.resolvePreferredCode("Inter Milan", espnAbbreviation = "INM"))
        assertEquals("RMA", TeamAliasRegistry.resolveTeamCode("Real Madrid", espnAbbreviation = "RM"))

        // Smaller clubs without priority override use valid ESPN abbreviation when provided
        assertEquals("GDM", TeamAliasRegistry.resolveTeamCode("Guidonia Montecelio", espnAbbreviation = "gdm"))
        assertEquals("COM", TeamAliasRegistry.resolveTeamCode("Como", espnAbbreviation = "COM"))
    }

    @Test
    fun `normalizes Deportivo and Barcelona aliases for ESPN name matching and crest cache keys`() {
        val deportivoSlug = TeamAliasRegistry.canonicalMatchSlug("Deportivo La Coruña")
        assertEquals(deportivoSlug, TeamAliasRegistry.canonicalMatchSlug("A Coruña"))
        assertEquals(deportivoSlug, TeamAliasRegistry.canonicalMatchSlug("A Coruna"))
        assertEquals(deportivoSlug, TeamAliasRegistry.canonicalMatchSlug("Deportivo"))
        assertEquals("Barcelona", TeamAliasRegistry.resolveSearchAlias("Barcelona"))
        assertEquals("Barcelona", TeamAliasRegistry.resolveSearchAlias("Barcellona"))
    }
}
