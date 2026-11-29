package com.example.taskertorch

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Plays the chosen ringtone in a loop and shows a call-style screen.
 *
 * - Accept  -> stop ringing, text the sender "Received" (text is editable in the app)
 * - Decline -> stop ringing, text the sender "Declined"
 * - Nobody answers for the chosen time (30 s / 1 min / 2 min) -> stop, text "No answer"
 * - Stop    -> stop ringing, no text
 *
 * While ringing it can raise the alarm volume to maximum and vibrate. The user's own
 * alarm volume is put back when ringing ends.
 */
class RingService : Service() {

    private var player: MediaPlayer? = null
    private var speaker: MarathiSpeaker? = null
    private var vibrator: Vibrator? = null
    private var sender: String = ""
    private var callerName: String = ""      // name from contacts, empty if not saved
    private var subscriptionId: Int = -1

    private val overlay by lazy { CallOverlay(this) }

    private val handler = Handler(Looper.getMainLooper())
    private val autoStop = Runnable {
        sendReply(Prefs.REPLY_NO_ANSWER, Prefs.DEFAULT_REPLY_NO_ANSWER)
        stopSelf()
    }

    private val prefs by lazy { getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE) }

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
                answer(action)
                return START_NOT_STICKY
            }
        }

        // Normal start: a "ring" SMS arrived.
        sender = intent?.getStringExtra(EXTRA_SENDER) ?: ""
        subscriptionId = intent?.getIntExtra(EXTRA_SUB_ID, -1) ?: -1
        callerName = ContactNames.lookup(this, sender) ?: ""

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        showOverlayIfUnlocked()

        raiseVolume()
        stopPlaying()
        if (prefs.getBoolean(Prefs.RING_SPEAK, false)) {
            startSpeaking() // a Marathi sentence with the caller's name, instead of the ringtone
        } else {
            player = RingtonePlayer.createSaved(this)
        }
        startVibration()

        val seconds = prefs.getInt(Prefs.RING_DURATION_SEC, Prefs.DEFAULT_DURATION_SEC)
        handler.removeCallbacks(autoStop)
        handler.postDelayed(autoStop, seconds * 1000L)
        return START_NOT_STICKY
    }

    /** Accept or Decline: text the sender back and stop ringing. */
    private fun answer(action: String?) {
        if (action == ACTION_ACCEPT) {
            sendReply(Prefs.REPLY_ACCEPT, Prefs.DEFAULT_REPLY_ACCEPT)
        } else {
            sendReply(Prefs.REPLY_DECLINE, Prefs.DEFAULT_REPLY_DECLINE)
        }
        stopSelf()
    }

    /**
     * Locked phone: Android opens the call screen itself (full-screen notification).
     * Unlocked phone: Android only shows a small banner, so we draw the call screen on top
     * of the current app instead (needs "Display over other apps").
     */
    private fun showOverlayIfUnlocked() {
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (keyguard.isKeyguardLocked) return
        overlay.show(
            callerName,
            sender,
            onAccept = { answer(ACTION_ACCEPT) },
            onDecline = { answer(ACTION_DECLINE) }
        )
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoStop)
        overlay.hide()
        stopPlaying()
        restoreVolume()
        // Tell the call screen (if open) to close itself.
        sendBroadcast(Intent(ACTION_FINISHED).setPackage(packageName))
        super.onDestroy()
    }

    private fun sendReply(prefKey: String, defaultText: String) {
        val text = prefs.getString(prefKey, defaultText) ?: defaultText
        SmsReply.send(this, sender, text, subscriptionId)
    }

    /** Says e.g. "विवेक खाली आला आहे, चावी द्या." again and again until the ring ends. */
    private fun startSpeaking() {
        val template = (prefs.getString(Prefs.RING_SPEAK_TEMPLATE, Prefs.DEFAULT_RING_SPEAK_TEMPLATE) ?: "")
            .ifBlank { Prefs.DEFAULT_RING_SPEAK_TEMPLATE }
        val sentence = SpokenNames.sentence(this, template, callerName)

        speaker = MarathiSpeaker(this) { ready ->
            val current = speaker
            if (ready && current != null) {
                current.speak(sentence, 0)
            } else if (player == null) {
                // The phone has no Marathi voice: ring with the normal ringtone instead.
                player = RingtonePlayer.createSaved(this)
            }
        }
    }

    private fun stopPlaying() {
        speaker?.shutdown()
        speaker = null
        RingtonePlayer.stop(player)
        player = null
        vibrator?.cancel()
        vibrator = null
    }

    // ---- Maximum alarm volume (then put the user's volume back) ----

    private fun raiseVolume() {
        if (!prefs.getBoolean(Prefs.RING_MAX_VOLUME, true)) return
        try {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            // Keep the first (real) volume if a second ring arrives while still ringing,
            // or if an earlier ring was cut short before it could restore the volume.
            if (prefs.getInt(Prefs.SAVED_ALARM_VOLUME, -1) < 0) {
                prefs.edit()
                    .putInt(Prefs.SAVED_ALARM_VOLUME, audio.getStreamVolume(AudioManager.STREAM_ALARM))
                    .apply()
            }
            audio.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun restoreVolume() {
        val saved = prefs.getInt(Prefs.SAVED_ALARM_VOLUME, -1)
        if (saved < 0) return
        try {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        prefs.edit().remove(Prefs.SAVED_ALARM_VOLUME).apply()
    }

    // ---- Vibration ----

    @Suppress("DEPRECATION")
    private fun startVibration() {
        if (!prefs.getBoolean(Prefs.RING_VIBRATE, true)) return
        try {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0) // repeat
            v.vibrate(
                effect,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
            vibrator = v
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // ---- Notification ----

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
            putExtra(EXTRA_NAME, callerName)
            putExtra(EXTRA_SUB_ID, subscriptionId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val screenPending = PendingIntent.getActivity(
            this, 10, screenIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val who = callerName.ifBlank { sender.ifBlank { "Unknown number" } }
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
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_SUB_ID = "extra_sub_id"

        private const val CHANNEL_ID = "ring_call_channel"
        private const val NOTIFICATION_ID = 1001

        fun buildIntent(context: Context, action: String?, sender: String, subscriptionId: Int): Intent =
            Intent(context, RingService::class.java).apply {
                if (action != null) this.action = action
                putExtra(EXTRA_SENDER, sender)
                putExtra(EXTRA_SUB_ID, subscriptionId)
            }
    }
}
