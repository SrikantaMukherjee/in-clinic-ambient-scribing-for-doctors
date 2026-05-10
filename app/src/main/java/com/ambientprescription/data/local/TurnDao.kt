package com.ambientprescription.data.local

import androidx.room.*
import com.ambientprescription.data.local.entities.TurnEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TurnDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTurns(turns: List<TurnEntity>)

    @Query("SELECT * FROM turns WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    fun getTurnsForSession(sessionId: String): Flow<List<TurnEntity>>

    @Query("DELETE FROM turns WHERE sessionId = :sessionId")
    suspend fun deleteTurnsForSession(sessionId: String)
}
