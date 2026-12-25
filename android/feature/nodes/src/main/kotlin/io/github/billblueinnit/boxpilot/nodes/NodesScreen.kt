package io.github.billblueinnit.boxpilot.nodes

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.BadgeIcon
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ChoiceMenu
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.NodeRow
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.SearchField
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.TabTitle
import io.github.billblueinnit.boxpilot.design.TwoPaneWidth
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.nodeTitle
import io.github.billblueinnit.boxpilot.design.pageColor
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import io.github.billblueinnit.boxpilot.ffi.GroupKind
import io.github.billblueinnit.boxpilot.ffi.NodeInfo
import io.github.billblueinnit.boxpilot.ffi.NodeScope
import io.github.billblueinnit.boxpilot.ffi.NodeSort
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private enum class Page(val title: Int) {
    NODES(R.string.nodes_tab_nodes),
    GROUPS(R.string.nodes_tab_groups),
    SUBSCRIPTIONS(R.string.nodes_tab_subscriptions),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodesScreen(
    onAdd: () -> Unit,
    onEditSubscription: (String) -> Unit,
    onEditRule: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val engine = LocalEngine.current
    val model = viewModel { NodesViewModel(engine) }
    val selection by model.selection.collectAsStateWithLifecycle()
    val keys by model.keys.collectAsStateWithLifecycle()
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val pager = rememberPagerState { Page.entries.size }
    val scope = rememberCoroutineScope()
    val page = Page.entries[pager.currentPage]
    val onNodes = page == Page.NODES

    LaunchedEffect(onNodes) { if (!onNodes) model.selection.value = null }
    BackHandler(selection != null) { model.selection.value = null }
    // An update may take selected nodes away.
    LaunchedEffect(catalog) {
        val present = catalog?.nodes?.mapTo(HashSet()) { it.key } ?: return@LaunchedEffect
        model.selection.update { chosen -> chosen?.filterTo(HashSet()) { it in present }?.ifEmpty { null } }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            Column {
                val chosen = selection
                if (chosen != null) {
                    SelectionBar(
                        chosen = chosen,
                        nodes = catalog?.nodes.orEmpty().filter { it.key in chosen },
                        onClose = { model.selection.value = null },
                        onSelectAll = { model.selection.value = keys.orEmpty().toSet() },
                    )
                } else {
                    TopAppBar(
                        title = { TabTitle(text(R.string.nav_nodes)) },
                        actions = {
                            when (page) {
                                Page.NODES -> TestMenu(keys.orEmpty())
                                Page.GROUPS -> TestMenu(catalog?.nodes.orEmpty().map { it.key })
                                Page.SUBSCRIPTIONS -> UpdateAll()
                            }
                            ActionIcon(R.drawable.ic_add, text(R.string.action_add), onAdd)
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = pageColor),
                    )
                }
                PrimaryTabRow(pager.currentPage, containerColor = pageColor) {
                    for (item in Page.entries) {
                        Tab(
                            selected = item == page,
                            unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            onClick = { scope.launch { pager.animateScrollToPage(item.ordinal) } },
                            text = { Text(text(item.title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        },
        containerColor = pageColor,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
    ) { padding ->
        HorizontalPager(
            pager,
            Modifier
                .fillMaxSize()
                .padding(padding),
            userScrollEnabled = selection == null,
        ) { index ->
            when (Page.entries[index]) {
                Page.NODES -> NodeList(model, onAdd)
                Page.GROUPS -> GroupList(onEditRule)
                Page.SUBSCRIPTIONS -> SubscriptionList(onAdd, onEditSubscription)
            }
        }
    }
}

@Composable
private fun TestMenu(keys: List<String>) {
    val engine = LocalEngine.current
    val notify = LocalNotify.current
    val actions = rememberActions()
    val overview by engine.overview.collectAsStateWithLifecycle()
    val metrics by engine.metrics.collectAsStateWithLifecycle()
    val speedTesting by remember { derivedStateOf { metrics.values.any { it.speedTesting } } }
    var open by remember { mutableStateOf(false) }
    var confirmSpeed by remember { mutableStateOf(false) }
    val needsConnection = text(R.string.nodes_test_needs_connection)
    val connected = overview?.status is ConnectionStatus.Connected

    if (speedTesting) {
        ActionIcon(
            R.drawable.ic_stop,
            text(R.string.nodes_test_cancel),
            { actions.run { cancelSpeedTest() } },
            tint = MaterialTheme.colorScheme.error,
        )
    }
    Box {
        ActionIcon(R.drawable.ic_speed, text(R.string.nodes_test_latency), {
            if (connected) open = true else notify(needsConnection)
        }, enabled = keys.isNotEmpty())
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            DropdownMenuItem({ Text(text(R.string.nodes_test_latency)) }, {
                open = false
                actions.run { testLatency(keys) }
            })
            DropdownMenuItem({ Text(text(R.string.nodes_test_real)) }, {
                open = false
                actions.run { testRealLatency(keys) }
            })
            DropdownMenuItem({ Text(text(R.string.nodes_test_speed)) }, {
                open = false
                confirmSpeed = true
            })
        }
    }
    if (confirmSpeed) {
        ConfirmDialog(
            title = text(R.string.nodes_test_speed),
            body = "${plural(R.plurals.count_nodes, keys.size)}. ${text(R.string.nodes_speed_data)}",
            confirm = text(R.string.action_continue),
            onConfirm = { actions.run { testSpeed(keys) } },
            onDismiss = { confirmSpeed = false },
        )
    }
}

@Composable
private fun UpdateAll() {
    val actions = rememberActions()
    ActionIcon(R.drawable.ic_refresh, text(R.string.sub_update_all), { actions.run { updateSubscriptions(emptyList()) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(chosen: Set<String>, nodes: List<NodeInfo>, onClose: () -> Unit, onSelectAll: () -> Unit) {
    val actions = rememberActions()
    var menu by remember { mutableStateOf(false) }
    var scoping by retain { mutableStateOf(false) }
    var labelling by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val share = rememberShare()
    val keys = chosen.toList()
    val allFavorite = nodes.isNotEmpty() && nodes.all { it.favorite }
    val allLocal = nodes.isNotEmpty() && nodes.all { it.local }

    TopAppBar(
        title = { Text(text(R.string.count_selected, chosen.size)) },
        navigationIcon = { ActionIcon(R.drawable.ic_close, text(R.string.action_close), onClose) },
        actions = {
            ActionIcon(R.drawable.ic_speed, text(R.string.nodes_test_latency), { actions.run { testLatency(keys) } })
            ActionIcon(
                if (allFavorite) R.drawable.ic_star_filled else R.drawable.ic_star,
                text(if (allFavorite) R.string.nodes_favorite_remove else R.string.nodes_favorite_add),
                { actions.run { setFavorite(keys, !allFavorite) } },
            )
            Box {
                ActionIcon(R.drawable.ic_more_vert, text(R.string.action_more), { menu = true })
                DropdownMenu(menu, { menu = false }, shape = MaterialTheme.shapes.large) {
                    @Composable
                    fun item(label: Int, icon: Int, onClick: () -> Unit) = DropdownMenuItem(
                        { Text(text(label)) },
                        {
                            menu = false
                            onClick()
                        },
                        leadingIcon = { Icon(painterResource(icon), null) },
                    )
                    item(R.string.action_select_all, R.drawable.ic_select_all, onSelectAll)
                    item(R.string.nodes_labels, R.drawable.ic_label) { labelling = true }
                    item(R.string.node_scope, R.drawable.ic_rule) { scoping = true }
                    item(R.string.action_share, R.drawable.ic_share) { share(keys) }
                    if (allLocal) item(R.string.action_delete, R.drawable.ic_delete) { deleting = true }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    )
    if (scoping) ScopeSheet(keys, nodes.map { it.scope }.distinct().singleOrNull() ?: NodeScope.Shared) { scoping = false }
    if (labelling) LabelSheet(nodes) { labelling = false }
    if (deleting) {
        ConfirmDialog(
            text(R.string.nodes_delete_local),
            text(R.string.action_delete),
            { actions.run(onClose) { removeNodes(keys) } },
            { deleting = false },
            destructive = true,
        )
    }
}

@Composable
private fun NodeList(model: NodesViewModel, onAdd: () -> Unit) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val metrics by engine.metrics.collectAsStateWithLifecycle()
    val overview by engine.overview.collectAsStateWithLifecycle()
    val keys by model.keys.collectAsStateWithLifecycle()
    val query by model.query.collectAsStateWithLifecycle()
    val filter by model.filter.collectAsStateWithLifecycle()
    val sort by model.sort.collectAsStateWithLifecycle()
    val selection by model.selection.collectAsStateWithLifecycle()
    val groups by engine.groups.collectAsStateWithLifecycle()
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var filtering by rememberSaveable { mutableStateOf(false) }
    var strategy by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()

    val nodes = catalog?.nodes
    val byKey = remember(nodes) { nodes.orEmpty().associateBy { it.key } }
    val shown = keys
    when {
        nodes == null || shown == null -> Loading()
        nodes.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                R.drawable.ic_earth,
                text(R.string.nodes_empty_title),
                body = text(R.string.nodes_empty_body),
                action = { Button(onAdd) { Text(text(R.string.action_add)) } },
            )
        }
        else -> BoxWithConstraints {
            val wide = maxWidth >= TwoPaneWidth
            Row {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // A new order or filter starts at its first result.
                    ResetScroll(list, query, filter, sort)
                    Row(
                        Modifier
                            .widthIn(max = Space.contentWidth + Space.screen * 2)
                            .padding(horizontal = Space.screen)
                            .padding(top = Space.md, bottom = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SearchField(query, { model.query.value = it }, text(R.string.nodes_search), Modifier.weight(1f))
                        SortButton(sort) { model.sort.value = it }
                        BadgedBox(badge = { if (filter.count > 0) Badge { Text(filter.count.toString()) } }) {
                            ActionIcon(
                                R.drawable.ic_filter_list,
                                text(R.string.nodes_filter),
                                { filtering = true },
                                tint = if (filter.count > 0) MaterialTheme.colorScheme.primary else null,
                            )
                        }
                    }
                    LazyColumn(
                        Modifier
                            .widthIn(max = Space.contentWidth + Space.screen * 2)
                            .fillMaxWidth()
                            .weight(1f),
                        state = list,
                        contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = Space.xl),
                        verticalArrangement = Arrangement.spacedBy(GroupGap),
                    ) {
                        item(key = "auto") {
                            AnimatedVisibility(
                                query.isBlank() && filter.count == 0 && selection == null,
                                enter = expandVertically(),
                                exit = shrinkVertically(),
                            ) {
                                AutomaticRow({ strategy = true }, Modifier.padding(bottom = Space.md))
                            }
                        }
                        if (shown.isEmpty()) {
                            item(key = "none") { EmptyState(R.drawable.ic_search, text(R.string.nodes_no_match)) }
                        }
                        itemsIndexed(shown, key = { _, key -> key }, contentType = { _, _ -> "node" }) { index, key ->
                            val node = byKey[key] ?: return@itemsIndexed
                            val chosen = selection
                            NodeRow(
                                node = node,
                                metric = metrics[key],
                                selected = overview?.exit?.let { !it.automatic && it.nodeKey == key } == true,
                                shape = groupShape(index, shown.size),
                                checked = chosen?.let { key in it },
                                onClick = {
                                    when {
                                        chosen != null -> model.toggle(key)
                                        node.scope is NodeScope.Dedicated -> detail = key
                                        else -> {
                                            if (wide) detail = key
                                            actions.run { selectNode(key) }
                                        }
                                    }
                                },
                                onLongClick = { if (chosen != null) model.toggle(key) else detail = key },
                            )
                        }
                    }
                }
                val shownDetail = (detail ?: overview?.exit?.nodeKey).takeIf { wide } ?: detail
                val node = shownDetail?.let(byKey::get)
                if (wide) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(end = Space.xl, top = Space.lg, bottom = Space.xl),
                    ) {
                        if (node != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                                Text(node.name, style = MaterialTheme.typography.titleLarge)
                                NodeDetail(node, metrics[node.key], { model.toggle(node.key) }, {})
                            }
                        }
                    }
                } else if (node != null) {
                    NodeSheet(node, metrics[node.key], { model.toggle(node.key) }) { detail = null }
                }
            }
        }
    }
    if (filtering) FilterSheet(model) { filtering = false }
    val main = groups.firstOrNull { it.kind == GroupKind.AUTO }
    if (strategy && main != null) GroupSheet(main) { strategy = false }
}

@Composable
private fun ResetScroll(list: LazyListState, vararg keys: Any) {
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(*keys) {
        if (first) first = false else list.scrollToItem(0)
    }
}

@Composable
private fun SortButton(sort: NodeSort, onSort: (NodeSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ActionIcon(R.drawable.ic_sort, text(R.string.nodes_sort), { open = true })
        ChoiceMenu(
            open,
            { open = false },
            sort,
            listOf(
                Choice(NodeSort.SOURCE, text(R.string.nodes_sort_source)),
                Choice(NodeSort.NAME, text(R.string.nodes_sort_name)),
                Choice(NodeSort.LATENCY, text(R.string.nodes_sort_latency)),
                Choice(NodeSort.SPEED, text(R.string.nodes_sort_speed)),
            ),
            onSort,
        )
    }
}

/** Automatic selection is a choice like any node, so it heads the list. */
@Composable
private fun AutomaticRow(onConfigure: () -> Unit, modifier: Modifier = Modifier) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val overview by engine.overview.collectAsStateWithLifecycle()
    val current = overview ?: return
    val exit = current.exit
    val strategy = text(current.strategy.label)
    ListRow(
        title = text(R.string.nodes_auto),
        modifier = modifier,
        supporting = if (exit.automatic && exit.name != null) {
            "$strategy · ${text(R.string.nodes_auto_current, nodeTitle(exit.name!!, exit.region?.code))}"
        } else {
            strategy
        },
        supportingLines = 1,
        selected = exit.automatic,
        onClick = { actions.run { selectNode(null) } },
        leading = { BadgeIcon(R.drawable.ic_autorenew) },
        trailing = { ActionIcon(R.drawable.ic_tune, text(R.string.strategy_title), onConfigure) },
    )
}
