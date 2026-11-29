package com.example.taskertorch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsTriggerReceiver : BroadcastReceiver() {

    /** For calls the sender must match Allowed caller, and Allowed caller must not be empty. */
    private fun isAllowedForCall(allowedCaller: String, sender: String): Boolean =
        allowedCaller.isNotBlank() && sender.contains(allowedCaller.trim())

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val isProfileEnabled = prefs.getBoolean("profile_torch_enabled", false)
        val keyword = prefs.getString("trigger_keyword", "torch") ?: "torch"
        val allowedSender = prefs.getString(Prefs.ALLOWED_SENDER, "") ?: ""
        val allowedCaller = prefs.getString(Prefs.ALLOWED_CALLER, "") ?: ""

        val isRingEnabled = prefs.getBoolean(Prefs.RING_ENABLED, false)
        val ringKeyword = prefs.getString(Prefs.RING_KEYWORD, "ring") ?: "ring"

        val isLocationEnabled = prefs.getBoolean(Prefs.LOCATION_ENABLED, false)
        val locationKeyword = prefs.getString(Prefs.LOCATION_KEYWORD, "location") ?: "location"

        val tvActive = prefs.getBoolean(Prefs.TV_SMS_ENABLED, false)
        val callActive = prefs.getBoolean(Prefs.CALL_SMS_ENABLED, false)
        val payActive = prefs.getBoolean(Prefs.PAY_ENABLED, false)

        val torchActive = isProfileEnabled && keyword.isNotBlank()
        val ringActive = isRingEnabled && ringKeyword.isNotBlank()
        val locationActive = isLocationEnabled && locationKeyword.isNotBlank()
        if (!torchActive && !ringActive && !locationActive && !tvActive && !callActive && !payActive) return

        // Which SIM received the SMS (dual-SIM phones). -1 means unknown.
        val subscriptionId = intent.getIntExtra(
            "android.telephony.extra.SUBSCRIPTION_INDEX",
            intent.getIntExtra("subscription", -1)
        )

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isEmpty()) return

        // ---- Payment voice alert: money received (credits only), spoken in Marathi ----
        // Bank SMS do not come from Allowed sender, so this has its own optional sender filter.
        if (payActive) {
            val paySender = messages[0].originatingAddress ?: ""
            val payBody = messages.joinToString("") { it.messageBody ?: "" }
            val credit = PaymentAlert.parseCredit(payBody)
            val filter = prefs.getString(Prefs.PAY_SENDERS, "") ?: ""
            val accountDigits = prefs.getString(Prefs.PAY_ACCOUNT_DIGITS, "") ?: ""

            // Only a real bank-style sender NAME counts (never a normal phone number), and the SMS
            // must mention your account if you typed its last digits.
            val fromMyBank = PaymentAlert.senderAllowed(filter, paySender) &&
                PaymentAlert.accountMatches(payBody, accountDigits)

            if (fromMyBank && credit != null) {
                // Two more checks against old or edited messages: a repeated reference number,
                // and a balance that is not "last balance + this amount".
                when (PaymentGuard.evaluate(context, paySender, payBody, credit)) {
                    PaymentGuard.Verdict.OK -> {
                        val template = (prefs.getString(Prefs.PAY_TEMPLATE, Prefs.DEFAULT_PAY_TEMPLATE) ?: "")
                            .ifBlank { Prefs.DEFAULT_PAY_TEMPLATE }
                        PaymentAlert.announce(context, PaymentAlert.sentence(template, credit))
                    }
                    PaymentGuard.Verdict.REPEATED_REFERENCE -> PaymentGuard.warn(
                        context,
                        "No alert: this reference number was already announced (old or repeated message)."
                    )
                    PaymentGuard.Verdict.BALANCE_MISMATCH -> PaymentGuard.warn(
                        context,
                        "No alert: the balance in this message does not match the last balance plus the amount. " +
                            "Check your bank app."
                    )
                }
                return // a payment SMS never triggers torch, ring or anything else
            }

            // Other SMS from your bank (debits...) only keep the saved balance up to date.
            if (fromMyBank) PaymentGuard.observeOther(context, paySender, payBody)
        }

        // ---- Call:  "call 9876543210"  or just the number ----
        // Safety: this works ONLY when Allowed caller is filled in and the SMS comes from it.
        // (The optional Allowed sender is not used here.)
        // Anyone else is ignored silently (no reply), so strangers cannot make the phone call or text.
        if (callActive) {
            val callSender = messages[0].originatingAddress ?: ""
            val callBody = messages.joinToString("") { it.messageBody ?: "" }
            val allowInternational = prefs.getBoolean(Prefs.CALL_ALLOW_INTERNATIONAL, false)

            when (val request = CallCommand.parse(callBody, allowInternational)) {
                is CallCommand.Parsed.Dial -> {
                    if (isAllowedForCall(allowedCaller, callSender)) {
                        CallAction.dial(context, callSender, subscriptionId, request.number)
                    }
                    return // a call request never triggers anything else
                }
                CallCommand.Parsed.BadNumber -> {
                    if (isAllowedForCall(allowedCaller, callSender)) {
                        SmsReply.send(
                            context, callSender,
                            "Call: send   call 9876543210   (an Indian mobile number).",
                            subscriptionId
                        )
                    }
                    return
                }
                CallCommand.Parsed.NotCall -> { /* carry on with the other triggers */ }
            }
        }

        // ---- TV:  "tv <YouTube link>" ----
        // A long SMS arrives in parts, so the parts are joined before reading the command.
        if (tvActive) {
            val tvSender = messages[0].originatingAddress ?: ""
            val senderMatches = allowedSender.isBlank() || tvSender.contains(allowedSender.trim())
            val fullBody = messages.joinToString("") { it.messageBody ?: "" }

            val parsed = TvCommand.parse(fullBody)

            // A saved channel name, for example "tv9 marathi" (or "tv tv9 marathi").
            if (parsed !is TvCommand.Parsed.Play && parsed !is TvCommand.Parsed.Wifi) {
                val channel = ChannelStore.match(context, fullBody)
                if (channel != null) {
                    if (senderMatches) {
                        TvAction.start(context, tvSender, subscriptionId, channel.url, channel.name)
                    }
                    return
                }
            }

            when (val command = parsed) {
                is TvCommand.Parsed.Play -> {
                    if (senderMatches) TvAction.start(context, tvSender, subscriptionId, command.url)
                    return // a TV command never triggers torch, ring or location
                }
                TvCommand.Parsed.Wifi -> {
                    if (senderMatches) TvAction.startWifi(context, tvSender, subscriptionId)
                    return
                }
                TvCommand.Parsed.BadLink -> {
                    if (senderMatches) {
                        SmsReply.send(
                            context, tvSender,
                            "TV: send   tv <YouTube link>   Only YouTube links work.",
                            subscriptionId
                        )
                    }
                    return
                }
                TvCommand.Parsed.NotTv -> { /* carry on with the other triggers */ }
            }
        }

        var torchDone = false
        var ringDone = false
        var locationDone = false

        for (sms in messages) {
            val sender = sms.originatingAddress ?: ""
            val body = sms.messageBody ?: ""

            val senderMatches = allowedSender.isBlank() || sender.contains(allowedSender.trim())
            if (!senderMatches) continue

            if (torchActive && !torchDone && body.contains(keyword, ignoreCase = true)) {
                TorchAction.setTorch(context, true)
                torchDone = true
            }
            if (ringActive && !ringDone && body.contains(ringKeyword, ignoreCase = true)) {
                RingAction.start(context, sender, subscriptionId)
                ringDone = true
            }
            if (locationActive && !locationDone && body.contains(locationKeyword, ignoreCase = true)) {
                LocationAction.start(context, sender, subscriptionId)
                locationDone = true
            }
        }
    }
}
