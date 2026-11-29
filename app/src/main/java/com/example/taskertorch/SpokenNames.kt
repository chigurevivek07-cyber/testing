package com.example.taskertorch

import android.content.Context

/**
 * Turns the caller's name into what the Marathi voice should say.
 *
 * Only the first name is used ("Vivek Chigure" -> "Vivek"). A Marathi voice reads Marathi writing
 * best, so you can give the Marathi spelling in the app, one per line:
 *     Vivek = विवेक
 *     Rahul = राहुल
 * A name that is not in that list is said as it is. A sender who is not in your contacts
 * is called "कोणीतरी" (someone).
 */
object SpokenNames {
    const val SOMEONE = "कोणीतरी"

    fun forCaller(context: Context, contactName: String): String {
        val first = contactName.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        if (first.isBlank()) return SOMEONE

        val saved = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
            .getString(Prefs.SPOKEN_NAMES, "") ?: ""
        return parse(saved)[first.lowercase()] ?: first
    }

    /** Puts the caller's name into the sentence, where it says {name}. */
    fun sentence(context: Context, template: String, contactName: String): String =
        template.replace("{name}", forCaller(context, contactName))

    /** Reads lines like "Vivek = विवेक" into a map of lower-case name -> spoken name. */
    fun parse(text: String): Map<String, String> =
        text.lines().mapNotNull { line ->
            val parts = line.split("=", limit = 2)
            if (parts.size < 2) return@mapNotNull null
            val key = parts[0].trim().lowercase()
            val value = parts[1].trim()
            if (key.isEmpty() || value.isEmpty()) null else key to value
        }.toMap()
}
