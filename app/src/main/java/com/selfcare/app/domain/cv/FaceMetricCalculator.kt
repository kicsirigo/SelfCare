package com.selfcare.app.domain.cv

import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Axis-aligned pixel rectangle in image coordinates ([left, right) x [top, bottom)).
 */
data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun clampTo(imageWidth: Int, imageHeight: Int): PixelRect {
        val clampedLeft = left.coerceIn(0, imageWidth)
        val clampedTop = top.coerceIn(0, imageHeight)
        val clampedRight = right.coerceIn(clampedLeft, imageWidth)
        val clampedBottom = bottom.coerceIn(clampedTop, imageHeight)
        return PixelRect(clampedLeft, clampedTop, clampedRight, clampedBottom)
    }
}

/**
 * Perceptually uniform CIELAB (D65) color value.
 */
data class LabColor(
    val l: Float,
    val a: Float,
    val b: Float
)

/**
 * Multi-zone hair & scalp analysis metrics derived from segmentation masks and pixel luminance.
 */
data class HairDetailedMetrics(
    val hairToFaceRatio: Float,
    val crownVolumeScore: Float,
    val shineSmoothnessScore: Float,
    val foreheadCoverageRatio: Float,
    val templeSymmetryScore: Float
)

/**
 * Pure-Kotlin computer vision metric calculators operating on ARGB pixel buffers,
 * ROI rectangles, and foreground masks so JVM unit tests run without native Bitmaps.
 */
object FaceMetricCalculator {

    private const val D65_XN = 0.95047
    private const val D65_YN = 1.00000
    private const val D65_ZN = 1.08883
    private const val LAB_EPSILON = 216.0 / 24389.0
    private const val LAB_KAPPA_DIV_116 = 841.0 / 108.0
    private const val LAB_OFFSET = 4.0 / 29.0

    private const val REDNESS_LAB_A_MAX = 60f
    private const val LIP_COLOR_NON_UNIFORMITY_SCALE = 25f
    private const val LIP_GRADIENT_ROUGHNESS_SCALE = 20f
    private const val FOREGROUND_MASK_THRESHOLD = 0.5f

    /**
     * Converts an 0xAARRGGBB pixel into CIELAB (D65 standard illuminant, 2-degree observer).
     */
    fun rgbToLab(argb: Int): LabColor {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return rgbToLab(r, g, b)
    }

    /**
     * Converts 8-bit sRGB channels (0..255) into CIELAB (D65).
     */
    fun rgbToLab(r: Int, g: Int, b: Int): LabColor {
        val sr = srgbToLinear(r.coerceIn(0, 255) / 255.0)
        val sg = srgbToLinear(g.coerceIn(0, 255) / 255.0)
        val sb = srgbToLinear(b.coerceIn(0, 255) / 255.0)

        val x = (0.4124564 * sr + 0.3575761 * sg + 0.1804375 * sb) / D65_XN
        val y = (0.2126729 * sr + 0.7151522 * sg + 0.0721750 * sb) / D65_YN
        val z = (0.0193339 * sr + 0.1191920 * sg + 0.9503041 * sb) / D65_ZN

        val fx = labTransfer(x)
        val fy = labTransfer(y)
        val fz = labTransfer(z)

        val lStar = (116.0 * fy - 16.0).toFloat()
        val aStar = (500.0 * (fx - fy)).toFloat()
        val bStar = (200.0 * (fy - fz)).toFloat()
        return LabColor(l = lStar, a = aStar, b = bStar)
    }

    /**
     * Standard CIE76 Delta E perceptual distance between two CIELAB colors.
     */
    fun deltaE(first: LabColor, second: LabColor): Float {
        val dl = first.l - second.l
        val da = first.a - second.a
        val db = first.b - second.b
        return sqrt(dl * dl + da * da + db * db)
    }

    /**
     * Computes mean CIELAB color inside [roi], excluding specular glare pixels when at least 15%
     * non-glare pixels remain (falling back to the full ROI otherwise). Returns null when empty.
     */
    fun meanLab(pixels: IntArray, width: Int, height: Int, roi: PixelRect): LabColor? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val clamped = roi.clampTo(width, height)
        if (clamped.isEmpty) return null

        var nonGlareL = 0.0
        var nonGlareA = 0.0
        var nonGlareB = 0.0
        var nonGlareCount = 0

        var allL = 0.0
        var allA = 0.0
        var allB = 0.0
        var allCount = 0

        for (y in clamped.top until clamped.bottom) {
            val rowOffset = y * width
            for (x in clamped.left until clamped.right) {
                val lab = rgbToLab(pixels[rowOffset + x])
                allL += lab.l
                allA += lab.a
                allB += lab.b
                allCount++
                if (!ImageNormalizer.isSpecularGlare(lab)) {
                    nonGlareL += lab.l
                    nonGlareA += lab.a
                    nonGlareB += lab.b
                    nonGlareCount++
                }
            }
        }
        if (allCount == 0) return null
        val useUnmasked = nonGlareCount > 0 && nonGlareCount.toFloat() / allCount >= MIN_NON_GLARE_FRACTION
        return if (useUnmasked) {
            LabColor(
                l = (nonGlareL / nonGlareCount).toFloat(),
                a = (nonGlareA / nonGlareCount).toFloat(),
                b = (nonGlareB / nonGlareCount).toFloat()
            )
        } else {
            LabColor(
                l = (allL / allCount).toFloat(),
                a = (allA / allCount).toFloat(),
                b = (allB / allCount).toFloat()
            )
        }
    }

    /**
     * Under-eye dark circle intensity: CIELAB luminance drop and chromatic shift between
     * left/right under-eye ROIs and their adjacent cheek baseline ROIs.
     */
    fun computeUnderEyeDeltaLab(
        pixels: IntArray,
        width: Int,
        height: Int,
        leftUnderEyeRoi: PixelRect,
        rightUnderEyeRoi: PixelRect,
        leftCheekRoi: PixelRect,
        rightCheekRoi: PixelRect
    ): Float {
        val leftDelta = singleSideUnderEyeDelta(pixels, width, height, leftUnderEyeRoi, leftCheekRoi)
        val rightDelta = singleSideUnderEyeDelta(pixels, width, height, rightUnderEyeRoi, rightCheekRoi)
        val values = listOfNotNull(leftDelta, rightDelta)
        return if (values.isEmpty()) 0f else values.average().toFloat()
    }

    /**
     * Erythema / skin redness index (0f..1f) derived from positive CIELAB a* across cheek and forehead ROIs,
     * excluding specular glare pixels unless fewer than 15% non-glare pixels remain.
     */
    fun computeSkinRednessIndex(
        pixels: IntArray,
        width: Int,
        height: Int,
        skinRois: List<PixelRect>
    ): Float {
        if (width <= 0 || height <= 0 || pixels.size < width * height || skinRois.isEmpty()) return 0f

        var nonGlareSumA = 0.0
        var nonGlareCount = 0
        var allSumA = 0.0
        var allCount = 0
        for (roi in skinRois) {
            val clamped = roi.clampTo(width, height)
            if (clamped.isEmpty) continue
            for (y in clamped.top until clamped.bottom) {
                val rowOffset = y * width
                for (x in clamped.left until clamped.right) {
                    val lab = rgbToLab(pixels[rowOffset + x])
                    allSumA += lab.a.toDouble()
                    allCount++
                    if (!ImageNormalizer.isSpecularGlare(lab)) {
                        nonGlareSumA += lab.a.toDouble()
                        nonGlareCount++
                    }
                }
            }
        }
        if (allCount == 0) return 0f
        val meanA = if (nonGlareCount > 0 && nonGlareCount.toFloat() / allCount >= MIN_NON_GLARE_FRACTION) {
            (nonGlareSumA / nonGlareCount).toFloat()
        } else {
            (allSumA / allCount).toFloat()
        }
        return (meanA.coerceAtLeast(0f) / REDNESS_LAB_A_MAX).coerceIn(0f, 1f)
    }

    /**
     * Local spatial skin texture variance across cheek and forehead ROIs.
     * Uses high-pass residual (center luminance minus 4-neighbor local mean) so smooth
     * illumination gradients do not inflate skin texture readings, while excluding specular glare
     * pixels unless fewer than 15% non-glare samples remain.
     */
    fun computeSkinTextureVariance(
        pixels: IntArray,
        width: Int,
        height: Int,
        skinRois: List<PixelRect>
    ): Float {
        if (width <= 0 || height <= 0 || pixels.size < width * height || skinRois.isEmpty()) return 0f

        var nonGlareSumSq = 0.0
        var nonGlareCount = 0
        var allSumSq = 0.0
        var allCount = 0

        for (roi in skinRois) {
            val clamped = roi.clampTo(width, height)
            if (clamped.isEmpty) continue

            if (clamped.width >= 3 && clamped.height >= 3) {
                for (y in (clamped.top + 1) until (clamped.bottom - 1)) {
                    val rowOffset = y * width
                    val upOffset = (y - 1) * width
                    val downOffset = (y + 1) * width
                    for (x in (clamped.left + 1) until (clamped.right - 1)) {
                        val centerPx = pixels[rowOffset + x]
                        val leftPx = pixels[rowOffset + x - 1]
                        val rightPx = pixels[rowOffset + x + 1]
                        val upPx = pixels[upOffset + x]
                        val downPx = pixels[downOffset + x]

                        val center = luminance100(centerPx)
                        val localMean = (
                            luminance100(leftPx) +
                                luminance100(rightPx) +
                                luminance100(upPx) +
                                luminance100(downPx)
                            ) * 0.25f
                        val diff = center - localMean
                        val sq = (diff * diff).toDouble()
                        allSumSq += sq
                        allCount++

                        val hasGlare = ImageNormalizer.isSpecularGlare(centerPx) ||
                            ImageNormalizer.isSpecularGlare(leftPx) ||
                            ImageNormalizer.isSpecularGlare(rightPx) ||
                            ImageNormalizer.isSpecularGlare(upPx) ||
                            ImageNormalizer.isSpecularGlare(downPx)
                        if (!hasGlare) {
                            nonGlareSumSq += sq
                            nonGlareCount++
                        }
                    }
                }
            } else {
                // Fallback for very small ROIs: variance around ROI mean luminance
                var sum = 0.0
                var n = 0
                var ngSum = 0.0
                var ngN = 0
                for (y in clamped.top until clamped.bottom) {
                    val rowOffset = y * width
                    for (x in clamped.left until clamped.right) {
                        val px = pixels[rowOffset + x]
                        val lum = luminance100(px)
                        sum += lum
                        n++
                        if (!ImageNormalizer.isSpecularGlare(px)) {
                            ngSum += lum
                            ngN++
                        }
                    }
                }
                if (n > 1) {
                    val mean = (sum / n).toFloat()
                    val ngMean = if (ngN > 1) (ngSum / ngN).toFloat() else mean
                    for (y in clamped.top until clamped.bottom) {
                        val rowOffset = y * width
                        for (x in clamped.left until clamped.right) {
                            val px = pixels[rowOffset + x]
                            val lum = luminance100(px)
                            val diff = lum - mean
                            allSumSq += (diff * diff).toDouble()
                            allCount++
                            if (ngN > 1 && !ImageNormalizer.isSpecularGlare(px)) {
                                val ngDiff = lum - ngMean
                                nonGlareSumSq += (ngDiff * ngDiff).toDouble()
                                nonGlareCount++
                            }
                        }
                    }
                }
            }
        }

        if (allCount == 0) return 0f
        val variance = if (nonGlareCount > 0 && nonGlareCount.toFloat() / allCount >= MIN_NON_GLARE_FRACTION) {
            (nonGlareSumSq / nonGlareCount).toFloat()
        } else {
            (allSumSq / allCount).toFloat()
        }
        return variance.coerceAtLeast(0f)
    }

    /**
     * T-Zone shine / sebum glare score (0f..1f) comparing specular glare concentration and
     * luminance lift in T-Zone ROIs (forehead + nose bridge) against cheek baseline ROIs.
     */
    fun computeTZoneShineScore(
        pixels: IntArray,
        width: Int,
        height: Int,
        tZoneRois: List<PixelRect>,
        cheekRois: List<PixelRect>
    ): Float {
        if (width <= 0 || height <= 0 || pixels.size < width * height || tZoneRois.isEmpty()) {
            return 0f
        }
        val tZoneStats = collectShineStats(pixels, width, height, tZoneRois)
        if (tZoneStats.totalCount == 0) return 0f

        val tZoneGlare = tZoneStats.glareCount.toFloat() / tZoneStats.totalCount.toFloat()
        val glareComponent = (tZoneGlare / T_ZONE_GLARE_SATURATION).coerceIn(0f, 1f)

        val cheekStats = collectShineStats(pixels, width, height, cheekRois)
        if (cheekStats.totalCount == 0) {
            return glareComponent
        }

        val cheekGlare = cheekStats.glareCount.toFloat() / cheekStats.totalCount.toFloat()
        val excessGlare = (tZoneGlare - cheekGlare * 0.5f).coerceAtLeast(0f)
        val relativeGlareComponent = (excessGlare / T_ZONE_EXCESS_GLARE_SATURATION).coerceIn(0f, 1f)

        val lumaLift = (tZoneStats.meanL - cheekStats.meanL - T_ZONE_LUMA_DEADBAND).coerceAtLeast(0f)
        val lumaComponent = (lumaLift / T_ZONE_LUMA_RANGE).coerceIn(0f, 1f)

        return (
            0.45f * glareComponent +
                0.35f * relativeGlareComponent +
                0.20f * lumaComponent
            ).coerceIn(0f, 1f)
    }

    /**
     * Lip dryness score (0f..1f) combining lip ROI CIELAB color/luminance non-uniformity
     * and local spatial gradient roughness.
     */
    fun computeLipDrynessScore(
        pixels: IntArray,
        width: Int,
        height: Int,
        lipRoi: PixelRect
    ): Float {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return 0f
        val clamped = lipRoi.clampTo(width, height)
        if (clamped.isEmpty) return 0f

        val count = clamped.width * clamped.height
        val lValues = FloatArray(count)
        val aValues = FloatArray(count)
        val bValues = FloatArray(count)

        var sumL = 0.0
        var sumA = 0.0
        var sumB = 0.0
        var idx = 0

        for (y in clamped.top until clamped.bottom) {
            val rowOffset = y * width
            for (x in clamped.left until clamped.right) {
                val lab = rgbToLab(pixels[rowOffset + x])
                lValues[idx] = lab.l
                aValues[idx] = lab.a
                bValues[idx] = lab.b
                sumL += lab.l
                sumA += lab.a
                sumB += lab.b
                idx++
            }
        }

        val meanL = (sumL / count).toFloat()
        val meanA = (sumA / count).toFloat()
        val meanB = (sumB / count).toFloat()

        var varL = 0.0
        var varA = 0.0
        var varB = 0.0
        for (i in 0 until count) {
            val dl = lValues[i] - meanL
            val da = aValues[i] - meanA
            val db = bValues[i] - meanB
            varL += dl * dl
            varA += da * da
            varB += db * db
        }
        val colorDispersion = sqrt(
            (varL / count).toFloat() +
                0.5f * (varA / count).toFloat() +
                0.5f * (varB / count).toFloat()
        )
        val nonUniformityScore = (colorDispersion / LIP_COLOR_NON_UNIFORMITY_SCALE).coerceIn(0f, 1f)

        var gradSum = 0.0
        var gradCount = 0
        val w = clamped.width
        val h = clamped.height
        for (ry in 0 until h) {
            val rowBase = ry * w
            for (rx in 0 until w) {
                val curL = lValues[rowBase + rx]
                if (rx + 1 < w) {
                    gradSum += kotlin.math.abs(lValues[rowBase + rx + 1] - curL).toDouble()
                    gradCount++
                }
                if (ry + 1 < h) {
                    gradSum += kotlin.math.abs(lValues[(ry + 1) * w + rx] - curL).toDouble()
                    gradCount++
                }
            }
        }
        val meanGradient = if (gradCount > 0) (gradSum / gradCount).toFloat() else 0f
        val roughnessScore = (meanGradient / LIP_GRADIENT_ROUGHNESS_SCALE).coerceIn(0f, 1f)

        return (0.5f * nonUniformityScore + 0.5f * roughnessScore).coerceIn(0f, 1f)
    }

    /**
     * Computes hair-to-face ratio from a foreground segmentation confidence mask (0f..1f)
     * by measuring hair mask area and vertical extent above & beside the face box relative to face size.
     */
    fun computeHairToFaceRatio(
        foregroundMask: FloatArray,
        maskWidth: Int,
        maskHeight: Int,
        imageWidth: Int,
        imageHeight: Int,
        faceBox: PixelRect
    ): Float {
        if (maskWidth <= 0 || maskHeight <= 0 ||
            imageWidth <= 0 || imageHeight <= 0 ||
            foregroundMask.size < maskWidth * maskHeight
        ) {
            return 0f
        }

        val clampedFace = faceBox.clampTo(imageWidth, imageHeight)
        if (clampedFace.isEmpty) return 0f

        val faceWidth = clampedFace.width
        val faceHeight = clampedFace.height
        val searchLeft = (clampedFace.left - faceWidth * 0.6f).toInt().coerceAtLeast(0)
        val searchRight = (clampedFace.right + faceWidth * 0.6f).toInt().coerceAtMost(imageWidth)
        val searchTop = 0
        val searchBottom = clampedFace.bottom.coerceIn(0, imageHeight)

        if (searchRight <= searchLeft || searchBottom <= searchTop) return 0f

        var hairPixelCount = 0
        var minHairY = clampedFace.top

        for (y in searchTop until searchBottom) {
            val maskY = ((y.toFloat() / imageHeight) * maskHeight).toInt().coerceIn(0, maskHeight - 1)
            val maskRowOffset = maskY * maskWidth
            for (x in searchLeft until searchRight) {
                val insideFaceBox =
                    x >= clampedFace.left && x < clampedFace.right && y >= clampedFace.top
                if (insideFaceBox) continue

                val maskX = ((x.toFloat() / imageWidth) * maskWidth).toInt().coerceIn(0, maskWidth - 1)
                if (foregroundMask[maskRowOffset + maskX] >= FOREGROUND_MASK_THRESHOLD) {
                    hairPixelCount++
                    if (y < minHairY) {
                        minHairY = y
                    }
                }
            }
        }

        val faceArea = (faceWidth * faceHeight).toFloat()
        val areaRatio = hairPixelCount.toFloat() / faceArea
        val aboveExtentRatio = (clampedFace.top - minHairY).coerceAtLeast(0).toFloat() / faceHeight.toFloat()
        return (0.6f * areaRatio + 0.4f * aboveExtentRatio).coerceAtLeast(0f)
    }

    /**
     * Multi-zone hair evaluation: crown volume/density, hair shine & strand smoothness,
     * forehead/hairline coverage, and left/right temple symmetry.
     */
    fun computeDetailedHairMetrics(
        pixels: IntArray,
        foregroundMask: FloatArray,
        maskWidth: Int,
        maskHeight: Int,
        imageWidth: Int,
        imageHeight: Int,
        faceBox: PixelRect
    ): HairDetailedMetrics {
        val ratio = computeHairToFaceRatio(
            foregroundMask = foregroundMask,
            maskWidth = maskWidth,
            maskHeight = maskHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            faceBox = faceBox
        )
        if (maskWidth <= 0 || maskHeight <= 0 ||
            imageWidth <= 0 || imageHeight <= 0 ||
            pixels.size < imageWidth * imageHeight ||
            foregroundMask.size < maskWidth * maskHeight
        ) {
            return HairDetailedMetrics(ratio, 0f, 0f, 0f, 0f)
        }
        val clampedFace = faceBox.clampTo(imageWidth, imageHeight)
        if (clampedFace.isEmpty) return HairDetailedMetrics(ratio, 0f, 0f, 0f, 0f)

        val faceW = clampedFace.width
        val faceH = clampedFace.height

        // 1. Crown volume zone (above the face top & around upper head)
        val crownLeft = (clampedFace.left - faceW * 0.35f).toInt().coerceAtLeast(0)
        val crownRight = (clampedFace.right + faceW * 0.35f).toInt().coerceAtMost(imageWidth)
        val crownTop = (clampedFace.top - faceH * 0.65f).toInt().coerceAtLeast(0)
        val crownBottom = clampedFace.top.coerceAtMost(imageHeight)

        var crownMaskCount = 0
        var crownTotal = 0
        var lumSum = 0.0
        var lumSqSum = 0.0
        var gradSum = 0.0
        var gradCount = 0

        if (crownRight > crownLeft && crownBottom > crownTop) {
            for (y in crownTop until crownBottom) {
                val maskY = ((y.toFloat() / imageHeight) * maskHeight).toInt().coerceIn(0, maskHeight - 1)
                val maskRow = maskY * maskWidth
                val pixRow = y * imageWidth
                for (x in crownLeft until crownRight) {
                    crownTotal++
                    val maskX = ((x.toFloat() / imageWidth) * maskWidth).toInt().coerceIn(0, maskWidth - 1)
                    if (foregroundMask[maskRow + maskX] >= FOREGROUND_MASK_THRESHOLD) {
                        crownMaskCount++
                        val lum = luminance100(pixels[pixRow + x]).toDouble()
                        lumSum += lum
                        lumSqSum += lum * lum
                        if (x + 1 < crownRight) {
                            val nextLum = luminance100(pixels[pixRow + x + 1]).toDouble()
                            gradSum += kotlin.math.abs(nextLum - lum)
                            gradCount++
                        }
                    }
                }
            }
        }
        val crownVolumeScore = if (crownTotal > 0) {
            ((crownMaskCount.toFloat() / crownTotal.toFloat()) / 0.55f).coerceIn(0f, 1f)
        } else 0f

        val shineSmoothnessScore = if (crownMaskCount > 4) {
            val meanLum = lumSum / crownMaskCount
            val stdLum = sqrt(((lumSqSum / crownMaskCount) - meanLum * meanLum).coerceAtLeast(0.0)).toFloat()
            val meanGrad = if (gradCount > 0) (gradSum / gradCount).toFloat() else 0f
            // Healthy hair has noticeable specular highlight variance without harsh chaotic frizz noise
            val highlightComponent = (stdLum / 22f).coerceIn(0f, 1f)
            val smoothnessComponent = (1f - (meanGrad / 25f).coerceIn(0f, 1f))
            (0.45f * highlightComponent + 0.55f * smoothnessComponent).coerceIn(0f, 1f)
        } else {
            0.65f
        }

        // 2. Forehead & left/right temple hairline symmetry (upper 22% of face box)
        val fhTop = clampedFace.top
        val fhBottom = (clampedFace.top + (faceH * 0.22f).toInt()).coerceAtMost(imageHeight)
        val midX = (clampedFace.left + clampedFace.right) / 2
        val sampleSkinLab = meanLab(
            pixels,
            imageWidth,
            imageHeight,
            PixelRect(
                left = clampedFace.left + (faceW * 0.35f).toInt(),
                top = clampedFace.top + (faceH * 0.35f).toInt(),
                right = clampedFace.left + (faceW * 0.65f).toInt(),
                bottom = clampedFace.top + (faceH * 0.55f).toInt()
            )
        )
        var leftCovered = 0
        var leftTotal = 0
        var rightCovered = 0
        var rightTotal = 0

        if (sampleSkinLab != null && fhBottom > fhTop) {
            for (y in fhTop until fhBottom) {
                val pixRow = y * imageWidth
                for (x in clampedFace.left until clampedFace.right) {
                    val lab = rgbToLab(pixels[pixRow + x])
                    val isHairLike = deltaE(lab, sampleSkinLab) > 16f
                    if (x < midX) {
                        leftTotal++
                        if (isHairLike) leftCovered++
                    } else {
                        rightTotal++
                        if (isHairLike) rightCovered++
                    }
                }
            }
        }
        val leftFrac = if (leftTotal > 0) leftCovered.toFloat() / leftTotal else 0f
        val rightFrac = if (rightTotal > 0) rightCovered.toFloat() / rightTotal else 0f
        val foreheadCoverage = ((leftFrac + rightFrac) / 2f).coerceIn(0f, 1f)
        val templeSymmetry = (1f - kotlin.math.abs(leftFrac - rightFrac)).coerceIn(0f, 1f)

        return HairDetailedMetrics(
            hairToFaceRatio = ratio,
            crownVolumeScore = crownVolumeScore,
            shineSmoothnessScore = shineSmoothnessScore,
            foreheadCoverageRatio = foreheadCoverage,
            templeSymmetryScore = templeSymmetry
        )
    }

    /**
     * Pure-Kotlin offline blemish / acne spot estimator.
     * Detects localized erythematous/inflamed spots whose CIELAB redness (a*) spikes
     * above each skin ROI's own baseline skin tone, filtering out 1-2px sensor noise
     * and large lighting patches by connected-component spot area.
     */
    fun computeBlemishMetrics(
        pixels: IntArray,
        width: Int,
        height: Int,
        skinRois: List<PixelRect>
    ): BlemishMetrics {
        if (width <= 0 || height <= 0 || pixels.size < width * height || skinRois.isEmpty()) {
            return BlemishMetrics(blemishScore = 0f, estimatedSpotCount = 0)
        }

        var totalSpots = 0
        var severitySum = 0f

        for (rawRoi in skinRois) {
            val roiResult = detectSpotsInRoi(pixels, width, height, rawRoi)
            totalSpots += roiResult.spots.size
            severitySum += roiResult.severitySum
        }

        val normalizedScore = (severitySum / 12f).coerceIn(0f, 1f)
        return BlemishMetrics(
            blemishScore = normalizedScore,
            estimatedSpotCount = totalSpots
        )
    }

    /**
     * Pure-Kotlin offline blemish estimator preserving 4-zone counts
     * (forehead, left cheek, right cheek, chin) for CIELAB fallback mode.
     */
    fun computeBlemishMetricsByZone(
        pixels: IntArray,
        width: Int,
        height: Int,
        zonedRois: List<Pair<FaceBlemishZone, PixelRect>>
    ): BlemishMetrics {
        if (width <= 0 || height <= 0 || pixels.size < width * height || zonedRois.isEmpty()) {
            return BlemishMetrics(blemishScore = 0f, estimatedSpotCount = 0)
        }

        var totalSpots = 0
        var severitySum = 0f
        var forehead = 0
        var leftCheek = 0
        var rightCheek = 0
        var chin = 0
        val allSpots = ArrayList<BlemishSpot>()

        for ((zone, rawRoi) in zonedRois) {
            val roiResult = detectSpotsInRoi(pixels, width, height, rawRoi)
            val count = roiResult.spots.size
            totalSpots += count
            severitySum += roiResult.severitySum
            allSpots.addAll(roiResult.spots)
            when (zone) {
                FaceBlemishZone.FOREHEAD -> forehead += count
                FaceBlemishZone.LEFT_CHEEK -> leftCheek += count
                FaceBlemishZone.RIGHT_CHEEK -> rightCheek += count
                FaceBlemishZone.CHIN -> chin += count
            }
        }

        val normalizedScore = (severitySum / 12f).coerceIn(0f, 1f)
        return BlemishMetrics(
            blemishScore = normalizedScore,
            estimatedSpotCount = totalSpots,
            spots = allSpots,
            zoneCounts = BlemishZoneCounts(
                forehead = forehead,
                leftCheek = leftCheek,
                rightCheek = rightCheek,
                chin = chin
            )
        )
    }

    private data class RoiSpotResult(
        val spots: List<BlemishSpot>,
        val severitySum: Float
    )

    private fun detectSpotsInRoi(
        pixels: IntArray,
        width: Int,
        height: Int,
        rawRoi: PixelRect
    ): RoiSpotResult {
        val roi = rawRoi.clampTo(width, height)
        if (roi.isEmpty || roi.width < 6 || roi.height < 6) {
            return RoiSpotResult(emptyList(), 0f)
        }

        val roiW = roi.width
        val roiH = roi.height
        val count = roiW * roiH
        val aVals = FloatArray(count)
        val lVals = FloatArray(count)

        var sumA = 0.0
        var sumL = 0.0
        var idx = 0
        for (y in roi.top until roi.bottom) {
            val rowOffset = y * width
            for (x in roi.left until roi.right) {
                val lab = rgbToLab(pixels[rowOffset + x])
                aVals[idx] = lab.a
                lVals[idx] = lab.l
                sumA += lab.a
                sumL += lab.l
                idx++
            }
        }
        val meanA = (sumA / count).toFloat()
        val meanL = (sumL / count).toFloat()

        // Candidate inflamed/blemish mask: locally redder than surrounding skin OR localized dark mark
        val mask = BooleanArray(count)
        for (i in 0 until count) {
            val deltaA = aVals[i] - meanA
            val deltaL = lVals[i] - meanL
            val isInflamedRedSpot = deltaA > 3.9f && deltaL < 4.0f
            val isDarkBlemishMark = deltaL < -8.5f && deltaA > 1.5f
            if (isInflamedRedSpot || isDarkBlemishMark) {
                mask[i] = true
            }
        }

        // Connected-component BFS to count distinct localized blemish spots
        val visited = BooleanArray(count)
        val queue = IntArray(count)
        val minSpotArea = maxOf(3, (count / 900).coerceAtLeast(3))
        val maxSpotArea = maxOf(28, (count / 10).coerceAtMost(240))
        val spots = ArrayList<BlemishSpot>()
        var severitySum = 0f

        for (start in 0 until count) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var area = 0
            var peakDeltaA = 0f
            var sumX = 0L
            var sumY = 0L

            while (head < tail) {
                val cur = queue[head++]
                area++
                val dA = aVals[cur] - meanA
                if (dA > peakDeltaA) peakDeltaA = dA

                val cx = cur % roiW
                val cy = cur / roiW
                sumX += (roi.left + cx)
                sumY += (roi.top + cy)

                if (cx > 0) {
                    val n = cur - 1
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (cx + 1 < roiW) {
                    val n = cur + 1
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (cy > 0) {
                    val n = cur - roiW
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (cy + 1 < roiH) {
                    val n = cur + roiW
                    if (mask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
            }

            if (area in minSpotArea..maxSpotArea) {
                val conf = (peakDeltaA / 11f).coerceIn(0.35f, 1.0f)
                val xNorm = ((sumX.toFloat() / area) / width.toFloat()).coerceIn(0f, 1f)
                val yNorm = ((sumY.toFloat() / area) / height.toFloat()).coerceIn(0f, 1f)
                spots.add(BlemishSpot(centerXNorm = xNorm, centerYNorm = yNorm, confidence = conf))
                severitySum += (peakDeltaA / 11f).coerceIn(0.4f, 1.5f)
            }
        }

        return RoiSpotResult(spots = spots, severitySum = severitySum)
    }

    /**
     * Pure-Kotlin offline facial hair / stubble estimator.
     * Compares lower-face (chin & jawline) darkening (delta L*) and high-frequency
     * micro-gradient density against the smoother upper-cheek baseline.
     * Returns 0.0 (clean-shaven) .. 1.0 (heavy stubble / beard).
     */
    fun computeStubbleScore(
        pixels: IntArray,
        width: Int,
        height: Int,
        jawAndChinRois: List<PixelRect>,
        referenceCheekRois: List<PixelRect>
    ): Float {
        if (width <= 0 || height <= 0 || pixels.size < width * height || jawAndChinRois.isEmpty()) {
            return 0f
        }
        val refLabs = referenceCheekRois.mapNotNull { meanLab(pixels, width, height, it) }
        val jawLabs = jawAndChinRois.mapNotNull { meanLab(pixels, width, height, it) }
        if (jawLabs.isEmpty()) return 0f

        val refL = if (refLabs.isNotEmpty()) refLabs.map { it.l }.average().toFloat() else 62f
        val jawL = jawLabs.map { it.l }.average().toFloat()
        val darkening = (refL - jawL).coerceAtLeast(0f)

        val jawTexture = computeSkinTextureVariance(pixels, width, height, jawAndChinRois)
        val refTexture = if (referenceCheekRois.isNotEmpty()) {
            computeSkinTextureVariance(pixels, width, height, referenceCheekRois)
        } else {
            10f
        }
        val extraRoughness = (jawTexture - refTexture * 1.05f).coerceAtLeast(0f)

        // Subtract natural overhead-lighting jaw shadow (~5 L* units) so smooth shadowed skin is not misread as stubble
        val effectiveDarkening = (darkening - 5.0f).coerceAtLeast(0f)
        val darkComponent = (effectiveDarkening / 15f).coerceIn(0f, 1f)
        val roughComponent = (extraRoughness / 16f).coerceIn(0f, 1f)

        val jawSobel = computeDirectionalSobelEdgeDensity(pixels, width, height, jawAndChinRois)
        val refSobel = if (referenceCheekRois.isNotEmpty()) {
            computeDirectionalSobelEdgeDensity(pixels, width, height, referenceCheekRois)
        } else {
            1.5f
        }
        val extraBristleEdges = (jawSobel - refSobel * 1.15f).coerceAtLeast(0f)
        val sobelComponent = (extraBristleEdges / 8.5f).coerceIn(0f, 1f)

        val combined = (
            darkComponent * 0.30f +
                roughComponent * 0.35f +
                sobelComponent * 0.35f
            ).coerceIn(0f, 1f)
        // If jawline is smooth (no extra bristle micro-texture or edges), cap pure shadow contribution
        return if (roughComponent < 0.12f && sobelComponent < 0.12f) {
            combined.coerceAtMost(0.24f)
        } else {
            combined
        }
    }

    /**
     * Directional Sobel-like luminance gradient magnitude (|Gx| + |Gy|) averaged over ROIs
     * to distinguish sharp bristle edges from smooth overhead shadows.
     */
    fun computeDirectionalSobelEdgeDensity(
        pixels: IntArray,
        width: Int,
        height: Int,
        rois: List<PixelRect>
    ): Float {
        if (width <= 0 || height <= 0 || pixels.size < width * height || rois.isEmpty()) return 0f
        var sumGrad = 0.0
        var count = 0
        for (rawRoi in rois) {
            val roi = rawRoi.clampTo(width, height)
            if (roi.isEmpty || roi.width < 3 || roi.height < 3) continue
            for (y in roi.top until (roi.bottom - 1)) {
                val row = y * width
                val downRow = (y + 1) * width
                for (x in roi.left until (roi.right - 1)) {
                    val center = luminance100(pixels[row + x])
                    val gx = kotlin.math.abs(luminance100(pixels[row + x + 1]) - center)
                    val gy = kotlin.math.abs(luminance100(pixels[downRow + x]) - center)
                    sumGrad += (gx + gy).toDouble()
                    count++
                }
            }
        }
        return if (count == 0) 0f else (sumGrad / count).toFloat()
    }

    private fun singleSideUnderEyeDelta(
        pixels: IntArray,
        width: Int,
        height: Int,
        underEyeRoi: PixelRect,
        cheekRoi: PixelRect
    ): Float? {
        val underEyeLab = meanLab(pixels, width, height, underEyeRoi) ?: return null
        val cheekLab = meanLab(pixels, width, height, cheekRoi) ?: return null
        val lDrop = (cheekLab.l - underEyeLab.l).coerceAtLeast(0f)
        val chromaShift = hypot(cheekLab.a - underEyeLab.a, cheekLab.b - underEyeLab.b)
        // If under-eye is brighter or identical in luminance and color, keep delta focused on darkening/tint
        return if (lDrop == 0f && chromaShift < 1e-3f) {
            0f
        } else if (cheekLab.l >= underEyeLab.l) {
            sqrt(lDrop * lDrop + chromaShift * chromaShift)
        } else {
            // Under-eye is brighter than cheek (e.g. highlight); reflect only chromatic difference lightly
            chromaShift * 0.5f
        }
    }

    private fun srgbToLinear(channel: Double): Double {
        return if (channel <= 0.04045) {
            channel / 12.92
        } else {
            ((channel + 0.055) / 1.055).pow(2.4)
        }
    }

    private fun labTransfer(t: Double): Double {
        return if (t > LAB_EPSILON) {
            cbrt(t)
        } else {
            LAB_KAPPA_DIV_116 * t + LAB_OFFSET
        }
    }

    private fun luminance100(argb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return ((0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f) * 100f
    }

    private data class ShineStats(
        val totalCount: Int,
        val glareCount: Int,
        val meanL: Float
    )

    private fun collectShineStats(
        pixels: IntArray,
        width: Int,
        height: Int,
        rois: List<PixelRect>
    ): ShineStats {
        var total = 0
        var glare = 0
        var sumL = 0.0
        for (rawRoi in rois) {
            val roi = rawRoi.clampTo(width, height)
            if (roi.isEmpty) continue
            for (y in roi.top until roi.bottom) {
                val rowOffset = y * width
                for (x in roi.left until roi.right) {
                    val lab = rgbToLab(pixels[rowOffset + x])
                    sumL += lab.l
                    if (ImageNormalizer.isSpecularGlare(lab)) {
                        glare++
                    }
                    total++
                }
            }
        }
        val meanL = if (total > 0) (sumL / total).toFloat() else 0f
        return ShineStats(totalCount = total, glareCount = glare, meanL = meanL)
    }

    private const val MIN_NON_GLARE_FRACTION = 0.15f
    private const val T_ZONE_GLARE_SATURATION = 0.35f
    private const val T_ZONE_EXCESS_GLARE_SATURATION = 0.30f
    private const val T_ZONE_LUMA_DEADBAND = 3.0f
    private const val T_ZONE_LUMA_RANGE = 20.0f
}
