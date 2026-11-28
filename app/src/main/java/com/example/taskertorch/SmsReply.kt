package com.example.taskertorch

import android.content.Context
import android.os.Build
import android.telephony.SmsManager

/** Sends a text message back to the person who triggered the ring. */
object SmsReply {

    /** An empty [to] or [text] means "do not send anything". */
    fun send(context: Context, to: String, text: String, subscriptionId: Int) {
        if (to.isBlank() || text.isBlank()) return
        try {
            val manager = smsManager(context, subscriptionId)
            val parts = manager.divideMessage(text)
            manager.sendMultipartTextMessage(to, null, parts, null, null)
        } catch (e: Exception) {
            // Missing SEND_SMS permission, or a sender name like "AD-BANK" that cannot receive SMS.
            e.printStackTrace()
        }
    }

    @Suppress("DEPRECATION")
    private fun smsManager(context: Context, subscriptionId: Int): SmsManager {
        val hasSim = subscriptionId >= 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService(SmsManager::class.java)
            if (hasSim) base.createForSubscriptionId(subscriptionId) else base
        } else {
            if (hasSim) SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
            else SmsManager.getDefault()
        }
    }
}
