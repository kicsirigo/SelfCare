package com.selfcare.app.domain.cv

import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure-Kotlin image normalization, sharpness estimation, and specular glare detection
 * operating on ARGB pixel buffers so JVM unit tests run without Android platform Bitmap dependencies.
 */
object ImageNormalizer {

    const val DEFAULT_WB_DAMPING = 0.40f
    const val DEFAULT_WB_MIN_GAIN = 0.82f
    const val DEFAULT_WB_MAX_GAIN = 1.22f
    const val SPECULAR_L_THRESHOLD = 90f
    const val SPECULAR_CHROMA_THRESHOLD = 12f
    const val MIN_SHARPNESS_VARIANCE = 14f

    /**
     * Applies damped gray-world white-balance normalization estimated over [roi]
     * (or the full image when [roi] is null). Gains are damped toward 1.0 by [damping]
     * and clamped to [[minGain], [maxGain]] to reduce color casts without erasing erythema.
     */
    fun normalizeWhiteBalance(
        pixels: IntArray,
        width: Int,
        height: Int,
        roi: PixelRect? = null,
        damping: Float = DEFAULT_WB_DAMPING,
        minGain: Float = DEFAULT_WB_MIN_GAIN,
        maxGain: Float = DEFAULT_WB_MAX_GAIN
    ): IntArray {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return pixels.copyOf()
        }
        val bounds = (roi ?: PixelRect(0, 0, width, height)).clampTo(width, height)
        if (bounds.isEmpty) {
            return pixels.copyOf()
        }

        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var count = 0

        for (y in bounds.top until bounds.bottom) {
            val rowOffset = y * width
            for (x in bounds.left until bounds.right) {
                val px = pixels[rowOffset + x]
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
                count++
            }
        }
        if (count == 0) return pixels.copyOf()

        val meanR = (sumR / count).toFloat()
        val meanG = (sumG / count).toFloat()
        val meanB = (sumB / count).toFloat()
        val meanGray = (meanR + meanG + meanB) / 3f
        if (meanGray <= 1f) return pixels.copyOf()

        val effectiveDamping = damping.coerceIn(0f, 1f)
        val effectiveMin = minGain.coerceAtMost(maxGain)
        val effectiveMax = maxGain.coerceAtLeast(effectiveMin)

        val gainR = computeDampedGain(meanGray, meanR, effectiveDamping, effectiveMin, effectiveMax)
        val gainG = computeDampedGain(meanGray, meanG, effectiveDamping, effectiveMin, effectiveMax)
        val gainB = computeDampedGain(meanGray, meanB, effectiveDamping, effectiveMin, effectiveMax)

        val result = pixels.copyOf()
        val totalPixels = width * height
        for (i in 0 until totalPixels) {
            val px = pixels[i]
            val a = px ushr 24
            val r = (((px ushr 16) and 0xFF) * gainR).roundToInt().coerceIn(0, 255)
            val g = (((px ushr 8) and 0xFF) * gainG).roundToInt().coerceIn(0, 255)
            val b = ((px and 0xFF) * gainB).roundToInt().coerceIn(0, 255)
            result[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return result
    }

    /**
     * Estimates focus/sharpness via variance of the discrete 4-neighbor Laplacian
     * over 8-bit luminance (0..255) inside [roi] (or full frame if [roi] is null).
     */
    fun estimateLaplacianSharpness(
        pixels: IntArray,
        width: Int,
        height: Int,
        roi: PixelRect? = null
    ): Float {
        if (width < 3 || height < 3 || pixels.size < width * height) return 0f
        val bounds = (roi ?: PixelRect(0, 0, width, height)).clampTo(width, height)
        if (bounds.width < 3 || bounds.height < 3) return 0f

        var sum = 0.0
        var sumSq = 0.0
        var count = 0

        for (y in (bounds.top + 1) until (bounds.bottom - 1)) {
            val rowOffset = y * width
            val upOffset = (y - 1) * width
            val downOffset = (y + 1) * width
            for (x in (bounds.left + 1) until (bounds.right - 1)) {
                val center = luma255(pixels[rowOffset + x])
                val lap = 4f * center -
                    luma255(pixels[rowOffset + x - 1]) -
                    luma255(pixels[rowOffset + x + 1]) -
                    luma255(pixels[upOffset + x]) -
                    luma255(pixels[downOffset + x])
                val lapD = lap.toDouble()
                sum += lapD
                sumSq += lapD * lapD
                count++
            }
        }
        if (count == 0) return 0f
        val mean = sum / count
        return ((sumSq / count) - mean * mean).toFloat().coerceAtLeast(0f)
    }

    fun isSpecularGlare(argb: Int): Boolean =
        isSpecularGlare(FaceMetricCalculator.rgbToLab(argb))

    fun isSpecularGlare(lab: LabColor): Boolean =
        lab.l >= SPECULAR_L_THRESHOLD && hypot(lab.a, lab.b) <= SPECULAR_CHROMA_THRESHOLD

    fun computeSpecularGlareRatio(
        pixels: IntArray,
        width: Int,
        height: Int,
        roi: PixelRect
    ): Float {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return 0f
        val bounds = roi.clampTo(width, height)
        if (bounds.isEmpty) return 0f

        var glareCount = 0
        var totalCount = 0
        for (y in bounds.top until bounds.bottom) {
            val rowOffset = y * width
            for (x in bounds.left until bounds.right) {
                if (isSpecularGlare(pixels[rowOffset + x])) {
                    glareCount++
                }
                totalCount++
            }
        }
        if (totalCount == 0) return 0f
        return (glareCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
    }

    private fun computeDampedGain(
        meanGray: Float,
        channelMean: Float,
        damping: Float,
        minGain: Float,
        maxGain: Float
    ): Float {
        if (channelMean <= 1e-3f) return 1f
        val rawGain = meanGray / channelMean
        return (1f + damping * (rawGain - 1f)).coerceIn(minGain, maxGain)
    }

    private fun luma255(argb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }
}
