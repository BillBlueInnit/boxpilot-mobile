package io.github.billblueinnit.boxpilot.nodes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.Bytes
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.InputDialog
import io.github.billblueinnit.boxpilot.design.LatencyLabel
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RadioRow
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.RowValue
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.protocolName
import io.github.billblueinnit.boxpilot.design.regionName
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.Facet
import io.github.billblueinnit.boxpilot.ffi.GroupRef
import io.github.billblueinnit.boxpilot.ffi.Latency
import io.github.billblueinnit.boxpilot.ffi.NodeInfo
import io.github.billblueinnit.boxpilot.ffi.NodeMetric
import io.github.billblueinnit.boxpilot.ffi.NodeScope
import io.github.billblueinnit.boxpilot.ffi.RegionOrigin

@Composable
fun NodeSheet(node: NodeInfo, metric: NodeMetric?, onMultiSelect: () -> Unit, onDismiss: () -> Unit) =
    Sheet(onDismiss, node.name) { NodeDetail(node, metric, onMultiSelect, onDismiss) }

/** Everything about one node that the list leaves out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NodeDetail(node: NodeInfo, metric: NodeMetric?, onMultiSelect: () -> Unit, onDismiss: () -> Unit) {
    val actions = rememberActions()
    val share = rememberShare()
    var scoping by retain { mutableStateOf(false) }
    var labelling by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var qr by remember { mutableStateOf(false) }
    val keys = listOf(node.key)
    val dedicated = node.scope is NodeScope.Dedicated

    val server = "${node.server}:${node.port}"
    val labels = object {
        val region = text(R.string.node_region)
        val protocol = text(R.string.node_protocol)
        val source = text(R.string.node_source)
        val server = text(R.string.node_server)
        val latency = text(R.string.node_latency)
        val real = text(R.string.node_real_latency)
        val speed = text(R.string.node_speed)
        val scope = text(R.string.node_scope)
        val labels = text(R.string.nodes_labels)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Button({ actions.run(onDismiss) { selectNode(node.key) } }, enabled = !dedicated) {
                Text(text(R.string.nodes_use))
            }
            OutlinedButton({ actions.run { testLatency(keys); testRealLatency(keys) } }) {
                Text(text(R.string.nodes_test_latency))
            }
            OutlinedButton({ actions.run { testSpeed(keys) } }) { Text(text(R.string.nodes_test_speed)) }
        }
        Group {
            node.region?.let { region ->
                row {
                    ListRow(
                        labels.region,
                        shape = it,
                        supporting = when (region.origin) {
                            RegionOrigin.NAME -> text(R.string.node_region_name)
                            RegionOrigin.SERVER_ADDRESS -> text(R.string.node_region_server)
                            RegionOrigin.MEASURED_EXIT -> text(R.string.node_region_exit, region.ip.orEmpty())
                        },
                        trailing = { RowValue(regionName(region.code)) },
                    )
                }
            }
            row { ListRow(labels.protocol, shape = it, trailing = { RowValue(protocolName(node.protocol)) }) }
            row {
                ListRow(labels.source, shape = it, trailing = {
                    RowValue(if (node.local) text(R.string.nodes_local) else node.source)
                })
            }
            row { ListRow(labels.server, shape = it, supporting = server) }
            if (metric != null && metric.latency != Latency.Unknown) {
                row { ListRow(labels.latency, shape = it, trailing = { LatencyLabel(metric.latency) }) }
            }
            if (metric != null && metric.realLatency != Latency.Unknown) {
                row { ListRow(labels.real, shape = it, trailing = { LatencyLabel(metric.realLatency) }) }
            }
            metric?.speed?.let { speed ->
                row { ListRow(labels.speed, shape = it, trailing = { RowValue(Bytes.speed(speed)) }) }
            }
        }
        Group {
            row {
                ListRow(
                    labels.scope,
                    shape = it,
                    supporting = scopeText(node.scope),
                    onClick = { scoping = true },
                    enabled = !dedicated,
                    leading = { RowIcon(R.drawable.ic_rule) },
                )
            }
            row {
                ListRow(
                    labels.labels,
                    shape = it,
                    supporting = node.labels.joinToString(" · ").ifEmpty { text(R.string.label_none) },
                    onClick = { labelling = true },
                    leading = { RowIcon(R.drawable.ic_label) },
                )
            }
        }
        Group {
            row {
                ListRow(
                    text(if (node.favorite) R.string.nodes_favorite_remove else R.string.nodes_favorite_add),
                    shape = it,
                    onClick = { actions.run { setFavorite(keys, !node.favorite) } },
                    leading = { RowIcon(if (node.favorite) R.drawable.ic_star_filled else R.drawable.ic_star) },
                )
            }
            row {
                ListRow(
                    text(R.string.nodes_share_qr),
                    shape = it,
                    onClick = { qr = true },
                    leading = { RowIcon(R.drawable.ic_qr_code_2) },
                )
            }
            row {
                ListRow(
                    text(R.string.action_share),
                    shape = it,
                    supporting = text(R.string.nodes_share_warning),
                    onClick = { share(keys) },
                    leading = { RowIcon(R.drawable.ic_share) },
                )
            }
            row {
                ListRow(
                    text(R.string.nodes_multi_select),
                    shape = it,
                    onClick = {
                        onDismiss()
                        onMultiSelect()
                    },
                    leading = { RowIcon(R.drawable.ic_select_all) },
                )
            }
            if (node.local) {
                row {
                    ListRow(
                        text(R.string.action_delete),
                        shape = it,
                        onClick = { deleting = true },
                        leading = { RowIcon(R.drawable.ic_delete, MaterialTheme.colorScheme.error) },
                    )
                }
            }
        }
    }
    if (scoping) ScopeSheet(keys, node.scope) { scoping = false }
    if (labelling) LabelSheet(listOf(node)) { labelling = false }
    if (qr) QrDialog(node) { qr = false }
    if (deleting) {
        ConfirmDialog(
            text(R.string.nodes_delete_local),
            text(R.string.action_delete),
            { actions.run(onDismiss) { removeNodes(keys) } },
            { deleting = false },
            destructive = true,
        )
    }
}

@Composable
internal fun scopeText(scope: NodeScope): String = when (scope) {
    NodeScope.Shared -> text(R.string.scope_shared)
    NodeScope.ManualOnly -> text(R.string.scope_manual)
    is NodeScope.Groups -> text(R.string.scope_groups)
    is NodeScope.Dedicated -> text(R.string.scope_dedicated_desc, scope.rule)
}

private enum class ScopeKind { SHARED, MANUAL, GROUPS }

/** Which automatic groups may pick these nodes. */
@Composable
fun ScopeSheet(keys: List<String>, current: NodeScope, onDismiss: () -> Unit) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val groups by produceState(emptyList<GroupRef>()) { value = engine.call { automaticGroups() } }
    var kind by rememberSaveable {
        mutableStateOf(
            when (current) {
                NodeScope.ManualOnly -> ScopeKind.MANUAL
                is NodeScope.Groups -> ScopeKind.GROUPS
                else -> ScopeKind.SHARED
            },
        )
    }
    var chosen by retain { mutableStateOf((current as? NodeScope.Groups)?.keys.orEmpty().toSet()) }
    val main = text(R.string.scope_main_group)
    Sheet(onDismiss, text(R.string.node_scope)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Group {
                row { shape ->
                    RadioRow(
                        text(R.string.scope_shared),
                        kind == ScopeKind.SHARED,
                        { kind = ScopeKind.SHARED },
                        shape = shape,
                        supporting = text(R.string.scope_shared_desc),
                    )
                }
                row { shape ->
                    RadioRow(
                        text(R.string.scope_manual),
                        kind == ScopeKind.MANUAL,
                        { kind = ScopeKind.MANUAL },
                        shape = shape,
                        supporting = text(R.string.scope_manual_desc),
                    )
                }
                row { shape ->
                    RadioRow(
                        text(R.string.scope_groups),
                        kind == ScopeKind.GROUPS,
                        { kind = ScopeKind.GROUPS },
                        shape = shape,
                        supporting = text(R.string.scope_groups_desc),
                    )
                }
            }
            if (kind == ScopeKind.GROUPS) {
                Group {
                    for (group in groups) {
                        row { shape ->
                            val on = group.key in chosen
                            ListRow(
                                group.name.ifEmpty { main },
                                shape = shape,
                                selected = on,
                                checked = on,
                                onClick = { chosen = if (on) chosen - group.key else chosen + group.key },
                                leading = { Checkbox(on, null) },
                            )
                        }
                    }
                }
            }
            Button(
                {
                    val scope = when (kind) {
                        ScopeKind.SHARED -> NodeScope.Shared
                        ScopeKind.MANUAL -> NodeScope.ManualOnly
                        ScopeKind.GROUPS -> NodeScope.Groups(chosen.toList())
                    }
                    actions.run(onDismiss) { setNodeScope(keys, scope) }
                },
                Modifier.fillMaxWidth(),
                enabled = kind != ScopeKind.GROUPS || chosen.isNotEmpty(),
            ) { Text(text(R.string.action_apply)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabelSheet(nodes: List<NodeInfo>, onDismiss: () -> Unit) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val known = remember(catalog) { catalog?.nodes.orEmpty().flatMap { it.labels }.distinct().sorted() }
    // The sheet stays open while labels change, so it reads the live nodes.
    val keys = nodes.map { it.key }
    val live = catalog?.nodes.orEmpty().filter { it.key in keys }
    var adding by remember { mutableStateOf(false) }
    Sheet(onDismiss, text(R.string.nodes_labels)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            for (label in known) {
                val on = live.isNotEmpty() && live.all { label in it.labels }
                FilterChip(
                    on,
                    { actions.run { setLabel(keys, label, !on) } },
                    { Text(label) },
                    leadingIcon = if (on) ({ Icon(painterResource(R.drawable.ic_check), null) }) else null,
                )
            }
            FilterChip(
                false,
                { adding = true },
                { Text(text(R.string.nodes_label_new)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_add), null) },
            )
        }
    }
    if (adding) {
        val context = androidx.compose.ui.platform.LocalContext.current
        InputDialog(text(R.string.nodes_label_new), "", { adding = false }, save = { label ->
            runCatching { engine.call { setLabel(keys, label, true) } }.exceptionOrNull()?.let(context::describe)
        })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(model: NodesViewModel, onDismiss: () -> Unit) {
    val filter by model.filter.collectAsStateWithLifecycle()
    val facets by model.facets.collectAsStateWithLifecycle()
    val keys by model.keys.collectAsStateWithLifecycle()

    @Composable
    fun chips(title: Int, items: List<Facet>, chosen: Set<String>, name: (String) -> String, apply: (Set<String>) -> Unit) {
        if (items.size < 2 && chosen.isEmpty()) return
        Column {
            Text(text(title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                for (item in items) {
                    val on = item.value in chosen
                    FilterChip(
                        on,
                        { apply(if (on) chosen - item.value else chosen + item.value) },
                        { Text("${name(item.value)}  ${item.count}") },
                    )
                }
            }
        }
    }

    Sheet(onDismiss, text(R.string.nodes_filter)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                FilterChip(
                    filter.favorites,
                    { model.filter.value = filter.copy(favorites = !filter.favorites) },
                    { Text(text(R.string.nodes_filter_favorites)) },
                )
                FilterChip(
                    filter.reachable,
                    { model.filter.value = filter.copy(reachable = !filter.reachable) },
                    { Text(text(R.string.nodes_filter_reachable)) },
                )
            }
            chips(R.string.nodes_filter_region, facets.regions, filter.regions, ::regionName) {
                model.filter.value = filter.copy(regions = it)
            }
            chips(R.string.nodes_filter_source, facets.sources, filter.sources, { it }) {
                model.filter.value = filter.copy(sources = it)
            }
            chips(R.string.nodes_filter_protocol, facets.protocols, filter.protocols, ::protocolName) {
                model.filter.value = filter.copy(protocols = it)
            }
            chips(R.string.nodes_filter_label, facets.labels, filter.labels, { it }) {
                model.filter.value = filter.copy(labels = it)
            }
            val any = text(R.string.label_all)
            Group {
                row { shape ->
                    MenuRow(
                        text(R.string.nodes_filter_latency),
                        filter.maxLatency,
                        listOf(Choice<UInt?>(null, any)) +
                            listOf(100u, 200u, 300u, 500u).map { Choice(it, text(R.string.unit_ms, it)) },
                        { model.filter.value = filter.copy(maxLatency = it) },
                        shape = shape,
                    )
                }
                row { shape ->
                    MenuRow(
                        text(R.string.nodes_filter_speed),
                        filter.minSpeed,
                        listOf(Choice<ULong?>(null, any)) + listOf(1uL, 5uL, 10uL, 20uL).map {
                            val bytes = it * 1024uL * 1024uL
                            Choice(bytes, Bytes.speed(bytes))
                        },
                        { model.filter.value = filter.copy(minSpeed = it) },
                        shape = shape,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ model.filter.value = NodeFilter() }, enabled = filter.count > 0) {
                    Text(text(R.string.nodes_filter_reset))
                }
                Button(
                    onDismiss,
                    Modifier
                        .weight(1f)
                        .padding(start = Space.md),
                ) {
                    Text(io.github.billblueinnit.boxpilot.design.plural(R.plurals.count_nodes, keys.orEmpty().size))
                }
            }
        }
    }
}
