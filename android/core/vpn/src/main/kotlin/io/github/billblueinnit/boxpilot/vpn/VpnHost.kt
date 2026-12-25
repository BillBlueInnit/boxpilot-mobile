package io.github.billblueinnit.boxpilot.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.billblueinnit.boxpilot.engine.EngineClient
import io.github.billblueinnit.boxpilot.ffi.HostException
import io.github.billblueinnit.boxpilot.ffi.PlatformHost
import io.github.billblueinnit.boxpilot.ffi.StopReason
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

/**
 * Connects the engine to [BoxVpnService]. The engine decides what runs and
 * when; this class only gets the service up and hands configurations over, one
 * at a time.
 *
 * The service lives in the app's own process, so there is one engine and one
 * state, and the foreground service keeps both alive after the UI is gone.
 */
class VpnHost(context: Context) : PlatformHost {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Serialises every start, reload and teardown. */
    private val lock = Mutex()

    /** Completed by the service once it is in the foreground. */
    private var starting: CompletableDeferred<BoxVpnService>? = null

    @Volatile
    private var service: BoxVpnService? = null

    /** Set right after construction: the client needs the host and the reverse. */
    lateinit var client: EngineClient

    /** Built by the app: what a tap on the notification opens. */
    lateinit var openApp: () -> Intent

    val connectivity: ConnectivityManager = app.getSystemService(ConnectivityManager::class.java)
    internal val network = NetworkMonitor(connectivity) { client.setOnline(it) }
    internal val resolver = LocalResolver(network)

    val running: Boolean get() = service?.running == true

    init {
        instance = this
    }

    override fun vpnPermitted(): Boolean = VpnService.prepare(app) == null

    override suspend fun startCore(config: String, revision: ULong) = lock.withLock {
        if (!vpnPermitted()) throw HostException.PermissionRequired()
        val host = service ?: withContext(Dispatchers.Main) {
            val ready = CompletableDeferred<BoxVpnService>()
            starting = ready
            try {
                ContextCompat.startForegroundService(app, Intent(app, BoxVpnService::class.java))
                withTimeoutOrNull(START_TIMEOUT_MS) { ready.await() }
            } catch (e: IllegalStateException) {
                // The system refuses foreground starts from the background.
                throw HostException.Failed(e.message ?: "the VPN service was not allowed to start")
            } finally {
                starting = null
            }
        } ?: throw HostException.Failed("the VPN service did not start")
        withContext(Dispatchers.IO) {
            try {
                host.startCore(config)
            } catch (e: Exception) {
                host.teardown()
                throw HostException.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    override suspend fun stopCore(reason: StopReason) {
        // During a reload the running core keeps carrying traffic until the
        // next configuration replaces it, so nothing leaks around the tunnel.
        if (reason == StopReason.RELOAD) return
        lock.withLock { withContext(Dispatchers.IO) { service?.teardown() } }
    }

    internal fun attached(host: BoxVpnService) {
        service = host
        starting?.complete(host)
    }

    internal fun detached(host: BoxVpnService) {
        if (service === host) service = null
    }

    /** The tunnel ended without the engine asking. */
    internal fun lost(host: BoxVpnService, reason: String) {
        scope.launch {
            lock.withLock { host.teardown() }
            client.call { tunnelLost(reason) }
        }
    }

    /** The system started the VPN: always-on, after a reboot for example. */
    internal fun resumeAlwaysOn(host: BoxVpnService) {
        scope.launch {
            val connecting = client.call { resume(true) }
            if (!connecting) lock.withLock { host.teardown() }
        }
    }

    /** The process is back after it died while connected. */
    internal fun recover() {
        scope.launch {
            val connecting = client.call { resume(false) }
            if (!connecting) RecoveryService.release(app)
        }
    }

    internal fun disconnect() {
        scope.launch { client.call { disconnect() } }
    }

    /** Prepares libbox. Called once, before the engine opens. */
    fun setup() {
        val working = File(app.filesDir, "core").apply { mkdirs() }
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        Libbox.setup(
            SetupOptions().also {
                it.basePath = app.filesDir.path
                it.workingPath = working.path
                it.tempPath = app.cacheDir.path
                it.fixAndroidStack = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                it.logMaxLines = 3000
                it.debug = false
                it.crashReportSource = "BoxPilot"
                it.appVersion = info.longVersionCode.toString()
                it.appMarketingVersion = info.versionName ?: ""
                it.oomKillerEnabled = true
            },
        )
        Libbox.setLocale(Locale.getDefault().toLanguageTag().replace('-', '_'))
        // The first one also corrects a tile left over from an earlier process.
        scope.launch {
            client.overview.filterNotNull().map(TileLook::of).distinctUntilChanged().collect { BoxTileService.refresh(app) }
        }
    }

    companion object {
        private const val START_TIMEOUT_MS = 15_000L

        /** The reason the UI turns into a sentence: revoked, or another VPN took over. */
        const val REVOKED = "vpn_revoked"

        /** Services are created by the system and find the host here. */
        @Volatile
        internal var instance: VpnHost? = null
            private set

        fun coreVersion(): String = Libbox.version()
    }
}
