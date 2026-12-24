package io.github.billblueinnit.boxpilot

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.billblueinnit.boxpilot.activity.ConnectionsScreen
import io.github.billblueinnit.boxpilot.activity.DiagnosticsScreen
import io.github.billblueinnit.boxpilot.activity.LogsScreen
import io.github.billblueinnit.boxpilot.design.EmptyState
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.LocalFirstInPane
import io.github.billblueinnit.boxpilot.design.LocalNotify
import io.github.billblueinnit.boxpilot.design.Plane
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.TwoPaneWidth
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.pageColor
import io.github.billblueinnit.boxpilot.design.rememberNotify
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.home.HomeScreen
import io.github.billblueinnit.boxpilot.nodes.AddSheet
import io.github.billblueinnit.boxpilot.nodes.ImportHandler
import io.github.billblueinnit.boxpilot.nodes.NodesScreen
import io.github.billblueinnit.boxpilot.nodes.ScanScreen
import io.github.billblueinnit.boxpilot.nodes.SubscriptionEditScreen
import io.github.billblueinnit.boxpilot.rules.PoolsScreen
import io.github.billblueinnit.boxpilot.rules.RouteTestScreen
import io.github.billblueinnit.boxpilot.rules.RuleEditorScreen
import io.github.billblueinnit.boxpilot.rules.RuleSetEditScreen
import io.github.billblueinnit.boxpilot.rules.RuleSetsScreen
import io.github.billblueinnit.boxpilot.rules.RulesDestination
import io.github.billblueinnit.boxpilot.rules.RulesScreen
import io.github.billblueinnit.boxpilot.rules.ServiceLibraryScreen
import io.github.billblueinnit.boxpilot.rules.SourceEditorScreen
import io.github.billblueinnit.boxpilot.rules.TextRulesScreen
import io.github.billblueinnit.boxpilot.settings.AboutScreen
import io.github.billblueinnit.boxpilot.settings.AppearanceScreen
import io.github.billblueinnit.boxpilot.settings.ConfigScreen
import io.github.billblueinnit.boxpilot.settings.DataScreen
import io.github.billblueinnit.boxpilot.settings.LicensesScreen
import io.github.billblueinnit.boxpilot.settings.NetworkSettingsScreen
import io.github.billblueinnit.boxpilot.settings.PerAppScreen
import io.github.billblueinnit.boxpilot.settings.SettingsDestination
import io.github.billblueinnit.boxpilot.settings.SettingsScreen
import io.github.billblueinnit.boxpilot.settings.SourceSettingsScreen
import io.github.billblueinnit.boxpilot.settings.TestSettingsScreen
import kotlinx.serialization.Serializable

@Serializable private object Tabs
@Serializable private object EmptyPane
@Serializable private object Scan
@Serializable private data class SubscriptionEdit(val id: String? = null, val url: String = "", val name: String = "")
@Serializable private data class RuleEdit(val id: String? = null, val service: String? = null, val host: String? = null)
@Serializable private data class RouteTest(val query: String? = null)
@Serializable private object RuleSets
@Serializable private data class RuleSetEdit(val id: String? = null, val source: String? = null)
@Serializable private object ServiceLibrary
@Serializable private object TextRules
@Serializable private data class SourceEdit(val ruleSet: String? = null)
@Serializable private object Pools
@Serializable private object Connections
@Serializable private object Logs
@Serializable private object Diagnostics
@Serializable private object PerAppPage
@Serializable private object NetworkPage
@Serializable private object TestsPage
@Serializable private object SourcesPage
@Serializable private object AppearancePage
@Serializable private object DataPage
@Serializable private object ConfigPage
@Serializable private object AboutPage
@Serializable private object LicensesPage

private enum class Tab(val title: Int, val icon: Int, val selectedIcon: Int) {
    HOME(R.string.nav_home, R.drawable.ic_home, R.drawable.ic_home_filled),
    NODES(R.string.nav_nodes, R.drawable.ic_earth, R.drawable.ic_earth_filled),
    RULES(R.string.nav_rules, R.drawable.ic_route, R.drawable.ic_route_filled),
    SETTINGS(R.string.nav_settings, R.drawable.ic_settings, R.drawable.ic_settings_filled),
}

/**
 * The frame around every page: navigation, messages and imports. [incoming] is
 * text to import, from a link, another app or the scanner.
 */
@Composable
fun AppRoot(incoming: String?, onImport: (String) -> Unit, onImported: () -> Unit) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val navigation = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    var adding by rememberSaveable { mutableStateOf(false) }
    val failure by engine.openFailure.collectAsStateWithLifecycle()
    val notify = rememberNotify(snackbar)
    LaunchedEffect(Unit) {
        engine.notices.collect { notice -> context.describe(notice)?.let(notify) }
    }
    failure?.let {
        OpenFailure(it) { engine.start() }
        return
    }
    CompositionLocalProvider(LocalNotify provides notify) {
        Box(
            Modifier
                .fillMaxSize()
                .background(pageColor),
        ) {
            PageHost(navigation, Tabs) {
                composable<Tabs> { TabFrame(navigation::open, onImport, onAdd = { adding = true }) }
                pages(navigation, onImport)
            }
            val entry by navigation.currentBackStackEntryAsState()
            val aboveBar = entry?.destination?.hasRoute<Tabs>() != false
            SnackbarHost(
                snackbar,
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = if (aboveBar) 80.dp else 0.dp),
            )
        }
        if (adding) {
            AddSheet(
                onLink = { navigation.open(SubscriptionEdit()) },
                onScan = { navigation.open(Scan) },
                onContent = onImport,
                onDismiss = { adding = false },
            )
        }
        ImportHandler(
            incoming,
            onSubscription = { url, name -> navigation.open(SubscriptionEdit(url = url, name = name)) },
            onFinished = onImported,
        )
    }
}

/** A double tap opens one page, not two. */
private fun NavController.open(route: Any) = navigate(route) { launchSingleTop = true }

@Composable
private fun OpenFailure(detail: String, onRetry: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(pageColor),
        contentAlignment = Alignment.Center,
    ) {
        EmptyState(
            R.drawable.ic_error,
            text(R.string.error_open_title),
            body = "${text(R.string.error_storage)}\n$detail",
            action = { Button(onRetry) { Text(text(R.string.action_retry)) } },
        )
    }
}

/** How far the page underneath moves while the one above it moves by its whole width. */
private const val PARALLAX = 4

/**
 * Pages lie on each other: a new one slides in over the page it was opened
 * from, and going back slides it off again. Under a back gesture it follows the
 * finger, away from the edge the gesture came from. Nothing fades or shrinks:
 * all pages have the same colour, so two of them blended are just a mess.
 *
 * Beside a list ([slides] false) the list replaces what is shown, which only fades.
 */
@Composable
private fun PageHost(
    navigation: NavHostController,
    start: Any,
    modifier: Modifier = Modifier,
    slides: Boolean = true,
    graph: NavGraphBuilder.() -> Unit,
) {
    if (!slides) {
        NavHost(
            navController = navigation,
            startDestination = start,
            modifier = modifier,
            enterTransition = { fadeIn(tween(160)) },
            exitTransition = { fadeOut(tween(80)) },
            predictivePopEnterTransition = { fadeIn(tween(160)) },
            predictivePopExitTransition = { fadeOut(tween(80)) },
            builder = graph,
        )
        return
    }
    val settle = tween<IntOffset>(350, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))
    // Linear, or the page would run ahead of the finger.
    val follow = tween<IntOffset>(300, easing = LinearEasing)
    NavHost(
        navController = navigation,
        startDestination = start,
        modifier = modifier.clipToBounds(),
        enterTransition = { slideInHorizontally(settle) { it } },
        exitTransition = { slideOutHorizontally(settle) { -it / PARALLAX } },
        popEnterTransition = { slideInHorizontally(settle) { -it / PARALLAX } },
        popExitTransition = { slideOutHorizontally(settle) { it } },
        predictivePopEnterTransition = { edge -> slideInHorizontally(follow) { -it / PARALLAX * away(edge) } },
        predictivePopExitTransition = { edge -> slideOutHorizontally(follow) { it * away(edge) } },
        builder = graph,
    )
}

private fun away(edge: Int) = if (edge == BackEventCompat.EDGE_RIGHT) -1 else 1

/** A destination on opaque paper with a shadow at its sides, seen only while it moves. */
private inline fun <reified T : Any> NavGraphBuilder.page(noinline content: @Composable (NavBackStackEntry) -> Unit) =
    composable<T> { entry ->
        val paper = pageColor
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val reach = 16.dp.toPx()
                    // On dark paper a light shadow would not show.
                    val shade = Color.Black.copy(alpha = if (paper.luminance() < 0.5f) 0.5f else 0.16f)
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, shade), -reach, 0f),
                        Offset(-reach, 0f),
                        Size(reach, size.height),
                    )
                    drawRect(
                        Brush.horizontalGradient(listOf(shade, Color.Transparent), size.width, size.width + reach),
                        Offset(size.width, 0f),
                        Size(reach, size.height),
                    )
                    drawRect(paper)
                },
        ) { content(entry) }
    }

/** Every page behind the tabs. On a wide screen the same pages open beside a list. */
private fun NavGraphBuilder.pages(navigation: NavController, onImport: (String) -> Unit) {
    val back: () -> Unit = { navigation.popBackStack() }
    val open: (Any) -> Unit = { navigation.open(it) }
    page<Scan> {
        ScanScreen(back) { code ->
            back()
            onImport(code)
        }
    }
    page<SubscriptionEdit> {
        val route = it.toRoute<SubscriptionEdit>()
        SubscriptionEditScreen(route.id, route.url, route.name, back)
    }
    page<RuleEdit> {
        val route = it.toRoute<RuleEdit>()
        RuleEditorScreen(route.id, route.service, route.host, back)
    }
    page<RouteTest> {
        RouteTestScreen(it.toRoute<RouteTest>().query, { id -> open(RuleEdit(id = id)) }, back)
    }
    page<RuleSets> {
        RuleSetsScreen(back, { open(ServiceLibrary) }, { id, source -> open(RuleSetEdit(id, source)) })
    }
    page<RuleSetEdit> {
        val route = it.toRoute<RuleSetEdit>()
        RuleSetEditScreen(route.id, route.source, { id -> open(SourceEdit(id)) }, back)
    }
    page<ServiceLibrary> { ServiceLibraryScreen(back) }
    page<TextRules> { TextRulesScreen(back) { open(SourceEdit()) } }
    page<SourceEdit> { SourceEditorScreen(it.toRoute<SourceEdit>().ruleSet, back) }
    page<Pools> { PoolsScreen(back) }
    page<Connections> { ConnectionsScreen(back) { host -> open(RuleEdit(host = host)) } }
    page<Logs> { LogsScreen(back) }
    page<Diagnostics> { DiagnosticsScreen(back) }
    page<PerAppPage> { PerAppScreen(back) }
    page<NetworkPage> { NetworkSettingsScreen(back) }
    page<TestsPage> { TestSettingsScreen(back) }
    page<SourcesPage> { SourceSettingsScreen(back) }
    page<AppearancePage> { AppearanceScreen(back) }
    page<DataPage> { DataScreen(back) { open(ConfigPage) } }
    page<ConfigPage> { ConfigScreen(back) }
    page<AboutPage> { AboutScreen(back) { open(LicensesPage) } }
    page<LicensesPage> { LicensesScreen(back) }
}

/** Bottom bar on phones, rail on wide screens; the library decides by window size. */
@Composable
private fun TabFrame(open: (Any) -> Unit, onImport: (String) -> Unit, onAdd: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val states = rememberSaveableStateHolder()
    BackHandler(tab != Tab.HOME) { tab = Tab.HOME }
    NavigationSuiteScaffold(
        navigationSuiteItems = {
            for (item in Tab.entries) {
                item(
                    selected = item == tab,
                    onClick = { tab = item },
                    icon = { Icon(painterResource(if (item == tab) item.selectedIcon else item.icon), null) },
                    label = { Text(text(item.title), maxLines = 1) },
                )
            }
        },
        containerColor = pageColor,
        navigationSuiteColors = NavigationSuiteDefaults.colors(
            navigationBarContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            navigationRailContainerColor = pageColor,
        ),
    ) {
        AnimatedContent(
            tab,
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(80)) },
            label = "tab",
        ) { current ->
            states.SaveableStateProvider(current) {
                when (current) {
                    Tab.HOME -> HomeScreen(onAdd, { open(Connections) }, { open(Logs) }, { open(Diagnostics) })
                    Tab.NODES -> NodesScreen(
                        onAdd,
                        onEditSubscription = { id -> open(SubscriptionEdit(id = id)) },
                        onEditRule = { id -> open(RuleEdit(id = id)) },
                    )
                    Tab.RULES -> ListWithPages(open, onImport, ::rulesPage) { shown, show -> RulesScreen(shown, show) }
                    Tab.SETTINGS -> ListWithPages(open, onImport, ::settingsPage) { shown, show -> SettingsScreen(shown, show) }
                }
            }
        }
    }
}

private fun rulesPage(to: RulesDestination): Any = when (to) {
    is RulesDestination.Rule -> RuleEdit(id = to.id, service = to.service)
    RulesDestination.RouteTest -> RouteTest()
    RulesDestination.RuleSets -> RuleSets
    RulesDestination.TextRules -> TextRules
    RulesDestination.Pools -> Pools
}

private fun settingsPage(to: SettingsDestination): Any = when (to) {
    SettingsDestination.PER_APP -> PerAppPage
    SettingsDestination.NETWORK -> NetworkPage
    SettingsDestination.TESTS -> TestsPage
    SettingsDestination.SOURCES -> SourcesPage
    SettingsDestination.APPEARANCE -> AppearancePage
    SettingsDestination.DATA -> DataPage
    SettingsDestination.ABOUT -> AboutPage
}

/**
 * A list whose items open pages: over the whole screen on a phone, beside the
 * list where both fit. There the list learns which of them is shown.
 */
@Composable
private fun <D : Any> ListWithPages(
    openOver: (Any) -> Unit,
    onImport: (String) -> Unit,
    route: (D) -> Any,
    list: @Composable (shown: D?, show: (D) -> Unit) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    if (maxWidth < TwoPaneWidth) {
        list(null) { openOver(route(it)) }
        return@BoxWithConstraints
    }
    val pane = rememberNavController()
    val entry by pane.currentBackStackEntryAsState()
    var chosen by rememberSaveable { mutableStateOf<D?>(null) }
    val listWidth = maxWidth * 0.42f
    Row {
        Box(Modifier.width(listWidth)) {
            // Going back, or saving, can leave nothing beside the list.
            list(chosen.takeUnless { entry?.destination?.hasRoute<EmptyPane>() == true }) { to ->
                chosen = to
                // The list chooses what is shown; it does not stack pages up.
                pane.navigate(route(to)) { popUpTo<EmptyPane>() }
            }
        }
        val first = remember(entry) { pane.previousBackStackEntry?.destination?.hasRoute<EmptyPane>() == true }
        CompositionLocalProvider(LocalFirstInPane provides first) {
            PageHost(pane, EmptyPane, Modifier.weight(1f), slides = false) {
                composable<EmptyPane> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Plane(MaterialTheme.colorScheme.outlineVariant, Modifier.size(72.dp))
                    }
                }
                pages(pane, onImport)
            }
        }
    }
}
