package com.ambientprescription.data.local.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val patientName: String,
    val doctorName: String,
    val prescriptionJson: String,   // JSON-serialised PrescriptionData
    val fhirBundleJson: String      // FHIR R4 Bundle JSON
)
