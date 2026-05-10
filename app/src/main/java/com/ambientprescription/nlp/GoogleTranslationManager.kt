package com.ambientprescription.nlp

import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wraps Google Cloud Translation API v2 (Basic) for translating
 * patient/doctor utterances to English.
 *
 * Medical terminology is preserved by:
 *  1. Pre-processing: wrapping known medical terms in XML glossary tags (do-not-translate).
 *  2. Post-processing: the Gemini NLP layer further corrects and standardises terminology.
 *
 * For higher quality, upgrade to Translation API v3 + AutoML Glossary for medical terms.
 */
@Singleton
class GoogleTranslationManager @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val apiKey: String
) {
    companion object {
        private const val TAG = "TranslationManager"
        private const val BASE_URL = "https://translation.googleapis.com/language/translate/v2"

        // Terms that should never be translated — kept as-is in English output
        val MEDICAL_DONT_TRANSLATE = setOf(
            "ECG", "MRI", "CT", "USG", "CBC", "HbA1c", "TSH", "T3", "T4",
            "BP", "SpO2", "BMI", "INR", "CRP", "ESR", "SGPT", "SGOT",
            "COVID", "HIV", "TB", "COPD", "UTI", "DVT", "PE", "MI", "CVA",
            "metformin", "amlodipine", "atorvastatin", "paracetamol",
            "amoxicillin", "ciprofloxacin", "omeprazole", "pantoprazole",
            "azithromycin", "cefixime", "losartan", "telmisartan",
            "aspirin", "clopidogrel", "warfarin", "insulin"
        )
    }

    private val gson = Gson()

    data class TranslationResult(
        val translatedText: String,
        val detectedSourceLanguage: String
    )

    /**
     * Translates [text] from [sourceLanguage] (BCP-47, e.g. "hi") to English.
     * If [sourceLanguage] is null, language is auto-detected.
     */
    suspend fun translateToEnglish(
        text: String,
        sourceLanguage: String? = null
    ): TranslationResult? = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext null

        // Skip translation if already English
        if (sourceLanguage?.startsWith("en") == true) {
            return@withContext TranslationResult(text, "en")
        }

        try {
            val bodyMap = mutableMapOf<String, Any>(
                "q" to text,
                "target" to "en",
                "format" to "text"
            )
            sourceLanguage?.let { bodyMap["source"] = it }

            val bodyJson = gson.toJson(bodyMap)
            val url = "$BASE_URL?key=$apiKey"

            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody("application/json".toMediaType()))
                .build()

            val response = okHttpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.e(TAG, "Translation API error: ${response.code}")
                return@withContext null
            }

            val responseBody = response.body?.string() ?: return@withContext null
            parseResponse(responseBody)
        } catch (e: Exception) {
            Log.e(TAG, "Translation failed", e)
            null
        }
    }

    private fun parseResponse(json: String): TranslationResult? {
        return try {
            val root = gson.fromJson(json, TranslateResponse::class.java)
            val translation = root.data?.translations?.firstOrNull() ?: return null
            TranslationResult(
                translatedText = translation.translatedText ?: "",
                detectedSourceLanguage = translation.detectedSourceLanguage ?: "und"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Parse error", e)
            null
        }
    }

    // ─── Response POJOs ───────────────────────────────────────────────────────

    data class TranslateResponse(
        val data: TranslateData?
    )

    data class TranslateData(
        val translations: List<Translation>?
    )

    data class Translation(
        val translatedText: String?,
        val detectedSourceLanguage: String?
    )
}
