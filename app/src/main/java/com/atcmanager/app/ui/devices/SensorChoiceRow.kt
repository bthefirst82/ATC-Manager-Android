package com.atcmanager.app.ui.devices

import androidx.compose.material3.TextButton
import com.atcmanager.app.ui.settings.CopyStatus
import com.atcmanager.app.ui.settings.CopyStep
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.atcmanager.app.registry.DeviceEntity

@Composable
fun SensorChoiceRow(sensor: DeviceEntity, selected: Boolean, enabled: Boolean, status: String?, isError: Boolean, onToggle: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle)) {
        Checkbox(checked = selected, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(vertical = 8.dp))
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(sensor.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sensor.title != sensor.mac) Text(sensor.mac, style = MaterialTheme.typography.bodySmall)
            status?.let {
                Text(
                    it, style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/** Sensors to choose from, with how far each one is. [describe] is shown until something happened. */
@Composable
fun SensorChooser(
    sensors: List<DeviceEntity>, chosen: Set<String>, enabled: Boolean, statuses: Map<String, CopyStatus>,
    describe: (DeviceEntity) -> String? = { null }, onChange: (Set<String>) -> Unit
) {
    val all = sensors.all { it.mac in chosen }
    TextButton(onClick = { onChange(if (all) emptySet() else sensors.mapTo(mutableSetOf()) { it.mac }) }, enabled = enabled) {
        Text(if (all) "Select none" else "Select all")
    }
    sensors.forEach { sensor ->
        val selected = sensor.mac in chosen
        val status = statuses[sensor.mac]
        val text = when (status?.step) {
            CopyStep.WAITING -> "Waiting"
            CopyStep.BUSY -> "Busy…"
            CopyStep.DONE -> "Done"
            CopyStep.FAILED -> "Failed: ${status.error}"
            null -> describe(sensor)
        }
        SensorChoiceRow(sensor, selected, enabled, text, status?.step == CopyStep.FAILED) {
            onChange(if (selected) chosen - sensor.mac else chosen + sensor.mac)
        }
    }
}
