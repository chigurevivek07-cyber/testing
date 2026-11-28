package com.example.taskertorch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val isProfileEnabled = prefs.getBoolean("profile_torch_enabled", false)
        val keyword = prefs.getString("trigger_keyword", "torch") ?: "torch"
        val allowedSender = prefs.getString("allowed_sender", "") ?: ""

        val isRingEnabled = prefs.getBoolean(Prefs.RING_ENABLED, false)
        val ringKeyword = prefs.getString(Prefs.RING_KEYWORD, "ring") ?: "ring"

        val torchActive = isProfileEnabled && keyword.isNotBlank()
        val ringActive = isRingEnabled && ringKeyword.isNotBlank()
        if (!torchActive && !ringActive) return

        var torchDone = false
        var ringDone = false

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        for (sms in messages) {
            val sender = sms.originatingAddress ?: ""
            val body = sms.messageBody ?: ""

            val senderMatches = allowedSender.isBlank() || sender.contains(allowedSender)
            if (!senderMatches) continue

            if (torchActive && !torchDone && body.contains(keyword, ignoreCase = true)) {
                TorchAction.setTorch(context, true)
                torchDone = true
            }
            if (ringActive && !ringDone && body.contains(ringKeyword, ignoreCase = true)) {
                RingAction.start(context)
                ringDone = true
            }
        }
    }
}
