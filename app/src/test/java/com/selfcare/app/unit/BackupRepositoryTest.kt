package com.selfcare.app.unit

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.selfcare.app.data.local.AppLanguage
import com.selfcare.app.data.local.SelfCareDatabase
import com.selfcare.app.data.local.SettingsRepository
import com.selfcare.app.data.local.UserSettings
import com.selfcare.app.data.local.entity.FaceCheckInEntity
import com.selfcare.app.data.local.entity.HaircutBaselineEntity
import com.selfcare.app.data.local.entity.HygieneLogEntity
import com.selfcare.app.data.local.entity.ProductEntity
import com.selfcare.app.data.local.entity.RoutineLogEntity
import com.selfcare.app.data.local.entity.WaterLogEntity
import com.selfcare.app.data.repository.BackupRepository
import com.selfcare.app.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class BackupRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: SelfCareDatabase
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var backupRepository: BackupRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            SelfCareDatabase::class.java
        ).allowMainThreadQueries().build()

        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { tempFolder.newFile("test_settings.preferences_pb") }
        )
        settingsRepository = SettingsRepository(dataStore)
        backupRepository = BackupRepository(
            database = database,
            settingsRepository = settingsRepository,
            clock = Clock.fixed(Instant.parse("2026-05-10T12:00:00Z"), ZoneId.of("UTC"))
        )
    }

    @After
    fun tearDown() {
        database.close()
        dataStoreScope.cancel()
    }

    @Test
    fun exportAndImportRoundtripRestoresAllSixEntitiesAndSettings() = runTest {
        val expectedSettings = UserSettings(
            themeMode = ThemeMode.AMOLED,
            appLanguage = AppLanguage.HU,
            morningReminderEnabled = true,
            morningReminderHour = 7,
            morningReminderMinute = 30,
            eveningReminderEnabled = true,
            eveningReminderHour = 22,
            eveningReminderMinute = 15,
            waterReminderEnabled = true,
            waterReminderHour = 14,
            waterReminderMinute = 45,
            autoDeleteCheckInPhotos = true,
            haircutThresholdPercent = 25,
            shaveIntervalDays = 4,
            dailyWaterTargetMl = 3000
        )
        settingsRepository.replaceAll(expectedSettings)

        val product = ProductEntity(
            id = 10L,
            name = "Hydrating Serum",
            brand = "SkinLab",
            barcode = "1234567890123",
            category = "SERUM",
            routineSlot = "BOTH",
            isDefaultInRoutine = true,
            rawIngredientsText = "Aqua, Glycerin, Niacinamide",
            matchedInciJson = """["Niacinamide"]""",
            source = "MANUAL",
            createdAtEpochMillis = 1_000L,
            updatedAtEpochMillis = 2_000L
        )
        val routineLog = RoutineLogEntity(
            id = 20L,
            dateEpochDay = 20_583L,
            period = "MORNING",
            productIdsJson = "[10]",
            skippedProductIdsJson = "[]",
            completedAtEpochMillis = 3_000L,
            notes = "Felt great"
        )
        val faceCheckIn = FaceCheckInEntity(
            id = 30L,
            dateEpochDay = 20_583L,
            timestampEpochMillis = 4_000L,
            underEyeDeltaLab = 12.5f,
            skinRednessIndex = 0.18f,
            skinTextureVariance = 4.2f,
            lipDrynessScore = 0.25f,
            hairToFaceRatio = 0.42f,
            lightingQualityScore = 0.91f,
            photoPath = null,
            notes = "Good daylight",
            tZoneShineScore = 0.31f,
            blemishZonesJson = """{"FOREHEAD":1,"LEFT_CHEEK":0,"RIGHT_CHEEK":2,"CHIN":1}"""
        )
        val hygieneLog = HygieneLogEntity(
            id = 40L,
            dateEpochDay = 20_583L,
            habitKey = "SHOWER",
            label = "Shower or Bath",
            isCustom = false,
            completed = true,
            completedAtEpochMillis = 5_000L
        )
        val haircutBaseline = HaircutBaselineEntity(
            id = 50L,
            baselineRatio = 0.35f,
            growthThresholdPercent = 25f,
            recordedAtEpochMillis = 6_000L,
            isActive = true
        )
        val waterLog = WaterLogEntity(
            id = 60L,
            dateEpochDay = 20_583L,
            amountMl = 500,
            loggedAtEpochMillis = 7_000L
        )

        database.productDao().insert(product)
        database.routineDao().upsert(routineLog)
        database.faceCheckInDao().insert(faceCheckIn)
        database.hygieneDao().upsert(hygieneLog)
        database.haircutBaselineDao().insert(haircutBaseline)
        database.hydrationDao().insertWater(waterLog)

        val exportedJson = backupRepository.exportToJson()

        // Wipe database and reset settings
        database.routineDao().deleteAll()
        database.productDao().deleteAll()
        database.faceCheckInDao().deleteAll()
        database.hygieneDao().deleteAll()
        database.haircutBaselineDao().deleteAll()
        database.hydrationDao().clearAllWater()
        settingsRepository.replaceAll(UserSettings())

        val result = backupRepository.importFromJson(exportedJson)
        assertTrue(result.isSuccess)
        val summary = result.getOrThrow()
        assertEquals(1, summary.routineLogsCount)
        assertEquals(1, summary.productsCount)
        assertEquals(1, summary.faceCheckInsCount)
        assertEquals(1, summary.hygieneLogsCount)
        assertEquals(1, summary.haircutBaselinesCount)
        assertEquals(1, summary.waterLogsCount)

        assertEquals(listOf(product), database.productDao().getAllOnce())
        assertEquals(listOf(routineLog), database.routineDao().getAllOnce())
        assertEquals(listOf(faceCheckIn), database.faceCheckInDao().getAllOnce())
        assertEquals(listOf(hygieneLog), database.hygieneDao().getAllOnce())
        assertEquals(listOf(haircutBaseline), database.haircutBaselineDao().getAllOnce())
        assertEquals(listOf(waterLog), database.hydrationDao().getAllWater())
        assertEquals(expectedSettings, settingsRepository.getSettingsOnce())
    }

    @Test
    fun importFromLegacyV3JsonIgnoresDeletedNutritionFieldsAndRestoresSkincareAndWater() = runTest {
        val legacyV3Json = """
            {
              "schemaVersion": 1,
              "exportedAtEpochMillis": 1700000000000,
              "settings": {
                "themeMode": "AMOLED",
                "appLanguage": "EN",
                "dailyWaterTargetMl": 2750,
                "birthDateIso": "1999-01-15",
                "dailyCalorieTarget": 2200,
                "dailyProteinTargetGrams": 160
              },
              "routineLogs": [],
              "products": [
                {
                  "id": 1,
                  "name": "CeraVe Cleanser",
                  "brand": "CeraVe",
                  "category": "OTHER",
                  "routineSlot": "BOTH",
                  "isDefaultInRoutine": true,
                  "rawIngredientsText": "Aqua, Glycerin",
                  "matchedInciJson": "[]",
                  "source": "MANUAL",
                  "createdAtEpochMillis": 1000,
                  "updatedAtEpochMillis": 1000
                }
              ],
              "faceCheckIns": [
                {
                  "id": 2,
                  "dateEpochDay": 20583,
                  "timestampEpochMillis": 4000,
                  "underEyeDeltaLab": 10.0,
                  "skinRednessIndex": 0.20,
                  "skinTextureVariance": 5.0,
                  "lipDrynessScore": 0.22,
                  "hairToFaceRatio": 0.40,
                  "lightingQualityScore": 0.90
                }
              ],
              "hygieneLogs": [],
              "haircutBaselines": [],
              "waterLogs": [
                { "id": 3, "dateEpochDay": 20583, "amountMl": 350, "loggedAtEpochMillis": 8000 }
              ],
              "nutritionLogs": [
                { "id": 99, "name": "Oatmeal", "caloriesKcal": 450 }
              ],
              "customRecipes": [{ "id": 1, "name": "Smoothie" }],
              "activityLogs": [{ "id": 1, "activityName": "Run" }],
              "weightLogs": [{ "id": 1, "weightKg": 74.0 }]
            }
        """.trimIndent()

        val result = backupRepository.importFromJson(legacyV3Json)
        assertTrue("Expected v3.x legacy backup to import cleanly: $result", result.isSuccess)
        val summary = result.getOrThrow()
        assertEquals(1, summary.productsCount)
        assertEquals(1, summary.faceCheckInsCount)
        assertEquals(1, summary.waterLogsCount)

        val checkIn = database.faceCheckInDao().getAllOnce().single()
        assertEquals(0f, checkIn.tZoneShineScore, 0.001f)
        assertEquals("{}", checkIn.blemishZonesJson)
        assertEquals(350, database.hydrationDao().getAllWater().single().amountMl)
        assertEquals(2750, settingsRepository.getSettingsOnce().dailyWaterTargetMl)
    }

    @Test
    fun importFromInvalidJsonReturnsFailure() = runTest {
        assertTrue(backupRepository.importFromJson("").isFailure)
        assertTrue(backupRepository.importFromJson("{not-valid-json").isFailure)
    }

    @Test
    fun sanitizePhotoPath_rejectsExternalAndTraversalPaths() {
        val checkInsDir = tempFolder.newFolder("checkins")
        val validFile = java.io.File(checkInsDir, "checkin_123.jpg")
        val traversal = "${checkInsDir.absolutePath}/../secrets.txt"

        assertEquals(
            validFile.canonicalPath,
            BackupRepository.sanitizePhotoPath(validFile.absolutePath, checkInsDir)
        )
        assertEquals(null, BackupRepository.sanitizePhotoPath("/etc/passwd", checkInsDir))
        assertEquals(null, BackupRepository.sanitizePhotoPath(traversal, checkInsDir))
        assertEquals(null, BackupRepository.sanitizePhotoPath(validFile.absolutePath, null))
    }
}
