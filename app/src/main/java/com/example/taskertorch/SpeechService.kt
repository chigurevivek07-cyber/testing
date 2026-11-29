package com.example.taskertorch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/** Speaks one sentence in Marathi (twice), then stops. Used for the payment alert. */
class SpeechService : Service() {

    private var speaker: MarathiSpeaker? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sentence = intent?.getStringExtra(EXTRA_TEXT) ?: ""

        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } catch (e: Exception) {
            e.printStackTrace()
            stopSelf()
            return START_NOT_STICKY
        }
        if (sentence.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }

        speaker?.shutdown()
        speaker = MarathiSpeaker(this) { ready ->
            val current = speaker
            if (ready && current != null) {
                current.speak(sentence, SPEAK_TIMES) { stopSelf() }
            } else {
                stopSelf() // no Marathi voice on this phone
            }
        }

        // Safety: never stay running for long, whatever happens.
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ stopSelf() }, MAX_RUN_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Spoken alerts", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("Payment alert")
            .setContentText("Speaking...")
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_TEXT = "extra_text"

        private const val CHANNEL_ID = "speech_channel"
        private const val NOTIFICATION_ID = 1004
        private const val SPEAK_TIMES = 2
        private const val MAX_RUN_MS = 40_000L

        fun buildIntent(context: Context, sentence: String): Intent =
            Intent(context, SpeechService::class.java).putExtra(EXTRA_TEXT, sentence)
    }
}
