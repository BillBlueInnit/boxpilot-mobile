package io.github.billblueinnit.boxpilot

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

/** Pages move a little in the direction of travel and overlap, so nothing blank shows between them. */
@Composable
private fun PageHost(
    navigation: NavHostController,
    start: Any,
    modifier: Modifier = Modifier,
    graph: NavGraphBuilder.() -> Unit,
) {
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val slide = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    NavHost(
        navController = navigation,
        startDestination = start,
        modifier = modifier,
        enterTransition = { slideInHorizontally(slide) { it / 8 } + fadeIn(fade) },
        exitTransition = { slideOutHorizontally(slide) { -it / 8 } + fadeOut(fade) },
        popEnterTransition = { slideInHorizontally(slide) { -it / 8 } + fadeIn(fade) },
        popExitTransition = { slideOutHorizontally(slide) { it / 8 } + fadeOut(fade) },
        builder = graph,
    )
}

/** Every page behind the tabs. On a wide screen the same pages open beside a list. */
private fun NavGraphBuilder.pages(navigation: NavController, onImport: (String) -> Unit) {
    val back: () -> Unit = { navigation.popBackStack() }
    val open: (Any) -> Unit = { navigation.open(it) }
    composable<Scan> {
        ScanScreen(back) { code ->
            back()
            onImport(code)
        }
    }
    composable<SubscriptionEdit> {
        val route = it.toRoute<SubscriptionEdit>()
        SubscriptionEditScreen(route.id, route.url, route.name, back)
    }
    composable<RuleEdit> {
        val route = it.toRoute<RuleEdit>()
        RuleEditorScreen(route.id, route.service, route.host, back)
    }
    composable<RouteTest> {
        RouteTestScreen(it.toRoute<RouteTest>().query, { id -> open(RuleEdit(id = id)) }, back)
    }
    composable<RuleSets> {
        RuleSetsScreen(back, { open(ServiceLibrary) }, { id, source -> open(RuleSetEdit(id, source)) })
    }
    composable<RuleSetEdit> {
        val route = it.toRoute<RuleSetEdit>()
        RuleSetEditScreen(route.id, route.source, { id -> open(SourceEdit(id)) }, back)
    }
    composable<ServiceLibrary> { ServiceLibraryScreen(back) }
    composable<TextRules> { TextRulesScreen(back) { open(SourceEdit()) } }
    composable<SourceEdit> { SourceEditorScreen(it.toRoute<SourceEdit>().ruleSet, back) }
    composable<Pools> { PoolsScreen(back) }
    composable<Connections> { ConnectionsScreen(back) { host -> open(RuleEdit(host = host)) } }
    composable<Logs> { LogsScreen(back) }
    composable<Diagnostics> { DiagnosticsScreen(back) }
    composable<PerAppPage> { PerAppScreen(back) }
    composable<NetworkPage> { NetworkSettingsScreen(back) }
    composable<TestsPage> { TestSettingsScreen(back) }
    composable<SourcesPage> { SourceSettingsScreen(back) }
    composable<AppearancePage> { AppearanceScreen(back) }
    composable<DataPage> { DataScreen(back) { open(ConfigPage) } }
    composable<ConfigPage> { ConfigScreen(back) }
    composable<AboutPage> { AboutScreen(back) { open(LicensesPage) } }
    composable<LicensesPage> { LicensesScreen(back) }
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
            transitionSpec = { fadeIn(androidx.compose.animation.core.tween(160)) togetherWith fadeOut(androidx.compose.animation.core.tween(80)) },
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
            PageHost(pane, EmptyPane, Modifier.weight(1f)) {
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
