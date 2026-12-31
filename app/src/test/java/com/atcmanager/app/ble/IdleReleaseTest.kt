package com.atcmanager.app.ble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleReleaseTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var releases = 0
    private val idleRelease = IdleRelease(scope) { releases++ }

    @After
    fun stop() = scope.cancel()

    @Test
    fun `an idle connection is released and made again on return`() {
        assertTrue(idleRelease.onShown())
        idleRelease.onHidden(MutableStateFlow(false))
        assertEquals(1, releases)
        assertTrue(idleRelease.onShown())
    }

    @Test
    fun `a flash is finished before the connection is released`() {
        idleRelease.onShown()
        val busy = MutableStateFlow(true)
        idleRelease.onHidden(busy)
        assertEquals(0, releases)
        busy.value = false
        assertEquals(1, releases)
    }

    @Test
    fun `returning during a flash leaves the connection alone`() {
        idleRelease.onShown()
        val busy = MutableStateFlow(true)
        idleRelease.onHidden(busy)
        assertFalse(idleRelease.onShown())
        busy.value = false
        assertEquals(0, releases)
    }

    @Test
    fun `work that starts while hidden is released afterwards too`() {
        idleRelease.onShown()
        val busy = MutableStateFlow(false)
        idleRelease.onHidden(busy)
        busy.value = true
        busy.value = false
        assertEquals(2, releases)
    }
}
