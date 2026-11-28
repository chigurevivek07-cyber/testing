package com.example.taskertorch

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * Finds the phone's position.
 *
 * 1. Asks GPS (and the network) for a FRESH position and waits up to [timeoutMs].
 *    It stops early if a very accurate position (15 m or better) arrives.
 * 2. If nothing fresh arrives in time, it falls back to the last known position.
 *
 * Must be used from the main thread. Needs the location permission.
 */
class LocationFinder(context: Context) {

    /** [location] is null if there is no position at all. [isFresh] is false for the fallback. */
    class Result(val location: Location?, val isFresh: Boolean)

    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private var best: Location? = null
    private var finished = false
    private var callback: ((Result) -> Unit)? = null
    private val timeout = Runnable { finish() }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val current = best
            if (current == null || isMoreAccurate(location, current)) best = location

            val now = best
            if (now != null && now.hasAccuracy() && now.accuracy <= GOOD_ENOUGH_METERS) finish()
        }

        // These three are needed on older Android versions.
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

        override fun onProviderEnabled(provider: String) {}

        override fun onProviderDisabled(provider: String) {}
    }

    @SuppressLint("MissingPermission")
    fun find(timeoutMs: Long, onResult: (Result) -> Unit) {
        callback = onResult
        var listening = false
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (manager.isProviderEnabled(provider)) {
                    manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                    listening = true
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        if (!listening) {
            finish()
            return
        }
        handler.postDelayed(timeout, timeoutMs)
    }

    /** Stop everything without calling the callback. */
    fun cancel() {
        finished = true
        callback = null
        handler.removeCallbacks(timeout)
        stopUpdates()
    }

    private fun finish() {
        if (finished) return
        finished = true
        handler.removeCallbacks(timeout)
        stopUpdates()

        val fresh = best
        val result = if (fresh != null) Result(fresh, true) else Result(lastKnown(), false)
        callback?.invoke(result)
    }

    private fun stopUpdates() {
        try {
            manager.removeUpdates(listener)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): Location? {
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        return providers
            .mapNotNull { provider ->
                try {
                    manager.getLastKnownLocation(provider)
                } catch (e: Exception) {
                    null
                }
            }
            .maxByOrNull { it.time } // the newest one
    }

    private fun isMoreAccurate(candidate: Location, current: Location): Boolean {
        if (!candidate.hasAccuracy()) return false
        return !current.hasAccuracy() || candidate.accuracy < current.accuracy
    }

    companion object {
        private const val GOOD_ENOUGH_METERS = 15f
    }
}
