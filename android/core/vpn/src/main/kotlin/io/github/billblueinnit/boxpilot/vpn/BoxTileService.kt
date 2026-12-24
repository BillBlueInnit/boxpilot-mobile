package io.github.billblueinnit.boxpilot.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** Quick Settings tile: connect and disconnect without opening the app. */
class BoxTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    /** An active tile is only told to listen on request, so a new one has to ask. */
    override fun onTileAdded() = refresh(this)

    override fun onStartListening() {
        val client = VpnHost.instance?.client ?: return
        watcher = scope.launch {
            client.overview.filterNotNull().collect { overview ->
                qsTile?.apply {
                    state = when (overview.status) {
                        is ConnectionStatus.Connected -> Tile.STATE_ACTIVE
                        ConnectionStatus.Connecting, ConnectionStatus.Disconnecting -> Tile.STATE_UNAVAILABLE
                        else -> Tile.STATE_INACTIVE
                    }
                    subtitle = overview.exit.name.takeIf { overview.status is ConnectionStatus.Connected }
                    updateTile()
                }
            }
        }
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
        if (!host.running && !host.vpnPermitted()) {
            // The system's consent dialog needs an activity.
            open(host.openApp())
            return
        }
        scope.launch {
            val refused = host.client.call {
                if (host.running) {
                    disconnect()
                    false
                } else {
                    runCatching { connect() }.isFailure
                }
            }
            // No nodes yet, for example: the app says what is missing.
            if (refused) open(host.openApp())
        }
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
        fun refresh(context: Context) {
            quietly { requestListeningState(context, ComponentName(context, BoxTileService::class.java)) }
        }
    }
}
