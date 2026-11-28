package com.example.taskertorch

import android.net.Uri

/** Only YouTube links may be sent to the TV, so nobody can play other websites on it. */
object YouTubeLinks {
    private val ALLOWED_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")

    /** Returns the link as a clean https link, or null if it is not a YouTube link. */
    fun normalize(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.contains(' ')) return null
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"

        val uri = try {
            Uri.parse(withScheme)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if ((scheme != "https" && scheme != "http") || host == null || host !in ALLOWED_HOSTS) return null

        return uri.buildUpon().scheme("https").build().toString()
    }
}
