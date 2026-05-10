package com.ambientprescription.ui.activities

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.ambientprescription.audio.SpeakerEnrollmentManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class SplashActivity : AppCompatActivity() {

    @Inject lateinit var enrollmentManager: SpeakerEnrollmentManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No layout — pure splash redirect
        Handler(Looper.getMainLooper()).postDelayed({
            val target = if (enrollmentManager.isEnrolled) {
                ConversationActivity::class.java
            } else {
                VoiceEnrollmentActivity::class.java
            }
            startActivity(Intent(this, target))
            finish()
        }, 1200)
    }
}
