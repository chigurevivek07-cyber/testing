package com.example.taskertorch

/**
 * Reads an SMS that asks the phone to call a number. Both forms work:
 *
 *   call 9876543210
 *   9876543210            (only the number)
 *
 * Spaces, dashes and brackets inside the number are fine ("98765 43210", "+91 98765-43210").
 *
 * Safety rules:
 *  - Only the digits (and a leading +) are ever used, so codes like *#06# or *21*...# can never be dialled.
 *  - By default only Indian mobile numbers are accepted: 10 digits starting with 6, 7, 8 or 9,
 *    with an optional +91, 91 or 0 in front. That keeps premium-rate numbers out.
 *  - International numbers (which must start with +) are accepted only if the user switches that on.
 */
object CallCommand {

    sealed class Parsed {
        /** The SMS is not a call request. */
        object NotCall : Parsed()

        /** It looks like a call request, but the number is not allowed. */
        object BadNumber : Parsed()

        /** Call this number. [number] is ready to dial, for example +919876543210. */
        class Dial(val number: String) : Parsed()
    }

    // Optional word "call", then the number, and nothing else in the SMS.
    private val NUMBER_SMS = Regex("^\\s*(?:call\\s+)?(\\+?[0-9][0-9\\s\\-()]{5,24})\\s*$", RegexOption.IGNORE_CASE)

    // "call" as the first word, whatever follows.
    private val CALL_WORD = Regex("^\\s*call\\b", RegexOption.IGNORE_CASE)

    fun parse(body: String, allowInternational: Boolean): Parsed {
        val match = NUMBER_SMS.find(body)
        if (match == null) {
            return if (CALL_WORD.containsMatchIn(body)) Parsed.BadNumber else Parsed.NotCall
        }
        val number = clean(match.groupValues[1], allowInternational) ?: return Parsed.BadNumber
        return Parsed.Dial(number)
    }

    private fun clean(raw: String, allowInternational: Boolean): String? {
        val startsWithPlus = raw.trim().startsWith("+")
        var digits = raw.filter { it.isDigit() }

        // Indian mobile number, with or without the country code or a leading 0.
        var local = digits
        if (local.length == 12 && local.startsWith("91")) local = local.substring(2)
        else if (local.length == 11 && local.startsWith("0")) local = local.substring(1)
        if (local.length == 10 && local[0] in '6'..'9') return "+91$local"

        // Any other country: only with a + in front, and only if allowed.
        if (allowInternational && startsWithPlus && digits.length in 8..15) return "+$digits"

        return null
    }
}
