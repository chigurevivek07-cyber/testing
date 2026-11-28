package com.example.taskertorch

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL

/**
 * A channel's "live" link (for example  youtube.com/@channelname/live ) always points to the
 * stream that is live right now. This finds the real video link of that stream, so the TV
 * opens the video itself and the SMS reply can show the link.
 *
 * The look-up uses MOBILE INTERNET first (then any other network that has internet), so it
 * works even when the home Wi-Fi has no internet.
 *
 * Call from a background thread (it uses the network).
 */
object LiveLinkResolver {

    private const val MAX_CHARS = 400_000
    private const val TIMEOUT_MS = 6000

    private val CANONICAL = Regex(
        "<link rel=\"canonical\" href=\"(https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11})\""
    )

    enum class Kind {
        /** The live video link was found. */
        FOUND,

        /** It was an ordinary video link, so there was nothing to look up. */
        DIRECT,

        /** It is a "/live" link but the video could not be found (not live now, or no internet). */
        FAILED
    }

    class Result(val link: String, val kind: Kind)

    fun resolve(context: Context, url: String): Result {
        // A channel link (home page or /live) is turned into the channel's "/live" page.
        val livePage = liveUrlFor(url) ?: return Result(url, Kind.DIRECT)

        for (network in networksToTry(context)) {
            val found = try {
                fetchCanonical(livePage, network)
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
            if (found != null) return Result(found, Kind.FOUND)
        }
        return Result(url, Kind.FAILED)
    }

    /** Mobile data first, then other networks with internet. null = the phone's default network. */
    @Suppress("DEPRECATION")
    private fun networksToTry(context: Context): List<Network?> {
        val connectivity = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        val withInternet = connectivity.allNetworks.filter {
            connectivity.getNetworkCapabilities(it)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
        val (mobile, others) = withInternet.partition {
            connectivity.getNetworkCapabilities(it)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        }
        val ordered: List<Network?> = mobile + others
        return ordered.ifEmpty { listOf(null) }
    }

    private fun fetchCanonical(url: String, network: Network?): String? {
        val target = URL(url)
        val connection = (network?.openConnection(target) ?: target.openConnection()) as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
        )
        connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        try {
            val html = connection.inputStream.bufferedReader().use { readLimited(it) }

            // If the channel is NOT live, YouTube may point /live at an old recording.
            // The page then says "isLiveNow":false, so do not use it.
            if (html.contains("\"isLiveNow\":false")) return null

            return CANONICAL.find(html)?.groupValues?.get(1)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * For a channel link, returns that channel's "/live" page. For anything else (a video link)
     * returns null. These all give the same result:
     *   https://www.youtube.com/@TV9MarathiLive
     *   https://www.youtube.com/@TV9MarathiLive/live
     *   https://www.youtube.com/channel/UCxxxxxxxx   (also /c/name and /user/name)
     */
    private fun liveUrlFor(url: String): String? {
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase() ?: return null
        if (host == "youtu.be") return null

        val segments = uri.pathSegments
        val first = segments.firstOrNull() ?: return null
        val channelPath = when {
            first.startsWith("@") -> "/$first"
            (first == "channel" || first == "c" || first == "user") && segments.size >= 2 ->
                "/$first/${segments[1]}"
            else -> return null
        }
        return "https://www.youtube.com$channelPath/live"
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
