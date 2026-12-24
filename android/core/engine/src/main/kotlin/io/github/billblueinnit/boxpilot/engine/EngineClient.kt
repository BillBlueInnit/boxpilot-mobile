package io.github.billblueinnit.boxpilot.engine

import io.github.billblueinnit.boxpilot.ffi.BoxPilot
import io.github.billblueinnit.boxpilot.ffi.Capabilities
import io.github.billblueinnit.boxpilot.ffi.Change
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.EngineListener
import io.github.billblueinnit.boxpilot.ffi.EngineSettings
import io.github.billblueinnit.boxpilot.ffi.GroupInfo
import io.github.billblueinnit.boxpilot.ffi.NodeCatalog
import io.github.billblueinnit.boxpilot.ffi.NodeMetric
import io.github.billblueinnit.boxpilot.ffi.Notice
import io.github.billblueinnit.boxpilot.ffi.OpenOptions
import io.github.billblueinnit.boxpilot.ffi.Overview
import io.github.billblueinnit.boxpilot.ffi.Platform
import io.github.billblueinnit.boxpilot.ffi.PlatformHost
import io.github.billblueinnit.boxpilot.ffi.ResetScope
import io.github.billblueinnit.boxpilot.ffi.RoutingOverview
import io.github.billblueinnit.boxpilot.ffi.SubscriptionInfo
import io.github.billblueinnit.boxpilot.ffi.TrafficSample
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Traffic of the current connection, one sample a second, oldest first. */
data class Traffic(
    val samples: PersistentList<TrafficSample> = persistentListOf(),
    val upTotal: ULong = 0uL,
    val downTotal: ULong = 0uL,
) {
    val up: ULong get() = samples.lastOrNull()?.up ?: 0uL
    val down: ULong get() = samples.lastOrNull()?.down ?: 0uL
}

/**
 * The process-wide owner of the Rust engine. The engine holds the state; this
 * class mirrors it into flows the UI collects, reading a snapshot only when the
 * engine says it changed. Nothing here decides anything about the network.
 */
class EngineClient(
    private val dataDir: File,
    private val coreVersion: () -> String,
    private val host: PlatformHost,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val engine = MutableStateFlow<BoxPilot?>(null)
    private val lifecycle = Mutex()

    @Volatile
    private var visible = false

    /** One mirrored value. Bursts of changes collapse into the last read. */
    private inner class Mirror<T>(initial: T, private val read: BoxPilot.(T) -> T) {
        private val signal = Channel<Unit>(Channel.CONFLATED)
        private val value = MutableStateFlow(initial)
        val flow: StateFlow<T> = value.asStateFlow()

        init {
            scope.launch {
                for (change in signal) {
                    val current = engine.value ?: continue
                    value.value = current.read(value.value)
                }
            }
        }

        fun refresh() {
            signal.trySend(Unit)
        }
    }

    private class Metrics(
        val revision: ULong = 0uL,
        val byKey: PersistentMap<String, NodeMetric> = persistentMapOf(),
    )

    private val overviewMirror = Mirror<Overview?>(null) { overview() }
    private val settingsMirror = Mirror<EngineSettings?>(null) { settings() }
    private val catalogMirror = Mirror<NodeCatalog?>(null) { nodeCatalog() }
    private val groupsMirror = Mirror<List<GroupInfo>>(emptyList()) { groups() }
    private val subscriptionsMirror = Mirror<List<SubscriptionInfo>?>(null) { subscriptions() }
    private val routingMirror = Mirror<RoutingOverview?>(null) { routing() }
    private val metricsMirror = Mirror(Metrics()) { old ->
        val delta = nodeMetrics(old.revision)
        val base = if (delta.full) persistentMapOf() else old.byKey
        Metrics(delta.revision, base.puttingAll(delta.changed.associateBy { it.key }))
    }

    /** `null` until the engine opened. */
    val overview: StateFlow<Overview?> = overviewMirror.flow
    val settings: StateFlow<EngineSettings?> = settingsMirror.flow
    val catalog: StateFlow<NodeCatalog?> = catalogMirror.flow
    val groups: StateFlow<List<GroupInfo>> = groupsMirror.flow
    val subscriptions: StateFlow<List<SubscriptionInfo>?> = subscriptionsMirror.flow
    val routing: StateFlow<RoutingOverview?> = routingMirror.flow

    private val metricsState = MutableStateFlow<PersistentMap<String, NodeMetric>>(persistentMapOf())
    val metrics: StateFlow<PersistentMap<String, NodeMetric>> = metricsState.asStateFlow()

    private val trafficState = MutableStateFlow(Traffic())
    val traffic: StateFlow<Traffic> = trafficState.asStateFlow()

    /**
     * Grows with every change to rules, rule-sets or text rules. Pages that read
     * those lists follow this: [routing] stays equal when only a detail changed.
     */
    private val routingTick = MutableStateFlow(0)
    val routingRevision: StateFlow<Int> = routingTick.asStateFlow()

    /** Grows whenever the log changed; the log page reads the lines it shows. */
    private val logTick = MutableStateFlow(0)
    val logRevision: StateFlow<Int> = logTick.asStateFlow()

    private val noticeFlow = MutableSharedFlow<Notice>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val notices: SharedFlow<Notice> = noticeFlow.asSharedFlow()

    private val onlineState = MutableStateFlow(true)

    /** Whether a network is there for the tunnel to use; only watched while it is up. */
    val online: StateFlow<Boolean> = onlineState.asStateFlow()

    private val failure = MutableStateFlow<String?>(null)

    /** Why the engine could not open, if it could not (no space, damaged storage). */
    val openFailure: StateFlow<String?> = failure.asStateFlow()

    init {
        scope.launch { metricsMirror.flow.collect { metricsState.value = it.byKey } }
    }

    private val listener = object : EngineListener {
        override fun onChanges(changes: List<Change>) {
            for (change in changes) {
                when (change) {
                    Change.STATUS -> overviewMirror.refresh()
                    Change.SETTINGS -> settingsMirror.refresh()
                    Change.SUBSCRIPTIONS -> subscriptionsMirror.refresh()
                    Change.NODES -> catalogMirror.refresh()
                    Change.GROUPS -> groupsMirror.refresh()
                    Change.METRICS -> {
                        metricsMirror.refresh()
                        // Regions belong to the catalog but are measured.
                        catalogMirror.refresh()
                    }
                    Change.ROUTING -> {
                        routingMirror.refresh()
                        routingTick.update { it + 1 }
                    }
                    Change.LOGS -> logTick.update { it + 1 }
                }
            }
        }

        override fun onTraffic(sample: TrafficSample, upTotal: ULong, downTotal: ULong) {
            trafficState.update { old ->
                val samples = if (old.samples.size >= HISTORY) old.samples.removingAt(0) else old.samples
                Traffic(samples.adding(sample), upTotal, downTotal)
            }
        }

        override fun onNotice(notice: Notice) {
            noticeFlow.tryEmit(notice)
        }
    }

    fun start() {
        scope.launch { lifecycle.withLock { openLocked() } }
    }

    private suspend fun openLocked() {
        if (engine.value != null) return
        withContext(Dispatchers.IO) {
            try {
                failure.value = null
                val opened = BoxPilot.open(
                    OpenOptions(dataDir.path, coreVersion(), Platform.ANDROID),
                    host,
                    listener,
                )
                opened.setVisible(visible)
                engine.value = opened
                Change.entries.forEach { listener.onChanges(listOf(it)) }
            } catch (e: EngineException) {
                failure.value = e.describe()
            }
        }
    }

    /**
     * Closes the engine and opens it again on the files as they are then: after
     * a reset, or with a staged restore.
     */
    suspend fun reopen(before: BoxPilot.() -> Unit = {}) = lifecycle.withLock {
        withContext(Dispatchers.IO) {
            engine.value?.let {
                it.before()
                engine.value = null
                it.shutdown()
                it.destroy()
            }
        }
        trafficState.value = Traffic()
        openLocked()
    }

    suspend fun reset(scope: ResetScope) = reopen { reset(scope) }

    /** Runs a call off the main thread, once the engine is open. */
    suspend fun <T> call(block: suspend BoxPilot.() -> T): T {
        val current = engine.filterNotNull().first()
        return withContext(Dispatchers.IO) { current.block() }
    }

    /** The open engine, for callers that cannot wait (tile, service). */
    fun peek(): BoxPilot? = engine.value

    /** The UI came on screen or left it; measurements stop while it is away. */
    fun setVisible(value: Boolean) {
        visible = value
        scope.launch(Dispatchers.IO) {
            val current = engine.value ?: return@launch
            current.setVisible(value)
            if (value) {
                val history = current.traffic()
                trafficState.value =
                    Traffic(history.samples.takeLast(HISTORY).toPersistentList(), history.upTotal, history.downTotal)
            }
        }
    }

    /** Reported by the VPN service, which follows the network underneath. */
    fun setOnline(value: Boolean) {
        onlineState.value = value
    }

    suspend fun capabilities(): Capabilities = call { capabilities() }

    companion object {
        /** Samples kept for the chart. */
        const val HISTORY = 60
    }
}

/** The engine's own words, for failures the UI has no sentence for. */
fun EngineException.describe(): String = when (this) {
    is EngineException.Failed -> detail
    is EngineException.Storage -> detail
    is EngineException.NoNodes -> detail
    else -> javaClass.simpleName
}
