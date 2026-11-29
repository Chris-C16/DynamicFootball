package com.livematch.island.engine

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.livematch.island.AppPreferences
import com.livematch.island.crests.MatchAutoEnricher
import com.livematch.island.crests.TeamCrestRepository
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.model.RawNotificationLogEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class DirettaListenerService : NotificationListenerService() {

    companion object {
        private const val HARD_REBIND_COOLDOWN_MS = 2500L
        private const val STALE_ACTIVE_NOTIFICATION_AGE_MS = 2L * 60L * 60L * 1000L

        @Volatile
        private var instance: DirettaListenerService? = null

        @Volatile
        private var lastHardRebindMs = 0L

        val isServiceConnected = MutableStateFlow(false)
        private val companionHandler = Handler(Looper.getMainLooper())

        fun isRunning(): Boolean = instance != null && isServiceConnected.value

        fun rescanActiveNotifications(context: Context? = null) {
            val inst = instance
            if (inst != null && isServiceConnected.value) {
                inst.importActiveNotifications()
                if (MatchStateRepository.getSnapshotMatches().isNotEmpty() && context != null) {
                    MatchIslandForegroundService.syncNow(context, forceFloat = false, isCriticalEvent = false)
                }
            } else if (context != null) {
                ensureConnected(context)
            }
        }

        fun isNotificationAccessGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            return enabled.contains(context.packageName)
        }

        fun areNotificationsEnabled(context: Context): Boolean {
            val nm = context.getSystemService(NotificationManager::class.java)
            val enabled = nm?.areNotificationsEnabled() ?: true
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                enabled && granted
            } else {
                enabled
            }
        }

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            return try {
                val pm = context.getSystemService(PowerManager::class.java)
                pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
            } catch (_: Throwable) {
                false
            }
        }

        fun ensureConnected(context: Context) {
            val appCtx = context.applicationContext
            AppPreferences.init(appCtx)
            if (!isNotificationAccessGranted(appCtx)) return

            val component = ComponentName(appCtx, DirettaListenerService::class.java)
            val pm = appCtx.packageManager
            runCatching {
                if (pm.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }

            if (isRunning()) {
                instance?.importActiveNotifications()
                if (MatchStateRepository.getSnapshotMatches().isNotEmpty()) {
                    MatchIslandForegroundService.syncNow(appCtx, forceFloat = false, isCriticalEvent = true)
                }
            } else {
                runCatching { requestRebind(component) }
                companionHandler.postDelayed({
                    if (!isRunning()) {
                        forceHardRebind(appCtx)
                    }
                }, 450L)
            }
        }

        fun forceHardRebind(context: Context) {
            val appCtx = context.applicationContext
            if (!isNotificationAccessGranted(appCtx)) return
            val now = SystemClock.elapsedRealtime()
            if (lastHardRebindMs != 0L && now - lastHardRebindMs < HARD_REBIND_COOLDOWN_MS) return
            lastHardRebindMs = now

            val component = ComponentName(appCtx, DirettaListenerService::class.java)
            val pm = appCtx.packageManager
            runCatching {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            companionHandler.postDelayed({
                runCatching {
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
                runCatching { requestRebind(component) }
            }, 180L)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        AppPreferences.init(this)
        MatchStateRepository.init(this)
        instance = this
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        isServiceConnected.value = true
        importActiveNotifications()
        if (MatchStateRepository.getSnapshotMatches().isNotEmpty()) {
            MatchIslandForegroundService.syncNow(this, forceFloat = false, isCriticalEvent = true)
        }
    }

    private fun importActiveNotifications() {
        val activeList = runCatching { activeNotifications }.getOrNull() ?: return
        if (activeList.isEmpty()) return
        val pkgFilter = AppPreferences.sourcePackageFilter.value
        val candidates = activeList
            .filterNotNull()
            .filter { sbn ->
                val notif = sbn.notification ?: return@filter false
                val pkg = sbn.packageName.orEmpty()
                val extracted = NotificationTextExtractor.extractFromNotification(notif)
                !NotificationTextExtractor.shouldIgnoreNotification(
                    notificationFlags = notif.flags,
                    packageName = pkg,
                    ownPackageName = packageName,
                    hasTextLines = extracted.textLines.isNotEmpty()
                ) && SourceAppMatcher.isSupportedSourcePackage(pkg, pkgFilter)
            }
            .sortedBy { it.postTime }

        val nowMs = System.currentTimeMillis()
        val (staleCandidates, recentCandidates) = candidates.partition {
            nowMs - it.postTime > STALE_ACTIVE_NOTIFICATION_AGE_MS
        }
        for (sbn in recentCandidates) {
            processIncomingStatusBarNotification(sbn, fromActiveScan = true)
        }
        if (staleCandidates.isNotEmpty()) {
            importStaleNotificationsOnlyWhenEspnConfirmsLive(staleCandidates)
        }
    }

    private fun importStaleNotificationsOnlyWhenEspnConfirmsLive(
        staleNotifications: List<StatusBarNotification>
    ) {
        scope.launch(Dispatchers.IO) {
            val liveCandidates = com.livematch.island.crests.LeagueStandingsRepository.fetchLiveScoreboardMatches()
            if (liveCandidates.isEmpty()) return@launch

            var importedAny = false
            for (sbn in staleNotifications) {
                val notification = sbn.notification ?: continue
                val extracted = NotificationTextExtractor.extractFromNotification(notification)
                val isGroupSummary = (notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0
                val notificationMatches = NotificationSplitter.split(
                    extracted,
                    isGroupSummary = isGroupSummary
                ).mapNotNull { it.parsedTitleTeams }

                val candidate = liveCandidates.firstOrNull { live ->
                    notificationMatches.any { teams ->
                        MatchAutoEnricher.teamsMatchFuzzy(teams.homeTeam, live.homeTeam) &&
                            MatchAutoEnricher.teamsMatchFuzzy(teams.awayTeam, live.awayTeam)
                    }
                } ?: continue

                MatchStateRepository.ingestEspnLiveCandidate(candidate, System.currentTimeMillis())
                importedAny = true
            }

            if (importedAny) {
                MatchIslandForegroundService.syncNow(
                    context = applicationContext,
                    forceFloat = false,
                    isCriticalEvent = false,
                    forceNotify = true
                )
            }
        }
    }

    override fun onListenerDisconnected() {
        isServiceConnected.value = false
        instance = null
        super.onListenerDisconnected()
        runCatching {
            requestRebind(ComponentName(applicationContext, DirettaListenerService::class.java))
        }
    }

    override fun onDestroy() {
        isServiceConnected.value = false
        if (instance === this) {
            instance = null
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        processIncomingStatusBarNotification(sbn, fromActiveScan = false)
    }

    private fun processIncomingStatusBarNotification(sbn: StatusBarNotification, fromActiveScan: Boolean) {
        val notif = sbn.notification ?: return
        val pkg = sbn.packageName.orEmpty()
        val extracted = NotificationTextExtractor.extractFromNotification(notif)

        if (NotificationTextExtractor.shouldIgnoreNotification(
                notificationFlags = notif.flags,
                packageName = pkg,
                ownPackageName = packageName,
                hasTextLines = extracted.textLines.isNotEmpty()
            )
        ) {
            return
        }

        if (!SourceAppMatcher.isSupportedSourcePackage(pkg, AppPreferences.sourcePackageFilter.value)) {
            return
        }

        val nowMs = System.currentTimeMillis()
        val isGroupSummary = (notif.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0
        val parseReport = DirettaNotificationParser.parseNotificationWithReport(
            title = extracted.title,
            bigText = extracted.bigText,
            text = extracted.text,
            subText = extracted.subText,
            textLines = extracted.textLines,
            existingMatches = MatchStateRepository.getSnapshotMatches().filter { !it.isDemo },
            isGroupSummary = isGroupSummary
        )
        val parsedUpdates = parseReport.updates
        val primaryUpdates = parsedUpdates.filter { !it.isTimelineOnly }
        val nonDedupPrimary = if (fromActiveScan) {
            primaryUpdates
        } else {
            primaryUpdates.filter { u ->
                RecentNotificationDeduplicator.shouldProcessLine(u.rawSummary, nowMs)
            }
        }
        val activeMatchPairs = nonDedupPrimary.map { "${it.homeTeam}__${it.awayTeam}" }.toSet()
        val deduplicatedUpdates = if (fromActiveScan) {
            parsedUpdates
        } else {
            parsedUpdates.filter { u ->
                if (!u.isTimelineOnly) u in nonDedupPrimary else "${u.homeTeam}__${u.awayTeam}" in activeMatchPairs
            }
        }

        val lineupPairs = parseReport.lineupPairsForKickoff

        val lineTrace = if (parseReport.lineOutcomes.isNotEmpty()) {
            " | Righe=[${parseReport.lineOutcomes.joinToString(" ; ")}]"
        } else {
            ""
        }
        val primaryRaw = (listOf(extracted.title) + extracted.orderedPrimaryBodyCandidates())
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val outcomeSummary = when {
            lineupPairs.isNotEmpty() && deduplicatedUpdates.isEmpty() -> {
                val scheduledLabel = lineupPairs.joinToString(", ") { "${it.first} vs ${it.second}" }
                "Accodata da Formazioni ($scheduledLabel)$lineTrace"
            }
            parsedUpdates.isEmpty() -> {
                val detail = DirettaNotificationParser.classifyDiscardDetail(primaryRaw, parseReport.ignoreReason)
                "Scartata ($detail)$lineTrace"
            }
            deduplicatedUpdates.isEmpty() -> "Duplicato 15s$lineTrace"
            else -> deduplicatedUpdates.filter { !it.isTimelineOnly }.joinToString(" | ") { u ->
                val minStr = u.minute?.let { m ->
                    if (u.addedMinute > 0) "$m+${u.addedMinute}'" else "$m'"
                } ?: if (u.period == com.livematch.island.model.MatchPeriod.HALF_TIME) "HT" else if (u.period == com.livematch.island.model.MatchPeriod.FULL_TIME) "FT" else "LIVE"
                "${u.eventType.name} [${u.eventSide.name}] ${u.homeTeam} ${u.homeScore}-${u.awayScore} ${u.awayTeam} $minStr (${u.scorerOrDetail})"
            } + (if (lineupPairs.isNotEmpty()) " + Formazioni accodate (${lineupPairs.size})" else "") + lineTrace
        }

        MatchStateRepository.recordRawNotificationLog(
            RawNotificationLogEntry(
                timestampMs = nowMs,
                packageName = if (fromActiveScan) "$pkg (Tendina)" else pkg,
                title = extracted.title,
                text = extracted.orderedPrimaryBodyCandidates().firstOrNull().orEmpty(),
                details = "flags=${notif.flags}; ${extracted.compactSummaryForLog()}",
                parseOutcome = outcomeSummary
            )
        )

        var lineupScheduled = false
        if (lineupPairs.isNotEmpty()) {
            for ((homeTeam, awayTeam) in lineupPairs) {
                PendingKickoffScheduler.schedulePendingKickoff(
                    context = applicationContext,
                    homeTeam = homeTeam,
                    awayTeam = awayTeam
                )
            }
            lineupScheduled = true
        }

        if (deduplicatedUpdates.isEmpty()) {
            if (!fromActiveScan && lineupScheduled && AppPreferences.silenceDuplicate.value) {
                runCatching { cancelNotification(sbn.key) }
            }
            return
        }

        val highlightDurationMs = AppPreferences.goalHighlightSeconds.value * 1000L
        var anyChanged = false
        var anyCritical = false
        var anyAlertTriggered = false

        for (update in deduplicatedUpdates) {
            val result = MatchStateRepository.ingestParsedUpdate(
                parsed = update,
                nowMs = nowMs,
                goalHighlightDurationMs = highlightDurationMs,
                isDemo = false
            )
            if (result.changed) anyChanged = true
            if (result.isCriticalEvent) anyCritical = true
            if (result.goalHighlightTriggered || (!fromActiveScan && result.changed && result.match.isAnyAlertActive(nowMs))) {
                anyAlertTriggered = true
            }

            if (result.changed && result.match.scoreboardEventId.isNullOrBlank()) {
                scope.launch(Dispatchers.IO) {
                    val enriched = MatchAutoEnricher.enrichLiveMatchIfNeeded(
                        context = applicationContext,
                        matchId = result.match.id,
                        homeTeam = result.match.homeTeam,
                        awayTeam = result.match.awayTeam,
                        force = false
                    )
                    if (enriched) {
                        MatchIslandForegroundService.syncNow(
                            context = applicationContext,
                            forceFloat = false,
                            isCriticalEvent = false,
                            forceNotify = true
                        )
                    }
                }
            }
        }

        if (anyChanged) {
            MatchIslandForegroundService.syncNow(
                context = applicationContext,
                forceFloat = false,
                isCriticalEvent = anyCritical || anyAlertTriggered || fromActiveScan,
                forceNotify = anyAlertTriggered || anyCritical || fromActiveScan
            )
        }

        if (!fromActiveScan && (anyChanged || lineupScheduled) && AppPreferences.silenceDuplicate.value) {
            runCatching { cancelNotification(sbn.key) }
        }
    }
}
