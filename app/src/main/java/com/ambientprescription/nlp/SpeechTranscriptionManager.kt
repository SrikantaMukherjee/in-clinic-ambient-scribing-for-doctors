package com.ambientprescription.nlp

import android.content.Context
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wraps Google Cloud Speech-to-Text v2 REST API.
 *
 * Key features used:
 *  - model: "chirp_2" — Google's most accurate multilingual model (supports 100+ languages,
 *    including all major Indian languages: hi, bn, te, ta, mr, gu, kn, ml, pa, or, as, ur)
 *  - adaptation: phrase sets for medical terminology
 *  - enableSpeakerDiarization: true (cloud-side diarization as backup)
 *  - languageCodes: multi-language list enabling automatic language detection + code-switching
 *
 * Audio format: LINEAR16 PCM, 16 kHz, mono (matches AudioRecordingService output).
 */
@Singleton
class SpeechTranscriptionManager @Inject constructor(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val apiKey: String
) {
    companion object {
        private const val TAG = "SpeechTranscription"
        private const val BASE_URL = "https://speech.googleapis.com/v2/projects/prescribe-project/locations/global/recognizers/_:recognize"

        /**
         * All major Indian languages + English for code-switching support.
         * Speech-to-Text v2 Chirp_2 model handles intra-sentence language switches.
         */
        val SUPPORTED_LANGUAGE_CODES = listOf(
            "en-IN",  // English (India)
            "hi-IN",  // Hindi
            "bn-IN",  // Bengali
            "te-IN",  // Telugu
            "mr-IN",  // Marathi
            "ta-IN",  // Tamil
            "gu-IN",  // Gujarati
            "kn-IN",  // Kannada
            "ml-IN",  // Malayalam
            "pa-IN",  // Punjabi
            "or-IN",  // Odia
            "as-IN",  // Assamese
            "ur-IN"   // Urdu
        )

        // Medical phrase hints — boost recognition accuracy for clinical terms
        val MEDICAL_PHRASES = listOf(
            "hemoglobin", "haematocrit", "creatinine", "albumin", "bilirubin",
            "echocardiogram", "electrocardiogram", "spirometry", "colonoscopy",
            "metformin", "amlodipine", "atorvastatin", "paracetamol", "amoxicillin",
            "ciprofloxacin", "omeprazole", "pantoprazole", "azithromycin",
            "Complete Blood Count", "Lipid Profile", "HbA1c", "thyroid function test",
            "blood pressure", "blood glucose", "fasting blood sugar", "post-prandial",
            "diabetes mellitus", "hypertension", "hypothyroidism", "asthma", "COPD",
            "chest X-ray", "USG abdomen", "MRI brain", "CT scan", "ECG", "2D Echo"
        )
    }

    private val gson = Gson()

    data class TranscriptionResult(
        val transcript: String,
        val confidence: Float,
        val languageCode: String,
        val isFinal: Boolean,
        val wordTimings: List<WordTiming> = emptyList()
    )

    data class WordTiming(
        val word: String,
        val startMs: Long,
        val endMs: Long,
        val speakerTag: Int
    )

    /**
     * Transcribes a PCM-16 audio chunk (16kHz mono).
     * Returns a [TranscriptionResult] or null on failure.
     */
    suspend fun transcribe(pcm16Data: ShortArray): TranscriptionResult? =
        withContext(Dispatchers.IO) {
            try {
                val audioBytes = shortArrayToByteArray(pcm16Data)
                val audioB64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)

                val requestJson = buildRequestJson(audioB64)
                val url = "$BASE_URL?key=$apiKey"

                val request = Request.Builder()
                    .url(url)
                    .post(requestJson.toRequestBody("application/json".toMediaType()))
                    .build()

                val response = okHttpClient.newCall(request).execute()
                if (!response.isSuccessful) {
                    Log.e(TAG, "STT API error: ${response.code} ${response.body?.string()}")
                    return@withContext null
                }

                val responseBody = response.body?.string() ?: return@withContext null
                parseResponse(responseBody)
            } catch (e: Exception) {
                Log.e(TAG, "Transcription failed", e)
                null
            }
        }

    private fun buildRequestJson(audioB64: String): String {
        val phraseSetItems = MEDICAL_PHRASES.map { mapOf("value" to it, "boost" to 10.0) }

        val requestMap = mapOf(
            "config" to mapOf(
                "autoDecodingConfig" to emptyMap<String, Any>(),
                "model" to "chirp_2",
                "languageCodes" to SUPPORTED_LANGUAGE_CODES,
                "features" to mapOf(
                    "enableAutomaticPunctuation" to true,
                    "enableWordTimeOffsets" to true,
                    "enableWordConfidence" to true,
                    "diarizationConfig" to mapOf(
                        "enabled" to true,
                        "minSpeakerCount" to 2,
                        "maxSpeakerCount" to 4
                    )
                ),
                "adaptation" to mapOf(
                    "phraseSets" to listOf(
                        mapOf(
                            "phrases" to phraseSetItems,
                            "boost" to 10.0
                        )
                    )
                )
            ),
            "content" to audioB64
        )
        return gson.toJson(requestMap)
    }

    private fun parseResponse(json: String): TranscriptionResult? {
        return try {
            val root = gson.fromJson(json, SttResponse::class.java)
            val result = root.results?.firstOrNull() ?: return null
            val alternative = result.alternatives?.firstOrNull() ?: return null

            val wordTimings = alternative.words?.map { word ->
                WordTiming(
                    word = word.word ?: "",
                    startMs = parseDuration(word.startOffset),
                    endMs = parseDuration(word.endOffset),
                    speakerTag = word.speakerTag ?: 0
                )
            } ?: emptyList()

            TranscriptionResult(
                transcript = alternative.transcript ?: "",
                confidence = alternative.confidence ?: 0f,
                languageCode = result.languageCode ?: "und",
                isFinal = true,
                wordTimings = wordTimings
            )
        } catch (e: Exception) {
            Log.e(TAG, "Response parse error", e)
            null
        }
    }

    private fun parseDuration(duration: String?): Long {
        // Duration format: "1.234s"
        duration ?: return 0L
        return (duration.trimEnd('s').toDoubleOrNull()?.times(1000))?.toLong() ?: 0L
    }

    private fun shortArrayToByteArray(shorts: ShortArray): ByteArray {
        val buffer = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        shorts.forEach { buffer.putShort(it) }
        return buffer.array()
    }

    // ─── Response POJOs ───────────────────────────────────────────────────────

    data class SttResponse(
        val results: List<SttResult>?
    )

    data class SttResult(
        val alternatives: List<SttAlternative>?,
        @SerializedName("languageCode") val languageCode: String?
    )

    data class SttAlternative(
        val transcript: String?,
        val confidence: Float?,
        val words: List<SttWord>?
    )

    data class SttWord(
        val word: String?,
        val startOffset: String?,
        val endOffset: String?,
        val confidence: Float?,
        val speakerTag: Int?
    )
}
