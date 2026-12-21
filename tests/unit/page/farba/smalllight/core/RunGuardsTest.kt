package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunGuardsTest {

    @Test
    fun `normal phone and battery keeps running`() {
        assertNull(RunGuards.pauseReason(RunGuards.THERMAL_MODERATE, 80, charging = false))
        assertTrue(RunGuards.canAutoResume(RunGuards.THERMAL_LIGHT, 50, charging = false))
    }

    @Test
    fun `severe thermal status pauses and needs light to resume`() {
        assertEquals(
            RunGuards.PauseReason.Thermal,
            RunGuards.pauseReason(RunGuards.THERMAL_SEVERE, 100, charging = true),
        )
        assertEquals(
            RunGuards.PauseReason.Thermal,
            RunGuards.pauseReason(RunGuards.THERMAL_CRITICAL, 100, charging = true),
        )
        assertFalse(RunGuards.canAutoResume(RunGuards.THERMAL_MODERATE, 80, charging = true))
        assertTrue(RunGuards.canAutoResume(RunGuards.THERMAL_LIGHT, 80, charging = false))
    }

    @Test
    fun `low battery pauses only when not charging`() {
        assertEquals(
            RunGuards.PauseReason.LowBattery,
            RunGuards.pauseReason(RunGuards.THERMAL_NONE, 14, charging = false),
        )
        assertNull(RunGuards.pauseReason(RunGuards.THERMAL_NONE, 14, charging = true))
        assertNull(RunGuards.pauseReason(RunGuards.THERMAL_NONE, 15, charging = false))
        assertTrue(RunGuards.canAutoResume(RunGuards.THERMAL_NONE, 15, charging = false))
    }

    @Test
    fun `user pause is overridden by a safety pause`() {
        assertEquals(
            RunGuards.PauseReason.Thermal,
            RunGuards.pauseReason(RunGuards.THERMAL_SEVERE, 80, charging = false, userPaused = true),
        )
        assertEquals(
            RunGuards.PauseReason.User,
            RunGuards.pauseReason(RunGuards.THERMAL_LIGHT, 80, charging = false, userPaused = true),
        )
    }

    @Test
    fun `unknown thermal status on old Android never blocks`() {
        assertNull(RunGuards.pauseReason(RunGuards.THERMAL_NONE, 50, charging = false))
        assertTrue(RunGuards.canAutoResume(RunGuards.THERMAL_NONE, 50, charging = false))
    }
}
