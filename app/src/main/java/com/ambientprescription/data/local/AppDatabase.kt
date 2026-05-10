package com.ambientprescription.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.ambientprescription.data.local.entities.SessionEntity
import com.ambientprescription.data.local.entities.TurnEntity

@Database(
    entities = [SessionEntity::class, TurnEntity::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun turnDao(): TurnDao
}
