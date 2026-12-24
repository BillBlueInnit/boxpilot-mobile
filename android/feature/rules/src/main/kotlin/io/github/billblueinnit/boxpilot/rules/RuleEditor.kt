package io.github.billblueinnit.boxpilot.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.FormField
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupTitle
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalCapabilities
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.NodePickerSheet
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RadioRow
import io.github.billblueinnit.boxpilot.design.Segments
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.SwitchRow
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.description
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.CandidatePool
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.ExitPolicy
import io.github.billblueinnit.boxpilot.ffi.FailurePolicy
import io.github.billblueinnit.boxpilot.ffi.MatchCondition
import io.github.billblueinnit.boxpilot.ffi.MatchKind
import io.github.billblueinnit.boxpilot.ffi.NodeQuery
import io.github.billblueinnit.boxpilot.ffi.NodeScope
import io.github.billblueinnit.boxpilot.ffi.NodeSort
import io.github.billblueinnit.boxpilot.ffi.RuleDraft
import io.github.billblueinnit.boxpilot.ffi.Strategy
import kotlinx.coroutines.launch

/** What a rule starts from: nothing, a service, or a connection's host. */
private fun newRule(kind: MatchKind, value: String) = RuleDraft(
    conditions = listOf(MatchCondition(kind, value)),
    exit = ExitPolicy.Proxy,
    onFailure = FailurePolicy.BLOCK,
)

@Composable
fun RuleEditorScreen(
    id: String?,
    service: String?,
    host: String?,
    onClose: () -> Unit,
) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val actions = rememberActions()
    val scope = rememberCoroutineScope()
    val routing by engine.routing.collectAsStateWithLifecycle()
    var draft by retain { mutableStateOf<RuleDraft?>(null) }
    var error by retain { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (draft != null) return@LaunchedEffect
        draft = when {
            id != null -> engine.call { routing().rules.firstOrNull { it.draft.id == id }?.draft }
            service != null -> newRule(MatchKind.SERVICE, service)
            host != null -> {
                val address = host.trim('[', ']')
                val isAddress = address.contains(':') || address.all { it.isDigit() || it == '.' }
                if (isAddress) {
                    newRule(MatchKind.ADDRESS, address)
                } else {
                    // The whole site is what people mean; the exact host is one edit away.
                    newRule(MatchKind.DOMAIN_SUFFIX, engine.call { baseDomain(address) } ?: address)
                }
            }
            else -> newRule(MatchKind.SERVICE, "")
        }
        if (draft == null) onClose()
    }

    val edit = { change: RuleDraft.() -> RuleDraft ->
        draft = draft?.change()
        error = null
    }
    val current = draft
    DetailScreen(
        title = text(if (id == null) R.string.rule_new else R.string.rule_edit),
        onBack = onClose,
        closes = true,
        actions = {
            if (id != null) ActionIcon(R.drawable.ic_delete, text(R.string.action_delete), { deleting = true })
            TextButton(
                {
                    val wanted = current ?: return@TextButton
                    if (wanted.conditions.any { it.value.isBlank() }) {
                        error = context.getString(R.string.error_condition)
                        return@TextButton
                    }
                    saving = true
                    scope.launch {
                        try {
                            engine.call { saveRule(wanted) }
                            onClose()
                        } catch (e: EngineException) {
                            error = context.describe(e)
                        } finally {
                            saving = false
                        }
                    }
                },
                enabled = current != null && !saving,
            ) { Text(text(R.string.action_save)) }
        },
    ) { padding ->
        if (current == null) {
            Loading()
            return@DetailScreen
        }
        PageList(padding) {
            error?.let { message ->
                item(key = "error") {
                    Surface(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(message, Modifier.padding(Space.lg), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(key = "match") { Conditions(current, edit) }
            item(key = "exit") {
                ExitChoice(current, routing?.pools.orEmpty().isNotEmpty(), edit)
            }
            if (current.exit is ExitPolicy.Node || current.exit is ExitPolicy.Automatic || current.exit is ExitPolicy.SharedPool || current.exit is ExitPolicy.Group) {
                if (current.conditions.none { it.kind.textOnly }) {
                    item(key = "failure") {
                        Group {
                            row { shape ->
                                MenuRow(
                                    text(R.string.rule_failure),
                                    current.onFailure,
                                    FailurePolicy.entries.map { Choice(it, text(it.label), text(it.description)) },
                                    { edit { copy(onFailure = it) } },
                                    shape = shape,
                                    supporting = text(current.onFailure.description),
                                    icon = R.drawable.ic_shield,
                                )
                            }
                        }
                    }
                }
            }
            if (id != null) {
                item(key = "enabled") {
                    val reserves = (current.exit as? ExitPolicy.Node)?.dedicated == true
                    Group {
                        row { shape ->
                            SwitchRow(
                                text(R.string.rule_enabled),
                                current.enabled,
                                { edit { copy(enabled = it) } },
                                shape = shape,
                                supporting = text(R.string.rule_disabled_reserved).takeIf { reserves && !current.enabled },
                            )
                        }
                    }
                }
            }
        }
    }
    if (deleting && id != null) {
        ConfirmDialog(
            text(R.string.rule_delete_title),
            text(R.string.action_delete),
            { actions.run(onClose) { removeRule(id) } },
            { deleting = false },
            destructive = true,
        )
    }
}

@Composable
private fun Conditions(draft: RuleDraft, edit: (RuleDraft.() -> RuleDraft) -> Unit) {
    val textOnly = draft.conditions.any { it.kind.textOnly }
    Column {
        GroupTitle(text(R.string.rule_match))
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            draft.conditions.forEachIndexed { index, condition ->
                ConditionCard(
                    condition,
                    removable = draft.conditions.size > 1,
                    // The core's text rules hold a single condition.
                    offerTextOnly = draft.conditions.size == 1,
                    onChange = { changed ->
                        edit {
                            val next = conditions.toMutableList().also { it[index] = changed }
                            copy(
                                conditions = next,
                                exit = if (changed.kind.textOnly && (exit is ExitPolicy.SharedPool || (exit as? ExitPolicy.Node)?.dedicated == true)) {
                                    ExitPolicy.Proxy
                                } else {
                                    exit
                                },
                            )
                        }
                    },
                    onRemove = { edit { copy(conditions = conditions.filterIndexed { i, _ -> i != index }) } },
                )
            }
            if (draft.conditions.size > 1) {
                Segments(
                    draft.matchAll,
                    listOf(Choice(true, text(R.string.rule_match_all)), Choice(false, text(R.string.rule_match_any))),
                    { edit { copy(matchAll = it) } },
                )
            }
        }
        if (textOnly) {
            Text(
                text(R.string.rule_text_note),
                Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            TextButton({ edit { copy(conditions = conditions + MatchCondition(MatchKind.DOMAIN_SUFFIX, "")) } }) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                Text(text(R.string.rule_condition_add), Modifier.padding(start = Space.sm))
            }
        }
    }
}

@Composable
private fun ConditionCard(
    condition: MatchCondition,
    removable: Boolean,
    offerTextOnly: Boolean,
    onChange: (MatchCondition) -> Unit,
    onRemove: () -> Unit,
) {
    var kinds by remember { mutableStateOf(false) }
    var moreKinds by remember { mutableStateOf(false) }
    var services by rememberSaveable { mutableStateOf(false) }
    var apps by rememberSaveable { mutableStateOf(false) }
    val matchApps = LocalCapabilities.current.matchApps
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.padding(start = Space.lg, end = Space.sm, top = Space.sm, bottom = Space.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton(
                        {
                            moreKinds = condition.kind.textOnly
                            kinds = true
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp),
                    ) {
                        Icon(painterResource(condition.kind.icon), null, Modifier.size(20.dp))
                        Text(text(condition.kind.label), Modifier.padding(horizontal = Space.sm))
                        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(18.dp))
                    }
                    DropdownMenu(kinds, { kinds = false }, shape = MaterialTheme.shapes.large) {
                        val everyday = MatchKind.entries.filter { !it.textOnly && (it != MatchKind.APP || matchApps) }
                        val rare = if (offerTextOnly) MatchKind.entries.filter { it.textOnly } else emptyList()
                        for (kind in if (moreKinds) everyday + rare else everyday) {
                            DropdownMenuItem(
                                { Text(text(kind.label)) },
                                {
                                    kinds = false
                                    if (kind != condition.kind) onChange(MatchCondition(kind, ""))
                                    if (kind == MatchKind.SERVICE) services = true
                                    if (kind == MatchKind.APP) apps = true
                                },
                                leadingIcon = { Icon(painterResource(kind.icon), null) },
                                trailingIcon = {
                                    if (kind == condition.kind) Icon(painterResource(R.drawable.ic_check), null)
                                },
                            )
                        }
                        if (!moreKinds && rare.isNotEmpty()) {
                            DropdownMenuItem(
                                { Text(text(R.string.match_more_kinds)) },
                                { moreKinds = true },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_expand_more), null) },
                            )
                        }
                    }
                }
                if (removable) ActionIcon(R.drawable.ic_close, text(R.string.rule_condition_remove), onRemove)
            }
            Box(Modifier.padding(end = Space.sm)) {
                when (condition.kind) {
                    MatchKind.SERVICE -> PickerField(
                        condition.value.ifEmpty { text(R.string.match_choose_service) },
                        condition.value.isEmpty(),
                    ) { services = true }
                    MatchKind.APP -> PickerField(
                        if (condition.value.isEmpty()) text(R.string.match_choose_app) else appLabels(condition.value),
                        condition.value.isEmpty(),
                    ) { apps = true }
                    else -> FormField(
                        condition.value,
                        { onChange(condition.copy(value = it)) },
                        label = null,
                        placeholder = condition.kind.example,
                        hint = text(R.string.match_values_hint).takeIf { !condition.kind.textOnly },
                        // Latin letters first, also on a Chinese keyboard.
                        keyboard = KeyboardType.Uri,
                    )
                }
            }
        }
    }
    if (services) ServicePicker(condition.value, { services = false }) { onChange(condition.copy(value = it)) }
    if (apps) AppPicker(condition.value, { apps = false }) { onChange(condition.copy(value = it)) }
}

/** Looks like a field and opens a list, for values that are chosen, not typed. */
@Composable
private fun PickerField(value: String, empty: Boolean, onClick: () -> Unit) {
    Surface(
        onClick,
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(horizontal = Space.lg, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                value,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = if (empty) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
            )
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private enum class ExitKind { PROXY, NODE, AUTO, GROUP, DIRECT, BLOCK }

@Composable
private fun ExitChoice(draft: RuleDraft, hasPools: Boolean, edit: (RuleDraft.() -> RuleDraft) -> Unit) {
    val engine = LocalEngine.current
    val catalog by engine.catalog.collectAsStateWithLifecycle()
    val metrics by engine.metrics.collectAsStateWithLifecycle()
    val groups by engine.groups.collectAsStateWithLifecycle()
    val textOnly = draft.conditions.any { it.kind.textOnly }
    val exit = draft.exit
    val kind = when (exit) {
        ExitPolicy.Proxy -> ExitKind.PROXY
        is ExitPolicy.Node -> ExitKind.NODE
        is ExitPolicy.Automatic, is ExitPolicy.SharedPool -> ExitKind.AUTO
        is ExitPolicy.Group -> ExitKind.GROUP
        ExitPolicy.Direct -> ExitKind.DIRECT
        ExitPolicy.Block -> ExitKind.BLOCK
    }
    var choosingNode by rememberSaveable { mutableStateOf(false) }
    var choosingPool by rememberSaveable { mutableStateOf(false) }
    val nodes = catalog?.nodes.orEmpty()
    // Groups of text rules can be shared by rules here.
    val ruleGroups = groups.filter { it.key.startsWith("custom:") }

    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Group(title = text(R.string.rule_exit)) {
            fun option(value: ExitKind, title: Int, description: Int?, select: () -> Unit) = row { shape ->
                RadioRow(
                    text(title),
                    kind == value,
                    select,
                    shape = shape,
                    supporting = description?.let { text(it) },
                )
            }
            option(ExitKind.PROXY, R.string.exit_proxy, R.string.exit_proxy_desc) { edit { copy(exit = ExitPolicy.Proxy) } }
            option(ExitKind.NODE, R.string.exit_node, null) { choosingNode = true }
            option(ExitKind.AUTO, R.string.exit_auto, R.string.exit_auto_desc) {
                if (kind != ExitKind.AUTO) {
                    edit { copy(exit = ExitPolicy.Automatic(Strategy.QUICKEST, CandidatePool())) }
                }
            }
            if (!textOnly && (ruleGroups.isNotEmpty() || kind == ExitKind.GROUP)) {
                option(ExitKind.GROUP, R.string.exit_group, null) {
                    ruleGroups.firstOrNull()?.let { edit { copy(exit = ExitPolicy.Group(it.key.removePrefix("custom:"))) } }
                }
            }
            option(ExitKind.DIRECT, R.string.exit_direct, R.string.exit_direct_desc) { edit { copy(exit = ExitPolicy.Direct) } }
            option(ExitKind.BLOCK, R.string.exit_block, R.string.exit_block_desc) { edit { copy(exit = ExitPolicy.Block) } }
        }
        when (exit) {
            is ExitPolicy.Node -> Group {
                row { shape ->
                    LinkRow(
                        nodes.firstOrNull { it.key == exit.key }?.name ?: text(R.string.exit_node_choose),
                        { choosingNode = true },
                        shape = shape,
                        icon = R.drawable.ic_earth,
                    )
                }
                if (!textOnly) {
                    row { shape ->
                        SwitchRow(
                            text(R.string.rule_dedicated),
                            exit.dedicated,
                            { edit { copy(exit = exit.copy(dedicated = it)) } },
                            shape = shape,
                            supporting = text(R.string.rule_dedicated_desc),
                            icon = R.drawable.ic_lock,
                        )
                    }
                }
            }
            is ExitPolicy.Automatic, is ExitPolicy.SharedPool -> if (!textOnly) {
                val strategy = when (exit) {
                    is ExitPolicy.Automatic -> exit.strategy
                    is ExitPolicy.SharedPool -> exit.strategy
                }
                Group {
                    row { shape ->
                        LinkRow(
                            text(R.string.rule_candidates),
                            { choosingPool = true },
                            shape = shape,
                            supporting = poolText(exit, draft.id),
                            icon = R.drawable.ic_dns,
                        )
                    }
                    row { shape ->
                        MenuRow(
                            text(R.string.strategy_title),
                            strategy,
                            Strategy.entries.map { Choice(it, text(it.label), text(it.description)) },
                            { chosen ->
                                edit {
                                    copy(
                                        exit = when (exit) {
                                            is ExitPolicy.SharedPool -> exit.copy(strategy = chosen)
                                            is ExitPolicy.Automatic -> exit.copy(strategy = chosen)
                                        },
                                    )
                                }
                            },
                            shape = shape,
                            icon = R.drawable.ic_autorenew,
                        )
                    }
                }
            }
            is ExitPolicy.Group -> Group {
                for (group in ruleGroups) {
                    row { shape ->
                        val id = group.key.removePrefix("custom:")
                        RadioRow(group.name, id == exit.id, { edit { copy(exit = ExitPolicy.Group(id)) } }, shape = shape)
                    }
                }
            }
            else -> Unit
        }
    }
    if (choosingNode) {
        NodePickerSheet(
            title = text(R.string.exit_node_choose),
            nodes = nodes,
            metrics = metrics,
            selected = setOfNotNull((exit as? ExitPolicy.Node)?.key),
            search = { query -> engine.call { queryNodes(NodeQuery(text = query, sort = NodeSort.SOURCE)) } },
            onDismiss = { choosingNode = false },
            onPick = { key ->
                choosingNode = false
                edit { copy(exit = ExitPolicy.Node(key, (exit as? ExitPolicy.Node)?.dedicated ?: false)) }
            },
            unavailable = { node -> (node.scope as? NodeScope.Dedicated)?.let { it.ruleId != draft.id } == true },
        )
    }
    if (choosingPool) {
        PoolSheet(
            initial = (exit as? ExitPolicy.Automatic)?.pool ?: CandidatePool(),
            sharedKey = (exit as? ExitPolicy.SharedPool)?.poolKey,
            ruleId = draft.id,
            offerShared = hasPools,
            onDismiss = { choosingPool = false },
            onShared = { key ->
                val strategy = (exit as? ExitPolicy.Automatic)?.strategy ?: (exit as? ExitPolicy.SharedPool)?.strategy
                edit { copy(exit = ExitPolicy.SharedPool(strategy ?: Strategy.QUICKEST, key)) }
            },
            onPool = { pool ->
                val strategy = (exit as? ExitPolicy.Automatic)?.strategy ?: (exit as? ExitPolicy.SharedPool)?.strategy
                edit { copy(exit = ExitPolicy.Automatic(strategy ?: Strategy.QUICKEST, pool)) }
            },
        )
    }
}

@Composable
private fun poolText(exit: ExitPolicy, ruleId: String): String {
    val engine = LocalEngine.current
    val routing by engine.routing.collectAsStateWithLifecycle()
    if (exit is ExitPolicy.SharedPool) {
        val shared = routing?.pools?.firstOrNull { it.key == exit.poolKey }
        return listOfNotNull(shared?.name, shared?.let { plural(R.plurals.pool_count, it.candidates.toInt()) }).joinToString(" · ")
    }
    val pool = (exit as? ExitPolicy.Automatic)?.pool ?: return ""
    val count by produceState<Int?>(null, pool) { value = engine.call { previewPool(pool, ruleId).size } }
    val summary = poolSummary(pool)
    return listOfNotNull(summary, count?.let { plural(R.plurals.pool_count, it) }).joinToString(" · ")
}
