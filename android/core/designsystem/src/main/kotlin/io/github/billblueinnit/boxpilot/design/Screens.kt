package io.github.billblueinnit.boxpilot.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The page background; rows and cards sit on it one step brighter. */
val pageColor
    @Composable get() = MaterialTheme.colorScheme.surfaceContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun barColors() = TopAppBarDefaults.topAppBarColors(
    containerColor = pageColor,
    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)

/** From this width a list and what it opens fit side by side. */
val TwoPaneWidth = 840.dp

/** The page beside a list has nothing to go back to: the list is still there. */
val LocalFirstInPane = staticCompositionLocalOf { false }

/** A page pushed onto the stack: small title bar with a way back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    closes: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floatingAction: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    val firstInPane = LocalFirstInPane.current
    Scaffold(
        modifier = modifier
            .nestedScroll(scroll.nestedScrollConnection)
            .imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (closes || !firstInPane) {
                        ActionIcon(
                            if (closes) R.drawable.ic_close else R.drawable.ic_arrow_back,
                            text(if (closes) R.string.action_close else R.string.action_back),
                            onBack,
                        )
                    }
                },
                actions = actions,
                colors = barColors(),
                scrollBehavior = scroll,
            )
        },
        bottomBar = bottomBar,
        floatingActionButton = floatingAction,
        containerColor = pageColor,
        contentWindowInsets = WindowInsets.safeDrawing,
        content = content,
    )
}

/** The title of a tab's first page: larger than on the pages behind it. */
@Composable
fun TabTitle(title: String) =
    Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** The first page of a tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabScreen(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { TabTitle(title) },
                actions = actions,
                colors = barColors(),
                scrollBehavior = scroll,
            )
        },
        containerColor = pageColor,
        // The navigation bar below belongs to the app frame.
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        content = content,
    )
}

/** The scrolling body of most pages: centred at a readable width on tablets. */
@Composable
fun PageList(
    padding: PaddingValues,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    spacing: Arrangement.Vertical = Arrangement.spacedBy(Space.lg),
    content: LazyListScope.() -> Unit,
) {
    val direction = LocalLayoutDirection.current
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier
                .widthIn(max = Space.contentWidth + Space.screen * 2)
                .fillMaxWidth(),
            state = state,
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + Space.screen,
                end = padding.calculateEndPadding(direction) + Space.screen,
                top = padding.calculateTopPadding() + Space.sm,
                bottom = padding.calculateBottomPadding() + Space.xl,
            ),
            verticalArrangement = spacing,
            content = content,
        )
    }
}
