package com.example.taskertorch

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri

/** Plays the ringtone chosen in the app. Used by the real ring and by the Test button. */
object RingtonePlayer {

    fun defaultUri(): Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)

    fun savedUri(context: Context): Uri {
        val saved = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .getString(Prefs.RINGTONE_URI, "") ?: ""
        return if (saved.isBlank()) defaultUri() else Uri.parse(saved)
    }

    /** The saved ringtone, or the default one if the saved file cannot be played. */
    fun createSaved(context: Context): MediaPlayer? =
        create(context, savedUri(context)) ?: create(context, defaultUri())

    private fun create(context: Context, uri: Uri): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM) // rings even if phone is on silent
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(context, uri)
            mp.isLooping = true
            mp.prepare()
            mp.start()
            mp
        } catch (e: Exception) {
            e.printStackTrace()
            mp.release()
            null
        }
    }

    fun stop(player: MediaPlayer?) {
        player?.let {
            try {
                if (it.isPlaying) it.stop()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            it.release()
        }
    }
}
