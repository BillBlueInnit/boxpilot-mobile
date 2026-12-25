package io.github.billblueinnit.boxpilot

import android.content.Intent
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.os.LocaleListCompat
import androidx.test.espresso.Espresso
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.engine.EngineClient
import io.github.billblueinnit.boxpilot.ffi.ResetScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule

/**
 * Drives the real app with the real engine; nothing is faked. The debug build
 * has an id of its own, so its data can be deleted before every test.
 */
abstract class AppTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    protected val engine: EngineClient
        get() = (compose.activity.application as BoxPilotApp).engine

    @Before
    fun startEmpty() = runBlocking {
        // Some words are the same for two things in other languages.
        compose.runOnUiThread { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }
        withTimeout(TIMEOUT) {
            engine.overview.first { it != null }
            engine.reset(ResetScope(settings = true, subscriptions = true, ruleSets = true, caches = true))
            // Without remote rule sets the tests need no network.
            engine.call {
                setBaseRouting(false, false, false)
                setAutomaticUpdates(false)
            }
            engine.catalog.first { it?.nodes?.isEmpty() == true }
        }
        Unit
    }

    protected fun string(@StringRes id: Int): String = compose.activity.getString(id)

    protected fun waitFor(text: String) = compose.waitUntil(TIMEOUT) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** A row, button or icon by what the user reads or hears. */
    protected fun find(label: String): SemanticsNodeInteraction {
        val match = hasText(label) or hasContentDescription(label)
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        // Not while it still moves.
        compose.waitForIdle()
        return compose.onAllNodes(match)[0]
    }

    protected fun tap(@StringRes id: Int) = tap(string(id))

    protected fun tap(label: String) {
        val node = find(label)
        // Outside a scrolling page there is nothing to scroll.
        if (compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty()) {
            try {
                node.performScrollTo()
            } catch (_: AssertionError) {
            }
        }
        node.performClick()
    }

    protected fun type(text: String) {
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(text)
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
    }

    /** One of the four destinations; their names also appear inside pages. */
    protected fun open(@StringRes tab: Int) {
        val nodes = compose.onAllNodes(hasText(string(tab)) and isSelectable())
        compose.waitUntil(TIMEOUT) { nodes.fetchSemanticsNodes().isNotEmpty() }
        // The navigation bar comes after the page.
        compose.waitForIdle()
        nodes[nodes.fetchSemanticsNodes().lastIndex].performClick()
        compose.waitUntil(TIMEOUT) {
            nodes.fetchSemanticsNodes().last().config.getOrElse(SemanticsProperties.Selected) { false }
        }
    }

    protected fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    /** What "Share" in another app does. */
    protected fun share(text: String) = compose.runOnUiThread {
        compose.activity.startActivity(
            Intent(compose.activity, MainActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text),
        )
    }

    /** Adds [NODE] the way a user would and waits until it can be used. */
    protected fun addNode() {
        share(NODE)
        tap(R.string.import_as_local)
        compose.waitUntil(TIMEOUT) { engine.catalog.value?.nodes?.size == 1 }
    }

    companion object {
        const val TIMEOUT = 20_000L
        const val NODE_NAME = "Test node"

        /** Nothing listens there: the tunnel comes up, traffic would not get through. */
        const val NODE = "ss://YWVzLTEyOC1nY206cGFzcw@127.0.0.1:9#Test%20node"
    }
}
