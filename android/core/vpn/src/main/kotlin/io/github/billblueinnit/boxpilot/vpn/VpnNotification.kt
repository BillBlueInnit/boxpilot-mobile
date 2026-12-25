package io.github.billblueinnit.boxpilot.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import io.github.billblueinnit.boxpilot.ffi.Overview
import io.github.billblueinnit.boxpilot.ffi.ProxyMode

/** The notification that keeps the VPN in the foreground. */
internal object VpnNotification {
    const val ACTION_DISCONNECT = "io.github.billblueinnit.boxpilot.DISCONNECT"
    private const val CHANNEL = "vpn"
    private const val ID = 1

    /** What it says. Compared before updating, so equal content costs nothing. */
    data class Content(@param:StringRes val title: Int, val node: String?, val mode: ProxyMode) {
        companion object {
            fun of(overview: Overview) = Content(
                title = when (overview.status) {
                    is ConnectionStatus.Connected -> R.string.status_connected
                    ConnectionStatus.Disconnecting -> R.string.status_disconnecting
                    else -> R.string.status_connecting
                },
                node = overview.exit.name,
                mode = overview.mode,
            )
        }
    }

    /** Puts the service in the foreground. False when the system refuses. */
    fun show(service: Service, overview: Overview?): Boolean {
        val manager = service.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                service.getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) },
        )
        val content = overview?.let(Content::of) ?: Content(R.string.status_connecting, null, ProxyMode.RULE)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
        } else {
            0
        }
        return runCatching {
            ServiceCompat.startForeground(service, ID, build(service, content), type)
        }.isSuccess
    }

    fun update(service: Service, content: Content) {
        service.getSystemService(NotificationManager::class.java).notify(ID, build(service, content))
    }

    private fun build(context: Context, content: Content): Notification {
        val open = PendingIntent.getActivity(
            context,
            0,
            VpnHost.instance?.openApp?.invoke() ?: Intent(),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnect = PendingIntent.getService(
            context,
            1,
            Intent(context, BoxVpnService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val mode = context.getString(
            when (content.mode) {
                ProxyMode.RULE -> R.string.mode_rule
                ProxyMode.GLOBAL -> R.string.mode_global
                ProxyMode.DIRECT -> R.string.mode_direct
            },
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(io.github.billblueinnit.boxpilot.vpn.R.drawable.ic_stat_boxpilot)
            .setContentTitle(context.getString(content.title))
            .setContentText(listOfNotNull(content.node, mode).joinToString(" · "))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, context.getString(R.string.action_disconnect), disconnect)
            .build()
    }
}
