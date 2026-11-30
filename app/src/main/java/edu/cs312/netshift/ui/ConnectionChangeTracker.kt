package edu.cs312.netshift.ui

import edu.cs312.netshift.model.NetworkTransport

/** Ignore startup/metadata updates, but remember a connection across brief offline handoffs. */
class ConnectionChangeTracker {
    private var lastConnected: NetworkTransport? = null

    fun update(transport: NetworkTransport): NetworkTransport? {
        if (transport != NetworkTransport.WIFI && transport != NetworkTransport.CELLULAR) return null
        val previous = lastConnected
        lastConnected = transport
        return transport.takeIf { previous != null && previous != transport }
    }
}
