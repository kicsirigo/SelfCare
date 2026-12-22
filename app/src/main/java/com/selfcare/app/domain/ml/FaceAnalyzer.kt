package com.selfcare.app.domain.ml

import android.graphics.Bitmap
import com.selfcare.app.domain.cv.BlemishZoneCounts

enum class LiveDistanceStatus { TOO_CLOSE, OK, TOO_FAR }

data class LiveFaceGuidance(
    val faceDetected: Boolean,
    val headRollDegrees: Float = 0f,
    val isRollStraight: Boolean = false,
    val yawSymmetryRatio: Float = 0.5f,
    val isYawStraight: Boolean = false,
    val faceHeightRatio: Float = 0f,
    val distanceStatus: LiveDistanceStatus = LiveDistanceStatus.TOO_FAR,
    val sharpnessScore: Float = 0f,
    val isSharp: Boolean = false,
    val isReadyToCapture: Boolean = false
)

data class FaceAnalysisResult(
    val underEyeDeltaLab: Float,
    val skinRednessIndex: Float,
    val skinTextureVariance: Float,
    val lipDrynessScore: Float,
    val hairToFaceRatio: Float,
    val lightingQualityScore: Float,
    val isLightingAcceptable: Boolean,
    val lightingWarningReason: String? = null,
    val hairCrownVolumeScore: Float = (hairToFaceRatio * 1.4f).coerceIn(0f, 1f),
    val hairShineScore: Float = if (hairToFaceRatio > 0f) 0.72f else 0f,
    val hairForeheadCoverage: Float = (hairToFaceRatio * 0.6f).coerceIn(0f, 1f),
    val hairTempleSymmetryScore: Float = if (hairToFaceRatio > 0f) 0.88f else 0f,
    val blemishScore: Float = 0f,
    val blemishCount: Int = 0,
    val stubbleScore: Float = 0f,
    val tZoneShineScore: Float = 0f,
    val blemishZoneCounts: BlemishZoneCounts = BlemishZoneCounts(),
    val blemishEngineUsed: String = "CIELAB_CV",
    val skinSignalsEngineUsed: String = "CIELAB_CV",
    val faceMeshUsed: Boolean = false,
    val hairSegmentationUsed: Boolean = false,
    val analysisDurationMs: Long = 0L
)

interface FaceAnalyzer {
    suspend fun analyze(bitmap: Bitmap): FaceAnalysisResult
    suspend fun analyze(bitmap: Bitmap, rotationDegrees: Int): FaceAnalysisResult = analyze(bitmap)
    suspend fun isFacePresent(bitmap: Bitmap): Boolean = true
    suspend fun evaluateLiveFrame(bitmap: Bitmap, rotationDegrees: Int = 0): LiveFaceGuidance =
        LiveFaceGuidance(faceDetected = isFacePresent(bitmap))
    fun warmUp() {}
}

class StubFaceAnalyzer : FaceAnalyzer {
    override suspend fun analyze(bitmap: Bitmap): FaceAnalysisResult = FaceAnalysisResult(
        underEyeDeltaLab = 0f,
        skinRednessIndex = 0f,
        skinTextureVariance = 0f,
        lipDrynessScore = 0f,
        hairToFaceRatio = 0f,
        lightingQualityScore = 0f,
        isLightingAcceptable = false,
        lightingWarningReason = "FaceAnalyzer not configured"
    )
}
