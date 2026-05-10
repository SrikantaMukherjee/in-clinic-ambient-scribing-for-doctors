package com.ambientprescription.data.local.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "turns",
    foreignKeys = [ForeignKey(
        entity = SessionEntity::class,
        parentColumns = ["id"],
        childColumns = ["sessionId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("sessionId")]
)
data class TurnEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val speakerLabel: String,      // "DOCTOR" | "PATIENT"
    val patientIndex: Int,
    val originalText: String,
    val detectedLanguage: String,
    val englishTranslation: String,
    val timestampMs: Long
)
