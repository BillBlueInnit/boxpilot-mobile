package io.github.billblueinnit.boxpilot.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.FormField
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.InputDialog
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.SearchField
import io.github.billblueinnit.boxpilot.design.Segments
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.nodeSummary
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.protocolName
import io.github.billblueinnit.boxpilot.design.regionName
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.CandidatePool
import io.github.billblueinnit.boxpilot.ffi.ExitPolicy
import io.github.billblueinnit.boxpilot.ffi.Facet
import io.github.billblueinnit.boxpilot.ffi.GroupRef
import io.github.billblueinnit.boxpilot.ffi.NodeFacets
import io.github.billblueinnit.boxpilot.ffi.NodeQuery
import io.github.billblueinnit.boxpilot.ffi.NodeScope
import io.github.billblueinnit.boxpilot.ffi.NodeSort

/** The filters of a pool in one line, or `null` when they are only a member list. */
@Composable
internal fun poolSummary(pool: CandidatePool): String? {
    if (pool.members != null) return text(R.string.pool_manual_mode)
    val parts = pool.regions.map(::regionName) + pool.sources + pool.protocols.map(::protocolName) + pool.labels +
        listOf(pool.keyword).filter { it.isNotBlank() }
    return if (parts.isEmpty()) text(R.string.rule_candidates_all) else parts.joinToString(" · ")
}

private enum class PoolMode { FILTER, MANUAL, SHARED }

/**
 * Which nodes an automatic exit may pick from: by condition (follows the
 * subscription), by hand, or a pool saved under a name.
 */
@Composable
internal fun PoolSheet(
    initial: CandidatePool,
    sharedKey: String?,
    ruleId: String,
    offerShared: Boolean,
    onDismiss: () -> Unit,
    onPool: (CandidatePool) -> Unit,
    onShared: (String) -> Unit = {},
) {
    val engine = LocalEngine.current
    val routing by engine.routing.collectAsStateWithLifecycle()
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val metrics by engine.metrics.collectAsStateWithLifecycle()
    val none = NodeFacets(emptyList(), emptyList(), emptyList(), emptyList())
    val facets by produceState(none) { value = engine.call { nodeFacets() } }
    var mode by rememberSaveable {
        mutableStateOf(
            when {
                sharedKey != null -> PoolMode.SHARED
                initial.members != null -> PoolMode.MANUAL
                else -> PoolMode.FILTER
            },
        )
    }
    var filter by retain { mutableStateOf(initial.copy(members = null)) }
    var members by retain { mutableStateOf(initial.members.orEmpty().toSet()) }
    var shared by retain { mutableStateOf(sharedKey) }
    val pool = if (mode == PoolMode.MANUAL) CandidatePool(members = members.toList()) else filter
    val count by produceState<Int?>(null, pool) { value = engine.call { previewPool(pool, ruleId).size } }

    Sheet(onDismiss, text(R.string.pool_title), scrolls = false) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Segments(
                mode,
                listOfNotNull(
                    Choice(PoolMode.FILTER, text(R.string.pool_filter_mode)),
                    Choice(PoolMode.MANUAL, text(R.string.pool_manual_mode)),
                    Choice(PoolMode.SHARED, text(R.string.pool_shared)).takeIf { offerShared || sharedKey != null },
                ),
                { mode = it },
            )
            when (mode) {
                PoolMode.FILTER -> Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Space.lg),
                ) { PoolFilters(filter, facets) { filter = it } }
                PoolMode.MANUAL -> {
                    var query by rememberSaveable { mutableStateOf("") }
                    val nodes = catalog?.nodes.orEmpty()
                    val byKey = remember(nodes) { nodes.associateBy { it.key } }
                    val keys by produceState(nodes.map { it.key }, query, nodes) {
                        value = engine.call { queryNodes(NodeQuery(text = query, sort = NodeSort.SOURCE)) }
                    }
                    SearchField(query, { query = it }, text(R.string.nodes_search))
                    LazyColumn(
                        Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(GroupGap),
                        contentPadding = PaddingValues(bottom = Space.sm),
                    ) {
                        itemsIndexed(keys, key = { _, key -> key }) { index, key ->
                            val node = byKey[key] ?: return@itemsIndexed
                            val on = key in members
                            val reserved = (node.scope as? NodeScope.Dedicated)?.let { it.ruleId != ruleId } == true
                            ListRow(
                                node.name,
                                shape = groupShape(index, keys.size),
                                supporting = nodeSummary(node, metrics[key]),
                                supportingLines = 1,
                                selected = on,
                                checked = on,
                                enabled = !reserved,
                                onClick = { members = if (on) members - key else members + key },
                                leading = { Checkbox(on, null) },
                            )
                        }
                    }
                }
                PoolMode.SHARED -> Group {
                    for (item in routing?.pools.orEmpty()) {
                        row { shape ->
                            ListRow(
                                item.name,
                                shape = shape,
                                supporting = plural(R.plurals.pool_count, item.candidates.toInt()),
                                selected = item.key == shared,
                                onClick = { shared = item.key },
                                leading = { RowIcon(R.drawable.ic_dns) },
                            )
                        }
                    }
                }
            }
            if (mode != PoolMode.SHARED && count == 0) {
                Text(
                    text(R.string.pool_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                {
                    val key = shared
                    if (mode == PoolMode.SHARED && key != null) onShared(key) else onPool(pool)
                    onDismiss()
                },
                Modifier.fillMaxWidth(),
                enabled = if (mode == PoolMode.SHARED) shared != null else (count ?: 0) > 0,
            ) {
                val total = count
                Text(
                    if (mode == PoolMode.SHARED || total == null) {
                        text(R.string.action_done)
                    } else {
                        plural(R.plurals.pool_count, total)
                    },
                )
            }
        }
    }
}

@Composable
private fun PoolFilters(pool: CandidatePool, facets: NodeFacets, onChange: (CandidatePool) -> Unit) {
    @Composable
    fun chips(title: Int, items: List<Facet>, chosen: List<String>, name: (String) -> String, apply: (List<String>) -> Unit) {
        // A choice that currently has no nodes stays visible, or it could not be undone.
        val values = (items.map { it.value } + chosen).distinct()
        if (values.size < 2 && chosen.isEmpty()) return
        Column {
            Text(text(title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                for (value in values) {
                    val on = value in chosen
                    FilterChip(on, { apply(if (on) chosen - value else chosen + value) }, { Text(name(value)) })
                }
            }
        }
    }
    Text(
        text(R.string.pool_filter_desc),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    chips(R.string.nodes_filter_region, facets.regions, pool.regions, ::regionName) { onChange(pool.copy(regions = it)) }
    chips(R.string.nodes_filter_source, facets.sources, pool.sources, { it }) { onChange(pool.copy(sources = it)) }
    chips(R.string.nodes_filter_protocol, facets.protocols, pool.protocols, ::protocolName) { onChange(pool.copy(protocols = it)) }
    chips(R.string.nodes_filter_label, facets.labels, pool.labels, { it }) { onChange(pool.copy(labels = it)) }
    FormField(pool.keyword, { onChange(pool.copy(keyword = it)) }, text(R.string.pool_keyword))
}

/** Shared pools, and the candidates of the groups the engine picks for. */
@Composable
fun PoolsScreen(onBack: () -> Unit) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val actions = rememberActions()
    val routing by engine.routing.collectAsStateWithLifecycle()
    // Which group's or pool's candidates are being edited, with its name.
    var editing by retain { mutableStateOf<Pair<String, CandidatePool>?>(null) }
    var naming by retain { mutableStateOf<String?>(null) }
    val current = routing
    val revision by engine.routingRevision.collectAsStateWithLifecycle()
    val groups by produceState(emptyList<Pair<GroupRef, CandidatePool>>(), revision) {
        value = engine.call { automaticGroups().filter { !it.key.startsWith("route:") }.map { it to groupPool(it.key) } }
    }
    DetailScreen(text(R.string.rules_pools), onBack) { padding ->
        if (current == null) {
            Loading()
            return@DetailScreen
        }
        // Rules whose own candidates could be saved as a pool.
        val savable = current.rules.filter { it.draft.exit is ExitPolicy.Automatic }
        PageList(padding) {
            if (current.pools.isEmpty() && savable.isEmpty()) {
                item { EmptyState(R.drawable.ic_dns, text(R.string.pool_shared), body = text(R.string.pool_empty)) }
            }
            if (current.pools.isNotEmpty()) {
                item {
                    Group(title = text(R.string.pool_shared)) {
                        for (pool in current.pools) {
                            row { shape ->
                                ListRow(
                                    pool.name,
                                    shape = shape,
                                    supporting = listOfNotNull(
                                        poolSummary(pool.pool),
                                        plural(R.plurals.pool_count, pool.candidates.toInt()),
                                        plural(R.plurals.pool_used_by, pool.usedBy.toInt()),
                                    ).joinToString(" · "),
                                    onClick = { editing = pool.key to pool.pool },
                                    leading = { RowIcon(R.drawable.ic_dns) },
                                    trailing = {
                                        ActionIcon(
                                            R.drawable.ic_delete,
                                            text(R.string.action_delete),
                                            { actions.run { removeSharedPool(pool.key) } },
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (savable.isNotEmpty()) {
                item {
                    Group(title = text(R.string.pool_save_shared), footer = text(R.string.pool_empty)) {
                        for (rule in savable) {
                            row { shape ->
                                LinkRow(
                                    conditionsText(rule.draft.conditions, rule.draft.matchAll),
                                    { naming = rule.draft.id },
                                    shape = shape,
                                    supporting = poolSummary((rule.draft.exit as ExitPolicy.Automatic).pool),
                                )
                            }
                        }
                    }
                }
            }
            item {
                val main = text(R.string.scope_main_group)
                Group(title = text(R.string.rules_groups)) {
                    for ((group, pool) in groups) {
                        row { shape ->
                            LinkRow(
                                group.name.ifEmpty { main },
                                { editing = group.key to pool },
                                shape = shape,
                                supporting = poolSummary(pool),
                                icon = R.drawable.ic_autorenew,
                            )
                        }
                    }
                }
            }
        }
    }
    editing?.let { (key, pool) ->
        PoolSheet(
            pool,
            sharedKey = null,
            ruleId = "",
            offerShared = false,
            onDismiss = { editing = null },
            onPool = { actions.run { setGroupPool(key, it) } },
        )
    }
    naming?.let { rule ->
        InputDialog(text(R.string.pool_name), "", { naming = null }, save = { name ->
            runCatching { engine.call { sharePool(rule, name) } }.exceptionOrNull()?.let(context::describe)
        })
    }
}
