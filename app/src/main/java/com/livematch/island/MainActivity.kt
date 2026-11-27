package com.livematch.island

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.livematch.island.engine.DirettaListenerService
import com.livematch.island.engine.MatchStateRepository
import com.livematch.island.island.MatchIslandForegroundService
import com.livematch.island.ui.BindFrameRateLock
import com.livematch.island.ui.HomeScreen
import com.livematch.island.ui.PermissionsScreen
import com.livematch.island.ui.SplashScreen
import com.livematch.island.ui.SystemSettingsNavigator
import com.livematch.island.ui.applyWindowFrameRate
import com.livematch.island.ui.rememberDynamicFont
import kotlinx.coroutines.delay

private enum class AppStage {
    SPLASH,
    PERMISSIONS,
    HOME
}

class MainActivity : ComponentActivity() {

    private val permissionRefreshTick = mutableIntStateOf(0)

    private val postNotifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionRefreshTick.intValue++
        if (granted && DirettaListenerService.isNotificationAccessGranted(this)) {
            DirettaListenerService.ensureConnected(this)
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            SystemSettingsNavigator.openAppNotificationSettings(this)
        }
    }

    private fun essentialPermissionsReady(): Boolean {
        return try {
            DirettaListenerService.areNotificationsEnabled(this) &&
                DirettaListenerService.isNotificationAccessGranted(this)
        } catch (_: Throwable) {
            false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        runCatching { AppPreferences.installCrashLogger(this) }
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            )
        }
        super.onCreate(savedInstanceState)
        runCatching { window.setBackgroundDrawable(ColorDrawable(0xFF060913.toInt())) }
        runCatching {
            AppPreferences.init(this)
            MatchStateRepository.init(this)
        }
        applyWindowFrameRate(this, AppPreferences.targetFps.value.fps)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }

        if (essentialPermissionsReady()) {
            runCatching { DirettaListenerService.ensureConnected(this) }
        }

        setContent {
            MaterialTheme {
                val font = rememberDynamicFont()
                val targetFps by AppPreferences.targetFps.collectAsState()
                var stage by remember { mutableStateOf(AppStage.SPLASH) }
                val refreshTick by permissionRefreshTick

                BindFrameRateLock(targetFps)

                LaunchedEffect(refreshTick) {
                    if (essentialPermissionsReady()) {
                        repeat(5) { attempt ->
                            DirettaListenerService.ensureConnected(this@MainActivity)
                            if (DirettaListenerService.isRunning() && attempt > 0) return@LaunchedEffect
                            delay(350L)
                        }
                    }
                }

                Crossfade(
                    targetState = stage,
                    animationSpec = tween(320),
                    label = "appStage"
                ) { current ->
                    when (current) {
                        AppStage.SPLASH -> {
                            SplashScreen(
                                font = font,
                                onFinished = {
                                    stage = if (essentialPermissionsReady()) {
                                        DirettaListenerService.ensureConnected(this@MainActivity)
                                        AppStage.HOME
                                    } else {
                                        AppStage.PERMISSIONS
                                    }
                                }
                            )
                        }
                        AppStage.PERMISSIONS -> {
                            PermissionsScreen(
                                font = font,
                                refreshTick = refreshTick,
                                onRequestNotifications = { requestPostNotificationsIfNeeded() },
                                onContinueToHome = {
                                    DirettaListenerService.ensureConnected(this@MainActivity)
                                    stage = AppStage.HOME
                                }
                            )
                        }
                        AppStage.HOME -> {
                            HomeScreen(font = font)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyWindowFrameRate(this, AppPreferences.targetFps.value.fps)
        permissionRefreshTick.intValue++
        if (essentialPermissionsReady()) {
            DirettaListenerService.ensureConnected(this)
            if (MatchStateRepository.getSnapshotMatches().isNotEmpty()) {
                MatchIslandForegroundService.syncNow(this, forceFloat = false, isCriticalEvent = true)
            }
        }
    }
}
