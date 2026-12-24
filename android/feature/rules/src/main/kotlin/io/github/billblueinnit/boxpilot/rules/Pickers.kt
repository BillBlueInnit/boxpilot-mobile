package io.github.billblueinnit.boxpilot.rules

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RadioRow
import io.github.billblueinnit.boxpilot.design.SearchField
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.targetText
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.vpn.InstalledApp
import io.github.billblueinnit.boxpilot.vpn.PerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ServicePicker(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val engine = LocalEngine.current
    val services by produceState(emptyList<String>()) { value = engine.call { serviceNames() } }
    Sheet(onDismiss, text(R.string.match_choose_service)) {
        Group {
            for (service in services) {
                row { shape ->
                    RadioRow(
                        service,
                        service == current,
                        {
                            onPick(service)
                            onDismiss()
                        },
                        shape = shape,
                    )
                }
            }
        }
    }
}

@Composable
internal fun rememberInstalledApps(): List<InstalledApp>? {
    val context = LocalContext.current
    val apps by produceState<List<InstalledApp>?>(null) {
        value = withContext(Dispatchers.IO) { PerApp.installed(context) }
    }
    return apps
}

@Composable
internal fun AppIcon(packageName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) { context.appIcon(packageName)?.toBitmap(96, 96)?.asImageBitmap() }
    }
    val image = icon
    if (image != null) {
        Image(image, null, modifier.size(36.dp))
    } else {
        androidx.compose.foundation.layout.Spacer(modifier.size(36.dp))
    }
}

/** One or more apps; the value holds their packages, as the core matches them. */
@Composable
internal fun AppPicker(current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val apps = rememberInstalledApps()
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by remember {
        mutableStateOf(current.split(',').map(String::trim).filter(String::isNotEmpty).toSet())
    }
    val shown = apps.orEmpty().filter {
        query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
    }
    Sheet(onDismiss, text(R.string.match_choose_app), scrolls = false) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
            SearchField(query, { query = it }, text(R.string.set_per_app_search))
            LazyColumn(
                Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(GroupGap),
                contentPadding = PaddingValues(bottom = Space.sm),
            ) {
                itemsIndexed(shown, key = { _, app -> app.packageName }) { index, app ->
                    val on = app.packageName in chosen
                    ListRow(
                        app.label,
                        shape = groupShape(index, shown.size),
                        supporting = app.packageName,
                        supportingLines = 1,
                        selected = on,
                        checked = on,
                        onClick = { chosen = if (on) chosen - app.packageName else chosen + app.packageName },
                        leading = { AppIcon(app.packageName) },
                        trailing = { Checkbox(on, null) },
                    )
                }
            }
            Button(
                {
                    onPick(chosen.joinToString(", "))
                    onDismiss()
                },
                Modifier.fillMaxWidth(),
                enabled = chosen.isNotEmpty(),
            ) { Text(text(R.string.action_done)) }
        }
    }
}

/** Where a rule-set or text rule sends its matches; [own] is its own group, which cannot be the exit. */
@Composable
internal fun TargetRow(target: String, onChoose: (String) -> Unit, shape: Shape, own: String? = null) {
    val groups by LocalEngine.current.groups.collectAsStateWithLifecycle()
    val fixed = listOf(
        Choice("proxy", text(R.string.exit_proxy)),
        Choice("direct", text(R.string.exit_direct)),
        Choice("reject", text(R.string.exit_block)),
    )
    val named = (groups.map { it.tag } - setOf("Proxy", own.orEmpty()) + target).distinct()
        .filter { tag -> fixed.none { it.value == tag } }
    MenuRow(text(R.string.sets_target), target, fixed + named.map { Choice(it, targetText(it)) }, onChoose, shape = shape)
}
