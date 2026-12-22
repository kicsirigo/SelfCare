package com.selfcare.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.selfcare.app.data.local.entity.WaterLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HydrationDao {
    @Query("SELECT * FROM water_logs WHERE dateEpochDay = :dateEpochDay ORDER BY loggedAtEpochMillis DESC")
    fun observeWaterForDay(dateEpochDay: Long): Flow<List<WaterLogEntity>>

    @Query("SELECT * FROM water_logs ORDER BY loggedAtEpochMillis DESC LIMIT :limit")
    fun observeRecentWater(limit: Int = 200): Flow<List<WaterLogEntity>>

    @Query("SELECT * FROM water_logs ORDER BY loggedAtEpochMillis DESC")
    suspend fun getAllWater(): List<WaterLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWater(entry: WaterLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllWater(entries: List<WaterLogEntity>)

    @Query("DELETE FROM water_logs WHERE id = :id")
    suspend fun deleteWaterById(id: Long)

    @Query("DELETE FROM water_logs")
    suspend fun clearAllWater()
}
