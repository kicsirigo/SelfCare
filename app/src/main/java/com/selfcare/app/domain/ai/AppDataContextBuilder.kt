package com.selfcare.app.domain.ai

import com.selfcare.app.data.local.UserSettings
import com.selfcare.app.data.local.entity.FaceCheckInEntity
import com.selfcare.app.data.local.entity.ProductEntity
import com.selfcare.app.data.local.entity.RoutineLogEntity
import com.selfcare.app.data.repository.RoutineRepository
import com.selfcare.app.domain.cv.BlemishZoneCounts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

data class AiChatContextScope(
    val includeRoutineHydration: Boolean = true,
    val includeShelfInci: Boolean = true,
    val includeFaceTrends: Boolean = true
)

/**
 * Builds a strictly anonymized, opt-in plain-text summary of selected in-app metrics
 * for the AI Coach Chat. Never includes photos, names, emails, or personal identifiers.
 */
object AppDataContextBuilder {

    fun buildContext(
        scope: AiChatContextScope,
        settings: UserSettings = UserSettings(),
        todayEpochDay: Long = LocalDate.now().toEpochDay(),
        routineLogs: List<RoutineLogEntity> = emptyList(),
        todayWaterMl: Int = 0,
        waterTargetMl: Int = settings.dailyWaterTargetMl,
        products: List<ProductEntity> = emptyList(),
        checkIns: List<FaceCheckInEntity> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowTime: LocalTime = LocalTime.now(zoneId)
    ): String {
        val sb = StringBuilder()
        val nowHm = nowTime.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
        val partOfDay = when (nowTime.hour) {
            in 5..10 -> "morning"
            in 11..14 -> "midday"
            in 15..17 -> "afternoon"
            in 18..21 -> "evening"
            else -> "night"
        }
        sb.appendLine("CURRENT LOCAL TIME: $nowHm ($partOfDay) — judge today's progress ONLY relative to this time of day.")

        if (scope.includeRoutineHydration) {
            sb.appendLine()
            sb.appendLine("ROUTINE ADHERENCE & HYDRATION (${LocalDate.ofEpochDay(todayEpochDay)}):")
            val todayLogs = routineLogs.filter { it.dateEpochDay == todayEpochDay && it.completedAtEpochMillis > 0L }
            val morningDone = todayLogs.any { it.period == RoutineRepository.PERIOD_MORNING }
            val eveningDone = todayLogs.any { it.period == RoutineRepository.PERIOD_EVENING }
            val hairDone = todayLogs.any { it.period == RoutineRepository.PERIOD_HAIR }
            sb.appendLine(
                "- Today's routines: Morning=${if (morningDone) "Done" else "Pending"}, " +
                    "Evening=${if (eveningDone) "Done" else "Pending"}, " +
                    "Hair=${if (hairDone) "Done" else "Pending"}"
            )

            val start7d = todayEpochDay - 6L
            val start30d = todayEpochDay - 29L
            val completed7d = routineLogs.count {
                it.dateEpochDay in start7d..todayEpochDay &&
                    it.completedAtEpochMillis > 0L &&
                    (it.period == RoutineRepository.PERIOD_MORNING || it.period == RoutineRepository.PERIOD_EVENING)
            }
            val completed30d = routineLogs.count {
                it.dateEpochDay in start30d..todayEpochDay &&
                    it.completedAtEpochMillis > 0L &&
                    (it.period == RoutineRepository.PERIOD_MORNING || it.period == RoutineRepository.PERIOD_EVENING)
            }
            val rate7d = ((completed7d / 14f) * 100f).roundToInt().coerceIn(0, 100)
            val rate30d = ((completed30d / 60f) * 100f).roundToInt().coerceIn(0, 100)
            sb.appendLine("- AM/PM routine adherence: 7d=$rate7d% ($completed7d/14), 30d=$rate30d% ($completed30d/60)")

            val safeTargetMl = waterTargetMl.coerceAtLeast(1)
            val waterPct = ((todayWaterMl.toFloat() / safeTargetMl) * 100f).roundToInt().coerceAtLeast(0)
            sb.appendLine("- Hydration: $todayWaterMl / $safeTargetMl ml ($waterPct%)")

            settings.lastShaveEpochDay?.let { lastShave ->
                val daysSince = (todayEpochDay - lastShave).toInt().coerceAtLeast(0)
                sb.appendLine("- Shave interval: $daysSince day(s) since last shave (target every ${settings.shaveIntervalDays} days)")
            }
        }

        if (scope.includeShelfInci) {
            sb.appendLine()
            sb.appendLine("SKINCARE & HAIR SHELF (${products.size} products):")
            if (products.isEmpty()) {
                sb.appendLine("- No products added yet.")
            } else {
                products.take(20).forEach { p ->
                    val label = listOf(p.brand.trim(), p.name.trim())
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                    val defaultTag = if (p.isDefaultInRoutine) "default" else "optional"
                    val inciSummary = extractInciSummary(p)
                    val inciSuffix = if (inciSummary.isNotBlank()) " | INCI: $inciSummary" else ""
                    sb.appendLine("  * [${p.routineSlot} / ${p.category} / $defaultTag] $label$inciSuffix")
                }
            }
        }

        if (scope.includeFaceTrends) {
            sb.appendLine()
            sb.appendLine("FACE & HAIR CHECK-IN TRENDS (numeric metrics only, no photos):")
            if (checkIns.isEmpty()) {
                sb.appendLine("- No face check-ins recorded yet.")
            } else {
                val sorted = checkIns.sortedByDescending { it.timestampEpochMillis }
                val latest = sorted.first()
                val zones = BlemishZoneCounts.fromJson(latest.blemishZonesJson)
                val zoneSummary = if (zones.total == 0) {
                    "All 4 zones clear"
                } else {
                    "Forehead=${zones.forehead}, LeftCheek=${zones.leftCheek}, RightCheek=${zones.rightCheek}, Chin=${zones.chin}"
                }
                sb.appendLine(
                    "- Latest check-in (${LocalDate.ofEpochDay(latest.dateEpochDay)}): " +
                        "underEyeDelta=${String.format(Locale.US, "%.1f", latest.underEyeDeltaLab)}, " +
                        "redness=${String.format(Locale.US, "%.2f", latest.skinRednessIndex)}, " +
                        "texture=${String.format(Locale.US, "%.1f", latest.skinTextureVariance)}, " +
                        "lipDryness=${String.format(Locale.US, "%.2f", latest.lipDrynessScore)}, " +
                        "tZoneShine=${String.format(Locale.US, "%.2f", latest.tZoneShineScore)}, " +
                        "blemishScore=${String.format(Locale.US, "%.2f", latest.blemishScore)} (spots=${latest.blemishCount}), " +
                        "stubble=${String.format(Locale.US, "%.2f", latest.stubbleScore)}, " +
                        "hairToFace=${String.format(Locale.US, "%.2f", latest.hairToFaceRatio)}, " +
                        "lighting=${(latest.lightingQualityScore * 100f).roundToInt()}%"
                )
                sb.appendLine("- Latest 4-zone blemish map: $zoneSummary")

                if (sorted.size >= 2) {
                    val avgUnderEye = sorted.map { it.underEyeDeltaLab }.average()
                    val avgRedness = sorted.map { it.skinRednessIndex }.average()
                    val avgTexture = sorted.map { it.skinTextureVariance }.average()
                    val avgShine = sorted.map { it.tZoneShineScore }.average()
                    val avgBlemish = sorted.map { it.blemishScore }.average()
                    sb.appendLine(
                        "- Recent ${sorted.size}-check-in average: " +
                            "underEye=${String.format(Locale.US, "%.1f", avgUnderEye)}, " +
                            "redness=${String.format(Locale.US, "%.2f", avgRedness)}, " +
                            "texture=${String.format(Locale.US, "%.1f", avgTexture)}, " +
                            "tZoneShine=${String.format(Locale.US, "%.2f", avgShine)}, " +
                            "blemishScore=${String.format(Locale.US, "%.2f", avgBlemish)}"
                    )
                }
            }
        }

        return sb.toString().trim()
    }

    private fun extractInciSummary(product: ProductEntity): String {
        val matchedNames = runCatching {
            if (product.matchedInciJson.isBlank()) return@runCatching emptyList()
            Json.parseToJsonElement(product.matchedInciJson).jsonArray.mapNotNull { elem ->
                val obj = elem.jsonObject
                (obj["canonicalName"] ?: obj["name"] ?: obj["matchedAlias"])
                    ?.jsonPrimitive
                    ?.content
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }.distinct()
        }.getOrDefault(emptyList())

        if (matchedNames.isNotEmpty()) {
            return matchedNames.take(8).joinToString(", ")
        }
        return product.rawIngredientsText
            .replace('\n', ' ')
            .trim()
            .take(160)
    }
}
