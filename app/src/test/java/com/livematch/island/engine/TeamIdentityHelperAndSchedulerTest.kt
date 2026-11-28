package com.livematch.island.engine

import com.livematch.island.model.TeamIdentityHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TeamIdentityHelperAndSchedulerTest {

    @Before
    fun setup() {
        PendingKickoffScheduler.resetForTests()
    }

    @Test
    fun `generates accurate 3-letter team codes via overrides and prefers ESPN abbreviation`() {
        assertEquals("INT", TeamIdentityHelper.generateTeamCode("Inter Milan"))
        assertEquals("INT", TeamIdentityHelper.generateTeamCode("Internazionale"))
        assertEquals("INT", TeamIdentityHelper.generateTeamCode("Inter"))
        assertEquals("MIA", TeamIdentityHelper.generateTeamCode("Inter Miami"))
        assertEquals("RMA", TeamIdentityHelper.generateTeamCode("Real Madrid"))
        assertEquals("MIL", TeamIdentityHelper.generateTeamCode("AC Milan"))
        assertEquals("ROM", TeamIdentityHelper.generateTeamCode("AS Roma"))
        assertEquals("BAR", TeamIdentityHelper.generateTeamCode("FC Barcelona"))
        assertEquals("BAR", TeamIdentityHelper.generateTeamCode("Barcellona"))
        assertEquals("JUV", TeamIdentityHelper.generateTeamCode("Juventus"))
        assertEquals("NAP", TeamIdentityHelper.generateTeamCode("SSC Napoli"))
        assertEquals("ATM", TeamIdentityHelper.generateTeamCode("Atletico Madrid"))
        assertEquals("MUN", TeamIdentityHelper.generateTeamCode("Manchester United"))
        assertEquals("MCI", TeamIdentityHelper.generateTeamCode("Manchester City"))
        assertEquals("PSG", TeamIdentityHelper.generateTeamCode("Paris Saint-Germain"))
        assertEquals("BAY", TeamIdentityHelper.generateTeamCode("Bayern Munich"))

        assertEquals("GUI", TeamIdentityHelper.resolvePreferredCode("Guidonia Montecelio", null))
        assertEquals("GDM", TeamIdentityHelper.resolvePreferredCode("Guidonia Montecelio", "gdm"))
        assertEquals("RMA", TeamIdentityHelper.resolvePreferredCode("Real Madrid", "RMA"))
    }

    @Test
    fun `PendingKickoffScheduler arms kickoff+60s only inside 2h window and deduplicates cleanly`() {
        val now = 1_000_000_000L

        // 45 mins to kickoff -> delay = 45m + 60s
        val kickoffIn45m = now + 45 * 60_000L
        assertEquals(
            46 * 60_000L,
            PendingKickoffScheduler.computeScheduleDelayMs(kickoffIn45m, now)
        )

        // > 2h to kickoff -> ignored (null)
        val kickoffIn3h = now + 3 * 3600_000L
        assertNull(PendingKickoffScheduler.computeScheduleDelayMs(kickoffIn3h, now))

        // Already kicked off 2 mins ago -> triggers soon (>= MIN_ALARM_DELAY_MS)
        val kickoff2mAgo = now - 2 * 60_000L
        assertEquals(
            PendingKickoffScheduler.MIN_ALARM_DELAY_MS,
            PendingKickoffScheduler.computeScheduleDelayMs(kickoff2mAgo, now)
        )

        // Deduplication & > 3h eviction
        val key = PendingKickoffScheduler.buildMatchKey("Inter", "Milan")
        assertTrue(PendingKickoffScheduler.tryClaimScheduleSlot(key, kickoffIn45m + 60_000L, now))
        assertFalse(PendingKickoffScheduler.tryClaimScheduleSlot(key, kickoffIn45m + 60_000L, now + 30_000L))
        assertEquals(1, PendingKickoffScheduler.scheduledCountForTests())

        PendingKickoffScheduler.pruneStaleEntries(kickoffIn45m + 60_000L + PendingKickoffScheduler.STALE_ENTRY_TTL_MS)
        assertEquals(0, PendingKickoffScheduler.scheduledCountForTests())
    }
}
