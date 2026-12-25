package io.github.billblueinnit.boxpilot

import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.billblueinnit.boxpilot.design.R
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/** Opens every page and checks names, touch targets and contrast on each. */
@RunWith(AndroidJUnit4::class)
class PagesTest : AppTest() {
    private fun check() {
        compose.waitForIdle()
        compose.onAllNodes(isRoot()).onFirst().tryPerformAccessibilityChecks()
    }

    private fun visit(vararg pages: Int) {
        for (page in pages) {
            tap(page)
            check()
            back()
            compose.waitForIdle()
        }
    }

    @Test
    fun everyPageOpensAndIsAccessible() {
        compose.enableAccessibilityChecks()
        check()
        // Not by sharing: the message about it covers part of the page.
        runBlocking { engine.call { addNodes(NODE) } }
        waitFor(string(R.string.home_exit_auto))
        visit(R.string.home_connections, R.string.home_logs, R.string.home_diagnostics)

        open(R.string.nav_nodes)
        check()
        for (tab in listOf(R.string.nodes_tab_groups, R.string.nodes_tab_subscriptions)) {
            tap(tab)
            check()
        }

        open(R.string.nav_rules)
        check()
        visit(
            R.string.rules_add,
            R.string.rules_test,
            R.string.rules_sets,
            R.string.rules_text,
            R.string.rules_pools,
        )

        open(R.string.nav_settings)
        check()
        visit(
            R.string.set_per_app,
            R.string.set_network,
            R.string.set_tests,
            R.string.set_sources_page,
            R.string.set_appearance,
            R.string.upd_title,
        )
        // These two lead on to a page of their own.
        for ((page, next) in listOf(R.string.set_data to R.string.set_config, R.string.set_about to R.string.set_licenses)) {
            tap(page)
            check()
            visit(next)
            back()
            compose.waitForIdle()
        }
    }
}
