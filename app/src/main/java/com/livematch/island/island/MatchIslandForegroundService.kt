package com.livematch.island.island

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.livematch.island.AppPreferences
import com.livematch.island.crests.CompetitionLogoRepository
import com.livematch.island.crests.LiveScoreboardClient
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.engine.MatchClock
import com.livematch.island.engine.MatchStateRepository
import com.livematch.island.model.MatchPeriod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class MatchIslandForegroundService : Service() {

    companion object {
        const val ACTION_SYNC = "com.livematch.island.service.ACTION_SYNC"
        const val ACTION_STOP = "com.livematch.island.service.ACTION_STOP"
        const val ACTION_CLEANUP = "com.livematch.island.service.ACTION_CLEANUP"
        const val ACTION_SYNC_SCOREBOARD = "com.livematch.island.service.ACTION_SYNC_SCOREBOARD"
        const val EXTRA_FORCE_FLOAT = "extra_force_float"
        const val EXTRA_CRITICAL_EVENT = "extra_critical_event"
        const val EXTRA_FORCE_NOTIFY = "extra_force_notify"
        private const val CLEANUP_ALARM_REQUEST_CODE = 4201
        private const val SCOREBOARD_ALARM_REQUEST_CODE = 4202
        private const val SCOREBOARD_SCREEN_ON_INTERVAL_MS = 35_000L
        private const val SCOREBOARD_CRITICAL_SCREEN_OFF_INTERVAL_MS = 60_000L

        fun syncNow(
            context: Context,
            forceFloat: Boolean = false,
            isCriticalEvent: Boolean = true,
            forceNotify: Boolean = false
        ) {
            val appCtx = context.applicationContext
            val now = System.currentTimeMillis()
            MatchStateRepository.cleanupExpiredMatches(now)
            val matches = MatchStateRepository.getSnapshotMatches()
            if (matches.isEmpty()) {
                val stopIntent = Intent(appCtx, MatchIslandForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                runCatching { appCtx.startService(stopIntent) }
                return
            }

            val intent = Intent(appCtx, MatchIslandForegroundService::class.java).apply {
                action = ACTION_SYNC
                putExtra(EXTRA_FORCE_FLOAT, forceFloat)
                putExtra(EXTRA_CRITICAL_EVENT, isCriticalEvent)
                putExtra(EXTRA_FORCE_NOTIFY, forceNotify)
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Throwable) {
                runCatching { appCtx.startService(intent) }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var notifier: MatchIslandNotifier
    private var powerManager: PowerManager? = null
    private var alarmManager: AlarmManager? = null
    private var syncJob: Job? = null
    private var crestFetchJob: Job? = null
    private var scoreboardSyncJob: Job? = null
    private var isForegroundActive = false
    private var isScreenReceiverRegistered = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    performSync(forceFloat = false, isCriticalEvent = true, forceNotify = true)
                    scheduleNextMinuteTick()
                    if (hasTrackedScoreboardMatches()) {
                        triggerScoreboardSyncNow()
                    }
                    scheduleNextScoreboardSync()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(minuteTickRunnable)
                    scheduleNextScoreboardSync()
                }
            }
        }
    }

    private val minuteTickRunnable = object : Runnable {
        override fun run() {
            if (!isScreenInteractive()) return
            performSync(forceFloat = false, isCriticalEvent = false, forceNotify = false)
            scheduleNextMinuteTick()
        }
    }

    private val scoreboardSyncRunnable = object : Runnable {
        override fun run() {
            triggerScoreboardSyncNow()
        }
    }

    private val highlightResetRunnable = Runnable {
        val now = System.currentTimeMillis()
        val expired = MatchStateRepository.expireAlertsIfNeeded(now)
        val active = MatchStateRepository.getActiveMatch()
        if (active != null && (expired || active.activeAlertAt(now) == null)) {
            syncJob?.cancel()
            notifier.notifyInstantResetSync(
                match = active,
                totalMatchCount = MatchStateRepository.getSnapshotMatches().size,
                nowMs = now
            )
        }
        performSync(forceFloat = false, isCriticalEvent = false, forceNotify = true)
    }

    private val alertWatchRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val expired = MatchStateRepository.expireAlertsIfNeeded(now)
            val active = MatchStateRepository.getActiveMatch()
            val stillActive = active?.activeAlertAt(now)
            if (expired) {
                syncJob?.cancel()
                notifier.notifyInstantResetSync(
                    match = active,
                    totalMatchCount = MatchStateRepository.getSnapshotMatches().size,
                    nowMs = now
                )
                performSync(forceFloat = false, isCriticalEvent = false, forceNotify = true)
            }
            if (stillActive != null) {
                handler.postDelayed(this, 1000L)
            }
        }
    }

    private val cleanupRunnable = Runnable {
        runCleanupCheck()
    }

    override fun onCreate() {
        super.onCreate()
        AppPreferences.init(this)
        MatchStateRepository.init(this)
        notifier = MatchIslandNotifier(this)
        powerManager = getSystemService(PowerManager::class.java)
        alarmManager = getSystemService(AlarmManager::class.java)
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundStarted()

        when (intent?.action) {
            ACTION_STOP -> {
                stopIslandAndSelf()
                return START_NOT_STICKY
            }
            ACTION_CLEANUP -> {
                runCleanupCheck()
                return if (MatchStateRepository.getSnapshotMatches().isEmpty()) START_NOT_STICKY else START_STICKY
            }
            ACTION_SYNC_SCOREBOARD -> {
                triggerScoreboardSyncNow()
                return if (MatchStateRepository.getSnapshotMatches().isEmpty()) START_NOT_STICKY else START_STICKY
            }
            else -> {
                val forceFloat = intent?.getBooleanExtra(EXTRA_FORCE_FLOAT, false) ?: false
                val isCritical = intent?.getBooleanExtra(EXTRA_CRITICAL_EVENT, true) ?: true
                val forceNotify = intent?.getBooleanExtra(EXTRA_FORCE_NOTIFY, false) ?: false
                performSync(
                    forceFloat = forceFloat,
                    isCriticalEvent = isCritical,
                    forceNotify = forceNotify
                )
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        cancelCleanupAlarm()
        cancelScoreboardAlarm()
        if (isScreenReceiverRegistered) {
            runCatching { unregisterReceiver(screenOnReceiver) }
            isScreenReceiverRegistered = false
        }
        syncJob?.cancel()
        crestFetchJob?.cancel()
        scoreboardSyncJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureForegroundStarted() {
        if (isForegroundActive) return
        val active = MatchStateRepository.getActiveMatch()
        val count = MatchStateRepository.getSnapshotMatches().size
        val initialNotif = notifier.buildInstantForegroundNotification(active, count)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                MatchIslandNotifier.NOTIFICATION_ID,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(MatchIslandNotifier.NOTIFICATION_ID, initialNotif)
        }
        isForegroundActive = true
    }

    private fun registerScreenReceiver() {
        if (isScreenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOnReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenOnReceiver, filter)
        }
        isScreenReceiverRegistered = true
    }

    private fun isScreenInteractive(): Boolean {
        return try {
            powerManager?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }
    }

    private fun runCleanupCheck() {
        val now = System.currentTimeMillis()
        val expired = MatchStateRepository.cleanupExpiredMatches(now)
        val remaining = MatchStateRepository.getSnapshotMatches()
        if (remaining.isEmpty()) {
            stopIslandAndSelf()
            return
        }
        if (expired.isNotEmpty()) {
            performSync(forceFloat = false, isCriticalEvent = true, forceNotify = true)
        } else {
            scheduleNextCleanup(now)
        }
    }

    private fun performSync(
        forceFloat: Boolean,
        isCriticalEvent: Boolean,
        forceNotify: Boolean
    ) {
        val now = System.currentTimeMillis()
        MatchStateRepository.expireAlertsIfNeeded(now)
        MatchStateRepository.cleanupExpiredMatches(now)

        val allMatches = MatchStateRepository.getSnapshotMatches()
        val active = MatchStateRepository.getActiveMatch()
        if (active == null || allMatches.isEmpty()) {
            stopIslandAndSelf()
            return
        }

        if (!isScreenInteractive() && !isCriticalEvent && !forceNotify) {
            scheduleNextCleanup(now)
            return
        }

        syncJob?.cancel()
        syncJob = serviceScope.launch {
            val instantHome = TeamCrestRepository.getBestAvailableCrestInstant(applicationContext, active.homeTeam)
            val instantAway = TeamCrestRepository.getBestAvailableCrestInstant(applicationContext, active.awayTeam)
            MatchStateRepository.updateTeamCrestColors(
                matchId = active.id,
                homeColorHex = instantHome.dominantColorHex,
                awayColorHex = instantAway.dominantColorHex
            )

            val refreshedActive = MatchStateRepository.getActiveMatch() ?: return@launch
            val count = MatchStateRepository.getSnapshotMatches().size
            val ts = System.currentTimeMillis()
            val activeAlert = refreshedActive.activeAlertAt(ts)
            notifier.notifyIfChanged(
                match = refreshedActive,
                totalMatchCount = count,
                enableFloat = false,
                isKeyEvent = isCriticalEvent || activeAlert != null,
                allowNetworkFetch = false,
                force = forceNotify || activeAlert != null || forceFloat,
                nowMs = ts
            )

            scheduleHighlightResetIfNeeded(refreshedActive, ts)
            scheduleNextMinuteTick()
            scheduleNextCleanup(ts)
            scheduleNextScoreboardSync(ts)

            val homeReady = TeamCrestRepository.isCrestResolvedOrNegativeCached(applicationContext, refreshedActive.homeTeam)
            val awayReady = TeamCrestRepository.isCrestResolvedOrNegativeCached(applicationContext, refreshedActive.awayTeam)
            val compLogoReady = CompetitionLogoRepository.isLogoResolvedOrNegativeCached(
                context = applicationContext,
                leagueSlug = refreshedActive.scoreboardLeagueSlug,
                competitionName = refreshedActive.competitionName
            )
            if (!homeReady || !awayReady || !compLogoReady) {
                val targetMatchId = refreshedActive.id
                val targetHomeTeam = refreshedActive.homeTeam
                val targetAwayTeam = refreshedActive.awayTeam
                val targetLeagueSlug = refreshedActive.scoreboardLeagueSlug
                val targetCompName = refreshedActive.competitionName
                val targetCompLogoUrl = refreshedActive.competitionLogoUrl
                crestFetchJob?.cancel()
                crestFetchJob = serviceScope.launch(Dispatchers.IO) {
                    val (hc, ac, compBmp) = coroutineScope {
                        val hDef = async { TeamCrestRepository.getOrFetchCrest(applicationContext, targetHomeTeam) }
                        val aDef = async { TeamCrestRepository.getOrFetchCrest(applicationContext, targetAwayTeam) }
                        val cDef = async {
                            if (targetCompName.isNotBlank() || !targetLeagueSlug.isNullOrBlank()) {
                                CompetitionLogoRepository.getOrFetchLogo(
                                    context = applicationContext,
                                    leagueSlug = targetLeagueSlug,
                                    competitionName = targetCompName,
                                    preferredLogoUrl = targetCompLogoUrl
                                )
                            } else {
                                null
                            }
                        }
                        Triple(hDef.await(), aDef.await(), cDef.await())
                    }
                    MatchStateRepository.updateTeamCrestColors(
                        matchId = targetMatchId,
                        homeColorHex = hc.dominantColorHex,
                        awayColorHex = ac.dominantColorHex
                    )
                    if (!hc.isFallbackShield || !ac.isFallbackShield || compBmp != null) {
                        val nowPost = System.currentTimeMillis()
                        MatchStateRepository.expireAlertsIfNeeded(nowPost)
                        val currentActive = MatchStateRepository.getActiveMatch()
                        if (currentActive?.id == targetMatchId) {
                            val currentCount = MatchStateRepository.getSnapshotMatches().size
                            notifier.notifyIfChanged(
                                match = currentActive,
                                totalMatchCount = currentCount,
                                enableFloat = false,
                                isKeyEvent = false,
                                allowNetworkFetch = false,
                                force = true,
                                nowMs = nowPost
                            )
                        }
                    }
                }
            }
        }
    }

    private fun scheduleHighlightResetIfNeeded(match: com.livematch.island.model.LiveMatch, nowMs: Long) {
        handler.removeCallbacks(highlightResetRunnable)
        handler.removeCallbacks(alertWatchRunnable)
        val alert = match.activeAlertAt(nowMs)
        if (alert != null) {
            val remainingMs = (alert.expiresAtMs - nowMs + 50L).coerceAtLeast(250L)
            handler.postDelayed(highlightResetRunnable, remainingMs)
            handler.postDelayed(alertWatchRunnable, 1000L)
        }
    }

    private fun scheduleNextMinuteTick() {
        handler.removeCallbacks(minuteTickRunnable)
        if (!isScreenInteractive()) return
        val active = MatchStateRepository.getActiveMatch() ?: return
        val now = System.currentTimeMillis()
        val clock = MatchClock.computeDisplay(active, now)
        if (!clock.isTicking) return

        val elapsedIntoMinute = ((now - active.anchorTimestampMs).coerceAtLeast(0L)) % 60_000L
        val delayMs = (60_000L - elapsedIntoMinute + 150L).coerceIn(1000L, 61_000L)
        handler.postDelayed(minuteTickRunnable, delayMs)
    }

    private fun scheduleNextCleanup(nowMs: Long = System.currentTimeMillis()) {
        handler.removeCallbacks(cleanupRunnable)
        cancelCleanupAlarm()

        val nextTargetMs = MatchStateRepository.nextCleanupTimestampMs(nowMs) ?: return
        val delayMs = (nextTargetMs - nowMs).coerceAtLeast(1000L)

        handler.postDelayed(cleanupRunnable, delayMs)

        // Allarme Doze-safe (funziona anche a schermo spento in background su HyperOS/Android 16)
        val triggerElapsedMs = SystemClock.elapsedRealtime() + delayMs
        runCatching {
            alarmManager?.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerElapsedMs,
                buildCleanupAlarmIntent()
            )
        }
    }

    private fun buildCleanupAlarmIntent(): PendingIntent {
        val intent = Intent(this, MatchIslandForegroundService::class.java).apply {
            action = ACTION_CLEANUP
        }
        return PendingIntent.getForegroundService(
            this,
            CLEANUP_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelCleanupAlarm() {
        val intent = Intent(this, MatchIslandForegroundService::class.java).apply {
            action = ACTION_CLEANUP
        }
        val existing = PendingIntent.getForegroundService(
            this,
            CLEANUP_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            runCatching { alarmManager?.cancel(existing) }
            runCatching { existing.cancel() }
        }
    }

    private fun stopIslandAndSelf() {
        handler.removeCallbacksAndMessages(null)
        cancelCleanupAlarm()
        cancelScoreboardAlarm()
        scoreboardSyncJob?.cancel()
        notifier.cancelIslandNotification()
        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundActive = false
        }
        stopSelf()
    }

    private fun trackedScoreboardMatches() = MatchStateRepository.getSnapshotMatches().filter {
        !it.isDemo &&
            !it.scoreboardEventId.isNullOrBlank() &&
            !it.scoreboardLeagueSlug.isNullOrBlank() &&
            it.period != MatchPeriod.FULL_TIME
    }

    private fun hasTrackedScoreboardMatches(): Boolean = trackedScoreboardMatches().isNotEmpty()

    private fun isNearHalfOrFullTimeForScreenOff(nowMs: Long): Boolean {
        return trackedScoreboardMatches().any { m ->
            val clock = MatchClock.computeDisplay(m, nowMs)
            (m.period == MatchPeriod.FIRST_HALF && clock.minute >= 44) ||
                ((m.period == MatchPeriod.SECOND_HALF || m.period == MatchPeriod.EXTRA_TIME) && clock.minute >= 89)
        }
    }

    private fun triggerScoreboardSyncNow() {
        val tracked = trackedScoreboardMatches()
        if (tracked.isEmpty()) {
            scheduleNextScoreboardSync()
            return
        }
        val interactive = isScreenInteractive()
        val nowCheck = System.currentTimeMillis()
        if (!interactive && !isNearHalfOrFullTimeForScreenOff(nowCheck)) {
            scheduleNextScoreboardSync(nowCheck)
            return
        }

        scoreboardSyncJob?.cancel()
        scoreboardSyncJob = serviceScope.launch(Dispatchers.IO) {
            val highlightDurationMs = AppPreferences.goalHighlightSeconds.value * 1000L
            var anyChanged = false
            var anyCritical = false
            val fetchedAt = System.currentTimeMillis()

            val updates = coroutineScope {
                tracked.map { match ->
                    async {
                        val candidate = LiveScoreboardClient.fetchMatchStatusByEvent(
                            context = applicationContext,
                            leagueSlug = match.scoreboardLeagueSlug!!,
                            eventId = match.scoreboardEventId!!
                        )
                        match.id to candidate
                    }
                }.awaitAll()
            }

            for ((matchId, candidate) in updates) {
                if (candidate == null) continue
                if (!candidate.competitionLogoUrl.isNullOrBlank()) {
                    CompetitionLogoRepository.getOrFetchLogo(
                        context = applicationContext,
                        leagueSlug = candidate.leagueCode,
                        competitionName = candidate.competitionName,
                        preferredLogoUrl = candidate.competitionLogoUrl
                    )
                }
                val res = MatchStateRepository.applyScoreboardSyncUpdate(
                    matchId = matchId,
                    candidate = candidate,
                    goalHighlightDurationMs = highlightDurationMs,
                    nowMs = fetchedAt
                )
                if (res != null && res.changed) {
                    anyChanged = true
                    if (res.isCriticalEvent || res.goalHighlightTriggered) {
                        anyCritical = true
                    }
                }
            }

            if (anyChanged) {
                val postTs = System.currentTimeMillis()
                val active = MatchStateRepository.getActiveMatch()
                val totalCount = MatchStateRepository.getSnapshotMatches().size
                if (active != null) {
                    notifier.notifyIfChanged(
                        match = active,
                        totalMatchCount = totalCount,
                        enableFloat = false,
                        isKeyEvent = anyCritical || active.activeAlertAt(postTs) != null,
                        allowNetworkFetch = false,
                        force = anyCritical || active.activeAlertAt(postTs) != null,
                        nowMs = postTs
                    )
                }
                handler.post {
                    MatchStateRepository.getActiveMatch()?.let { act ->
                        scheduleHighlightResetIfNeeded(act, System.currentTimeMillis())
                    }
                    scheduleNextMinuteTick()
                    scheduleNextCleanup(System.currentTimeMillis())
                    scheduleNextScoreboardSync(System.currentTimeMillis())
                }
            } else {
                handler.post { scheduleNextScoreboardSync(System.currentTimeMillis()) }
            }
        }
    }

    private fun scheduleNextScoreboardSync(nowMs: Long = System.currentTimeMillis()) {
        handler.removeCallbacks(scoreboardSyncRunnable)
        cancelScoreboardAlarm()

        // Match aggiunti solo via Diretta (scoreboardEventId == null) -> zero polling di rete
        if (!hasTrackedScoreboardMatches()) return

        if (isScreenInteractive()) {
            handler.postDelayed(scoreboardSyncRunnable, SCOREBOARD_SCREEN_ON_INTERVAL_MS)
        } else if (isNearHalfOrFullTimeForScreenOff(nowMs)) {
            handler.postDelayed(scoreboardSyncRunnable, SCOREBOARD_CRITICAL_SCREEN_OFF_INTERVAL_MS)
            val triggerElapsedMs = SystemClock.elapsedRealtime() + SCOREBOARD_CRITICAL_SCREEN_OFF_INTERVAL_MS
            runCatching {
                alarmManager?.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerElapsedMs,
                    buildScoreboardAlarmIntent()
                )
            }
        }
    }

    private fun buildScoreboardAlarmIntent(): PendingIntent {
        val intent = Intent(this, MatchIslandForegroundService::class.java).apply {
            action = ACTION_SYNC_SCOREBOARD
        }
        return PendingIntent.getForegroundService(
            this,
            SCOREBOARD_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelScoreboardAlarm() {
        val intent = Intent(this, MatchIslandForegroundService::class.java).apply {
            action = ACTION_SYNC_SCOREBOARD
        }
        val existing = PendingIntent.getForegroundService(
            this,
            SCOREBOARD_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            runCatching { alarmManager?.cancel(existing) }
            runCatching { existing.cancel() }
        }
    }
}
