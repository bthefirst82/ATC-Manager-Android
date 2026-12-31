package com.atcmanager.app.backup

import com.atcmanager.app.settings.ComfortLimits
import com.atcmanager.app.settings.DeviceCalibration
import com.atcmanager.app.settings.SettingsSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val mac = "A4:C1:38:00:00:01"

    private fun snapshot(time: Long, first: Int = 0) = SettingsSnapshot(
        time, "Before a change", 0x59, "%02x".format(first) + "00".repeat(10),
        ComfortLimits(21.0, 26.0, 30.0, 60.0), DeviceCalibration(17500.0, 10000.0, -45.0, 0.0)
    )

    @Test
    fun `earlier settings are kept without duplicates and survive a restart`() = runBlocking {
        val file = File(folder.root, "history.json")
        val history = SettingsHistory(file)
        (1..7).forEach { history.add(mac, snapshot(it.toLong(), it)) }
        history.add(mac, snapshot(8, 5))
        assertEquals(listOf(8L, 7L, 6L, 4L, 3L), history.all.value.getValue(mac).map { it.time })
        assertEquals(history.all.value, SettingsHistory(file).all.value)
    }

    @Test
    fun `a damaged history file starts empty`() {
        val file = File(folder.root, "history.json").apply { writeText("{oops") }
        assertTrue(SettingsHistory(file).all.value.isEmpty())
    }

    @Test
    fun `a backup file can be read back`() {
        val backup = BackupFile(listOf(BackupSensor(mac, "Living room", snapshot(1)), BackupSensor("A4:C1:38:00:00:02")))
        assertEquals(backup, BackupFile.decode(backup.encode()))
    }

    @Test
    fun `other files are refused`() {
        for (text in listOf("", "{}", "[1]", """{"sensors":[],"app":"other","format":1}""", """{"sensors":[],"app":"atc-manager","format":2}""",
            """{"sensors":[{"mac":"../x"}],"app":"atc-manager","format":1}""")) {
            assertThrows(IllegalArgumentException::class.java) { BackupFile.decode(text) }
        }
    }
}
