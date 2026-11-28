package com.livematch.island.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isRecommendedSportApp: Boolean
)

object SourceAppMatcher {
    private val defaultHints = listOf("diretta", "flashscore", "livesport")
    private val liveScoreCandidateHints = listOf(
        "diretta", "flashscore", "livesport", "sofascore",
        "fotmob", "onefootball", "365scores", "besoccer", "aiscore"
    )

    fun isSupportedSourcePackage(packageName: String, manualPackageFilter: String): Boolean {
        val pkgLower = packageName.trim().lowercase()
        if (pkgLower.isBlank()) return false

        val filter = manualPackageFilter.trim().lowercase()
        if (filter.isNotBlank()) {
            return pkgLower == filter || pkgLower.contains(filter)
        }
        return defaultHints.any { hint -> pkgLower.contains(hint) }
    }

    fun isRecommendedSportPackage(packageName: String): Boolean {
        val pkgLower = packageName.lowercase()
        return defaultHints.any { pkgLower.contains(it) }
    }

    fun isLiveScoreAppCandidate(packageName: String, appLabel: String = ""): Boolean {
        val pkgLower = packageName.trim().lowercase()
        val labelLower = appLabel.trim().lowercase()
        return liveScoreCandidateHints.any { hint ->
            pkgLower.contains(hint) || labelLower.contains(hint)
        }
    }

    fun listInstalledCandidateApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        } catch (_: Throwable) {
            emptyList()
        }

        val seen = LinkedHashSet<String>()
        val results = ArrayList<InstalledAppInfo>()
        for (ri in resolveInfos) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue
            val label = try {
                ri.loadLabel(pm).toString().ifBlank { pkg }
            } catch (_: Throwable) {
                pkg
            }
            if (!isLiveScoreAppCandidate(pkg, label)) continue

            val recommended = isRecommendedSportPackage(pkg) ||
                label.lowercase().let { l -> defaultHints.any { l.contains(it) } }
            results.add(
                InstalledAppInfo(
                    packageName = pkg,
                    label = label,
                    isRecommendedSportApp = recommended
                )
            )
        }
        return results.sortedWith(
            compareByDescending<InstalledAppInfo> { it.isRecommendedSportApp }
                .thenBy { it.label.lowercase() }
        )
    }
}
