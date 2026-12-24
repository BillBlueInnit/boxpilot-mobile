package io.github.billblueinnit.boxpilot.nodes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Bytes
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.FormField
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.SwitchRow
import io.github.billblueinnit.boxpilot.design.Times
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.intervalText
import io.github.billblueinnit.boxpilot.design.openUrl
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.relativeTime
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.signals
import io.github.billblueinnit.boxpilot.design.tabular
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.InvalidInput
import io.github.billblueinnit.boxpilot.ffi.Quota
import io.github.billblueinnit.boxpilot.ffi.SubscriptionDraft
import io.github.billblueinnit.boxpilot.ffi.SubscriptionInfo
import io.github.billblueinnit.boxpilot.ffi.UpdateRoute
import kotlinx.coroutines.launch

@Composable
internal fun SubscriptionList(onAdd: () -> Unit, onEdit: (String) -> Unit) {
    val engine = LocalEngine.current
    val subscriptions by engine.subscriptions.collectAsStateWithLifecycle()
    val items = subscriptions
    when {
        items == null -> Loading()
        items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                R.drawable.ic_cloud_download,
                text(R.string.sub_empty_title),
                body = text(R.string.home_empty_body),
                action = { Button(onAdd) { Text(text(R.string.action_add)) } },
            )
        }
        else -> PageList(PaddingValues(top = Space.sm), spacing = Arrangement.spacedBy(Space.md)) {
            items(items, key = { it.id }) { item ->
                SubscriptionCard(item, onEdit, Modifier.animateItem())
            }
        }
    }
}

/**
 * The one place that earns a card: a subscription is a thing with a quota, a
 * date and a state of its own.
 */
@Composable
private fun SubscriptionCard(item: SubscriptionInfo, onEdit: (String) -> Unit, modifier: Modifier = Modifier) {
    val actions = rememberActions()
    Surface(
        onClick = { onEdit(item.id) },
        modifier = modifier.fillMaxWidth(),
        enabled = !item.localNodes,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        Column(
            Modifier
                .padding(start = Space.lg, end = Space.xs, top = Space.sm, bottom = Space.lg)
                .alpha(if (item.enabled) 1f else 0.55f),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (item.localNodes) text(R.string.nodes_local) else item.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val state = when {
                        !item.enabled -> text(R.string.label_disabled)
                        item.updating -> text(R.string.sub_updating)
                        item.remote -> relativeTime(item.lastUpdate)
                        else -> null
                    }
                    Text(
                        listOfNotNull(plural(R.plurals.count_nodes, item.nodeCount.toInt()), state).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.updating) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                } else if (item.remote && item.enabled) {
                    ActionIcon(R.drawable.ic_refresh, text(R.string.action_update), {
                        actions.run { updateSubscriptions(listOf(item.id)) }
                    })
                }
                CardMenu(item, onEdit)
            }
            Column(Modifier.padding(end = Space.md)) {
                item.quota?.let { QuotaBar(it, Modifier.padding(top = Space.md)) }
                item.lastError?.let { detail ->
                    Text(
                        "${text(R.string.sub_last_error)}\n$detail",
                        Modifier.padding(top = Space.md),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuotaBar(quota: Quota, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val limited = quota.total > 0uL
    val share = if (limited) (quota.used.toDouble() / quota.total.toDouble()).coerceIn(0.0, 1.0).toFloat() else 0f
    val signals = MaterialTheme.signals
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (limited) {
            LinearProgressIndicator(
                progress = { share },
                modifier = Modifier.fillMaxWidth(),
                color = when {
                    share >= 0.95f -> signals.poor
                    share >= 0.8f -> signals.fair
                    else -> MaterialTheme.colorScheme.primary
                },
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = MaterialTheme.typography.bodySmall.tabular
            Text(
                if (limited) text(R.string.sub_quota, Bytes.size(quota.used), Bytes.size(quota.total)) else Bytes.size(quota.used),
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            quota.expires?.let { at ->
                val expired = at * 1000 < System.currentTimeMillis()
                Text(
                    text(if (expired) R.string.sub_expired else R.string.sub_expires, Times.date(context, at)),
                    style = style,
                    color = if (expired) signals.poor else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CardMenu(item: SubscriptionInfo, onEdit: (String) -> Unit) {
    val actions = rememberActions()
    val context = LocalContext.current
    val share = rememberShare()
    val catalog by LocalEngine.current.catalog.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Box {
        ActionIcon(R.drawable.ic_more_vert, text(R.string.action_more), { open = true })
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            @Composable
            fun entry(label: String, icon: Int, onClick: () -> Unit) = DropdownMenuItem(
                { Text(label) },
                {
                    open = false
                    onClick()
                },
                leadingIcon = { Icon(painterResource(icon), null) },
            )
            if (!item.localNodes) entry(text(R.string.action_edit), R.drawable.ic_edit) { onEdit(item.id) }
            entry(
                text(if (item.enabled) R.string.sub_disable else R.string.sub_enable),
                if (item.enabled) R.drawable.ic_visibility_off else R.drawable.ic_check,
            ) { actions.run { setSubscriptionEnabled(item.id, !item.enabled) } }
            if (item.nodeCount > 0u) {
                entry(text(R.string.nodes_share), R.drawable.ic_share) {
                    share(catalog?.nodes.orEmpty().filter { it.sourceId == item.id }.map { it.key })
                }
            }
            item.webPage?.takeIf { it.startsWith("http") }?.let { page ->
                entry(text(R.string.sub_web_page), R.drawable.ic_open_in_new) {
                    context.openUrl(page)
                }
            }
            if (!item.localNodes) {
                entry(text(R.string.sub_move_up), R.drawable.ic_arrow_upward) {
                    actions.run { moveSubscription(item.id, -1) }
                }
                entry(text(R.string.sub_move_down), R.drawable.ic_arrow_downward) {
                    actions.run { moveSubscription(item.id, 1) }
                }
            }
            entry(text(R.string.action_delete), R.drawable.ic_delete) { deleting = true }
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = text(R.string.sub_delete_title, if (item.localNodes) text(R.string.nodes_local) else item.name),
            body = text(R.string.sub_delete_body),
            confirm = text(R.string.action_delete),
            onConfirm = { actions.run { removeSubscriptions(listOf(item.id)) } },
            onDismiss = { deleting = false },
            destructive = true,
        )
    }
}

@Composable
fun SubscriptionEditScreen(id: String?, url: String, name: String, onClose: () -> Unit) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by retain { mutableStateOf<SubscriptionDraft?>(null) }
    var remote by retain { mutableStateOf(true) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var problem by retain { mutableStateOf<Pair<InvalidInput?, String>?>(null) }
    LaunchedEffect(id) {
        if (draft != null) return@LaunchedEffect
        draft = engine.call {
            if (id != null) {
                runCatching { subscriptionDraft(id) }.getOrNull()?.also { remote = it.url.isNotEmpty() }
            } else {
                SubscriptionDraft(
                    name = name,
                    url = url,
                    intervalMin = settings().subscriptionIntervalMin,
                    route = UpdateRoute.AUTO,
                )
            }
        }
        if (draft == null) onClose()
    }
    val current = draft
    val edit = { change: SubscriptionDraft.() -> SubscriptionDraft ->
        draft = draft?.change()
        problem = null
    }
    DetailScreen(
        title = text(if (id == null) R.string.sub_new else R.string.sub_edit),
        onBack = onClose,
        closes = true,
        actions = {
            TextButton(
                {
                    val wanted = current ?: return@TextButton
                    saving = true
                    scope.launch {
                        try {
                            engine.call { saveSubscription(wanted, null) }
                            onClose()
                        } catch (e: EngineException) {
                            problem = (e as? EngineException.Invalid)?.kind to context.describe(e)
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
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (remote) {
                        FormField(
                            current.url,
                            { edit { copy(url = it) } },
                            text(R.string.sub_url),
                            placeholder = "https://",
                            error = problem?.takeIf { it.first == InvalidInput.URL }?.second,
                            keyboard = KeyboardType.Uri,
                        )
                    }
                    FormField(
                        current.name,
                        { edit { copy(name = it) } },
                        text(R.string.sub_name),
                        hint = text(R.string.sub_name_hint).takeIf { remote },
                    )
                    problem?.takeIf { it.first == null }?.let {
                        Text(it.second, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (remote) {
                item {
                    Group {
                        row { shape ->
                            SwitchRow(
                                text(R.string.sub_auto_update),
                                current.autoUpdate,
                                { edit { copy(autoUpdate = it) } },
                                shape = shape,
                            )
                        }
                        if (current.autoUpdate) {
                            row { shape ->
                                MenuRow(
                                    text(R.string.sub_interval),
                                    current.intervalMin,
                                    intervalChoices(current.intervalMin),
                                    { edit { copy(intervalMin = it) } },
                                    shape = shape,
                                )
                            }
                        }
                        row { shape ->
                            SwitchRow(
                                text(R.string.sub_update_on_start),
                                current.updateOnStart,
                                { edit { copy(updateOnStart = it) } },
                                shape = shape,
                            )
                        }
                    }
                }
            }
            item {
                TextButton({ advanced = !advanced }) {
                    Text(text(R.string.sub_advanced))
                    Icon(
                        painterResource(if (advanced) R.drawable.ic_arrow_upward else R.drawable.ic_expand_more),
                        null,
                        Modifier
                            .padding(start = Space.xs)
                            .size(18.dp),
                    )
                }
            }
            if (advanced || problem?.first == InvalidInput.REGEX) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                        if (remote) {
                            Group {
                                row { shape ->
                                    MenuRow(
                                        text(R.string.sub_route),
                                        current.route,
                                        listOf(
                                            Choice(UpdateRoute.AUTO, text(R.string.sub_route_auto)),
                                            Choice(UpdateRoute.DIRECT, text(R.string.sub_route_direct)),
                                            Choice(UpdateRoute.PROXY, text(R.string.sub_route_proxy)),
                                        ),
                                        { edit { copy(route = it) } },
                                        shape = shape,
                                    )
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            val regex = problem?.takeIf { it.first == InvalidInput.REGEX }?.second
                            FormField(
                                current.include,
                                { edit { copy(include = it) } },
                                text(R.string.sub_include),
                                hint = text(R.string.sub_regex_hint),
                                error = regex,
                            )
                            FormField(
                                current.exclude,
                                { edit { copy(exclude = it) } },
                                text(R.string.sub_exclude),
                                hint = text(R.string.sub_regex_hint),
                                error = regex,
                            )
                            if (remote) {
                                FormField(
                                    current.userAgent,
                                    { edit { copy(userAgent = it) } },
                                    text(R.string.sub_user_agent),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Common intervals, plus the current one when a provider suggested another. */
@Composable
fun intervalChoices(current: UInt): List<Choice<UInt>> =
    (listOf(60u, 180u, 360u, 720u, 1440u, 2880u) + current)
        .filter { it > 0u }
        .distinct()
        .sorted()
        .map { Choice(it, intervalText(it.toInt())) }
