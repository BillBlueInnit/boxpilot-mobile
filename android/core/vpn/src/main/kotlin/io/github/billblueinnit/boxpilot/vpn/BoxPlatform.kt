package io.github.billblueinnit.boxpilot.vpn

import android.os.Build
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.WIFIState

/**
 * The parts of libbox's platform interface BoxPilot has no use for: shells,
 * bridges and neighbour discovery belong to outbounds the engine never writes.
 */
internal interface BoxPlatform : PlatformInterface {
    override fun underNetworkExtension() = false
    override fun includeAllNetworks() = false
    override fun readWIFIState(): WIFIState? = null
    override fun clearDNSCache() = Unit
    override fun sendNotification(notification: Notification) = Unit
    override fun cancelNotification(identifier: String?, typeID: Int) = Unit
    override fun startNeighborMonitor(listener: NeighborUpdateListener?) = Unit
    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) = Unit
    override fun registerMyInterface(name: String?) = Unit
    override fun usePlatformShell() = false
    override fun checkPlatformShell() = unsupported()
    override fun openShellSession(
        user: PlatformUser?,
        command: String?,
        environ: StringIterator?,
        term: String?,
        rows: Int,
        cols: Int,
    ): ShellSession = unsupported()
    override fun lookupUser(username: String?): PlatformUser = unsupported()
    override fun lookupSFTPServer(): String = unsupported()
    override fun readSystemSSHHostKey(): String = unsupported()
    override fun tailscaleHostname(): String = "${Build.MANUFACTURER} ${Build.MODEL}"
    override fun usePlatformBridge() = false
    override fun createBridge(options: BridgeOptions?): BridgeSession = unsupported()
}

internal fun unsupported(): Nothing = error("not supported")

/** For cleanup and best-effort calls whose failure changes nothing. */
internal inline fun quietly(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        android.util.Log.d("BoxPilot", "ignored: ${e.message}")
    }
}
