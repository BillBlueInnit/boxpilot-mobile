package io.github.billblueinnit.boxpilot.design

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.ktx.harmonize

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** The accents to choose from. Wallpaper colours need Android 12. */
enum class Accent(internal val seed: Color?) {
    WALLPAPER(null),
    BRAND(Color(0xFF4F6EF7)),
    TEAL(Color(0xFF00838F)),
    GREEN(Color(0xFF3A7D44)),
    AMBER(Color(0xFFB26A00)),
    ROSE(Color(0xFFC2405F)),
    ;

    companion object {
        val dynamicSupported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val available get() = if (dynamicSupported) entries else entries - WALLPAPER
        val default get() = if (dynamicSupported) WALLPAPER else BRAND
    }
}

/** Colours that carry a meaning Material has no role for, shifted towards the accent. */
@Immutable
data class SignalColors(
    val good: Color,
    val fair: Color,
    val poor: Color,
    val download: Color,
    val upload: Color,
)

private val LocalSignals = staticCompositionLocalOf<SignalColors> { error("BoxPilotTheme is missing") }

val MaterialTheme.signals: SignalColors
    @Composable @ReadOnlyComposable
    get() = LocalSignals.current

/** The spacing steps used everywhere; anything else is a mistake. */
object Space {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp

    /** Distance between the content and the edge of the screen. */
    val screen = 16.dp

    /** Readable measure for forms and lists on wide screens. */
    val contentWidth = 640.dp
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BoxPilotTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    accent: Accent = Accent.default,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val seed = accent.seed ?: Accent.BRAND.seed!!
    val scheme = if (accent.seed == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        remember(seed, dark) { dynamicColorScheme(seed, isDark = dark, isAmoled = false, style = PaletteStyle.TonalSpot) }
    }
    val signals = remember(scheme, dark) { signalColors(scheme, dark) }
    CompositionLocalProvider(LocalSignals provides signals) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            typography = BoxPilotTypography,
            content = content,
        )
    }
}

private fun signalColors(scheme: ColorScheme, dark: Boolean): SignalColors {
    fun tuned(light: Long, night: Long) = Color(if (dark) night else light).harmonize(scheme.primary)
    return SignalColors(
        good = tuned(0xFF1B7A48, 0xFF7ADBA3),
        fair = tuned(0xFF8A5B00, 0xFFF0C060),
        poor = scheme.error,
        download = scheme.primary,
        upload = scheme.tertiary,
    )
}

/**
 * Material's scale without its letter spacing. The spacing was tuned for Latin
 * text; between Chinese characters, or where both meet, it looks like a gap.
 */
private val BoxPilotTypography = Typography().run {
    fun TextStyle.even() = copy(letterSpacing = 0.sp)
    copy(
        titleMedium = titleMedium.even(),
        titleSmall = titleSmall.even(),
        bodyLarge = bodyLarge.even(),
        bodyMedium = bodyMedium.even(),
        bodySmall = bodySmall.even(),
        labelLarge = labelLarge.even(),
        labelMedium = labelMedium.even(),
        labelSmall = labelSmall.even(),
    )
}

/** Digits of equal width, so changing numbers do not shift what is beside them. */
val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")
