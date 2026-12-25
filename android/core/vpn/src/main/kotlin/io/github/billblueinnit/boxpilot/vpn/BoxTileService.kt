package io.github.billblueinnit.boxpilot.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.StringRes
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import io.github.billblueinnit.boxpilot.ffi.Overview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What the tile shows. On and off follow what the user asked for, so it turns
 * over at the tap. The system's third state, "unavailable", is never used: it
 * greys the tile out and swallows the next tap.
 */
internal data class TileLook(val on: Boolean, @param:StringRes val note: Int? = null, val node: String? = null) {
    companion object {
        /** No [overview] yet means the process has just started, so nothing is connected. */
        fun of(overview: Overview?) = when (overview?.status) {
            is ConnectionStatus.Connected -> TileLook(true, node = overview.exit.name)
            ConnectionStatus.Connecting -> TileLook(true, R.string.status_connecting)
            ConnectionStatus.Disconnecting -> TileLook(false, R.string.status_disconnecting)
            is ConnectionStatus.Failed -> TileLook(false, R.string.status_failed)
            ConnectionStatus.Disconnected, null -> TileLook(false)
        }
    }
}

/**
 * Quick Settings tile: connect and disconnect without opening the app.
 *
 * It is an active tile, which costs nothing while nobody looks. The price: the
 * system stops listening after every single update and keeps showing that one.
 * So [VpnHost] calls [refresh] for every change of [TileLook]; missing one
 * leaves the tile wrong until the next.
 */
class BoxTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    /** Whether the tile showed "on", and until when, before its last change. */
    private var before = false to 0L

    override fun onTileAdded() = refresh(this)

    override fun onStartListening() {
        val client = VpnHost.instance?.client ?: return
        watcher?.cancel()
        // The first value comes at once. Without an answer the system would
        // show the tile as unavailable.
        watcher = scope.launch {
            client.overview.map(TileLook::of).distinctUntilChanged().collect(::show)
        }
    }

    private fun show(look: TileLook) {
        val tile = qsTile ?: return
        val wasOn = tile.state == Tile.STATE_ACTIVE
        if (wasOn != look.on) before = wasOn to SystemClock.uptimeMillis()
        tile.state = if (look.on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        // Without a subtitle the system writes "On" or "Off".
        tile.subtitle = look.note?.let(::getString) ?: look.node
        tile.updateTile()
    }

    override fun onStopListening() {
        watcher?.cancel()
        watcher = null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        val host = VpnHost.instance ?: return
        if (seenOn()) {
            scope.launch {
                host.client.call { disconnect() }
                refresh(this@BoxTileService)
            }
            return
        }
        // The system's consent dialog needs an activity, and so does an engine
        // that could not open: the app says why.
        if (!host.vpnPermitted() || host.client.openFailure.value != null) {
            open(host.openApp())
            return
        }
        scope.launch {
            // No nodes yet, for example: the app says what is missing.
            if (host.client.call { runCatching { connect() }.isFailure }) open(host.openApp())
        }
    }

    /**
     * What the user tapped on. The tile keeps its look when the app is stopped,
     * and the system lets it correct itself right before it passes the tap on:
     * a tap on a stale "on" has to turn it off, not connect.
     */
    private fun seenOn(): Boolean {
        val (wasOn, until) = before
        return if (SystemClock.uptimeMillis() - until < 300) wasOn else qsTile?.state == Tile.STATE_ACTIVE
    }

    @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
    private fun open(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Asks the system to let the tile show the present state. Does nothing without a tile. */
        fun refresh(context: Context) {
            quietly { requestListeningState(context, ComponentName(context, BoxTileService::class.java)) }
        }
    }
}
