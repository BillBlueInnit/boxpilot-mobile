package io.github.billblueinnit.boxpilot.rules

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.FormField
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupFooter
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.GroupTitle
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.SwitchRow
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.intervalText
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.targetText
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.InvalidInput
import io.github.billblueinnit.boxpilot.ffi.RuleFormat
import io.github.billblueinnit.boxpilot.ffi.RuleSetDraft
import io.github.billblueinnit.boxpilot.ffi.RuleSetInfo
import io.github.billblueinnit.boxpilot.ffi.ServiceCategory
import io.github.billblueinnit.boxpilot.ffi.ServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun RuleSetsScreen(
    onBack: () -> Unit,
    onLibrary: () -> Unit,
    onEdit: (id: String?, source: String?) -> Unit,
) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val actions = rememberActions()
    val notify = LocalNotify.current
    val scope = rememberCoroutineScope()
    val revision by engine.routingRevision.collectAsStateWithLifecycle()
    val sets by produceState<List<RuleSetInfo>?>(null, revision) { value = engine.call { ruleSets() } }
    var adding by remember { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // The engine reads local rule-sets again on every update, so it needs a copy it owns.
            val copy = withContext(Dispatchers.IO) {
                runCatching {
                    val folder = File(context.filesDir, "BoxPilot/imported").apply { mkdirs() }
                    val name = uri.lastPathSegment.orEmpty().substringAfterLast('/').substringAfterLast(':')
                        .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").takeLast(60).ifEmpty { "rules.list" }
                    File(folder, "${System.currentTimeMillis()}-$name").also { target ->
                        context.contentResolver.openInputStream(uri)!!.use { it.copyTo(target.outputStream()) }
                    }
                }.getOrNull()
            }
            if (copy != null) onEdit(null, copy.path) else notify(context.getString(R.string.error_content))
        }
    }
    DetailScreen(
        text(R.string.rules_sets),
        onBack,
        actions = {
            if (!sets.isNullOrEmpty()) {
                ActionIcon(R.drawable.ic_refresh, text(R.string.sets_update_all), { actions.run { updateRuleSets(emptyList()) } })
            }
            Box {
                ActionIcon(R.drawable.ic_add, text(R.string.action_add), { adding = true })
                DropdownMenu(adding, { adding = false }, shape = MaterialTheme.shapes.large) {
                    @Composable
                    fun entry(label: Int, icon: Int, onClick: () -> Unit) = DropdownMenuItem(
                        { Text(text(label)) },
                        {
                            adding = false
                            onClick()
                        },
                        leadingIcon = { Icon(painterResource(icon), null) },
                    )
                    entry(R.string.sets_add_link, R.drawable.ic_link) { onEdit(null, null) }
                    entry(R.string.sets_add_file, R.drawable.ic_folder_open) { file.launch(arrayOf("*/*")) }
                    entry(R.string.sets_import_acl, R.drawable.ic_download) { importing = true }
                }
            }
        },
    ) { padding ->
        PageList(padding, spacing = Arrangement.Top) {
            item(key = "library") {
                LinkRow(
                    text(R.string.sets_library),
                    onLibrary,
                    Modifier.padding(bottom = Space.lg),
                    icon = R.drawable.ic_category,
                )
            }
            val items = sets.orEmpty()
            if (sets != null && items.isEmpty()) {
                item(key = "empty") { EmptyState(R.drawable.ic_category, text(R.string.sets_empty)) }
            }
            if (items.isNotEmpty()) item(key = "title") { GroupTitle(text(R.string.sets_mine)) }
            itemsIndexed(items, key = { _, set -> set.id }) { index, set ->
                RuleSetRow(
                    set,
                    { onEdit(set.id, null) },
                    { on -> actions.run { setRuleSetsEnabled(listOf(set.id), on) } },
                    Modifier
                        .animateItem()
                        .padding(bottom = if (index < items.lastIndex) GroupGap else 0.dp),
                    groupShape(index, items.size),
                )
            }
            if (items.isNotEmpty()) item(key = "order") { GroupFooter(text(R.string.sets_order)) }
        }
    }
    if (importing) AclSheet { importing = false }
}

@Composable
private fun RuleSetRow(
    set: RuleSetInfo,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape,
) {
    val name = set.name
    ListRow(
        name,
        modifier,
        shape,
        supporting = set.lastError ?: listOfNotNull(
            if (set.ownGroup) text(R.string.sets_own_group) else targetText(set.target),
            when {
                set.lastUpdate == null -> text(R.string.time_never)
                else -> set.ruleCount?.let { plural(R.plurals.count_rules, it.toInt()) }
            },
        ).joinToString(" · "),
        supportingColor = if (set.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        supportingLines = 2,
        onClick = onClick,
        trailing = {
            if (set.updating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Switch(set.enabled, onToggle, Modifier.semantics { contentDescription = name })
        },
    )
}

@Composable
private fun AclSheet(onDismiss: () -> Unit) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val notify = LocalNotify.current
    val scope = rememberCoroutineScope()
    var source by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Sheet(onDismiss, text(R.string.sets_import_acl)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            FormField(
                source,
                {
                    source = it
                    error = null
                },
                text(R.string.sets_source),
                hint = text(R.string.sets_import_acl_desc),
                error = error,
                singleLine = false,
                keyboard = KeyboardType.Uri,
            )
            Button(
                {
                    busy = true
                    scope.launch {
                        try {
                            val count = engine.call { importAcl(source) }.toInt()
                            notify(context.resources.getQuantityString(R.plurals.sets_imported, count, count))
                            onDismiss()
                        } catch (e: EngineException) {
                            error = context.describe(e)
                        } finally {
                            busy = false
                        }
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = source.isNotBlank() && !busy,
            ) { Text(text(R.string.action_add)) }
        }
    }
}

@Composable
fun RuleSetEditScreen(id: String?, source: String?, onEditSource: (String) -> Unit, onClose: () -> Unit) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val actions = rememberActions()
    val scope = rememberCoroutineScope()
    var set by retain { mutableStateOf<RuleSetInfo?>(null) }
    var draft by retain { mutableStateOf<RuleSetDraft?>(null) }
    var problem by retain { mutableStateOf<Pair<InvalidInput?, String>?>(null) }
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        if (draft != null) return@LaunchedEffect
        if (id == null) {
            val name = source?.let { File(it).name.substringAfter('-').substringBeforeLast('.') }.orEmpty()
            draft = RuleSetDraft(name = name, source = source.orEmpty(), format = RuleFormat.AUTO, target = "proxy")
            return@LaunchedEffect
        }
        val found = engine.call { ruleSets().firstOrNull { it.id == id } }
        if (found == null) onClose()
        set = found
        draft = found?.let {
            RuleSetDraft(it.id, it.name, it.source, it.format, it.target, it.intervalHours, it.ownGroup)
        }
    }
    val current = draft
    val edit = { change: RuleSetDraft.() -> RuleSetDraft ->
        draft = draft?.change()
        problem = null
    }
    val remote = current?.source.orEmpty().let { it.isEmpty() || it.startsWith("http") } || source == null && id == null
    DetailScreen(
        text(if (id == null) R.string.sets_new else R.string.sets_edit),
        onClose,
        closes = true,
        actions = {
            if (id != null) ActionIcon(R.drawable.ic_delete, text(R.string.action_delete), { deleting = true })
            TextButton(
                {
                    val wanted = current ?: return@TextButton
                    scope.launch {
                        try {
                            engine.call { saveRuleSet(wanted) }
                            onClose()
                        } catch (e: EngineException) {
                            problem = (e as? EngineException.Invalid)?.kind to context.describe(e)
                        }
                    }
                },
                enabled = current != null,
            ) { Text(text(R.string.action_save)) }
        },
    ) { padding ->
        if (current == null) return@DetailScreen
        PageList(padding) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    FormField(
                        current.name,
                        { edit { copy(name = it) } },
                        text(R.string.sub_name),
                        error = problem?.takeIf { it.first == InvalidInput.NAME }?.second,
                    )
                    if (remote) {
                        FormField(
                            current.source,
                            { edit { copy(source = it) } },
                            text(R.string.sets_source),
                            error = problem?.takeIf { it.first == InvalidInput.URL }?.second,
                            keyboard = KeyboardType.Uri,
                        )
                    }
                    problem?.takeIf { it.first == null }?.let {
                        Text(it.second, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item {
                Group {
                    row { shape ->
                        TargetRow(
                            current.target,
                            { edit { copy(target = it, ownGroup = ownGroup && it != "reject") } },
                            shape,
                            set?.name,
                        )
                    }
                    if (current.target != "reject") {
                        row { shape ->
                            SwitchRow(
                                text(R.string.sets_own_group),
                                current.ownGroup,
                                { edit { copy(ownGroup = it) } },
                                shape = shape,
                                supporting = text(R.string.sets_own_group_desc),
                            )
                        }
                    }
                }
            }
            item {
                Group {
                    row { shape ->
                        MenuRow(
                            text(R.string.sets_format),
                            current.format,
                            listOf(
                                Choice(RuleFormat.AUTO, text(R.string.sets_format_auto)),
                                Choice(RuleFormat.SING_BOX_BINARY, "sing-box .srs"),
                                Choice(RuleFormat.SING_BOX_SOURCE, "sing-box .json"),
                                Choice(RuleFormat.CLASH, "Clash / ACL4SSR"),
                                Choice(RuleFormat.CLASH_DOMAIN, "Clash domain"),
                                Choice(RuleFormat.CLASH_IP_CIDR, "Clash ipcidr"),
                            ),
                            { edit { copy(format = it) } },
                            shape = shape,
                        )
                    }
                    if (remote) {
                        row { shape ->
                            MenuRow(
                                text(R.string.sub_interval),
                                current.intervalHours,
                                (listOf(0u, 6u, 12u, 24u, 72u, 168u) + current.intervalHours).distinct().sorted().map {
                                    Choice(it, if (it == 0u) text(R.string.label_off) else intervalText(it.toInt() * 60))
                                },
                                { edit { copy(intervalHours = it) } },
                                shape = shape,
                            )
                        }
                    }
                    if (id != null && set?.editable == true) {
                        row { shape -> LinkRow(text(R.string.sets_edit_content), { onEditSource(id) }, shape = shape) }
                    }
                }
            }
        }
    }
    if (deleting && id != null) {
        ConfirmDialog(
            text(R.string.sets_delete_title, set?.name.orEmpty()),
            text(R.string.action_delete),
            { actions.run(onClose) { removeRuleSets(listOf(id)) } },
            { deleting = false },
            destructive = true,
        )
    }
}

@Composable
fun ServiceLibraryScreen(onBack: () -> Unit) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val revision by engine.routingRevision.collectAsStateWithLifecycle()
    val services by produceState(emptyList<ServiceInfo>(), revision) { value = engine.call { services() } }
    DetailScreen(text(R.string.sets_library), onBack) { padding ->
        PageList(padding) {
            for (category in ServiceCategory.entries) {
                val items = services.filter { it.category == category }
                if (items.isEmpty()) continue
                item(key = category) {
                    val title = when (category) {
                        ServiceCategory.AI_DEV -> R.string.category_ai
                        ServiceCategory.STREAMING -> R.string.category_streaming
                        ServiceCategory.SOCIAL_GAMING -> R.string.category_social
                        ServiceCategory.DOMESTIC_PLATFORMS -> R.string.category_domestic
                        ServiceCategory.GENERAL -> R.string.category_general
                    }
                    Group(title = text(title)) {
                        for (service in items) {
                            row { shape ->
                                SwitchRow(
                                    service.name,
                                    service.added,
                                    { on -> actions.run { setServiceAdded(service.id, on) } },
                                    shape = shape,
                                    supporting = targetText(service.defaultTarget),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
