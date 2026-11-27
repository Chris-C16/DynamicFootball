package com.livematch.island.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.livematch.island.AppPreferences
import com.livematch.island.MainActivity
import com.livematch.island.R
import com.livematch.island.crests.CrestBitmapProcessor
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.engine.MatchClock
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MatchIslandNotifier(context: Context) {

    companion object {
        const val CHANNEL_ID = "livematch_hyperisland_live"
        const val NOTIFICATION_ID = 4109

        @Volatile
        private var lastStateKey: String = ""

        fun resetDeduplication() {
            lastStateKey = ""
        }
    }

    private val appContext = context.applicationContext
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)

    init {
        ensureChannel()
    }

    fun ensureChannel() {
        val nm = notificationManager ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "LiveMatch HyperIsland",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Tabellone partite in tempo reale nella pillola Xiaomi HyperIsland"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    suspend fun buildMatchNotification(
        match: LiveMatch,
        totalMatchCount: Int,
        enableFloat: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<Notification, String> = withContext(Dispatchers.IO) {
        val homeCrest = TeamCrestRepository.getOrFetchCrest(appContext, match.homeTeam)
        val awayCrest = TeamCrestRepository.getOrFetchCrest(appContext, match.awayTeam)

        val home96 = CrestBitmapProcessor.scaleForIslandIcon(homeCrest.bitmap)
        val away96 = CrestBitmapProcessor.scaleForIslandIcon(awayCrest.bitmap)
        val isGoalHighlight = match.isGoalHighlightActive(nowMs)
        val smallCombined96 = CrestBitmapProcessor.buildDualSmallIslandBitmap(
            homeBitmap = home96,
            awayBitmap = away96,
            goalSide = if (isGoalHighlight) match.goalHighlightSide else null,
            highlightHex = if (match.goalHighlightSide == EventSide.AWAY) match.awayColorHex else match.homeColorHex
        )

        val rightFallback = AppPreferences.rightSideNoCrestFallback.value
        val payload = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = nowMs,
            rightSideNoCrestFallback = rightFallback,
            enableFloat = enableFloat,
            totalMatchCount = totalMatchCount
        )

        AppPreferences.updateIslandJsonPreview(payload.jsonString)

        val notification = assembleNotification(
            match = match,
            homeCrest96 = home96,
            awayCrest96 = away96,
            smallCombined96 = smallCombined96,
            payload = payload,
            totalMatchCount = totalMatchCount,
            nowMs = nowMs
        )

        notification to payload.dedupKey
    }

    fun buildInstantForegroundPlaceholder(): Notification {
        ensureChannel()
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPending = PendingIntent.getActivity(
            appContext,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_football)
            .setContentTitle("LiveMatch Island")
            .setContentText("In ascolto di notifiche Diretta / Flashscore")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .build()
    }

    suspend fun notifyIfChanged(
        match: LiveMatch,
        totalMatchCount: Int,
        enableFloat: Boolean,
        force: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val (notification, dedupKey) = buildMatchNotification(
            match = match,
            totalMatchCount = totalMatchCount,
            enableFloat = enableFloat,
            nowMs = nowMs
        )
        if (!force && dedupKey == lastStateKey) {
            return false
        }
        lastStateKey = dedupKey
        notificationManager?.notify(NOTIFICATION_ID, notification)
        return true
    }

    fun cancelIslandNotification() {
        lastStateKey = ""
        notificationManager?.cancel(NOTIFICATION_ID)
    }

    private fun assembleNotification(
        match: LiveMatch,
        homeCrest96: Bitmap,
        awayCrest96: Bitmap,
        smallCombined96: Bitmap,
        payload: IslandPayloadResult,
        totalMatchCount: Int,
        nowMs: Long
    ): Notification {
        ensureChannel()
        val clock = MatchClock.computeDisplay(match, nowMs)
        val isGoalHighlight = match.isGoalHighlightActive(nowMs)

        val openAppIntent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openAppPending = PendingIntent.getActivity(
            appContext,
            101,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val switchIntent = Intent(appContext, MatchActionReceiver::class.java).apply {
            action = MatchActionReceiver.ACTION_SWITCH_MATCH
        }
        val switchPending = PendingIntent.getBroadcast(
            appContext,
            102,
            switchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val closeIntent = Intent(appContext, MatchActionReceiver::class.java).apply {
            action = MatchActionReceiver.ACTION_CLOSE_MATCH
            putExtra(MatchActionReceiver.EXTRA_MATCH_ID, match.id)
        }
        val closePending = PendingIntent.getBroadcast(
            appContext,
            103,
            closeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val latestEvent = match.latestEvent()
        val eventType = latestEvent?.type ?: MatchEventType.SCORE_UPDATE
        val eventFrames = IslandEventIcons.getEventFrames6(eventType, isGoalHighlight)
        val liveDotFrames = IslandEventIcons.getLiveDotFrames()
        val compHeader = match.competitionHeaderText()

        val rv = RemoteViews(appContext.packageName, R.layout.island_match_expanded).apply {
            // Competition Header
            if (compHeader.isNotBlank()) {
                setViewVisibility(R.id.ll_competition_header, View.VISIBLE)
                setImageViewBitmap(
                    R.id.iv_competition_icon,
                    IslandEventIcons.getCompetitionIcon(match.competitionAccentHex)
                )
                setTextViewText(R.id.tv_competition_header, compHeader)
                val compTextColor = runCatching { Color.parseColor(match.competitionAccentHex) }
                    .getOrDefault(Color.parseColor("#FFE2E8F0"))
                setTextColor(R.id.tv_competition_header, compTextColor)
            } else {
                setViewVisibility(R.id.ll_competition_header, View.GONE)
            }

            // Goal Alert Banner (only visible during 6s Goal Highlight)
            if (isGoalHighlight) {
                setViewVisibility(R.id.ll_goal_banner, View.VISIBLE)
                val goalBallFrames = IslandEventIcons.getGoalBallFrames()
                setImageViewBitmap(R.id.iv_goal_ball_0, goalBallFrames[0])
                setImageViewBitmap(R.id.iv_goal_ball_1, goalBallFrames[1])
                setImageViewBitmap(R.id.iv_goal_ball_2, goalBallFrames[2])
                setImageViewBitmap(R.id.iv_goal_ball_3, goalBallFrames[3])
                val scorerText = latestEvent?.description?.takeIf { it.isNotBlank() } ?: "Rete!"
                setTextViewText(R.id.tv_goal_banner, "GOL! ${clock.label} • $scorerText")
            } else {
                setViewVisibility(R.id.ll_goal_banner, View.GONE)
            }

            // Team Crests + Codes + Standings Rank
            setImageViewBitmap(R.id.iv_home_crest, homeCrest96)
            setImageViewBitmap(R.id.iv_away_crest, awayCrest96)
            setTextViewText(R.id.tv_home_code, match.homeCode)
            setTextViewText(R.id.tv_away_code, match.awayCode)

            if (!match.isKnockout && match.homeRank != null) {
                setViewVisibility(R.id.tv_home_rank, View.VISIBLE)
                setTextViewText(R.id.tv_home_rank, "${match.homeRank}°")
            } else {
                setViewVisibility(R.id.tv_home_rank, View.GONE)
            }

            if (!match.isKnockout && match.awayRank != null) {
                setViewVisibility(R.id.tv_away_rank, View.VISIBLE)
                setTextViewText(R.id.tv_away_rank, "${match.awayRank}°")
            } else {
                setViewVisibility(R.id.tv_away_rank, View.GONE)
            }

            // Scoreboard + Highlight Color
            setTextViewText(R.id.tv_match_teams, "${match.homeTeam} - ${match.awayTeam}")
            setTextViewText(R.id.tv_score, "${match.homeScore} - ${match.awayScore}")
            val scoreColor = if (isGoalHighlight) {
                runCatching { Color.parseColor(payload.highlightColorHex) }
                    .getOrDefault(Color.parseColor("#FFFDE047"))
            } else {
                Color.WHITE
            }
            setTextColor(R.id.tv_score, scoreColor)

            // Live Pulsing Dot ViewFlipper + Minute Badge
            if (clock.isTicking) {
                setViewVisibility(R.id.vf_live_dot, View.VISIBLE)
                setImageViewBitmap(R.id.iv_live_dot_0, liveDotFrames[0])
                setImageViewBitmap(R.id.iv_live_dot_1, liveDotFrames[1])
                setImageViewBitmap(R.id.iv_live_dot_2, liveDotFrames[2])
                setImageViewBitmap(R.id.iv_live_dot_3, liveDotFrames[3])
            } else {
                setViewVisibility(R.id.vf_live_dot, View.GONE)
            }
            setTextViewText(
                R.id.tv_minute_badge,
                if (isGoalHighlight) "GOL! ${clock.label}" else clock.label
            )

            setProgressBar(R.id.pb_match_progress, clock.maxProgress, clock.progress, false)

            // Event Icon ViewFlipper (6 frames) + Clean Event Text
            setImageViewBitmap(R.id.iv_event_frame_0, eventFrames[0])
            setImageViewBitmap(R.id.iv_event_frame_1, eventFrames[1])
            setImageViewBitmap(R.id.iv_event_frame_2, eventFrames[2])
            setImageViewBitmap(R.id.iv_event_frame_3, eventFrames[3])
            setImageViewBitmap(R.id.iv_event_frame_4, eventFrames[4])
            setImageViewBitmap(R.id.iv_event_frame_5, eventFrames[5])
            setTextViewText(R.id.tv_last_event, match.latestEventSummary())

            setViewVisibility(
                R.id.btn_switch_match,
                if (totalMatchCount >= 2) View.VISIBLE else View.GONE
            )
            setOnClickPendingIntent(R.id.island_root, openAppPending)
            setOnClickPendingIntent(R.id.btn_switch_match, switchPending)
            setOnClickPendingIntent(R.id.btn_close_island, closePending)
        }

        val picsBundle = Bundle().apply {
            putParcelable(MatchIslandPayloadBuilder.PIC_HOME_KEY, Icon.createWithBitmap(homeCrest96))
            putParcelable(MatchIslandPayloadBuilder.PIC_AWAY_KEY, Icon.createWithBitmap(awayCrest96))
            putParcelable(MatchIslandPayloadBuilder.PIC_SMALL_KEY, Icon.createWithBitmap(smallCombined96))
        }

        val focusExtras = Bundle().apply {
            putString(MatchIslandPayloadBuilder.EXTRA_FOCUS_PARAM, payload.jsonString)
            putBundle(MatchIslandPayloadBuilder.EXTRA_FOCUS_PICS, picsBundle)
            putParcelable(MatchIslandPayloadBuilder.EXTRA_FOCUS_RV, rv)
            putString("miui.focus.ticker", payload.ticker)
        }

        val shouldFloat = payload.isFirstFloat
        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_football)
            .setContentTitle("${match.homeTeam} ${match.homeScore} - ${match.awayScore} ${match.awayTeam}")
            .setContentText("${clock.label} • ${match.latestEventSummary()}")
            .setCustomContentView(rv)
            .setCustomBigContentView(rv)
            .setContentIntent(openAppPending)
            .setOngoing(true)
            .setOnlyAlertOnce(!shouldFloat)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(if (shouldFloat) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .addExtras(focusExtras)

        return builder.build()
    }
}
