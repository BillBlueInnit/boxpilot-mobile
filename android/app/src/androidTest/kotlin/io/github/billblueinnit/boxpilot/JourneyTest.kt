package io.github.billblueinnit.boxpilot

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.billblueinnit.boxpilot.design.R
import io.github.billblueinnit.boxpilot.ffi.ExitPolicy
import io.github.billblueinnit.boxpilot.ffi.MatchKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JourneyTest : AppTest() {
    @Test
    fun aSharedLinkBecomesTheCurrentNode() {
        waitFor(string(R.string.home_empty_title))
        addNode()
        open(R.string.nav_nodes)
        tap(NODE_NAME)
        open(R.string.nav_home)
        waitFor(NODE_NAME)
        compose.waitUntil(TIMEOUT) { engine.overview.value?.exit?.automatic == false }
        assertEquals(NODE_NAME, engine.overview.value?.exit?.name)
    }

    @Test
    fun aRuleSurvivesARestartAndANewBaseScheme() {
        addNode()
        open(R.string.nav_rules)
        tap(R.string.rules_add)
        tap(R.string.match_service)
        tap(R.string.match_domain_suffix)
        type(DOMAIN)
        tap(R.string.exit_direct)
        // What is typed survives a rotation, and a rule once saved does, too.
        compose.activityRule.scenario.recreate()
        waitFor(DOMAIN)
        tap(R.string.action_save)
        waitFor(string(R.string.rules_base))
        waitFor(DOMAIN)

        compose.activityRule.scenario.recreate()
        waitFor(DOMAIN)

        tap(R.string.rules_base)
        tap(R.string.profile_direct)
        waitFor(string(R.string.profile_direct))
        waitFor(DOMAIN)
        val rule = runBlocking { engine.call { routing().rules.single() } }.draft
        assertEquals(ExitPolicy.Direct, rule.exit)
        assertEquals(MatchKind.DOMAIN_SUFFIX to DOMAIN, rule.conditions.single().let { it.kind to it.value })
    }

    @Test
    fun aMistakeIsExplainedWhereItWasMade() {
        addNode()
        open(R.string.nav_rules)
        tap(R.string.rules_add)
        tap(R.string.match_service)
        tap(R.string.match_domain_suffix)
        type("not a domain")
        tap(R.string.action_save)
        waitFor(string(R.string.error_domain))
        assertEquals(0, runBlocking { engine.call { routing().rules.size } })
    }

    @Test
    fun textRulesLiveInGroups() {
        open(R.string.nav_rules)
        tap(R.string.rules_text)
        tap(R.string.action_add)
        tap(R.string.text_group_new)
        type("Office")
        tap(R.string.action_save)
        waitFor("Office")

        tap(R.string.action_add)
        tap(R.string.rules_add)
        type(DOMAIN)
        tap(R.string.text_group)
        // The second is the menu's; the first is the group's row on the page.
        compose.onAllNodesWithText("Office").onLast().performClick()
        tap(R.string.action_save)
        waitFor(DOMAIN)
        val group = runBlocking { engine.call { textRuleGroups().single() } }
        assertEquals(group.id, runBlocking { engine.call { textRules().single() } }.group)

        // The rule outlives its group.
        tap("Office")
        tap(R.string.action_delete)
        compose.waitUntil(TIMEOUT) { runBlocking { engine.call { textRuleGroups().isEmpty() } } }
        waitFor(DOMAIN)
    }

    /** A rotation or a change of theme builds the screen anew; what was typed must not go with the old one. */
    @Test
    fun formsKeepWhatWasTyped() {
        fun survives(text: String) {
            type(text)
            compose.activityRule.scenario.recreate()
            waitFor(text)
        }
        tap(R.string.action_add)
        tap(R.string.import_link)
        survives("https://kept.example/sub")
        tap(R.string.action_close)

        open(R.string.nav_rules)
        tap(R.string.rules_add)
        tap(R.string.exit_auto)
        tap(R.string.pool_title)
        survives("Kept nodes")
        // The key, not [back]: a sheet is a window of its own.
        Espresso.pressBack()
        tap(R.string.action_close)

        tap(R.string.rules_sets)
        tap(R.string.action_add)
        tap(R.string.sets_add_link)
        survives("Kept set")
        tap(R.string.action_close)
        tap(R.string.action_back)

        tap(R.string.rules_text)
        tap(R.string.text_edit_source)
        survives("DOMAIN,kept.example,DIRECT")
        tap(R.string.action_save)
        tap(R.string.action_add)
        tap(R.string.rules_add)
        survives("sheet.example")
    }

    /** A pasted list has thousands of rules: too many to draw at once, or to save with the activity. */
    @Test
    fun aLongListOpensAndSurvivesTheBackground() {
        val list = (1..9_000).joinToString("\n") { "DOMAIN-SUFFIX,host$it.example,DIRECT" }
        runBlocking { engine.call { setTextRulesSource(list) } }
        open(R.string.nav_rules)
        tap(R.string.rules_text)
        waitFor("host1.example")
        tap(R.string.text_edit_source)
        waitFor(string(R.string.action_save))
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        // The system reports a state that is too large only after the fact.
        Thread.sleep(2_000)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor(string(R.string.action_save))
    }

    private companion object {
        const val DOMAIN = "office.example"
    }
}
