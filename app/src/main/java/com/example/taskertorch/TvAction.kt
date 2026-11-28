package com.example.taskertorch

import android.content.Context
import androidx.core.content.ContextCompat

object TvAction {

    /** Play [url] on the TV and text the result back to [sender]. */
    fun start(context: Context, sender: String, subscriptionId: Int, url: String, label: String = "") =
        launch(
            context,
            TvService.buildIntent(context, sender, subscriptionId, url, wifiOnly = false, label = label),
            sender,
            subscriptionId
        )

    /** Get the phone onto Wi-Fi and text the Wi-Fi name back to [sender]. */
    fun startWifi(context: Context, sender: String, subscriptionId: Int) =
        launch(context, TvService.buildIntent(context, sender, subscriptionId, "", wifiOnly = true), sender, subscriptionId)

    private fun launch(context: Context, intent: android.content.Intent, sender: String, subscriptionId: Int) {
        if (sender.isBlank()) return // nobody to reply to
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            e.printStackTrace()
            SmsReply.send(
                context, sender,
                "TV: could not start. Open the Aquire app once and try again.",
                subscriptionId
            )
        }
    }
}
