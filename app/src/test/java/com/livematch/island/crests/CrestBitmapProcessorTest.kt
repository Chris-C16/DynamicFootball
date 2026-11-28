package com.livematch.island.crests

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrestBitmapProcessorTest {

    @Test
    fun `detects low-luminance dark crests below 0_24 threshold for contrast halo while skipping bright crests`() {
        // Inter Miami / Juventus style dark black/charcoal logo surrounded by transparent padding
        val darkPixels = IntArray(100) { idx ->
            when {
                idx < 40 -> 0x00000000 // transparent padding (ignored)
                idx < 85 -> 0xFF0A0A0C.toInt() // near-black primary crest body
                else -> 0xFFF472B6.toInt() // small accent
            }
        }
        val darkLum = CrestBitmapProcessor.computeAverageOpaqueLuminanceFromArgb(darkPixels)
        assertTrue("Expected dark luminance < 0.24, got $darkLum", darkLum < CrestBitmapProcessor.DARK_CREST_LUMINANCE_THRESHOLD)
        assertTrue(CrestBitmapProcessor.needsDarkCrestContrastHalo(darkPixels))

        // Bright crest (e.g. Real Madrid white/gold or Napoli sky blue)
        val brightPixels = IntArray(100) { idx ->
            when {
                idx < 40 -> 0x00000000
                idx < 80 -> 0xFFF8FAFC.toInt()
                else -> 0xFF38BDF8.toInt()
            }
        }
        val brightLum = CrestBitmapProcessor.computeAverageOpaqueLuminanceFromArgb(brightPixels)
        assertTrue("Expected bright luminance >= 0.24, got $brightLum", brightLum >= CrestBitmapProcessor.DARK_CREST_LUMINANCE_THRESHOLD)
        assertFalse(CrestBitmapProcessor.needsDarkCrestContrastHalo(brightPixels))
    }
}
