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

    fun computeDisplay(match: LiveMatch, nowMs: Long): ClockDisplay {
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
                val elapsedMin = ((nowMs - match.anchorTimestampMs).coerceAtLeast(0L) / 60_000L).toInt()
                val baseMin = match.anchorMinute.coerceIn(1, 45)
                if (match.anchorAddedMinute > 0) {
                    val added = (match.anchorAddedMinute + elapsedMin).coerceIn(1, 15)
                    ClockDisplay(
                        minute = 45,
                        addedMinute = added,
                        label = "45+$added'",
                        progress = 45,
                        maxProgress = 90,
                        isTicking = true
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
                        val added = (total - 45).coerceIn(1, 12)
                        ClockDisplay(
                            minute = 45,
                            addedMinute = added,
                            label = "45+$added'",
                            progress = 45,
                            maxProgress = 90,
                            isTicking = true
                        )
                    }
                }
            }
            MatchPeriod.SECOND_HALF -> {
                val elapsedMin = ((nowMs - match.anchorTimestampMs).coerceAtLeast(0L) / 60_000L).toInt()
                val baseMin = match.anchorMinute.coerceIn(46, 90)
                if (match.anchorAddedMinute > 0) {
                    val added = (match.anchorAddedMinute + elapsedMin).coerceIn(1, 15)
                    ClockDisplay(
                        minute = 90,
                        addedMinute = added,
                        label = "90+$added'",
                        progress = 90,
                        maxProgress = 90,
                        isTicking = true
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
                        val added = (total - 90).coerceIn(1, 15)
                        ClockDisplay(
                            minute = 90,
                            addedMinute = added,
                            label = "90+$added'",
                            progress = 90,
                            maxProgress = 90,
                            isTicking = true
                        )
                    }
                }
            }
            MatchPeriod.EXTRA_TIME -> {
                val elapsedMin = ((nowMs - match.anchorTimestampMs).coerceAtLeast(0L) / 60_000L).toInt()
                val baseMin = match.anchorMinute.coerceIn(91, 120)
                if (match.anchorAddedMinute > 0) {
                    val baseBoundary = if (baseMin <= 105) 105 else 120
                    val added = (match.anchorAddedMinute + elapsedMin).coerceIn(1, 10)
                    ClockDisplay(
                        minute = baseBoundary,
                        addedMinute = added,
                        label = "$baseBoundary+$added'",
                        progress = baseBoundary,
                        maxProgress = 120,
                        isTicking = true
                    )
                } else {
                    val total = (baseMin + elapsedMin).coerceAtMost(125)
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
                        val added = (total - 120).coerceIn(1, 10)
                        ClockDisplay(
                            minute = 120,
                            addedMinute = added,
                            label = "120+$added'",
                            progress = 120,
                            maxProgress = 120,
                            isTicking = true
                        )
                    }
                }
            }
        }
    }

    fun formatMinuteLabel(minute: Int, addedMinute: Int, period: MatchPeriod): String {
        return when (period) {
            MatchPeriod.PRE_MATCH -> "0'"
            MatchPeriod.HALF_TIME -> "HT"
            MatchPeriod.PENALTIES -> "RIG"
            MatchPeriod.FULL_TIME -> "FT"
            else -> if (addedMinute > 0) "$minute+$addedMinute'" else "${minute.coerceAtLeast(1)}'"
        }
    }
}
