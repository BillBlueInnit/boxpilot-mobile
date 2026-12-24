package io.github.billblueinnit.boxpilot

import android.app.Application
import android.content.Intent
import io.github.billblueinnit.boxpilot.engine.EngineClient
import io.github.billblueinnit.boxpilot.settings.AppearanceStore
import io.github.billblueinnit.boxpilot.vpn.VpnHost
import java.io.File

/**
 * Owns what lives as long as the process: the engine, the VPN host and the
 * appearance. The system also starts this process for the tile or an always-on
 * VPN, without any activity, so nothing here may assume a UI.
 */
class BoxPilotApp : Application() {
    lateinit var engine: EngineClient
        private set
    lateinit var appearance: AppearanceStore
        private set

    override fun onCreate() {
        super.onCreate()
        appearance = AppearanceStore(this)
        val host = VpnHost(this)
        engine = EngineClient(File(filesDir, "BoxPilot"), VpnHost::coreVersion, host)
        host.client = engine
        host.openApp = { Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP) }
        host.setup()
        engine.start()
    }
}
