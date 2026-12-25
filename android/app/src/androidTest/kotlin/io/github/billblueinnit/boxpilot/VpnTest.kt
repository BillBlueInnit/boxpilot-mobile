package io.github.billblueinnit.boxpilot

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import io.github.billblueinnit.boxpilot.ffi.Overview
import io.github.billblueinnit.boxpilot.ffi.ProxyMode
import io.github.billblueinnit.boxpilot.vpn.BoxTileService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The whole way down: button, engine, service, libbox and the system's VPN. */
@RunWith(AndroidJUnit4::class)
class VpnTest : AppTest() {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun allowVpn() {
        // These dialogs belong to the system; this is their answer.
        device.executeShellCommand("appops set ${context.packageName} ACTIVATE_VPN allow")
        device.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
    }

    @After
    fun disconnect() {
        runBlocking { engine.call { disconnect() } }
        await { it.status is ConnectionStatus.Disconnected }
    }

    /** Lets the UI run while it waits; its clock stands still otherwise. */
    private fun await(condition: (Overview) -> Boolean) =
        compose.waitUntil(TIMEOUT) { engine.overview.value?.let(condition) == true }

    @Suppress("DEPRECATION")
    private fun awaitTunnel(present: Boolean) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        compose.waitUntil(TIMEOUT) {
            connectivity.allNetworks.any {
                connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            } == present
        }
    }

    @Test
    fun connectReloadAndDisconnect() {
        addNode()
        tap(R.string.action_connect)
        await { it.status is ConnectionStatus.Connected }
        awaitTunnel(present = true)

        // A mode change reaches the running tunnel, a reload replaces it in place.
        tap(R.string.mode_global)
        await { it.mode == ProxyMode.GLOBAL && !it.applying }
        runBlocking { engine.call { reload() } }
        await { !it.applying && it.status is ConnectionStatus.Connected }
        awaitTunnel(present = true)

        tap(R.string.action_disconnect)
        await { it.status is ConnectionStatus.Disconnected }
        awaitTunnel(present = false)
    }

    @Test
    fun theLastOfManyTapsWins() {
        addNode()
        runBlocking {
            repeat(5) {
                engine.call { connect() }
                engine.call { disconnect() }
            }
        }
        await { it.status is ConnectionStatus.Disconnected }
        awaitTunnel(present = false)
        runBlocking { engine.call { connect() } }
        await { it.status is ConnectionStatus.Connected }
        awaitTunnel(present = true)
    }

    /** What the system shows of the tile: 0 unavailable, 1 off, 2 on. */
    private fun tileState() = Regex("CustomTile:.*BoxTileService.*?,state=(\\d)")
        .find(device.executeShellCommand("dumpsys activity service com.android.systemui/.SystemUIService"))
        ?.groupValues?.get(1)?.toInt()

    /** The system keeps what the tile said last, so a missed change stays wrong. */
    @Test
    fun theTileFollowsTheVpn() {
        val tile = "${context.packageName}/${BoxTileService::class.java.name}"
        addNode()
        device.executeShellCommand("cmd statusbar add-tile $tile")
        try {
            repeat(3) {
                runBlocking { engine.call { connect() } }
                await { it.status is ConnectionStatus.Connected }
                compose.waitUntil(TIMEOUT) { tileState() == 2 }
                runBlocking { engine.call { disconnect() } }
                await { it.status is ConnectionStatus.Disconnected }
                compose.waitUntil(TIMEOUT) { tileState() == 1 }
            }
            device.executeShellCommand("cmd statusbar click-tile $tile")
            await { it.status is ConnectionStatus.Connected }
        } finally {
            device.executeShellCommand("cmd statusbar remove-tile $tile")
        }
    }
}
