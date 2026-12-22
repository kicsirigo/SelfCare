package com.selfcare.app.e2e

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.selfcare.app.BuildConfig
import com.selfcare.app.MainActivity
import com.selfcare.app.data.local.AppLanguage
import com.selfcare.app.data.local.entity.FaceCheckInEntity
import com.selfcare.app.data.local.entity.HaircutBaselineEntity
import com.selfcare.app.data.local.entity.HygieneLogEntity
import com.selfcare.app.data.local.entity.RoutineLogEntity
import com.selfcare.app.data.local.entity.WaterLogEntity
import com.selfcare.app.data.repository.RoutineRepository
import com.selfcare.app.domain.inci.InciConflictDetector
import com.selfcare.app.ui.theme.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Generates real Jetpack Compose + Android Skia native screenshots of all 4 Sera tabs
 * populated with realistic English skincare, hair, INCI & hydration demo data.
 *
 * Run manually with:
 *   GENERATE_README_SCREENSHOTS=true JAVA_HOME=/home/mate/android-tools/jdk-21 \
 *     ./gradlew :app:testDebugUnitTest --tests "com.selfcare.app.e2e.ReadmeScreenshotGeneratorTest" --rerun --no-daemon
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-xhdpi")
class ReadmeScreenshotGeneratorTest {

    private val e2eRule = SelfCareE2ERule()
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(e2eRule).around(composeRule)

    @Test
    fun captureAllFourRealAppScreens() {
        Assume.assumeTrue(
            "Set GENERATE_README_SCREENSHOTS=true to regenerate README screenshots",
            System.getenv("GENERATE_README_SCREENSHOTS") == "true" ||
                System.getProperty("generateReadmeScreenshots") == "true"
        )

        val outDir = File("/home/mate/selfcare-android/docs/screenshots").apply { mkdirs() }

        // Infinite 120Hz animations (streak flame, framing scanline) never become "idle" automatically,
        // so drive the Compose clock deterministically instead of calling waitForIdle().
        composeRule.mainClock.autoAdvance = false

        runBlocking {
            seedEnglishDemoData()
        }

        // Let initial state + spring animations settle
        settleUi()

        // 1. Today Hub & Smart Routine Coach (+250 ml Hydration Pulse)
        captureToFile(File(outDir, "v400_real_01_today_hub.png"))

        // 2. Face & Hair Check-In (T-Zone Shine + 4-Zone Blemish Breakdown)
        composeRule.onNodeWithTag("nav_checkin").performClick()
        settleUi()
        captureToFile(File(outDir, "v400_real_02_face_hair_checkin.png"))

        // 3. Product Shelf & INCI Conflict Engine
        composeRule.onNodeWithTag("nav_shelf").performClick()
        settleUi()
        captureToFile(File(outDir, "v400_real_03_shelf_inci.png"))

        // 4. Personal Trends (7d/30d Baselines, T-Zone Shine & Blemish Zones)
        composeRule.onNodeWithTag("nav_trends").performClick()
        settleUi()
        captureToFile(File(outDir, "v400_real_04_trends.png"))
    }

    private fun settleUi() {
        repeat(24) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            composeRule.mainClock.advanceTimeBy(80L)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun captureToFile(file: File) {
        var captured: Bitmap? = null
        composeRule.activityRule.scenario.onActivity { activity ->
            val root = activity.window.decorView
            val width = root.width.coerceAtLeast(1)
            val height = root.height.coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            root.draw(canvas)
            captured = bitmap
        }
        val bitmap = requireNotNull(captured) { "Failed to capture decorView bitmap" }
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()
    }

    private suspend fun seedEnglishDemoData() {
        val nowMs = e2eRule.clock.millis()
        val today = e2eRule.container.routineRepository.currentEpochDay()

        val settings = e2eRule.settingsRepository
        settings.setThemeMode(ThemeMode.AMOLED)
        settings.setAppLanguage(AppLanguage.EN)
        settings.setLastSeenVersionCode(BuildConfig.VERSION_CODE)
        settings.setHasCompletedOnboarding(true)
        settings.setDailyWaterTargetMl(2500)
        settings.setShaveIntervalDays(3)
        settings.setLastShaveEpochDay(today - 2L)
        settings.setHaircutThresholdPercent(20)

        val productRepo = e2eRule.container.productRepository
        val cleanser = productRepo.saveProduct(
            name = "CeraVe Foaming Cleanser",
            brand = "CeraVe",
            category = "OTHER",
            routineSlot = InciConflictDetector.SLOT_BOTH,
            isDefaultInRoutine = true,
            rawIngredientsText = "Aqua, Cocamidopropyl Hydroxysultaine, Glycerin, Niacinamide, Ceramide NP, Ceramide AP"
        )
        val epiduo = productRepo.saveProduct(
            name = "Epiduo 0.1% / 2.5% Gel",
            brand = "Galderma",
            category = "RX_TREATMENT",
            routineSlot = InciConflictDetector.SLOT_EVENING,
            isDefaultInRoutine = true,
            rawIngredientsText = "Adapalene, Benzoyl Peroxide, Propylene Glycol, Glycerin"
        )
        val cicaplast = productRepo.saveProduct(
            name = "Cicaplast Baume B5+",
            brand = "La Roche-Posay",
            category = "OTHER",
            routineSlot = InciConflictDetector.SLOT_BOTH,
            isDefaultInRoutine = true,
            rawIngredientsText = "Aqua, Hydrogenated Polyisobutene, Glycerin, Panthenol, Madecassoside, Shea Butter"
        )
        val spf = productRepo.saveProduct(
            name = "Anthelios UVMune 400 SPF 50+",
            brand = "La Roche-Posay",
            category = "OTHER",
            routineSlot = InciConflictDetector.SLOT_MORNING,
            isDefaultInRoutine = true,
            rawIngredientsText = "Aqua, Alcohol Denat, Glycerin, Silica, Tocopherol"
        )
        productRepo.saveProduct(
            name = "Alpecin C1 Caffeine Shampoo",
            brand = "Alpecin",
            category = "SHAMPOO",
            routineSlot = InciConflictDetector.SLOT_HAIR,
            isDefaultInRoutine = true,
            rawIngredientsText = "Aqua, Sodium Laureth Sulfate, Caffeine, Niacinamide, Zinc PCA"
        )

        val db = e2eRule.database

        // 7-day routine streak + today's morning completed
        for (offset in 7L downTo 1L) {
            val d = today - offset
            val ts = nowMs - offset * 86_400_000L
            db.routineDao().upsert(
                RoutineLogEntity(
                    dateEpochDay = d,
                    period = RoutineRepository.PERIOD_MORNING,
                    completedAtEpochMillis = ts - 36_000_000L,
                    productIdsJson = "[${cleanser.id},${cicaplast.id},${spf.id}]",
                    skippedProductIdsJson = "[]"
                )
            )
            db.routineDao().upsert(
                RoutineLogEntity(
                    dateEpochDay = d,
                    period = RoutineRepository.PERIOD_EVENING,
                    completedAtEpochMillis = ts,
                    productIdsJson = "[${cleanser.id},${epiduo.id},${cicaplast.id}]",
                    skippedProductIdsJson = "[]"
                )
            )
        }
        db.routineDao().upsert(
            RoutineLogEntity(
                dateEpochDay = today,
                period = RoutineRepository.PERIOD_MORNING,
                completedAtEpochMillis = nowMs - 39_600_000L,
                productIdsJson = "[${cleanser.id},${cicaplast.id},${spf.id}]",
                skippedProductIdsJson = "[]"
            )
        )

        // Daily habits for today
        db.hygieneDao().upsert(
            HygieneLogEntity(
                dateEpochDay = today,
                habitKey = "teeth_morning",
                label = "Morning Teeth",
                completed = true,
                completedAtEpochMillis = nowMs - 39_000_000L
            )
        )
        db.hygieneDao().upsert(
            HygieneLogEntity(
                dateEpochDay = today,
                habitKey = "shower",
                label = "Shower",
                completed = true,
                completedAtEpochMillis = nowMs - 38_000_000L
            )
        )
        db.hygieneDao().upsert(
            HygieneLogEntity(
                dateEpochDay = today,
                habitKey = "lip_balm",
                label = "Lip Balm",
                completed = true,
                completedAtEpochMillis = nowMs - 20_000_000L
            )
        )

        // Hydration logs today (1,750 / 2,500 ml)
        val hydrationDao = db.hydrationDao()
        hydrationDao.insertWater(WaterLogEntity(dateEpochDay = today, amountMl = 750, loggedAtEpochMillis = nowMs - 30_000_000L))
        hydrationDao.insertWater(WaterLogEntity(dateEpochDay = today, amountMl = 500, loggedAtEpochMillis = nowMs - 18_000_000L))
        hydrationDao.insertWater(WaterLogEntity(dateEpochDay = today, amountMl = 500, loggedAtEpochMillis = nowMs - 6_000_000L))

        // Haircut baseline + 7-day improving Face & Hair Check-In series (with T-Zone Shine & 4-zone blemishes)
        db.haircutBaselineDao().insert(
            HaircutBaselineEntity(
                baselineRatio = 0.41f,
                growthThresholdPercent = 20f,
                recordedAtEpochMillis = nowMs - 18L * 86_400_000L,
                isActive = true
            )
        )
        for (offset in 6L downTo 0L) {
            val progress = (6 - offset) / 6f
            val zonesJson = when {
                offset >= 4L -> """{"FOREHEAD":2,"LEFT_CHEEK":1,"RIGHT_CHEEK":1,"CHIN":1}"""
                offset >= 1L -> """{"FOREHEAD":1,"LEFT_CHEEK":1,"RIGHT_CHEEK":0,"CHIN":0}"""
                else -> """{"FOREHEAD":1,"LEFT_CHEEK":0,"RIGHT_CHEEK":0,"CHIN":0}"""
            }
            db.faceCheckInDao().insert(
                FaceCheckInEntity(
                    dateEpochDay = today - offset,
                    timestampEpochMillis = nowMs - offset * 86_400_000L,
                    underEyeDeltaLab = 14.5f - progress * 4.5f,
                    skinRednessIndex = 0.31f - progress * 0.11f,
                    skinTextureVariance = 18.0f - progress * 5.5f,
                    lipDrynessScore = 0.34f - progress * 0.12f,
                    hairToFaceRatio = 0.43f + progress * 0.03f,
                    lightingQualityScore = 0.92f,
                    blemishScore = 0.28f - progress * 0.17f,
                    blemishCount = if (offset >= 4L) 5 else if (offset >= 1L) 2 else 1,
                    stubbleScore = if (offset == 0L) 0.44f else 0.24f,
                    tZoneShineScore = 0.48f - progress * 0.24f,
                    blemishZonesJson = zonesJson
                )
            )
        }
    }
}
