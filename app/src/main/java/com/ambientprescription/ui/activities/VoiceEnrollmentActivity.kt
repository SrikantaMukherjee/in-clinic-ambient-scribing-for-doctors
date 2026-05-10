package com.ambientprescription.ui.activities

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ambientprescription.audio.SpeakerEnrollmentManager
import com.ambientprescription.databinding.ActivityVoiceEnrollmentBinding
import com.ambientprescription.ui.viewmodels.VoiceEnrollmentViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class VoiceEnrollmentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVoiceEnrollmentBinding
    private val viewModel: VoiceEnrollmentViewModel by viewModels()

    @Inject lateinit var enrollmentManager: SpeakerEnrollmentManager

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startEnrollment() else showPermissionDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVoiceEnrollmentBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        observeViewModel()
    }

    private fun setupUI() {
        binding.btnEnroll.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
                startEnrollment()
            } else {
                requestPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        binding.btnSkip.setOnClickListener {
            navigateToConversation()
        }

        binding.btnReEnroll.setOnClickListener {
            enrollmentManager.clearEnrollment()
            binding.layoutEnrolled.visibility = View.GONE
            binding.layoutEnroll.visibility = View.VISIBLE
        }

        if (enrollmentManager.isEnrolled) {
            binding.layoutEnrolled.visibility = View.VISIBLE
            binding.layoutEnroll.visibility = View.GONE
        }
    }

    private fun observeViewModel() {
        viewModel.enrollmentProgress.observe(this) { progress ->
            binding.progressEnrollment.progress = progress
            binding.tvProgress.text = "$progress%"
        }

        viewModel.enrollmentState.observe(this) { state ->
            when (state) {
                VoiceEnrollmentViewModel.EnrollmentState.IDLE -> {
                    binding.btnEnroll.isEnabled = true
                    binding.progressEnrollment.visibility = View.GONE
                    binding.tvInstructions.text = getString(com.ambientprescription.R.string.enrollment_instructions)
                }
                VoiceEnrollmentViewModel.EnrollmentState.RECORDING -> {
                    binding.btnEnroll.isEnabled = false
                    binding.progressEnrollment.visibility = View.VISIBLE
                    binding.tvInstructions.text = getString(com.ambientprescription.R.string.enrollment_recording)
                }
                VoiceEnrollmentViewModel.EnrollmentState.SUCCESS -> {
                    binding.layoutEnrolled.visibility = View.VISIBLE
                    binding.layoutEnroll.visibility = View.GONE
                    Toast.makeText(this, "Voice enrolled successfully!", Toast.LENGTH_SHORT).show()
                }
                VoiceEnrollmentViewModel.EnrollmentState.ERROR -> {
                    binding.btnEnroll.isEnabled = true
                    Toast.makeText(this, "Enrollment failed. Please try again.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun startEnrollment() {
        viewModel.startEnrollment()
    }

    private fun showPermissionDenied() {
        Toast.makeText(this, "Microphone permission is required for voice enrollment.", Toast.LENGTH_LONG).show()
    }

    private fun navigateToConversation() {
        startActivity(Intent(this, ConversationActivity::class.java))
        finish()
    }

    fun onStartConsultation(view: View) {
        navigateToConversation()
    }
}
