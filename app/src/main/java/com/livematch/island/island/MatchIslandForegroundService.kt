package com.livematch.island.island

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
import androidx.core.content.ContextCompat
import com.livematch.island.AppPreferences
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.engine.MatchClock
import com.livematch.island.engine.MatchStateRepository
import com.livematch.island.model.MatchPeriod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MatchIslandForegroundService : Service() {

    companion object {
        const val ACTION_SYNC = "com.livematch.island.service.ACTION_SYNC"
        const val ACTION_STOP = "com.livematch.island.service.ACTION_STOP"
        const val EXTRA_FORCE_FLOAT = "extra_force_float"
        const val EXTRA_CRITICAL_EVENT = "extra_critical_event"
        const val EXTRA_FORCE_NOTIFY = "extra_force_notify"

        fun syncNow(
            context: Context,
            forceFloat: Boolean = false,
            isCriticalEvent: Boolean = true,
            forceNotify: Boolean = false
        ) {
            val appCtx = context.applicationContext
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
    private var syncJob: Job? = null
    private var isForegroundActive = false
    private var isScreenReceiverRegistered = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    // Resync pill minute immediately when screen turns on
                    performSync(forceFloat = false, isCriticalEvent = true, forceNotify = true)
                    scheduleNextMinuteTick()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(minuteTickRunnable)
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

    private val highlightResetRunnable = Runnable {
        val active = MatchStateRepository.getActiveMatch() ?: return@Runnable
        MatchStateRepository.clearGoalHighlight(active.id)
        performSync(forceFloat = false, isCriticalEvent = true, forceNotify = true)
    }

    private val fullTimeCleanupRunnable = Runnable {
        val now = System.currentTimeMillis()
        val expired = MatchStateRepository.cleanupExpiredFullTimeMatches(now)
        if (expired.isNotEmpty()) {
            val remaining = MatchStateRepository.getSnapshotMatches()
            if (remaining.isEmpty()) {
                stopIslandAndSelf()
            } else {
                performSync(forceFloat = false, isCriticalEvent = true, forceNotify = true)
                scheduleFullTimeCleanup()
            }
        } else {
            scheduleFullTimeCleanup()
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppPreferences.init(this)
        MatchStateRepository.init(this)
        notifier = MatchIslandNotifier(this)
        powerManager = getSystemService(PowerManager::class.java)
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundStarted()

        when (intent?.action) {
            ACTION_STOP -> {
                stopIslandAndSelf()
                return START_NOT_STICKY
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
        if (isScreenReceiverRegistered) {
            runCatching { unregisterReceiver(screenOnReceiver) }
            isScreenReceiverRegistered = false
        }
        syncJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureForegroundStarted() {
        if (isForegroundActive) return
        val placeholder = notifier.buildInstantForegroundPlaceholder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                MatchIslandNotifier.NOTIFICATION_ID,
                placeholder,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(MatchIslandNotifier.NOTIFICATION_ID, placeholder)
        }
        isForegroundActive = true
    }

    private fun registerScreenReceiver() {
        if (isScreenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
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

    private fun performSync(
        forceFloat: Boolean,
        isCriticalEvent: Boolean,
        forceNotify: Boolean
    ) {
        val now = System.currentTimeMillis()
        MatchStateRepository.cleanupExpiredFullTimeMatches(now)

        val allMatches = MatchStateRepository.getSnapshotMatches()
        val active = MatchStateRepository.getActiveMatch()
        if (active == null || allMatches.isEmpty()) {
            stopIslandAndSelf()
            return
        }

        // Zero-battery screen-off guard: never update for minute-only ticks while screen is off
        if (!isScreenInteractive() && !isCriticalEvent) {
            return
        }

        val highlightActive = active.isGoalHighlightActive(now)
        val effectiveFloat = forceFloat || highlightActive

        syncJob?.cancel()
        syncJob = serviceScope.launch {
            // Ensure crest colors are synced if newly fetched
            val homeCrest = TeamCrestRepository.getOrFetchCrest(applicationContext, active.homeTeam)
            val awayCrest = TeamCrestRepository.getOrFetchCrest(applicationContext, active.awayTeam)
            MatchStateRepository.updateTeamCrestColors(
                matchId = active.id,
                homeColorHex = homeCrest.dominantColorHex,
                awayColorHex = awayCrest.dominantColorHex
            )

            val refreshedActive = MatchStateRepository.getActiveMatch() ?: return@launch
            val count = MatchStateRepository.getSnapshotMatches().size
            val ts = System.currentTimeMillis()
            notifier.notifyIfChanged(
                match = refreshedActive,
                totalMatchCount = count,
                enableFloat = effectiveFloat && refreshedActive.isGoalHighlightActive(ts),
                force = forceNotify,
                nowMs = ts
            )

            scheduleHighlightResetIfNeeded(refreshedActive, ts)
            scheduleNextMinuteTick()
            scheduleFullTimeCleanup()
        }
    }

    private fun scheduleHighlightResetIfNeeded(match: com.livematch.island.model.LiveMatch, nowMs: Long) {
        handler.removeCallbacks(highlightResetRunnable)
        if (match.isGoalHighlightActive(nowMs)) {
            val remainingMs = (match.goalHighlightUntilMs - nowMs).coerceAtLeast(300L)
            handler.postDelayed(highlightResetRunnable, remainingMs)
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

    private fun scheduleFullTimeCleanup() {
        handler.removeCallbacks(fullTimeCleanupRunnable)
        val matches = MatchStateRepository.getSnapshotMatches()
        val now = System.currentTimeMillis()
        val earliestExpiryDelay = matches
            .filter { it.period == MatchPeriod.FULL_TIME && it.fullTimeReachedAtMs != null }
            .minOfOrNull { (it.fullTimeReachedAtMs!! + MatchStateRepository.FULL_TIME_RETENTION_MS) - now }

        if (earliestExpiryDelay != null) {
            handler.postDelayed(fullTimeCleanupRunnable, earliestExpiryDelay.coerceAtLeast(1000L))
        }
    }

    private fun stopIslandAndSelf() {
        handler.removeCallbacksAndMessages(null)
        notifier.cancelIslandNotification()
        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundActive = false
        }
        stopSelf()
    }
}
