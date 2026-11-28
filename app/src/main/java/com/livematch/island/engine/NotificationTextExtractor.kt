package com.livematch.island.engine

import android.app.Notification
import android.os.Bundle
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class RecentLineDeduplicator(private val windowMs: Long = 15_000L) {
    private val seen = ConcurrentHashMap<String, Long>()

    fun shouldProcessAndMark(key: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val norm = NotificationTextExtractor.normalizeForKeywordFilter(key)
        if (norm.isBlank()) return false
        if (seen.size > 256) {
            seen.entries.removeAll { (_, ts) -> (nowMs - ts) > windowMs * 4L }
        }
        val prev = seen[norm]
        if (prev != null && (nowMs - prev) < windowMs) {
            return false
        }
        seen[norm] = nowMs
        return true
    }

    fun clear() {
        seen.clear()
    }
}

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

    fun normalizeForKeywordFilter(raw: String): String {
        if (raw.isBlank()) return ""
        return Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun shouldIgnoreNotification(
        notificationFlags: Int,
        packageName: String,
        ownPackageName: String,
        hasTextLines: Boolean = false
    ): Boolean {
        if (packageName.isBlank() || packageName == ownPackageName) return true
        val isGroupSummary = (notificationFlags and Notification.FLAG_GROUP_SUMMARY) != 0
        return isGroupSummary && !hasTextLines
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
