package com.selfcare.app.data.ml

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.facemesh.FaceMesh
import com.google.mlkit.vision.facemesh.FaceMeshDetection
import com.google.mlkit.vision.facemesh.FaceMeshDetector
import com.google.mlkit.vision.facemesh.FaceMeshDetectorOptions
import com.google.mlkit.vision.facemesh.FaceMeshPoint
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.selfcare.app.domain.cv.FaceBlemishZone
import com.selfcare.app.domain.cv.FaceMetricCalculator
import com.selfcare.app.domain.cv.ImageNormalizer
import com.selfcare.app.domain.cv.LightingQualityChecker
import com.selfcare.app.domain.cv.LightingWarningReason
import com.selfcare.app.domain.cv.PixelRect
import com.selfcare.app.domain.cv.SkinSignalsHybridFusion
import com.selfcare.app.domain.ml.FaceAnalysisResult
import com.selfcare.app.domain.ml.FaceAnalyzer
import com.selfcare.app.domain.ml.LiveDistanceStatus
import com.selfcare.app.domain.ml.LiveFaceGuidance
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Bundled offline ML Kit FaceAnalyzer combining FaceMeshDetection for facial ROIs,
 * SelfieSegmentation (SINGLE_IMAGE_MODE) for hair/foreground mask extraction,
 * ImageNormalizer for white balance & sharpness, LightingQualityChecker, and dual-ONNX inference.
 */
class MlKitFaceAnalyzer(
    private val acneDetector: OnnxAcneDetector? = null,
    private val skinSignalsAnalyzer: OnnxSkinSignalsAnalyzer? = null
) : FaceAnalyzer {

    private val faceMeshDetector: FaceMeshDetector by lazy {
        val options = FaceMeshDetectorOptions.Builder()
            .setUseCase(FaceMeshDetectorOptions.FACE_MESH)
            .build()
        FaceMeshDetection.getClient(options)
    }

    private val segmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(options)
    }

    override fun warmUp() {
        acneDetector?.warmUp()
        skinSignalsAnalyzer?.warmUp()
    }

    override suspend fun isFacePresent(bitmap: Bitmap): Boolean =
        evaluateLiveFrame(bitmap, 0).faceDetected

    override suspend fun evaluateLiveFrame(
        bitmap: Bitmap,
        rotationDegrees: Int
    ): LiveFaceGuidance {
        if (bitmap.width <= 0 || bitmap.height <= 0) {
            return LiveFaceGuidance(faceDetected = false)
        }

        val scaled = downscaleIfNeeded(bitmap, maxDim = LIVE_MAX_DIM)
        val uprightWork = if (rotationDegrees != 0) {
            rotateBitmap(scaled, rotationDegrees.toFloat())
        } else {
            scaled
        }

        return try {
            val primary = detectPrimaryFaceUpright(uprightWork)
                ?: return LiveFaceGuidance(faceDetected = false)

            val box = primary.boundingBox
                .toPixelRect()
                .clampTo(uprightWork.width, uprightWork.height)
            if (box.isEmpty) {
                return LiveFaceGuidance(faceDetected = false)
            }

            val headRollDegrees = computeHeadRollDegrees(primary)
            val isRollStraight = abs(headRollDegrees) <= LIVE_ROLL_TOLERANCE_DEGREES

            val noseBox = pointsBoundingBox(primary.getPoints(FaceMesh.NOSE_BRIDGE))
                ?.clampTo(uprightWork.width, uprightWork.height)
            val noseX = if (noseBox != null) {
                (noseBox.left + noseBox.right) * 0.5f
            } else {
                (box.left + box.right) * 0.5f
            }
            val yawSymmetryRatio = ((noseX - box.left) / box.width.coerceAtLeast(1).toFloat())
                .coerceIn(0f, 1f)
            val isYawStraight = yawSymmetryRatio in LIVE_YAW_MIN..LIVE_YAW_MAX

            val faceHeightRatio = (box.height.toFloat() / uprightWork.height.coerceAtLeast(1).toFloat())
                .coerceIn(0f, 1f)
            val distanceStatus = when {
                faceHeightRatio < LIVE_MIN_HEIGHT_RATIO -> LiveDistanceStatus.TOO_FAR
                faceHeightRatio > LIVE_MAX_HEIGHT_RATIO -> LiveDistanceStatus.TOO_CLOSE
                else -> LiveDistanceStatus.OK
            }

            val uprightPixels = IntArray(uprightWork.width * uprightWork.height)
            uprightWork.getPixels(
                uprightPixels,
                0,
                uprightWork.width,
                0,
                0,
                uprightWork.width,
                uprightWork.height
            )
            val sharpnessScore = ImageNormalizer.estimateLaplacianSharpness(
                pixels = uprightPixels,
                width = uprightWork.width,
                height = uprightWork.height,
                roi = box
            )
            val isSharp = sharpnessScore >= ImageNormalizer.MIN_SHARPNESS_VARIANCE
            val isReadyToCapture = isRollStraight &&
                isYawStraight &&
                distanceStatus == LiveDistanceStatus.OK &&
                isSharp

            LiveFaceGuidance(
                faceDetected = true,
                headRollDegrees = headRollDegrees,
                isRollStraight = isRollStraight,
                yawSymmetryRatio = yawSymmetryRatio,
                isYawStraight = isYawStraight,
                faceHeightRatio = faceHeightRatio,
                distanceStatus = distanceStatus,
                sharpnessScore = sharpnessScore,
                isSharp = isSharp,
                isReadyToCapture = isReadyToCapture
            )
        } catch (_: Throwable) {
            LiveFaceGuidance(faceDetected = false)
        } finally {
            if (uprightWork !== scaled && uprightWork !== bitmap) {
                uprightWork.recycle()
            }
            if (scaled !== bitmap) {
                scaled.recycle()
            }
        }
    }

    override suspend fun analyze(bitmap: Bitmap): FaceAnalysisResult =
        analyze(bitmap, rotationDegrees = 0)

    override suspend fun analyze(bitmap: Bitmap, rotationDegrees: Int): FaceAnalysisResult {
        val startMs = System.currentTimeMillis()
        if (bitmap.width <= 0 || bitmap.height <= 0) {
            return FaceAnalysisResult(
                underEyeDeltaLab = 0f,
                skinRednessIndex = 0f,
                skinTextureVariance = 0f,
                lipDrynessScore = 0f,
                hairToFaceRatio = 0f,
                lightingQualityScore = 0f,
                isLightingAcceptable = false,
                lightingWarningReason = LightingWarningReason.TOO_DARK.name
            )
        }

        // Downscale huge camera captures (e.g. 12MP+) to 1080px to preserve pores, blemishes & stubble while avoiding OOM
        val scaled = downscaleIfNeeded(bitmap, maxDim = ANALYSIS_MAX_DIM)
        var workBitmap = if (rotationDegrees != 0) {
            rotateBitmap(scaled, rotationDegrees.toFloat()).also { rotated ->
                if (scaled !== bitmap && rotated !== scaled) {
                    scaled.recycle()
                }
            }
        } else {
            scaled
        }

        try {
            var primaryFace = detectPrimaryFaceUpright(workBitmap)
            if (primaryFace == null && rotationDegrees == 0) {
                val foundRotation = detectFaceRotationFallback(workBitmap)
                if (foundRotation != null && foundRotation != 0) {
                    val uprightRotated = rotateBitmap(workBitmap, foundRotation.toFloat())
                    if (workBitmap !== bitmap && uprightRotated !== workBitmap) {
                        workBitmap.recycle()
                    }
                    workBitmap = uprightRotated
                    primaryFace = detectPrimaryFaceUpright(workBitmap)
                }
            }

            if (primaryFace != null) {
                val rollDegrees = computeHeadRollDegrees(primaryFace)
                if (abs(rollDegrees) in DESKEW_MIN_DEGREES..DESKEW_MAX_DEGREES) {
                    val deskewed = rotateBitmap(workBitmap, -rollDegrees)
                    if (workBitmap !== bitmap && deskewed !== workBitmap) {
                        workBitmap.recycle()
                    }
                    workBitmap = deskewed
                    primaryFace = detectPrimaryFaceUpright(workBitmap) ?: primaryFace
                }
            }

            val width = workBitmap.width
            val height = workBitmap.height
            val rawPixels = IntArray(width * height)
            workBitmap.getPixels(rawPixels, 0, width, 0, 0, width, height)

            val inputImage = InputImage.fromBitmap(workBitmap, 0)
            val maskResult = runCatching { segmenter.process(inputImage).awaitResult() }

            // Use detected face mesh box, or fall back to the guided center oval ROI so Trends always receives real metrics
            val detectedRect = primaryFace?.boundingBox
                ?.toPixelRect()
                ?.clampTo(width, height)
                ?.takeIf { !it.isEmpty }
            val facePixelRect = detectedRect ?: PixelRect(
                left = (width * 0.20f).roundToInt(),
                top = (height * 0.18f).roundToInt(),
                right = (width * 0.80f).roundToInt(),
                bottom = (height * 0.82f).roundToInt()
            ).clampTo(width, height)

            // Evaluate lighting BEFORE white-balance normalization
            val lightingAssessment = LightingQualityChecker.assess(
                pixels = rawPixels,
                width = width,
                height = height,
                roi = facePixelRect.takeIf { !it.isEmpty }
            )

            // Apply damped gray-world white balance for CIELAB skin color/tone metrics
            val wbPixels = ImageNormalizer.normalizeWhiteBalance(
                pixels = rawPixels,
                width = width,
                height = height,
                roi = facePixelRect.takeIf { !it.isEmpty }
            )

            val rois = if (primaryFace != null && detectedRect != null) {
                extractFacialRois(primaryFace, facePixelRect, width, height)
            } else {
                extractFallbackOvalRois(facePixelRect, width, height)
            }

            val underEyeDeltaLab = FaceMetricCalculator.computeUnderEyeDeltaLab(
                pixels = wbPixels,
                width = width,
                height = height,
                leftUnderEyeRoi = rois.leftUnderEye,
                rightUnderEyeRoi = rois.rightUnderEye,
                leftCheekRoi = rois.leftCheek,
                rightCheekRoi = rois.rightCheek
            )

            val skinRois = listOf(rois.leftCheek, rois.rightCheek, rois.forehead)
            val chinRoi = PixelRect(
                left = facePixelRect.left + (facePixelRect.width * 0.28f).roundToInt(),
                top = (rois.lip.bottom + 2).coerceAtMost(facePixelRect.bottom - 2),
                right = facePixelRect.left + (facePixelRect.width * 0.72f).roundToInt(),
                bottom = facePixelRect.bottom
            ).clampTo(width, height)

            val skinRednessIndex = FaceMetricCalculator.computeSkinRednessIndex(
                pixels = wbPixels,
                width = width,
                height = height,
                skinRois = skinRois
            )
            val skinTextureVariance = FaceMetricCalculator.computeSkinTextureVariance(
                pixels = wbPixels,
                width = width,
                height = height,
                skinRois = skinRois
            )

            // T-Zone shine uses rawPixels (un-normalized) so specular highlights remain intact
            val tZoneRois = listOf(rois.forehead, rois.noseBridge).filter { !it.isEmpty }
            val cheekRois = listOf(rois.leftCheek, rois.rightCheek).filter { !it.isEmpty }
            val tZoneShineScore = FaceMetricCalculator.computeTZoneShineScore(
                pixels = rawPixels,
                width = width,
                height = height,
                tZoneRois = tZoneRois,
                cheekRois = cheekRois
            )

            val cropRect = acneDetector?.cropRectForFace(facePixelRect, width, height)
                ?: defaultCropRect(facePixelRect, width, height)
            val cropW = cropRect.width.coerceAtLeast(1).toFloat()
            val cropH = cropRect.height.coerceAtLeast(1).toFloat()
            val eyeLineYNorm = ((rois.eyeLineY - cropRect.top) / cropH).coerceIn(0.15f, 0.65f)
            val mouthLineYNorm = ((rois.lip.top.toFloat() - cropRect.top) / cropH)
                .coerceIn((eyeLineYNorm + 0.10f).coerceAtMost(0.85f), 0.90f)
            val midlineXNorm = ((((rois.noseBridge.left + rois.noseBridge.right) * 0.5f) - cropRect.left) / cropW)
                .coerceIn(0.25f, 0.75f)

            val (onnxBlemishes, onnxSkinSignals) = coroutineScope {
                val blemishDeferred = async {
                    acneDetector?.detectOnFace(
                        bitmap = workBitmap,
                        faceRect = facePixelRect,
                        eyeLineYNorm = eyeLineYNorm,
                        mouthLineYNorm = mouthLineYNorm,
                        midlineXNorm = midlineXNorm
                    )
                }
                val skinDeferred = async { skinSignalsAnalyzer?.analyzeOnFace(workBitmap, facePixelRect) }
                blemishDeferred.await() to skinDeferred.await()
            }
            val blemishEngine = if (onnxBlemishes != null) "ONNX_YOLOV8S" else "CIELAB_CV"
            val skinSignalsEngine = if (onnxSkinSignals != null) "ONNX_EFFICIENTNET_B0" else "CIELAB_CV"

            val zonedFallbackRois = buildList {
                if (!rois.forehead.isEmpty) add(FaceBlemishZone.FOREHEAD to rois.forehead)
                if (!rois.leftCheek.isEmpty) add(FaceBlemishZone.LEFT_CHEEK to rois.leftCheek)
                if (!rois.rightCheek.isEmpty) add(FaceBlemishZone.RIGHT_CHEEK to rois.rightCheek)
                if (!chinRoi.isEmpty) add(FaceBlemishZone.CHIN to chinRoi)
            }
            val blemishMetrics = onnxBlemishes ?: FaceMetricCalculator.computeBlemishMetricsByZone(
                pixels = wbPixels,
                width = width,
                height = height,
                zonedRois = zonedFallbackRois
            )

            val leftJawRoi = PixelRect(
                left = facePixelRect.left + (facePixelRect.width * 0.14f).roundToInt(),
                top = (rois.lip.top).coerceAtMost(facePixelRect.bottom - 2),
                right = facePixelRect.left + (facePixelRect.width * 0.34f).roundToInt(),
                bottom = facePixelRect.bottom
            ).clampTo(width, height)
            val rightJawRoi = PixelRect(
                left = facePixelRect.left + (facePixelRect.width * 0.66f).roundToInt(),
                top = (rois.lip.top).coerceAtMost(facePixelRect.bottom - 2),
                right = facePixelRect.left + (facePixelRect.width * 0.86f).roundToInt(),
                bottom = facePixelRect.bottom
            ).clampTo(width, height)
            val jawAndChinRois = listOf(chinRoi, leftJawRoi, rightJawRoi).filter { !it.isEmpty }
            val stubbleScore = FaceMetricCalculator.computeStubbleScore(
                pixels = wbPixels,
                width = width,
                height = height,
                jawAndChinRois = jawAndChinRois,
                referenceCheekRois = listOf(rois.leftCheek, rois.rightCheek)
            )
            val lipDrynessScore = FaceMetricCalculator.computeLipDrynessScore(
                pixels = wbPixels,
                width = width,
                height = height,
                lipRoi = rois.lip
            )

            val hairDetails = maskResult.getOrNull()?.let { mask ->
                val buffer = mask.buffer
                buffer.rewind()
                val floatBuffer = buffer.asFloatBuffer()
                val maskValues = FloatArray(mask.width * mask.height)
                floatBuffer.get(maskValues)
                FaceMetricCalculator.computeDetailedHairMetrics(
                    pixels = rawPixels,
                    foregroundMask = maskValues,
                    maskWidth = mask.width,
                    maskHeight = mask.height,
                    imageWidth = width,
                    imageHeight = height,
                    faceBox = facePixelRect
                )
            }

            val fusedSkin = SkinSignalsHybridFusion.fuseSkinMetrics(
                cvUnderEyeDeltaLab = underEyeDeltaLab,
                cvRednessIndex = skinRednessIndex,
                cvTextureVariance = skinTextureVariance,
                cvLipDrynessScore = lipDrynessScore,
                aiSignals = onnxSkinSignals
            )

            return FaceAnalysisResult(
                underEyeDeltaLab = fusedSkin.underEyeDeltaLab,
                skinRednessIndex = fusedSkin.skinRednessIndex,
                skinTextureVariance = fusedSkin.skinTextureVariance,
                lipDrynessScore = fusedSkin.lipDrynessScore,
                hairToFaceRatio = hairDetails?.hairToFaceRatio ?: 0f,
                lightingQualityScore = lightingAssessment.lightingQualityScore,
                isLightingAcceptable = lightingAssessment.isAcceptable,
                lightingWarningReason = if (lightingAssessment.isAcceptable) {
                    null
                } else {
                    lightingAssessment.warningReason.name
                },
                hairCrownVolumeScore = hairDetails?.crownVolumeScore ?: 0f,
                hairShineScore = hairDetails?.shineSmoothnessScore ?: 0f,
                hairForeheadCoverage = hairDetails?.foreheadCoverageRatio ?: 0f,
                hairTempleSymmetryScore = hairDetails?.templeSymmetryScore ?: 0f,
                blemishScore = blemishMetrics.blemishScore,
                blemishCount = blemishMetrics.estimatedSpotCount,
                stubbleScore = stubbleScore,
                tZoneShineScore = tZoneShineScore,
                blemishZoneCounts = blemishMetrics.zoneCounts,
                blemishEngineUsed = blemishEngine,
                skinSignalsEngineUsed = skinSignalsEngine,
                faceMeshUsed = (primaryFace != null && detectedRect != null),
                hairSegmentationUsed = (hairDetails != null),
                analysisDurationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            )
        } finally {
            if (workBitmap !== bitmap) {
                workBitmap.recycle()
            }
        }
    }

    private suspend fun detectPrimaryFaceUpright(bitmap: Bitmap): FaceMesh? {
        val meshes = runCatching {
            faceMeshDetector.process(InputImage.fromBitmap(bitmap, 0)).awaitResult()
        }.getOrNull()
        val primary = meshes?.maxByOrNull {
            it.boundingBox.width().coerceAtLeast(0) * it.boundingBox.height().coerceAtLeast(0)
        }
        return if (primary != null && primary.boundingBox.width() > 20 && primary.boundingBox.height() > 20) {
            primary
        } else {
            null
        }
    }

    private suspend fun detectFaceRotationFallback(bitmap: Bitmap): Int? {
        for (rotation in intArrayOf(270, 90, 180)) {
            val meshes = runCatching {
                faceMeshDetector.process(InputImage.fromBitmap(bitmap, rotation)).awaitResult()
            }.getOrNull()
            val primary = meshes?.maxByOrNull {
                it.boundingBox.width().coerceAtLeast(0) * it.boundingBox.height().coerceAtLeast(0)
            }
            if (primary != null && primary.boundingBox.width() > 20 && primary.boundingBox.height() > 20) {
                return rotation
            }
        }
        return null
    }

    private fun computeHeadRollDegrees(face: FaceMesh): Float {
        val leftEyeBox = pointsBoundingBox(face.getPoints(FaceMesh.LEFT_EYE)) ?: return 0f
        val rightEyeBox = pointsBoundingBox(face.getPoints(FaceMesh.RIGHT_EYE)) ?: return 0f

        val leftCx = (leftEyeBox.left + leftEyeBox.right) * 0.5f
        val leftCy = (leftEyeBox.top + leftEyeBox.bottom) * 0.5f
        val rightCx = (rightEyeBox.left + rightEyeBox.right) * 0.5f
        val rightCy = (rightEyeBox.top + rightEyeBox.bottom) * 0.5f

        var dx = leftCx - rightCx
        var dy = leftCy - rightCy
        // Normalize vector direction for front-camera mirroring so roll stays near 0 deg
        if (dx < 0f) {
            dx = -dx
            dy = -dy
        }
        if (dx <= 1e-3f && abs(dy) <= 1e-3f) return 0f
        return (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
    }

    private fun downscaleIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxDim || largest <= 0) return bitmap
        val scale = maxDim.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
    }

    private fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
        if (abs(degrees) < 0.01f) return source
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(
            source,
            0,
            0,
            source.width,
            source.height,
            matrix,
            true
        )
    }

    private fun defaultCropRect(faceRect: PixelRect, imageWidth: Int, imageHeight: Int): PixelRect {
        val padX = (faceRect.width * 0.08f).roundToInt()
        val padY = (faceRect.height * 0.08f).roundToInt()
        return PixelRect(
            left = faceRect.left - padX,
            top = faceRect.top - padY,
            right = faceRect.right + padX,
            bottom = faceRect.bottom + padY
        ).clampTo(imageWidth, imageHeight)
    }

    private fun extractFallbackOvalRois(
        faceRect: PixelRect,
        imageWidth: Int,
        imageHeight: Int
    ): FacialRois {
        val faceW = faceRect.width
        val faceH = faceRect.height
        val leftEyeBox = PixelRect(
            left = faceRect.left + (faceW * 0.56f).roundToInt(),
            top = faceRect.top + (faceH * 0.32f).roundToInt(),
            right = faceRect.left + (faceW * 0.80f).roundToInt(),
            bottom = faceRect.top + (faceH * 0.42f).roundToInt()
        ).clampTo(imageWidth, imageHeight)
        val rightEyeBox = PixelRect(
            left = faceRect.left + (faceW * 0.20f).roundToInt(),
            top = faceRect.top + (faceH * 0.32f).roundToInt(),
            right = faceRect.left + (faceW * 0.44f).roundToInt(),
            bottom = faceRect.top + (faceH * 0.42f).roundToInt()
        ).clampTo(imageWidth, imageHeight)
        val leftUnderEye = buildUnderEyeRoi(leftEyeBox, imageWidth, imageHeight)
        val rightUnderEye = buildUnderEyeRoi(rightEyeBox, imageWidth, imageHeight)
        val leftCheek = buildCheekRoi(leftUnderEye, leftEyeBox, faceH, imageWidth, imageHeight)
        val rightCheek = buildCheekRoi(rightUnderEye, rightEyeBox, faceH, imageWidth, imageHeight)
        val forehead = PixelRect(
            left = faceRect.left + (faceW * 0.26f).roundToInt(),
            top = faceRect.top + (faceH * 0.10f).roundToInt(),
            right = faceRect.left + (faceW * 0.74f).roundToInt(),
            bottom = faceRect.top + (faceH * 0.26f).roundToInt()
        ).clampTo(imageWidth, imageHeight)
        val noseBridge = PixelRect(
            left = faceRect.left + (faceW * 0.43f).roundToInt(),
            top = faceRect.top + (faceH * 0.34f).roundToInt(),
            right = faceRect.left + (faceW * 0.57f).roundToInt(),
            bottom = faceRect.top + (faceH * 0.60f).roundToInt()
        ).clampTo(imageWidth, imageHeight)
        val lip = PixelRect(
            left = faceRect.left + (faceW * 0.32f).roundToInt(),
            top = faceRect.top + (faceH * 0.68f).roundToInt(),
            right = faceRect.left + (faceW * 0.68f).roundToInt(),
            bottom = faceRect.top + (faceH * 0.80f).roundToInt()
        ).clampTo(imageWidth, imageHeight)
        val eyeLineY = (leftEyeBox.bottom + rightEyeBox.bottom) * 0.5f
        return FacialRois(
            leftUnderEye = leftUnderEye,
            rightUnderEye = rightUnderEye,
            leftCheek = leftCheek,
            rightCheek = rightCheek,
            forehead = forehead,
            noseBridge = noseBridge,
            lip = lip,
            eyeLineY = eyeLineY
        )
    }

    private fun extractFacialRois(
        face: FaceMesh,
        faceRect: PixelRect,
        imageWidth: Int,
        imageHeight: Int
    ): FacialRois {
        val faceW = faceRect.width
        val faceH = faceRect.height

        val leftEyeBox = pointsBoundingBox(face.getPoints(FaceMesh.LEFT_EYE))
            ?.clampTo(imageWidth, imageHeight)
            ?.takeIf { !it.isEmpty }
            ?: PixelRect(
                left = faceRect.left + (faceW * 0.58f).roundToInt(),
                top = faceRect.top + (faceH * 0.30f).roundToInt(),
                right = faceRect.left + (faceW * 0.82f).roundToInt(),
                bottom = faceRect.top + (faceH * 0.40f).roundToInt()
            )

        val rightEyeBox = pointsBoundingBox(face.getPoints(FaceMesh.RIGHT_EYE))
            ?.clampTo(imageWidth, imageHeight)
            ?.takeIf { !it.isEmpty }
            ?: PixelRect(
                left = faceRect.left + (faceW * 0.18f).roundToInt(),
                top = faceRect.top + (faceH * 0.30f).roundToInt(),
                right = faceRect.left + (faceW * 0.42f).roundToInt(),
                bottom = faceRect.top + (faceH * 0.40f).roundToInt()
            )

        val leftUnderEye = buildUnderEyeRoi(leftEyeBox, imageWidth, imageHeight)
        val rightUnderEye = buildUnderEyeRoi(rightEyeBox, imageWidth, imageHeight)
        val leftCheek = buildCheekRoi(leftUnderEye, leftEyeBox, faceH, imageWidth, imageHeight)
        val rightCheek = buildCheekRoi(rightUnderEye, rightEyeBox, faceH, imageWidth, imageHeight)

        val ovalBox = pointsBoundingBox(face.getPoints(FaceMesh.FACE_OVAL))
        val leftBrowBox = pointsBoundingBox(face.getPoints(FaceMesh.LEFT_EYEBROW_TOP))
        val rightBrowBox = pointsBoundingBox(face.getPoints(FaceMesh.RIGHT_EYEBROW_TOP))

        val ovalTop = ovalBox?.top ?: faceRect.top
        val browTop = listOfNotNull(leftBrowBox?.top, rightBrowBox?.top).minOrNull()
            ?: (faceRect.top + (faceH * 0.24f).roundToInt())
        val foreheadTop = (ovalTop + ((browTop - ovalTop) * 0.25f)).roundToInt()
        val foreheadBottom = (browTop - max(2, faceH / 30)).coerceAtLeast(foreheadTop + 3)

        val leftCenterX = (leftEyeBox.left + leftEyeBox.right) / 2
        val rightCenterX = (rightEyeBox.left + rightEyeBox.right) / 2
        val foreheadLeft = min(leftCenterX, rightCenterX)
        val foreheadRight = max(leftCenterX, rightCenterX).coerceAtLeast(foreheadLeft + 4)

        val forehead = PixelRect(
            left = foreheadLeft,
            top = foreheadTop,
            right = foreheadRight,
            bottom = foreheadBottom
        ).clampTo(imageWidth, imageHeight)

        val noseBox = pointsBoundingBox(face.getPoints(FaceMesh.NOSE_BRIDGE))
        val noseCenterX = noseBox?.let { (it.left + it.right) / 2 }
            ?: ((faceRect.left + faceRect.right) / 2)
        val noseHalfW = max(4, (faceW * 0.07f).roundToInt())
        val noseTop = noseBox?.top ?: min(leftEyeBox.top, rightEyeBox.top)
        val noseBottom = noseBox?.bottom ?: (faceRect.top + (faceH * 0.62f).roundToInt())
        val noseBridge = PixelRect(
            left = noseCenterX - noseHalfW,
            top = noseTop,
            right = noseCenterX + noseHalfW,
            bottom = noseBottom.coerceAtLeast(noseTop + 4)
        ).clampTo(imageWidth, imageHeight)

        val lipPoints = buildList {
            addAll(face.getPoints(FaceMesh.UPPER_LIP_TOP))
            addAll(face.getPoints(FaceMesh.UPPER_LIP_BOTTOM))
            addAll(face.getPoints(FaceMesh.LOWER_LIP_TOP))
            addAll(face.getPoints(FaceMesh.LOWER_LIP_BOTTOM))
        }
        val lip = pointsBoundingBox(lipPoints)
            ?.clampTo(imageWidth, imageHeight)
            ?.takeIf { !it.isEmpty }
            ?: PixelRect(
                left = faceRect.left + (faceW * 0.32f).roundToInt(),
                top = faceRect.top + (faceH * 0.72f).roundToInt(),
                right = faceRect.left + (faceW * 0.68f).roundToInt(),
                bottom = faceRect.top + (faceH * 0.85f).roundToInt()
            ).clampTo(imageWidth, imageHeight)

        val eyeLineY = (leftEyeBox.bottom + rightEyeBox.bottom) * 0.5f

        return FacialRois(
            leftUnderEye = leftUnderEye,
            rightUnderEye = rightUnderEye,
            leftCheek = leftCheek,
            rightCheek = rightCheek,
            forehead = forehead,
            noseBridge = noseBridge,
            lip = lip,
            eyeLineY = eyeLineY
        )
    }

    private fun buildUnderEyeRoi(
        eyeBox: PixelRect,
        imageWidth: Int,
        imageHeight: Int
    ): PixelRect {
        val eyeH = max(4, eyeBox.height)
        val top = eyeBox.bottom + max(1, eyeH / 4)
        val bottom = eyeBox.bottom + max(3, (eyeH * 1.4f).roundToInt())
        return PixelRect(
            left = eyeBox.left,
            top = top,
            right = eyeBox.right,
            bottom = bottom
        ).clampTo(imageWidth, imageHeight)
    }

    private fun buildCheekRoi(
        underEyeBox: PixelRect,
        eyeBox: PixelRect,
        faceHeight: Int,
        imageWidth: Int,
        imageHeight: Int
    ): PixelRect {
        val eyeH = max(4, eyeBox.height)
        val top = underEyeBox.bottom + max(1, eyeH / 3)
        val bottom = top + max(4, (faceHeight * 0.16f).roundToInt())
        return PixelRect(
            left = eyeBox.left,
            top = top,
            right = eyeBox.right,
            bottom = bottom
        ).clampTo(imageWidth, imageHeight)
    }

    private fun pointsBoundingBox(points: List<FaceMeshPoint>): PixelRect? {
        if (points.isEmpty()) return null
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = Float.MIN_VALUE
        var maxY = Float.MIN_VALUE
        for (pt in points) {
            val pos = pt.position
            if (pos.x < minX) minX = pos.x
            if (pos.y < minY) minY = pos.y
            if (pos.x > maxX) maxX = pos.x
            if (pos.y > maxY) maxY = pos.y
        }
        return PixelRect(
            left = minX.roundToInt(),
            top = minY.roundToInt(),
            right = maxX.roundToInt().coerceAtLeast(minX.roundToInt() + 1),
            bottom = maxY.roundToInt().coerceAtLeast(minY.roundToInt() + 1)
        )
    }

    private fun Rect.toPixelRect(): PixelRect = PixelRect(
        left = left,
        top = top,
        right = right,
        bottom = bottom
    )

    private data class FacialRois(
        val leftUnderEye: PixelRect,
        val rightUnderEye: PixelRect,
        val leftCheek: PixelRect,
        val rightCheek: PixelRect,
        val forehead: PixelRect,
        val noseBridge: PixelRect,
        val lip: PixelRect,
        val eyeLineY: Float
    )

    companion object {
        const val NO_FACE_DETECTED_REASON = "NO_FACE_DETECTED"
        private const val LIVE_MAX_DIM = 480
        private const val ANALYSIS_MAX_DIM = 1080
        private const val LIVE_ROLL_TOLERANCE_DEGREES = 8f
        private const val LIVE_YAW_MIN = 0.34f
        private const val LIVE_YAW_MAX = 0.66f
        private const val LIVE_MIN_HEIGHT_RATIO = 0.42f
        private const val LIVE_MAX_HEIGHT_RATIO = 0.70f
        private const val DESKEW_MIN_DEGREES = 1.5f
        private const val DESKEW_MAX_DEGREES = 35f
    }
}
