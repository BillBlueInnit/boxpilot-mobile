package io.github.billblueinnit.boxpilot.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.FormField
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalCapabilities
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.RowValue
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.targetText
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.CandidateReport
import io.github.billblueinnit.boxpilot.ffi.CandidateVerdict
import io.github.billblueinnit.boxpilot.ffi.EngineException
import io.github.billblueinnit.boxpilot.ffi.RouteLayer
import io.github.billblueinnit.boxpilot.ffi.RouteReport
import io.github.billblueinnit.boxpilot.ffi.RouteStep

/** More rows than this explain nothing; the count still tells the rest. */
private const val SHOWN = 30

@Composable
fun RouteTestScreen(initial: String?, onEditRule: (String) -> Unit, onBack: () -> Unit) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf(initial.orEmpty()) }
    var app by rememberSaveable { mutableStateOf("") }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var report by remember { mutableStateOf<RouteReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Counts requests, so the same query can be tested again after an edit.
    var run by rememberSaveable { mutableIntStateOf(if (initial != null) 1 else 0) }
    val matchApps = LocalCapabilities.current.matchApps

    LaunchedEffect(run) {
        if (run == 0) return@LaunchedEffect
        try {
            report = engine.call { testRoute(query, app.ifEmpty { null }) }
            error = null
        } catch (e: EngineException) {
            report = null
            error = context.describe(e)
        }
    }
    fun submit() {
        focus.clearFocus()
        run++
    }
    DetailScreen(text(R.string.rules_test), onBack) { padding ->
        PageList(padding) {
            item(key = "input") {
                Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                    FormField(
                        query,
                        {
                            query = it
                            error = null
                        },
                        text(R.string.test_input),
                        error = error,
                        hint = text(R.string.test_intro).takeIf { report == null },
                        keyboard = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        onDone = { submit() },
                    )
                    if (matchApps) {
                        Group {
                            row { shape ->
                                LinkRow(
                                    text(R.string.test_app),
                                    { choosing = true },
                                    shape = shape,
                                    value = if (app.isEmpty()) text(R.string.test_app_any) else appLabels(app),
                                    icon = R.drawable.ic_apps,
                                )
                            }
                        }
                    }
                    Button({ submit() }, Modifier.fillMaxWidth(), enabled = query.isNotBlank() || app.isNotEmpty()) {
                        Text(text(R.string.test_run))
                    }
                }
            }
            report?.let { result ->
                item(key = "verdict") { Verdict(result) }
                item(key = "path") { Path(result, onEditRule) }
                if (result.overridden.isNotEmpty()) {
                    item(key = "overridden") {
                        Group(title = text(R.string.test_overridden)) {
                            for (step in result.overridden) {
                                row { shape ->
                                    ListRow(
                                        layerText(step.layer),
                                        shape = shape,
                                        supporting = stepCondition(step),
                                        supportingLines = 2,
                                        trailing = { RowValue(targetText(step.target)) },
                                    )
                                }
                            }
                        }
                    }
                }
                val (usable, excluded) = result.candidates.partition { it.verdict.usable }
                if (usable.isNotEmpty()) item(key = "usable") { Candidates(R.string.test_candidates, usable) }
                if (excluded.isNotEmpty()) item(key = "excluded") { Candidates(R.string.test_excluded, excluded) }
            }
        }
    }
    if (choosing) {
        AppPicker(app, { choosing = false }) { app = it.substringBefore(',').trim() }
    }
}

private val CandidateVerdict.usable: Boolean
    get() = this == CandidateVerdict.Selected || this == CandidateVerdict.Eligible || this == CandidateVerdict.Unreachable

/** The answer first, in one sentence. */
@Composable
private fun Verdict(report: RouteReport) {
    val target = report.matched.target
    val blocked = target == "reject"
    val headline = when {
        blocked -> text(R.string.test_result_block)
        target == "direct" -> text(R.string.test_result_direct)
        report.node != null -> text(R.string.test_result_node, report.node!!)
        else -> text(R.string.test_result_proxy)
    }
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = if (blocked) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(headline, style = MaterialTheme.typography.headlineSmall)
            Text(report.query, style = MaterialTheme.typography.bodyMedium)
            if (report.matched.approximate) {
                Text(
                    text(R.string.test_approximate),
                    Modifier.padding(top = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun Path(report: RouteReport, onEditRule: (String) -> Unit) {
    val rule = (report.matched.layer as? RouteLayer.Rule)?.id
    Group(title = text(R.string.test_matched)) {
        row { shape ->
            ListRow(
                layerText(report.matched.layer),
                shape = shape,
                supporting = stepCondition(report.matched),
                onClick = rule?.let { { onEditRule(it) } },
                leading = { RowIcon(R.drawable.ic_rule) },
                trailing = if (rule != null) ({ RowIcon(R.drawable.ic_edit) }) else null,
            )
        }
        report.group?.let { group ->
            row { shape ->
                ListRow(
                    text(R.string.test_group),
                    shape = shape,
                    leading = { RowIcon(R.drawable.ic_dns) },
                    trailing = { RowValue(if (group == "Proxy") text(R.string.exit_proxy) else group) },
                )
            }
        }
        report.node?.let { node ->
            row { shape ->
                ListRow(
                    text(R.string.test_node),
                    shape = shape,
                    leading = { RowIcon(R.drawable.ic_earth) },
                    trailing = { RowValue(node) },
                )
            }
        }
        if (report.failedOver) {
            row { shape ->
                ListRow(
                    text(R.string.rule_failure),
                    shape = shape,
                    supporting = text(R.string.test_failover_active),
                    supportingColor = MaterialTheme.colorScheme.error,
                    leading = { RowIcon(R.drawable.ic_shield) },
                    trailing = { RowValue(text(report.onFailure.label)) },
                )
            }
        }
    }
}

@Composable
private fun Candidates(title: Int, items: List<CandidateReport>) {
    Group(title = "${text(title)}  ${items.size}", footer = "…".takeIf { items.size > SHOWN }) {
        for (item in items.take(SHOWN)) {
            row { shape ->
                ListRow(
                    item.name,
                    shape = shape,
                    supporting = when (val verdict = item.verdict) {
                        CandidateVerdict.Selected -> text(R.string.verdict_selected)
                        CandidateVerdict.Eligible -> text(R.string.verdict_eligible)
                        is CandidateVerdict.Reserved -> text(R.string.verdict_reserved, verdict.rule)
                        CandidateVerdict.OutsidePool -> text(R.string.verdict_outside)
                        CandidateVerdict.Excluded -> text(R.string.verdict_excluded)
                        CandidateVerdict.Unreachable -> text(R.string.verdict_unreachable)
                    },
                    selected = item.verdict == CandidateVerdict.Selected,
                )
            }
        }
    }
}

@Composable
private fun layerText(layer: RouteLayer): String = when (layer) {
    RouteLayer.PrivateNetwork -> text(R.string.layer_private)
    RouteLayer.Mode -> text(R.string.mode_title)
    is RouteLayer.Rule -> text(R.string.layer_rule)
    is RouteLayer.TextRule -> text(R.string.layer_text, layer.line + 1u)
    is RouteLayer.TextGroup -> text(R.string.layer_group, layer.name)
    is RouteLayer.RuleSet -> text(R.string.layer_rule_set, layer.name)
    RouteLayer.BlockAds -> text(R.string.layer_ads)
    RouteLayer.BypassChina -> text(R.string.layer_china)
    is RouteLayer.System -> layer.name
    RouteLayer.DefaultExit -> text(R.string.layer_default)
}

/** The condition as text, except where the engine's own wording says nothing more. */
@Composable
private fun stepCondition(step: RouteStep): String? = when (step.layer) {
    RouteLayer.PrivateNetwork, RouteLayer.DefaultExit, is RouteLayer.RuleSet -> null
    RouteLayer.Mode -> when (step.condition) {
        "Global" -> text(R.string.mode_global)
        "Direct" -> text(R.string.mode_direct)
        else -> step.condition
    }
    else -> step.condition
}
