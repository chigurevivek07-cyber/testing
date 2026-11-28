package com.example.taskertorch

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

object ThemeSettings {
    fun mode(context: Context): Int {
        val saved = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .getString(Prefs.THEME_MODE, "system")
        return when (saved) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
    }
}
