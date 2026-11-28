package com.example.taskertorch

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

object LocationAction {

    /** Reply to [sender] with the phone's position (automatic, no tap needed). */
    fun start(context: Context, sender: String, subscriptionId: Int) {
        if (sender.isBlank()) return // nobody to reply to

        val allowed = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!allowed) {
            SmsReply.send(
                context, sender,
                LocationMessage.unavailable(context, "location permission is off"),
                subscriptionId
            )
            return
        }

        try {
            ContextCompat.startForegroundService(
                context,
                LocationService.buildIntent(context, sender, subscriptionId)
            )
        } catch (e: Exception) {
            e.printStackTrace()
            SmsReply.send(
                context, sender,
                LocationMessage.unavailable(context, "allow location all the time in the app"),
                subscriptionId
            )
        }
    }
}
