package com.ambientprescription.data.repository

import android.util.Log
import com.ambientprescription.audio.SpeakerLabel
import com.ambientprescription.data.local.AppDatabase
import com.ambientprescription.data.local.entities.SessionEntity
import com.ambientprescription.data.local.entities.TurnEntity
import com.ambientprescription.data.models.*
import com.ambientprescription.data.models.fhir.FhirBundleMapper
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SessionRepository @Inject constructor(
    private val database: AppDatabase
) {
    companion object {
        private const val TAG = "SessionRepository"
    }

    private val gson = Gson()

    // ─── Save session with turns and prescription ─────────────────────────────

    suspend fun saveSession(session: RecordingSession) = withContext(Dispatchers.IO) {
        try {
            val fhirJson = session.prescription?.let {
                FhirBundleMapper.toFhirBundle(it, session)
            } ?: ""

            val entity = SessionEntity(
                id = session.id,
                startTimeMs = session.startTimeMs,
                endTimeMs = session.endTimeMs,
                patientName = session.prescription?.patientName ?: "",
                doctorName = session.prescription?.doctorName ?: "",
                prescriptionJson = gson.toJson(session.prescription),
                fhirBundleJson = fhirJson
            )
            database.sessionDao().upsertSession(entity)

            val turnEntities = session.turns.map { turn ->
                TurnEntity(
                    id = turn.id,
                    sessionId = session.id,
                    speakerLabel = turn.speaker.name,
                    patientIndex = turn.patientIndex,
                    originalText = turn.originalText,
                    detectedLanguage = turn.detectedLanguage,
                    englishTranslation = turn.englishTranslation,
                    timestampMs = turn.timestampMs
                )
            }
            database.turnDao().upsertTurns(turnEntities)
            Log.d(TAG, "Session saved: ${session.id}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save session", e)
        }
    }

    // ─── Retrieve sessions ────────────────────────────────────────────────────

    fun getAllSessions(): Flow<List<RecordingSession>> =
        database.sessionDao().getAllSessions().map { entities ->
            entities.map { entity ->
                RecordingSession(
                    id = entity.id,
                    startTimeMs = entity.startTimeMs,
                    endTimeMs = entity.endTimeMs,
                    prescription = try {
                        gson.fromJson(entity.prescriptionJson, PrescriptionData::class.java)
                    } catch (e: Exception) { null }
                )
            }
        }

    // ─── FHIR export ──────────────────────────────────────────────────────────

    fun exportToFhir(prescription: PrescriptionData, session: RecordingSession): String =
        FhirBundleMapper.toFhirBundle(prescription, session)

    suspend fun getFhirBundle(sessionId: String): String? = withContext(Dispatchers.IO) {
        database.sessionDao().getSession(sessionId)?.fhirBundleJson
    }
}
