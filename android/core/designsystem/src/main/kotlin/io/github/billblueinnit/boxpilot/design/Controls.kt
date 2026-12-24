package io.github.billblueinnit.boxpilot.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.billblueinnit.boxpilot.ffi.Latency
import kotlinx.coroutines.delay

/** An icon button always says what it does: to a screen reader and on long press. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionIcon(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = modifier,
    ) {
        IconButton(onClick, enabled = enabled) {
            if (tint != null) {
                Icon(painterResource(icon), label, tint = tint)
            } else {
                Icon(painterResource(icon), label)
            }
        }
    }
}

/** Two to four short, exclusive options side by side. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> Segments(
    value: T,
    choices: List<Choice<T>>,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        choices.forEachIndexed { index, choice ->
            ToggleButton(
                checked = choice.value == value,
                onCheckedChange = { onChoose(choice.value) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceBright,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MinHeight),
            ) {
                Text(
                    choice.label,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(10.sp, MaterialTheme.typography.labelLarge.fontSize),
                )
            }
        }
    }
}

private val BadgeWidth = 40.dp

/** The two-letter region code of a node. A globe stands for "not known yet". */
@Composable
fun RegionBadge(code: String?, modifier: Modifier = Modifier, selected: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.size(width = BadgeWidth, height = 28.dp),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.primary else colors.surfaceContainerHighest,
        contentColor = if (selected) colors.onPrimary else colors.onSurfaceVariant,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (code != null) {
                val name = regionName(code)
                Text(
                    code,
                    Modifier.semantics { contentDescription = name },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            } else {
                Icon(painterResource(R.drawable.ic_earth), null, Modifier.size(16.dp))
            }
        }
    }
}

/** An icon as wide as a [RegionBadge], for a row among nodes that is not a node. */
@Composable
fun BadgeIcon(@DrawableRes icon: Int) = Box(Modifier.width(BadgeWidth), contentAlignment = Alignment.Center) { RowIcon(icon) }

@Composable
fun LatencyLabel(latency: Latency, modifier: Modifier = Modifier) {
    val signals = MaterialTheme.signals
    val (label, color) = when (latency) {
        Latency.Unknown -> return
        Latency.Testing -> text(R.string.nodes_testing) to MaterialTheme.colorScheme.onSurfaceVariant
        Latency.Unreachable -> text(R.string.nodes_unreachable) to signals.poor
        is Latency.Measured -> text(R.string.unit_ms, latency.ms) to when {
            latency.ms < 200u -> signals.good
            latency.ms < 500u -> signals.fair
            else -> signals.poor
        }
    }
    Text(label, modifier, color = color, style = MaterialTheme.typography.labelLarge.tabular, maxLines = 1)
}

/** A small quiet tag beside a title. */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SearchField(
    query: String,
    onQuery: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onQuery,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                ActionIcon(R.drawable.ic_close, text(R.string.action_clear), { onQuery("") })
            } else {
                trailing?.invoke()
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

/** A labelled form field. Errors replace the hint, so nothing moves twice. */
@Composable
fun FormField(
    value: String,
    onValue: (String) -> Unit,
    /** `null` only where something right above already names the field. */
    label: String?,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    keyboard: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onDone: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val note = error ?: hint
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        modifier = modifier.fillMaxWidth(),
        label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        supportingText = note?.let { { Text(it) } },
        isError = error != null,
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        maxLines = if (singleLine) 1 else 8,
        shape = MaterialTheme.shapes.medium,
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            imeAction = if (singleLine) imeAction else ImeAction.Default,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
    )
}

@Composable
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Space.xxl, vertical = Space.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(
            painterResource(icon),
            null,
            Modifier
                .padding(bottom = Space.sm)
                .size(40.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (body != null) {
            Text(
                body,
                Modifier.widthIn(max = 320.dp),
                // Lines of similar length: a single word on the last one looks like a mistake.
                style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) Box(Modifier.padding(top = Space.sm)) { action() }
    }
}

/** Shown only when loading takes noticeable time; a flash would be worse. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Loading(modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        visible = true
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (visible) LoadingIndicator()
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    body: String? = null,
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = body?.let { { Text(it) } },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                colors = if (destructive) {
                    ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.textButtonColors()
                },
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onDismiss) { Text(text(R.string.action_cancel)) } },
    )
}

/** Edits one value. [save] returns an error to show, or null when it was kept. */
@Composable
fun InputDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    save: suspend (String) -> String?,
    hint: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
) {
    var value by rememberSaveable { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(pending) {
        val candidate = pending ?: return@LaunchedEffect
        error = save(candidate)
        pending = null
        if (error == null) onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            FormField(
                value = value,
                onValue = {
                    value = it
                    error = null
                },
                label = title,
                hint = hint,
                error = error,
                keyboard = keyboard,
                imeAction = ImeAction.Done,
                onDone = { pending = value },
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton({ pending = value }, enabled = pending == null) { Text(text(R.string.action_save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(text(R.string.action_cancel)) } },
    )
}

/**
 * A bottom sheet whose content scrolls when it has to. It covers the page's
 * messages, so it shows its own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(
    onDismiss: () -> Unit,
    title: String? = null,
    scrolls: Boolean = true,
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            SheetValue.Hidden,
            setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val messages = remember { SnackbarHostState() }
        Box {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(start = Space.screen, end = Space.screen, bottom = Space.xl),
            ) {
                if (title != null) {
                    Text(
                        title,
                        Modifier.padding(start = Space.sm, end = Space.sm, bottom = Space.lg),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                CompositionLocalProvider(LocalNotify provides rememberNotify(messages), content = content)
            }
            SnackbarHost(messages, Modifier.align(Alignment.BottomCenter))
        }
    }
}
