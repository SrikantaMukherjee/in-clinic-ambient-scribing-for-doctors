package com.ambientprescription.nlp

import android.util.Log
import com.ambientprescription.data.models.*
import com.google.ai.client.generativeai.GenerativeModel
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Uses Gemini 1.5 Pro to:
 *  1. Translate/refine utterances with proper medical terminology (Panel 2).
 *  2. Extract structured prescription data from the full conversation (Panel 3).
 *
 * Prompts are carefully designed for:
 *  - Indian clinical context (drug names available in India, INN + brand)
 *  - Multi-language input (already translated to English, but may have mixed terms)
 *  - FHIR-compatible structured output (JSON)
 */
@Singleton
class GeminiMedicalNLP @Inject constructor(
    private val model: GenerativeModel
) {
    companion object {
        private const val TAG = "GeminiMedicalNLP"
    }

    private val gson = Gson()

    // ─── Panel 2: Medical Translation Refinement ──────────────────────────────

    /**
     * Takes a raw machine-translated English utterance and refines it using Gemini to:
     *  - Replace lay terms with correct medical terminology
     *  - Standardise drug names to INN (with brand in parentheses)
     *  - Fix mistranslated medical words
     *  - Preserve speaker intent
     */
    suspend fun refineMedicalTranslation(
        rawTranslation: String,
        originalText: String,
        speakerRole: String // "doctor" or "patient"
    ): String = withContext(Dispatchers.IO) {
        val prompt = """
You are a medical language expert specialising in Indian clinical practice.

A consultation between a doctor and patient has been recorded and machine-translated to English.
Your task is to REFINE the translation to use accurate medical terminology.

Speaker role: $speakerRole
Original text (may be in an Indian language or mixed): $originalText
Machine translation: $rawTranslation

Instructions:
- Use correct medical/clinical terminology (ICD-10 terms, drug INN names, lab test standard names)
- For drug names: use INN name first, brand name in parentheses if mentioned
- For symptoms: use clinical terms (e.g. "dyspnoea" instead of "difficulty breathing")
- For lab values: include units where implied
- Preserve the original meaning exactly — do not add information
- Output only the refined English sentence, nothing else

Refined translation:""".trimIndent()

        try {
            val response = model.generateContent(prompt)
            response.text?.trim() ?: rawTranslation
        } catch (e: Exception) {
            Log.e(TAG, "Refinement failed", e)
            rawTranslation
        }
    }

    // ─── Panel 3: Prescription Extraction ────────────────────────────────────

    /**
     * Extracts structured prescription from the full English conversation transcript.
     * Returns a [PrescriptionData] object populated from Gemini's JSON output.
     */
    suspend fun extractPrescription(
        conversationTranscript: String,
        sessionId: String
    ): PrescriptionData = withContext(Dispatchers.IO) {
        val prompt = buildExtractionPrompt(conversationTranscript)
        try {
            val response = model.generateContent(prompt)
            val jsonText = extractJson(response.text ?: "")
            parsePrescription(jsonText, sessionId)
        } catch (e: Exception) {
            Log.e(TAG, "Prescription extraction failed", e)
            PrescriptionData(sessionId = sessionId)
        }
    }

    private fun buildExtractionPrompt(transcript: String): String = """
You are an expert clinical documentation assistant for Indian medical practice.

Below is the English-translated transcript of a doctor-patient consultation.
Extract ALL prescription-relevant information and return it as a single JSON object.

TRANSCRIPT:
$transcript

Return ONLY valid JSON with this exact structure (no markdown, no explanation):
{
  "patientName": "",
  "doctorName": "",
  "chiefComplaints": ["", ""],
  "findings": [
    { "system": "Respiratory", "description": "" }
  ],
  "labReports": [
    { "testName": "", "value": "", "unit": "", "referenceRange": "", "interpretation": "" }
  ],
  "labTestsOrdered": [
    { "testName": "", "instructions": "", "urgency": "Routine" }
  ],
  "medicines": [
    {
      "drugName": "",
      "brandName": "",
      "dosage": "",
      "form": "",
      "frequency": "",
      "duration": "",
      "quantity": "",
      "instructions": "",
      "route": "Oral"
    }
  ],
  "followUpDate": "",
  "advice": ""
}

Rules:
- Use standard INN drug names (generic name). Include brand name if mentioned.
- For frequency use standard medical abbreviations: OD, BD, TDS, QID, SOS, HS, AC, PC
- Duration should include units: "5 days", "2 weeks", "1 month"
- For lab tests use standard Indian test names (e.g. "Complete Blood Count", "Lipid Profile", "HbA1c")
- If information is not present in the transcript, use empty string or empty array
- chiefComplaints should be brief clinical phrases (e.g. "Chest pain on exertion for 2 weeks")
- findings should be organised by body system
""".trimIndent()

    private fun extractJson(text: String): String {
        // Strip any markdown code fences Gemini might add
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start != -1 && end != -1) text.substring(start, end + 1) else "{}"
    }

    private fun parsePrescription(json: String, sessionId: String): PrescriptionData {
        return try {
            val raw = gson.fromJson(json, RawPrescription::class.java)
            PrescriptionData(
                sessionId = sessionId,
                patientName = raw.patientName ?: "",
                doctorName = raw.doctorName ?: "",
                chiefComplaints = raw.chiefComplaints ?: emptyList(),
                findings = raw.findings?.map { Finding(it.system ?: "", it.description ?: "") } ?: emptyList(),
                labReports = raw.labReports?.map {
                    LabResult(
                        testName = it.testName ?: "",
                        value = it.value ?: "",
                        unit = it.unit ?: "",
                        referenceRange = it.referenceRange ?: "",
                        interpretation = it.interpretation ?: ""
                    )
                } ?: emptyList(),
                labTestsOrdered = raw.labTestsOrdered?.map {
                    LabTest(
                        testName = it.testName ?: "",
                        instructions = it.instructions ?: "",
                        urgency = it.urgency ?: "Routine"
                    )
                } ?: emptyList(),
                medicines = raw.medicines?.map {
                    Medicine(
                        drugName = it.drugName ?: "",
                        brandName = it.brandName ?: "",
                        dosage = it.dosage ?: "",
                        form = it.form ?: "",
                        frequency = it.frequency ?: "",
                        duration = it.duration ?: "",
                        quantity = it.quantity ?: "",
                        instructions = it.instructions ?: "",
                        route = it.route ?: "Oral"
                    )
                } ?: emptyList(),
                followUpDate = raw.followUpDate ?: "",
                advice = raw.advice ?: ""
            )
        } catch (e: Exception) {
            Log.e(TAG, "JSON parse error", e)
            PrescriptionData(sessionId = sessionId)
        }
    }

    // ─── Raw JSON POJO for Gson ────────────────────────────────────────────────

    private data class RawPrescription(
        val patientName: String?,
        val doctorName: String?,
        val chiefComplaints: List<String>?,
        val findings: List<RawFinding>?,
        val labReports: List<RawLabResult>?,
        val labTestsOrdered: List<RawLabTest>?,
        val medicines: List<RawMedicine>?,
        val followUpDate: String?,
        val advice: String?
    )

    private data class RawFinding(val system: String?, val description: String?)
    private data class RawLabResult(
        val testName: String?, val value: String?, val unit: String?,
        val referenceRange: String?, val interpretation: String?
    )
    private data class RawLabTest(val testName: String?, val instructions: String?, val urgency: String?)
    private data class RawMedicine(
        val drugName: String?, val brandName: String?, val dosage: String?,
        val form: String?, val frequency: String?, val duration: String?,
        val quantity: String?, val instructions: String?, val route: String?
    )
}
