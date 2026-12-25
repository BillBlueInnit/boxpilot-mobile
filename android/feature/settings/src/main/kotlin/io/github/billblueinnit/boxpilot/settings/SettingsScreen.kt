package io.github.billblueinnit.boxpilot.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.InputDialog
import io.github.billblueinnit.boxpilot.design.LinkRow
import io.github.billblueinnit.boxpilot.design.ListRow
import io.github.billblueinnit.boxpilot.design.Loading
import io.github.billblueinnit.boxpilot.design.LocalCapabilities
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.MenuRow
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.SwitchRow
import io.github.billblueinnit.boxpilot.design.TabScreen
import io.github.billblueinnit.boxpilot.design.ThemeMode
import io.github.billblueinnit.boxpilot.design.describe
import io.github.billblueinnit.boxpilot.design.intervalText
import io.github.billblueinnit.boxpilot.design.label
import io.github.billblueinnit.boxpilot.design.open
import io.github.billblueinnit.boxpilot.design.plural
import io.github.billblueinnit.boxpilot.design.rememberActions
import io.github.billblueinnit.boxpilot.design.text
import io.github.billblueinnit.boxpilot.ffi.EngineSettings
import io.github.billblueinnit.boxpilot.ffi.LogLevel
import io.github.billblueinnit.boxpilot.ffi.SettingsPatch
import io.github.billblueinnit.boxpilot.ffi.TunStack
import io.github.billblueinnit.boxpilot.vpn.PerApp

/** What the settings list opens. */
enum class SettingsDestination { PER_APP, NETWORK, TESTS, SOURCES, APPEARANCE, DATA, UPDATES, ABOUT }

@Composable
fun SettingsScreen(shown: SettingsDestination?, open: (SettingsDestination) -> Unit, modifier: Modifier = Modifier) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    val actions = rememberActions()
    val settings by engine.settings.collectAsStateWithLifecycle()
    val appearance by LocalAppearance.current.value.collectAsStateWithLifecycle()
    val updates by engine.updates.collectAsStateWithLifecycle()
    var perApp by remember { mutableStateOf(PerApp.read(context)) }
    LifecycleResumeEffect(Unit) {
        perApp = PerApp.read(context)
        onPauseOrDispose {}
    }
    TabScreen(text(R.string.nav_settings), modifier) { padding ->
        val current = settings
        if (current == null) {
            Loading(Modifier.padding(padding))
            return@TabScreen
        }
        PageList(padding) {
            item(key = "connection") {
                Group(title = text(R.string.set_connection)) {
                    row {
                        SwitchRow(
                            text(R.string.set_on_launch),
                            current.connectOnLaunch,
                            { on -> actions.run { updateSettings(SettingsPatch(connectOnLaunch = on)) } },
                            shape = it,
                            icon = R.drawable.ic_bolt,
                        )
                    }
                    row {
                        LinkRow(
                            text(R.string.set_always_on),
                            { context.open(Intent(Settings.ACTION_VPN_SETTINGS)) },
                            shape = it,
                            supporting = text(R.string.set_always_on_desc),
                            icon = R.drawable.ic_vpn_key,
                        )
                    }
                    row {
                        LinkRow(
                            text(R.string.set_per_app),
                            { open(SettingsDestination.PER_APP) },
                            shape = it,
                            supporting = when (perApp.mode) {
                                PerApp.Mode.ALL -> text(R.string.set_per_app_all)
                                PerApp.Mode.INCLUDE -> text(R.string.set_per_app_include)
                                PerApp.Mode.EXCLUDE -> text(R.string.set_per_app_exclude)
                            } + if (perApp.mode == PerApp.Mode.ALL) {
                                ""
                            } else {
                                " · " + plural(R.plurals.set_per_app_count, perApp.packages.size)
                            },
                            icon = R.drawable.ic_apps,
                            selected = shown == SettingsDestination.PER_APP,
                        )
                    }
                }
            }
            item(key = "network") {
                Group(title = text(R.string.set_group_network)) {
                    row {
                        LinkRow(
                            text(R.string.set_network),
                            { open(SettingsDestination.NETWORK) },
                            shape = it,
                            supporting = listOfNotNull(
                                current.dnsRemote.substringAfter("://").substringBefore('/'),
                                "IPv6".takeIf { current.ipv6 },
                                "FakeIP".takeIf { current.fakeIp },
                            ).joinToString(" · "),
                            icon = R.drawable.ic_dns,
                            selected = shown == SettingsDestination.NETWORK,
                        )
                    }
                    row {
                        LinkRow(
                            text(R.string.set_tests),
                            { open(SettingsDestination.TESTS) },
                            shape = it,
                            supporting = intervalText(current.testIntervalMin.toInt()),
                            icon = R.drawable.ic_speed,
                            selected = shown == SettingsDestination.TESTS,
                        )
                    }
                    row {
                        LinkRow(
                            text(R.string.set_sources_page),
                            { open(SettingsDestination.SOURCES) },
                            shape = it,
                            icon = R.drawable.ic_cloud_download,
                            selected = shown == SettingsDestination.SOURCES,
                        )
                    }
                }
            }
            item(key = "app") {
                Group {
                    row {
                        LinkRow(
                            text(R.string.set_appearance),
                            { open(SettingsDestination.APPEARANCE) },
                            shape = it,
                            supporting = listOf(
                                text(
                                    when (appearance.mode) {
                                        ThemeMode.SYSTEM -> R.string.set_theme_system
                                        ThemeMode.LIGHT -> R.string.set_theme_light
                                        ThemeMode.DARK -> R.string.set_theme_dark
                                    },
                                ),
                                languages.firstOrNull { it.first == currentLanguage() }?.second,
                            ).filterNotNull().joinToString(" · "),
                            icon = R.drawable.ic_palette,
                            selected = shown == SettingsDestination.APPEARANCE,
                        )
                    }
                    row {
                        LinkRow(
                            text(R.string.set_data),
                            { open(SettingsDestination.DATA) },
                            shape = it,
                            supporting = listOf(R.string.set_backup, R.string.set_restore, R.string.action_reset)
                                .map { text(it) }.joinToString(" · "),
                            icon = R.drawable.ic_settings_backup_restore,
                            selected = shown == SettingsDestination.DATA,
                        )
                    }
                    row {
                        val newer = updates?.available
                        LinkRow(
                            text(R.string.upd_title),
                            { open(SettingsDestination.UPDATES) },
                            shape = it,
                            supporting = if (newer != null) {
                                text(R.string.upd_available, newer.version)
                            } else {
                                text(R.string.upd_current, updates?.current.orEmpty())
                            },
                            icon = R.drawable.ic_system_update,
                            selected = shown == SettingsDestination.UPDATES,
                        )
                    }
                    row {
                        LinkRow(
                            text(R.string.set_about),
                            { open(SettingsDestination.ABOUT) },
                            shape = it,
                            icon = R.drawable.ic_info,
                            selected = shown == SettingsDestination.ABOUT,
                        )
                    }
                }
            }
        }
    }
}

/** A value edited in a dialog; the engine checks it before it is kept. */
@Composable
internal fun ValueRow(
    title: String,
    value: String,
    shape: androidx.compose.ui.graphics.Shape,
    patch: (String) -> SettingsPatch,
    supporting: String? = null,
    keyboard: KeyboardType = KeyboardType.Uri,
) {
    val engine = LocalEngine.current
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    ListRow(
        title,
        shape = shape,
        supporting = value.ifEmpty { supporting ?: text(R.string.label_none) },
        supportingLines = 2,
        onClick = { editing = true },
    )
    if (editing) {
        InputDialog(
            title,
            value,
            { editing = false },
            save = { input ->
                runCatching { engine.call { updateSettings(patch(input.trim())) } }.exceptionOrNull()?.let(context::describe)
            },
            hint = supporting,
            keyboard = keyboard,
        )
    }
}

@Composable
private fun SettingsPage(title: Int, onBack: () -> Unit, content: androidx.compose.foundation.lazy.LazyListScope.(EngineSettings) -> Unit) {
    val settings by LocalEngine.current.settings.collectAsStateWithLifecycle()
    DetailScreen(text(title), onBack) { padding ->
        val current = settings
        if (current == null) Loading() else PageList(padding) { content(current) }
    }
}

@Composable
fun NetworkSettingsScreen(onBack: () -> Unit) {
    val actions = rememberActions()
    val chooseStack = LocalCapabilities.current.chooseStack
    val patch = { change: SettingsPatch -> actions.run { updateSettings(change) } }
    SettingsPage(R.string.set_network, onBack) { settings ->
        item {
            Group(title = "DNS") {
                row { shape ->
                    ValueRow(
                        text(R.string.set_dns_remote),
                        settings.dnsRemote,
                        shape,
                        { SettingsPatch(dnsRemote = it) },
                        text(R.string.set_dns_remote_desc),
                    )
                }
                row { shape ->
                    ValueRow(
                        text(R.string.set_dns_direct),
                        settings.dnsDirect,
                        shape,
                        { SettingsPatch(dnsDirect = it) },
                        text(R.string.set_dns_direct_desc),
                    )
                }
                row { shape ->
                    SwitchRow(
                        text(R.string.set_fake_ip),
                        settings.fakeIp,
                        { patch(SettingsPatch(fakeIp = it)) },
                        shape = shape,
                        supporting = text(R.string.set_fake_ip_desc),
                    )
                }
            }
        }
        item {
            Group(title = text(R.string.set_group_network)) {
                row { shape ->
                    SwitchRow(
                        text(R.string.set_ipv6),
                        settings.ipv6,
                        { patch(SettingsPatch(ipv6 = it)) },
                        shape = shape,
                        supporting = text(R.string.set_ipv6_desc),
                    )
                }
                row { shape ->
                    SwitchRow(
                        text(R.string.set_udp),
                        settings.proxyUdp,
                        { patch(SettingsPatch(proxyUdp = it)) },
                        shape = shape,
                        supporting = text(R.string.set_udp_desc),
                    )
                }
                row { shape ->
                    SwitchRow(
                        text(R.string.set_quic),
                        settings.blockQuic,
                        { patch(SettingsPatch(blockQuic = it)) },
                        shape = shape,
                        supporting = text(R.string.set_quic_desc),
                    )
                }
                row { shape ->
                    SwitchRow(
                        text(R.string.set_lan),
                        settings.allowLan,
                        { patch(SettingsPatch(allowLan = it)) },
                        shape = shape,
                        supporting = text(R.string.set_lan_desc, settings.mixedPort),
                    )
                }
            }
        }
        item {
            Group(title = text(R.string.sub_advanced)) {
                row { shape ->
                    ValueRow(
                        text(R.string.set_port),
                        settings.mixedPort.toString(),
                        shape,
                        // Out of range becomes 0, which the engine refuses with a reason.
                        { SettingsPatch(mixedPort = it.toUShortOrNull() ?: 0u) },
                        keyboard = KeyboardType.Number,
                    )
                }
                if (chooseStack) {
                    row { shape ->
                        MenuRow(
                            text(R.string.set_stack),
                            settings.tunStack,
                            listOf(
                                Choice(TunStack.MIXED, "Mixed"),
                                Choice(TunStack.SYSTEM, "System"),
                                Choice(TunStack.GVISOR, "gVisor"),
                            ),
                            { patch(SettingsPatch(tunStack = it)) },
                            shape = shape,
                        )
                    }
                }
                row { shape ->
                    MenuRow(
                        text(R.string.set_mtu),
                        settings.tunMtu,
                        (listOf(1280u, 1500u, 4064u, 9000u) + settings.tunMtu).distinct().sorted().map { Choice(it, "$it") },
                        { patch(SettingsPatch(tunMtu = it)) },
                        shape = shape,
                    )
                }
            }
        }
        item {
            Group(title = text(R.string.set_logging)) {
                row { shape ->
                    SwitchRow(
                        text(R.string.set_record_logs),
                        settings.recordLogs,
                        { patch(SettingsPatch(recordLogs = it)) },
                        shape = shape,
                    )
                }
                row { shape ->
                    MenuRow(
                        text(R.string.logs_level),
                        settings.logLevel,
                        LogLevel.entries.map { Choice(it, text(it.label)) },
                        { patch(SettingsPatch(logLevel = it)) },
                        shape = shape,
                        enabled = settings.recordLogs,
                    )
                }
            }
        }
    }
}

@Composable
fun TestSettingsScreen(onBack: () -> Unit) {
    val actions = rememberActions()
    val patch = { change: SettingsPatch -> actions.run { updateSettings(change) } }
    SettingsPage(R.string.set_tests, onBack) { settings ->
        item {
            Group {
                row { shape ->
                    SwitchRow(
                        text(R.string.set_auto_test),
                        settings.autoTestNodes,
                        { patch(SettingsPatch(autoTestNodes = it)) },
                        shape = shape,
                        supporting = text(R.string.set_auto_test_desc),
                    )
                }
                row { shape ->
                    MenuRow(
                        text(R.string.set_test_interval),
                        settings.testIntervalMin,
                        (listOf(5u, 10u, 30u, 60u, 180u) + settings.testIntervalMin).distinct().sorted()
                            .map { Choice(it, intervalText(it.toInt())) },
                        { patch(SettingsPatch(testIntervalMin = it)) },
                        shape = shape,
                    )
                }
                row { shape ->
                    ValueRow(text(R.string.set_test_url), settings.testUrl, shape, { SettingsPatch(testUrl = it) })
                }
            }
        }
    }
}

/** Where subscriptions and rule-sets come from, and how they are fetched. */
@Composable
fun SourceSettingsScreen(onBack: () -> Unit) {
    val actions = rememberActions()
    val patch = { change: SettingsPatch -> actions.run { updateSettings(change) } }
    SettingsPage(R.string.set_sources_page, onBack) { settings ->
        item {
            Group(title = text(R.string.set_subscriptions)) {
                row { shape ->
                    MenuRow(
                        text(R.string.sub_interval),
                        settings.subscriptionIntervalMin,
                        (listOf(60u, 180u, 360u, 720u, 1440u) + settings.subscriptionIntervalMin).distinct().sorted()
                            .map { Choice(it, intervalText(it.toInt())) },
                        { patch(SettingsPatch(subscriptionIntervalMin = it)) },
                        shape = shape,
                    )
                }
                row { shape ->
                    ValueRow(
                        text(R.string.sub_user_agent),
                        settings.subscriptionUserAgent,
                        shape,
                        { SettingsPatch(subscriptionUserAgent = it) },
                        keyboard = KeyboardType.Text,
                    )
                }
                row { shape ->
                    MenuRow(
                        text(R.string.set_sub_timeout),
                        settings.subscriptionTimeoutSecs,
                        (listOf(15u, 30u, 60u, 120u) + settings.subscriptionTimeoutSecs).distinct().sorted()
                            .map { Choice(it, "$it s") },
                        { patch(SettingsPatch(subscriptionTimeoutSecs = it)) },
                        shape = shape,
                    )
                }
            }
        }
        item {
            Group(title = text(R.string.rules_sets)) {
                row { shape ->
                    SwitchRow(
                        text(R.string.set_sources_proxy),
                        settings.ruleSetsViaProxy,
                        { patch(SettingsPatch(ruleSetsViaProxy = it)) },
                        shape = shape,
                    )
                }
                row { shape ->
                    ValueRow(text(R.string.set_github_mirror), settings.githubMirror, shape, { SettingsPatch(githubMirror = it) })
                }
                row { shape ->
                    ValueRow(text(R.string.set_geosite), settings.geositeUrl, shape, { SettingsPatch(geositeUrl = it) })
                }
                row { shape ->
                    ValueRow(text(R.string.set_geoip), settings.geoipUrl, shape, { SettingsPatch(geoipUrl = it) })
                }
            }
        }
    }
}
