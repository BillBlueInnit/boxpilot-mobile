package io.github.billblueinnit.boxpilot.vpn

import io.github.billblueinnit.boxpilot.vpn.PerApp.Mode
import io.github.billblueinnit.boxpilot.vpn.PerApp.Selection
import org.junit.Assert.assertEquals
import org.junit.Test

class PerAppTest {
    private val own = "app.own"

    private fun packages(mode: Mode, vararg chosen: String) =
        PerApp.tunnelPackages(Selection(mode, chosen.toSet()), own).let { (excluding, list) -> excluding to list.toSet() }

    @Test
    fun `the app itself never enters its own tunnel`() {
        assertEquals(true to setOf(own), packages(Mode.ALL))
        assertEquals(true to setOf(own), packages(Mode.ALL, "a"))
        assertEquals(true to setOf("a", own), packages(Mode.EXCLUDE, "a"))
        assertEquals(false to setOf("a"), packages(Mode.INCLUDE, "a", own))
    }

    @Test
    fun `an empty include list means every app`() {
        assertEquals(true to setOf(own), packages(Mode.INCLUDE))
        assertEquals(true to setOf(own), packages(Mode.INCLUDE, own))
    }
}
