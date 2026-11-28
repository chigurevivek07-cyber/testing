package com.example.taskertorch

import android.content.Context
import androidx.core.content.ContextCompat

object RingAction {

    /** Start ringing for an SMS sent by [sender] (received on SIM [subscriptionId], -1 if unknown). */
    fun start(context: Context, sender: String, subscriptionId: Int) {
        try {
            ContextCompat.startForegroundService(
                context,
                RingService.buildIntent(context, null, sender, subscriptionId)
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** Stop ringing without sending any reply. */
    fun stop(context: Context) {
        context.startService(RingService.buildIntent(context, RingService.ACTION_STOP, "", -1))
    }

    /** Accept or decline: stops ringing and texts the sender back. */
    fun respond(context: Context, action: String, sender: String, subscriptionId: Int) {
        context.startService(RingService.buildIntent(context, action, sender, subscriptionId))
    }
}
