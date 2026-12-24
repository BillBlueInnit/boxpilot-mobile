package io.github.billblueinnit.boxpilot.nodes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.BadgeIcon
import io.github.billblueinnit.boxpilot.design.Chevron
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupFooter
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.LatencyLabel
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.NodeRow
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.SearchField
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.TwoPaneWidth
import io.github.billblueinnit.boxpilot.design.description
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.nodeSummary
import io.github.billblueinnit.boxpilot.design.regionName
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.shownLatency
import io.github.billblueinnit.boxpilot.design.targetText
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.design.title
import io.github.billblueinnit.boxpilot.ffi.Facet
import io.github.billblueinnit.boxpilot.ffi.GroupInfo
import io.github.billblueinnit.boxpilot.ffi.GroupKind
import io.github.billblueinnit.boxpilot.ffi.GroupMember
import io.github.billblueinnit.boxpilot.ffi.NodeInfo
import io.github.billblueinnit.boxpilot.ffi.NodeMetric
import io.github.billblueinnit.boxpilot.ffi.NodeQuery
import io.github.billblueinnit.boxpilot.ffi.NodeSort
import io.github.billblueinnit.boxpilot.ffi.Strategy

/** Groups short enough to see whole need no search. */
private const val SEARCH_FROM = 12

@Composable
private fun groupTitle(group: GroupInfo): String = when (group.kind) {
    GroupKind.MAIN -> text(R.string.exit_proxy)
    GroupKind.AUTO -> text(R.string.nodes_auto)
    GroupKind.LOCAL_NODES -> text(R.string.nodes_local)
    else -> group.name
}

private val GroupKind.icon: Int
    get() = when (this) {
        GroupKind.MAIN -> R.drawable.ic_earth
        GroupKind.AUTO -> R.drawable.ic_autorenew
        GroupKind.SUBSCRIPTION -> R.drawable.ic_cloud_download
        GroupKind.LOCAL_NODES -> R.drawable.ic_dns
        GroupKind.RULE -> R.drawable.ic_route
        GroupKind.RULE_SET -> R.drawable.ic_stacks
        GroupKind.TEXT_RULES -> R.drawable.ic_article
    }

/** Groups that choose their node apart from the current one. */
@Composable
internal fun GroupList(onEditRule: (String) -> Unit) {
    val engine = LocalEngine.current
    val groups by engine.groups.collectAsStateWithLifecycle()
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val metrics by engine.metrics.collectAsStateWithLifecycle()
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val nodes = catalog?.nodes ?: return Loading()
    val byKey = remember(nodes) { nodes.associateBy { it.key } }
    val own = groups.filter { it.kind in setOf(GroupKind.RULE, GroupKind.RULE_SET, GroupKind.TEXT_RULES) }
    val sources = groups.filter { it.kind == GroupKind.SUBSCRIPTION || it.kind == GroupKind.LOCAL_NODES }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= TwoPaneWidth
        val current = groups.firstOrNull { it.tag == opened } ?: own.firstOrNull { it.kind != GroupKind.RULE }.takeIf { wide }

        @Composable
        fun section(items: List<GroupInfo>, title: String?, footer: String) = Group(title = title, footer = footer) {
            for (group in items) {
                row { shape ->
                    GroupRow(
                        group,
                        groups,
                        group.nowKey?.let(byKey::get),
                        group.nowKey?.let(metrics::get),
                        selected = wide && group.tag == current?.tag,
                        // The rule holds these choices, so its editor shows them.
                        onClick = {
                            if (group.kind == GroupKind.RULE) onEditRule(group.key.removePrefix("route:")) else opened = group.tag
                        },
                        shape = shape,
                    )
                }
            }
        }
        Row {
            PageList(PaddingValues(top = Space.sm), Modifier.weight(1f)) {
                if (own.isEmpty()) {
                    item {
                        EmptyState(R.drawable.ic_stacks, text(R.string.groups_empty_title), body = text(R.string.groups_empty_body))
                    }
                } else {
                    item { section(own, null, text(R.string.groups_intro)) }
                }
                if (sources.isNotEmpty()) {
                    item { section(sources, text(R.string.groups_by_source), text(R.string.groups_by_source_desc)) }
                }
            }
            if (wide) {
                Box(Modifier.weight(1f)) {
                    if (current != null) {
                        key(current.tag) {
                            GroupDetail(
                                current,
                                PaddingValues(top = Space.lg, end = Space.xl, bottom = Space.xl),
                                heading = groupTitle(current),
                            )
                        }
                    }
                }
            } else if (current != null) {
                GroupSheet(current) { opened = null }
            }
        }
    }
}

@Composable
private fun GroupRow(
    group: GroupInfo,
    groups: List<GroupInfo>,
    node: NodeInfo?,
    metric: NodeMetric?,
    selected: Boolean,
    onClick: () -> Unit,
    shape: androidx.compose.ui.graphics.Shape,
) = ListRow(
    groupTitle(group),
    shape = shape,
    supporting = listOfNotNull(
        text(group.strategy?.label ?: R.string.group_manual),
        memberTitle(group.now, node?.takeIf { it.tag == group.now }, groups).ifEmpty { null },
    ).joinToString(" · "),
    supportingLines = 1,
    selected = selected,
    onClick = onClick,
    leading = { RowIcon(group.kind.icon) },
    trailing = {
        LatencyLabel(metric.shownLatency())
        Chevron()
    },
)

/** A member is a node, another group, or the direct exit. */
@Composable
private fun memberTitle(tag: String, node: NodeInfo?, groups: List<GroupInfo>): String =
    node?.title ?: groups.firstOrNull { it.tag == tag }?.let { groupTitle(it) } ?: targetText(tag)

@Composable
internal fun GroupSheet(group: GroupInfo, onDismiss: () -> Unit) =
    Sheet(onDismiss, groupTitle(group), scrolls = false) { GroupDetail(group, PaddingValues(bottom = Space.lg)) }

/** How a group picks its node, and which it may pick from. */
@Composable
private fun GroupDetail(group: GroupInfo, padding: PaddingValues, heading: String? = null) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val groups by engine.groups.collectAsStateWithLifecycle()
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val metrics by engine.metrics.collectAsStateWithLifecycle()
    var changes by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val nodes = catalog?.nodes.orEmpty()
    val byKey = remember(nodes) { nodes.associateBy { it.key } }
    val members by produceState<List<GroupMember>?>(null, group, nodes, changes) {
        value = engine.call { groupMembers(group.tag) }
    }
    val found by produceState<Set<String>?>(null, query, nodes) {
        value = if (query.isBlank()) null else engine.call { queryNodes(NodeQuery(text = query, sort = NodeSort.SOURCE)) }.toSet()
    }
    val automatic = group.strategy != null
    val all = members ?: return
    val shown = all.filter { member ->
        // The engine picks among nodes; other groups are choices for the user.
        (member.nodeKey != null || !automatic) && found?.let { member.nodeKey in it } != false
    }

    LazyColumn(
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(GroupGap),
    ) {
        if (heading != null) {
            item(key = "heading") {
                Text(heading, Modifier.padding(start = Space.lg, bottom = Space.lg), style = MaterialTheme.typography.titleLarge)
            }
        }
        // Groups of a subscription are only ever chosen from by hand.
        if (group.key.isNotEmpty()) item(key = "strategy") { StrategyChoice(group) }
        if (all.size >= SEARCH_FROM) {
            item(key = "search") {
                SearchField(query, { query = it }, text(R.string.nodes_search), Modifier.padding(vertical = Space.sm))
            }
        }
        if (shown.isEmpty()) {
            item(key = "none") { EmptyState(R.drawable.ic_search, text(R.string.nodes_no_match)) }
        }
        itemsIndexed(shown, key = { _, member -> "member ${member.tag}" }, contentType = { _, _ -> "member" }) { index, member ->
            val shape = groupShape(index, shown.size)
            val node = member.nodeKey?.let(byKey::get)
            val current = member.tag == group.now
            when {
                node == null -> ListRow(
                    memberTitle(member.tag, null, groups),
                    shape = shape,
                    selected = current,
                    onClick = { actions.run { selectInGroup(group.tag, member.tag) } },
                    leading = {
                        BadgeIcon(groups.firstOrNull { it.tag == member.tag }?.kind?.icon ?: R.drawable.ic_arrow_right_alt)
                    },
                )
                automatic -> CandidateRow(member, node, metrics[node.key], current, shape) {
                    actions.run({ changes++ }) { setExcluded(group.tag, member.tag, !member.excluded) }
                }
                else -> NodeRow(
                    node,
                    metrics[node.key],
                    current,
                    { actions.run { selectInGroup(group.tag, member.tag) } },
                    shape = shape,
                )
            }
        }
        if (automatic) item(key = "note") { GroupFooter(text(R.string.group_members_auto)) }
    }
}

@Composable
private fun CandidateRow(
    member: GroupMember,
    node: NodeInfo,
    metric: NodeMetric?,
    current: Boolean,
    shape: androidx.compose.ui.graphics.Shape,
    onToggle: () -> Unit,
) {
    val allowed = !member.excluded && !member.outOfScope
    ListRow(
        node.title,
        shape = shape,
        supporting = if (member.outOfScope) scopeText(node.scope) else nodeSummary(node, metric),
        supportingLines = 1,
        selected = current,
        checked = allowed,
        // The node's own setting decides here; it is changed on the node.
        enabled = !member.outOfScope,
        onClick = onToggle,
        leading = { Checkbox(allowed, null, enabled = !member.outOfScope) },
        trailing = { LatencyLabel(metric.shownLatency()) },
    )
}

@Composable
private fun StrategyChoice(group: GroupInfo) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val regions by produceState(emptyList<Facet>()) { value = engine.call { nodeFacets().regions } }
    val strategy = group.strategy
    val manual = Choice<Strategy?>(null, text(R.string.group_manual), text(R.string.group_manual_desc))
    val strategies = Strategy.entries.map { Choice<Strategy?>(it, text(it.label), text(it.description)) }
    val any = Choice("", text(R.string.strategy_region_any))
    Group(Modifier.padding(bottom = Space.lg)) {
        row { shape ->
            MenuRow(
                text(R.string.strategy_title),
                strategy,
                // The main automatic selection is automatic by name.
                if (group.kind == GroupKind.AUTO) strategies else listOf(manual) + strategies,
                { actions.run { setGroupStrategy(group.key, it, group.region) } },
                shape = shape,
                supporting = text(strategy?.description ?: R.string.group_manual_desc),
                icon = R.drawable.ic_tune,
            )
        }
        if (strategy != null) {
            row { shape ->
                MenuRow(
                    text(R.string.strategy_region),
                    group.region,
                    // A region without nodes right now stays visible, or it could not be undone.
                    listOf(any) + (regions.map { it.value } + group.region).filter { it.isNotEmpty() }.distinct()
                        .map { Choice(it, regionName(it)) },
                    { actions.run { setGroupStrategy(group.key, strategy, it) } },
                    shape = shape,
                    icon = R.drawable.ic_earth,
                )
            }
        }
    }
}
