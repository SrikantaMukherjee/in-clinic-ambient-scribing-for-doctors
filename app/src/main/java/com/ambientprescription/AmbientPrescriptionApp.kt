package com.ambientprescription

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class AmbientPrescriptionApp : Application() {
    override fun onCreate() {
        super.onCreate()
    }
}
