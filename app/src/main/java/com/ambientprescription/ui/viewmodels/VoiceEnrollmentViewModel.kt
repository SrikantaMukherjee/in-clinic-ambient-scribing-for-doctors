package com.ambientprescription.ui.viewmodels

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ambientprescription.audio.SpeakerEnrollmentManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class VoiceEnrollmentViewModel @Inject constructor(
    private val enrollmentManager: SpeakerEnrollmentManager
) : ViewModel() {

    enum class EnrollmentState { IDLE, RECORDING, SUCCESS, ERROR }

    private val _enrollmentState = MutableLiveData(EnrollmentState.IDLE)
    val enrollmentState: LiveData<EnrollmentState> = _enrollmentState

    private val _enrollmentProgress = MutableLiveData(0)
    val enrollmentProgress: LiveData<Int> = _enrollmentProgress

    fun startEnrollment() {
        viewModelScope.launch {
            _enrollmentState.value = EnrollmentState.RECORDING
            _enrollmentProgress.value = 0
            try {
                val success = enrollmentManager.enrollDoctor { progress ->
                    _enrollmentProgress.postValue(progress)
                }
                _enrollmentState.value = if (success) EnrollmentState.SUCCESS else EnrollmentState.ERROR
            } catch (e: Exception) {
                _enrollmentState.value = EnrollmentState.ERROR
            }
        }
    }
}
