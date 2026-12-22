package com.selfcare.app.domain.cv

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.min

enum class FaceBlemishZone { FOREHEAD, LEFT_CHEEK, RIGHT_CHEEK, CHIN }

data class BlemishSpot(
    val centerXNorm: Float,
    val centerYNorm: Float,
    val confidence: Float
)

@Serializable
data class BlemishZoneCounts(
    val forehead: Int = 0,
    val leftCheek: Int = 0,
    val rightCheek: Int = 0,
    val chin: Int = 0
) {
    val total: Int get() = forehead + leftCheek + rightCheek + chin

    fun toJson(): String =
        """{"FOREHEAD":$forehead,"LEFT_CHEEK":$leftCheek,"RIGHT_CHEEK":$rightCheek,"CHIN":$chin}"""

    companion object {
        fun fromJson(raw: String?): BlemishZoneCounts {
            if (raw.isNullOrBlank()) return BlemishZoneCounts()
            return runCatching {
                val obj = Json.parseToJsonElement(raw).jsonObject
                BlemishZoneCounts(
                    forehead = (obj["FOREHEAD"] ?: obj["forehead"])?.jsonPrimitive?.intOrNull?.coerceAtLeast(0) ?: 0,
                    leftCheek = (obj["LEFT_CHEEK"] ?: obj["leftCheek"])?.jsonPrimitive?.intOrNull?.coerceAtLeast(0) ?: 0,
                    rightCheek = (obj["RIGHT_CHEEK"] ?: obj["rightCheek"])?.jsonPrimitive?.intOrNull?.coerceAtLeast(0) ?: 0,
                    chin = (obj["CHIN"] ?: obj["chin"])?.jsonPrimitive?.intOrNull?.coerceAtLeast(0) ?: 0
                )
            }.getOrDefault(BlemishZoneCounts())
        }
    }
}

data class BlemishMetrics(
    val blemishScore: Float,
    val estimatedSpotCount: Int,
    val spots: List<BlemishSpot> = emptyList(),
    val zoneCounts: BlemishZoneCounts = BlemishZoneCounts()
)

data class BlemishBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float
)

/**
 * Pure-Kotlin post-processor for single-class YOLOv8 ONNX output tensor of shape [1, 5, N]
 * (channels: cx, cy, w, h, confidence). Applies confidence thresholding and greedy IoU NMS.
 */
object YoloBlemishPostProcessor {

    const val DEFAULT_CONFIDENCE_THRESHOLD = 0.26f
    const val DEFAULT_IOU_THRESHOLD = 0.45f

    fun decode(
        output: Array<FloatArray>,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
        iouThreshold: Float = DEFAULT_IOU_THRESHOLD,
        inputSize: Float = 640f,
        eyeLineYNorm: Float = 0.40f,
        mouthLineYNorm: Float = 0.70f,
        midlineXNorm: Float = 0.50f
    ): BlemishMetrics {
        if (output.size < 5) return BlemishMetrics(0f, 0)
        val cxRow = output[0]
        val cyRow = output[1]
        val wRow = output[2]
        val hRow = output[3]
        val confRow = output[4]
        val count = minOf(cxRow.size, cyRow.size, wRow.size, hRow.size, confRow.size)
        if (count == 0) return BlemishMetrics(0f, 0)

        val candidates = ArrayList<BlemishBox>()
        for (i in 0 until count) {
            val conf = confRow[i]
            if (conf < confidenceThreshold) continue
            val w = wRow[i]
            val h = hRow[i]
            if (w <= 1f || h <= 1f) continue
            val cx = cxRow[i]
            val cy = cyRow[i]
            candidates.add(
                BlemishBox(
                    left = cx - w * 0.5f,
                    top = cy - h * 0.5f,
                    right = cx + w * 0.5f,
                    bottom = cy + h * 0.5f,
                    confidence = conf.coerceIn(0f, 1f)
                )
            )
        }

        if (candidates.isEmpty()) return BlemishMetrics(0f, 0)

        candidates.sortByDescending { it.confidence }
        val kept = ArrayList<BlemishBox>()
        for (box in candidates) {
            var suppressed = false
            for (accepted in kept) {
                if (iou(box, accepted) > iouThreshold) {
                    suppressed = true
                    break
                }
            }
            if (!suppressed) {
                kept.add(box)
            }
        }

        val safeInputSize = inputSize.coerceAtLeast(1f)
        val spots = ArrayList<BlemishSpot>(kept.size)
        var severitySum = 0f
        for (box in kept) {
            // Higher-confidence lesions contribute slightly more severity
            severitySum += (0.55f + box.confidence * 0.75f)
            val centerXNorm = (((box.left + box.right) * 0.5f) / safeInputSize).coerceIn(0f, 1f)
            val centerYNorm = (((box.top + box.bottom) * 0.5f) / safeInputSize).coerceIn(0f, 1f)
            spots.add(
                BlemishSpot(
                    centerXNorm = centerXNorm,
                    centerYNorm = centerYNorm,
                    confidence = box.confidence
                )
            )
        }
        val normalizedScore = (severitySum / 10f).coerceIn(0f, 1f)
        val zoneCounts = mapSpotsToZones(
            spots = spots,
            eyeLineYNorm = eyeLineYNorm,
            mouthLineYNorm = mouthLineYNorm,
            midlineXNorm = midlineXNorm
        )
        return BlemishMetrics(
            blemishScore = normalizedScore,
            estimatedSpotCount = kept.size,
            spots = spots,
            zoneCounts = zoneCounts
        )
    }

    fun mapSpotsToZones(
        spots: List<BlemishSpot>,
        eyeLineYNorm: Float = 0.40f,
        mouthLineYNorm: Float = 0.70f,
        midlineXNorm: Float = 0.50f
    ): BlemishZoneCounts {
        var forehead = 0
        var leftCheek = 0
        var rightCheek = 0
        var chin = 0
        for (spot in spots) {
            when {
                spot.centerYNorm < eyeLineYNorm -> forehead++
                spot.centerYNorm >= mouthLineYNorm -> chin++
                spot.centerXNorm < midlineXNorm -> leftCheek++
                else -> rightCheek++
            }
        }
        return BlemishZoneCounts(
            forehead = forehead,
            leftCheek = leftCheek,
            rightCheek = rightCheek,
            chin = chin
        )
    }

    internal fun iou(a: BlemishBox, b: BlemishBox): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        val interW = (interRight - interLeft).coerceAtLeast(0f)
        val interH = (interBottom - interTop).coerceAtLeast(0f)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val areaA = ((a.right - a.left).coerceAtLeast(0f)) * ((a.bottom - a.top).coerceAtLeast(0f))
        val areaB = ((b.right - b.left).coerceAtLeast(0f)) * ((b.bottom - b.top).coerceAtLeast(0f))
        val union = areaA + areaB - interArea
        return if (union > 0f) interArea / union else 0f
    }
}
