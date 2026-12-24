package io.github.billblueinnit.boxpilot.activity

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RowIcon
import io.github.billblueinnit.boxpilot.design.RowValue
import io.github.billblueinnit.boxpilot.design.signals
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.DiagnosticOutcome
import io.github.billblueinnit.boxpilot.ffi.DiagnosticResult
import io.github.billblueinnit.boxpilot.ffi.DiagnosticStep

/** Each hop between the phone and the exit, with advice where one fails. */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val engine = LocalEngine.current
    var run by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<DiagnosticResult>?>(null) }
    LaunchedEffect(run) {
        results = null
        results = runCatching { engine.call { diagnose() } }.getOrDefault(emptyList())
    }
    DetailScreen(text(R.string.home_diagnostics), onBack) { padding ->
        PageList(padding) {
            item {
                Group {
                    for (step in DiagnosticStep.entries) {
                        row { shape -> StepRow(step, results?.firstOrNull { it.step == step }?.outcome, shape) }
                    }
                }
            }
            item {
                Button({ run++ }, Modifier.fillMaxWidth(), enabled = results != null) { Text(text(R.string.diag_run)) }
            }
        }
    }
}

@Composable
private fun StepRow(step: DiagnosticStep, outcome: DiagnosticOutcome?, shape: androidx.compose.ui.graphics.Shape) {
    val advice = when (step) {
        DiagnosticStep.NETWORK -> R.string.diag_failed_network
        DiagnosticStep.DNS -> R.string.diag_failed_dns
        DiagnosticStep.PROXY, DiagnosticStep.EXIT -> R.string.diag_failed_proxy
        DiagnosticStep.CORE -> null
    }
    ListRow(
        text(
            when (step) {
                DiagnosticStep.NETWORK -> R.string.diag_network
                DiagnosticStep.DNS -> R.string.diag_dns
                DiagnosticStep.CORE -> R.string.diag_core
                DiagnosticStep.PROXY -> R.string.diag_proxy
                DiagnosticStep.EXIT -> R.string.diag_exit
            },
        ),
        shape = shape,
        supporting = when (outcome) {
            null -> null
            is DiagnosticOutcome.Passed -> outcome.detail
            is DiagnosticOutcome.Failed -> listOfNotNull(advice?.let { text(it) }, outcome.detail).joinToString("\n")
            DiagnosticOutcome.Skipped -> text(R.string.diag_skipped)
        },
        supportingLines = 5,
        leading = {
            when (outcome) {
                null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                is DiagnosticOutcome.Passed -> RowIcon(R.drawable.ic_check_circle, MaterialTheme.signals.good)
                is DiagnosticOutcome.Failed -> RowIcon(R.drawable.ic_error, MaterialTheme.signals.poor)
                DiagnosticOutcome.Skipped -> RowIcon(R.drawable.ic_schedule)
            }
        },
        trailing = {
            if (outcome is DiagnosticOutcome.Passed) RowValue(text(R.string.unit_ms, outcome.ms))
        },
    )
}
