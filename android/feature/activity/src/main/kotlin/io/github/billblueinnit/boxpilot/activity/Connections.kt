package io.github.billblueinnit.boxpilot.activity

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Bytes
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ChoiceMenu
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RowValue
import io.github.billblueinnit.boxpilot.design.SearchField
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.Times
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.tabular
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.ConnectionInfo
import io.github.billblueinnit.boxpilot.ffi.ConnectionList
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class ConnectionSort { TIME, SPEED, TOTAL }

@Composable
fun ConnectionsScreen(onBack: () -> Unit, onAddRule: (host: String) -> Unit) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val overview by engine.overview.collectAsStateWithLifecycle()
    val connected = overview?.status is ConnectionStatus.Connected
    var list by remember { mutableStateOf<ConnectionList?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(ConnectionSort.TIME) }
    var sorting by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }

    // The core has no push for this list, so it is read once a second, and only
    // while the page is in front.
    LaunchedEffect(connected) {
        if (!connected) {
            list = null
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                runCatching { engine.call { connections() } }.onSuccess { list = it }
                delay(1000)
            }
        }
    }
    val items = list?.items.orEmpty()
        .filter {
            query.isBlank() || listOf(it.target, it.app, it.rule, it.chain.joinToString(" ")).any { text ->
                text.contains(query.trim(), ignoreCase = true)
            }
        }
        .sortedByDescending {
            when (sort) {
                ConnectionSort.TIME -> it.startedMs.toULong()
                ConnectionSort.SPEED -> it.upSpeed + it.downSpeed
                ConnectionSort.TOTAL -> it.up + it.down
            }
        }

    DetailScreen(
        text(R.string.home_connections),
        onBack,
        actions = {
            Box {
                ActionIcon(R.drawable.ic_sort, text(R.string.nodes_sort), { sorting = true })
                ChoiceMenu(
                    sorting,
                    { sorting = false },
                    sort,
                    listOf(
                        Choice(ConnectionSort.TIME, text(R.string.conn_sort_time)),
                        Choice(ConnectionSort.SPEED, text(R.string.conn_sort_speed)),
                        Choice(ConnectionSort.TOTAL, text(R.string.conn_sort_total)),
                    ),
                ) { sort = it }
            }
            ActionIcon(
                R.drawable.ic_close,
                text(R.string.conn_close_all),
                { closing = true },
                enabled = list?.items?.isNotEmpty() == true,
            )
        },
    ) { padding ->
        when {
            !connected -> Centered(padding) {
                EmptyState(R.drawable.ic_swap_vert, text(R.string.conn_not_connected))
            }
            list == null -> Loading()
            else -> PageList(padding, spacing = Arrangement.spacedBy(GroupGap)) {
                item(key = "search") {
                    SearchField(query, { query = it }, text(R.string.conn_search), Modifier.padding(bottom = Space.sm))
                }
                item(key = "count") {
                    Text(
                        plural(R.plurals.count_connections, items.size),
                        Modifier.padding(start = Space.lg, bottom = Space.sm),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (items.isEmpty()) item(key = "none") { EmptyState(R.drawable.ic_swap_vert, text(R.string.conn_empty)) }
                itemsIndexed(items, key = { _, item -> item.id }, contentType = { _, _ -> "connection" }) { index, item ->
                    ConnectionRow(item, groupShape(index, items.size)) { detail = item.id }
                }
            }
        }
    }
    detail?.let { id ->
        // A connection that ended keeps its last numbers while it is looked at.
        var last by remember(id) { mutableStateOf<ConnectionInfo?>(null) }
        list?.items?.firstOrNull { it.id == id }?.let { last = it }
        last?.let { ConnectionSheet(it, onAddRule) { detail = null } }
    }
    if (closing) {
        ConfirmDialog(
            text(R.string.conn_close_all_title),
            text(R.string.conn_close_all),
            { actions.run { closeConnections(null) } },
            { closing = false },
            body = text(R.string.conn_close_all_body),
        )
    }
}

@Composable
internal fun Centered(
    padding: androidx.compose.foundation.layout.PaddingValues,
    content: @Composable () -> Unit,
) = Box(
    Modifier
        .fillMaxSize()
        .padding(padding),
    contentAlignment = Alignment.Center,
) { content() }

@Composable
private fun ConnectionRow(item: ConnectionInfo, shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit) {
    val app = appName(item.app)
    ListRow(
        item.target,
        shape = shape,
        supporting = listOfNotNull(app, item.chain.lastOrNull()).joinToString(" · "),
        supportingLines = 1,
        onClick = onClick,
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                val style = MaterialTheme.typography.bodySmall.tabular
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                val moving = item.downSpeed + item.upSpeed > 0uL
                Text("↓ ${if (moving) Bytes.speed(item.downSpeed) else Bytes.size(item.down)}", style = style, color = color)
                Text("↑ ${if (moving) Bytes.speed(item.upSpeed) else Bytes.size(item.up)}", style = style, color = color)
            }
        },
    )
}

@Composable
private fun ConnectionSheet(item: ConnectionInfo, onAddRule: (String) -> Unit, onDismiss: () -> Unit) {
    val actions = rememberActions()
    val app = appName(item.app)
    val host = item.host.ifEmpty { item.address }
    Sheet(onDismiss, item.target) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Group {
                app?.let { name -> row { ListRow(text(R.string.conn_app), shape = it, trailing = { RowValue(name) }) } }
                if (item.address.isNotEmpty() && item.address != host) {
                    row { ListRow(text(R.string.conn_address), shape = it, supporting = item.address) }
                }
                row { ListRow(text(R.string.conn_chain), shape = it, supporting = item.chain.joinToString(" → ")) }
                row { ListRow(text(R.string.conn_rule), shape = it, supporting = item.rule) }
                row {
                    ListRow(text(R.string.conn_traffic), shape = it, trailing = {
                        RowValue("↓ ${Bytes.size(item.down)}  ↑ ${Bytes.size(item.up)}")
                    })
                }
                if (item.startedMs > 0) {
                    row {
                        ListRow(text(R.string.conn_duration), shape = it, trailing = {
                            RowValue(Times.clock((System.currentTimeMillis() - item.startedMs) / 1000))
                        })
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedButton({ actions.run(onDismiss) { closeConnections(item.id) } }, Modifier.weight(1f)) {
                    Text(text(R.string.conn_close), maxLines = 1)
                }
                Button(
                    {
                        onDismiss()
                        onAddRule(host)
                    },
                    Modifier.weight(1f),
                    enabled = host.isNotEmpty(),
                ) { Text(text(R.string.rules_add), maxLines = 1) }
            }
        }
    }
}

/** The app's name for a package the core reported. */
@Composable
private fun appName(packageName: String): String? {
    if (packageName.isEmpty()) return null
    val context = LocalContext.current
    val name by produceState(packageName, packageName) {
        value = withContext(Dispatchers.IO) { context.labelOf(packageName) } ?: packageName
    }
    return name
}

private fun Context.labelOf(name: String): String? = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString()
}.getOrNull()
