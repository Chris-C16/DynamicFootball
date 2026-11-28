package com.livematch.island.engine

import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object RecentNotificationDeduplicator {

    const val DEFAULT_WINDOW_MS = 15_000L
    private val seenLines = ConcurrentHashMap<String, Long>()

    fun normalizeLineKey(rawLine: String): String {
        val noDiacritics = Normalizer.normalize(rawLine.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return noDiacritics
            .replace(Regex("""[⚽🟥🟨🔄❌▶️⏸️🏁⏱️🎯★⭐]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    fun shouldProcessLine(
        rawLine: String,
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = DEFAULT_WINDOW_MS
    ): Boolean {
        val key = normalizeLineKey(rawLine)
        if (key.isBlank()) return false

        // Evict stale entries opportunistically
        seenLines.entries.removeIf { (nowMs - it.value) >= windowMs }

        val prev = seenLines[key]
        if (prev != null && (nowMs - prev) in 0L until windowMs) {
            return false
        }
        seenLines[key] = nowMs
        return true
    }

    fun resetForTests() {
        seenLines.clear()
    }
}
