package io.github.billblueinnit.boxpilot

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.billblueinnit.boxpilot.design.BoxPilotTheme
import io.github.billblueinnit.boxpilot.design.LocalCapabilities
import io.github.billblueinnit.boxpilot.design.LocalEngine
import io.github.billblueinnit.boxpilot.design.NoCapabilities
import io.github.billblueinnit.boxpilot.design.ThemeMode
import io.github.billblueinnit.boxpilot.nodes.readText
import io.github.billblueinnit.boxpilot.settings.LocalAppearance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val app get() = application as BoxPilotApp

    /** Text another app or a link asked to import; shown until it was handled. */
    private val incoming = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val engine = app.engine
        splash.setKeepOnScreenCondition { engine.overview.value == null && engine.openFailure.value == null }
        enableEdgeToEdge()
        // Not again after a rotation: the intent is still the old one.
        if (savedInstanceState == null) receive(intent)
        setContent {
            val appearance by app.appearance.value.collectAsStateWithLifecycle()
            val capabilities by produceState(NoCapabilities) {
                value = engine.capabilities()
            }
            // System bars, dialogs and the keyboard follow the app's theme too.
            LaunchedEffect(appearance.mode) {
                AppCompatDelegate.setDefaultNightMode(
                    when (appearance.mode) {
                        ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                        ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                        ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
                    },
                )
            }
            CompositionLocalProvider(
                LocalEngine provides engine,
                LocalAppearance provides app.appearance,
                LocalCapabilities provides capabilities,
            ) {
                BoxPilotTheme(appearance.mode, appearance.accent) {
                    val content by incoming.collectAsStateWithLifecycle()
                    AppRoot(content, { incoming.value = it }, { incoming.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onStart() {
        super.onStart()
        app.engine.setVisible(true)
    }

    override fun onStop() {
        // A rotation or theme change is not leaving.
        if (!isChangingConfigurations) app.engine.setVisible(false)
        super.onStop()
    }

    private fun receive(intent: Intent) {
        // Reopened from the recent apps: the system repeats an intent handled long ago.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let { incoming.value = it }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val file = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                when {
                    text != null -> incoming.value = text
                    file != null -> lifecycleScope.launch { incoming.value = readText(file).orEmpty() }
                }
            }
        }
    }
}
