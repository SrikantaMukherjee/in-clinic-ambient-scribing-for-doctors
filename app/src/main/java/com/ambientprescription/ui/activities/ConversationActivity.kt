package com.ambientprescription.ui.activities

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.ambientprescription.databinding.ActivityConversationBinding
import com.ambientprescription.services.AudioRecordingService
import com.ambientprescription.ui.adapters.ConversationAdapter
import com.ambientprescription.ui.adapters.PrescriptionAdapter
import com.ambientprescription.ui.viewmodels.ConversationViewModel
import dagger.hilt.android.AndroidEntryPoint

/**
 * The main 3-panel landscape activity:
 *
 *  ┌─────────────────┬──────────────────┬──────────────────┐
 *  │ Panel 1         │ Panel 2          │ Panel 3          │
 *  │ Original        │ English Medical  │ Structured       │
 *  │ Transcription   │ Translation      │ Prescription     │
 *  │ (per speaker)   │ (per speaker)    │ (sectional)      │
 *  └─────────────────┴──────────────────┴──────────────────┘
 *
 * Panels 1 and 2 scroll in sync. Panel 3 updates on-demand when
 * the doctor taps "Extract Prescription".
 */
@AndroidEntryPoint
class ConversationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityConversationBinding
    private val viewModel: ConversationViewModel by viewModels()

    private lateinit var panel1Adapter: ConversationAdapter  // original text
    private lateinit var panel2Adapter: ConversationAdapter  // English translation
    private lateinit var panel3Adapter: PrescriptionAdapter  // structured prescription

    private var recordingService: AudioRecordingService? = null
    private var serviceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as AudioRecordingService.RecordingBinder
            recordingService = binder.getService()
            serviceBound = true
            // Start collecting turns from service
            viewModel.startSession(binder.getService().turnFlow)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            recordingService = null
            serviceBound = false
        }
    }

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startRecordingService() else showPermissionError()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConversationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupPanels()
        setupControls()
        observeViewModel()
        checkPermissionAndStart()
    }

    // ─── Panel setup ──────────────────────────────────────────────────────────

    private fun setupPanels() {
        // Panel 1: original transcript
        panel1Adapter = ConversationAdapter(showOriginal = true)
        binding.rvPanel1.apply {
            adapter = panel1Adapter
            layoutManager = LinearLayoutManager(this@ConversationActivity)
            itemAnimator = null
        }

        // Panel 2: English medical translation
        panel2Adapter = ConversationAdapter(showOriginal = false)
        binding.rvPanel2.apply {
            adapter = panel2Adapter
            layoutManager = LinearLayoutManager(this@ConversationActivity)
            itemAnimator = null
        }

        // Panel 3: structured prescription
        panel3Adapter = PrescriptionAdapter()
        binding.rvPanel3.apply {
            adapter = panel3Adapter
            layoutManager = LinearLayoutManager(this@ConversationActivity)
        }

        // Synchronised scrolling for panels 1 and 2
        setupSyncScrolling()
    }

    private fun setupSyncScrolling() {
        var isSyncing = false
        binding.rvPanel1.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                if (!isSyncing) {
                    isSyncing = true
                    binding.rvPanel2.scrollBy(dx, dy)
                    isSyncing = false
                }
            }
        })
        binding.rvPanel2.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                if (!isSyncing) {
                    isSyncing = true
                    binding.rvPanel1.scrollBy(dx, dy)
                    isSyncing = false
                }
            }
        })
    }

    // ─── Controls ─────────────────────────────────────────────────────────────

    private fun setupControls() {
        binding.btnStopRecording.setOnClickListener {
            stopRecordingService()
            viewModel.stopSession()
            binding.btnStopRecording.isEnabled = false
            binding.btnExtractPrescription.isEnabled = true
        }

        binding.btnExtractPrescription.setOnClickListener {
            binding.panel3LoadingOverlay.visibility = View.VISIBLE
            viewModel.extractPrescription()
        }

        binding.btnExportFhir.setOnClickListener {
            val fhirJson = viewModel.exportToFhir()
            if (fhirJson != null) {
                shareFhirBundle(fhirJson)
            } else {
                Toast.makeText(this, "No prescription to export yet.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnExportPdf.setOnClickListener {
            // Handled in PrescriptionPdfExporter — triggered via ViewModel
            Toast.makeText(this, "PDF export coming shortly...", Toast.LENGTH_SHORT).show()
        }
    }

    // ─── ViewModel observation ────────────────────────────────────────────────

    private fun observeViewModel() {
        viewModel.turns.observe(this) { turns ->
            panel1Adapter.submitList(turns)
            panel2Adapter.submitList(turns)
            // Auto-scroll to latest
            if (turns.isNotEmpty()) {
                binding.rvPanel1.smoothScrollToPosition(turns.size - 1)
                binding.rvPanel2.smoothScrollToPosition(turns.size - 1)
            }
        }

        viewModel.prescription.observe(this) { prescription ->
            binding.panel3LoadingOverlay.visibility = View.GONE
            if (prescription != null) {
                panel3Adapter.setPrescription(prescription)
                binding.tvPanel3Empty.visibility = View.GONE
                binding.btnExportFhir.isEnabled = true
                binding.btnExportPdf.isEnabled = true
            }
        }

        viewModel.isExtractingPrescription.observe(this) { extracting ->
            binding.panel3LoadingOverlay.visibility = if (extracting) View.VISIBLE else View.GONE
        }

        viewModel.recordingState.observe(this) { state ->
            binding.tvRecordingStatus.text = when (state) {
                ConversationViewModel.RecordingState.RECORDING -> "● REC"
                ConversationViewModel.RecordingState.STOPPED -> "■ STOPPED"
                ConversationViewModel.RecordingState.PAUSED -> "❙❙ PAUSED"
                else -> ""
            }
        }

        viewModel.errorEvent.observe(this) { error ->
            error?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
        }
    }

    // ─── Service lifecycle ────────────────────────────────────────────────────

    private fun checkPermissionAndStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED) {
            startRecordingService()
        } else {
            requestPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecordingService() {
        val intent = Intent(this, AudioRecordingService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun stopRecordingService() {
        if (serviceBound) {
            recordingService?.stopRecording()
            unbindService(serviceConnection)
            serviceBound = false
        }
        stopService(Intent(this, AudioRecordingService::class.java))
    }

    private fun showPermissionError() {
        Toast.makeText(this, "Microphone permission required to record consultation.", Toast.LENGTH_LONG).show()
        finish()
    }

    private fun shareFhirBundle(json: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_TEXT, json)
            putExtra(Intent.EXTRA_SUBJECT, "FHIR Prescription Bundle")
        }
        startActivity(Intent.createChooser(intent, "Share FHIR Bundle"))
    }

    override fun onDestroy() {
        if (serviceBound) {
            unbindService(serviceConnection)
        }
        super.onDestroy()
    }
}
