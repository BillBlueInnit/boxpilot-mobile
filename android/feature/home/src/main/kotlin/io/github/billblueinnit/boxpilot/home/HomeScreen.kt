package io.github.billblueinnit.boxpilot.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.BadgeIcon
import io.github.billblueinnit.boxpilot.design.Bytes
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ConnectButton
import io.github.billblueinnit.boxpilot.design.ConnectState
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.Chevron
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupStack
import io.github.billblueinnit.boxpilot.design.LatencyLabel
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.NodePickerSheet
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RegionBadge
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.Segments
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.Tile
import io.github.billblueinnit.boxpilot.design.Tiles
import io.github.billblueinnit.boxpilot.design.Times
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.nodeTitle
import io.github.billblueinnit.boxpilot.design.pageColor
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.signals
import io.github.billblueinnit.boxpilot.design.tabular
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.ConnectionStatus
import io.github.billblueinnit.boxpilot.ffi.NodeQuery
import io.github.billblueinnit.boxpilot.ffi.NodeScope
import io.github.billblueinnit.boxpilot.ffi.NodeSort
import io.github.billblueinnit.boxpilot.ffi.Overview
import io.github.billblueinnit.boxpilot.ffi.ProxyMode
import io.github.billblueinnit.boxpilot.ffi.Traffic
import io.github.billblueinnit.boxpilot.vpn.VpnHost
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(
    onAdd: () -> Unit,
    onOpenConnections: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenUpdates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val overview by LocalEngine.current.overview.collectAsStateWithLifecycle()
    val scroll = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            // One row: this page should fit without scrolling.
            TopAppBar(
                title = { overview?.let { StatusTitle(it) } },
                subtitle = { overview?.let { StatusSubtitle(it) } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = pageColor,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                scrollBehavior = scroll,
            )
        },
        containerColor = pageColor,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
    ) { padding ->
        when (val current = overview) {
            null -> Loading(Modifier.padding(padding))
            else -> HomeContent(current, padding, onAdd, onOpenConnections, onOpenLogs, onOpenDiagnostics, onOpenUpdates)
        }
    }
}

@Composable
private fun StatusTitle(overview: Overview) {
    val title = text(
        when (overview.status) {
            is ConnectionStatus.Connected -> R.string.status_connected
            ConnectionStatus.Connecting -> R.string.status_connecting
            ConnectionStatus.Disconnected -> R.string.status_disconnected
            ConnectionStatus.Disconnecting -> R.string.status_disconnecting
            is ConnectionStatus.Failed -> R.string.status_failed
        },
    )
    AnimatedContent(title, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "status") {
        Text(it, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatusSubtitle(overview: Overview) {
    val mode = text(overview.mode.label)
    val status = overview.status
    val online by LocalEngine.current.online.collectAsStateWithLifecycle()
    val line = when {
        overview.applying -> text(R.string.status_applying)
        status is ConnectionStatus.Connected && !online -> text(R.string.status_waiting)
        status is ConnectionStatus.Connected -> "${connectedFor(status.sinceMs)} · $mode"
        else -> mode
    }
    Text(line, style = MaterialTheme.typography.bodyMedium.tabular, maxLines = 1)
}

/** Ticks on the second, and only while the page is on screen. */
@Composable
private fun connectedFor(sinceMs: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(sinceMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1000 - (now - sinceMs).mod(1000L))
            }
        }
    }
    return Times.clock((now - sinceMs) / 1000)
}

@Composable
private fun HomeContent(
    overview: Overview,
    padding: PaddingValues,
    onAdd: () -> Unit,
    onOpenConnections: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenUpdates: () -> Unit,
) {
    val empty = overview.nodeCount == 0u && overview.status is ConnectionStatus.Disconnected
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        // Tablets and phones on their side: the control left, everything else right.
        val wide = maxWidth >= 720.dp
        val available = maxHeight
        val control: @Composable () -> Unit = {
            if (empty) FirstSteps(onAdd) else ConnectControl(overview)
        }
        val details: @Composable () -> Unit = {
            if (overview.recovery.isNotEmpty()) RecoveryNote(overview.recovery)
            UpdateNote(onOpenUpdates)
            if (!empty) {
                ExitGroup(overview)
                ModeControl(overview.mode)
            }
            ToolsGroup(onOpenConnections, onOpenLogs, onOpenDiagnostics)
        }
        if (wide) {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = Space.xl),
                horizontalArrangement = Arrangement.spacedBy(Space.xl),
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) { control() }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = Space.lg),
                    verticalArrangement = Arrangement.spacedBy(Space.lg, Alignment.CenterVertically),
                ) { details() }
            }
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = available)
                    .padding(horizontal = Space.screen)
                    .padding(bottom = Space.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Only the space around the control stretches. When there is
                // none left the page scrolls; nothing is squeezed.
                Spacer(Modifier.weight(1f))
                Box(Modifier.padding(vertical = Space.lg)) { control() }
                Spacer(Modifier.weight(1f))
                GroupStack(horizontalAlignment = Alignment.CenterHorizontally) { details() }
            }
        }
    }
}

@Composable
private fun ConnectControl(overview: Overview) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val connect = rememberConnect()
    val status = overview.status
    val connected = status is ConnectionStatus.Connected
    Column(
        Modifier
            .widthIn(max = Space.contentWidth)
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ConnectButton(
            state = when (status) {
                is ConnectionStatus.Connected -> ConnectState.ON
                ConnectionStatus.Connecting, ConnectionStatus.Disconnecting -> ConnectState.BUSY
                ConnectionStatus.Disconnected -> ConnectState.OFF
                is ConnectionStatus.Failed -> ConnectState.FAILED
            },
            label = text(
                when (status) {
                    is ConnectionStatus.Connected -> R.string.action_disconnect
                    ConnectionStatus.Connecting -> R.string.action_cancel
                    ConnectionStatus.Disconnecting -> R.string.status_disconnecting
                    ConnectionStatus.Disconnected -> R.string.action_connect
                    is ConnectionStatus.Failed -> R.string.action_retry
                },
            ),
            status = text(if (connected) R.string.status_connected else R.string.status_disconnected),
            onToggle = {
                when (status) {
                    is ConnectionStatus.Connected, ConnectionStatus.Connecting -> actions.run { disconnect() }
                    ConnectionStatus.Disconnecting -> Unit
                    else -> connect()
                }
            },
        )
        if (status is ConnectionStatus.Failed) {
            Text(
                failureText(status.detail),
                Modifier
                    .padding(top = Space.lg)
                    .widthIn(max = 360.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AnimatedVisibility(
            connected,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            val traffic by engine.traffic.collectAsStateWithLifecycle()
            TrafficPanel(traffic, Modifier.padding(top = Space.xl))
        }
    }
}

@Composable
private fun failureText(detail: String): String = when {
    VpnHost.REVOKED in detail -> text(R.string.status_revoked)
    "permission" in detail.lowercase() && "VPN" in detail -> text(R.string.status_permission)
    else -> detail
}

/** Both speeds and the total of this connection, alike and in one row. */
@Composable
private fun TrafficPanel(traffic: Traffic, modifier: Modifier = Modifier) {
    val signals = MaterialTheme.signals
    BoxWithConstraints(modifier.widthIn(max = 380.dp)) {
        // One size for all three, from the widest text there can be: sized by
        // what they show, they would grow and shrink every second.
        val full = MaterialTheme.typography.titleLarge.tabular
        val room = with(LocalDensity.current) { (maxWidth / 3 - FigureIcon - Space.xs * 2).toPx() }
        val widest = rememberTextMeasurer().measure("88.8 MB/s", full, maxLines = 1).size.width
        val style = if (widest > room) full.copy(fontSize = full.fontSize * (room / widest)) else full
        Row {
            val each = Modifier.weight(1f)
            Figure(R.drawable.ic_arrow_downward, text(R.string.home_download), Bytes.speed(traffic.down), signals.download, style, each)
            Figure(R.drawable.ic_arrow_upward, text(R.string.home_upload), Bytes.speed(traffic.up), signals.upload, style, each)
            Figure(
                R.drawable.ic_data_usage,
                text(R.string.home_total),
                Bytes.size(traffic.downTotal + traffic.upTotal),
                MaterialTheme.colorScheme.onSurfaceVariant,
                style,
                each,
            )
        }
    }
}

private val FigureIcon = 20.dp

@Composable
private fun Figure(icon: Int, label: String, value: String, color: Color, style: TextStyle, modifier: Modifier) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(Space.xs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), label, Modifier.size(FigureIcon), tint = color)
        Text(value, style = style, maxLines = 1, softWrap = false)
    }
}

/** Stays until the next start: what is protected cannot be saved, whatever the user changes. */
@Composable
private fun RecoveryNote(details: List<String>) = ListRow(
    text(R.string.notice_storage_recovery),
    Modifier.widthIn(max = Space.contentWidth),
    titleLines = 3,
    supporting = details.joinToString("\n"),
    supportingLines = 6,
    leading = { RowIcon(R.drawable.ic_error, MaterialTheme.colorScheme.error) },
)

/** Points out a new version until it is installed or waved away. */
@Composable
private fun UpdateNote(onOpen: () -> Unit) {
    val updates by LocalEngine.current.updates.collectAsStateWithLifecycle()
    val actions = rememberActions()
    val newer = updates?.takeIf { it.announce }?.available ?: return
    ListRow(
        text(R.string.upd_available, newer.version),
        Modifier.widthIn(max = Space.contentWidth),
        supporting = newer.changes.firstOrNull(),
        supportingLines = 1,
        onClick = onOpen,
        leading = { RowIcon(R.drawable.ic_system_update, MaterialTheme.colorScheme.primary) },
        trailing = {
            ActionIcon(
                R.drawable.ic_close,
                text(R.string.upd_dismiss),
                { actions.run { skipUpdate() } },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
private fun ExitGroup(overview: Overview) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val exit = overview.exit
    val name = when {
        exit.name == "direct" -> text(R.string.mode_direct)
        exit.name != null -> nodeTitle(exit.name!!, exit.region?.code)
        else -> text(R.string.home_exit_auto)
    }
    Group(Modifier.widthIn(max = Space.contentWidth)) {
        row { shape ->
            ListRow(
                title = name,
                shape = shape,
                supporting = if (exit.automatic && exit.name != null) {
                    text(R.string.home_exit_auto)
                } else {
                    text(R.string.home_exit)
                },
                onClick = { choosing = true },
                leading = { RegionBadge(exit.region?.code) },
                trailing = {
                    LatencyLabel(exit.latency)
                    Chevron(down = true, text(R.string.home_exit_switch))
                },
            )
        }
    }
    if (choosing) ExitPicker(overview) { choosing = false }
}

@Composable
private fun ExitPicker(overview: Overview, onDismiss: () -> Unit) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val metrics by engine.metrics.collectAsStateWithLifecycle()
    val automatic = overview.exit.automatic
    NodePickerSheet(
        title = text(R.string.home_exit_switch),
        nodes = catalog?.nodes.orEmpty(),
        metrics = metrics,
        selected = setOfNotNull(overview.exit.nodeKey.takeUnless { automatic }),
        search = { query ->
            engine.call {
                // Favourites first, then the quickest.
                val all = queryNodes(NodeQuery(text = query, sort = NodeSort.LATENCY))
                val favorites = queryNodes(NodeQuery(text = query, favorites = true, sort = NodeSort.LATENCY))
                favorites + (all - favorites.toSet())
            }
        },
        onDismiss = onDismiss,
        onPick = { key -> actions.run(onDismiss) { selectNode(key) } },
        unavailable = { it.scope is NodeScope.Dedicated },
        header = {
            ListRow(
                title = text(R.string.home_exit_auto),
                supporting = text(overview.strategy.label),
                selected = automatic,
                onClick = { actions.run(onDismiss) { selectNode(null) } },
                leading = { BadgeIcon(R.drawable.ic_autorenew) },
            )
        },
    )
}

@Composable
private fun ModeControl(mode: ProxyMode) {
    val actions = rememberActions()
    Segments(
        value = mode,
        choices = ProxyMode.entries.map { Choice(it, text(it.label)) },
        onChoose = { actions.run { setMode(it) } },
        modifier = Modifier.widthIn(max = Space.contentWidth),
    )
}

@Composable
private fun ToolsGroup(onOpenConnections: () -> Unit, onOpenLogs: () -> Unit, onOpenDiagnostics: () -> Unit) {
    Tiles(
        listOf(
            Tile(text(R.string.home_connections), R.drawable.ic_swap_vert, onOpenConnections),
            Tile(text(R.string.home_logs), R.drawable.ic_article, onOpenLogs),
            Tile(text(R.string.home_diagnostics), R.drawable.ic_troubleshoot, onOpenDiagnostics),
        ),
        Modifier.widthIn(max = Space.contentWidth),
    )
}

@Composable
private fun FirstSteps(onAdd: () -> Unit) {
    EmptyState(
        R.drawable.ic_earth,
        text(R.string.home_empty_title),
        body = text(R.string.home_empty_body),
        action = {
            Button(onAdd) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                Text(text(R.string.action_add), Modifier.padding(start = Space.sm))
            }
        },
    )
}
