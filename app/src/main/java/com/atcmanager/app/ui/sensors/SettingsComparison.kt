package com.atcmanager.app.ui.sensors

import com.atcmanager.app.settings.DeviceConfig
import com.atcmanager.app.settings.SettingsSnapshot
import com.atcmanager.app.ui.settings.ADVERTISING_TYPES
import com.atcmanager.app.ui.settings.RF_POWERS
import com.atcmanager.app.ui.settings.SMILEYS
import com.atcmanager.app.ui.settings.formatNumber

/** A setting that isn't the same everywhere: which sensors have which value, the most common value first. */
data class SettingDifference(val label: String, val values: List<Pair<String, List<String>>>)

/** Only what copying makes the same. Not the response time: with a low battery the sensor changes that by itself. */
object SettingsComparison {
    private fun onOff(value: Boolean) = if (value) "On" else "Off"

    private val CONFIG_FIELDS: List<Pair<String, (DeviceConfig) -> String>> = listOf(
        "Temperature unit" to { if (it.temperatureInFahrenheit) "°F" else "°C" },
        "Screen" to { if (it.screenOff) "Off" else "On" },
        "Show battery level" to { onOff(it.showBatterySymbol) },
        "Show clock" to { onOff(it.showClockOnScreen) },
        "Smiley" to { if (it.comfortSmileyEnabled) "Follows comfort limits" else SMILEYS[it.smiley] },
        "Time between screen updates" to { "${formatNumber(it.screenRefreshSeconds, 2)} s" },
        "Broadcast format" to { ADVERTISING_TYPES[it.advertisingType] },
        "Broadcast every" to { "${formatNumber(it.advertisingIntervalRaw * 62.5, 1)} ms" },
        "Random extra delay" to { "${it.advertisingDelayRaw} × 0.625 ms" },
        "Repeats of an event" to { "${it.eventRepeats}" },
        "Advertising flags" to { onOff(it.advertisingFlags) },
        "Transmit power" to { config -> RF_POWERS.firstOrNull { it.first == config.rfTxPowerRaw }?.second ?: "Level ${config.rfTxPowerRaw}" },
        "Bluetooth 5 PHY" to { onOff(it.bt5PhyEnabled) },
        "Measure every … broadcasts" to { "${it.measureIntervalMultiplier}" },
        "Store in history every … measurements" to { "${it.averagingMeasurements}" },
        "Send all measurements while connected" to { onOff(it.sendAllMeasurementsConnected) }
    )

    private val FIELDS: List<Pair<String, (SettingsSnapshot) -> String>> =
        CONFIG_FIELDS.map { (label, value) -> label to { snapshot: SettingsSnapshot -> value(snapshot.toConfig()) } } +
            ("Comfort limits" to { snapshot ->
                with(snapshot.comfort) {
                    "${formatNumber(temperatureLow, 2)} – ${formatNumber(temperatureHigh, 2)} °C, ${formatNumber(humidityLow, 2)} – ${formatNumber(humidityHigh, 2)} %"
                }
            })

    fun differences(settings: Map<String, SettingsSnapshot>): List<SettingDifference> = FIELDS.mapNotNull { (label, value) ->
        val values = settings.entries.groupBy({ value(it.value) }, { it.key }).toList().sortedByDescending { it.second.size }
        if (values.size > 1) SettingDifference(label, values) else null
    }

    /** Whether copying [source] to [other] would change something. */
    fun deviates(other: SettingsSnapshot, source: SettingsSnapshot): Boolean {
        val config = other.toConfig()
        return !config.withSharedSettingsOf(source.toConfig()).sameExceptConnectLatency(config) || other.comfort != source.comfort
    }

    /** The sensor whose settings most others already have. */
    fun mostCommon(settings: Map<String, SettingsSnapshot>): String? =
        settings.keys.minByOrNull { mac -> settings.values.count { deviates(it, settings.getValue(mac)) } }
}
