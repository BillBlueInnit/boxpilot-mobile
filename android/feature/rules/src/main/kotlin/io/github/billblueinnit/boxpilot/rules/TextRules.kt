package io.github.billblueinnit.boxpilot.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.ActionIcon
import io.github.billblueinnit.boxpilot.design.Chevron
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.FormField
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupFooter
import io.github.billblueinnit.boxpilot.design.GroupGap
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalCapabilities
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Sheet
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.SwitchRow
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.groupShape
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.targetText
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.TextRule
import io.github.billblueinnit.boxpilot.ffi.TextRuleDraft
import io.github.billblueinnit.boxpilot.ffi.TextRuleGroup
import io.github.billblueinnit.boxpilot.ffi.TextRuleKind
import kotlinx.coroutines.launch

@Composable
fun TextRulesScreen(onBack: () -> Unit, onEditSource: () -> Unit) {
    val engine = LocalEngine.current
    val revision by engine.routingRevision.collectAsStateWithLifecycle()
    val rules by produceState<List<TextRule>?>(null, revision) { value = engine.call { textRules() } }
    val groups by produceState<List<TextRuleGroup>?>(null, revision) { value = engine.call { textRuleGroups() } }
    var adding by retain { mutableStateOf(false) }
    var editing by retain { mutableStateOf<TextRuleDraft?>(null) }
    var editingGroup by retain { mutableStateOf<TextRuleGroup?>(null) }
    val fresh = TextRuleDraft(kind = TextRuleKind.DOMAIN_SUFFIX, value = "", target = "proxy")

    DetailScreen(
        text(R.string.rules_text),
        onBack,
        actions = {
            ActionIcon(R.drawable.ic_edit, text(R.string.text_edit_source), onEditSource)
            Box {
                ActionIcon(R.drawable.ic_add, text(R.string.action_add), { adding = true })
                DropdownMenu(adding, { adding = false }, shape = MaterialTheme.shapes.large) {
                    DropdownMenuItem({ Text(text(R.string.rules_add)) }, {
                        adding = false
                        editing = fresh
                    })
                    DropdownMenuItem({ Text(text(R.string.text_group_new)) }, {
                        adding = false
                        editingGroup = TextRuleGroup(name = "", target = "proxy")
                    })
                }
            }
        },
    ) { padding ->
        val items = rules ?: return@DetailScreen
        val sections = groups ?: return@DetailScreen
        val edit = { rule: TextRule ->
            // A line the core cannot read has no fields to edit, only its text.
            val kind = rule.kind
            if (kind == null) {
                onEditSource()
            } else {
                editing = TextRuleDraft(rule.line, kind, rule.value, rule.target, rule.enabled, rule.group)
            }
        }
        val byGroup = remember(items) { items.groupBy { it.group } }
        PageList(padding, spacing = Arrangement.spacedBy(GroupGap)) {
            if (items.isEmpty() && sections.isEmpty()) {
                item {
                    EmptyState(
                        R.drawable.ic_article,
                        text(R.string.text_empty),
                        body = text(R.string.text_order),
                        action = { Button({ editing = fresh }) { Text(text(R.string.rules_add)) } },
                    )
                }
            }
            rules(byGroup[null].orEmpty(), edit)
            for (group in sections) rules(byGroup[group.id].orEmpty(), edit, group) { editingGroup = group }
            if (items.isNotEmpty()) item(key = "order") { GroupFooter(text(R.string.text_order)) }
        }
    }
    editing?.let { TextRuleSheet(it, groups.orEmpty()) { editing = null } }
    editingGroup?.let { TextGroupSheet(it) { editingGroup = null } }
}

/** The rules of [group], or those without one. Row by row: a pasted list has thousands. */
private fun LazyListScope.rules(
    rules: List<TextRule>,
    onEdit: (TextRule) -> Unit,
    group: TextRuleGroup? = null,
    onEditGroup: () -> Unit = {},
) {
    val head = if (group == null) 0 else 1
    val count = rules.size + head
    val apart = Modifier.padding(top = Space.lg - GroupGap)
    if (group != null) {
        item(key = "group ${group.id}", contentType = "group") {
            LinkRow(
                group.name,
                onEditGroup,
                apart,
                groupShape(0, count),
                supporting = listOfNotNull(
                    text(R.string.label_disabled).takeUnless { group.enabled },
                    targetText(group.target),
                    text(R.string.sets_own_group).takeIf { group.ownGroup },
                ).joinToString(" · "),
                icon = R.drawable.ic_article,
            )
        }
    }
    itemsIndexed(rules, key = { _, rule -> "line ${rule.line}" }, contentType = { _, _ -> "rule" }) { index, rule ->
        ListRow(
            rule.value.ifEmpty { rule.raw },
            if (index + head == 0) apart else Modifier,
            groupShape(index + head, count),
            supporting = when {
                rule.error != null -> text(R.string.error_content)
                !rule.enabled -> text(R.string.label_disabled)
                // Its group's row says where it goes.
                else -> listOfNotNull(rule.kind?.let { text(it.label) }, targetText(rule.target).takeIf { group == null })
                    .joinToString(" · ")
            },
            supportingColor = if (rule.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            onClick = { onEdit(rule) },
            trailing = { Chevron() },
        )
    }
}

@Composable
private fun TextRuleSheet(initial: TextRuleDraft, groups: List<TextRuleGroup>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val engine = LocalEngine.current
    val actions = rememberActions()
    val scope = rememberCoroutineScope()
    val capabilities = LocalCapabilities.current
    var draft by retain { mutableStateOf(initial) }
    var problem by retain { mutableStateOf<String?>(null) }
    val line = initial.line
    // Paths say nothing on a phone, but a rule from the desktop may have one.
    val kinds = TextRuleKind.entries.filter {
        it == initial.kind || it != TextRuleKind.PROCESS_PATH && (it != TextRuleKind.PROCESS_NAME || capabilities.matchApps)
    }
    Sheet(onDismiss, text(if (line == null) R.string.rule_new else R.string.rule_edit)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            FormField(
                draft.value,
                {
                    draft = draft.copy(value = it)
                    problem = null
                },
                text(draft.kind.label),
                error = problem,
                // Latin letters first, also on a Chinese keyboard.
                keyboard = KeyboardType.Uri,
            )
            Group {
                row { shape ->
                    MenuRow(
                        text(R.string.rule_match),
                        draft.kind,
                        kinds.map { Choice(it, text(it.label)) },
                        {
                            draft = draft.copy(kind = it)
                            problem = null
                        },
                        shape = shape,
                    )
                }
                if (groups.isNotEmpty()) {
                    row { shape ->
                        MenuRow(
                            text(R.string.text_group),
                            draft.group,
                            listOf(Choice<String?>(null, text(R.string.label_none))) + groups.map { Choice(it.id, it.name) },
                            { draft = draft.copy(group = it) },
                            shape = shape,
                        )
                    }
                }
                if (draft.group == null) row { shape -> TargetRow(draft.target, { draft = draft.copy(target = it) }, shape) }
                if (line != null) {
                    row { shape ->
                        SwitchRow(text(R.string.rule_enabled), draft.enabled, { draft = draft.copy(enabled = it) }, shape = shape)
                    }
                }
            }
            Button(
                {
                    scope.launch {
                        try {
                            engine.call { saveTextRule(draft) }
                            onDismiss()
                        } catch (e: EngineException) {
                            problem = context.describe(e)
                        }
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = draft.value.isNotBlank() && draft != initial,
            ) { Text(text(R.string.action_save)) }
            if (line != null) {
                // A move changes the line this sheet is about, so it ends here too.
                OrderAndDelete(
                    onMove = { actions.run(onDismiss) { moveTextRule(line, it) } },
                    onDelete = { actions.run(onDismiss) { removeTextRule(line) } },
                )
            }
        }
    }
}

@Composable
private fun TextGroupSheet(initial: TextRuleGroup, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val engine = LocalEngine.current
    val actions = rememberActions()
    val scope = rememberCoroutineScope()
    var group by retain { mutableStateOf(initial) }
    var problem by retain { mutableStateOf<String?>(null) }
    val known = initial.id.isNotEmpty()
    Sheet(onDismiss, text(if (known) R.string.text_group_edit else R.string.text_group_new)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            FormField(
                group.name,
                {
                    group = group.copy(name = it)
                    problem = null
                },
                text(R.string.sub_name),
                error = problem,
            )
            Group(footer = if (known) text(R.string.text_group_delete_note) else null) {
                row { shape ->
                    TargetRow(group.target, { group = group.copy(target = it, ownGroup = group.ownGroup && it != "reject") }, shape, group.name)
                }
                if (group.target != "reject") {
                    row { shape ->
                        SwitchRow(
                            text(R.string.sets_own_group),
                            group.ownGroup,
                            { group = group.copy(ownGroup = it) },
                            shape = shape,
                            supporting = text(R.string.sets_own_group_desc),
                        )
                    }
                }
                if (known) {
                    row { shape ->
                        SwitchRow(text(R.string.rule_enabled), group.enabled, { group = group.copy(enabled = it) }, shape = shape)
                    }
                }
            }
            Button(
                {
                    scope.launch {
                        try {
                            engine.call { saveTextRuleGroup(group) }
                            onDismiss()
                        } catch (e: EngineException) {
                            problem = context.describe(e)
                        }
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = group.name.isNotBlank() && group != initial,
            ) { Text(text(R.string.action_save)) }
            if (known) {
                OrderAndDelete(
                    onMove = { actions.run { moveTextRuleGroup(group.id, it) } },
                    onDelete = { actions.run(onDismiss) { removeTextRuleGroup(group.id) } },
                )
            }
        }
    }
}

@Composable
private fun OrderAndDelete(onMove: (Int) -> Unit, onDelete: () -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Row {
            ActionIcon(R.drawable.ic_arrow_upward, text(R.string.sub_move_up), { onMove(-1) })
            ActionIcon(R.drawable.ic_arrow_downward, text(R.string.sub_move_down), { onMove(1) })
        }
        TextButton(onDelete, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(text(R.string.action_delete))
        }
    }
