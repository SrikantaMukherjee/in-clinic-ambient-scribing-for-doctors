package com.ambientprescription.data.models

import com.ambientprescription.audio.SpeakerLabel

/**
 * A single turn in the conversation — one speaker's utterance.
 */
data class ConversationTurn(
    val id: String = java.util.UUID.randomUUID().toString(),
    val speaker: SpeakerLabel = SpeakerLabel.PATIENT,
    val patientIndex: Int = 1,              // distinguishes Patient 1/2/3 when multiple patients
    val originalText: String = "",          // raw transcription in original language
    val detectedLanguage: String = "und",   // BCP-47 language tag e.g. "hi", "ta-IN"
    val englishTranslation: String = "",    // medical-terminology-preserved English
    val timestampMs: Long = System.currentTimeMillis(),
    val isPartial: Boolean = false          // true while STT is streaming partial results
)

/**
 * Structured prescription extracted by the Gemini NLP layer.
 */
data class PrescriptionData(
    val sessionId: String = "",
    val patientName: String = "",
    val doctorName: String = "",
    val date: String = "",

    // Section 1 – Chief Complaints
    val chiefComplaints: List<String> = emptyList(),

    // Section 2 – Clinical Findings
    val findings: List<Finding> = emptyList(),

    // Section 3 – Lab Reports (results the patient brought)
    val labReports: List<LabResult> = emptyList(),

    // Section 4 – Lab Tests Ordered
    val labTestsOrdered: List<LabTest> = emptyList(),

    // Section 5 – Medicines Prescribed
    val medicines: List<Medicine> = emptyList(),

    // Section 6 – Follow-up / Advice
    val followUpDate: String = "",
    val advice: String = ""
)

data class Finding(
    val system: String = "",        // e.g. "Respiratory", "Cardiovascular"
    val description: String = ""
)

data class LabResult(
    val testName: String = "",
    val value: String = "",
    val unit: String = "",
    val referenceRange: String = "",
    val interpretation: String = ""  // Normal / High / Low / Critical
)

data class LabTest(
    val testName: String = "",
    val instructions: String = "",  // e.g. "Fasting", "24-hour urine"
    val urgency: String = "Routine" // Routine / Urgent / STAT
)

data class Medicine(
    val drugName: String = "",          // Generic name (INN)
    val brandName: String = "",
    val dosage: String = "",            // e.g. "500 mg"
    val form: String = "",              // Tablet / Syrup / Injection / etc.
    val frequency: String = "",         // e.g. "Twice daily (BD)"
    val duration: String = "",          // e.g. "5 days"
    val quantity: String = "",          // e.g. "10 tablets"
    val instructions: String = "",      // e.g. "After meals", "With water"
    val route: String = "Oral"          // Oral / IV / IM / Topical / etc.
)

/**
 * Represents a live recording session.
 */
data class RecordingSession(
    val id: String = java.util.UUID.randomUUID().toString(),
    val startTimeMs: Long = System.currentTimeMillis(),
    var endTimeMs: Long = 0L,
    val turns: MutableList<ConversationTurn> = mutableListOf(),
    var prescription: PrescriptionData? = null
)
