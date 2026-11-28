package com.livematch.island.engine

import android.app.Notification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceAppMatcherAndExtractorTest {

    @Test
    fun `auto matches diretta, flashscore, and livesport packages`() {
        assertTrue(SourceAppMatcher.isSupportedSourcePackage("eu.livesport.Diretta_com", ""))
        assertTrue(SourceAppMatcher.isSupportedSourcePackage("eu.livesport.FlashScore_com", ""))
        assertTrue(SourceAppMatcher.isSupportedSourcePackage("com.flashscore.app", ""))
        assertFalse(SourceAppMatcher.isSupportedSourcePackage("com.whatsapp", ""))
    }

    @Test
    fun `respects manual package filter override`() {
        assertTrue(SourceAppMatcher.isSupportedSourcePackage("com.custom.football", "com.custom.football"))
        assertFalse(SourceAppMatcher.isSupportedSourcePackage("eu.livesport.Diretta_com", "com.custom.football"))
    }

    @Test
    fun `ignores empty group summary but keeps group notification when EXTRA_TEXT_LINES is non-empty`() {
        assertTrue(
            NotificationTextExtractor.shouldIgnoreNotification(
                notificationFlags = Notification.FLAG_GROUP_SUMMARY,
                packageName = "eu.livesport.Diretta_com",
                ownPackageName = "com.livematch.island",
                hasTextLines = false
            )
        )
        assertFalse(
            NotificationTextExtractor.shouldIgnoreNotification(
                notificationFlags = Notification.FLAG_GROUP_SUMMARY,
                packageName = "eu.livesport.Diretta_com",
                ownPackageName = "com.livematch.island",
                hasTextLines = true
            )
        )
        assertTrue(
            NotificationTextExtractor.shouldIgnoreNotification(
                notificationFlags = 0,
                packageName = "com.livematch.island",
                ownPackageName = "com.livematch.island"
            )
        )
        assertFalse(
            NotificationTextExtractor.shouldIgnoreNotification(
                notificationFlags = 0,
                packageName = "eu.livesport.Diretta_com",
                ownPackageName = "com.livematch.island"
            )
        )
    }

    @Test
    fun `deduplicates identical Diretta lines inside 15s window without blocking distinct scores`() {
        RecentNotificationDeduplicator.resetForTests()
        assertTrue(RecentNotificationDeduplicator.shouldProcessLine("Torino - Lazio ⚽ Gol! [1] - 2", nowMs = 10_000L, windowMs = 15_000L))
        assertFalse(RecentNotificationDeduplicator.shouldProcessLine("  torino   -  lazio  ⚽ gol! [1] - 2 ", nowMs = 20_000L, windowMs = 15_000L))
        assertTrue(RecentNotificationDeduplicator.shouldProcessLine("Torino - Lazio ⚽ Gol! 1 - [2]", nowMs = 21_000L, windowMs = 15_000L))
        assertTrue(RecentNotificationDeduplicator.shouldProcessLine("Torino - Lazio ⚽ Gol! [1] - 2", nowMs = 26_000L, windowMs = 15_000L))
    }

    @Test
    fun `filters candidate apps strictly to live score sports apps`() {
        assertTrue(SourceAppMatcher.isLiveScoreAppCandidate("eu.livesport.Diretta_com", "Diretta"))
        assertTrue(SourceAppMatcher.isLiveScoreAppCandidate("com.sofascore.results", "Sofascore"))
        assertTrue(SourceAppMatcher.isLiveScoreAppCandidate("com.mobilefootie.wc2010", "FotMob"))
        assertTrue(SourceAppMatcher.isLiveScoreAppCandidate("de.motain.iliga", "OneFootball"))
        assertTrue(SourceAppMatcher.isLiveScoreAppCandidate("com.scores365", "365Scores"))
        assertTrue(SourceAppMatcher.isLiveScoreAppCandidate("com.besoccer.app", "BeSoccer"))
        assertTrue(SourceAppMatcher.isLiveScoreAppCandidate("com.aiscore.android", "AiScore"))

        assertFalse(SourceAppMatcher.isLiveScoreAppCandidate("com.casual.twoplayergames", "2 Player Games"))
        assertFalse(SourceAppMatcher.isLiveScoreAppCandidate("it.acquea.app", "Acquea"))
        assertFalse(SourceAppMatcher.isLiveScoreAppCandidate("com.whatsapp", "WhatsApp"))
    }
}
