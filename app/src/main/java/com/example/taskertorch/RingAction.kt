package com.example.taskertorch

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

object RingAction {
    fun start(context: Context) {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RingService::class.java)
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun stop(context: Context) {
        context.startService(
            Intent(context, RingService::class.java).setAction(RingService.ACTION_STOP)
        )
    }
}
