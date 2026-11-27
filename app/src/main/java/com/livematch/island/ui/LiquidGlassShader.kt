package com.livematch.island.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.livematch.island.AppPreferences
import com.livematch.island.TargetFps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.roundToInt

object LiquidGlassDiagnostics {
    val shaderStatus = MutableStateFlow("AGSL non inizializzato")

    @Volatile
    var shaderFrameVerified = false

    fun updateStatus(status: String) {
        if (shaderStatus.value != status) {
            shaderStatus.value = status
        }
    }
}

private object FrameRateReflection {
    val layoutParamsBoostMethod: Method? by lazy {
        runCatching {
            WindowManager.LayoutParams::class.java.getMethod(
                "setFrameRateBoostOnTouchEnabled",
                Boolean::class.javaPrimitiveType
            )
        }.getOrNull()
    }

    val windowBoostMethod: Method? by lazy {
        runCatching {
            Window::class.java.getMethod(
                "setFrameRateBoostOnTouchEnabled",
                Boolean::class.javaPrimitiveType
            )
        }.getOrNull()
    }

    val setRequestedFrameRateMethod: Method? by lazy {
        runCatching {
            View::class.java.getMethod("setRequestedFrameRate", Float::class.javaPrimitiveType)
        }.getOrNull()
    }

    val getRequestedFrameRateMethod: Method? by lazy {
        runCatching {
            View::class.java.getMethod("getRequestedFrameRate")
        }.getOrNull()
    }
}

private object AppFrameRateTracker {
    private const val CAPACITY = 180
    private val timestampsNs = LongArray(CAPACITY)
    private var head = 0
    private var count = 0

    @Synchronized
    fun recordFrame(nowNs: Long) {
        timestampsNs[head] = nowNs
        head = (head + 1) % CAPACITY
        if (count < CAPACITY) count++
    }

    @Synchronized
    fun measureAppFps(nowNs: Long = System.nanoTime()): Int {
        if (count < 2) return 0
        val cutoffNs = nowNs - 1_000_000_000L
        var framesInWindow = 0
        var oldestNs = Long.MAX_VALUE
        var newestNs = 0L

        for (i in 0 until count) {
            val ts = timestampsNs[i]
            if (ts >= cutoffNs) {
                framesInWindow++
                if (ts < oldestNs) oldestNs = ts
                if (ts > newestNs) newestNs = ts
            }
        }
        if (framesInWindow < 2) return 0
        val spanNs = newestNs - oldestNs
        if (spanNs <= 50_000_000L) return 0
        return (((framesInWindow - 1) * 1_000_000_000.0) / spanNs)
            .roundToInt()
            .coerceAtLeast(1)
    }
}

private fun selectDesiredDisplayMode(display: Display?, targetFps: Int): Display.Mode? {
    return try {
        val currentMode = display?.mode ?: return null
        val modes = display.supportedModes ?: return null
        if (modes.isEmpty()) return null

        val sameRes = modes.filter {
            it.physicalWidth == currentMode.physicalWidth &&
                it.physicalHeight == currentMode.physicalHeight
        }
        val pool = sameRes.ifEmpty { modes.toList() }
        if (targetFps <= 30) {
            val closest30 = pool.minByOrNull { abs(it.refreshRate - 30f) }
            if (closest30 != null && closest30.refreshRate <= 35f) {
                closest30
            } else {
                pool.minByOrNull { abs(it.refreshRate - 60f) }
            }
        } else {
            pool.minByOrNull { abs(it.refreshRate - targetFps.toFloat()) }
        }
    } catch (_: Throwable) {
        null
    }
}

@SuppressLint("NewApi")
private fun applyWindowLayoutParamsFrameRate(activity: Activity, targetFps: Int) {
    try {
        val window = activity.window ?: return
        val lp = window.attributes ?: return

        val desiredMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { selectDesiredDisplayMode(activity.display, targetFps) }.getOrNull()
        } else {
            null
        }

        if (desiredMode != null) {
            lp.preferredDisplayModeId = desiredMode.modeId
        }
        lp.preferredRefreshRate = when {
            targetFps <= 30 -> if (desiredMode != null && desiredMode.refreshRate <= 35f) desiredMode.refreshRate else 30f
            desiredMode != null -> desiredMode.refreshRate
            else -> targetFps.toFloat()
        }

        val allowTouchBoost = targetFps >= 120
        if (Build.VERSION.SDK_INT >= 35) {
            try {
                lp.setFrameRateBoostOnTouchEnabled(allowTouchBoost)
            } catch (_: Throwable) {
                runCatching { FrameRateReflection.layoutParamsBoostMethod?.invoke(lp, allowTouchBoost) }
            }
        } else {
            runCatching { FrameRateReflection.layoutParamsBoostMethod?.invoke(lp, allowTouchBoost) }
        }

        window.attributes = lp
        runCatching { FrameRateReflection.windowBoostMethod?.invoke(window, allowTouchBoost) }
    } catch (_: Throwable) {
    }
}

@SuppressLint("NewApi")
fun applyFrameRateRecursive(view: View, fps: Float) {
    if (fps.isNaN() || fps <= 0f) return
    try {
        if (Build.VERSION.SDK_INT >= 35) {
            try {
                val current = view.getRequestedFrameRate()
                if (current.isNaN() || abs(current - fps) > 0.1f) {
                    view.setRequestedFrameRate(fps)
                }
            } catch (_: Throwable) {
                runCatching {
                    val current = FrameRateReflection.getRequestedFrameRateMethod?.invoke(view) as? Float
                    if (current == null || current.isNaN() || abs(current - fps) > 0.1f) {
                        FrameRateReflection.setRequestedFrameRateMethod?.invoke(view, fps)
                    }
                }
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                view.getChildAt(i)?.let { applyFrameRateRecursive(it, fps) }
            }
        }
    } catch (_: Throwable) {
    }
}

fun applyWindowFrameRate(activity: Activity, targetFps: Int) {
    try {
        applyWindowLayoutParamsFrameRate(activity, targetFps)
        if (Build.VERSION.SDK_INT >= 35) {
            activity.window?.peekDecorView()?.let { decor ->
                applyFrameRateRecursive(decor, targetFps.toFloat())
            }
        }
    } catch (_: Throwable) {
    }
}

fun applyFrameRateToComposeView(composeView: View, activity: Activity, targetFps: Int) {
    try {
        applyWindowFrameRate(activity, targetFps)
        if (Build.VERSION.SDK_INT >= 35) {
            applyFrameRateRecursive(composeView, targetFps.toFloat())
        }
    } catch (_: Throwable) {
    }
}

@Composable
fun BindFrameRateLock(targetFps: TargetFps) {
    val context = LocalContext.current
    val composeView = LocalView.current
    val activity = context as? Activity

    LaunchedEffect(activity, composeView, targetFps) {
        if (activity != null) {
            applyFrameRateToComposeView(composeView, activity, targetFps.fps)
            composeView.post {
                applyFrameRateToComposeView(composeView, activity, targetFps.fps)
            }
        }
    }

    SideEffect {
        if (activity != null && Build.VERSION.SDK_INT >= 35) {
            applyFrameRateRecursive(composeView, targetFps.fps.toFloat())
            activity.window?.peekDecorView()?.let { applyFrameRateRecursive(it, targetFps.fps.toFloat()) }
        }
    }

    DisposableEffect(activity, composeView, targetFps) {
        if (activity == null) return@DisposableEffect onDispose {}

        val owner = context as? LifecycleOwner
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                applyFrameRateToComposeView(composeView, activity, AppPreferences.targetFps.value.fps)
            }
        }
        runCatching { owner?.lifecycle?.addObserver(lifecycleObserver) }

        val minDrawIntervalNs = when (targetFps) {
            TargetFps.FPS_30 -> 27_500_000L
            TargetFps.FPS_60 -> 13_500_000L
            TargetFps.FPS_120 -> 0L
        }

        val preDrawListener = object : ViewTreeObserver.OnPreDrawListener {
            private var lastDrawNs = 0L
            private var skippedConsecutive = 0

            override fun onPreDraw(): Boolean {
                if (Build.VERSION.SDK_INT >= 35) {
                    val rate = targetFps.fps.toFloat()
                    applyFrameRateRecursive(composeView, rate)
                    activity.window?.peekDecorView()?.let { applyFrameRateRecursive(it, rate) }
                }

                val nowNs = System.nanoTime()
                if (minDrawIntervalNs > 0L && lastDrawNs > 0L) {
                    val elapsedNs = nowNs - lastDrawNs
                    if (elapsedNs < minDrawIntervalNs && skippedConsecutive < 5) {
                        skippedConsecutive++
                        return false
                    }
                }
                skippedConsecutive = 0
                lastDrawNs = nowNs
                AppFrameRateTracker.recordFrame(nowNs)
                return true
            }
        }

        runCatching {
            val vto = composeView.viewTreeObserver
            if (vto.isAlive) vto.addOnPreDrawListener(preDrawListener)
        }

        onDispose {
            runCatching { owner?.lifecycle?.removeObserver(lifecycleObserver) }
            runCatching {
                if (composeView.viewTreeObserver.isAlive) {
                    composeView.viewTreeObserver.removeOnPreDrawListener(preDrawListener)
                }
            }
        }
    }
}

private fun readActiveDisplayHz(context: Context): Int {
    return try {
        val dm = context.getSystemService(DisplayManager::class.java)
        val display = runCatching { (context as? Activity)?.display }.getOrNull()
            ?: dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val rate = display?.refreshRate ?: display?.mode?.refreshRate ?: 60f
        rate.roundToInt().coerceAtLeast(1)
    } catch (_: Throwable) {
        60
    }
}

@Composable
fun rememberFrameRateTelemetry(targetFps: TargetFps): Pair<Int, Int> {
    val context = LocalContext.current
    val composeView = LocalView.current
    var appFps by remember { mutableIntStateOf(0) }
    var displayHz by remember { mutableIntStateOf(readActiveDisplayHz(context)) }

    DisposableEffect(context) {
        val dm = runCatching { context.getSystemService(DisplayManager::class.java) }.getOrNull()
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                displayHz = readActiveDisplayHz(context)
            }

            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) {
                displayHz = readActiveDisplayHz(context)
            }
        }
        runCatching { dm?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper())) }
        onDispose { runCatching { dm?.unregisterDisplayListener(displayListener) } }
    }

    LaunchedEffect(composeView, targetFps) {
        var lastReportMs = SystemClock.uptimeMillis()
        while (isActive) {
            withFrameNanos {
                runCatching { composeView.invalidate() }
            }
            val nowMs = SystemClock.uptimeMillis()
            if (nowMs - lastReportMs >= 450L) {
                appFps = AppFrameRateTracker.measureAppFps()
                displayHz = readActiveDisplayHz(context)
                lastReportMs = nowMs
            }
        }
    }

    return appFps to displayHz
}

// ------------------------------------------------------------
// AGSL iOS 26 Liquid Glass Shader (16-Sample Vogel Disk Blur + Meniscus Refraction)
// Applicato ESCLUSIVAMENTE al backdrop/vetro sottostante per mantenere nitidezza totale di testi e stemmi.
// ------------------------------------------------------------

private const val IOS_LIQUID_GLASS_VOGEL16_AGSL = """
uniform shader composable;
uniform float4 rect0;
uniform float4 rect1;
uniform float4 rect2;
uniform float4 rect3;
uniform float4 rect4;
uniform float4 rect5;
uniform float radius0;
uniform float radius1;
uniform float radius2;
uniform float radius3;
uniform float radius4;
uniform float radius5;
uniform float style0;
uniform float style1;
uniform float style2;
uniform float style3;
uniform float style4;
uniform float style5;
uniform float density;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r, r);
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0, 0.0))) - r;
}

float ign(float2 p) {
    return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
}

float2 snellShift(float2 n, float sinA, float cosA, float eta) {
    float sin2T = eta * eta * sinA * sinA;
    float cosT = sqrt(max(1.0 - sin2T, 0.0001));
    float k = eta * cosA - cosT;
    float tz = max(eta - k * cosA, 0.25);
    return n * ((k * sinA) / tz);
}

float evalShapeSdf(float2 fragCoord, float4 r, float rad) {
    float2 c = 0.5 * (r.xy + r.zw);
    float2 h = max(0.5 * (r.zw - r.xy), float2(2.0, 2.0));
    float cr = clamp(rad, 1.0, min(h.x, h.y));
    return sdRoundBox(fragCoord - c, h, cr);
}

float evalDropShadow(float2 fragCoord, float4 r, float rad, float style, float dpx) {
    float2 c = 0.5 * (r.xy + r.zw) + float2(0.0, 4.5 * dpx);
    float2 h = max(0.5 * (r.zw - r.xy), float2(2.0, 2.0));
    float cr = clamp(rad, 1.0, min(h.x, h.y));
    float sd = sdRoundBox(fragCoord - c, h, cr);
    float spread = style >= 1.85 ? 18.0 * dpx : 12.0 * dpx;
    float strength = style >= 1.85 ? 0.34 : 0.22;
    return (1.0 - smoothstep(0.0, max(spread, 1.0), max(sd, 0.0))) * strength;
}

float3 sampleVogelDisk16(float2 center, float blurRad, float seedAngle) {
    float3 acc = float3(0.0, 0.0, 0.0);
    float wSum = 0.0;
    float goldenAngle = 2.39996323;
    for (int i = 0; i < 16; i++) {
        float fi = float(i);
        float rNorm = sqrt((fi + 0.5) / 16.0);
        float theta = fi * goldenAngle + seedAngle;
        float2 offset = float2(cos(theta), sin(theta)) * (rNorm * blurRad);
        half4 s = composable.eval(center + offset);
        float w = (1.15 - 0.35 * rNorm) * float(s.a);
        acc += float3(s.rgb) * (1.15 - 0.35 * rNorm);
        wSum += w;
    }
    if (wSum <= 0.001) {
        return float3(composable.eval(center).rgb);
    }
    return acc / wSum;
}

half4 main(float2 fragCoord) {
    float dpx = max(density, 0.5);
    float pad = 22.0 * dpx;
    float bestD = 1000000.0;
    float4 bestRect = float4(0.0, 0.0, 0.0, 0.0);
    float bestRad = 1.0;
    float bestStyle = 0.0;
    float shadowAcc = 0.0;

    if (style0 > 0.01 && rect0.z > rect0.x + 2.0 && rect0.w > rect0.y + 2.0 &&
        fragCoord.x >= rect0.x - pad && fragCoord.x <= rect0.z + pad &&
        fragCoord.y >= rect0.y - pad && fragCoord.y <= rect0.w + pad) {
        float d = evalShapeSdf(fragCoord, rect0, radius0);
        shadowAcc = max(shadowAcc, evalDropShadow(fragCoord, rect0, radius0, style0, dpx));
        if (d < bestD) { bestD = d; bestRect = rect0; bestRad = radius0; bestStyle = style0; }
    }
    if (style1 > 0.01 && rect1.z > rect1.x + 2.0 && rect1.w > rect1.y + 2.0 &&
        fragCoord.x >= rect1.x - pad && fragCoord.x <= rect1.z + pad &&
        fragCoord.y >= rect1.y - pad && fragCoord.y <= rect1.w + pad) {
        float d = evalShapeSdf(fragCoord, rect1, radius1);
        shadowAcc = max(shadowAcc, evalDropShadow(fragCoord, rect1, radius1, style1, dpx));
        if (d < bestD) { bestD = d; bestRect = rect1; bestRad = radius1; bestStyle = style1; }
    }
    if (style2 > 0.01 && rect2.z > rect2.x + 2.0 && rect2.w > rect2.y + 2.0 &&
        fragCoord.x >= rect2.x - pad && fragCoord.x <= rect2.z + pad &&
        fragCoord.y >= rect2.y - pad && fragCoord.y <= rect2.w + pad) {
        float d = evalShapeSdf(fragCoord, rect2, radius2);
        shadowAcc = max(shadowAcc, evalDropShadow(fragCoord, rect2, radius2, style2, dpx));
        if (d < bestD) { bestD = d; bestRect = rect2; bestRad = radius2; bestStyle = style2; }
    }
    if (style3 > 0.01 && rect3.z > rect3.x + 2.0 && rect3.w > rect3.y + 2.0 &&
        fragCoord.x >= rect3.x - pad && fragCoord.x <= rect3.z + pad &&
        fragCoord.y >= rect3.y - pad && fragCoord.y <= rect3.w + pad) {
        float d = evalShapeSdf(fragCoord, rect3, radius3);
        shadowAcc = max(shadowAcc, evalDropShadow(fragCoord, rect3, radius3, style3, dpx));
        if (d < bestD) { bestD = d; bestRect = rect3; bestRad = radius3; bestStyle = style3; }
    }
    if (style4 > 0.01 && rect4.z > rect4.x + 2.0 && rect4.w > rect4.y + 2.0 &&
        fragCoord.x >= rect4.x - pad && fragCoord.x <= rect4.z + pad &&
        fragCoord.y >= rect4.y - pad && fragCoord.y <= rect4.w + pad) {
        float d = evalShapeSdf(fragCoord, rect4, radius4);
        shadowAcc = max(shadowAcc, evalDropShadow(fragCoord, rect4, radius4, style4, dpx));
        if (d < bestD) { bestD = d; bestRect = rect4; bestRad = radius4; bestStyle = style4; }
    }
    if (style5 > 0.01 && rect5.z > rect5.x + 2.0 && rect5.w > rect5.y + 2.0 &&
        fragCoord.x >= rect5.x - pad && fragCoord.x <= rect5.z + pad &&
        fragCoord.y >= rect5.y - pad && fragCoord.y <= rect5.w + pad) {
        float d = evalShapeSdf(fragCoord, rect5, radius5);
        shadowAcc = max(shadowAcc, evalDropShadow(fragCoord, rect5, radius5, style5, dpx));
        if (d <= 0.75 || d < bestD) { bestD = d; bestRect = rect5; bestRad = radius5; bestStyle = style5; }
    }

    half4 baseHalf = composable.eval(fragCoord);
    if (baseHalf.a < 0.001) {
        return baseHalf;
    }

    float baseAlpha = float(baseHalf.a);
    float3 outsideRgb = float3(baseHalf.rgb) * (1.0 - shadowAcc);
    if (bestStyle <= 0.01 || bestD >= 0.75) {
        return half4(half3(outsideRgb), baseHalf.a);
    }

    float2 c = 0.5 * (bestRect.xy + bestRect.zw);
    float2 halfSize = max(0.5 * (bestRect.zw - bestRect.xy), float2(2.0, 2.0));
    float rad = clamp(bestRad, 1.0, min(halfSize.x, halfSize.y));
    float2 p = fragCoord - c;

    float eps = 1.25;
    float gx = sdRoundBox(p + float2(eps, 0.0), halfSize, rad) - sdRoundBox(p - float2(eps, 0.0), halfSize, rad);
    float gy = sdRoundBox(p + float2(0.0, eps), halfSize, rad) - sdRoundBox(p - float2(0.0, eps), halfSize, rad);
    float2 grad = float2(gx, gy);
    float gradLen = length(grad);
    float2 n = gradLen > 0.0001 ? (grad / gradLen) : float2(0.0, -1.0);

    float minHalf = min(halfSize.x, halfSize.y);
    float distIn = max(-bestD, 0.0);
    float maxBezel = max(minHalf * 0.85, 1.0);
    float minBezel = min(2.0 * dpx, maxBezel);
    float bezel = clamp(16.0 * dpx, minBezel, maxBezel);
    float t = clamp(distIn / bezel, 0.0, 1.0);
    float u = 1.0 - t;
    float sinA = clamp(pow(max(u, 0.0001), 1.65), 0.0, 0.985);
    float z = sqrt(max(1.0 - sinA * sinA, 0.0001));

    float pressBoost = (bestStyle > 1.0 && bestStyle < 1.8)
        ? clamp((bestStyle - 1.0) * 2.0, 0.0, 1.0)
        : 0.0;
    float isPopover = (bestStyle >= 1.8 && bestStyle < 2.5) ? 1.0 : 0.0;
    float isModal = bestStyle >= 2.5 ? 1.0 : 0.0;

    float blurRad = mix(5.2, 2.4, pressBoost) * dpx;
    if (isPopover > 0.5) blurRad = 7.0 * dpx;
    if (isModal > 0.5) blurRad = 8.4 * dpx;

    float zoomAmt = mix(2.2, 4.0, pressBoost) * dpx;
    if (isModal > 0.5 || isPopover > 0.5) zoomAmt = 1.6 * dpx;

    float refractAmt = mix(14.0, 20.0, pressBoost) * dpx;
    float2 localNorm = p / max(halfSize, float2(1.0, 1.0));
    float2 centerLens = -localNorm * zoomAmt * z;
    float2 posG = fragCoord + centerLens + snellShift(n, sinA, z, 1.0 / 1.52) * refractAmt;

    float seedAngle = ign(fragCoord) * 6.2831853;
    float3 rgb = (blurRad <= 0.6)
        ? float3(composable.eval(posG).rgb)
        : sampleVogelDisk16(posG, blurRad, seedAngle);

    // Dispersione cromatica RGB lungo il menisco perimetrale
    if (t < 0.78) {
        float2 posR = fragCoord + centerLens + snellShift(n, sinA, z, 1.0 / 1.38) * refractAmt;
        float2 posB = fragCoord + centerLens + snellShift(n, sinA, z, 1.0 / 1.70) * refractAmt;
        half4 sR = composable.eval(posR);
        half4 sB = composable.eval(posB);
        float chromaFade = 1.0 - smoothstep(0.04, 0.78, t);
        float chromaMix = chromaFade * mix(0.46, 0.82, pressBoost);
        if (sR.a > 0.1) rgb.r = mix(rgb.r, float(sR.r) / float(sR.a), chromaMix);
        if (sB.a > 0.1) rgb.b = mix(rgb.b, float(sB.b) / float(sB.a), chromaMix);
    }

    // Vibrancy iOS 26 + Tinta vetro scura calibrata
    float luma = dot(rgb, float3(0.299, 0.587, 0.114));
    float satBoost = mix(1.28, 1.38, pressBoost);
    rgb = mix(float3(luma, luma, luma), rgb, satBoost);

    float3 tintColor = (isModal > 0.5 || isPopover > 0.5)
        ? float3(0.045, 0.055, 0.088)
        : float3(0.058, 0.068, 0.108);
    float tintAlpha = mix(0.32, 0.22, pressBoost);
    if (isPopover > 0.5) tintAlpha = 0.48;
    if (isModal > 0.5) tintAlpha = 0.56;
    rgb = mix(rgb, tintColor, tintAlpha);

    // Sheen superiore + caustica inferiore
    float normY = clamp(p.y / max(halfSize.y, 1.0), -1.0, 1.0);
    float topGlaze = (1.0 - smoothstep(-1.0, 0.28, normY)) * mix(0.065, 0.11, pressBoost);
    float botCaustic = smoothstep(0.45, 1.0, normY) * 0.028;
    rgb += float3(topGlaze + botCaustic, topGlaze + botCaustic, topGlaze + botCaustic);

    // Riflesso speculare Fresnel affilato (~1.3dp)
    float2 keyLight = float2(-0.5594, -0.8289);
    float2 backLight = float2(0.5594, 0.8289);
    float specKey = pow(max(dot(n, keyLight), 0.0001), 2.2);
    float specBack = pow(max(dot(n, backLight), 0.0001), 2.8) * 0.58;
    float rimDir = specKey + specBack;
    float fresnel = pow(max(1.0 - z, 0.0001), 2.2);

    float hairline = 1.0 - smoothstep(0.0, 1.30 * dpx, distIn);
    float innerHalo = (1.0 - smoothstep(0.0, 5.2 * dpx, distIn)) * (0.05 + 0.12 * fresnel);
    float lumaLift = 0.78 + 0.48 * clamp(luma, 0.0, 1.0);
    float rimBright = mix(0.90, 1.22, pressBoost) * lumaLift;
    float rimAdd = hairline * (0.18 + 0.74 * rimDir) * rimBright + innerHalo * (0.25 + 0.75 * specKey);

    float3 glassRgb = clamp(rgb + float3(rimAdd, rimAdd, rimAdd), float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0));
    float aa = 1.0 - smoothstep(-0.75, 0.75, bestD);
    float3 finalRgb = mix(outsideRgb, glassRgb, aa);

    return half4(half3(finalRgb * baseAlpha), baseHalf.a);
}
"""

data class GlassShapeSpec(
    val rect: Rect = Rect.Zero,
    val cornerRadiusPx: Float = 0f,
    val style: Float = 0f
)

private fun GlassShapeSpec.isRenderable(): Boolean {
    return style > 0.01f && !rect.isEmpty && (rect.right - rect.left) > 2f && (rect.bottom - rect.top) > 2f
}

private fun safeBlurRenderEffect(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || radiusPx <= 0.5f) return null
    return try {
        RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
    } catch (_: Throwable) {
        null
    }
}

@Composable
fun rememberLiquidGlassRenderEffect(
    shape0: GlassShapeSpec = GlassShapeSpec(),
    shape1: GlassShapeSpec = GlassShapeSpec(),
    shape2: GlassShapeSpec = GlassShapeSpec(),
    shape3: GlassShapeSpec = GlassShapeSpec(),
    shape4: GlassShapeSpec = GlassShapeSpec(),
    shape5: GlassShapeSpec = GlassShapeSpec(),
    densityPx: Float
): androidx.compose.ui.graphics.RenderEffect? {
    val context = LocalContext.current
    val shaderSafeMode by AppPreferences.shaderSafeMode.collectAsState()

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        SideEffect { LiquidGlassDiagnostics.updateStatus("Richiede Android 13+") }
        return null
    }
    if (shaderSafeMode) {
        SideEffect { LiquidGlassDiagnostics.updateStatus("Safe Mode (fallback)") }
        return null
    }

    val compiledPair = remember(shaderSafeMode) {
        if (!LiquidGlassDiagnostics.shaderFrameVerified) {
            AppPreferences.markShaderPendingFrameSync(context, true)
        }
        try {
            RuntimeShader(IOS_LIQUID_GLASS_VOGEL16_AGSL).also {
                if (!LiquidGlassDiagnostics.shaderFrameVerified) {
                    AppPreferences.markShaderPendingFrameSync(context, false)
                }
            } to "AGSL Vogel16 OK"
        } catch (t: Throwable) {
            AppPreferences.markShaderPendingFrameSync(context, false)
            val detail = "${t.javaClass.simpleName}: ${t.message ?: "errore sconosciuto"}"
            Log.e("LiquidGlass", "RuntimeShader failed: $detail", t)
            null to detail
        }
    }

    val compiledShader = compiledPair.first
    val anyActive = shape0.isRenderable() || shape1.isRenderable() || shape2.isRenderable() ||
        shape3.isRenderable() || shape4.isRenderable() || shape5.isRenderable()

    val resultPair = remember(compiledShader, shape0, shape1, shape2, shape3, shape4, shape5, densityPx, anyActive) {
        if (compiledShader == null) {
            val fallback = if (shape5.style >= 2.5f) safeBlurRenderEffect(20f) else null
            fallback to compiledPair.second
        } else if (!anyActive) {
            null to "AGSL Vogel16 OK"
        } else {
            try {
                if (!LiquidGlassDiagnostics.shaderFrameVerified) {
                    AppPreferences.markShaderPendingFrameSync(context, true)
                }
                compiledShader.setFloatUniform("rect0", shape0.rect.left, shape0.rect.top, shape0.rect.right, shape0.rect.bottom)
                compiledShader.setFloatUniform("rect1", shape1.rect.left, shape1.rect.top, shape1.rect.right, shape1.rect.bottom)
                compiledShader.setFloatUniform("rect2", shape2.rect.left, shape2.rect.top, shape2.rect.right, shape2.rect.bottom)
                compiledShader.setFloatUniform("rect3", shape3.rect.left, shape3.rect.top, shape3.rect.right, shape3.rect.bottom)
                compiledShader.setFloatUniform("rect4", shape4.rect.left, shape4.rect.top, shape4.rect.right, shape4.rect.bottom)
                compiledShader.setFloatUniform("rect5", shape5.rect.left, shape5.rect.top, shape5.rect.right, shape5.rect.bottom)
                compiledShader.setFloatUniform("radius0", shape0.cornerRadiusPx.coerceAtLeast(1f))
                compiledShader.setFloatUniform("radius1", shape1.cornerRadiusPx.coerceAtLeast(1f))
                compiledShader.setFloatUniform("radius2", shape2.cornerRadiusPx.coerceAtLeast(1f))
                compiledShader.setFloatUniform("radius3", shape3.cornerRadiusPx.coerceAtLeast(1f))
                compiledShader.setFloatUniform("radius4", shape4.cornerRadiusPx.coerceAtLeast(1f))
                compiledShader.setFloatUniform("radius5", shape5.cornerRadiusPx.coerceAtLeast(1f))
                compiledShader.setFloatUniform("style0", shape0.style)
                compiledShader.setFloatUniform("style1", shape1.style)
                compiledShader.setFloatUniform("style2", shape2.style)
                compiledShader.setFloatUniform("style3", shape3.style)
                compiledShader.setFloatUniform("style4", shape4.style)
                compiledShader.setFloatUniform("style5", shape5.style)
                compiledShader.setFloatUniform("density", densityPx.coerceAtLeast(0.5f))
                RenderEffect.createRuntimeShaderEffect(compiledShader, "composable").asComposeRenderEffect() to "AGSL Vogel16 OK"
            } catch (t: Throwable) {
                AppPreferences.markShaderPendingFrameSync(context, false)
                val detail = "${t.javaClass.simpleName}: ${t.message ?: "errore uniform"}"
                Log.e("LiquidGlass", "RenderEffect update failed: $detail", t)
                val fallback = if (shape5.style >= 2.5f) safeBlurRenderEffect(20f) else null
                fallback to detail
            }
        }
    }

    val effect = resultPair.first
    LaunchedEffect(effect, shaderSafeMode) {
        if (!shaderSafeMode && effect != null && !LiquidGlassDiagnostics.shaderFrameVerified) {
            withFrameNanos { }
            withFrameNanos { }
            LiquidGlassDiagnostics.shaderFrameVerified = true
            AppPreferences.markShaderPendingFrameSync(context, false)
        }
    }

    SideEffect { LiquidGlassDiagnostics.updateStatus(resultPair.second) }
    return effect
}

fun Modifier.reportBoundsInRoot(onBounds: (Rect) -> Unit): Modifier =
    this.onGloballyPositioned { coords -> onBounds(coords.boundsInRoot()) }

fun Modifier.iosGlassSurfaceBorder(
    shape: Shape,
    elevated: Boolean = false,
    pressed: Boolean = false,
    tintColor: Color = Color.Transparent
): Modifier = this
    .clip(shape)
    .then(if (tintColor != Color.Transparent) Modifier.background(tintColor, shape) else Modifier)
    .background(
        Brush.verticalGradient(
            0.0f to Color.White.copy(alpha = when {
                pressed -> 0.20f
                elevated -> 0.16f
                else -> 0.09f
            }),
            0.45f to Color.White.copy(alpha = 0.03f),
            1.0f to Color.White.copy(alpha = 0.07f)
        )
    )
    .border(
        width = if (pressed) 1.3.dp else 1.0.dp,
        brush = Brush.linearGradient(
            0.0f to Color.White.copy(alpha = if (pressed) 0.90f else if (elevated) 0.68f else 0.45f),
            0.5f to Color.White.copy(alpha = 0.12f),
            1.0f to Color.White.copy(alpha = 0.28f)
        ),
        shape = shape
    )

fun Modifier.iosGlassFallbackSurface(
    active: Boolean,
    shape: Shape,
    tintAlpha: Float = 0.48f
): Modifier = if (!active) {
    this
} else {
    this
        .clip(shape)
        .background(Color(0xFF0E1422).copy(alpha = tintAlpha), shape)
        .border(1.0.dp, Color.White.copy(alpha = 0.34f), shape)
}

@Composable
fun LiquidFootballBackdrop(
    homeAccentHex: String,
    awayAccentHex: String
) {
    val homeColor = remember(homeAccentHex) {
        runCatching { Color(android.graphics.Color.parseColor(homeAccentHex)) }
            .getOrDefault(Color(0xFF2563EB))
    }
    val awayColor = remember(awayAccentHex) {
        runCatching { Color(android.graphics.Color.parseColor(awayAccentHex)) }
            .getOrDefault(Color(0xFFEC4899))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF060913),
                        Color(0xFF070B16),
                        Color(0xFF04060B)
                    )
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val r1 = (w * 0.92f).coerceAtLeast(1f)
            val r2 = (w * 0.95f).coerceAtLeast(1f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        homeColor.copy(alpha = 0.56f),
                        homeColor.copy(alpha = 0.18f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.14f, h * 0.18f),
                    radius = r1
                ),
                center = Offset(w * 0.14f, h * 0.18f),
                radius = r1
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        awayColor.copy(alpha = 0.52f),
                        awayColor.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.86f, h * 0.72f),
                    radius = r2
                ),
                center = Offset(w * 0.86f, h * 0.72f),
                radius = r2
            )

            // Fascio di rifrazione stile stadio serale
            rotate(degrees = -24f, pivot = Offset(w * 0.5f, h * 0.25f)) {
                val beamH = (h * 0.18f).coerceAtLeast(2f)
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.30f to Color(0xFF22C55E).copy(alpha = 0.28f),
                        0.50f to Color(0xFF38BDF8).copy(alpha = 0.52f),
                        0.75f to Color(0xFF6366F1).copy(alpha = 0.26f),
                        1.0f to Color.Transparent
                    ),
                    topLeft = Offset(-w * 0.25f, h * 0.08f),
                    size = androidx.compose.ui.geometry.Size(w * 1.6f, beamH)
                )
            }
        }
    }
}
