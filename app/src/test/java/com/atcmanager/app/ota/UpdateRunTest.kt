package com.atcmanager.app.ota

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateRunTest {
    private val shown = linkedMapOf<String, UpdateStatus>()
    private val updated = mutableListOf<String>()

    private fun run(vararg targets: Pair<String, Int?>, update: (String) -> Unit = {}) = runBlocking {
        runUpdates(targets.map { UpdateTarget(it.first, it.second) }, { mac, status -> shown[mac] = status }) { mac, _ ->
            updated += mac
            update(mac)
        }
    }

    @Test
    fun `low and unknown batteries are skipped`() {
        run("a" to 40, "b" to 41, "c" to null)
        assertEquals(listOf("b"), updated)
        assertEquals(listOf(UpdateStep.SKIPPED, UpdateStep.DONE, UpdateStep.SKIPPED), shown.values.map { it.step })
    }

    @Test
    fun `an unreachable sensor doesn't hold up the others`() {
        run("a" to 90, "b" to 90) { if (it == "a") throw NotUpdatedException("Not reachable") }
        assertEquals(listOf(UpdateStep.SKIPPED, UpdateStep.DONE), shown.values.map { it.step })
    }

    @Test
    fun `a failed update stops the rest`() {
        run("a" to 90, "b" to 90, "c" to 90) { if (it == "b") error("still runs V5.9") }
        assertEquals(listOf("a", "b"), updated)
        assertEquals(listOf(UpdateStep.DONE, UpdateStep.FAILED, UpdateStep.SKIPPED), shown.values.map { it.step })
        assertEquals("Not started", shown.getValue("c").text)
    }
}
