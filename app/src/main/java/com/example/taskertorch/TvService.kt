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
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Handles one "tv <YouTube link>" SMS:
 *  1. make sure the phone is on Wi-Fi (waits up to 30 seconds for it to connect),
 *  2. open the link on the TV,
 *  3. text the result back to the sender.
 * It runs as a foreground service because the work takes a few seconds.
 */
class TvService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sender = intent?.getStringExtra(EXTRA_SENDER) ?: ""
        val subscriptionId = intent?.getIntExtra(EXTRA_SUB_ID, -1) ?: -1
        val url = intent?.getStringExtra(EXTRA_URL) ?: ""
        val wifiOnly = intent?.getBooleanExtra(EXTRA_WIFI_ONLY, false) ?: false
        val label = intent?.getStringExtra(EXTRA_LABEL) ?: ""

        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(wifiOnly),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } catch (e: Exception) {
            e.printStackTrace()
            deliver("TV: could not start. Open the Aquire app once and try again.", sender, subscriptionId)
            stopSelf()
            return START_NOT_STICKY
        }

        Thread {
            val reply = try {
                if (wifiOnly) connectWifi() else playOnTv(url, label)
            } catch (e: Exception) {
                e.printStackTrace()
                if (wifiOnly) "Wi-Fi problem: ${e.message ?: e.javaClass.simpleName}"
                else "Could not play on the TV: ${TvErrors.friendly(e)}"
            }
            deliver(reply, sender, subscriptionId)
            stopSelf()
        }.start()

        return START_NOT_STICKY
    }

    /** Texts the result to [sender]. With no sender (button tapped in the app), shows it on screen. */
    private fun deliver(text: String, sender: String, subscriptionId: Int) {
        if (sender.isBlank()) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
            }
        } else {
            SmsReply.send(this, sender, text, subscriptionId)
        }
    }

    /** The "wifi" command. Returns the text to send back. */
    private fun connectWifi(): String {
        // Already on Wi-Fi? Just say so.
        if (TvWifi.currentWifi(this) != null) {
            val name = TvWifi.wifiName(this)
            return if (name != null) "Already connected to Wi-Fi: $name" else "Already connected to Wi-Fi."
        }

        // Not connected: wait for the phone to join the saved Wi-Fi.
        val wifi = TvWifi.waitForWifi(this, WIFI_WAIT_MS)
        if (wifi.network == null) return wifi.problem ?: "Phone is not on Wi-Fi."

        val name = TvWifi.wifiName(this)
        return if (name != null) "$name connected successfully." else "Wi-Fi connected successfully."
    }

    /**
     * A channel name or "tv <link>" command. Returns the text to send back.
     *
     *  1. Look up the live video link using MOBILE INTERNET (nothing is bound to Wi-Fi yet).
     *  2. Make sure the phone is on Wi-Fi, then play the link on the TV over Wi-Fi.
     *  3. Reply. The reply always carries the live link, even if the TV step failed.
     */
    private fun playOnTv(url: String, label: String): String {
        val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val host = (prefs.getString(Prefs.TV_HOST, Prefs.DEFAULT_TV_HOST) ?: "")
            .ifBlank { Prefs.DEFAULT_TV_HOST }

        val live = LiveLinkResolver.resolve(this, url)
        val linkNote = when (live.kind) {
            LiveLinkResolver.Kind.FOUND -> " Live link: ${live.link}"
            LiveLinkResolver.Kind.FAILED -> " Live link not found (is it live now?). Saved link: ${live.link}"
            LiveLinkResolver.Kind.DIRECT -> if (label.isNotBlank()) " Link: ${live.link}" else ""
        }

        if (prefs.getString(Prefs.TV_PAIRED_HOST, "") != host) {
            return "TV is not paired. Open Aquire, go to the TV card and pair once.$linkNote"
        }

        // Get the phone onto Wi-Fi, then talk to the TV.
        val wifi = TvWifi.waitForWifi(this, WIFI_WAIT_MS)
        val network = wifi.network
            ?: return (wifi.problem ?: "Phone is not on Wi-Fi.") + linkNote

        return try {
            TvWifi.usingNetwork(this, network) { TvRemote.launchLink(this, host, live.link) }
            val what = if (label.isNotBlank()) "$label is playing" else "News is playing"
            "$what on the TV.$linkNote"
        } catch (e: Exception) {
            e.printStackTrace()
            "Could not play on the TV: ${TvErrors.friendly(e)}$linkNote"
        }
    }

    private fun buildNotification(wifiOnly: Boolean): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Playing on TV", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (wifiOnly) "Connecting to Wi-Fi" else "Playing news on the TV")
            .setContentText(if (wifiOnly) "Checking the Wi-Fi connection..." else "Connecting to the TV...")
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_SENDER = "extra_sender"
        const val EXTRA_SUB_ID = "extra_sub_id"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_WIFI_ONLY = "extra_wifi_only"
        const val EXTRA_LABEL = "extra_label"

        private const val CHANNEL_ID = "tv_channel"
        private const val NOTIFICATION_ID = 1003
        private const val WIFI_WAIT_MS = 30_000L

        fun buildIntent(
            context: Context,
            sender: String,
            subscriptionId: Int,
            url: String,
            wifiOnly: Boolean,
            label: String = ""
        ): Intent =
            Intent(context, TvService::class.java).apply {
                putExtra(EXTRA_SENDER, sender)
                putExtra(EXTRA_SUB_ID, subscriptionId)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_WIFI_ONLY, wifiOnly)
                putExtra(EXTRA_LABEL, label)
            }
    }
}
