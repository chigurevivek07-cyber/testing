package com.example.taskertorch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Finds the phone's position (fresh GPS for up to 20 seconds, then last known),
 * texts the Google Maps link back to the sender, and stops.
 * It runs as a foreground service so Android lets it read the location in the background.
 */
class LocationService : Service() {

    private var finder: LocationFinder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sender = intent?.getStringExtra(EXTRA_SENDER) ?: ""
        val subscriptionId = intent?.getIntExtra(EXTRA_SUB_ID, -1) ?: -1
        val who = ContactNames.lookup(this, sender) ?: sender.ifBlank { "unknown number" }

        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(who),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: Exception) {
            // Android refused to start it (usually "Allow all the time" location is not granted).
            e.printStackTrace()
            SmsReply.send(
                this, sender,
                LocationMessage.unavailable(this, "allow location all the time in the app"),
                subscriptionId
            )
            stopSelf()
            return START_NOT_STICKY
        }

        finder?.cancel()
        finder = LocationFinder(this).also { f ->
            f.find(FIND_TIMEOUT_MS) { result ->
                SmsReply.send(this, sender, LocationMessage.build(this, result), subscriptionId)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        finder?.cancel()
        finder = null
        super.onDestroy()
    }

    private fun buildNotification(who: String): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Sending location", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Sending location")
            .setContentText("Replying to $who")
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_SENDER = "extra_sender"
        const val EXTRA_SUB_ID = "extra_sub_id"

        private const val CHANNEL_ID = "location_channel"
        private const val NOTIFICATION_ID = 1002
        private const val FIND_TIMEOUT_MS = 20_000L

        fun buildIntent(context: Context, sender: String, subscriptionId: Int): Intent =
            Intent(context, LocationService::class.java).apply {
                putExtra(EXTRA_SENDER, sender)
                putExtra(EXTRA_SUB_ID, subscriptionId)
            }
    }
}
