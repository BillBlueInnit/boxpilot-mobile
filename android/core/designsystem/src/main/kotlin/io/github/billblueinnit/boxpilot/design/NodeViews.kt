package io.github.billblueinnit.boxpilot.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.billblueinnit.boxpilot.ffi.Latency
import io.github.billblueinnit.boxpilot.ffi.NodeInfo
import io.github.billblueinnit.boxpilot.ffi.NodeMetric
import io.github.billblueinnit.boxpilot.ffi.NodeScope

/** "Hysteria 2 · Provider · 12 MB/s": what helps to choose, no more. */
@Composable
fun nodeSummary(node: NodeInfo, metric: NodeMetric?): String = buildList {
    add(protocolName(node.protocol))
    add(if (node.local) text(R.string.nodes_local) else node.source)
    metric?.speed?.let { add(Bytes.speed(it)) }
    addAll(node.labels)
}.joinToString(" · ")

/**
 * The name without a flag that repeats the region badge beside it. A flag that
 * says something else stays: the provider's claim and the measured exit differ.
 */
fun nodeTitle(name: String, region: String?): String {
    if (region == null || region.length != 2) return name
    val flag = region.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
    val rest = name.removePrefix(flag)
    return if (rest.length < name.length) rest.trim().ifEmpty { name } else name
}

val NodeInfo.title: String get() = nodeTitle(name, region?.code)

/** The value a node is judged by: a real request beats the URL test. */
fun NodeMetric?.shownLatency(): Latency = when {
    this == null -> Latency.Unknown
    latency == Latency.Testing || realLatency == Latency.Testing -> Latency.Testing
    realLatency != Latency.Unknown -> realLatency
    else -> latency
}

@Composable
fun NodeRow(
    node: NodeInfo,
    metric: NodeMetric?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = groupShape(0, 1),
    /** Not null while several nodes are being selected. */
    checked: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
) = ListRow(
    title = node.title,
    modifier = modifier,
    shape = shape,
    supporting = nodeSummary(node, metric),
    supportingLines = 1,
    selected = checked ?: selected,
    checked = checked,
    onClick = onClick,
    onLongClick = onLongClick,
    onLongClickLabel = text(R.string.error_details),
    leading = {
        if (checked != null) {
            Checkbox(checked, null)
        } else {
            RegionBadge(node.region?.code, selected = selected)
        }
    },
    trailing = {
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (metric?.speedTesting == true) {
                LatencyLabel(Latency.Testing)
            } else {
                LatencyLabel(metric.shownLatency())
            }
            NodeMarks(node)
        }
    },
)

@Composable
private fun NodeMarks(node: NodeInfo) {
    val icon = when (node.scope) {
        is NodeScope.Dedicated -> R.drawable.ic_lock to R.string.scope_dedicated
        NodeScope.ManualOnly -> R.drawable.ic_touch_app to R.string.scope_manual
        is NodeScope.Groups -> R.drawable.ic_rule to R.string.scope_groups
        NodeScope.Shared -> if (node.favorite) R.drawable.ic_star_filled to R.string.nodes_filter_favorites else return
    }
    Icon(
        painterResource(icon.first),
        text(icon.second),
        Modifier.size(16.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Chooses one node. The caller supplies the search, which runs in the engine like everywhere else. */
@Composable
fun NodePickerSheet(
    title: String,
    nodes: List<NodeInfo>,
    metrics: Map<String, NodeMetric>,
    selected: Set<String>,
    search: suspend (String) -> List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    unavailable: (NodeInfo) -> Boolean = { false },
    header: (@Composable () -> Unit)? = null,
) = Sheet(onDismiss, title, scrolls = false) {
    var query by rememberSaveable { mutableStateOf("") }
    val byKey = remember(nodes) { nodes.associateBy { it.key } }
    val keys by produceState(nodes.map { it.key }, query, nodes) { value = search(query) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
        SearchField(query, { query = it }, text(R.string.nodes_search))
        if (query.isBlank()) header?.invoke()
        if (keys.isEmpty()) {
            Text(
                text(R.string.nodes_no_match),
                Modifier
                    .fillMaxWidth()
                    .padding(Space.xl),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        LazyColumn(
            Modifier.heightIn(max = 480.dp),
            verticalArrangement = Arrangement.spacedBy(GroupGap),
            contentPadding = PaddingValues(bottom = Space.lg),
        ) {
            itemsIndexed(keys, key = { _, key -> key }) { index, key ->
                val node = byKey[key] ?: return@itemsIndexed
                val blocked = unavailable(node)
                ListRow(
                    title = node.title,
                    shape = groupShape(index, keys.size),
                    supporting = nodeSummary(node, metrics[key]),
                    supportingLines = 1,
                    selected = key in selected,
                    enabled = !blocked,
                    onClick = { onPick(key) },
                    leading = { RegionBadge(node.region?.code, selected = key in selected) },
                    trailing = {
                        if (blocked) {
                            Icon(painterResource(R.drawable.ic_lock), text(R.string.scope_dedicated), Modifier.size(18.dp))
                        } else {
                            LatencyLabel(metrics[key].shownLatency())
                        }
                    },
                )
            }
        }
    }
}
