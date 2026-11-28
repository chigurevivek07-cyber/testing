package com.example.taskertorch

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build

/**
 * Makes sure the phone is on Wi-Fi before talking to the TV.
 *
 * Limit of Android: since Android 10, an app cannot switch Wi-Fi on. What it can do is
 * wait for the phone to connect by itself (to the saved home Wi-Fi). On Android 9 and older
 * the app can also switch Wi-Fi on.
 */
object TvWifi {

    /** [network] is the Wi-Fi network when connected. Otherwise [problem] says why not. */
    class WifiResult(val network: Network?, val problem: String?)

    /** The Wi-Fi network the phone is connected to right now, or null if it is not on Wi-Fi. */
    fun currentWifi(context: Context): Network? {
        val connectivity = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return findWifi(connectivity)
    }

    /**
     * The name of the Wi-Fi the phone is connected to, for example "HomeWiFi".
     * Android hides the name unless the Location permission is allowed, so this can be null.
     */
    @Suppress("DEPRECATION")
    fun wifiName(context: Context): String? {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val raw = try {
            wifi.connectionInfo?.ssid
        } catch (e: Exception) {
            null
        } ?: return null
        val name = raw.trim('"')
        return if (name.isBlank() || name == "<unknown ssid>") null else name
    }

    /** Waits up to [timeoutMs] for the phone to be on Wi-Fi. Call from a background thread. */
    @Suppress("DEPRECATION")
    fun waitForWifi(context: Context, timeoutMs: Long): WifiResult {
        val app = context.applicationContext
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        findWifi(connectivity)?.let { return WifiResult(it, null) }

        val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (!wifi.isWifiEnabled) {
            try {
                wifi.isWifiEnabled = true // works on Android 9 and older only
            } catch (e: Exception) {
                e.printStackTrace()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !wifi.isWifiEnabled) {
                return WifiResult(null, "Phone Wi-Fi is switched off. Turn it on.")
            }
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            findWifi(connectivity)?.let { return WifiResult(it, null) }
            Thread.sleep(500)
        }
        return WifiResult(null, "Phone could not connect to Wi-Fi.")
    }

    /**
     * Runs [block] with all network traffic of this app sent over Wi-Fi. This matters when the
     * phone also has mobile data on, because the TV can only be reached through Wi-Fi.
     */
    fun <T> usingNetwork(context: Context, network: Network, block: () -> T): T {
        val connectivity = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        connectivity.bindProcessToNetwork(network)
        try {
            return block()
        } finally {
            connectivity.bindProcessToNetwork(null)
        }
    }

    @Suppress("DEPRECATION")
    private fun findWifi(connectivity: ConnectivityManager): Network? =
        connectivity.allNetworks.firstOrNull { network ->
            connectivity.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
}
