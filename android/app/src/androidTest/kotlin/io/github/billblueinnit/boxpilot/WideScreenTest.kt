package io.github.billblueinnit.boxpilot

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import io.github.billblueinnit.boxpilot.design.R
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The size of a tablet on its side: a list and what it opens stand together. */
@RunWith(AndroidJUnit4::class)
class WideScreenTest : AppTest() {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun widen() {
        device.executeShellCommand("wm size 2000x1200")
        device.executeShellCommand("wm density 213")
        compose.waitUntil(TIMEOUT) { compose.activity.resources.configuration.screenWidthDp > 1000 }
    }

    @After
    fun restore() {
        device.executeShellCommand("wm size reset")
        device.executeShellCommand("wm density reset")
    }

    private fun waitUntilMarked(label: Int, marked: Boolean) = compose.waitUntil(TIMEOUT) {
        val rows = compose.onAllNodes(hasText(string(label)) and hasClickAction() and isSelected())
        rows.fetchSemanticsNodes().isNotEmpty() == marked
    }

    private fun row(label: Int) = compose.onAllNodes(hasText(string(label)) and hasClickAction())[0]

    @Test
    fun theListMarksThePageBesideIt() {
        open(R.string.nav_settings)
        row(R.string.set_tests).performClick()
        waitUntilMarked(R.string.set_tests, marked = true)
        waitFor(string(R.string.set_test_url))

        // One mark at a time, and it moves with the page.
        row(R.string.set_appearance).performClick()
        waitUntilMarked(R.string.set_appearance, marked = true)
        waitUntilMarked(R.string.set_tests, marked = false)

        open(R.string.nav_rules)
        row(R.string.rules_pools).performClick()
        waitUntilMarked(R.string.rules_pools, marked = true)
        row(R.string.rules_pools).assertIsSelected()

        // Back leaves nothing beside the list, so nothing is marked.
        back()
        waitUntilMarked(R.string.rules_pools, marked = false)
    }
}
