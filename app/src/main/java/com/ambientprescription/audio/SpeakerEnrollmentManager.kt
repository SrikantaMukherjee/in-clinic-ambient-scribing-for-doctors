package com.ambientprescription.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Manages doctor voice enrollment and real-time speaker identification.
 *
 * Approach:
 *  1. During enrollment, the doctor speaks for ~10 seconds.
 *  2. We compute a simple MFCC-like energy fingerprint per frame (20ms windows).
 *  3. The fingerprint (mean + variance of energy bands) is persisted in SharedPreferences.
 *  4. During live conversation each 500ms audio chunk is compared against the fingerprint
 *     via cosine similarity. If similarity > DOCTOR_THRESHOLD → "DOCTOR", else "PATIENT_x".
 *
 * NOTE: For production, replace this lightweight fingerprint with a proper speaker embedding
 * model such as Google Cloud Speaker Diarization or a TFLite SpeakerNet model. The interface
 * and data flow remain identical — only the similarity computation changes.
 */
@Singleton
class SpeakerEnrollmentManager @Inject constructor(
    private val context: Context
) {
    companion object {
        private const val TAG = "SpeakerEnrollment"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        const val ENROLLMENT_DURATION_MS = 10_000L
        const val FRAME_SIZE_MS = 20
        const val FRAME_SIZE_SAMPLES = SAMPLE_RATE * FRAME_SIZE_MS / 1000  // 320 samples
        const val NUM_ENERGY_BANDS = 8
        const val DOCTOR_THRESHOLD = 0.78f
        private const val PREFS_NAME = "voice_enrollment"
        private const val KEY_FINGERPRINT = "doctor_fingerprint"
        private const val KEY_ENROLLED = "is_enrolled"
        private const val ENROLLMENT_AUDIO_FILE = "doctor_enrollment.pcm"
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isEnrolled: Boolean
        get() = prefs.getBoolean(KEY_ENROLLED, false)
        private set(v) = prefs.edit().putBoolean(KEY_ENROLLED, v).apply()

    private var doctorFingerprint: FloatArray? = null

    init {
        loadFingerprint()
    }

    // ─── Enrollment ──────────────────────────────────────────────────────────

    /**
     * Records the doctor's voice for [ENROLLMENT_DURATION_MS] ms and builds a fingerprint.
     * Must be called from a coroutine (runs on IO dispatcher internally).
     */
    suspend fun enrollDoctor(progressCallback: (Int) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val bufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
            val audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize * 4
            )

            val totalSamples = (SAMPLE_RATE * ENROLLMENT_DURATION_MS / 1000).toInt()
            val pcmData = ShortArray(totalSamples)
            var samplesRead = 0

            try {
                audioRecord.startRecording()
                val chunk = ShortArray(bufferSize)
                while (samplesRead < totalSamples) {
                    val read = audioRecord.read(chunk, 0, minOf(chunk.size, totalSamples - samplesRead))
                    if (read > 0) {
                        chunk.copyInto(pcmData, samplesRead, 0, read)
                        samplesRead += read
                        val progress = (samplesRead * 100 / totalSamples)
                        withContext(Dispatchers.Main) { progressCallback(progress) }
                    }
                }
            } finally {
                audioRecord.stop()
                audioRecord.release()
            }

            // Save raw PCM for debugging / future re-enrollment
            saveEnrollmentAudio(pcmData)

            // Build fingerprint
            val fingerprint = computeFingerprint(pcmData)
            doctorFingerprint = fingerprint
            persistFingerprint(fingerprint)
            isEnrolled = true
            Log.d(TAG, "Doctor enrolled. Fingerprint dims: ${fingerprint.size}")
            true
        }

    fun clearEnrollment() {
        prefs.edit().clear().apply()
        doctorFingerprint = null
        isEnrolled = false
        File(context.filesDir, ENROLLMENT_AUDIO_FILE).delete()
    }

    // ─── Real-time identification ─────────────────────────────────────────────

    /**
     * Identify the speaker in a given PCM-16 audio chunk.
     * Returns [SpeakerLabel.DOCTOR] or [SpeakerLabel.PATIENT].
     */
    fun identifySpeaker(pcmChunk: ShortArray): SpeakerLabel {
        val fingerprint = doctorFingerprint ?: return SpeakerLabel.PATIENT
        val chunkFingerprint = computeFingerprint(pcmChunk)
        val similarity = cosineSimilarity(fingerprint, chunkFingerprint)
        Log.v(TAG, "Speaker similarity: $similarity")
        return if (similarity >= DOCTOR_THRESHOLD) SpeakerLabel.DOCTOR else SpeakerLabel.PATIENT
    }

    // ─── Fingerprint computation ──────────────────────────────────────────────

    /**
     * Computes a simple energy-band fingerprint from raw PCM-16 data.
     * Each frame of [FRAME_SIZE_SAMPLES] samples is divided into [NUM_ENERGY_BANDS]
     * frequency sub-bands via DFT magnitude bucketing. We average band energies across
     * all frames → a [NUM_ENERGY_BANDS * 2] vector (mean + variance per band).
     */
    private fun computeFingerprint(pcm: ShortArray): FloatArray {
        val numFrames = pcm.size / FRAME_SIZE_SAMPLES
        // band energies accumulated across frames
        val bandMeans = FloatArray(NUM_ENERGY_BANDS)
        val bandM2 = FloatArray(NUM_ENERGY_BANDS)   // Welford M2 for variance
        var count = 0

        for (f in 0 until numFrames) {
            val start = f * FRAME_SIZE_SAMPLES
            val frame = DoubleArray(FRAME_SIZE_SAMPLES) { pcm[start + it] / 32768.0 }
            val bandEnergies = computeBandEnergies(frame)
            count++
            for (b in 0 until NUM_ENERGY_BANDS) {
                val delta = bandEnergies[b] - bandMeans[b]
                bandMeans[b] += delta / count
                val delta2 = bandEnergies[b] - bandMeans[b]
                bandM2[b] += delta * delta2
            }
        }

        val fingerprint = FloatArray(NUM_ENERGY_BANDS * 2)
        for (b in 0 until NUM_ENERGY_BANDS) {
            fingerprint[b] = bandMeans[b]
            fingerprint[b + NUM_ENERGY_BANDS] = if (count > 1) bandM2[b] / (count - 1) else 0f
        }
        return fingerprint
    }

    private fun computeBandEnergies(frame: DoubleArray): FloatArray {
        val n = frame.size
        val dft = FloatArray(n / 2)
        // Simplified DFT magnitude (for production use FFT via JTransforms or TFLite)
        val samplesPerBand = (n / 2) / NUM_ENERGY_BANDS
        val bandEnergies = FloatArray(NUM_ENERGY_BANDS)
        for (k in 0 until n / 2) {
            var real = 0.0; var imag = 0.0
            for (t in 0 until n) {
                val angle = 2.0 * Math.PI * k * t / n
                real += frame[t] * Math.cos(angle)
                imag -= frame[t] * Math.sin(angle)
            }
            dft[k] = sqrt((real * real + imag * imag)).toFloat()
        }
        for (k in 0 until n / 2) {
            val band = minOf(k / samplesPerBand, NUM_ENERGY_BANDS - 1)
            bandEnergies[band] += dft[k] * dft[k]
        }
        return bandEnergies
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0f; var normA = 0f; var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        return if (normA == 0f || normB == 0f) 0f else dot / (sqrt(normA) * sqrt(normB))
    }

    // ─── Persistence ──────────────────────────────────────────────────────────

    private fun persistFingerprint(fp: FloatArray) {
        val str = fp.joinToString(",")
        prefs.edit().putString(KEY_FINGERPRINT, str).apply()
    }

    private fun loadFingerprint() {
        val str = prefs.getString(KEY_FINGERPRINT, null) ?: return
        try {
            doctorFingerprint = str.split(",").map { it.toFloat() }.toFloatArray()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load fingerprint", e)
        }
    }

    private fun saveEnrollmentAudio(pcm: ShortArray) {
        val file = File(context.filesDir, ENROLLMENT_AUDIO_FILE)
        FileOutputStream(file).use { fos ->
            val buffer = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            pcm.forEach { buffer.putShort(it) }
            fos.write(buffer.array())
        }
    }
}

enum class SpeakerLabel {
    DOCTOR,
    PATIENT;

    fun displayName(patientIndex: Int = 1) = when (this) {
        DOCTOR -> "Doctor"
        PATIENT -> "Patient ${if (patientIndex > 1) patientIndex.toString() else ""}"
    }
}
