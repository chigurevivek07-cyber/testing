package com.example.taskertorch

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat

object CallAction {

    // A second call request this soon after the last one is ignored (stops SMS floods).
    private const val COOLDOWN_MS = 20_000L

    /** Calls [number] and texts the result back to [sender]. */
    fun dial(context: Context, sender: String, subscriptionId: Int, number: String) {
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

        val now = System.currentTimeMillis()
        if (now - prefs.getLong(Prefs.LAST_CALL_TIME, 0L) < COOLDOWN_MS) {
            SmsReply.send(context, sender, "Call: please wait a few seconds before the next call.", subscriptionId)
            return
        }

        val allowed = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        if (!allowed) {
            SmsReply.send(
                context, sender,
                "Call: the Phone permission is off. Open Aquire and allow it.",
                subscriptionId
            )
            return
        }

        val uri = Uri.fromParts("tel", number, null)
        try {
            // The clean way: ask Android's phone system to place the call.
            val telecom = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            telecom.placeCall(uri, Bundle())
        } catch (first: Exception) {
            first.printStackTrace()
            try {
                // Backup way: the normal "call" screen (works because Aquire may show over other apps).
                context.startActivity(
                    Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (second: Exception) {
                second.printStackTrace()
                SmsReply.send(
                    context, sender,
                    "Call: could not start the call (${second.message ?: second.javaClass.simpleName}).",
                    subscriptionId
                )
                return
            }
        }

        prefs.edit().putLong(Prefs.LAST_CALL_TIME, now).apply()
        SmsReply.send(context, sender, "Calling $number", subscriptionId)
    }
}
