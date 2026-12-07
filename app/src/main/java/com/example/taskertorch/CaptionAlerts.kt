package com.example.taskertorch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

/** Notifications for the caption saver: live warnings, and "captions saved". */
object CaptionAlerts {
    const val ID_WARNING = 2001
    const val ID_SAVED = 2002

    private const val CHANNEL_ID = "caption_alerts"

    fun notify(context: Context, title: String, text: String, id: Int) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Caption alerts", NotificationManager.IMPORTANCE_HIGH)
                )
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            manager.notify(id, notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
