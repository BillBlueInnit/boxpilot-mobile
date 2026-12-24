package io.github.billblueinnit.boxpilot.settings

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.billblueinnit.boxpilot.design.Accent
import io.github.billblueinnit.boxpilot.design.BoxPilotTheme
import io.github.billblueinnit.boxpilot.design.Choice
import io.github.billblueinnit.boxpilot.design.DetailScreen
import io.github.billblueinnit.boxpilot.design.Group
import io.github.billblueinnit.boxpilot.design.GroupTitle
import io.github.billblueinnit.boxpilot.design.PageList
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.design.RadioRow
import io.github.billblueinnit.boxpilot.design.Segments
import io.github.billblueinnit.boxpilot.design.Space
import io.github.billblueinnit.boxpilot.design.ThemeMode
import io.github.billblueinnit.boxpilot.design.text
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Appearance(val mode: ThemeMode, val accent: Accent)

/** Looks belong to this phone, not to the engine or a backup of it. */
class AppearanceStore(context: Context) {
    // Read synchronously: the first frame must already have the right colours.
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        Appearance(
            ThemeMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: ThemeMode.SYSTEM,
            Accent.available.firstOrNull { it.name == prefs.getString("accent", null) } ?: Accent.default,
        ),
    )
    val value: StateFlow<Appearance> = state.asStateFlow()

    fun set(appearance: Appearance) {
        prefs.edit {
            putString("mode", appearance.mode.name)
            putString("accent", appearance.accent.name)
        }
        state.value = appearance
    }
}

val LocalAppearance = staticCompositionLocalOf<AppearanceStore> { error("no appearance store") }

/** Each language in its own words, as every language list should be. */
internal val languages = listOf("en" to "English", "zh-Hans" to "简体中文", "zh-Hant" to "繁體中文", "ru" to "Русский")

@Composable
internal fun currentLanguage(): String {
    val tag = AppCompatDelegate.getApplicationLocales()[0]?.toLanguageTag() ?: return ""
    return languages.firstOrNull { tag.startsWith(it.first) }?.first ?: when {
        tag.startsWith("zh-TW") || tag.startsWith("zh-HK") -> "zh-Hant"
        tag.startsWith("zh") -> "zh-Hans"
        else -> ""
    }
}

@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val store = LocalAppearance.current
    val appearance by store.value.collectAsStateWithLifecycle()
    val selected = currentLanguage()
    var language by remember(selected) { mutableStateOf(selected) }
    val choose = { tag: String ->
        language = tag
        AppCompatDelegate.setApplicationLocales(
            if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag),
        )
    }
    DetailScreen(text(R.string.set_appearance), onBack) { padding ->
        PageList(padding) {
            item {
                Column {
                    GroupTitle(text(R.string.set_theme))
                    Segments(
                        appearance.mode,
                        listOf(
                            Choice(ThemeMode.SYSTEM, text(R.string.set_theme_system)),
                            Choice(ThemeMode.LIGHT, text(R.string.set_theme_light)),
                            Choice(ThemeMode.DARK, text(R.string.set_theme_dark)),
                        ),
                        { store.set(appearance.copy(mode = it)) },
                    )
                }
            }
            item {
                Group(title = text(R.string.set_color)) {
                    for (accent in Accent.available) {
                        row { shape ->
                            RadioRow(
                                text(
                                    when (accent) {
                                        Accent.WALLPAPER -> R.string.set_color_wallpaper
                                        Accent.BRAND -> R.string.set_color_brand
                                        Accent.TEAL -> R.string.set_color_teal
                                        Accent.GREEN -> R.string.set_color_green
                                        Accent.AMBER -> R.string.set_color_amber
                                        Accent.ROSE -> R.string.set_color_rose
                                    },
                                ),
                                accent == appearance.accent,
                                { store.set(appearance.copy(accent = accent)) },
                                shape = shape,
                                trailing = { Swatch(appearance.mode, accent) },
                            )
                        }
                    }
                }
            }
            item {
                Group(title = text(R.string.set_language)) {
                    row { shape ->
                        RadioRow(text(R.string.set_language_system), language.isEmpty(), { choose("") }, shape = shape)
                    }
                    for ((tag, name) in languages) {
                        row { shape -> RadioRow(name, language == tag, { choose(tag) }, shape = shape) }
                    }
                }
            }
        }
    }
}

/** Three tones of the scheme an accent produces, not the seed it starts from. */
@Composable
private fun Swatch(mode: ThemeMode, accent: Accent) = BoxPilotTheme(mode, accent) {
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        for (color in listOf(colors.primary, colors.secondary, colors.tertiary)) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}
