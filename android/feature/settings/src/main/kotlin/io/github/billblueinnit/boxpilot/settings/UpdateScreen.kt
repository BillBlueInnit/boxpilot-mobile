package io.github.billblueinnit.boxpilot.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.Bytes
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.SwitchRow
import io.github.billblueinnit.boxpilot.design.open
import io.github.billblueinnit.boxpilot.design.openUrl
import io.github.billblueinnit.boxpilot.design.relativeTime
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.signals
import io.github.billblueinnit.boxpilot.design.tabular
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.UpdateDownload
import io.github.billblueinnit.boxpilot.ffi.UpdateInfo
import kotlinx.coroutines.launch
import java.io.File

/** Where a downloaded package waits; [io.github.billblueinnit.boxpilot.vpn.UpdateReceiver] empties it. */
private val Context.updateFolder get() = File(cacheDir, "updates")

/** Hands the package to the system, which asks the user and accepts only our own signature. */
private fun Context.install(path: String) = open(
    Intent(Intent.ACTION_VIEW)
        .setDataAndType(
            FileProvider.getUriForFile(this, "$packageName.files", File(path)),
            "application/vnd.android.package-archive",
        )
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
)

@Composable
fun UpdateScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = LocalEngine.current
    val notify = LocalNotify.current
    val actions = rememberActions()
    val scope = rememberCoroutineScope()
    val updates by engine.updates.collectAsStateWithLifecycle()
    // One tap downloads and installs: the installer follows by itself.
    var wanted by retain { mutableStateOf(false) }
    val ready = (updates?.download as? UpdateDownload.Ready)?.path
    LaunchedEffect(ready, wanted) {
        if (ready != null && wanted) {
            wanted = false
            context.install(ready)
        }
    }
    val failed = text(R.string.upd_failed)
    val check: () -> Unit = {
        scope.launch {
            try {
                engine.call { checkForUpdate() }
            } catch (_: EngineException) {
                notify(failed)
            }
        }
    }
    val get: () -> Unit = {
        wanted = true
        // The system may have cleared the cache since.
        if (ready == null || !File(ready).exists()) actions.run { downloadUpdate(context.updateFolder.path) }
    }
    DetailScreen(text(R.string.upd_title), onBack) { padding ->
        val info = updates
        if (info == null) {
            Loading()
            return@DetailScreen
        }
        val newer = info.available
        PageList(padding) {
            item(key = "status") {
                Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    ListRow(
                        if (newer != null) text(R.string.upd_available, newer.version) else text(R.string.upd_latest),
                        supporting = text(R.string.upd_current, info.current) + "\n" +
                            text(R.string.upd_checked, relativeTime(info.lastCheck)),
                        leading = {
                            if (newer != null) {
                                RowIcon(R.drawable.ic_system_update, MaterialTheme.colorScheme.primary)
                            } else {
                                RowIcon(R.drawable.ic_check_circle, MaterialTheme.signals.good)
                            }
                        },
                    )
                    when {
                        newer == null -> Button(check, Modifier.fillMaxWidth(), enabled = !info.checking) {
                            Text(text(if (info.checking) R.string.upd_checking else R.string.upd_check))
                        }
                        newer.downloadable -> Download(info.download, get) { actions.run { cancelUpdate() } }
                    }
                }
            }
            if (newer != null) {
                item(key = "changes") {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                        if (newer.changes.isNotEmpty()) Changes(newer.changes)
                        LinkRow(text(R.string.upd_page), { context.openUrl(newer.page) }, icon = R.drawable.ic_open_in_new)
                    }
                }
            }
            item(key = "automatic") { Automatic(info) { on -> actions.run { setAutomaticUpdates(on) } } }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Download(state: UpdateDownload, onGet: () -> Unit, onCancel: () -> Unit) {
    if (state is UpdateDownload.Running) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (state.total > 0uL) {
                LinearWavyProgressIndicator(
                    { (state.received.toDouble() / state.total.toDouble()).toFloat() },
                    Modifier.fillMaxWidth(),
                )
            } else {
                LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text(R.string.upd_progress, Bytes.size(state.received), if (state.total > 0uL) Bytes.size(state.total) else "…"),
                    Modifier
                        .weight(1f)
                        .padding(start = Space.sm),
                    style = MaterialTheme.typography.bodyMedium.tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onCancel) { Text(text(R.string.action_cancel)) }
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (state is UpdateDownload.Failed) {
            Text(
                if (state.damaged) text(R.string.upd_damaged) else "${text(R.string.upd_get_failed)}\n${state.detail}",
                Modifier.padding(horizontal = Space.lg),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                maxLines = 5,
            )
        }
        Button(onGet, Modifier.fillMaxWidth()) {
            Text(text(if (state is UpdateDownload.Ready) R.string.upd_install else R.string.upd_get))
        }
    }
}

@Composable
private fun Changes(changes: List<String>) = Group(title = text(R.string.upd_changes)) {
    row { shape ->
        Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceBright) {
            Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                for (change in changes) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Text("•", style = MaterialTheme.typography.bodyMedium)
                        Text(change, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun Automatic(info: UpdateInfo, onChange: (Boolean) -> Unit) = Group {
    row { shape ->
        SwitchRow(
            text(R.string.upd_auto),
            info.automatic,
            onChange,
            shape = shape,
            supporting = text(R.string.upd_auto_desc),
        )
    }
}
