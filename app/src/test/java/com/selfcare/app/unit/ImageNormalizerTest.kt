package com.selfcare.app.unit

import com.selfcare.app.domain.cv.ImageNormalizer
import com.selfcare.app.domain.cv.PixelRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ImageNormalizerTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun `normalizeWhiteBalance reduces warm color cast and clamps gains within 0_82 to 1_22`() {
        val w = 16
        val h = 16
        // Strong warm/yellowish cast (R=200, G=150, B=90) -> meanGray = 146.67
        val castPixel = argb(200, 150, 90)
        val pixels = IntArray(w * h) { castPixel }

        val normalized = ImageNormalizer.normalizeWhiteBalance(pixels, w, h)
        val outPx = normalized[0]
        val outR = (outPx ushr 16) and 0xFF
        val outG = (outPx ushr 8) and 0xFF
        val outB = outPx and 0xFF

        // Raw R gain would be 146.67/200 = 0.733; damped (0.40) = 0.893 (within [0.82, 1.22])
        // Raw B gain would be 146.67/90 = 1.630; damped (0.40) = 1.252 -> clamped to 1.22!
        assertTrue("Expected R to decrease toward neutral, was $outR", outR < 200)
        assertTrue("Expected B gain clamped at maxGain=1.22 (<=111), was $outB", outB in 108..111)
        assertTrue("Expected R gain >= minGain=0.82 (>=164), was $outR", outR >= 164)
        assertEquals("Expected channel spread to shrink", true, (outR - outB) < (200 - 90))

        // Verify extreme channel dominance still respects explicit min/max gain clamp [0.82, 1.22]
        val extremePixels = IntArray(w * h) { argb(240, 20, 20) }
        val extremeOut = ImageNormalizer.normalizeWhiteBalance(
            pixels = extremePixels,
            width = w,
            height = h,
            damping = 1.0f
        )[0]
        val exR = (extremeOut ushr 16) and 0xFF
        val exB = extremeOut and 0xFF
        assertTrue("Extreme R clamped at 0.82*240≈197, was $exR", abs(exR - 197) <= 2)
        assertTrue("Extreme B clamped at 1.22*20≈24, was $exB", abs(exB - 24) <= 2)
    }

    @Test
    fun `estimateLaplacianSharpness separates blurred from sharp edges`() {
        val w = 32
        val h = 32
        val roi = PixelRect(0, 0, w, h)

        // Smooth / blurred gradient has near-zero Laplacian variance
        val smooth = IntArray(w * h) { idx ->
            val x = idx % w
            val v = 100 + x * 2
            argb(v, v, v)
        }
        val blurVariance = ImageNormalizer.estimateLaplacianSharpness(smooth, w, h, roi)
        assertTrue("Expected low Laplacian variance for smooth frame, got $blurVariance", blurVariance < 2f)

        // Crisp alternating edge pattern exceeds MIN_SHARPNESS_VARIANCE
        val sharp = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val v = if ((x / 2 + y / 2) % 2 == 0) 210 else 120
            argb(v, v, v)
        }
        val sharpVariance = ImageNormalizer.estimateLaplacianSharpness(sharp, w, h, roi)
        assertTrue(
            "Expected sharp edge variance >= ${ImageNormalizer.MIN_SHARPNESS_VARIANCE}, got $sharpVariance",
            sharpVariance >= ImageNormalizer.MIN_SHARPNESS_VARIANCE
        )
    }

    @Test
    fun `isSpecularGlare detects high luminance low chroma pixels and computes ratio`() {
        // Pure highlight / specular glare: L* > 90, low chroma
        assertTrue(ImageNormalizer.isSpecularGlare(argb(248, 246, 245)))
        // Matte normal skin tone: lower L* and higher chroma
        assertFalse(ImageNormalizer.isSpecularGlare(argb(210, 165, 145)))
        // Bright saturated color (high L* or high chroma) should not classify as white specular glare
        assertFalse(ImageNormalizer.isSpecularGlare(argb(255, 220, 120)))

        val w = 10
        val h = 10
        val roi = PixelRect(0, 0, w, h)
        val pixels = IntArray(w * h) { idx ->
            if (idx < 25) argb(250, 248, 246) else argb(205, 165, 145)
        }
        val ratio = ImageNormalizer.computeSpecularGlareRatio(pixels, w, h, roi)
        assertEquals(0.25f, ratio, 0.01f)
    }
}
