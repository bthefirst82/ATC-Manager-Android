package com.atcmanager.app.ui.devices

import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SignalCellularAlt1Bar
import androidx.compose.material.icons.filled.SignalCellularAlt2Bar
import com.atcmanager.app.settings.AppOptions
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.atcmanager.app.registry.DeviceEntity

data class DeviceCardStyle(val background: Color, val content: Color)

fun deviceCardStyle(stateLabel: String, colorScheme: ColorScheme): DeviceCardStyle = when (stateLabel) {
    "activated", "flashing" -> DeviceCardStyle(colorScheme.primary, colorScheme.onPrimary)
    "already_custom", "flashed" -> DeviceCardStyle(colorScheme.primary, colorScheme.onPrimary)
    else -> DeviceCardStyle(colorScheme.surfaceVariant, colorScheme.onSurfaceVariant)
}

fun deviceStatusText(device: DeviceEntity): String = when (device.stateLabel) {
    "identified_original", "discovered" -> "Original ${device.firmwareVersion?.let { "$it " } ?: ""}(not activated)"
    "activated" -> "Activated, ready to flash"
    "flashing" -> "Flashing…"
    "already_custom", "flashed" -> "ATC firmware"
    else -> "Unknown"
}

/** Always exactly two single-line rows, so every tile has the same height. */
@Composable
fun DeviceCard(device: DeviceEntity, app: AppOptions, signalDbm: Int?, connected: Boolean, updateAvailable: Boolean, onClick: () -> Unit) {
    val style = deviceCardStyle(device.stateLabel, MaterialTheme.colorScheme)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(style.background)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    device.title,
                    color = style.content,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (connected) {
                    Icon(
                        Icons.Default.Bluetooth,
                        contentDescription = "Connected",
                        tint = style.content,
                        modifier = Modifier.padding(start = 6.dp).size(14.dp)
                    )
                }
            }
            signalDbm?.let {
                Icon(signalIcon(it), contentDescription = "Signal", tint = style.content, modifier = Modifier.padding(start = 6.dp).size(14.dp))
                Text("$it dBm", color = style.content, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(start = 2.dp, end = 10.dp))
            }
            if (device.title != device.mac) {
                Text(device.mac, color = style.content, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
        if (device.stateLabel == "already_custom" || device.stateLabel == "flashed") {
            DeviceReadingsRow(device, app, updateAvailable, style.content)
        } else {
            Text(
                deviceStatusText(device),
                color = style.content,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Below -85 dBm connections often drop. */
private fun signalIcon(dbm: Int) = when {
    dbm >= -70 -> Icons.Default.SignalCellularAlt
    dbm >= -85 -> Icons.Default.SignalCellularAlt2Bar
    else -> Icons.Default.SignalCellularAlt1Bar
}

/** Fixed column widths, so the values line up from tile to tile. */
@Composable
private fun DeviceReadingsRow(device: DeviceEntity, app: AppOptions, updateAvailable: Boolean, color: Color) {
    // Earlier app versions stored pvvx's firmware revision, which is just the URL of its project page.
    val firmware = device.firmwareVersion?.let { if (it.startsWith("github.com")) "pvvx" else it } ?: "—"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = Modifier.weight(1.4f), verticalAlignment = Alignment.CenterVertically) {
            ReadingIconValue(Icons.Default.Memory, firmware, color, Modifier.weight(1f, fill = false))
            if (updateAvailable) {
                Icon(
                    Icons.Default.SystemUpdate,
                    contentDescription = "Update available",
                    tint = color,
                    modifier = Modifier.padding(start = 4.dp).size(16.dp)
                )
            }
        }
        val batteryPct = device.lastBatteryPct
        ReadingIconValue(
            icon = Icons.Default.BatteryFull,
            value = batteryPct?.let { "${it}%" } ?: "—",
            color = color,
            modifier = Modifier.weight(1f),
            blink = app.isLowBattery(batteryPct)
        )
        ReadingIconValue(
            Icons.Default.Thermostat, device.lastTemperatureC?.let(app::temperature) ?: "—", color, Modifier.weight(1.1f)
        )
        ReadingIconValue(Icons.Default.WaterDrop, device.lastHumidityPct?.let { "${it}%" } ?: "—", color, Modifier.weight(0.8f))
    }
}

@Composable
private fun ReadingIconValue(icon: ImageVector, value: String, color: Color, modifier: Modifier = Modifier, blink: Boolean = false) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        val iconModifier = Modifier.size(16.dp).let { base ->
            if (blink) {
                val transition = rememberInfiniteTransition(label = "lowBatteryBlink")
                val alpha by transition.animateFloat(
                    initialValue = 1f,
                    targetValue = 0.15f,
                    animationSpec = infiniteRepeatable(animation = tween(durationMillis = 600), repeatMode = RepeatMode.Reverse),
                    label = "lowBatteryBlinkAlpha"
                )
                base.alpha(alpha)
            } else base
        }
        Icon(icon, contentDescription = null, tint = color, modifier = iconModifier)
        Text(
            value,
            color = color,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}
