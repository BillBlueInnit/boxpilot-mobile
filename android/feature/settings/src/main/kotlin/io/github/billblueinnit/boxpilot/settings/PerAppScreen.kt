package io.github.billblueinnit.boxpilot.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RadioRow
import io.github.billblueinnit.boxpilot.design.SearchField
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.vpn.InstalledApp
import io.github.billblueinnit.boxpilot.vpn.PerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PerAppScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = LocalEngine.current
    val initial = remember { PerApp.read(context) }
    var selection by remember { mutableStateOf(initial) }
    val latest by rememberUpdatedState(selection)
    var query by rememberSaveable { mutableStateOf("") }
    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) { PerApp.installed(context) }
    }
    // Saved at once, applied on the way out: every reload drops the open connections.
    var applied by remember { mutableStateOf(initial) }
    LifecycleStartEffect(Unit) {
        onStopOrDispose {
            if (latest != applied) {
                applied = latest
                engine.peek()?.reload()
            }
        }
    }
    val change = { next: PerApp.Selection ->
        selection = next
        PerApp.save(context, next)
    }
    DetailScreen(text(R.string.set_per_app), onBack) { padding ->
        // Chosen apps first, in the order they had when the page opened.
        val ordered = apps.orEmpty().sortedByDescending { it.packageName in initial.packages }
        val shown = ordered.filter {
            query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
        }
        PageList(padding, spacing = Arrangement.spacedBy(GroupGap)) {
            item(key = "mode") {
                Group(Modifier.padding(bottom = Space.lg), footer = text(R.string.set_per_app_applied)) {
                    fun mode(mode: PerApp.Mode, title: Int, description: Int?) = row { shape ->
                        RadioRow(
                            text(title),
                            selection.mode == mode,
                            { change(selection.copy(mode = mode)) },
                            shape = shape,
                            supporting = description?.let { text(it) },
                        )
                    }
                    mode(PerApp.Mode.ALL, R.string.set_per_app_all, null)
                    mode(PerApp.Mode.INCLUDE, R.string.set_per_app_include, R.string.set_per_app_include_desc)
                    mode(PerApp.Mode.EXCLUDE, R.string.set_per_app_exclude, R.string.set_per_app_exclude_desc)
                }
            }
            if (selection.mode != PerApp.Mode.ALL) {
                item(key = "search") {
                    SearchField(query, { query = it }, text(R.string.set_per_app_search), Modifier.padding(bottom = Space.md))
                }
                itemsIndexed(shown, key = { _, app -> app.packageName }, contentType = { _, _ -> "app" }) { index, app ->
                    val on = app.packageName in selection.packages
                    ListRow(
                        app.label,
                        shape = groupShape(index, shown.size),
                        supporting = app.packageName,
                        supportingLines = 1,
                        checked = on,
                        onClick = {
                            val packages = if (on) selection.packages - app.packageName else selection.packages + app.packageName
                            change(selection.copy(packages = packages))
                        },
                        leading = { AppIcon(app.packageName) },
                        trailing = { Checkbox(on, null) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    val image = icon
    if (image != null) Image(image, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
}
