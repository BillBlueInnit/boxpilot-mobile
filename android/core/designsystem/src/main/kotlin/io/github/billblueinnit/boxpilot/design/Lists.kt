package io.github.billblueinnit.boxpilot.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Lists follow the grouped style of current Android system apps: rows of one
 * group sit two density pixels apart, the group's outer corners are large and
 * the inner ones small. No dividers, borders or shadows.
 */

private val OuterCorner = 20.dp
private val InnerCorner = 4.dp

/** Gap between the rows of one group. */
val GroupGap: Dp = 2.dp

/** The shape of row [index] in a group of [count]. */
fun groupShape(index: Int, count: Int): Shape {
    val top = if (index == 0) OuterCorner else InnerCorner
    val bottom = if (index == count - 1) OuterCorner else InnerCorner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** Collects the rows of a group, so each gets the shape of its position. */
class GroupScope internal constructor() {
    internal val rows = mutableListOf<@Composable (Shape) -> Unit>()

    fun row(content: @Composable (Shape) -> Unit) {
        rows += content
    }
}

@Composable
fun Group(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
    content: GroupScope.() -> Unit,
) {
    val rows = GroupScope().apply(content).rows
    Column(modifier.fillMaxWidth()) {
        if (title != null) GroupTitle(title, action = action)
        Column(verticalArrangement = Arrangement.spacedBy(GroupGap)) {
            rows.forEachIndexed { index, row -> row(groupShape(index, rows.size)) }
        }
        if (footer != null) GroupFooter(footer)
    }
}

@Composable
fun GroupTitle(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(start = Space.lg, end = Space.xs, bottom = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier
                .weight(1f)
                .semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        action?.invoke(this)
    }
}

@Composable
fun GroupFooter(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(horizontal = Space.lg, vertical = Space.sm),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * A list row. The title keeps one line unless [titleLines] says otherwise;
 * supporting text wraps, because it explains.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    shape: Shape = groupShape(0, 1),
    /** What the title is the value of, for rows that show a current choice. */
    overline: String? = null,
    supporting: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    supportingLines: Int = 3,
    titleLines: Int = 1,
    selected: Boolean = false,
    /** Not null for a row with a check box: a screen reader says its state. */
    checked: Boolean? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val clickable = if (onClick != null || onLongClick != null) {
        Modifier.combinedClickable(
            enabled = enabled,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
            onClick = onClick ?: {},
        )
    } else {
        Modifier
    }
    val state = Modifier.semantics {
        when {
            checked != null -> {
                role = Role.Checkbox
                toggleableState = ToggleableState(checked)
            }
            selected -> this.selected = true
        }
    }
    RowSurface(shape, selected, modifier.then(Modifier.clip(shape)).then(clickable).then(state)) {
        RowContent(title, supporting, supportingColor, supportingLines, titleLines, enabled, leading, trailing, overline, selected)
    }
}

@Composable
private fun RowSurface(shape: Shape, selected: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier),
        shape = shape,
        color = if (selected) colors.secondaryContainer else colors.surfaceBright,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface,
        content = content,
    )
}

@Composable
private fun RowContent(
    title: String,
    supporting: String?,
    supportingColor: Color,
    supportingLines: Int,
    titleLines: Int,
    enabled: Boolean,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable RowScope.() -> Unit)?,
    overline: String? = null,
    selected: Boolean = false,
) {
    Row(
        Modifier
            .heightIn(min = 60.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = Space.lg, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        if (leading != null) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                Box(Modifier.widthIn(min = 24.dp), contentAlignment = Alignment.Center) { leading() }
            }
        }
        Column(Modifier.weight(1f)) {
            if (overline != null) {
                Text(
                    overline,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.Medium else null,
                // The container already says "selected"; dimmed text would say "disabled".
                color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Unspecified,
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (!supporting.isNullOrEmpty()) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = supportingColor,
                    maxLines = supportingLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke(this)
    }
}

@Composable
fun RowIcon(@DrawableRes icon: Int, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), null, Modifier.size(24.dp), tint = tint)
}

/** Says "opens a menu" (down) or "opens a page" (forward); always the same size. */
@Composable
fun Chevron(down: Boolean = false, label: String? = null) = Icon(
    painterResource(if (down) R.drawable.ic_expand_more else R.drawable.ic_chevron_right),
    label,
    Modifier.size(20.dp),
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Opens another page; [value] previews what is set there. */
@Composable
fun LinkRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = groupShape(0, 1),
    supporting: String? = null,
    value: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    /** Its page stands beside the list right now. */
    selected: Boolean = false,
) = ListRow(
    title = title,
    modifier = modifier,
    shape = shape,
    supporting = supporting,
    titleLines = 2,
    selected = selected,
    enabled = enabled,
    onClick = onClick,
    leading = icon?.let { { RowIcon(it) } },
    trailing = {
        if (value != null) RowValue(value)
        Chevron()
    },
)

@Composable
fun RowValue(value: String, modifier: Modifier = Modifier) {
    Text(
        value,
        modifier.widthIn(max = 160.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = groupShape(0, 1),
    supporting: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
) = RowSurface(
    shape,
    false,
    modifier
        .clip(shape)
        .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
) {
    RowContent(
        title,
        supporting,
        MaterialTheme.colorScheme.onSurfaceVariant,
        3,
        2,
        enabled,
        icon?.let { { RowIcon(it) } },
        // The row is the control; the switch only shows it.
        trailing = { Switch(checked, null, enabled = enabled) },
    )
}

/** One of several exclusive options, all visible at once. */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = groupShape(0, 1),
    supporting: String? = null,
    enabled: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) = RowSurface(
    shape,
    selected,
    modifier
        .clip(shape)
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
) {
    RowContent(
        title,
        supporting,
        MaterialTheme.colorScheme.onSurfaceVariant,
        3,
        2,
        enabled,
        { RadioButton(selected, null, enabled = enabled) },
        trailing,
        selected = selected,
    )
}

data class Choice<T>(val value: T, val label: String, val description: String? = null)

/** A setting with a few values, chosen from a menu anchored to the row. */
@Composable
fun <T> MenuRow(
    title: String,
    value: T,
    choices: List<Choice<T>>,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = groupShape(0, 1),
    supporting: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    /** Shows the value as the title, for a choice that matters more than its name. */
    prominent: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    val current = choices.firstOrNull { it.value == value }?.label.orEmpty()
    ListRow(
        title = if (prominent) current else title,
        modifier = modifier,
        shape = shape,
        overline = title.takeIf { prominent },
        supporting = supporting,
        titleLines = 2,
        enabled = enabled,
        onClick = { open = true },
        leading = icon?.let { { RowIcon(it) } },
        trailing = {
            Box {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    if (!prominent) RowValue(current)
                    Chevron(down = true)
                }
                ChoiceMenu(open, { open = false }, value, choices, onChoose)
            }
        },
    )
}

@Composable
fun <T> ChoiceMenu(
    open: Boolean,
    onDismiss: () -> Unit,
    value: T,
    choices: List<Choice<T>>,
    onChoose: (T) -> Unit,
) {
    DropdownMenu(open, onDismiss, shape = MaterialTheme.shapes.large) {
        for (choice in choices) {
            DropdownMenuItem(
                text = {
                    Column(Modifier.widthIn(max = 280.dp)) {
                        Text(choice.label)
                        if (choice.description != null) {
                            Text(
                                choice.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                onClick = {
                    onDismiss()
                    onChoose(choice.value)
                },
                trailingIcon = {
                    if (choice.value == value) Icon(painterResource(R.drawable.ic_check), null)
                },
                modifier = Modifier.semantics { selected = choice.value == value },
            )
        }
    }
}

/**
 * A few destinations of equal rank side by side. With very large text they
 * become an ordinary list, where the labels have room.
 */
@Composable
fun Tiles(items: List<Tile>, modifier: Modifier = Modifier) {
    if (LocalDensity.current.fontScale > 1.4f) {
        Group(modifier) {
            for (item in items) row { LinkRow(item.label, item.onClick, shape = it, icon = item.icon) }
        }
        return
    }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GroupGap)) {
        items.forEachIndexed { index, item ->
            val start = if (index == 0) OuterCorner else InnerCorner
            val end = if (index == items.lastIndex) OuterCorner else InnerCorner
            Surface(
                item.onClick,
                Modifier.weight(1f),
                shape = RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end),
                color = MaterialTheme.colorScheme.surfaceBright,
            ) {
                Column(
                    Modifier.padding(horizontal = Space.xs, vertical = Space.md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    RowIcon(item.icon, MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        item.label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

data class Tile(val label: String, @DrawableRes val icon: Int, val onClick: () -> Unit)

/** Vertical rhythm between the groups of a page. */
@Composable
fun GroupStack(
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier, Arrangement.spacedBy(Space.lg), horizontalAlignment, content)
}
