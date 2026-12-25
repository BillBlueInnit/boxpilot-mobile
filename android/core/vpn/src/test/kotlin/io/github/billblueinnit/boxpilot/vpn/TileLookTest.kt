package io.github.billblueinnit.boxpilot.vpn

import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import io.github.billblueinnit.boxpilot.ffi.CurrentExit
import io.github.billblueinnit.boxpilot.ffi.Latency
import io.github.billblueinnit.boxpilot.ffi.Overview
import io.github.billblueinnit.boxpilot.ffi.ProxyMode
import io.github.billblueinnit.boxpilot.ffi.Strategy
import org.junit.Assert.assertEquals
import org.junit.Test

class TileLookTest {
    private fun look(status: ConnectionStatus) = TileLook.of(
        Overview(
            status = status,
            applying = false,
            mode = ProxyMode.RULE,
            exit = CurrentExit(automatic = true, nodeKey = null, name = "Node", protocol = null, region = null, latency = Latency.Unknown),
            strategy = Strategy.entries.first(),
            regionFilter = "",
            profile = null,
            nodeCount = 1u,
            subscriptionCount = 1u,
            coreVersion = "",
            recovery = emptyList(),
        ),
    )

    @Test
    fun `the tile turns over at the tap, not when the tunnel is ready`() {
        assertEquals(TileLook(true, R.string.status_connecting), look(ConnectionStatus.Connecting))
        assertEquals(TileLook(true, node = "Node"), look(ConnectionStatus.Connected(0)))
        assertEquals(TileLook(false, R.string.status_disconnecting), look(ConnectionStatus.Disconnecting))
        assertEquals(TileLook(false), look(ConnectionStatus.Disconnected))
        assertEquals(TileLook(false, R.string.status_failed), look(ConnectionStatus.Failed("x")))
    }

    @Test
    fun `a process that has just started has no tunnel`() = assertEquals(TileLook(false), TileLook.of(null))
}
