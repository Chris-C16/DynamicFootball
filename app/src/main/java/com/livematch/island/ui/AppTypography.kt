package com.livematch.island.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.livematch.island.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalTextApi::class)
private fun buildVariableFontFamily(fontResId: Int): FontFamily {
    return FontFamily(
        Font(
            resId = fontResId,
            weight = FontWeight.Normal,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(400))
        ),
        Font(
            resId = fontResId,
            weight = FontWeight.Medium,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(500))
        ),
        Font(
            resId = fontResId,
            weight = FontWeight.SemiBold,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(600))
        ),
        Font(
            resId = fontResId,
            weight = FontWeight.Bold,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(700))
        ),
        Font(
            resId = fontResId,
            weight = FontWeight.ExtraBold,
            style = FontStyle.Normal,
            variationSettings = FontVariation.Settings(FontVariation.weight(800))
        )
    )
}

@Composable
fun rememberDynamicFont(): FontFamily {
    val context = LocalContext.current
    val family by produceState<FontFamily>(initialValue = FontFamily.SansSerif) {
        val resolved = withContext(Dispatchers.IO) {
            try {
                // 1. Priorità a sf_pro.ttf se aggiunto manualmente in res/font/
                val sfProId = context.resources.getIdentifier("sf_pro", "font", context.packageName)
                if (sfProId != 0) {
                    runCatching { return@withContext buildVariableFontFamily(sfProId) }
                }

                // 2. Fallback su Inter Variable incluso in res/font/inter_variable.ttf
                runCatching { return@withContext buildVariableFontFamily(R.font.inter_variable) }

                // 3. Fallback sicuro di sistema
                FontFamily.SansSerif
            } catch (_: Throwable) {
                FontFamily.SansSerif
            }
        }
        value = resolved
    }
    return family
}
