package com.selfcare.app.data.repository

import com.selfcare.app.data.local.dao.HydrationDao
import com.selfcare.app.data.local.entity.WaterLogEntity
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.LocalDate

class HydrationRepository(
    private val hydrationDao: HydrationDao,
    private val clock: Clock = Clock.systemDefaultZone()
) {
    fun todayEpochDay(): Long = LocalDate.now(clock).toEpochDay()

    fun observeWaterForDay(dateEpochDay: Long): Flow<List<WaterLogEntity>> =
        hydrationDao.observeWaterForDay(dateEpochDay)

    fun observeWaterForToday(): Flow<List<WaterLogEntity>> =
        hydrationDao.observeWaterForDay(todayEpochDay())

    fun observeRecentWater(limit: Int = 200): Flow<List<WaterLogEntity>> =
        hydrationDao.observeRecentWater(limit)

    suspend fun logWater(amountMl: Int, dateEpochDay: Long = todayEpochDay()): Long {
        val safeMl = amountMl.coerceIn(10, 3000)
        return hydrationDao.insertWater(
            WaterLogEntity(
                dateEpochDay = dateEpochDay,
                amountMl = safeMl,
                loggedAtEpochMillis = clock.millis()
            )
        )
    }

    suspend fun deleteWater(id: Long) {
        hydrationDao.deleteWaterById(id)
    }
}
