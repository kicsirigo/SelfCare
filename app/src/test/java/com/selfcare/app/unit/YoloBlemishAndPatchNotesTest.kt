package com.selfcare.app.unit

import com.selfcare.app.domain.cv.BlemishZoneCounts
import com.selfcare.app.domain.cv.YoloBlemishPostProcessor
import com.selfcare.app.ui.settings.PatchNotesCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloBlemishAndPatchNotesTest {

    @Test
    fun `yolo decoder ignores low confidence detections`() {
        val output = Array(5) { FloatArray(3) }
        output[0] = floatArrayOf(100f, 200f, 300f)
        output[1] = floatArrayOf(100f, 200f, 300f)
        output[2] = floatArrayOf(20f, 20f, 20f)
        output[3] = floatArrayOf(20f, 20f, 20f)
        output[4] = floatArrayOf(0.05f, 0.12f, 0.20f)

        val metrics = YoloBlemishPostProcessor.decode(output)
        assertEquals(0, metrics.estimatedSpotCount)
        assertEquals(0f, metrics.blemishScore, 0.001f)
        assertTrue(metrics.spots.isEmpty())
        assertEquals(0, metrics.zoneCounts.total)
    }

    @Test
    fun `yolo decoder merges overlapping boxes via NMS and maps spots to 4 facial zones`() {
        val output = Array(5) { FloatArray(6) }
        // 0 & 1 overlap on Forehead (cx=320, cy=120 -> norm y=0.1875 < 0.40)
        // 2 on Left Cheek (cx=180, cy=350 -> norm x=0.281, y=0.547)
        // 3 on Right Cheek (cx=460, cy=360 -> norm x=0.719, y=0.562)
        // 4 on Chin (cx=320, cy=520 -> norm y=0.8125 >= 0.70)
        // 5 below confidence threshold -> ignored
        output[0] = floatArrayOf(320f, 322f, 180f, 460f, 320f, 500f)
        output[1] = floatArrayOf(120f, 121f, 350f, 360f, 520f, 500f)
        output[2] = floatArrayOf(24f, 24f, 20f, 20f, 22f, 20f)
        output[3] = floatArrayOf(24f, 24f, 20f, 20f, 22f, 20f)
        output[4] = floatArrayOf(0.82f, 0.65f, 0.55f, 0.60f, 0.72f, 0.10f)

        val metrics = YoloBlemishPostProcessor.decode(output)
        assertEquals(4, metrics.estimatedSpotCount)
        assertEquals(4, metrics.spots.size)
        assertTrue(metrics.blemishScore in 0.30f..0.60f)

        assertEquals(1, metrics.zoneCounts.forehead)
        assertEquals(1, metrics.zoneCounts.leftCheek)
        assertEquals(1, metrics.zoneCounts.rightCheek)
        assertEquals(1, metrics.zoneCounts.chin)
        assertEquals(4, metrics.zoneCounts.total)

        // Normalized center coordinates are preserved
        val foreheadSpot = metrics.spots.first { it.centerYNorm < 0.40f }
        assertEquals(320f / 640f, foreheadSpot.centerXNorm, 0.001f)
        assertEquals(120f / 640f, foreheadSpot.centerYNorm, 0.001f)

        // BlemishZoneCounts JSON serialization roundtrip
        val restored = BlemishZoneCounts.fromJson(metrics.zoneCounts.toJson())
        assertEquals(metrics.zoneCounts, restored)
    }

    @Test
    fun `patch notes catalog lists v4_0_0 first with non-empty English highlights`() {
        val latest = PatchNotesCatalog.releases.first()
        assertEquals("v4.0.0", latest.version)
        assertTrue(latest.title.contains("Sera"))
        assertTrue(latest.highlights.isNotEmpty())
    }
}
