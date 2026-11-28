package com.example.taskertorch

import android.content.Context
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Builds the one short SMS that is sent back. Only plain characters are used, so it
 * fits in a single SMS (160 characters).
 *
 *  Fresh position : Location: <maps link> (+/-8 m, 5 sec ago). Battery 62%
 *  Old position   : Location unavailable, last seen at 2:41 PM (2 h ago): <maps link> (+/-30 m). Battery 62%
 *  Nothing at all : Location unavailable, no previous location found. Battery 62%
 */
object LocationMessage {

    fun build(context: Context, result: LocationFinder.Result): String {
        val location = result.location
            ?: return "Location unavailable, no previous location found." + batteryText(context)

        val link = "https://maps.google.com/?q=" +
            String.format(Locale.US, "%.6f,%.6f", location.latitude, location.longitude)
        val ageMs = max(0L, System.currentTimeMillis() - location.time)
        val accuracy = if (location.hasAccuracy()) {
            "+/-${max(1, location.accuracy.roundToInt())} m"
        } else {
            "accuracy unknown"
        }

        return if (result.isFresh) {
            "Location: $link ($accuracy, ${ageText(ageMs)})" + batteryText(context)
        } else {
            "Location unavailable, last seen at ${clockText(location.time, ageMs)} " +
                "(${ageText(ageMs)}): $link ($accuracy)" + batteryText(context)
        }
    }

    /** Used when we cannot even try (for example the location permission is off). */
    fun unavailable(context: Context, reason: String): String =
        "Location unavailable ($reason)." + batteryText(context)

    private fun batteryText(context: Context): String {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val percent = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (percent in 1..100) ". Battery $percent%" else ""
    }

    private fun ageText(ageMs: Long): String {
        val seconds = ageMs / 1000
        return when {
            seconds < 10 -> "just now"
            seconds < 60 -> "$seconds sec ago"
            seconds < 3600 -> "${seconds / 60} min ago"
            seconds < 86_400 -> "${seconds / 3600} h ago"
            else -> "${seconds / 86_400} days ago"
        }
    }

    private fun clockText(timeMs: Long, ageMs: Long): String {
        val pattern = if (ageMs >= 86_400_000L) "d MMM, h:mm a" else "h:mm a"
        return SimpleDateFormat(pattern, Locale.ENGLISH).format(Date(timeMs))
    }
}
