package com.example.taskertorch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Plays the chosen ringtone in a loop and shows a call-style screen.
 *
 * - Accept  -> stop ringing, text the sender "Received" (text is editable in the app)
 * - Decline -> stop ringing, text the sender "Declined"
 * - Nobody answers for one minute -> stop ringing, text "No answer" (leave it blank to send nothing)
 * - Stop    -> stop ringing, no text
 */
class RingService : Service() {

    private var player: MediaPlayer? = null
    private var sender: String = ""
    private var subscriptionId: Int = -1

    private val handler = Handler(Looper.getMainLooper())
    private val autoStop = Runnable {
        sendReply(Prefs.REPLY_NO_ANSWER, Prefs.DEFAULT_REPLY_NO_ANSWER)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_ACCEPT, ACTION_DECLINE -> {
                // The tap may come from the call screen or from the notification buttons.
                sender = intent?.getStringExtra(EXTRA_SENDER) ?: sender
                subscriptionId = intent?.getIntExtra(EXTRA_SUB_ID, subscriptionId) ?: subscriptionId
                if (action == ACTION_ACCEPT) {
                    sendReply(Prefs.REPLY_ACCEPT, Prefs.DEFAULT_REPLY_ACCEPT)
                } else {
                    sendReply(Prefs.REPLY_DECLINE, Prefs.DEFAULT_REPLY_DECLINE)
                }
                stopSelf()
                return START_NOT_STICKY
            }
        }

        // Normal start: a "ring" SMS arrived.
        sender = intent?.getStringExtra(EXTRA_SENDER) ?: ""
        subscriptionId = intent?.getIntExtra(EXTRA_SUB_ID, -1) ?: -1

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )

        startPlaying()
        handler.removeCallbacks(autoStop)
        handler.postDelayed(autoStop, AUTO_STOP_MS)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoStop)
        stopPlaying()
        // Tell the call screen (if open) to close itself.
        sendBroadcast(Intent(ACTION_FINISHED).setPackage(packageName))
        super.onDestroy()
    }

    private fun sendReply(prefKey: String, defaultText: String) {
        val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val text = prefs.getString(prefKey, defaultText) ?: defaultText
        SmsReply.send(this, sender, text, subscriptionId)
    }

    private fun startPlaying() {
        stopPlaying()
        val saved = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .getString(Prefs.RINGTONE_URI, "") ?: ""
        val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val chosenUri = if (saved.isBlank()) defaultUri else Uri.parse(saved)

        // If the chosen file cannot be played, fall back to the default ringtone.
        player = createPlayer(chosenUri) ?: createPlayer(defaultUri)
    }

    private fun createPlayer(uri: Uri): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM) // rings even if phone is on silent
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(this, uri)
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

    private fun stopPlaying() {
        player?.let {
            try {
                if (it.isPlaying) it.stop()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            it.release()
        }
        player = null
    }

    private fun serviceAction(requestCode: Int, action: String): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            buildIntent(this, action, sender, subscriptionId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Incoming ring", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)       // the sound is played by MediaPlayer, not by the notification
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }

        // Opens the call screen. On a locked phone Android shows it full screen.
        val screenIntent = Intent(this, CallActivity::class.java).apply {
            putExtra(EXTRA_SENDER, sender)
            putExtra(EXTRA_SUB_ID, subscriptionId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val screenPending = PendingIntent.getActivity(
            this, 10, screenIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val who = sender.ifBlank { "Unknown number" }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Incoming ring")
            .setContentText(who)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(screenPending)
            .setFullScreenIntent(screenPending, true)
            .addAction(android.R.drawable.ic_menu_call, "Accept", serviceAction(11, ACTION_ACCEPT))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", serviceAction(12, ACTION_DECLINE))
            .addAction(android.R.drawable.ic_media_pause, "Stop", serviceAction(13, ACTION_STOP))
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.example.taskertorch.STOP_RING"
        const val ACTION_ACCEPT = "com.example.taskertorch.ACCEPT_RING"
        const val ACTION_DECLINE = "com.example.taskertorch.DECLINE_RING"
        const val ACTION_FINISHED = "com.example.taskertorch.RING_FINISHED"

        const val EXTRA_SENDER = "extra_sender"
        const val EXTRA_SUB_ID = "extra_sub_id"

        private const val CHANNEL_ID = "ring_call_channel"
        private const val NOTIFICATION_ID = 1001
        private const val AUTO_STOP_MS = 60_000L

        fun buildIntent(context: Context, action: String?, sender: String, subscriptionId: Int): Intent =
            Intent(context, RingService::class.java).apply {
                if (action != null) this.action = action
                putExtra(EXTRA_SENDER, sender)
                putExtra(EXTRA_SUB_ID, subscriptionId)
            }
    }
}
