package com.ambientprescription.ui.adapters

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ambientprescription.audio.SpeakerLabel
import com.ambientprescription.data.models.ConversationTurn
import com.ambientprescription.databinding.ItemConversationTurnBinding

/**
 * Adapter shared by Panel 1 (original text) and Panel 2 (English translation).
 * [showOriginal] controls which text field is displayed.
 */
class ConversationAdapter(
    private val showOriginal: Boolean
) : ListAdapter<ConversationTurn, ConversationAdapter.TurnViewHolder>(TurnDiffCallback()) {

    companion object {
        private val DOCTOR_BG = Color.parseColor("#E3F2FD")      // light blue
        private val PATIENT1_BG = Color.parseColor("#F3E5F5")    // light purple
        private val PATIENT2_BG = Color.parseColor("#E8F5E9")    // light green
        private val PATIENT3_BG = Color.parseColor("#FFF3E0")    // light orange
        private val PARTIAL_ALPHA = 0.5f
    }

    inner class TurnViewHolder(
        private val binding: ItemConversationTurnBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(turn: ConversationTurn) {
            // Speaker label
            val speakerName = when {
                turn.speaker == SpeakerLabel.DOCTOR -> "Doctor"
                turn.patientIndex <= 1 -> "Patient"
                else -> "Patient ${turn.patientIndex}"
            }
            binding.tvSpeakerLabel.text = speakerName

            // Language badge (only in Panel 1)
            if (showOriginal) {
                val lang = turn.detectedLanguage.uppercase().take(2)
                binding.tvLanguageBadge.text = lang
                binding.tvLanguageBadge.visibility = android.view.View.VISIBLE
            } else {
                binding.tvLanguageBadge.visibility = android.view.View.GONE
            }

            // Content
            val text = if (showOriginal) turn.originalText else turn.englishTranslation
            binding.tvContent.text = text
            binding.tvContent.alpha = if (turn.isPartial) PARTIAL_ALPHA else 1f

            // Background per speaker
            val bg = when {
                turn.speaker == SpeakerLabel.DOCTOR -> DOCTOR_BG
                turn.patientIndex == 2 -> PATIENT2_BG
                turn.patientIndex == 3 -> PATIENT3_BG
                else -> PATIENT1_BG
            }
            binding.root.setBackgroundColor(bg)

            // Timestamp
            val elapsed = System.currentTimeMillis() - turn.timestampMs
            binding.tvTimestamp.text = formatElapsed(elapsed)
        }

        private fun formatElapsed(ms: Long): String {
            val secs = ms / 1000
            val mins = secs / 60
            return "%02d:%02d".format(mins, secs % 60)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TurnViewHolder {
        val binding = ItemConversationTurnBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return TurnViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TurnViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    private class TurnDiffCallback : DiffUtil.ItemCallback<ConversationTurn>() {
        override fun areItemsTheSame(oldItem: ConversationTurn, newItem: ConversationTurn) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: ConversationTurn, newItem: ConversationTurn) =
            oldItem == newItem
    }
}
