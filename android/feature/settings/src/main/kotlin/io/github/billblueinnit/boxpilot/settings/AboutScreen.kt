package io.github.billblueinnit.boxpilot.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.Plane
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RowValue
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.openUrl
import io.github.billblueinnit.boxpilot.design.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val REPOSITORY = "https://github.com/BillBlueInnit/boxpilot-mobile"

@Composable
fun AboutScreen(onBack: () -> Unit, onLicenses: () -> Unit) {
    val context = LocalContext.current
    val overview by LocalEngine.current.overview.collectAsStateWithLifecycle()
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    DetailScreen(text(R.string.set_about), onBack) { padding ->
        PageList(padding) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = Space.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.lg),
                ) {
                    Plane(MaterialTheme.colorScheme.primary, Modifier.size(64.dp))
                    Text("BoxPilot", style = MaterialTheme.typography.headlineSmall)
                }
            }
            item {
                Group {
                    row { ListRow(text(R.string.set_version), shape = it, trailing = { RowValue(version) }) }
                    row {
                        ListRow(text(R.string.set_core_version), shape = it, trailing = {
                            RowValue(overview?.coreVersion.orEmpty())
                        })
                    }
                }
            }
            item {
                Group {
                    row { LinkRow(text(R.string.set_source_code), { context.openUrl(REPOSITORY) }, shape = it, icon = R.drawable.ic_open_in_new) }
                    row { LinkRow(text(R.string.set_licenses), onLicenses, shape = it, icon = R.drawable.ic_license) }
                }
            }
        }
    }
}

@Serializable
private data class Component(val name: String, val version: String = "", val license: String, val url: String = "", val text: Int = -1)

@Serializable
private data class Licenses(val components: List<Component>, val texts: List<String>)

/** The file says more than this page shows. */
private val LicenseList = Json { ignoreUnknownKeys = true }

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val licenses by produceState<Licenses?>(null) {
        value = withContext(Dispatchers.IO) {
            LicenseList.decodeFromString<Licenses>(context.assets.open("licenses.json").bufferedReader().use { it.readText() })
        }
    }
    var shown by remember { mutableStateOf<Component?>(null) }
    DetailScreen(text(R.string.set_licenses), onBack) { padding ->
        val items = licenses?.components
        if (items == null) {
            Loading()
            return@DetailScreen
        }
        PageList(padding, spacing = Arrangement.spacedBy(GroupGap)) {
            itemsIndexed(items) { index, item ->
                ListRow(
                    item.name,
                    shape = groupShape(index, items.size),
                    supporting = listOf(item.version, item.license).filter { it.isNotEmpty() }.joinToString(" · "),
                    supportingLines = 1,
                    onClick = { if (item.text >= 0) shown = item else if (item.url.isNotEmpty()) context.openUrl(item.url) },
                )
            }
        }
    }
    shown?.let { item ->
        Sheet({ shown = null }, item.name) {
            Text(
                licenses?.texts?.getOrNull(item.text).orEmpty(),
                Modifier.padding(horizontal = Space.sm),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}
