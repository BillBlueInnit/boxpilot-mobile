package io.github.billblueinnit.boxpilot.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Reconnects after an app update, if the VPN was on. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // The package this came from, if the app downloaded it.
        File(context.cacheDir, "updates").deleteRecursively()
        val host = VpnHost.instance ?: return
        if (!host.vpnPermitted()) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            // The system gives a receiver about ten seconds.
            withTimeoutOrNull(8_000) { host.client.call { resume(alwaysOn = false) } }
            pending.finish()
        }
    }
}
