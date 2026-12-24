package io.github.billblueinnit.boxpilot.design

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import io.github.billblueinnit.boxpilot.engine.EngineClient
import io.github.billblueinnit.boxpilot.ffi.BoxPilot
import io.github.billblueinnit.boxpilot.ffi.Capabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The process-wide engine, provided once at the root. */
val LocalEngine = staticCompositionLocalOf<EngineClient> { error("no engine") }

/** Until the engine answered: nothing optional is offered. */
val NoCapabilities = Capabilities(matchApps = false, backgroundEngine = false, chooseStack = false)

val LocalCapabilities = compositionLocalOf { NoCapabilities }

/** Shows one short message at the bottom of the screen. */
val LocalNotify = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Shows messages in [host], for [LocalNotify]. The newest one matters; a queue would tell old news. */
@Composable
fun rememberNotify(host: SnackbarHostState): (String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(host, scope) {
        { message ->
            scope.launch {
                host.currentSnackbarData?.dismiss()
                host.showSnackbar(message)
            }
        }
    }
}

/**
 * Runs engine calls started by a tap. A refusal becomes a message in the
 * user's language; nothing fails silently.
 */
class Actions internal constructor(
    private val scope: CoroutineScope,
    private val engine: EngineClient,
    private val context: Context,
    private val notify: (String) -> Unit,
) {
    fun run(onDone: () -> Unit = {}, block: suspend BoxPilot.() -> Unit) {
        scope.launch {
            if (attempt(block) != null) onDone()
        }
    }

    /** The result, or `null` after the reason was shown. */
    suspend fun <T : Any> attempt(block: suspend BoxPilot.() -> T): T? = try {
        engine.call(block)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        notify(context.describe(e))
        null
    }
}

/** Opens something outside the app; a phone may have nothing that can. */
fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, R.string.error_not_found, Toast.LENGTH_SHORT).show()
    }
}

fun Context.openUrl(url: String) = open(Intent(Intent.ACTION_VIEW, url.toUri()))

@Composable
fun rememberActions(): Actions {
    val scope = rememberCoroutineScope()
    val engine = LocalEngine.current
    val context = LocalContext.current
    val notify = LocalNotify.current
    return remember(scope, engine, context, notify) { Actions(scope, engine, context, notify) }
}
