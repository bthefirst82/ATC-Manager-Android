package com.atcmanager.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockWarningTest {
    private val time = 1_798_372_800L

    @Test
    fun `warns when the clock was never set or is over a minute off`() {
        assertEquals("not set", clockProblem(600, 600 - time))
        assertNull(clockProblem(time, 60))
        assertNull(clockProblem(time, -60))
        assertTrue(clockProblem(time, 3600)!!.endsWith("min fast"))
        assertTrue(clockProblem(time, -61)!!.endsWith("s slow"))
    }
}
