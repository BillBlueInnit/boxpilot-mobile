package io.github.billblueinnit.boxpilot.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Chevron
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupFooter
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.GroupTitle
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RadioRow
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.SwitchRow
import io.github.billblueinnit.boxpilot.design.TabScreen
import io.github.billblueinnit.boxpilot.design.description
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.Profile
import io.github.billblueinnit.boxpilot.ffi.ProxyMode
import io.github.billblueinnit.boxpilot.ffi.RoutingOverview
import io.github.billblueinnit.boxpilot.ffi.RuleHealth
import io.github.billblueinnit.boxpilot.ffi.RuleInfo
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.io.Serializable

/** What the rules list opens. Serializable, so it survives a rotation. */
sealed interface RulesDestination : Serializable {
    /** An existing rule, or a new one that may start with a service. */
    data class Rule(val id: String? = null, val service: String? = null) : RulesDestination
    data object RouteTest : RulesDestination
    data object RuleSets : RulesDestination
    data object TextRules : RulesDestination
    data object Pools : RulesDestination
}

/**
 * Routing on one page, in the order it is decided: the user's rules, then the
 * base scheme, then the default exit. What everyone needs is on the first
 * screen; what a few need is one tap further.
 */
@Composable
fun RulesScreen(shown: RulesDestination?, open: (RulesDestination) -> Unit, modifier: Modifier = Modifier) {
    val routing by LocalEngine.current.routing.collectAsStateWithLifecycle()
    TabScreen(
        text(R.string.nav_rules),
        modifier,
        actions = { ActionIcon(R.drawable.ic_rule, text(R.string.rules_test), { open(RulesDestination.RouteTest) }) },
    ) { padding ->
        val current = routing
        if (current == null) {
            Loading(Modifier.padding(padding))
        } else {
            RulesContent(current, shown, open, padding)
        }
    }
}

@Composable
private fun RulesContent(
    routing: RoutingOverview,
    shown: RulesDestination?,
    open: (RulesDestination) -> Unit,
    padding: androidx.compose.foundation.layout.PaddingValues,
) {
    val engine = LocalEngine.current
    val actions = rememberActions()
    val haptics = LocalHapticFeedback.current
    val services by produceState(emptyList<String>()) { value = engine.call { serviceNames() } }

    // While a row is dragged the list on screen leads; the engine follows on drop.
    var order by remember { mutableStateOf(routing.rules) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(routing.rules, dragging) { if (!dragging) order = routing.rules }
    val list = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(list) { from, to ->
        val source = order.indexOfFirst { it.draft.id == from.key }
        val target = order.indexOfFirst { it.draft.id == to.key }
        if (source >= 0 && target >= 0) {
            order = order.toMutableList().apply { add(target, removeAt(source)) }
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }
    val commit = { actions.run { reorderRules(order.map { it.draft.id }) } }
    val move = { index: Int, by: Int ->
        order = order.toMutableList().apply { add(index + by, removeAt(index)) }
        commit()
    }

    PageList(padding, state = list, spacing = Arrangement.Top) {
        if (routing.mode != ProxyMode.RULE) {
            item(key = "mode") { ModeNote(routing.mode) }
        }
        item(key = "base") { BaseGroup(routing, Modifier.padding(bottom = Space.xl)) }
        item(key = "custom") {
            GroupTitle(text(R.string.rules_custom)) {
                if (order.isNotEmpty()) {
                    TextButton({ open(RulesDestination.Rule()) }) {
                        Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                        Text(text(R.string.rules_add), Modifier.padding(start = Space.xs))
                    }
                }
            }
        }
        if (order.isEmpty()) {
            item(key = "empty") { NoRules(services) { open(RulesDestination.Rule(service = it)) } }
        }
        itemsIndexed(order, key = { _, rule -> rule.draft.id }, contentType = { _, _ -> "rule" }) { index, rule ->
            ReorderableItem(reorder, key = rule.draft.id) { lifted ->
                val up = text(R.string.sub_move_up)
                val down = text(R.string.sub_move_down)
                RuleRow(
                    rule,
                    selected = shown == RulesDestination.Rule(rule.draft.id),
                    onClick = { open(RulesDestination.Rule(rule.draft.id)) },
                    shape = if (lifted) RoundedCornerShape(20.dp) else groupShape(index, order.size),
                    modifier = Modifier
                        .padding(bottom = if (index < order.lastIndex) GroupGap else 0.dp)
                        // Dragging needs a finger; a screen reader gets actions.
                        .semantics {
                            customActions = listOfNotNull(
                                CustomAccessibilityAction(up) { move(index, -1); true }.takeIf { index > 0 },
                                CustomAccessibilityAction(down) { move(index, 1); true }.takeIf { index < order.lastIndex },
                            )
                        },
                    trailing = {
                        IconButton(
                            {},
                            Modifier.draggableHandle(
                                enabled = order.size > 1,
                                onDragStarted = {
                                    dragging = true
                                    haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                },
                                onDragStopped = {
                                    dragging = false
                                    commit()
                                },
                            ),
                            enabled = order.size > 1,
                        ) {
                            Icon(painterResource(R.drawable.ic_drag_handle), text(R.string.rules_reorder_hint))
                        }
                    },
                )
            }
        }
        if (order.isNotEmpty()) {
            item(key = "order") { GroupFooter(text(R.string.rules_custom_order)) }
        }
        item(key = "more") { MoreGroup(routing, shown, open, Modifier.padding(top = Space.lg)) }
    }
}

@Composable
private fun ModeNote(mode: ProxyMode) {
    val actions = rememberActions()
    Surface(
        Modifier
            .fillMaxWidth()
            .padding(bottom = Space.lg),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        ListRowContent(
            "${text(R.string.mode_title)}: ${text(mode.label)}",
            text(R.string.rules_mode_note),
        ) {
            TextButton({ actions.run { setMode(ProxyMode.RULE) } }) { Text(text(R.string.mode_rule)) }
        }
    }
}

@Composable
private fun ListRowContent(title: String, body: String, action: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.padding(start = Space.lg, end = Space.sm, top = Space.sm, bottom = Space.sm),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
        action()
    }
}

@Composable
private fun BaseGroup(routing: RoutingOverview, modifier: Modifier = Modifier) {
    val actions = rememberActions()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val profile = routing.profile
    Group(modifier) {
        row { shape ->
            ListRow(
                text(profile?.label ?: R.string.rules_base_custom),
                shape = shape,
                overline = text(R.string.rules_base),
                supporting = profile?.let { text(it.description) },
                onClick = { choosing = true },
                leading = { RowIcon(R.drawable.ic_stacks) },
                trailing = { Chevron(down = true) },
            )
        }
        row { shape ->
            MenuRow(
                text(R.string.rules_default_exit),
                routing.defaultDirect,
                listOf(
                    Choice(false, text(R.string.rules_default_proxy)),
                    Choice(true, text(R.string.rules_default_direct)),
                ),
                { actions.run { setBaseRouting(null, null, it) } },
                shape = shape,
                supporting = text(R.string.rules_default_exit_desc),
                icon = R.drawable.ic_arrow_right_alt,
                prominent = true,
            )
        }
    }
    if (choosing) {
        Sheet({ choosing = false }, text(R.string.rules_base)) {
            Group(footer = text(R.string.rules_base_keep)) {
                for (item in Profile.entries) {
                    row { shape ->
                        RadioRow(
                            text(item.label),
                            item == profile,
                            { actions.run({ choosing = false }) { applyProfile(item) } },
                            shape = shape,
                            supporting = text(item.description),
                        )
                    }
                }
            }
        }
    }
}

/** An empty list that shows what a rule is for: one tap starts a real one. */
@Composable
private fun NoRules(services: List<String>, onAdd: (service: String?) -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                text(R.string.rules_custom_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                for (service in services.take(4)) {
                    AssistChip({ onAdd(service) }, { Text(service) })
                }
            }
            androidx.compose.material3.FilledTonalButton({ onAdd(null) }) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
                Text(text(R.string.rules_add), Modifier.padding(start = Space.sm))
            }
        }
    }
}

@Composable
private fun RuleRow(
    rule: RuleInfo,
    selected: Boolean,
    onClick: () -> Unit,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier,
    trailing: @Composable () -> Unit,
) {
    val draft = rule.draft
    val problem = when (rule.health) {
        RuleHealth.READY -> null
        RuleHealth.MISSING_NODE -> text(R.string.rule_missing_node)
        RuleHealth.NO_CANDIDATES -> text(R.string.rule_no_candidates)
        RuleHealth.FAILED_OVER -> text(R.string.rule_failed_over)
    }
    ListRow(
        title = conditionsText(draft.conditions, draft.matchAll),
        modifier = modifier,
        shape = shape,
        supporting = when {
            !draft.enabled -> text(R.string.label_disabled)
            problem != null -> problem
            else -> exitText(rule)
        },
        supportingColor = if (problem != null && draft.enabled) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        supportingLines = 2,
        selected = selected,
        onClick = onClick,
        leading = { RowIcon(draft.conditions.first().kind.icon) },
        trailing = { trailing() },
    )
}

@Composable
private fun MoreGroup(
    routing: RoutingOverview,
    shown: RulesDestination?,
    open: (RulesDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val actions = rememberActions()
    Group(modifier, title = text(R.string.rules_more)) {
        row {
            SwitchRow(
                text(R.string.rules_bypass_china),
                routing.bypassChina,
                { on -> actions.run { setBaseRouting(on, null, null) } },
                shape = it,
                icon = R.drawable.ic_flag,
            )
        }
        row {
            SwitchRow(
                text(R.string.rules_block_ads),
                routing.blockAds,
                { on -> actions.run { setBaseRouting(null, on, null) } },
                shape = it,
                icon = R.drawable.ic_block,
            )
        }
        row {
            LinkRow(
                text(R.string.rules_sets),
                { open(RulesDestination.RuleSets) },
                shape = it,
                supporting = text(R.string.rules_sets_summary, routing.ruleSetsEnabled, routing.ruleSetCount),
                icon = R.drawable.ic_category,
                selected = shown == RulesDestination.RuleSets,
            )
        }
        row {
            LinkRow(
                text(R.string.rules_text),
                { open(RulesDestination.TextRules) },
                shape = it,
                supporting = plural(R.plurals.count_rules, routing.textRuleCount.toInt()),
                icon = R.drawable.ic_article,
                selected = shown == RulesDestination.TextRules,
            )
        }
        row {
            LinkRow(
                text(R.string.rules_pools),
                { open(RulesDestination.Pools) },
                shape = it,
                supporting = routing.pools.joinToString(" · ") { pool -> pool.name }.ifEmpty { null },
                icon = R.drawable.ic_dns,
                selected = shown == RulesDestination.Pools,
            )
        }
    }
}
