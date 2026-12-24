package io.github.billblueinnit.boxpilot.activity

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ChoiceMenu
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.SearchField
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.signals
import io.github.billblueinnit.boxpilot.design.tabular
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.LogEntry
import io.github.billblueinnit.boxpilot.ffi.LogLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** More lines than this are searched, not scrolled. */
private const val SHOWN = 800u

@Composable
fun LogsScreen(onBack: () -> Unit) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by engine.settings.collectAsStateWithLifecycle()
    var level by rememberSaveable { mutableStateOf(LogLevel.INFO) }
    var query by rememberSaveable { mutableStateOf("") }
    var choosing by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf<List<LogEntry>?>(null) }
    val list = rememberLazyListState()
    // Stays at the newest line until the user scrolls away to read.
    val atEnd by remember { derivedStateOf { !list.canScrollForward } }
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        // Only a finger decides; appended lines also move the end away.
        snapshotFlow { list.isScrollInProgress to atEnd }.collect { (moving, end) ->
            if (moving) follow = end
        }
    }

    LaunchedEffect(level, query) {
        engine.logRevision.collect {
            lines = engine.call { logs(level, query, SHOWN) }
            // A busy core logs hundreds of lines a second; three reads are enough.
            delay(300)
        }
    }
    LaunchedEffect(lines) {
        val count = lines?.size ?: 0
        if (count > 0 && follow) list.scrollToItem(count - 1)
    }

    DetailScreen(
        text(R.string.home_logs),
        onBack,
        actions = {
            Box {
                ActionIcon(R.drawable.ic_filter_list, text(R.string.logs_level), { choosing = true })
                ChoiceMenu(
                    choosing,
                    { choosing = false },
                    level,
                    LogLevel.entries.map { Choice(it, text(it.label)) },
                ) { level = it }
            }
            ActionIcon(
                R.drawable.ic_share,
                text(R.string.action_share),
                {
                    val content = lines.orEmpty().joinToString("\n") { "${it.time} ${it.level} ${it.message}" }
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, content.takeLast(200_000))
                    context.startActivity(Intent.createChooser(send, null))
                },
                enabled = !lines.isNullOrEmpty(),
            )
            ActionIcon(R.drawable.ic_delete, text(R.string.action_clear), { actions.run { clearLogs() } })
        },
        floatingAction = {
            if (!follow && !lines.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    text = { Text(text(R.string.logs_latest)) },
                    icon = { Icon(painterResource(R.drawable.ic_arrow_downward), null) },
                    onClick = {
                        follow = true
                        scope.launch { list.scrollToItem(lines.orEmpty().lastIndex) }
                    },
                )
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SearchField(
                query,
                { query = it },
                text(R.string.logs_search),
                Modifier
                    .widthIn(max = 880.dp)
                    .padding(horizontal = Space.screen, vertical = Space.sm),
            )
            if (settings?.recordLogs == false) {
                Text(
                    text(R.string.logs_record_off),
                    Modifier.padding(horizontal = Space.xl, vertical = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val shown = lines
            if (shown != null && shown.isEmpty()) {
                EmptyState(R.drawable.ic_article, text(R.string.logs_empty))
            } else {
                Surface(
                    Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxSize()
                        .padding(horizontal = Space.sm),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceBright,
                ) {
                    LazyColumn(
                        state = list,
                        contentPadding = PaddingValues(vertical = Space.sm),
                    ) { items(shown.orEmpty()) { LogLine(it) } }
                }
            }
        }
    }
}

/** Two lines, or the whole message after a tap; a long press would hide this. */
@Composable
private fun LogLine(entry: LogEntry) {
    var open by remember(entry) { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val notify = LocalNotify.current
    val scope = rememberCoroutineScope()
    val copied = text(R.string.copied)
    val signals = MaterialTheme.signals
    val color = when (entry.level) {
        LogLevel.ERROR -> signals.poor
        LogLevel.WARNING -> signals.fair
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = { open = !open },
        color = if (open) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceBright,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.md, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace).tabular
            Text(entry.time, color = color, style = style)
            Text(
                entry.message,
                Modifier.weight(1f),
                style = style,
                color = if (entry.level >= LogLevel.WARNING) color else MaterialTheme.colorScheme.onSurface,
                maxLines = if (open) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (open) {
                ActionIcon(R.drawable.ic_content_copy, text(R.string.action_copy), {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("log", "${entry.time} ${entry.message}")))
                        notify(copied)
                    }
                })
            }
        }
    }
}
