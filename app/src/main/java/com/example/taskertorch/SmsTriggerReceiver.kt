package com.example.taskertorch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val prefs = context.getSharedPreferences("tasker_clone_prefs", Context.MODE_PRIVATE)
        val isProfileEnabled = prefs.getBoolean("profile_torch_enabled", false)
        val keyword = prefs.getString("trigger_keyword", "torch") ?: "torch"
        val allowedSender = prefs.getString("allowed_sender", "") ?: ""

        if (!isProfileEnabled || keyword.isBlank()) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        for (sms in messages) {
            val sender = sms.originatingAddress ?: ""
            val body = sms.messageBody ?: ""

            val senderMatches = allowedSender.isBlank() || sender.contains(allowedSender)
            val keywordMatches = body.contains(keyword, ignoreCase = true)

            if (senderMatches && keywordMatches) {
                TorchAction.setTorch(context, true)
                break
            }
        }
    }
}
