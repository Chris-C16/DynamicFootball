package com.livematch.island.engine

import android.Manifest
import android.app.Notification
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

        @Volatile
        private var instance: DirettaListenerService? = null

        @Volatile
        private var lastHardRebindMs = 0L

        val isServiceConnected = MutableStateFlow(false)
        private val companionHandler = Handler(Looper.getMainLooper())

        fun isRunning(): Boolean = instance != null && isServiceConnected.value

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
    private val lineDeduplicator = RecentLineDeduplicator(windowMs = 15_000L)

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
                val hasTextLines = notif.extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                    ?.any { !it.isNullOrBlank() } == true
                !NotificationTextExtractor.shouldIgnoreNotification(
                    notificationFlags = notif.flags,
                    packageName = pkg,
                    ownPackageName = packageName,
                    hasTextLines = hasTextLines
                ) && SourceAppMatcher.isSupportedSourcePackage(pkg, pkgFilter)
            }
            .sortedBy { it.postTime }

        for (sbn in candidates) {
            processIncomingStatusBarNotification(sbn, fromActiveScan = true)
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
        lineDeduplicator.clear()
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

        if (pkg.isBlank() || pkg == packageName) {
            return
        }
        if (!SourceAppMatcher.isSupportedSourcePackage(pkg, AppPreferences.sourcePackageFilter.value)) {
            return
        }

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

        val nowMs = System.currentTimeMillis()
        val isSummaryFlag = (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val flagsDesc = "flags=0x${Integer.toHexString(notif.flags)}${if (isSummaryFlag) " [GROUP_SUMMARY]" else ""}"
        val existingRealMatches = MatchStateRepository.getSnapshotMatches().filter { !it.isDemo }

        val dedupedRowIndices = LinkedHashSet<Int>()
        val activeLines = ArrayList<String>(extracted.textLines.size)
        if (extracted.textLines.isNotEmpty()) {
            extracted.textLines.forEachIndexed { idx, line ->
                if (lineDeduplicator.shouldProcessAndMark(line, nowMs)) {
                    activeLines.add(line)
                } else {
                    dedupedRowIndices.add(idx)
                }
            }
        } else {
            val singleKey = listOf(extracted.title, extracted.orderedPrimaryBodyCandidates().firstOrNull().orEmpty())
                .filter { it.isNotBlank() }
                .joinToString(" ")
            if (!lineDeduplicator.shouldProcessAndMark(singleKey, nowMs)) {
                MatchStateRepository.recordRawNotificationLog(
                    RawNotificationLogEntry(
                        timestampMs = nowMs,
                        packageName = if (fromActiveScan) "$pkg (Tendina)" else pkg,
                        title = extracted.title,
                        text = extracted.orderedPrimaryBodyCandidates().firstOrNull().orEmpty(),
                        details = listOf(flagsDesc, extracted.compactSummaryForLog()).filter { it.isNotBlank() }.joinToString(" | "),
                        parseOutcome = "Deduplicata (<15s)"
                    )
                )
                return
            }
        }

        val parseReport = if (extracted.textLines.isNotEmpty() && activeLines.isEmpty()) {
            NotificationParseReport(emptyList(), "Tutte le righe duplicate (<15s)")
        } else {
            DirettaNotificationParser.parseNotificationWithReport(
                title = extracted.title,
                bigText = extracted.bigText,
                text = extracted.text,
                subText = extracted.subText,
                textLines = if (extracted.textLines.isNotEmpty()) activeLines else emptyList(),
                existingMatches = existingRealMatches
            )
        }
        val parsedUpdates = parseReport.updates

        val filteredUpdates = parsedUpdates.filter { u ->
            AppPreferences.matchesFavoriteFilter(u.homeTeam, u.awayTeam)
        }

        val rowOutcomesText = if (extracted.textLines.isNotEmpty()) {
            var activeCursor = 0
            extracted.textLines.mapIndexed { idx, rawLine ->
                if (idx in dedupedRowIndices) {
                    "[$idx] \"$rawLine\" -> DEDUP_15S"
                } else {
                    val outcome = parseReport.lineOutcomes.getOrNull(activeCursor++)
                    val u = outcome?.update
                    val status = when {
                        u != null -> {
                            val minStr = u.minute?.let { m -> if (u.addedMinute > 0) "$m+${u.addedMinute}'" else "$m'" }.orEmpty()
                            "OK: ${u.eventType.name}[${u.eventSide.name}] ${u.homeTeam} ${u.homeScore}-${u.awayScore} ${u.awayTeam} $minStr (${u.scorerOrDetail})"
                        }
                        outcome?.ignoreReason != null -> "SKIP: ${outcome.ignoreReason}"
                        else -> "SKIP: non riconosciuta"
                    }
                    "[$idx] \"$rawLine\" -> $status"
                }
            }.joinToString("\n")
        } else {
            ""
        }

        val detailsFull = listOfNotNull(
            flagsDesc,
            extracted.bigText.takeIf { it.isNotBlank() && it != extracted.text }?.let { "big=$it" },
            extracted.subText.takeIf { it.isNotBlank() }?.let { "sub=$it" },
            rowOutcomesText.takeIf { it.isNotBlank() }?.let { "EXTRA_TEXT_LINES:\n$it" }
        ).joinToString("\n")

        val outcomeSummary = when {
            parsedUpdates.isEmpty() -> parseReport.ignoreReason ?: "Ignorata (non riconosciuta come evento partita)"
            filteredUpdates.isEmpty() -> "Filtrata (non presente in 'Le mie Squadre')"
            else -> filteredUpdates.joinToString(" | ") { u ->
                val minStr = u.minute?.let { m ->
                    if (u.addedMinute > 0) "$m+${u.addedMinute}'" else "$m'"
                }.orEmpty()
                "${u.eventType.name} [${u.eventSide.name}] ${u.homeTeam} ${u.homeScore}-${u.awayScore} ${u.awayTeam} $minStr (${u.scorerOrDetail})"
            }
        }

        MatchStateRepository.recordRawNotificationLog(
            RawNotificationLogEntry(
                timestampMs = nowMs,
                packageName = if (fromActiveScan) "$pkg (Tendina)" else pkg,
                title = extracted.title,
                text = extracted.orderedPrimaryBodyCandidates().firstOrNull().orEmpty(),
                details = detailsFull,
                parseOutcome = outcomeSummary
            )
        )

        if (filteredUpdates.isEmpty()) return

        val highlightDurationMs = AppPreferences.goalHighlightSeconds.value * 1000L
        var anyChanged = false
        var anyCritical = false
        var anyAlertTriggered = false

        for (update in filteredUpdates) {
            val result = MatchStateRepository.ingestParsedUpdate(
                parsed = update,
                nowMs = nowMs,
                goalHighlightDurationMs = highlightDurationMs,
                isDemo = false
            )
            if (result.changed) anyChanged = true
            if (result.isCriticalEvent) anyCritical = true
            if (result.goalHighlightTriggered || (!fromActiveScan && result.match.isAnyAlertActive(nowMs))) {
                anyAlertTriggered = true
            }

            if (!TeamCrestRepository.isCrestResolvedOrNegativeCached(applicationContext, update.homeTeam) ||
                !TeamCrestRepository.isCrestResolvedOrNegativeCached(applicationContext, update.awayTeam)
            ) {
                scope.launch(Dispatchers.IO) {
                    val (homeCrest, awayCrest) = coroutineScope {
                        val hDef = async {
                            TeamCrestRepository.getOrFetchCrest(
                                context = applicationContext,
                                teamName = update.homeTeam
                            )
                        }
                        val aDef = async {
                            TeamCrestRepository.getOrFetchCrest(
                                context = applicationContext,
                                teamName = update.awayTeam
                            )
                        }
                        hDef.await() to aDef.await()
                    }
                    MatchStateRepository.updateTeamCrestColors(
                        matchId = result.match.id,
                        homeColorHex = homeCrest.dominantColorHex,
                        awayColorHex = awayCrest.dominantColorHex
                    )
                    if (!homeCrest.isFallbackShield || !awayCrest.isFallbackShield) {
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
                forceFloat = !fromActiveScan && (anyAlertTriggered || anyCritical),
                isCriticalEvent = anyCritical || anyAlertTriggered || fromActiveScan,
                forceNotify = anyAlertTriggered || anyCritical || fromActiveScan
            )
        }

        if (!fromActiveScan && AppPreferences.silenceDuplicate.value) {
            runCatching { cancelNotification(sbn.key) }
        }
    }
}
