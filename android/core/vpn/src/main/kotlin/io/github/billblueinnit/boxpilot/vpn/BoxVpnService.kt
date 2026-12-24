package io.github.billblueinnit.boxpilot.vpn

import android.content.Intent
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.app.ServiceCompat
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Runs libbox as the device VPN. It holds the tunnel interface, the foreground
 * notification and the core, and reports when any of them ends.
 */
class BoxVpnService : VpnService(), BoxPlatform, CommandServerHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val host get() = VpnHost.instance
    private var server: CommandServer? = null
    private var tunnel: ParcelFileDescriptor? = null
    private var notifier: Job? = null
    private var startId = 0

    @Volatile
    var running = false
        private set

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        this.startId = startId
        val host = host
        if (intent?.action == VpnNotification.ACTION_DISCONNECT) {
            // Through the engine, so its state follows; it stops this service.
            host?.disconnect()
            return START_NOT_STICKY
        }
        // Android gives a foreground start five seconds to show this.
        val shown = VpnNotification.show(this, host?.client?.overview?.value)
        if (!shown || host == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        host.attached(this)
        // The system starts an always-on VPN itself.
        if (!running && intent?.action == SERVICE_INTERFACE) host.resumeAlwaysOn(this)
        // RecoveryService answers for restarts.
        return START_NOT_STICKY
    }

    /** Starts the core, or reloads it in place. The caller holds the host's lock. */
    internal fun startCore(config: String) {
        val host = host ?: error("no host")
        host.network.start()
        val current = server ?: CommandServer(this, this).also {
            it.start()
            server = it
        }
        current.startOrReloadService(config, PerApp.overrideOptions(this))
        running = true
        RecoveryService.watch(this)
        if (notifier == null) {
            notifier = scope.launch {
                // Only when the words change: speeds would wake the phone every second.
                host.client.overview.filterNotNull()
                    .map { VpnNotification.Content.of(it) }
                    .distinctUntilChanged()
                    .collect { VpnNotification.update(this@BoxVpnService, it) }
            }
        }
        BoxTileService.refresh(this)
    }

    /** Takes everything down. Safe to call twice; the caller holds the host's lock. */
    internal fun teardown() {
        host?.detached(this)
        running = false
        RecoveryService.release(this)
        notifier?.cancel()
        notifier = null
        // The interface goes first: the system restores direct routing at once
        // instead of after the core drained its connections.
        quietly { tunnel?.close() }
        tunnel = null
        quietly { server?.closeService() }
        quietly { server?.close() }
        server = null
        host?.network?.stop()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        BoxTileService.refresh(this)
    }

    override fun onRevoke() {
        // Turned off in system settings, or another VPN took over.
        host?.lost(this, VpnHost.REVOKED)
    }

    override fun onDestroy() {
        if (server != null || tunnel != null) teardown()
        host?.detached(this)
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------- command server

    override fun serviceStop() {
        host?.lost(this, "stopped by the core")
    }

    /** The engine owns the configuration and reloads it itself. */
    override fun serviceReload() = Unit

    override fun getSystemProxyStatus() = SystemProxyStatus()

    override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

    override fun triggerNativeCrash() = Unit

    override fun writeDebugMessage(message: String?) = Unit

    override fun connectSSHAgent(): Int = unsupported()

    // ------------------------------------------------------------ platform

    override fun localDNSTransport(): LocalDNSTransport? = host?.resolver

    override fun usePlatformAutoDetectInterfaceControl() = true

    override fun autoDetectInterfaceControl(fd: Int) {
        protect(fd)
    }

    override fun openTun(options: TunOptions): Int {
        if (prepare(this) != null) error("missing VPN permission")
        val builder = Builder()
            .setSession("BoxPilot")
            .setMtu(options.mtu)
            // Metering then follows the network underneath.
            .setMetered(false)

        val inet4 = options.inet4Address.toList()
        val inet6 = options.inet6Address.toList()
        for (it in inet4 + inet6) builder.addAddress(it.address(), it.prefix())

        if (options.autoRoute) {
            if (options.dnsMode.value != Libbox.DNSModeDisabled) {
                for (server in options.dnsServerAddress.toList()) builder.addDnsServer(server)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val routes4 = options.inet4RouteAddress.toList()
                val routes6 = options.inet6RouteAddress.toList()
                for (it in routes4 + routes6) builder.addRoute(it.toIpPrefix())
                if (routes4.isEmpty() && inet4.isNotEmpty()) builder.addRoute("0.0.0.0", 0)
                if (routes6.isEmpty() && inet6.isNotEmpty()) builder.addRoute("::", 0)
                val excluded = options.inet4RouteExcludeAddress.toList() + options.inet6RouteExcludeAddress.toList()
                for (it in excluded) builder.excludeRoute(it.toIpPrefix())
            } else {
                val ranges = options.inet4RouteRange.toList() + options.inet6RouteRange.toList()
                for (it in ranges) builder.addRoute(it.address(), it.prefix())
            }
            // An app that was uninstalled since is simply not there to route.
            for (name in options.includePackage.toList()) quietly { builder.addAllowedApplication(name) }
            for (name in options.excludePackage.toList()) quietly { builder.addDisallowedApplication(name) }
        }

        if (options.isHTTPProxyEnabled) {
            builder.setHttpProxy(
                ProxyInfo.buildDirectProxy(
                    options.httpProxyServer,
                    options.httpProxyServerPort,
                    options.httpProxyBypassDomain.toList(),
                ),
            )
        }

        val opened = builder.establish() ?: error("the VPN was not allowed or was revoked")
        // A reload opens a new interface; the old one closes once the new one is up.
        val old = tunnel
        tunnel = opened
        quietly { old?.close() }
        return opened.fd
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val uid = host?.connectivity?.getConnectionOwnerUid(
            ipProtocol,
            InetSocketAddress(sourceAddress, sourcePort),
            InetSocketAddress(destinationAddress, destinationPort),
        ) ?: Process.INVALID_UID
        if (uid == Process.INVALID_UID) error("connection owner not found")
        val packages = packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        return ConnectionOwner().also {
            it.userId = uid
            it.userName = packages.firstOrNull().orEmpty()
            it.setAndroidPackageNames(packages.toStringIterator())
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        host?.network?.listen(listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        host?.network?.listen(null)
    }

    override fun getInterfaces(): NetworkInterfaceIterator =
        host?.network?.interfaces() ?: emptyList<io.nekohasekai.libbox.NetworkInterface>().toInterfaceIterator()
}

internal fun RoutePrefix.toIpPrefix() = android.net.IpPrefix(InetAddress.getByName(address()), prefix())

internal fun RoutePrefixIterator.toList(): List<RoutePrefix> = buildList { while (hasNext()) add(next()) }

internal fun StringIterator.toList(): List<String> = buildList { while (hasNext()) add(next()) }

internal fun List<String>.toStringIterator(): StringIterator = object : StringIterator {
    private val items = iterator()
    override fun len() = size
    override fun hasNext() = items.hasNext()
    override fun next() = items.next()
}

internal fun List<io.nekohasekai.libbox.NetworkInterface>.toInterfaceIterator(): NetworkInterfaceIterator =
    object : NetworkInterfaceIterator {
        private val items = iterator()
        override fun hasNext() = items.hasNext()
        override fun next() = items.next()
    }
