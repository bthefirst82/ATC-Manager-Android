package com.atcmanager.app.ui.settings

import com.atcmanager.app.settings.HistoryRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryExportTest {
    private val dated = HistoryRecord(1_766_836_800, 21.5, 65.25, 2950) // 27-12-2025 12:00
    private val undated = HistoryRecord(600, -1.5, 40.0, 2900)

    @Test
    fun `csv follows the decimal separator`() {
        assertEquals(
            "Time;Temperature (C);Humidity (%);Battery (mV)\r\n2025-12-27 12:00:00;21,50;65,25;2950\r\n600 s after restart;-1,50;40,00;2900\r\n",
            historyCsv(listOf(dated, undated), decimalComma = true)
        )
        assertEquals("2025-12-27 12:00:00,21.50,65.25,2950", historyCsv(listOf(dated), decimalComma = false).lines()[1])
    }

    @Test
    fun `chart is oldest first and does not mix in records without a date`() {
        val later = dated.copy(time = dated.time + 600)
        assertEquals(listOf(dated, later), chartRecords(listOf(later, dated, undated)))
        assertEquals(listOf(undated), chartRecords(listOf(dated, undated)))
    }

    @Test
    fun `csv of all sensors tells which sensor each line is from`() {
        val sensors = mapOf(("Bad; \"boven\"" to "A4:01") to listOf(dated), ("Zolder" to "A4:02") to emptyList(), ("Hal" to "A4:03") to listOf(undated))
        assertEquals(
            "Sensor;Address;Time;Temperature (C);Humidity (%);Battery (mV)\r\n" +
                "\"Bad; \"\"boven\"\"\";A4:01;2025-12-27 12:00:00;21,50;65,25;2950\r\n\"Hal\";A4:03;600 s after restart;-1,50;40,00;2900\r\n",
            allHistoryCsv(sensors, decimalComma = true)
        )
    }

    @Test
    fun `scale is never narrower than asked`() {
        val (low, high) = chartScale(listOf(2.94, 2.96), 0.2)
        assertEquals(2.85, low, 1e-9)
        assertEquals(3.05, high, 1e-9)
        assertEquals(2.3 to 2.9, chartScale(listOf(2.9, 2.3), 0.2))
    }

    @Test
    fun `chart shows only the period since the last restart`() {
        fun at(vararg times: Long) = times.map { undated.copy(time = it) }
        assertEquals(at(600, 1200), chartRecords(at(1200, 600, 90_000, 89_400)))
        assertEquals(at(600, 1200), chartRecords(at(1200, 600) + dated.copy(time = dated.time + 600) + dated))
        val datedAgain = listOf(dated.copy(time = dated.time + 600), dated)
        assertEquals(datedAgain.reversed(), chartRecords(datedAgain + at(1200, 600)))
        assertEquals(datedAgain.reversed(), chartRecords(at(600) + datedAgain))
    }
}
