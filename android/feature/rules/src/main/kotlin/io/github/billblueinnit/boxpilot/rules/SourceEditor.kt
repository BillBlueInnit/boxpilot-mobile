package io.github.billblueinnit.boxpilot.rules

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.billblueinnit.boxpilot.design.ConfirmDialog
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.EngineException
import kotlinx.coroutines.launch

/** A plain text editor for the rule list ([ruleSet] null) or one rule-set. */
@Composable
fun SourceEditorScreen(ruleSet: String?, onClose: () -> Unit) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by retain { mutableStateOf<String?>(null) }
    // Not saved with the activity: a long list would not fit into what the
    // system stores for it, and that ends the app.
    val content = retain { TextFieldState() }
    var error by retain { mutableStateOf<String?>(null) }
    var discarding by remember { mutableStateOf(false) }
    LaunchedEffect(ruleSet) {
        // Not again after a rotation: the text may have been edited since.
        if (original != null) return@LaunchedEffect
        try {
            val loaded = engine.call { if (ruleSet == null) textRulesSource() else ruleSetSource(ruleSet) }
            original = loaded
            content.setTextAndPlaceCursorAtEnd(loaded)
        } catch (e: EngineException) {
            error = context.describe(e)
        }
    }
    val changed = original != null && content.text.toString() != original
    val close = { if (changed) discarding = true else onClose() }
    BackHandler(changed) { discarding = true }
    DetailScreen(
        text(if (ruleSet == null) R.string.rules_text else R.string.sets_edit_content),
        close,
        closes = true,
        actions = {
            TextButton(
                {
                    scope.launch {
                        try {
                            engine.call {
                                val edited = content.text.toString()
                                if (ruleSet == null) setTextRulesSource(edited) else setRuleSetSource(ruleSet, edited)
                            }
                            onClose()
                        } catch (e: EngineException) {
                            error = context.describe(e)
                        }
                    }
                },
                enabled = changed,
            ) { Text(text(R.string.action_save)) }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(Space.screen),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                error ?: text(R.string.text_format_hint).takeIf { ruleSet == null }.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceBright,
            ) {
                BasicTextField(
                    content,
                    Modifier
                        .fillMaxSize()
                        .padding(Space.lg),
                    enabled = original != null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                )
            }
        }
    }
    if (discarding) {
        ConfirmDialog(
            text(R.string.text_discard_title),
            text(R.string.text_discard),
            onClose,
            { discarding = false },
            destructive = true,
        )
    }
}
