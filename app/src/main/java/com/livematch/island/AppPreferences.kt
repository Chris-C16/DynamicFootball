package com.livematch.island

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import com.livematch.island.crests.TeamAliasRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

enum class TargetFps(val fps: Int, val label: String) {
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS"),
    FPS_120(120, "120 FPS");

    companion object {
        fun fromFps(value: Int): TargetFps {
            return entries.firstOrNull { it.fps == value } ?: FPS_60
        }
    }
}

enum class PillDisplayMode(val id: String, val label: String) {
    CRESTS_AND_SCORE("crests_and_score", "Stemmi + Gol"),
    TEXT_TEAMS_AND_SCORE("text_teams_and_score", "Sigle + Gol");

    companion object {
        fun fromId(id: String?): PillDisplayMode {
            return entries.firstOrNull { it.id == id } ?: CRESTS_AND_SCORE
        }
    }
}

object AppPreferences {
    private const val PREFS_NAME = "livematch_island_prefs"
    private const val KEY_SOURCE_PACKAGE = "source_package_filter"
    private const val KEY_TARGET_FPS = "target_fps"
    private const val KEY_SILENCE_DUPLICATE = "silence_duplicate"
    private const val KEY_RIGHT_NO_CREST_FALLBACK = "right_no_crest_fallback"
    private const val KEY_GOAL_HIGHLIGHT_SECONDS = "goal_highlight_seconds"
    private const val KEY_BATTERY_STEP_DONE = "battery_step_done"
    private const val KEY_AUTOSTART_STEP_DONE = "autostart_step_done"
    private const val KEY_LAST_CRASH = "last_uncaught_crash"
    private const val KEY_SHADER_SAFE_MODE = "shader_safe_mode"
    private const val KEY_SHADER_PENDING_FRAME = "shader_pending_frame"
    private const val KEY_FAVORITE_TEAMS_JSON = "favorite_teams_json"
    private const val KEY_ONLY_FAVORITES_FILTER = "only_favorites_filter"
    private const val KEY_PILL_DISPLAY_MODE = "pill_display_mode"

    const val DEFAULT_GOAL_HIGHLIGHT_SECONDS = 6
    const val MIN_GOAL_HIGHLIGHT_SECONDS = 3
    const val MAX_GOAL_HIGHLIGHT_SECONDS = 12

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var crashHandlerInstalled = false

    @Volatile
    private var crashInProgress = false

    val sourcePackageFilter = MutableStateFlow("")
    val targetFps = MutableStateFlow(TargetFps.FPS_60)
    val silenceDuplicate = MutableStateFlow(false)
    val rightSideNoCrestFallback = MutableStateFlow(false)
    val goalHighlightSeconds = MutableStateFlow(DEFAULT_GOAL_HIGHLIGHT_SECONDS)
    val batteryStepDone = MutableStateFlow(false)
    val autoStartStepDone = MutableStateFlow(false)
    val lastUncaughtCrash = MutableStateFlow("")
    val shaderSafeMode = MutableStateFlow(false)
    val lastIslandJsonPreview = MutableStateFlow("")
    val favoriteTeams = MutableStateFlow<List<String>>(emptyList())
    val onlyFavoriteTeamsFilter = MutableStateFlow(false)
    val pillDisplayMode = MutableStateFlow(PillDisplayMode.CRESTS_AND_SCORE)

    private fun safeString(sp: SharedPreferences, key: String, fallback: String): String {
        return try {
            sp.getString(key, fallback) ?: fallback
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun safeBoolean(sp: SharedPreferences, key: String, fallback: Boolean): Boolean {
        return try {
            sp.getBoolean(key, fallback)
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun safeInt(sp: SharedPreferences, key: String, fallback: Int): Int {
        return try {
            sp.getInt(key, fallback)
        } catch (_: Throwable) {
            fallback
        }
    }

    @Synchronized
    fun init(context: Context) {
        installCrashLogger(context)
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        sourcePackageFilter.value = safeString(sp, KEY_SOURCE_PACKAGE, "")
        targetFps.value = TargetFps.fromFps(safeInt(sp, KEY_TARGET_FPS, TargetFps.FPS_60.fps))
        silenceDuplicate.value = safeBoolean(sp, KEY_SILENCE_DUPLICATE, false)
        rightSideNoCrestFallback.value = safeBoolean(sp, KEY_RIGHT_NO_CREST_FALLBACK, false)
        goalHighlightSeconds.value = safeInt(sp, KEY_GOAL_HIGHLIGHT_SECONDS, DEFAULT_GOAL_HIGHLIGHT_SECONDS)
            .coerceIn(MIN_GOAL_HIGHLIGHT_SECONDS, MAX_GOAL_HIGHLIGHT_SECONDS)
        batteryStepDone.value = safeBoolean(sp, KEY_BATTERY_STEP_DONE, false)
        autoStartStepDone.value = safeBoolean(sp, KEY_AUTOSTART_STEP_DONE, false)
        lastUncaughtCrash.value = safeString(sp, KEY_LAST_CRASH, "")
        onlyFavoriteTeamsFilter.value = safeBoolean(sp, KEY_ONLY_FAVORITES_FILTER, false)
        favoriteTeams.value = decodeTeamsList(safeString(sp, KEY_FAVORITE_TEAMS_JSON, "[]"))
        pillDisplayMode.value = PillDisplayMode.fromId(safeString(sp, KEY_PILL_DISPLAY_MODE, PillDisplayMode.CRESTS_AND_SCORE.id))

        val wasPending = safeBoolean(sp, KEY_SHADER_PENDING_FRAME, false)
        val savedSafeMode = safeBoolean(sp, KEY_SHADER_SAFE_MODE, false)
        if (wasPending) {
            try {
                sp.edit()
                    .putBoolean(KEY_SHADER_PENDING_FRAME, false)
                    .putBoolean(KEY_SHADER_SAFE_MODE, true)
                    .commit()
            } catch (_: Throwable) {
            }
            shaderSafeMode.value = true
        } else {
            shaderSafeMode.value = savedSafeMode
        }
    }

    fun toggleFavoriteTeam(context: Context, teamName: String) {
        init(context)
        val clean = teamName.trim()
        if (clean.isBlank()) return
        val targetSlug = TeamAliasRegistry.canonicalMatchSlug(clean)
        val current = favoriteTeams.value.toMutableList()
        val existingIdx = current.indexOfFirst {
            TeamAliasRegistry.canonicalMatchSlug(it) == targetSlug
        }
        if (existingIdx >= 0) {
            current.removeAt(existingIdx)
        } else {
            current.add(clean)
        }
        saveFavoritesLocked(current)
    }

    fun addFavoriteTeam(context: Context, teamName: String, activateFilter: Boolean = true) {
        init(context)
        val normalized = normalizeFavoriteDisplayName(teamName)
        if (normalized.length < 2) return
        val targetSlug = TeamAliasRegistry.canonicalMatchSlug(normalized)
        val current = favoriteTeams.value.toMutableList()
        if (current.none { TeamAliasRegistry.canonicalMatchSlug(it) == targetSlug }) {
            current.add(normalized)
            saveFavoritesLocked(current.toList())
        }
        if (activateFilter && !onlyFavoriteTeamsFilter.value) {
            setOnlyFavoriteTeamsFilter(context, true)
        }
    }

    internal fun normalizeFavoriteDisplayName(raw: String): String {
        val cleaned = raw.replace(Regex("""[★⭐!?,.;:]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleaned.isBlank()) return ""
        return cleaned.split(" ").joinToString(" ") { word ->
            val upper = word.uppercase(java.util.Locale.ROOT)
            when (upper) {
                "FC", "AC", "AS", "SS", "SSC", "US", "UC", "ACF", "PSG", "RB", "SV" -> upper
                else -> word.lowercase(java.util.Locale.ROOT)
                    .replaceFirstChar { ch -> ch.titlecase(java.util.Locale.ROOT) }
            }
        }
    }

    fun isFavoriteTeam(teamName: String): Boolean {
        val targetSlug = TeamAliasRegistry.canonicalMatchSlug(teamName)
        return favoriteTeams.value.any {
            TeamAliasRegistry.canonicalMatchSlug(it) == targetSlug
        }
    }

    fun matchesFavoriteFilter(homeTeam: String, awayTeam: String): Boolean {
        if (!onlyFavoriteTeamsFilter.value) return true
        val favs = favoriteTeams.value
        if (favs.isEmpty()) return true
        return isFavoriteTeam(homeTeam) || isFavoriteTeam(awayTeam)
    }

    fun setOnlyFavoriteTeamsFilter(context: Context, enabled: Boolean) {
        init(context)
        onlyFavoriteTeamsFilter.value = enabled
        prefs?.edit()?.putBoolean(KEY_ONLY_FAVORITES_FILTER, enabled)?.commit()
    }

    private fun saveFavoritesLocked(list: List<String>) {
        val immutable = list.toList()
        favoriteTeams.value = immutable
        val editor = prefs?.edit()
        if (immutable.isEmpty()) {
            onlyFavoriteTeamsFilter.value = false
            editor?.putBoolean(KEY_ONLY_FAVORITES_FILTER, false)
        }
        val arr = JSONArray()
        immutable.forEach { arr.put(it) }
        editor?.putString(KEY_FAVORITE_TEAMS_JSON, arr.toString())?.commit()
    }

    private fun decodeTeamsList(raw: String): List<String> {
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotBlank()) list.add(item)
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun markShaderPendingFrameSync(context: Context, pending: Boolean) {
        init(context)
        try {
            prefs?.edit()?.putBoolean(KEY_SHADER_PENDING_FRAME, pending)?.commit()
        } catch (_: Throwable) {
        }
    }

    fun setShaderSafeMode(context: Context, enabled: Boolean) {
        init(context)
        shaderSafeMode.value = enabled
        try {
            prefs?.edit()
                ?.putBoolean(KEY_SHADER_SAFE_MODE, enabled)
                ?.putBoolean(KEY_SHADER_PENDING_FRAME, false)
                ?.commit()
        } catch (_: Throwable) {
        }
    }

    fun setSourcePackageFilter(context: Context, pkg: String) {
        init(context)
        val clean = pkg.trim()
        sourcePackageFilter.value = clean
        prefs?.edit()?.putString(KEY_SOURCE_PACKAGE, clean)?.apply()
    }

    fun setTargetFps(context: Context, fps: TargetFps) {
        init(context)
        targetFps.value = fps
        prefs?.edit()?.putInt(KEY_TARGET_FPS, fps.fps)?.apply()
    }

    fun setSilenceDuplicate(context: Context, enabled: Boolean) {
        init(context)
        silenceDuplicate.value = enabled
        prefs?.edit()?.putBoolean(KEY_SILENCE_DUPLICATE, enabled)?.apply()
    }

    fun setRightSideNoCrestFallback(context: Context, enabled: Boolean) {
        init(context)
        rightSideNoCrestFallback.value = enabled
        prefs?.edit()?.putBoolean(KEY_RIGHT_NO_CREST_FALLBACK, enabled)?.apply()
    }

    fun setPillDisplayMode(context: Context, mode: PillDisplayMode) {
        init(context)
        pillDisplayMode.value = mode
        prefs?.edit()?.putString(KEY_PILL_DISPLAY_MODE, mode.id)?.apply()
    }

    fun setGoalHighlightSeconds(context: Context, seconds: Int) {
        init(context)
        val clamped = seconds.coerceIn(MIN_GOAL_HIGHLIGHT_SECONDS, MAX_GOAL_HIGHLIGHT_SECONDS)
        goalHighlightSeconds.value = clamped
        prefs?.edit()?.putInt(KEY_GOAL_HIGHLIGHT_SECONDS, clamped)?.apply()
    }

    fun markBatteryStepDone(context: Context, done: Boolean = true) {
        init(context)
        batteryStepDone.value = done
        prefs?.edit()?.putBoolean(KEY_BATTERY_STEP_DONE, done)?.apply()
    }

    fun markAutoStartStepDone(context: Context, done: Boolean = true) {
        init(context)
        autoStartStepDone.value = done
        prefs?.edit()?.putBoolean(KEY_AUTOSTART_STEP_DONE, done)?.apply()
    }

    fun updateIslandJsonPreview(json: String) {
        lastIslandJsonPreview.value = json
    }

    fun clearLastCrash(context: Context) {
        init(context)
        lastUncaughtCrash.value = ""
        prefs?.edit()?.remove(KEY_LAST_CRASH)?.apply()
    }

    fun installCrashLogger(context: Context) {
        if (crashHandlerInstalled) return
        val procName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                Application.getProcessName()
            } catch (_: Throwable) {
                ""
            }
        } else {
            ""
        }
        if (procName.endsWith(":crash")) return

        crashHandlerInstalled = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (crashInProgress) {
                previous?.uncaughtException(thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            crashInProgress = true

            var launchedCrashUi = false
            try {
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                throwable.printStackTrace(pw)
                pw.flush()

                val fullReport = buildString {
                    append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT})\n")
                    append("Thread: ${thread.name}\n\n")
                    append(sw.toString().trim())
                }

                try {
                    appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_LAST_CRASH, fullReport.take(2400))
                        .commit()
                    lastUncaughtCrash.value = fullReport.take(2400)
                } catch (_: Throwable) {
                }

                val reportIntent = Intent(appCtx, CrashReportActivity::class.java).apply {
                    putExtra(CrashReportActivity.EXTRA_STACKTRACE, fullReport.take(16_000))
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                    )
                }
                appCtx.startActivity(reportIntent)
                launchedCrashUi = true
                try {
                    Thread.sleep(140L)
                } catch (_: Throwable) {
                }
            } catch (_: Throwable) {
            }

            if (launchedCrashUi) {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } else {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }
}
