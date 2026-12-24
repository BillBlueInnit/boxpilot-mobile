package io.github.billblueinnit.boxpilot.vpn

import android.app.Service
import android.content.Context
import android.content.Intent

/**
 * Brings the tunnel back after the process died while connected.
 *
 * A sticky [BoxVpnService] cannot do this. Its interface goes down with the
 * process, so the system unbinds the VPN service, finds it gone and drops the
 * restart it owed it (seen on API 36). The phone would continue without the VPN
 * and without a word. Nothing binds this service, so its restart is kept.
 */
class RecoveryService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Only the system starts it without an intent.
        if (intent == null) VpnHost.instance?.recover() ?: stopSelf()
        return START_STICKY
    }

    companion object {
        fun watch(context: Context) = quietly { context.startService(Intent(context, RecoveryService::class.java)) }

        fun release(context: Context) = quietly { context.stopService(Intent(context, RecoveryService::class.java)) }
    }
}
