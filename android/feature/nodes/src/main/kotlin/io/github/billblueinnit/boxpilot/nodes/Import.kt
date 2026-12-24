package io.github.billblueinnit.boxpilot.nodes

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.string
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.ImportPreview
import io.github.billblueinnit.boxpilot.ffi.SubscriptionDraft
import io.github.billblueinnit.boxpilot.ffi.UpdateRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A provider's file may be large; a wrong pick (a video) must not be read whole. */
private const val FILE_LIMIT = 16 * 1024 * 1024

suspend fun Context.readText(uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        contentResolver.openInputStream(uri)?.use { stream ->
            val bytes = stream.readNBytes(FILE_LIMIT + 1)
            if (bytes.size > FILE_LIMIT) null else bytes.toString(Charsets.UTF_8)
        }
    }.getOrNull()
}

/** The ways to add nodes, behind every "add" button. */
@Composable
fun AddSheet(
    onLink: () -> Unit,
    onScan: () -> Unit,
    onContent: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val notify = LocalNotify.current
    val scope = rememberCoroutineScope()
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            onContent(context.readText(uri).orEmpty())
            onDismiss()
        }
    }
    Sheet(onDismiss, text(R.string.import_title)) {
        Group {
            row {
                LinkRow(
                    text(R.string.import_clipboard),
                    {
                        scope.launch {
                            val clip = clipboard.getClipEntry()?.clipData
                            val content = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
                            if (content.isNullOrBlank()) {
                                notify(context.string(R.string.import_clipboard_empty))
                            } else {
                                onContent(content.toString())
                            }
                            onDismiss()
                        }
                    },
                    shape = it,
                    supporting = text(R.string.import_clipboard_desc),
                    icon = R.drawable.ic_content_paste,
                )
            }
            row {
                LinkRow(
                    text(R.string.import_link),
                    {
                        onDismiss()
                        onLink()
                    },
                    shape = it,
                    supporting = text(R.string.import_link_desc),
                    icon = R.drawable.ic_link,
                )
            }
            row {
                LinkRow(
                    text(R.string.import_scan),
                    {
                        onDismiss()
                        onScan()
                    },
                    shape = it,
                    icon = R.drawable.ic_qr_code_scanner,
                )
            }
            row {
                LinkRow(
                    text(R.string.import_file),
                    { file.launch(arrayOf("*/*")) },
                    shape = it,
                    supporting = text(R.string.import_file_desc),
                    icon = R.drawable.ic_folder_open,
                )
            }
        }
    }
}

/**
 * Takes text from the clipboard, a code, a file or another app, says what it
 * is, and asks before anything is stored.
 */
@Composable
fun ImportHandler(content: String?, onSubscription: (url: String, name: String) -> Unit, onFinished: () -> Unit) {
    if (content == null) return
    val context = LocalContext.current
    val notify = LocalNotify.current
    val actions = rememberActions()
    var nodes by remember(content) { mutableStateOf<ImportPreview.Nodes?>(null) }
    LaunchedEffect(content) {
        when (val preview = actions.attempt { inspectImport(content) }) {
            is ImportPreview.Subscription -> {
                onSubscription(preview.url, preview.name)
                onFinished()
            }
            is ImportPreview.Nodes -> nodes = preview
            ImportPreview.Unrecognized, null -> {
                notify(context.string(R.string.import_unrecognized))
                onFinished()
            }
        }
    }
    val found = nodes ?: return
    val done = {
        notify(context.string(R.string.import_done))
        onFinished()
    }
    Sheet(onFinished, plural(R.plurals.import_found_nodes, found.count.toInt())) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            Text(
                found.names.take(6).joinToString("\n") + if (found.count > 6u) "\n…" else "",
                Modifier.padding(horizontal = Space.sm),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (found.skipped > 0u) {
                Text(
                    plural(R.plurals.import_skipped, found.skipped.toInt()),
                    Modifier.padding(horizontal = Space.sm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Button({ actions.run(done) { addNodes(content) } }, Modifier.fillMaxWidth()) {
                    Text(text(R.string.import_as_local))
                }
                if (found.count > 1u) {
                    val draft = SubscriptionDraft(
                        name = text(R.string.nodes_local),
                        autoUpdate = false,
                        route = UpdateRoute.AUTO,
                    )
                    OutlinedButton({ actions.run(done) { saveSubscription(draft, content) } }, Modifier.fillMaxWidth()) {
                        Text(text(R.string.import_as_subscription))
                    }
                }
            }
        }
    }
}
