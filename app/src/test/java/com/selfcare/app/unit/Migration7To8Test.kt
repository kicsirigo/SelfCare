package com.selfcare.app.unit

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.selfcare.app.data.local.SelfCareDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class Migration7To8Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var dbFile: File
    private var openHelper: SupportSQLiteOpenHelper? = null

    @Before
    fun setUp() {
        dbFile = File(tempFolder.root, "migration_7_to_8_test.db")
    }

    @After
    fun tearDown() {
        openHelper?.close()
    }

    @Test
    fun `migration 7 to 8 drops 4 nutrition tables and adds tZoneShineScore and blemishZonesJson preserving rows`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val factory = FrameworkSQLiteOpenHelperFactory()
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.absolutePath)
            .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    createV7Schema(db)
                    seedV7Rows(db)
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        openHelper = factory.create(config)
        val db = openHelper!!.writableDatabase

        // Verify v7 schema has all 10 tables before migration
        val tablesBefore = listUserTables(db)
        assertTrue(tablesBefore.containsAll(listOf(
            "routine_logs", "products", "face_check_ins", "hygiene_logs",
            "haircut_baselines", "water_logs",
            "nutrition_logs", "custom_recipes", "activity_logs", "weight_logs"
        )))

        // Run MIGRATION_7_8
        SelfCareDatabase.MIGRATION_7_8.migrate(db)

        val tablesAfter = listUserTables(db)
        assertFalse(tablesAfter.contains("nutrition_logs"))
        assertFalse(tablesAfter.contains("custom_recipes"))
        assertFalse(tablesAfter.contains("activity_logs"))
        assertFalse(tablesAfter.contains("weight_logs"))

        assertTrue(tablesAfter.containsAll(listOf(
            "routine_logs", "products", "face_check_ins",
            "hygiene_logs", "haircut_baselines", "water_logs"
        )))

        // Verify existing face_check_ins row preserved with defaults for new columns
        db.query(
            "SELECT dateEpochDay, underEyeDeltaLab, blemishCount, tZoneShineScore, blemishZonesJson FROM face_check_ins"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(20_700L, cursor.getLong(0))
            assertEquals(11.5f, cursor.getFloat(1), 0.001f)
            assertEquals(2, cursor.getInt(2))
            assertEquals(0.0f, cursor.getFloat(3), 0.001f)
            assertEquals("{}", cursor.getString(4))
        }

        // Verify water_logs row remains intact
        db.query("SELECT dateEpochDay, amountMl FROM water_logs").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(20_700L, cursor.getLong(0))
            assertEquals(500, cursor.getInt(1))
        }
    }

    private fun listUserTables(db: SupportSQLiteDatabase): Set<String> {
        val tables = mutableSetOf<String>()
        db.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            while (cursor.moveToNext()) {
                tables.add(cursor.getString(0))
            }
        }
        return tables
    }

    private fun createV7Schema(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `routine_logs` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `dateEpochDay` INTEGER NOT NULL,
                `period` TEXT NOT NULL,
                `productIdsJson` TEXT NOT NULL,
                `skippedProductIdsJson` TEXT NOT NULL,
                `completedAtEpochMillis` INTEGER NOT NULL,
                `notes` TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `products` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `brand` TEXT NOT NULL,
                `barcode` TEXT,
                `category` TEXT NOT NULL,
                `routineSlot` TEXT NOT NULL,
                `isDefaultInRoutine` INTEGER NOT NULL,
                `rawIngredientsText` TEXT NOT NULL,
                `matchedInciJson` TEXT NOT NULL,
                `source` TEXT NOT NULL,
                `createdAtEpochMillis` INTEGER NOT NULL,
                `updatedAtEpochMillis` INTEGER NOT NULL,
                `photoPath` TEXT
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `face_check_ins` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `dateEpochDay` INTEGER NOT NULL,
                `timestampEpochMillis` INTEGER NOT NULL,
                `underEyeDeltaLab` REAL NOT NULL,
                `skinRednessIndex` REAL NOT NULL,
                `skinTextureVariance` REAL NOT NULL,
                `lipDrynessScore` REAL NOT NULL,
                `hairToFaceRatio` REAL NOT NULL,
                `lightingQualityScore` REAL NOT NULL,
                `photoPath` TEXT,
                `notes` TEXT NOT NULL,
                `blemishScore` REAL NOT NULL DEFAULT 0.0,
                `blemishCount` INTEGER NOT NULL DEFAULT 0,
                `stubbleScore` REAL NOT NULL DEFAULT 0.0
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `hygiene_logs` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `dateEpochDay` INTEGER NOT NULL,
                `habitKey` TEXT NOT NULL,
                `label` TEXT NOT NULL,
                `isCustom` INTEGER NOT NULL,
                `completed` INTEGER NOT NULL,
                `completedAtEpochMillis` INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `haircut_baselines` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `baselineRatio` REAL NOT NULL,
                `growthThresholdPercent` REAL NOT NULL,
                `recordedAtEpochMillis` INTEGER NOT NULL,
                `isActive` INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `water_logs` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `dateEpochDay` INTEGER NOT NULL,
                `amountMl` INTEGER NOT NULL,
                `loggedAtEpochMillis` INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE TABLE IF NOT EXISTS `nutrition_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `custom_recipes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `activity_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `activityName` TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `weight_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `weightKg` REAL NOT NULL)")
    }

    private fun seedV7Rows(db: SupportSQLiteDatabase) {
        db.execSQL("""
            INSERT INTO `face_check_ins` (
                `dateEpochDay`, `timestampEpochMillis`, `underEyeDeltaLab`, `skinRednessIndex`,
                `skinTextureVariance`, `lipDrynessScore`, `hairToFaceRatio`, `lightingQualityScore`,
                `photoPath`, `notes`, `blemishScore`, `blemishCount`, `stubbleScore`
            ) VALUES (20700, 1700000000000, 11.5, 0.22, 12.0, 0.25, 0.41, 0.92, NULL, 'Seed', 0.18, 2, 0.10)
        """.trimIndent())
        db.execSQL("""
            INSERT INTO `water_logs` (`dateEpochDay`, `amountMl`, `loggedAtEpochMillis`)
            VALUES (20700, 500, 1700000001000)
        """.trimIndent())
        db.execSQL("INSERT INTO `nutrition_logs` (`name`) VALUES ('Legacy Meal')")
    }
}
