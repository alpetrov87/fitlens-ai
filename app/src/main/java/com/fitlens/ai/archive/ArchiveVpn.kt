package com.fitlens.ai.archive

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.InetAddresses
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import java.net.InetAddress
import javax.net.SocketFactory

/** Only the caller's default network is eligible. Never pick another profile's VPN. */
internal interface ArchiveVpn {
    val sockets: SocketFactory
    fun resolve(host: String): List<InetAddress>
    fun usable(destination: InetAddress? = null): Boolean
    fun watch(lost: () -> Unit): AutoCloseable
}

internal class OwnerVpn(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    fun current(): ArchiveVpn? {
        val cm = manager ?: return null
        val network = cm.activeNetwork ?: return null
        return AndroidVpn(cm, network).takeIf { it.usable() }
    }
}

private class AndroidVpn(
    private val cm: ConnectivityManager,
    private val network: Network,
) : ArchiveVpn {
    override val sockets: SocketFactory get() = network.socketFactory

    private fun LinkProperties.routesTo(address: InetAddress): Boolean {
        val route = routes.filter { it.matches(address) }.maxByOrNull { it.destination.prefixLength }
            ?: return false
        // Newer Android versions expose explicit throw routes for split-tunnel exclusions.
        return (Build.VERSION.SDK_INT < 33 || route.type == RouteInfo.RTN_UNICAST) &&
            interfaceName != null && route.getInterface() == interfaceName
    }

    override fun usable(destination: InetAddress?): Boolean {
        if (cm.activeNetwork != network) return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false
        val links = cm.getLinkProperties(network) ?: return false
        return destination == null || links.routesTo(destination)
    }

    override fun resolve(host: String): List<InetAddress> {
        // Android may use the underlying network's resolver for a VPN without DNS.
        // Numeric origins need no DNS at all.
        if (Build.VERSION.SDK_INT >= 29 && InetAddresses.isNumericAddress(host)) {
            return listOf(InetAddresses.parseNumericAddress(host))
        }
        // Older versions require validated VPN DNS even for numeric origins.
        run {
            val links = cm.getLinkProperties(network) ?: return emptyList()
            if (links.dnsServers.isEmpty() || !links.dnsServers.all { links.routesTo(it) }) return emptyList()
        }
        return network.getAllByName(host).toList()
    }

    override fun watch(lost: () -> Unit): AutoCloseable {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (network == this@AndroidVpn.network) lost()
            }
            override fun onAvailable(network: Network) {
                if (network != this@AndroidVpn.network) lost()
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (network == this@AndroidVpn.network && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) lost()
            }
            override fun onLinkPropertiesChanged(network: Network, links: LinkProperties) {
                // Invalidate outstanding calls if the VPN changes routes mid-request.
                if (network == this@AndroidVpn.network && (links.routes != originalRoutes || links.dnsServers != originalDns ||
                        (Build.VERSION.SDK_INT >= 28 && (links.privateDnsServerName != originalPrivateDns || links.isPrivateDnsActive != originalPrivateDnsActive)))) lost()
            }
            private val originalLinks = cm.getLinkProperties(this@AndroidVpn.network)
            private val originalRoutes = originalLinks?.routes
            private val originalDns = originalLinks?.dnsServers
            private val originalPrivateDnsActive = Build.VERSION.SDK_INT >= 28 && originalLinks?.isPrivateDnsActive == true
            private val originalPrivateDns = if (Build.VERSION.SDK_INT >= 28) originalLinks?.privateDnsServerName else null
        }
        cm.registerDefaultNetworkCallback(callback)
        return AutoCloseable { cm.unregisterNetworkCallback(callback) }
    }
}
