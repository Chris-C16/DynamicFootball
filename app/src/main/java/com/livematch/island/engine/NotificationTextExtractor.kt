package com.livematch.island.engine

import android.app.Notification
import android.os.Bundle

data class ExtractedNotificationText(
    val title: String,
    val bigText: String,
    val text: String,
    val subText: String,
    val textLines: List<String>
) {
    fun orderedPrimaryBodyCandidates(): List<String> {
        val out = ArrayList<String>(4)
        for (item in listOf(bigText, text, subText)) {
            val trimmed = item.trim()
            if (trimmed.isNotBlank() && trimmed !in out) {
                out.add(trimmed)
            }
        }
        return out
    }

    fun compactSummaryForLog(): String {
        val parts = ArrayList<String>()
        if (bigText.isNotBlank() && bigText != text) parts.add("big=$bigText")
        if (subText.isNotBlank()) parts.add("sub=$subText")
        if (textLines.isNotEmpty()) parts.add("lines=${textLines.joinToString(" | ")}")
        return parts.joinToString(" ; ")
    }
}

object NotificationTextExtractor {

    fun shouldIgnoreNotification(
        notificationFlags: Int,
        packageName: String,
        ownPackageName: String
    ): Boolean {
        if (packageName.isBlank() || packageName == ownPackageName) return true
        return (notificationFlags and Notification.FLAG_GROUP_SUMMARY) != 0
    }

    fun extractFromNotification(notification: Notification): ExtractedNotificationText {
        return extractFromBundle(notification.extras)
    }

    fun extractFromBundle(extras: Bundle?): ExtractedNotificationText {
        if (extras == null) {
            return ExtractedNotificationText("", "", "", "", emptyList())
        }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        val rawLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        val lines = rawLines?.mapNotNull { cs ->
            cs?.toString()?.trim()?.takeIf { it.isNotBlank() }
        }.orEmpty()

        return ExtractedNotificationText(
            title = title,
            bigText = bigText,
            text = text,
            subText = subText,
            textLines = lines
        )
    }
}
