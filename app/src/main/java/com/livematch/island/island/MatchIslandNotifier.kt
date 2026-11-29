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
import com.livematch.island.AppPreferences
import com.livematch.island.MainActivity
import com.livematch.island.R
import com.livematch.island.crests.CrestBitmapProcessor
import com.livematch.island.crests.LeagueLogoRepository
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.engine.ClockDisplay
import com.livematch.island.engine.MatchClock
import com.livematch.island.model.EventSide
import com.livematch.island.model.LiveMatch
import com.livematch.island.model.MatchEventType
import com.livematch.island.model.MatchPeriod
import com.livematch.island.model.PillEventAlert
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MatchIslandNotifier(context: Context) {

    companion object {
        private const val LEGACY_CHANNEL_ID = "livematch_hyperisland_live"
        const val CHANNEL_ID = "livematch_hyperisland_v2"
        const val NOTIFICATION_ID = 4109

        @Volatile
        private var lastStateKey: String = ""

        fun resetDeduplication() {
            lastStateKey = ""
        }

        fun formatCenterBadgeText(
            match: LiveMatch,
            activeAlert: PillEventAlert?,
            clock: ClockDisplay
        ): String {
            if (match.period == MatchPeriod.FULL_TIME) {
                return "FT"
            }
            if (match.period == MatchPeriod.HALF_TIME) {
                return if (activeAlert != null &&
                    activeAlert.type != MatchEventType.HALFTIME &&
                    !activeAlert.label.equals("HT", ignoreCase = true)
                ) {
                    "${activeAlert.label} • HT"
                } else {
                    "HT"
                }
            }
            if (activeAlert != null) {
                return if (activeAlert.type == MatchEventType.GOAL ||
                    activeAlert.type == MatchEventType.PENALTY_SCORED
                ) {
                    "⚽ ${activeAlert.label} ${clock.label}"
                } else if (activeAlert.label.equals(clock.label, ignoreCase = true)) {
                    clock.label
                } else {
                    "${activeAlert.label} • ${clock.label}"
                }
            }
            return clock.label
        }
    }

    private val appContext = context.applicationContext
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)
    private val transparentBlankIcon: Icon by lazy {
        Icon.createWithBitmap(
            Bitmap.createBitmap(
                CrestBitmapProcessor.ISLAND_ICON_SIZE_PX,
                CrestBitmapProcessor.ISLAND_ICON_SIZE_PX,
                Bitmap.Config.ARGB_8888
            )
        )
    }

    init {
        ensureChannel()
    }

    fun ensureChannel() {
        val nm = notificationManager ?: return
        runCatching {
            if (nm.getNotificationChannel(LEGACY_CHANNEL_ID) != null) {
                nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            }
        }
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return

        // IMPORTANCE_DEFAULT (come DynamicLyrics): niente banner heads-up esterno al gol
        val channel = NotificationChannel(
            CHANNEL_ID,
            "LiveMatch HyperIsland",
            NotificationManager.IMPORTANCE_DEFAULT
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
        enableFloat: Boolean = false,
        isKeyEvent: Boolean = false,
        allowNetworkFetch: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<Notification, String> = withContext(Dispatchers.IO) {
        val homeCrest = if (allowNetworkFetch) {
            TeamCrestRepository.getOrFetchCrest(appContext, match.homeTeam)
        } else {
            TeamCrestRepository.getBestAvailableCrestInstant(appContext, match.homeTeam)
        }
        val awayCrest = if (allowNetworkFetch) {
            TeamCrestRepository.getOrFetchCrest(appContext, match.awayTeam)
        } else {
            TeamCrestRepository.getBestAvailableCrestInstant(appContext, match.awayTeam)
        }
        val compLogo = if (allowNetworkFetch) {
            LeagueLogoRepository.getOrFetchLogo(
                context = appContext,
                leagueSlug = match.scoreboardLeagueSlug,
                competitionName = match.competitionName,
                logoUrl = match.competitionLogoUrl
            )
        } else {
            LeagueLogoRepository.getCachedLogoInstant(
                context = appContext,
                leagueSlug = match.scoreboardLeagueSlug,
                competitionName = match.competitionName
            )
        }
        buildNotificationPairWithCrests(
            match = match,
            homeCrestBitmap = homeCrest.bitmap,
            awayCrestBitmap = awayCrest.bitmap,
            compLogoBitmap = compLogo,
            totalMatchCount = totalMatchCount,
            enableFloat = enableFloat,
            nowMs = nowMs
        )
    }

    fun buildInstantForegroundNotification(
        match: LiveMatch?,
        totalMatchCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Notification {
        if (match == null) {
            return buildInstantForegroundPlaceholder()
        }
        val homeInstant = TeamCrestRepository.getBestAvailableCrestInstant(appContext, match.homeTeam).bitmap
        val awayInstant = TeamCrestRepository.getBestAvailableCrestInstant(appContext, match.awayTeam).bitmap
        val compLogo = LeagueLogoRepository.getCachedLogoInstant(
            context = appContext,
            leagueSlug = match.scoreboardLeagueSlug,
            competitionName = match.competitionName
        )
        return buildNotificationPairWithCrests(
            match = match,
            homeCrestBitmap = homeInstant,
            awayCrestBitmap = awayInstant,
            compLogoBitmap = compLogo,
            totalMatchCount = totalMatchCount,
            enableFloat = false,
            nowMs = nowMs
        ).first
    }

    private fun buildNotificationPairWithCrests(
        match: LiveMatch,
        homeCrestBitmap: Bitmap,
        awayCrestBitmap: Bitmap,
        compLogoBitmap: Bitmap?,
        totalMatchCount: Int,
        enableFloat: Boolean,
        nowMs: Long
    ): Pair<Notification, String> {
        val homeFocus96 = CrestBitmapProcessor.scaleForIslandIcon(homeCrestBitmap)
        val awayFocus96 = CrestBitmapProcessor.scaleForIslandIcon(awayCrestBitmap)
        val activeAlert = match.activeAlertAt(nowMs)
        val alertSideForSmallIsland = activeAlert?.side?.takeIf { it != EventSide.NEUTRAL }
        val smallCombined96 = CrestBitmapProcessor.buildDualSmallIslandBitmap(
            homeBitmap = homeFocus96,
            awayBitmap = awayFocus96,
            goalSide = alertSideForSmallIsland,
            highlightHex = activeAlert?.colorHex ?: match.homeColorHex
        )

        val rightFallback = AppPreferences.rightSideNoCrestFallback.value
        val pillMode = AppPreferences.pillDisplayMode.value
        val payload = MatchIslandPayloadBuilder.buildPayload(
            match = match,
            nowMs = nowMs,
            rightSideNoCrestFallback = rightFallback,
            enableFloat = enableFloat,
            totalMatchCount = totalMatchCount,
            pillDisplayMode = pillMode
        )

        AppPreferences.updateIslandJsonPreview(payload.jsonString)

        val notification = assembleNotification(
            match = match,
            homeCrest112 = homeCrestBitmap,
            awayCrest112 = awayCrestBitmap,
            compLogoBitmap = compLogoBitmap,
            homeFocus96 = homeFocus96,
            awayFocus96 = awayFocus96,
            smallCombined96 = smallCombined96,
            payload = payload,
            totalMatchCount = totalMatchCount,
            nowMs = nowMs
        )

        return notification to payload.dedupKey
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

        return Notification.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_football)
            .setContentTitle("LiveMatch Island")
            .setContentText("In ascolto di notifiche Diretta / Flashscore")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .build()
    }

    fun notifyInstantResetSync(
        match: LiveMatch?,
        totalMatchCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (match == null) {
            cancelIslandNotification()
            return
        }
        val homeInstant = TeamCrestRepository.getBestAvailableCrestInstant(appContext, match.homeTeam).bitmap
        val awayInstant = TeamCrestRepository.getBestAvailableCrestInstant(appContext, match.awayTeam).bitmap
        val compLogo = LeagueLogoRepository.getCachedLogoInstant(
            context = appContext,
            leagueSlug = match.scoreboardLeagueSlug,
            competitionName = match.competitionName
        )
        val (notification, dedupKey) = buildNotificationPairWithCrests(
            match = match,
            homeCrestBitmap = homeInstant,
            awayCrestBitmap = awayInstant,
            compLogoBitmap = compLogo,
            totalMatchCount = totalMatchCount,
            enableFloat = false,
            nowMs = nowMs
        )
        lastStateKey = dedupKey
        notificationManager?.notify(NOTIFICATION_ID, notification)
    }

    suspend fun notifyIfChanged(
        match: LiveMatch,
        totalMatchCount: Int,
        enableFloat: Boolean = false,
        isKeyEvent: Boolean = false,
        allowNetworkFetch: Boolean = false,
        force: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val (notification, dedupKey) = buildMatchNotification(
            match = match,
            totalMatchCount = totalMatchCount,
            enableFloat = enableFloat,
            isKeyEvent = isKeyEvent,
            allowNetworkFetch = allowNetworkFetch,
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
        homeCrest112: Bitmap,
        awayCrest112: Bitmap,
        compLogoBitmap: Bitmap?,
        homeFocus96: Bitmap,
        awayFocus96: Bitmap,
        smallCombined96: Bitmap,
        payload: IslandPayloadResult,
        totalMatchCount: Int,
        nowMs: Long
    ): Notification {
        ensureChannel()
        val clock = MatchClock.computeDisplay(match, nowMs)
        val activeAlert = match.activeAlertAt(nowMs)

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
        val liveDotFrames = IslandEventIcons.getLiveDotFrames()
        val compHeader = match.competitionHeaderText()
        val highlights = IslandMatchHighlightsFormatter.formatTeamHighlights(match)

        val rv = RemoteViews(appContext.packageName, R.layout.island_match_expanded).apply {
            setViewVisibility(
                R.id.btn_switch_match,
                if (totalMatchCount >= 2) View.VISIBLE else View.GONE
            )

            if (compHeader.isNotBlank()) {
                setViewVisibility(R.id.ll_competition_header, View.VISIBLE)
                if (compLogoBitmap != null && !compLogoBitmap.isRecycled) {
                    setImageViewBitmap(R.id.iv_competition_icon, compLogoBitmap)
                } else {
                    setImageViewResource(
                        R.id.iv_competition_icon,
                        CompetitionIconResolver.resolveDrawableRes(match.competitionName, match.scoreboardLeagueSlug)
                    )
                }
                setTextViewText(R.id.tv_competition_header, compHeader)
                val compTextColor = runCatching { Color.parseColor(match.competitionAccentHex) }
                    .getOrDefault(Color.parseColor("#FFE2E8F0"))
                setTextColor(R.id.tv_competition_header, compTextColor)
            } else {
                setViewVisibility(R.id.ll_competition_header, View.GONE)
            }

            setImageViewBitmap(R.id.iv_home_crest, homeCrest112)
            setImageViewBitmap(R.id.iv_away_crest, awayCrest112)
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

            setTextViewText(R.id.tv_match_teams, "${match.homeTeam} - ${match.awayTeam}")
            setTextViewText(R.id.tv_score, "${match.homeScore} - ${match.awayScore}")
            val scoreColor = if (activeAlert != null) {
                runCatching { Color.parseColor(activeAlert.colorHex) }
                    .getOrDefault(Color.parseColor("#FFFDE047"))
            } else {
                Color.WHITE
            }
            setTextColor(R.id.tv_score, scoreColor)

            val centerBadgeText = formatCenterBadgeText(match, activeAlert, clock)
            when {
                match.period == MatchPeriod.FULL_TIME -> {
                    setInt(R.id.ll_minute_badge, "setBackgroundResource", R.drawable.bg_island_badge_fulltime)
                    setViewVisibility(R.id.vf_live_dot, View.GONE)
                    setTextViewText(R.id.tv_minute_badge, centerBadgeText)
                    setTextColor(R.id.tv_minute_badge, Color.parseColor("#FFE2E8F0"))
                }
                activeAlert != null && (activeAlert.type == MatchEventType.GOAL || activeAlert.type == MatchEventType.PENALTY_SCORED) -> {
                    setInt(R.id.ll_minute_badge, "setBackgroundResource", R.drawable.bg_island_badge_goal)
                    setViewVisibility(R.id.vf_live_dot, View.GONE)
                    setTextViewText(R.id.tv_minute_badge, centerBadgeText)
                    setTextColor(R.id.tv_minute_badge, Color.parseColor("#FFFDE68A"))
                }
                activeAlert != null -> {
                    setInt(R.id.ll_minute_badge, "setBackgroundResource", R.drawable.bg_island_badge)
                    setViewVisibility(R.id.vf_live_dot, View.GONE)
                    setTextViewText(R.id.tv_minute_badge, centerBadgeText)
                    val badgeColor = runCatching { Color.parseColor(activeAlert.colorHex) }
                        .getOrDefault(Color.parseColor("#FF86EFAC"))
                    setTextColor(R.id.tv_minute_badge, badgeColor)
                }
                else -> {
                    setInt(R.id.ll_minute_badge, "setBackgroundResource", R.drawable.bg_island_badge)
                    if (clock.isTicking) {
                        setViewVisibility(R.id.vf_live_dot, View.VISIBLE)
                        setImageViewBitmap(R.id.iv_live_dot_0, liveDotFrames[0])
                        setImageViewBitmap(R.id.iv_live_dot_1, liveDotFrames[1])
                        setImageViewBitmap(R.id.iv_live_dot_2, liveDotFrames[2])
                        setImageViewBitmap(R.id.iv_live_dot_3, liveDotFrames[3])
                    } else {
                        setViewVisibility(R.id.vf_live_dot, View.GONE)
                    }
                    setTextViewText(R.id.tv_minute_badge, centerBadgeText)
                    setTextColor(R.id.tv_minute_badge, Color.parseColor("#FF86EFAC"))
                }
            }

            if (match.period == MatchPeriod.FULL_TIME) {
                setViewVisibility(R.id.pb_match_progress, View.GONE)
                setViewVisibility(R.id.pb_match_progress_fulltime, View.VISIBLE)
                setProgressBar(R.id.pb_match_progress_fulltime, clock.maxProgress, clock.progress, false)
            } else {
                setViewVisibility(R.id.pb_match_progress_fulltime, View.GONE)
                setViewVisibility(R.id.pb_match_progress, View.VISIBLE)
                setProgressBar(R.id.pb_match_progress, clock.maxProgress, clock.progress, false)
            }

            if (highlights.hasAnyHighlights) {
                setViewVisibility(R.id.ll_team_highlights, View.VISIBLE)
                setViewVisibility(R.id.ll_neutral_event, View.GONE)
                setTextViewText(R.id.tv_home_events, highlights.homeText)
                setTextViewText(R.id.tv_away_events, highlights.awayText)
            } else {
                setViewVisibility(R.id.ll_team_highlights, View.GONE)
                setViewVisibility(R.id.ll_neutral_event, View.VISIBLE)
                val neutralIconType = when {
                    match.period == MatchPeriod.HALF_TIME -> MatchEventType.HALFTIME
                    match.period == MatchPeriod.FULL_TIME -> MatchEventType.FULLTIME
                    else -> eventType
                }
                setImageViewResource(R.id.iv_event_icon, resolveEventIconResId(neutralIconType))
                setTextViewText(R.id.tv_last_event, match.latestEventSummary())
            }

            setOnClickPendingIntent(R.id.island_root, openAppPending)
            setOnClickPendingIntent(R.id.btn_switch_match, switchPending)
            setOnClickPendingIntent(R.id.btn_close_island, closePending)
        }

        // Spec HyperOS 3 (>= 88x88 px) + chiavi identiche tra miui.focus.pics e picInfo.pic
        val picsBundle = Bundle().apply {
            putParcelable(MatchIslandPayloadBuilder.PIC_HOME_KEY, Icon.createWithBitmap(homeFocus96))
            putParcelable(MatchIslandPayloadBuilder.PIC_AWAY_KEY, Icon.createWithBitmap(awayFocus96))
            putParcelable(MatchIslandPayloadBuilder.PIC_SMALL_KEY, Icon.createWithBitmap(smallCombined96))
            putParcelable(MatchIslandPayloadBuilder.PIC_BLANK_KEY, transparentBlankIcon)
        }

        // Struttura allineata a DynamicLyrics: miui.focus.param + miui.focus.param.custom + miui.focus.enableFloat + miui.focus.rv
        val focusExtras = Bundle().apply {
            putString(MatchIslandPayloadBuilder.EXTRA_FOCUS_PARAM, payload.jsonString)
            putString(MatchIslandPayloadBuilder.EXTRA_FOCUS_PARAM_CUSTOM, payload.customJsonString)
            putBoolean(MatchIslandPayloadBuilder.EXTRA_FOCUS_ENABLE_FLOAT, payload.enableFloat)
            putBundle(MatchIslandPayloadBuilder.EXTRA_FOCUS_PICS, picsBundle)
            putParcelable(MatchIslandPayloadBuilder.EXTRA_FOCUS_RV, rv)
            putParcelable(MatchIslandPayloadBuilder.EXTRA_FOCUS_RV_ISLAND_EXPAND, rv)
            putString("miui.focus.ticker", payload.ticker)
        }

        val accentInt = runCatching { Color.parseColor(payload.highlightColorHex) }
            .getOrDefault(Color.parseColor("#FF22C55E"))

        // Notification.Builder nativo (come DynamicLyrics): priorità su Timer/Musica su tutti i 13 alert
        return Notification.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_football)
            .setLargeIcon(homeFocus96)
            .setContentTitle("${match.homeTeam} ${match.homeScore} - ${match.awayScore} ${match.awayTeam}")
            .setContentText("${clock.label} • ${match.latestEventSummary()}")
            .setColor(accentInt)
            .setColorized(false)
            .setWhen(nowMs)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(!payload.enableFloat)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppPending)
            .addExtras(focusExtras)
            .build()
    }

    private fun resolveEventIconResId(eventType: MatchEventType): Int {
        return when (eventType) {
            MatchEventType.GOAL, MatchEventType.PENALTY_SCORED -> R.drawable.ic_event_goal
            MatchEventType.VAR_CHECK -> R.drawable.ic_event_var_check
            MatchEventType.VAR_DISALLOWED -> R.drawable.ic_event_var
            MatchEventType.PENALTY_AWARDED, MatchEventType.PENALTY_MISSED -> R.drawable.ic_event_penalty
            MatchEventType.VAR_PENALTY -> R.drawable.ic_event_var_penalty
            MatchEventType.YELLOW_CARD -> R.drawable.ic_event_yellow_card
            MatchEventType.RED_CARD, MatchEventType.DOUBLE_YELLOW -> R.drawable.ic_event_red_card
            MatchEventType.SUBSTITUTION -> R.drawable.ic_event_substitution
            MatchEventType.ADDED_TIME, MatchEventType.EXTRA_TIME, MatchEventType.PENALTIES -> R.drawable.ic_event_added_time
            MatchEventType.FULLTIME -> R.drawable.ic_event_fulltime
            MatchEventType.HALFTIME -> R.drawable.ic_event_halftime
            MatchEventType.KICKOFF, MatchEventType.SECOND_HALF -> R.drawable.ic_event_kickoff
            MatchEventType.SCORE_UPDATE -> R.drawable.ic_event_goal
        }
    }
}
