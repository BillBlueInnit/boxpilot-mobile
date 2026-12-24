package io.github.billblueinnit.boxpilot.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.ResetScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun DataScreen(onBack: () -> Unit, onConfig: () -> Unit) {
    val context = LocalContext.current
    val engine = LocalEngine.current
    val notify = LocalNotify.current
    val actions = rememberActions()
    val scope = rememberCoroutineScope()
    var warning by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<Uri?>(null) }
    var resetting by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf(ResetScope(false, false, false, false)) }
    val messages = object {
        val saved = text(R.string.set_backup_done)
        val restored = text(R.string.set_restore_done)
        val deleted = text(R.string.set_reset_done)
        val failed = text(R.string.error_storage)
        val invalid = text(R.string.error_backup)
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val backup = actions.attempt { exportBackup() } ?: return@launch
            val written = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(backup) } }.isSuccess
            }
            notify(if (written) messages.saved else messages.failed)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { restoring = it }

    DetailScreen(text(R.string.set_data), onBack) { padding ->
        PageList(padding) {
            item {
                Group {
                    row {
                        LinkRow(
                            text(R.string.set_backup),
                            { warning = true },
                            shape = it,
                            supporting = text(R.string.set_backup_desc),
                            icon = R.drawable.ic_upload,
                        )
                    }
                    row {
                        LinkRow(
                            text(R.string.set_restore),
                            { open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
                            shape = it,
                            supporting = text(R.string.set_restore_desc),
                            icon = R.drawable.ic_download,
                        )
                    }
                    row {
                        LinkRow(text(R.string.set_config), onConfig, shape = it, icon = R.drawable.ic_article)
                    }
                }
            }
            item {
                Column {
                    Group(title = text(R.string.set_reset), footer = text(R.string.set_reset_desc)) {
                        fun part(title: Int, on: Boolean, toggle: () -> Unit) = row { shape ->
                            ListRow(text(title), shape = shape, checked = on, onClick = toggle, leading = { Checkbox(on, null) })
                        }
                        part(R.string.set_reset_settings, choice.settings) { choice = choice.copy(settings = !choice.settings) }
                        part(R.string.set_reset_subscriptions, choice.subscriptions) {
                            choice = choice.copy(subscriptions = !choice.subscriptions)
                        }
                        part(R.string.set_reset_rule_sets, choice.ruleSets) { choice = choice.copy(ruleSets = !choice.ruleSets) }
                        part(R.string.set_reset_caches, choice.caches) { choice = choice.copy(caches = !choice.caches) }
                    }
                    Button(
                        { resetting = true },
                        Modifier.fillMaxWidth(),
                        enabled = choice.settings || choice.subscriptions || choice.ruleSets || choice.caches,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) { Text(text(R.string.action_reset)) }
                }
            }
        }
    }
    if (warning) {
        ConfirmDialog(
            text(R.string.set_backup),
            text(R.string.action_continue),
            { save.launch("BoxPilot-${LocalDate.now()}.json") },
            { warning = false },
            body = text(R.string.set_backup_warning),
        )
    }
    restoring?.let { uri ->
        ConfirmDialog(
            text(R.string.set_restore_title),
            text(R.string.set_restore),
            {
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) {
                        runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull()
                    }
                    if (bytes == null) {
                        notify(messages.invalid)
                    } else if (actions.attempt { stageRestore(bytes) } != null) {
                        engine.reopen()
                        notify(messages.restored)
                    }
                }
            },
            { restoring = null },
            body = text(R.string.set_restore_body),
        )
    }
    if (resetting) {
        ConfirmDialog(
            text(R.string.set_reset_title),
            text(R.string.action_reset),
            {
                scope.launch {
                    engine.reset(choice)
                    choice = ResetScope(false, false, false, false)
                    notify(messages.deleted)
                }
            },
            { resetting = false },
            body = text(R.string.set_reset_body),
            destructive = true,
        )
    }
}

/** The configuration the core receives, for checking and bug reports. */
@Composable
fun ConfigScreen(onBack: () -> Unit) {
    val engine = LocalEngine.current
    val config by produceState("") { value = engine.call { previewConfig() } }
    DetailScreen(text(R.string.set_config), onBack) { padding ->
        PageList(padding) {
            item {
                Text(
                    text(R.string.set_config_warning),
                    Modifier.padding(horizontal = Space.sm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            // One text of a few thousand lines cannot be laid out at once.
            val parts = config.lines().chunked(100)
            items(parts.size) { index ->
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceBright) {
                    SelectionContainer {
                        Text(
                            parts[index].joinToString("\n"),
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(Space.md),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
