package com.example.taskertorch

/**
 * Reads the two SMS commands for the TV:
 *
 *   wifi                 -> get the phone onto Wi-Fi and reply with the Wi-Fi name
 *   tv <YouTube link>    -> play the link on the TV, e.g.  tv https://youtu.be/abcdefghijk
 *
 * The command word must be the first word. Capital letters and extra spaces do not matter.
 */
object TvCommand {

    sealed class Parsed {
        /** The SMS is not a TV or Wi-Fi command at all. */
        object NotTv : Parsed()

        /** "wifi": connect the phone to Wi-Fi (if it is not already) and say so. */
        object Wifi : Parsed()

        /** It starts with "tv" but the link is missing or is not a YouTube link. */
        object BadLink : Parsed()

        /** A good command: play [url] on the TV. */
        class Play(val url: String) : Parsed()
    }

    // "wifi" (or "wi-fi") as a whole word at the very start.
    private val WIFI_PATTERN = Regex("^\\s*wi-?fi\\b", RegexOption.IGNORE_CASE)

    // "tv" as a whole word at the very start, then optionally the first word after it.
    private val TV_PATTERN = Regex("^\\s*tv\\b\\s*(\\S*)", RegexOption.IGNORE_CASE)

    fun parse(body: String): Parsed {
        if (WIFI_PATTERN.containsMatchIn(body)) return Parsed.Wifi

        val match = TV_PATTERN.find(body) ?: return Parsed.NotTv
        val url = YouTubeLinks.normalize(match.groupValues[1]) ?: return Parsed.BadLink
        return Parsed.Play(url)
    }
}
