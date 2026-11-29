package com.livematch.island.engine

import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchPeriod

data class ClockDisplay(
    val minute: Int,
    val addedMinute: Int,
    val label: String,
    val progress: Int,
    val maxProgress: Int,
    val isTicking: Boolean
)

object MatchClock {

    const val MAX_LOCAL_FIRST_HALF_ADDED = 5
    const val MAX_LOCAL_SECOND_HALF_ADDED = 7
    const val MAX_LOCAL_EXTRA_TIME_ADDED = 4
    const val CONSERVATIVE_ANCHOR_OFFSET_MS = 38_000L

    fun computeDisplay(match: LiveMatch, nowMs: Long): ClockDisplay {
        if (!match.hasExplicitMinute && match.anchorMinute <= 0 &&
            (match.period == MatchPeriod.FIRST_HALF ||
                match.period == MatchPeriod.SECOND_HALF ||
                match.period == MatchPeriod.EXTRA_TIME)
        ) {
            return ClockDisplay(
                minute = 0,
                addedMinute = 0,
                label = "LIVE",
                progress = 15,
                maxProgress = if (match.period == MatchPeriod.EXTRA_TIME) 120 else 90,
                isTicking = true
            )
        }
        return when (match.period) {
            MatchPeriod.PRE_MATCH -> ClockDisplay(
                minute = 0,
                addedMinute = 0,
                label = "0'",
                progress = 0,
                maxProgress = 90,
                isTicking = false
            )
            MatchPeriod.HALF_TIME -> ClockDisplay(
                minute = 45,
                addedMinute = 0,
                label = "HT",
                progress = 45,
                maxProgress = 90,
                isTicking = false
            )
            MatchPeriod.PENALTIES -> ClockDisplay(
                minute = 120,
                addedMinute = 0,
                label = "RIG",
                progress = 120,
                maxProgress = 120,
                isTicking = false
            )
            MatchPeriod.FULL_TIME -> ClockDisplay(
                minute = match.anchorMinute.coerceAtLeast(90),
                addedMinute = 0,
                label = "FT",
                progress = if (match.anchorMinute > 90) 120 else 90,
                maxProgress = if (match.anchorMinute > 90) 120 else 90,
                isTicking = false
            )
            MatchPeriod.FIRST_HALF -> {
                val elapsedMin = ((nowMs - match.anchorTimestampMs - CONSERVATIVE_ANCHOR_OFFSET_MS).coerceAtLeast(0L) / 60_000L).toInt()
                val rawAddedAnchor = when {
                    match.anchorAddedMinute > 0 -> match.anchorAddedMinute
                    match.anchorMinute > 45 -> match.anchorMinute - 45
                    else -> 0
                }
                val baseMin = match.anchorMinute.coerceIn(1, 45)
                if (rawAddedAnchor > 0) {
                    val cap = maxOf(rawAddedAnchor.coerceAtMost(8), MAX_LOCAL_FIRST_HALF_ADDED)
                    val rawAdded = rawAddedAnchor + elapsedMin
                    val added = rawAdded.coerceIn(1, cap)
                    ClockDisplay(
                        minute = 45,
                        addedMinute = added,
                        label = "45+$added'",
                        progress = 45,
                        maxProgress = 90,
                        isTicking = rawAdded < cap
                    )
                } else {
                    val total = baseMin + elapsedMin
                    if (total <= 45) {
                        ClockDisplay(
                            minute = total,
                            addedMinute = 0,
                            label = "${total}'",
                            progress = total,
                            maxProgress = 90,
                            isTicking = true
                        )
                    } else {
                        val rawAdded = total - 45
                        val added = rawAdded.coerceIn(1, MAX_LOCAL_FIRST_HALF_ADDED)
                        ClockDisplay(
                            minute = 45,
                            addedMinute = added,
                            label = "45+$added'",
                            progress = 45,
                            maxProgress = 90,
                            isTicking = rawAdded < MAX_LOCAL_FIRST_HALF_ADDED
                        )
                    }
                }
            }
            MatchPeriod.SECOND_HALF -> {
                val elapsedMin = ((nowMs - match.anchorTimestampMs - CONSERVATIVE_ANCHOR_OFFSET_MS).coerceAtLeast(0L) / 60_000L).toInt()
                val rawAddedAnchor = when {
                    match.anchorAddedMinute > 0 -> match.anchorAddedMinute
                    match.anchorMinute > 90 -> match.anchorMinute - 90
                    else -> 0
                }
                val baseMin = match.anchorMinute.coerceIn(46, 90)
                if (rawAddedAnchor > 0) {
                    val cap = maxOf(rawAddedAnchor.coerceAtMost(15), MAX_LOCAL_SECOND_HALF_ADDED)
                    val rawAdded = rawAddedAnchor + elapsedMin
                    val added = rawAdded.coerceIn(1, cap)
                    ClockDisplay(
                        minute = 90,
                        addedMinute = added,
                        label = "90+$added'",
                        progress = 90,
                        maxProgress = 90,
                        isTicking = rawAdded < cap
                    )
                } else {
                    val total = baseMin + elapsedMin
                    if (total <= 90) {
                        ClockDisplay(
                            minute = total,
                            addedMinute = 0,
                            label = "${total}'",
                            progress = total,
                            maxProgress = 90,
                            isTicking = true
                        )
                    } else {
                        val rawAdded = total - 90
                        val added = rawAdded.coerceIn(1, MAX_LOCAL_SECOND_HALF_ADDED)
                        ClockDisplay(
                            minute = 90,
                            addedMinute = added,
                            label = "90+$added'",
                            progress = 90,
                            maxProgress = 90,
                            isTicking = rawAdded < MAX_LOCAL_SECOND_HALF_ADDED
                        )
                    }
                }
            }
            MatchPeriod.EXTRA_TIME -> {
                val elapsedMin = ((nowMs - match.anchorTimestampMs - CONSERVATIVE_ANCHOR_OFFSET_MS).coerceAtLeast(0L) / 60_000L).toInt()
                val baseMin = match.anchorMinute.coerceIn(91, 120)
                if (match.anchorAddedMinute > 0) {
                    val baseBoundary = if (baseMin <= 105) 105 else 120
                    val cap = maxOf(match.anchorAddedMinute.coerceAtMost(6), MAX_LOCAL_EXTRA_TIME_ADDED)
                    val rawAdded = match.anchorAddedMinute + elapsedMin
                    val added = rawAdded.coerceIn(1, cap)
                    ClockDisplay(
                        minute = baseBoundary,
                        addedMinute = added,
                        label = "$baseBoundary+$added'",
                        progress = baseBoundary,
                        maxProgress = 120,
                        isTicking = rawAdded < cap
                    )
                } else {
                    val total = (baseMin + elapsedMin).coerceAtMost(120 + MAX_LOCAL_EXTRA_TIME_ADDED)
                    if (total <= 120) {
                        ClockDisplay(
                            minute = total,
                            addedMinute = 0,
                            label = "${total}'",
                            progress = total,
                            maxProgress = 120,
                            isTicking = true
                        )
                    } else {
                        val rawAdded = (baseMin + elapsedMin) - 120
                        val added = rawAdded.coerceIn(1, MAX_LOCAL_EXTRA_TIME_ADDED)
                        ClockDisplay(
                            minute = 120,
                            addedMinute = added,
                            label = "120+$added'",
                            progress = 120,
                            maxProgress = 120,
                            isTicking = rawAdded < MAX_LOCAL_EXTRA_TIME_ADDED
                        )
                    }
                }
            }
        }
    }

    fun formatMinuteLabel(
        minute: Int,
        addedMinute: Int,
        period: MatchPeriod,
        hasExplicitMinute: Boolean = true
    ): String {
        if (!hasExplicitMinute && minute <= 0 &&
            period != MatchPeriod.PRE_MATCH &&
            period != MatchPeriod.HALF_TIME &&
            period != MatchPeriod.PENALTIES &&
            period != MatchPeriod.FULL_TIME
        ) {
            return "LIVE"
        }
        return when (period) {
            MatchPeriod.PRE_MATCH -> "0'"
            MatchPeriod.HALF_TIME -> "HT"
            MatchPeriod.PENALTIES -> "RIG"
            MatchPeriod.FULL_TIME -> "FT"
            MatchPeriod.FIRST_HALF -> when {
                addedMinute > 0 -> "45+$addedMinute'"
                minute > 45 -> "45+${minute - 45}'"
                else -> "${minute.coerceAtLeast(1)}'"
            }
            MatchPeriod.SECOND_HALF -> when {
                addedMinute > 0 -> "90+$addedMinute'"
                minute > 90 -> "90+${minute - 90}'"
                else -> "${minute.coerceAtLeast(46)}'"
            }
            else -> if (addedMinute > 0) "$minute+$addedMinute'" else "${minute.coerceAtLeast(1)}'"
        }
    }
}
