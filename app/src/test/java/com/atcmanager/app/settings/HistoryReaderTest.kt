package com.atcmanager.app.settings

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HistoryReaderTest {
    private fun record(time: Int) = HistoryRecord(time.toLong(), 20.0, 50.0, 3000)

    /** Newest first, like the sensor. [lost] tells per request which indexes do not arrive. */
    private class Sensor(var stored: List<HistoryRecord>, val lost: (request: Int, index: Int) -> Boolean) {
        var requests = 0
        fun fetch(after: Int, last: Int): Map<Int, HistoryRecord> {
            requests++
            return (after + 1..minOf(last, stored.size)).filterNot { lost(requests, it) }.associateWith { stored[it - 1] }
        }
    }

    private val stored = (60 downTo 1).map(::record)

    @Test
    fun `asks again for lost records at the start, in the middle and at the end`() = runBlocking {
        val sensor = Sensor(stored) { request, index -> request == 1 && index in setOf(1, 2, 20, 21, 40, 59, 60) }
        assertEquals(stored, readWholeHistory(1000, sensor::fetch))
    }

    @Test
    fun `starts over when a new measurement shifted the numbers`() = runBlocking {
        val sensor = Sensor(stored) { request, index -> request == 1 && index == 30 }
        val result = readWholeHistory(1000) { after, last ->
            if (sensor.requests == 1) sensor.stored = listOf(record(61)) + stored
            sensor.fetch(after, last)
        }
        assertEquals(listOf(record(61)) + stored, result)
    }

    @Test
    fun `empty history and a limited count`() = runBlocking {
        assertEquals(emptyList<HistoryRecord>(), readWholeHistory(50, Sensor(emptyList()) { _, _ -> false }::fetch))
        val sensor = Sensor(stored) { _, _ -> false }
        assertEquals(stored.take(50), readWholeHistory(50, sensor::fetch))
        assertEquals(1, sensor.requests)
    }

    @Test
    fun `fails instead of returning a history with gaps`() {
        val sensor = Sensor(stored) { _, index -> index == 30 }
        assertThrows(IllegalStateException::class.java) { runBlocking { readWholeHistory(1000, sensor::fetch) } }
    }
}
