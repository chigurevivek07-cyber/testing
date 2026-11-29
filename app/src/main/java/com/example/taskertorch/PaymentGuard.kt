package com.example.taskertorch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONObject

/**
 * Extra checks so that an old or edited bank SMS cannot fool the payment alert.
 *
 * 1. REPLAY: a real bank SMS has a unique reference (for example "UPI Ref 4123456789").
 *    A reference that was already announced is never announced again.
 * 2. BALANCE: a real credit SMS says the new balance ("Avl bal Rs.12,500"). The new balance must
 *    be exactly the last balance we saw plus the credited amount. If not, the SMS is ignored
 *    (and a warning notification is shown, so a real payment is never missed silently).
 *
 * The balance is remembered per bank and account, and it is also updated by debit SMS from the
 * bank, so normal spending does not break the check.
 */
object PaymentGuard {

    enum class Verdict { OK, REPEATED_REFERENCE, BALANCE_MISMATCH }

    private const val MAX_REFERENCES = 300
    private const val WARNING_CHANNEL = "payment_warning"

    // "UPI Ref 412345678901", "UPI Ref No. 4123...", "Ref No: 1234567", "RRN 4123...", "UTR: SBIN123...", "Txn ID 9876..."
    private val REFERENCE = Regex(
        "(?i)\\b(?:UPI\\s*Ref(?:erence)?(?:\\s*(?:No|Number|ID))?|Ref(?:erence)?\\s*(?:No|Number|ID)?|RRN|UTR|Txn\\s*(?:ID|No)?|Transaction\\s*(?:ID|No))" +
            "\\s*[.:#-]?\\s*([A-Za-z0-9]{6,22})"
    )

    // "Avl bal Rs.12,500.00", "Available Balance: INR 12500", "Bal Rs 500"
    private val BALANCE = Regex(
        "(?i)\\b(?:avl\\.?\\s*bal(?:ance)?|available\\s*bal(?:ance)?|clear\\s*bal(?:ance)?|bal(?:ance)?)" +
            "\\s*(?:is|:|-)?\\s*(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"
    )

    // "A/c XX1234", "a/c *1234", "account no. XXXXXX1234"
    private val ACCOUNT = Regex(
        "(?i)(?:a/c|acct|account)(?:\\s*(?:no\\.?|number))?\\s*[:\\-]?\\s*(?:x+|\\*+|\\.+)?\\s*([0-9]{3,6})"
    )

    // Words that show money went OUT (used to keep the saved balance up to date).
    private val DEBIT_WORDS = Regex("(?i)\\b(debited|withdrawn|spent|purchase|paid|transferred)\\b")

    // ------------------------------------------------------------------ main checks

    /** Checks a credit SMS. When the verdict is OK the new reference and balance are remembered. */
    fun evaluate(context: Context, sender: String, body: String, credit: PaymentAlert.Credit): Verdict {
        val reference = extractReference(body)
        if (reference != null && reference in loadReferences(context)) return Verdict.REPEATED_REFERENCE

        val key = accountKey(sender, body)
        val newBalance = extractBalancePaise(body)
        val amount = credit.rupees * 100 + credit.paise
        val last = loadMap(context, Prefs.PAY_LAST_BALANCES)[key]
        val suspect = loadMap(context, Prefs.PAY_SUSPECT_BALANCES)[key]

        if (newBalance != null && last != null) {
            val followsLast = newBalance == last + amount
            // If an earlier SMS was refused and this one continues from it, our saved balance was
            // simply behind (a missed SMS), so accept and carry on from here.
            val followsRefused = suspect != null && newBalance == suspect + amount
            if (!followsLast && !followsRefused) {
                saveMapValue(context, Prefs.PAY_SUSPECT_BALANCES, key, newBalance)
                return Verdict.BALANCE_MISMATCH
            }
        }

        // Accepted: remember it.
        if (reference != null) addReference(context, reference)
        if (newBalance != null) saveMapValue(context, Prefs.PAY_LAST_BALANCES, key, newBalance)
        else removeMapValue(context, Prefs.PAY_LAST_BALANCES, key) // balance unknown: start again next time
        removeMapValue(context, Prefs.PAY_SUSPECT_BALANCES, key)
        return Verdict.OK
    }

    /** Other SMS from the bank (debits and so on): they only keep the saved balance up to date. */
    fun observeOther(context: Context, sender: String, body: String) {
        val key = accountKey(sender, body)
        val balance = extractBalancePaise(body)
        if (balance != null) {
            saveMapValue(context, Prefs.PAY_LAST_BALANCES, key, balance)
            removeMapValue(context, Prefs.PAY_SUSPECT_BALANCES, key)
        } else if (DEBIT_WORDS.containsMatchIn(body)) {
            removeMapValue(context, Prefs.PAY_LAST_BALANCES, key) // money left but balance unknown
        }
    }

    /** Forgets everything (use it if real payments keep being refused). */
    fun reset(context: Context) {
        prefs(context).edit()
            .remove(Prefs.PAY_SEEN_REFS)
            .remove(Prefs.PAY_LAST_BALANCES)
            .remove(Prefs.PAY_SUSPECT_BALANCES)
            .apply()
    }

    /** Shows a notification so that a refused SMS is never missed silently. */
    fun warn(context: Context, reason: String) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(WARNING_CHANNEL, "Payment warnings", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val notification = NotificationCompat.Builder(context, WARNING_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Payment SMS ignored")
                .setContentText(reason)
                .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
                .setAutoCancel(true)
                .build()
            manager.notify(System.currentTimeMillis().toInt(), notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // ------------------------------------------------------------------ reading the SMS

    /** The unique reference number of the transaction, or null if the SMS has none. */
    fun extractReference(body: String): String? =
        REFERENCE.findAll(body)
            .map { it.groupValues[1] }
            .firstOrNull { reference -> reference.any { it.isDigit() } }
            ?.uppercase()

    /** The balance after the transaction in paise (rupees x 100), or null if the SMS has none. */
    fun extractBalancePaise(body: String): Long? {
        val text = BALANCE.find(body)?.groupValues?.get(1) ?: return null
        return toPaise(text)
    }

    /** One bank account. "AX-HDFCBK" and "VM-HDFCBK" are the same bank; the digits tell accounts apart. */
    fun accountKey(sender: String, body: String): String {
        val bank = sender.trim().uppercase()
            .replace(Regex("^[A-Z]{2}-"), "")
            .replace(Regex("-[A-Z]$"), "")
        val digits = ACCOUNT.find(body)?.groupValues?.get(1) ?: "?"
        return "$bank:$digits"
    }

    private fun toPaise(amount: String): Long? {
        val parts = amount.replace(",", "").split(".")
        if (parts[0].length > 12) return null
        val rupees = parts[0].toLongOrNull() ?: return null
        val paise = if (parts.size > 1) (parts[1] + "0").take(2).toInt() else 0
        return rupees * 100 + paise
    }

    // ------------------------------------------------------------------ saved memory

    private fun prefs(context: Context) = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    private fun loadReferences(context: Context): List<String> =
        (prefs(context).getString(Prefs.PAY_SEEN_REFS, "") ?: "").split("\n").filter { it.isNotBlank() }

    private fun addReference(context: Context, reference: String) {
        val updated = (loadReferences(context) + reference).takeLast(MAX_REFERENCES)
        prefs(context).edit().putString(Prefs.PAY_SEEN_REFS, updated.joinToString("\n")).apply()
    }

    private fun loadMap(context: Context, prefKey: String): Map<String, Long> {
        return try {
            val json = JSONObject(prefs(context).getString(prefKey, "{}") ?: "{}")
            json.keys().asSequence().associateWith { json.getLong(it) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun saveMapValue(context: Context, prefKey: String, key: String, value: Long) {
        val json = JSONObject(loadMap(context, prefKey).mapValues { it.value })
        json.put(key, value)
        prefs(context).edit().putString(prefKey, json.toString()).apply()
    }

    private fun removeMapValue(context: Context, prefKey: String, key: String) {
        val map = loadMap(context, prefKey)
        if (key !in map) return
        val json = JSONObject(map.filterKeys { it != key })
        prefs(context).edit().putString(prefKey, json.toString()).apply()
    }
}
