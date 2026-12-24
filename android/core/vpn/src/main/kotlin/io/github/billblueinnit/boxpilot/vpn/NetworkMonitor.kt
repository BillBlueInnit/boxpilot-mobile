package io.github.billblueinnit.boxpilot.vpn

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.system.OsConstants
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.NetworkInterfaceIterator
import java.net.Inet6Address
import java.net.InterfaceAddress
import java.net.NetworkInterface
import io.nekohasekai.libbox.NetworkInterface as BoxInterface

/**
 * Follows the network underneath the VPN. The core binds its sockets to it, so
 * moving between Wi-Fi and mobile data, or out of airplane mode, continues in
 * the same tunnel.
 */
internal class NetworkMonitor(
    private val connectivity: ConnectivityManager,
    private val onOnline: (Boolean) -> Unit,
) {
    @Volatile
    var current: Network? = null
        private set(value) {
            field = value
            onOnline(value != null)
        }

    private var listener: InterfaceUpdateListener? = null
    private var registered = false
    private val handler by lazy {
        Handler(HandlerThread("network-monitor").apply { start() }.looper)
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = changed(network)

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (network == current) changed(network)
        }

        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
            if (network == current) changed(network)
        }

        override fun onLost(network: Network) {
            if (network == current) changed(null)
        }
    }

    @Synchronized
    fun start() {
        if (registered) return
        current = physicalNetwork()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            connectivity.registerBestMatchingNetworkCallback(request, callback, handler)
        } else {
            connectivity.requestNetwork(request, callback, handler)
        }
        registered = true
    }

    @Synchronized
    fun stop() {
        if (!registered) return
        quietly { connectivity.unregisterNetworkCallback(callback) }
        handler.removeCallbacksAndMessages(null)
        registered = false
        current = null
        // Nobody is watching any more, so nothing is known to be missing.
        onOnline(true)
        listener = null
    }

    fun listen(target: InterfaceUpdateListener?) {
        listener = target
        if (target != null) report(current)
    }

    @Suppress("DEPRECATION")
    private fun physicalNetwork(): Network? {
        fun usable(network: Network): Boolean {
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
            return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        return connectivity.activeNetwork?.takeIf(::usable)
            ?: connectivity.allNetworks.firstOrNull(::usable)
    }

    private fun changed(network: Network?) {
        val capabilities = network?.let(connectivity::getNetworkCapabilities)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
        current = network
        report(network)
    }

    private fun report(network: Network?, attempt: Int = 0) {
        val target = listener ?: return
        if (network == null) {
            quietly { target.updateDefaultInterface("", -1, false, false) }
            return
        }
        val name = connectivity.getLinkProperties(network)?.interfaceName
        val index = name?.let { runCatching { NetworkInterface.getByName(it)?.index }.getOrNull() }
        if (name != null && index != null) {
            val metered = connectivity.getNetworkCapabilities(network)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
            quietly { target.updateDefaultInterface(name, index, metered, false) }
            return
        }
        // Link properties can lag behind the callback for a moment.
        if (attempt < 10) {
            handler.postDelayed({ if (current == network) report(network, attempt + 1) }, 100)
        }
    }

    fun interfaces(): NetworkInterfaceIterator {
        val system = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().associateBy { it.name }
        @Suppress("DEPRECATION")
        val networks = connectivity.allNetworks
        return networks.mapNotNull { network ->
            val link = connectivity.getLinkProperties(network) ?: return@mapNotNull null
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
            system[link.interfaceName]?.let { describe(it, link, capabilities) }
        }.toInterfaceIterator()
    }

    private fun describe(device: NetworkInterface, link: LinkProperties, capabilities: NetworkCapabilities) =
        BoxInterface().apply {
            name = device.name
            index = device.index
            quietly { mtu = device.mtu }
            type = when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                else -> Libbox.InterfaceTypeOther
            }
            addresses = device.interfaceAddresses.map { it.asPrefix() }.toStringIterator()
            dnsServer = link.dnsServers.mapNotNull { it.hostAddress }.toStringIterator()
            gateway = link.routes
                .filter { it.destination.prefixLength == 0 }
                .mapNotNull { it.gateway }
                .filterNot { it.isAnyLocalAddress }
                .mapNotNull { it.hostAddress }
                .toStringIterator()
            var state = 0
            if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                state = OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            }
            if (device.isLoopback) state = state or OsConstants.IFF_LOOPBACK
            if (device.isPointToPoint) state = state or OsConstants.IFF_POINTOPOINT
            if (device.supportsMulticast()) state = state or OsConstants.IFF_MULTICAST
            flags = state
            metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
}

/** Without the zone suffix a link-local IPv6 address carries. */
private fun InterfaceAddress.asPrefix(): String {
    val plain = if (address is Inet6Address) Inet6Address.getByAddress(address.address) else address
    return "${plain.hostAddress}/$networkPrefixLength"
}
