package com.example.taskertorch

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Looks for Android TVs on the same Wi-Fi. Every Android TV announces itself with the
 * name "_androidtvremote2._tcp". [onFound] may be called from a background thread.
 */
class TvDiscovery(
    context: Context,
    private val onFound: (name: String, host: String) -> Unit
) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.DiscoveryListener? = null

    // Android can resolve only one TV at a time, so they wait in a line.
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start() {
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) = enqueue(serviceInfo)
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = stop()
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        listener = discoveryListener
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (e: Exception) {
            e.printStackTrace()
            listener = null
        }
    }

    fun stop() {
        listener?.let {
            try {
                nsd.stopServiceDiscovery(it)
            } catch (e: Exception) {
                // already stopped
            }
        }
        listener = null
        synchronized(waiting) { waiting.clear() }
    }

    private fun enqueue(info: NsdServiceInfo) {
        synchronized(waiting) { waiting.addLast(info) }
        resolveNext()
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val next = synchronized(waiting) {
            if (resolving || waiting.isEmpty()) return
            resolving = true
            waiting.removeFirst()
        }
        try {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = done()

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val address = serviceInfo.host?.hostAddress
                    if (address != null) onFound(serviceInfo.serviceName, address)
                    done()
                }
            })
        } catch (e: Exception) {
            e.printStackTrace()
            done()
        }
    }

    private fun done() {
        synchronized(waiting) { resolving = false }
        resolveNext()
    }

    companion object {
        private const val SERVICE_TYPE = "_androidtvremote2._tcp."
    }
}
