package com.afalphy.music.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Lightweight snapshot of the device's current network type, used to decide whether an
 * automatic cache download is allowed to start.
 */
object NetworkStatus {

    /**
     * True when the active network is Wi-Fi or Ethernet. Cellular, VPN-only, metered or
     * absent connections all report false so that metered users do not get surprise
     * background downloads.
     */
    fun isUnmetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false

        val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!hasTransport) return false

        // A Wi-Fi hotspot can still be metered; respect the system's own verdict.
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
