package com.selfcare.app.unit

import com.selfcare.app.domain.cv.FaceBlemishZone
import com.selfcare.app.domain.cv.FaceMetricCalculator
import com.selfcare.app.domain.cv.PixelRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceMetricCalculatorTest {

    @Test
    fun rgbToLabMatchesD65ReferenceColors() {
        val black = FaceMetricCalculator.rgbToLab(0, 0, 0)
        assertEquals(0f, black.l, 0.05f)
        assertEquals(0f, black.a, 0.05f)
        assertEquals(0f, black.b, 0.05f)

        val white = FaceMetricCalculator.rgbToLab(255, 255, 255)
        assertEquals(100f, white.l, 0.05f)
        assertEquals(0f, white.a, 0.05f)
        assertEquals(0f, white.b, 0.05f)

        val red = FaceMetricCalculator.rgbToLab(255, 0, 0)
        assertEquals(53.24f, red.l, 0.3f)
        assertEquals(80.09f, red.a, 0.5f)
        assertEquals(67.20f, red.b, 0.5f)
    }

    @Test
    fun underEyeDeltaLabReflectsDarkCirclesRelativeToCheekBaseline() {
        val width = 20
        val height = 20
        val skinColor = argb(215, 180, 155)
        val uniformPixels = IntArray(width * height) { skinColor }

        val leftUnderEye = PixelRect(2, 2, 7, 5)
        val rightUnderEye = PixelRect(12, 2, 17, 5)
        val leftCheek = PixelRect(2, 8, 7, 13)
        val rightCheek = PixelRect(12, 8, 17, 13)

        val uniformDelta = FaceMetricCalculator.computeUnderEyeDeltaLab(
            pixels = uniformPixels,
            width = width,
            height = height,
            leftUnderEyeRoi = leftUnderEye,
            rightUnderEyeRoi = rightUnderEye,
            leftCheekRoi = leftCheek,
            rightCheekRoi = rightCheek
        )
        assertEquals(0f, uniformDelta, 0.01f)

        val darkCirclePixels = uniformPixels.copyOf()
        val darkenedColor = argb(150, 120, 115)
        fillRect(darkCirclePixels, width, leftUnderEye, darkenedColor)
        fillRect(darkCirclePixels, width, rightUnderEye, darkenedColor)

        val darkenedDelta = FaceMetricCalculator.computeUnderEyeDeltaLab(
            pixels = darkCirclePixels,
            width = width,
            height = height,
            leftUnderEyeRoi = leftUnderEye,
            rightUnderEyeRoi = rightUnderEye,
            leftCheekRoi = leftCheek,
            rightCheekRoi = rightCheek
        )
        assertTrue("Expected noticeable positive delta for darkened under-eye, got $darkenedDelta", darkenedDelta > 15f)
    }

    @Test
    fun skinRednessIndexIncreasesWithErythema() {
        val width = 16
        val height = 16
        val roi = listOf(PixelRect(2, 2, 14, 14))

        val neutralGray = IntArray(width * height) { argb(140, 140, 140) }
        val normalSkin = IntArray(width * height) { argb(215, 180, 155) }
        val flushedSkin = IntArray(width * height) { argb(225, 125, 115) }

        val grayRedness = FaceMetricCalculator.computeSkinRednessIndex(neutralGray, width, height, roi)
        val normalRedness = FaceMetricCalculator.computeSkinRednessIndex(normalSkin, width, height, roi)
        val flushedRedness = FaceMetricCalculator.computeSkinRednessIndex(flushedSkin, width, height, roi)

        assertEquals(0f, grayRedness, 0.01f)
        assertTrue(normalRedness in 0.05f..0.35f)
        assertTrue(flushedRedness > normalRedness + 0.25f)
        assertTrue(flushedRedness <= 1f)
    }

    @Test
    fun skinTextureVarianceIgnoresSmoothGradientAndDetectsLocalRoughness() {
        val width = 20
        val height = 20
        val roi = listOf(PixelRect(2, 2, 18, 18))

        val uniformPixels = IntArray(width * height) { argb(180, 150, 130) }
        val uniformVariance = FaceMetricCalculator.computeSkinTextureVariance(uniformPixels, width, height, roi)
        assertEquals(0f, uniformVariance, 0.001f)

        val gradientPixels = IntArray(width * height) { idx ->
            val x = idx % width
            val c = 120 + x * 4
            argb(c, c, c)
        }
        val gradientVariance = FaceMetricCalculator.computeSkinTextureVariance(gradientPixels, width, height, roi)
        assertEquals(0f, gradientVariance, 0.01f)

        val roughPixels = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val c = if ((x + y) % 2 == 0) 190 else 130
            argb(c, c - 20, c - 30)
        }
        val roughVariance = FaceMetricCalculator.computeSkinTextureVariance(roughPixels, width, height, roi)
        assertTrue("Expected positive local texture variance, got $roughVariance", roughVariance > 10f)
    }

    @Test
    fun lipDrynessScoreDistinguishesSmoothFromRoughPatchyLips() {
        val width = 20
        val height = 12
        val lipRoi = PixelRect(2, 2, 18, 10)

        val smoothLip = IntArray(width * height) { argb(195, 115, 115) }
        val smoothScore = FaceMetricCalculator.computeLipDrynessScore(smoothLip, width, height, lipRoi)
        assertEquals(0f, smoothScore, 0.001f)

        val chappedLip = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            if ((x + y) % 2 == 0) argb(230, 165, 160) else argb(135, 65, 70)
        }
        val chappedScore = FaceMetricCalculator.computeLipDrynessScore(chappedLip, width, height, lipRoi)
        assertTrue("Expected high lip dryness score for patchy/rough ROI, got $chappedScore", chappedScore > 0.5f)
        assertTrue(chappedScore <= 1f)
    }

    @Test
    fun tZoneShineScoreSeparatesMatteFromSpecularTZoneAndMasksGlareFromSkinMetrics() {
        val w = 32
        val h = 32
        val skinColor = argb(205, 168, 148)
        val glareColor = argb(252, 250, 248) // L* > 90, low chroma

        val foreheadRoi = PixelRect(4, 2, 28, 10)
        val noseRoi = PixelRect(12, 12, 20, 24)
        val leftCheek = PixelRect(2, 14, 10, 24)
        val rightCheek = PixelRect(22, 14, 30, 24)

        val mattePixels = IntArray(w * h) { skinColor }
        val matteScore = FaceMetricCalculator.computeTZoneShineScore(
            pixels = mattePixels,
            width = w,
            height = h,
            tZoneRois = listOf(foreheadRoi, noseRoi),
            cheekRois = listOf(leftCheek, rightCheek)
        )
        assertEquals(0f, matteScore, 0.01f)

        // Add specular shine across T-Zone while keeping cheeks matte
        val shinyPixels = mattePixels.copyOf()
        fillRect(shinyPixels, w, PixelRect(8, 3, 24, 9), glareColor)
        fillRect(shinyPixels, w, PixelRect(13, 13, 19, 22), glareColor)

        val shinyScore = FaceMetricCalculator.computeTZoneShineScore(
            pixels = shinyPixels,
            width = w,
            height = h,
            tZoneRois = listOf(foreheadRoi, noseRoi),
            cheekRois = listOf(leftCheek, rightCheek)
        )
        assertTrue("Expected elevated T-Zone shine score for specular T-Zone, got $shinyScore", shinyScore > 0.55f)
        assertTrue(shinyScore <= 1f)

        // Specular glare masking: adding < 50% white glare spots inside a skin ROI should NOT dilute meanLab/redness
        val flushedSkin = argb(225, 125, 115)
        val testRoi = PixelRect(2, 2, 18, 18)
        val cleanFlushed = IntArray(w * h) { flushedSkin }
        val glareFlushed = cleanFlushed.copyOf()
        fillRect(glareFlushed, w, PixelRect(4, 4, 10, 10), glareColor) // ~14% of ROI

        val rednessClean = FaceMetricCalculator.computeSkinRednessIndex(cleanFlushed, w, h, listOf(testRoi))
        val rednessMasked = FaceMetricCalculator.computeSkinRednessIndex(glareFlushed, w, h, listOf(testRoi))
        assertEquals(rednessClean, rednessMasked, 0.02f)

        // Fallback when >= 85% of ROI is glare (<15% non-glare remains): still returns finite non-crashing values
        val mostlyGlare = IntArray(w * h) { glareColor }
        mostlyGlare[3 * w + 3] = flushedSkin
        val fallbackLab = FaceMetricCalculator.meanLab(mostlyGlare, w, h, testRoi)
        assertTrue(fallbackLab != null && fallbackLab.l > 90f)
    }

    @Test
    fun computeBlemishMetricsByZoneAttributesSpotsToAllFourZones() {
        val w = 40
        val h = 40
        val skinColor = argb(205, 168, 148)
        val spotColor = argb(198, 92, 90)
        val pixels = IntArray(w * h) { skinColor }

        val forehead = PixelRect(8, 2, 32, 12)
        val leftCheek = PixelRect(2, 14, 16, 26)
        val rightCheek = PixelRect(24, 14, 38, 26)
        val chin = PixelRect(12, 28, 28, 38)

        // Paint 1 spot on forehead, 2 on left cheek, 0 on right cheek, 1 on chin
        fillRect(pixels, w, PixelRect(18, 5, 22, 9), spotColor)
        fillRect(pixels, w, PixelRect(4, 16, 8, 20), spotColor)
        fillRect(pixels, w, PixelRect(10, 20, 14, 24), spotColor)
        fillRect(pixels, w, PixelRect(18, 31, 22, 35), spotColor)

        val metrics = FaceMetricCalculator.computeBlemishMetricsByZone(
            pixels = pixels,
            width = w,
            height = h,
            zonedRois = listOf(
                FaceBlemishZone.FOREHEAD to forehead,
                FaceBlemishZone.LEFT_CHEEK to leftCheek,
                FaceBlemishZone.RIGHT_CHEEK to rightCheek,
                FaceBlemishZone.CHIN to chin
            )
        )
        assertEquals(4, metrics.estimatedSpotCount)
        assertEquals(1, metrics.zoneCounts.forehead)
        assertEquals(2, metrics.zoneCounts.leftCheek)
        assertEquals(0, metrics.zoneCounts.rightCheek)
        assertEquals(1, metrics.zoneCounts.chin)
        assertEquals(4, metrics.zoneCounts.total)
    }

    private fun fillRect(pixels: IntArray, width: Int, rect: PixelRect, color: Int) {
        for (y in rect.top until rect.bottom) {
            for (x in rect.left until rect.right) {
                pixels[y * width + x] = color
            }
        }
    }

    private fun argb(r: Int, g: Int, b: Int): Int {
        return (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }
}
