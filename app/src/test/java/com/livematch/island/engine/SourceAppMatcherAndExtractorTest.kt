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
    fun `ignores group summary and own package notifications`() {
        assertTrue(
            NotificationTextExtractor.shouldIgnoreNotification(
                notificationFlags = Notification.FLAG_GROUP_SUMMARY,
                packageName = "eu.livesport.Diretta_com",
                ownPackageName = "com.livematch.island"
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
}
