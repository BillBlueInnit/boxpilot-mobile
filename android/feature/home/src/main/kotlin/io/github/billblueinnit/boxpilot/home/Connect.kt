package io.github.billblueinnit.boxpilot.home

import android.Manifest
import android.app.Activity
import android.content.Context
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.rememberActions

/**
 * Connecting, with the permissions it needs asked in order and only on a tap:
 * the system's VPN consent, then once whether notifications may be shown.
 */
@Composable
fun rememberConnect(): () -> Unit {
    val context = LocalContext.current
    val notify = LocalNotify.current
    val actions = rememberActions()

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Either answer connects: the VPN works without a visible notification.
        actions.run { connect() }
    }
    val connect = {
        val prefs = context.getSharedPreferences("permissions", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !prefs.getBoolean("notifications", false)) {
            prefs.edit { putBoolean("notifications", true) }
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            actions.run { connect() }
        }
    }
    val connectNow = rememberUpdatedState(connect)
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) {
            connectNow.value()
        } else {
            notify(context.getString(R.string.status_permission))
        }
    }
    return {
        val intent = VpnService.prepare(context)
        if (intent != null) consent.launch(intent) else connectNow.value()
    }
}
