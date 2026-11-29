package com.example.taskertorch

import android.content.Context
import androidx.core.content.ContextCompat

/**
 * Spoken alert (in Marathi) when money is RECEIVED. Only credits are announced.
 *
 * It reads the bank's SMS, for example:
 *   "Rs.500.00 credited to A/c XX1234 on 29-11-26 by UPI. Avl bal Rs.12,000"
 * and says:  "पेमेंट मिळाले, 500 रुपये."
 * The sentence is the same every time; only the amount changes.
 */
object PaymentAlert {

    /** [rupees] and [paise] of the money received. */
    class Credit(val rupees: Long, val paise: Int)

    // The SMS must say that money came IN ...
    private val CREDIT_WORDS = Regex("(?i)\\b(credited|received|deposited)\\b")

    // ... and must not be a debit, an OTP, a request, or a message about a future/failed credit.
    private val BLOCK_WORDS = Regex(
        "(?i)\\b(debited|withdrawn|spent|purchase|otp|request|requested|reversed|reversal|declined|failed)\\b" +
            "|will be credited|to be credited|not credited|paid to|sent to|transferred to"
    )

    // The first money amount in the SMS: Rs. 500, Rs.1,250.50, INR 75, ₹ 300
    private val AMOUNT = Regex("(?i)(?:rs\\.?|inr|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")

    /** Returns the money received, or null if this SMS is not a credit alert. */
    fun parseCredit(body: String): Credit? {
        if (!CREDIT_WORDS.containsMatchIn(body)) return null
        if (BLOCK_WORDS.containsMatchIn(body)) return null

        val amount = AMOUNT.find(body)?.groupValues?.get(1) ?: return null
        val parts = amount.replace(",", "").split(".")
        if (parts[0].length > 9) return null
        val rupees = parts[0].toLongOrNull() ?: return null
        val paise = if (parts.size > 1) (parts[1] + "0").take(2).toInt() else 0
        if (rupees == 0L && paise == 0) return null
        return Credit(rupees, paise)
    }

    /** "500 रुपये", or "250 रुपये 50 पैसे", or "50 पैसे". The voice reads the digits itself. */
    fun amountText(credit: Credit): String = when {
        credit.rupees == 0L -> "${credit.paise} पैसे"
        credit.paise == 0 -> "${credit.rupees} रुपये"
        else -> "${credit.rupees} रुपये ${credit.paise} पैसे"
    }

    /** Puts the amount into the sentence, where it says {amount}. */
    fun sentence(template: String, credit: Credit): String =
        template.replace("{amount}", amountText(credit))

    /**
     * Optional filter: only SMS whose sender name contains one of the typed words count
     * (for example the bank's short name). Empty filter = any sender.
     */
    fun senderAllowed(filter: String, sender: String): Boolean {
        val words = filter.split(",", " ", "\n").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val name = sender.lowercase()
        return words.any { name.contains(it) }
    }

    /** Starts the spoken alert. */
    fun announce(context: Context, sentence: String) {
        try {
            ContextCompat.startForegroundService(context, SpeechService.buildIntent(context, sentence))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
