package com.example.taskertorch

import android.net.Uri
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL

/**
 * A channel's "live" link (for example  youtube.com/@channelname/live ) always points to the
 * stream that is live right now. The YouTube app on a TV does not always open such a link
 * straight into the video, so the phone first looks up the real video link and sends that.
 *
 * This is best effort: if anything goes wrong, the original link is used unchanged.
 * Call from a background thread (it uses the network).
 */
object LiveLinkResolver {

    private const val MAX_CHARS = 400_000

    private val CANONICAL = Regex(
        "<link rel=\"canonical\" href=\"(https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11})\""
    )

    fun resolve(url: String): String {
        if (!isChannelLiveLink(url)) return url
        return try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
            )
            connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            try {
                val html = connection.inputStream.bufferedReader().use { readLimited(it) }
                CANONICAL.find(html)?.groupValues?.get(1) ?: url
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            url
        }
    }

    /** True for links that end in /live and name a channel, not a video. */
    private fun isChannelLiveLink(url: String): Boolean {
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase() ?: return false
        if (host == "youtu.be") return false
        val segments = uri.pathSegments
        return segments.size >= 2 && segments.last() == "live"
    }

    private fun readLimited(reader: Reader): String {
        val builder = StringBuilder()
        val buffer = CharArray(8192)
        while (builder.length < MAX_CHARS) {
            val count = reader.read(buffer)
            if (count < 0) break
            builder.append(buffer, 0, count)
        }
        return builder.toString()
    }
}
