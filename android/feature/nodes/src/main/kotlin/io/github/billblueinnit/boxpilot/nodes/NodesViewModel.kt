package io.github.billblueinnit.boxpilot.nodes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.billblueinnit.boxpilot.engine.EngineClient
import io.github.billblueinnit.boxpilot.ffi.Latency
import io.github.billblueinnit.boxpilot.ffi.NodeFacets
import io.github.billblueinnit.boxpilot.ffi.NodeMetric
import io.github.billblueinnit.boxpilot.ffi.NodeQuery
import io.github.billblueinnit.boxpilot.ffi.NodeSort
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Filters beyond the search text, or `null` limits where there is none. */
data class NodeFilter(
    val regions: Set<String> = emptySet(),
    val sources: Set<String> = emptySet(),
    val protocols: Set<String> = emptySet(),
    val labels: Set<String> = emptySet(),
    val favorites: Boolean = false,
    val reachable: Boolean = false,
    val maxLatency: UInt? = null,
    val minSpeed: ULong? = null,
) {
    val count: Int
        get() = regions.size + sources.size + protocols.size + labels.size +
            listOf(favorites, reachable, maxLatency != null, minSpeed != null).count { it }

    /** Whether results depend on measurements, not only on the nodes. */
    val measured: Boolean get() = reachable || maxLatency != null || minSpeed != null
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class NodesViewModel(private val engine: EngineClient) : ViewModel() {
    val query = MutableStateFlow("")
    val filter = MutableStateFlow(NodeFilter())
    val sort = MutableStateFlow(NodeSort.SOURCE)

    /** Keys being selected; `null` outside multi-select. */
    val selection = MutableStateFlow<Set<String>?>(null)

    /**
     * Grows when a round of tests ended. The order follows results only then:
     * rows that jump while numbers arrive cannot be tapped.
     */
    private val settled = engine.metrics
        .map { metrics -> metrics.values.none(NodeMetric::testing) to metrics }
        .debounce(300)
        .map { (quiet, metrics) -> if (quiet) metrics.hashCode() else null }
        .filterNotNull()
        .distinctUntilChanged()
        .onStart { emit(0) }

    private data class Request(val text: String, val filter: NodeFilter, val sort: NodeSort)

    /** Matching node keys in order; `null` until the first answer. */
    val keys: StateFlow<List<String>?> = combine(
        combine(query.debounce { if (it.isEmpty()) 0 else 120 }, filter, sort, ::Request),
        engine.catalog.filterNotNull(),
        settled,
    ) { request, _, _ -> request }
        .mapLatest { (text, filter, sort) ->
            engine.call {
                queryNodes(
                    NodeQuery(
                        text = text,
                        regions = filter.regions.toList(),
                        sources = filter.sources.toList(),
                        protocols = filter.protocols.toList(),
                        labels = filter.labels.toList(),
                        favorites = filter.favorites,
                        reachable = filter.reachable,
                        maxLatencyMs = filter.maxLatency,
                        minSpeed = filter.minSpeed,
                        sort = sort,
                    ),
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val facets: StateFlow<NodeFacets> = engine.catalog
        .filterNotNull()
        .mapLatest { engine.call { nodeFacets() } }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            NodeFacets(emptyList(), emptyList(), emptyList(), emptyList()),
        )

    fun toggle(key: String) = selection.update { current ->
        when {
            current == null -> setOf(key)
            key in current -> (current - key).ifEmpty { null }
            else -> current + key
        }
    }
}

val NodeMetric.testing: Boolean
    get() = latency == Latency.Testing || realLatency == Latency.Testing || speedTesting
