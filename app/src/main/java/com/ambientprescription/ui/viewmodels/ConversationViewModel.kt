package com.ambientprescription.ui.viewmodels

import androidx.lifecycle.*
import com.ambientprescription.data.models.*
import com.ambientprescription.data.repository.SessionRepository
import com.ambientprescription.nlp.GeminiMedicalNLP
import com.ambientprescription.nlp.GoogleTranslationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collect
import javax.inject.Inject

/**
 * Orchestrates the full conversation pipeline:
 *
 *  AudioRecordingService
 *      ↓ turnFlow (ConversationTurn with originalText)
 *  ConversationViewModel
 *      ↓ GoogleTranslationManager → raw English
 *      ↓ GeminiMedicalNLP.refineMedicalTranslation → medically-accurate English (Panel 2)
 *      ↓ emit to liveTurns (Panel 1 + Panel 2 update)
 *      ↓ (on demand) GeminiMedicalNLP.extractPrescription → PrescriptionData (Panel 3)
 *      ↓ SessionRepository → Room DB → FHIR export
 */
@HiltViewModel
class ConversationViewModel @Inject constructor(
    private val translationManager: GoogleTranslationManager,
    private val medicalNLP: GeminiMedicalNLP,
    private val sessionRepository: SessionRepository
) : ViewModel() {

    private val _turns = MutableLiveData<List<ConversationTurn>>(emptyList())
    val turns: LiveData<List<ConversationTurn>> = _turns

    private val _prescription = MutableLiveData<PrescriptionData?>()
    val prescription: LiveData<PrescriptionData?> = _prescription

    private val _isExtractingPrescription = MutableLiveData(false)
    val isExtractingPrescription: LiveData<Boolean> = _isExtractingPrescription

    private val _recordingState = MutableLiveData(RecordingState.IDLE)
    val recordingState: LiveData<RecordingState> = _recordingState

    private val _errorEvent = MutableLiveData<String?>()
    val errorEvent: LiveData<String?> = _errorEvent

    private val turnsList = mutableListOf<ConversationTurn>()
    private var currentSession: RecordingSession = RecordingSession()
    private var turnCollectionJob: Job? = null

    enum class RecordingState { IDLE, RECORDING, PAUSED, STOPPED }

    // ─── Session control ──────────────────────────────────────────────────────

    fun startSession(turnFlow: SharedFlow<ConversationTurn>) {
        currentSession = RecordingSession()
        turnsList.clear()
        _turns.value = emptyList()
        _prescription.value = null
        _recordingState.value = RecordingState.RECORDING

        turnCollectionJob = viewModelScope.launch {
            turnFlow.collect { turn ->
                processTurn(turn)
            }
        }
    }

    fun stopSession() {
        turnCollectionJob?.cancel()
        _recordingState.value = RecordingState.STOPPED
        currentSession.endTimeMs = System.currentTimeMillis()
        viewModelScope.launch {
            sessionRepository.saveSession(currentSession.copy(turns = turnsList.toMutableList()))
        }
    }

    // ─── Turn processing pipeline ─────────────────────────────────────────────

    private suspend fun processTurn(turn: ConversationTurn) {
        // Immediately show the raw transcript in Panel 1
        val partialTurn = turn.copy(englishTranslation = "Translating...")
        updateTurn(partialTurn)

        // Translate to English
        val translationResult = translationManager.translateToEnglish(
            text = turn.originalText,
            sourceLanguage = turn.detectedLanguage.takeIf { it != "und" }
        )
        val rawEnglish = translationResult?.translatedText ?: turn.originalText
        val detectedLang = translationResult?.detectedSourceLanguage ?: turn.detectedLanguage

        // Refine with medical NLP (Gemini)
        val medicalEnglish = medicalNLP.refineMedicalTranslation(
            rawTranslation = rawEnglish,
            originalText = turn.originalText,
            speakerRole = turn.speaker.name.lowercase()
        )

        // Update Panel 1 + Panel 2
        val completedTurn = turn.copy(
            detectedLanguage = detectedLang,
            englishTranslation = medicalEnglish,
            isPartial = false
        )
        updateTurn(completedTurn)
        currentSession.turns.add(completedTurn)
    }

    private fun updateTurn(turn: ConversationTurn) {
        val idx = turnsList.indexOfFirst { it.id == turn.id }
        if (idx >= 0) {
            turnsList[idx] = turn
        } else {
            turnsList.add(turn)
        }
        _turns.postValue(turnsList.toList())
    }

    // ─── Panel 3: On-demand prescription extraction ───────────────────────────

    fun extractPrescription() {
        if (turnsList.isEmpty()) return
        _isExtractingPrescription.value = true

        viewModelScope.launch {
            try {
                val fullTranscript = buildTranscriptForExtraction()
                val prescription = medicalNLP.extractPrescription(
                    conversationTranscript = fullTranscript,
                    sessionId = currentSession.id
                )
                _prescription.postValue(prescription)
                currentSession.prescription = prescription
                // Persist updated session with prescription
                sessionRepository.saveSession(currentSession.copy(turns = turnsList.toMutableList()))
            } catch (e: Exception) {
                _errorEvent.postValue("Prescription extraction failed: ${e.message}")
            } finally {
                _isExtractingPrescription.postValue(false)
            }
        }
    }

    private fun buildTranscriptForExtraction(): String {
        return turnsList
            .filter { !it.isPartial && it.englishTranslation.isNotBlank() }
            .joinToString("\n") { turn ->
                val speaker = if (turn.speaker.name == "DOCTOR") "Doctor"
                              else "Patient ${turn.patientIndex}"
                "$speaker: ${turn.englishTranslation}"
            }
    }

    // ─── FHIR Export ──────────────────────────────────────────────────────────

    fun exportToFhir(): String? {
        val prescription = _prescription.value ?: return null
        return sessionRepository.exportToFhir(prescription, currentSession)
    }

    override fun onCleared() {
        turnCollectionJob?.cancel()
        super.onCleared()
    }
}
