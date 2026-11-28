package com.example.taskertorch

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

/** Applies the saved theme (system / light / dark) every time the app starts. */
class AquireApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(ThemeSettings.mode(this))
    }
}
