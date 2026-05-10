package com.ambientprescription.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.IBinder
import android.util.Log
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.ambientprescription.R
import com.ambientprescription.audio.SpeakerEnrollmentManager
import com.ambientprescription.audio.SpeakerLabel
import com.ambientprescription.data.models.ConversationTurn
import com.ambientprescription.nlp.SpeechTranscriptionManager
import com.ambientprescription.ui.activities.ConversationActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service that:
 *  1. Captures audio via [AudioRecord] in 2-second chunks (chunked streaming).
 *  2. Sends each chunk to [SpeechTranscriptionManager] for multilingual STT.
 *  3. Classifies the speaker using [SpeakerEnrollmentManager].
 *  4. Emits [ConversationTurn] events via [turnFlow] for the UI layer.
 *
 * The 2-second chunk size balances latency vs. STT accuracy. Google Cloud
 * Speech-to-Text v2 Chirp_2 can detect language switches within the chunk.
 */
@AndroidEntryPoint
class AudioRecordingService : LifecycleService() {

    companion object {
        private const val TAG = "AudioRecordingService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "audio_recording_channel"
        const val CHUNK_DURATION_MS = 2000L  // 2-second chunks for STT
        const val OVERLAP_MS = 200L          // slight overlap to avoid clipping utterances
    }

    @Inject lateinit var transcriptionManager: SpeechTranscriptionManager
    @Inject lateinit var enrollmentManager: SpeakerEnrollmentManager

    inner class RecordingBinder : Binder() {
        fun getService(): AudioRecordingService = this@AudioRecordingService
    }

    private val binder = RecordingBinder()
    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    private var isRecording = false

    // Tracks which PATIENT speaker a cloud diarization tag maps to (tag → patientIndex)
    private val patientTagMap = mutableMapOf<Int, Int>()
    private var nextPatientIndex = 1

    private val _turnFlow = MutableSharedFlow<ConversationTurn>(replay = 0, extraBufferCapacity = 64)
    val turnFlow: SharedFlow<ConversationTurn> = _turnFlow

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startForeground(NOTIFICATION_ID, buildNotification())
        startRecording()
        return START_STICKY
    }

    override fun onDestroy() {
        stopRecording()
        super.onDestroy()
    }

    fun startRecording() {
        if (isRecording) return
        isRecording = true

        val sampleRate = SpeakerEnrollmentManager.SAMPLE_RATE
        val channelConfig = SpeakerEnrollmentManager.CHANNEL_CONFIG
        val audioFormat = SpeakerEnrollmentManager.AUDIO_FORMAT
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        val chunkSamples = (sampleRate * CHUNK_DURATION_MS / 1000).toInt()
        val overlapSamples = (sampleRate * OVERLAP_MS / 1000).toInt()

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate, channelConfig, audioFormat,
            maxOf(minBuffer, chunkSamples * 2 * 2) // *2 for SHORT (2 bytes) * 2 safety
        ).also { it.startRecording() }

        recordingJob = lifecycleScope.launch(Dispatchers.IO) {
            val buffer = ShortArray(chunkSamples)
            val overlap = ShortArray(overlapSamples)
            var hasOverlap = false

            Log.d(TAG, "Recording started — chunk=$chunkSamples samples")

            while (isRecording) {
                val chunk = if (hasOverlap) {
                    // Prepend previous overlap
                    ShortArray(overlapSamples + chunkSamples - overlapSamples).also {
                        overlap.copyInto(it, 0, 0, overlapSamples)
                    }
                } else {
                    ShortArray(chunkSamples)
                }

                val startPos = if (hasOverlap) overlapSamples else 0
                val toRead = chunk.size - startPos
                var totalRead = 0
                while (totalRead < toRead && isRecording) {
                    val read = audioRecord?.read(chunk, startPos + totalRead, toRead - totalRead) ?: break
                    if (read > 0) totalRead += read
                }

                if (totalRead > 0) {
                    // Save overlap for next iteration
                    chunk.copyInto(overlap, 0, chunk.size - overlapSamples, chunk.size)
                    hasOverlap = true

                    processAudioChunk(chunk)
                }
            }
            Log.d(TAG, "Recording loop ended")
        }
    }

    fun stopRecording() {
        isRecording = false
        recordingJob?.cancel()
        recordingJob = null
        audioRecord?.stop()
        audioRecord?.release()
        audioRecord = null
    }

    private suspend fun processAudioChunk(pcm: ShortArray) {
        // 1. Speaker identification (local fingerprint)
        val localLabel = enrollmentManager.identifySpeaker(pcm)

        // 2. Cloud STT (multilingual)
        val result = transcriptionManager.transcribe(pcm) ?: return
        if (result.transcript.isBlank()) return

        // 3. Resolve speaker: if enrolled doctor matches local label → DOCTOR
        //    Otherwise use cloud diarization speaker tag for patient differentiation.
        val (speakerLabel, patientIdx) = resolveSpeaker(localLabel, result)

        // 4. Emit turn — translation & prescription extraction handled downstream
        val turn = ConversationTurn(
            speaker = speakerLabel,
            patientIndex = patientIdx,
            originalText = result.transcript,
            detectedLanguage = result.languageCode,
            isPartial = !result.isFinal
        )
        _turnFlow.emit(turn)
    }

    /**
     * Resolves the final speaker label by combining local voiceprint identification
     * with cloud-side diarization speaker tags.
     *
     * Priority:
     *  - If local fingerprint says DOCTOR (high confidence) → DOCTOR, patientIdx = 0
     *  - Else map cloud speakerTag → patient index (1, 2, 3...)
     */
    private fun resolveSpeaker(
        localLabel: SpeakerLabel,
        result: SpeechTranscriptionManager.TranscriptionResult
    ): Pair<SpeakerLabel, Int> {
        if (localLabel == SpeakerLabel.DOCTOR && enrollmentManager.isEnrolled) {
            return Pair(SpeakerLabel.DOCTOR, 0)
        }

        // Use dominant cloud speaker tag in this chunk
        val dominantTag = result.wordTimings
            .groupBy { it.speakerTag }
            .maxByOrNull { it.value.size }
            ?.key ?: 1

        val patientIdx = patientTagMap.getOrPut(dominantTag) {
            nextPatientIndex++
        }
        return Pair(SpeakerLabel.PATIENT, patientIdx)
    }

    // ─── Notification ─────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Consultation Recording",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Active consultation recording"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, ConversationActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Consultation in Progress")
            .setContentText("Recording and transcribing...")
            .setSmallIcon(R.drawable.ic_mic_active)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
}
