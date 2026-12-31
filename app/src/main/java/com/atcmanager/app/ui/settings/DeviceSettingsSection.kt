package com.atcmanager.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import kotlin.math.abs
import androidx.compose.material3.Card
import com.atcmanager.app.ui.Dropdown
import com.atcmanager.app.ui.ConfirmDialog
import com.atcmanager.app.ui.devices.SensorChooser
import java.time.LocalDate
import com.atcmanager.app.settings.AppSettings
import androidx.compose.ui.platform.LocalContext
import com.atcmanager.app.ui.Chips
import com.atcmanager.app.ui.GroupCard
import com.atcmanager.app.ui.SectionLabel
import com.atcmanager.app.ui.TwoButtons
import androidx.compose.material.icons.filled.Restore
import com.atcmanager.app.settings.SettingsSnapshot
import java.time.ZoneId
import androidx.compose.material.icons.filled.ContentCopy
import com.atcmanager.app.registry.DeviceEntity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.atcmanager.app.settings.ComfortLimits
import com.atcmanager.app.settings.DeviceCalibration
import com.atcmanager.app.settings.DeviceCommands
import com.atcmanager.app.settings.DeviceConfig
import com.atcmanager.app.settings.ScreenNumber
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private const val MAX_SHOWN_RECORDS = 200 // the list isn't lazy
internal val ADVERTISING_TYPES = listOf("ATC1441", "pvvx", "Mi Home", "BTHome")
internal val SMILEYS = listOf("Off", "^_^", "-^-", "ooo", "(   )", "(^_^)", "(-^-)", "(ooo)")
private val SCREEN_SYMBOLS = listOf("None", "°Γ", "-", "°F", "_", "°C", "=", "°E")

/** Telink power levels, as listed in TelinkMiFlasher.html. Levels below 128 draw straight from the battery. */
internal val RF_POWERS = listOf(
    63 to "+10.46 dBm", 61 to "+10.29 dBm", 58 to "+10.01 dBm", 56 to "+9.81 dBm", 53 to "+9.48 dBm",
    51 to "+9.24 dBm", 49 to "+8.97 dBm", 47 to "+8.73 dBm", 45 to "+8.44 dBm", 43 to "+8.13 dBm",
    41 to "+7.79 dBm", 39 to "+7.41 dBm", 37 to "+7.02 dBm", 35 to "+6.60 dBm", 33 to "+6.14 dBm",
    31 to "+5.65 dBm", 29 to "+5.13 dBm", 27 to "+4.57 dBm", 25 to "+3.94 dBm", 23 to "+3.23 dBm",
    191 to "+3.01 dBm", 189 to "+2.81 dBm", 187 to "+2.61 dBm", 185 to "+2.39 dBm", 182 to "+1.99 dBm",
    180 to "+1.73 dBm", 178 to "+1.45 dBm", 176 to "+1.17 dBm", 174 to "+0.90 dBm", 172 to "+0.58 dBm",
    169 to "+0.04 dBm", 168 to "-0.14 dBm", 164 to "-0.97 dBm", 162 to "-1.42 dBm", 160 to "-1.89 dBm",
    158 to "-2.48 dBm", 156 to "-3.03 dBm", 154 to "-3.61 dBm", 152 to "-4.26 dBm", 150 to "-5.03 dBm",
    148 to "-5.81 dBm", 146 to "-6.67 dBm", 144 to "-7.65 dBm", 142 to "-8.65 dBm", 140 to "-9.89 dBm",
    138 to "-11.40 dBm", 136 to "-13.29 dBm", 134 to "-15.88 dBm", 132 to "-19.27 dBm", 130 to "-25.18 dBm"
)

/** Accepts a decimal comma as well as a point. */
fun parseNumber(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

internal fun formatNumber(value: Double, decimals: Int) = "%.${decimals}f".format(value)

private val DATE_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")

/** The sensor counts in local time, hence UTC here: no second conversion. */
private fun formatSensorTime(seconds: Long): String =
    if (seconds < DeviceSettingsViewModel.EARLIEST_REAL_TIME) "${formatDuration(seconds.toDouble())} after restart" else DATE_TIME.format(Instant.ofEpochSecond(seconds).atOffset(ZoneOffset.UTC))

private fun formatPhoneTime(millis: Long): String = DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

private fun formatDuration(seconds: Double): String = when {
    seconds < 120 -> "${formatNumber(seconds, 1)} s"
    seconds < 7200 -> "${formatNumber(seconds / 60, 1)} min"
    else -> "${formatNumber(seconds / 3600, 1)} h"
}

/** Null when the clock is good enough. Without correction it drifts some seconds a day. */
internal fun clockProblem(sensorTime: Long, errorSeconds: Long): String? = when {
    sensorTime < DeviceSettingsViewModel.EARLIEST_REAL_TIME -> "not set"
    abs(errorSeconds) <= 60 -> null
    else -> "${formatDuration(abs(errorSeconds).toDouble())} ${if (errorSeconds > 0) "fast" else "slow"}"
}

@Composable
fun DeviceSettingsSection(
    viewModel: DeviceSettingsViewModel, enabled: Boolean, sensorName: String, otherSensors: List<DeviceEntity>, earlier: List<SettingsSnapshot>
) {
    if (!enabled) {
        Text("Flash pvvx firmware first.")
        return
    }
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { if (state.config == null) viewModel.loadConfig() }

    val config = state.config
    if (config == null) {
        GroupStatus(state, SettingsGroup.CONFIG)
        if (state.busy == null) OutlinedButton(onClick = { viewModel.loadConfig() }) { Text("Try again") }
        else Text("Loading settings…")
        return
    }

    LaunchedEffect(Unit) { if (state.clock == null) viewModel.loadClock() }
    val warning = state.clock?.let { clock -> state.clockErrorSeconds?.let { clockProblem(clock.now, it) } }
    if (warning != null) {
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The clock is $warning.")
                GroupStatus(state, SettingsGroup.CLOCK)
                Button(onClick = { viewModel.setClockToPhone() }, enabled = state.busy == null, modifier = Modifier.fillMaxWidth()) { Text("Set to phone time") }
            }
        }
    }

    SectionLabel("Sensor")
    ConfigGroups(viewModel, state, config)
    ComfortGroup(viewModel, state)
    CalibrationGroup(viewModel, state)
    SectionLabel("Time and measurements")
    ClockGroup(viewModel, state)
    HistoryGroup(viewModel, state, sensorName)
    ScreenNumberGroup(viewModel, state)
    SectionLabel("Identity and security")
    NameGroup(viewModel, state)
    SecurityGroup(viewModel, state)
    MacGroup(viewModel, state)
    SectionLabel("Copy and restore")
    CopyGroup(viewModel, state, otherSensors)
    EarlierSettingsGroup(viewModel, state, earlier)
}

/** Three cards that edit one config block: the sensor only accepts it as a whole. */
@Composable
private fun ConfigGroups(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState, config: DeviceConfig) {
    var draft by remember(state.revision(SettingsGroup.CONFIG)) { mutableStateOf(config) }
    val invalid = remember(state.revision(SettingsGroup.CONFIG)) { mutableStateMapOf<String, Boolean>() }
    var confirmReset by remember { mutableStateOf(false) }

    @Composable
    fun number(label: String, value: Double, decimals: Int, range: ClosedFloatingPointRange<Double>, unit: String = "", hint: String? = null, change: (Double) -> DeviceConfig) {
        DisposableEffect(label, invalid) { onDispose { invalid.remove(label) } }
        NumberField(label, value, decimals, range, state.revision(SettingsGroup.CONFIG), unit, hint) { input ->
            if (input == null) invalid[label] = true else { invalid.remove(label); draft = change(input) }
        }
    }

    @Composable
    fun saveButton() {
        GroupStatus(state, SettingsGroup.CONFIG)
        Button(
            onClick = { viewModel.saveConfig(draft) },
            enabled = state.busy == null && invalid.isEmpty() && draft != config,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save") }
    }

    GroupCard("Display", Icons.Filled.Smartphone, if (config.screenOff) "Screen off" else if (config.temperatureInFahrenheit) "°F" else "°C") {
        Chips("Temperature unit", listOf("°C", "°F"), if (draft.temperatureInFahrenheit) 1 else 0) { draft = draft.withTemperatureInFahrenheit(it == 1) }
        SwitchRow("Screen off", draft.screenOff) { draft = draft.withScreenOff(it) }
        SwitchRow("Show battery level", draft.showBatterySymbol) { draft = draft.withShowBatterySymbol(it) }
        SwitchRow("Show clock", draft.showClockOnScreen) { draft = draft.withShowClockOnScreen(it) }
        SwitchRow("Smiley follows the comfort limits", draft.comfortSmileyEnabled) { draft = draft.withComfortSmileyEnabled(it) }
        if (!draft.comfortSmileyEnabled) Dropdown("Fixed smiley", SMILEYS, draft.smiley) { draft = draft.withSmiley(it) }
        number("Shortest time between screen updates", draft.screenRefreshSeconds, 2, 0.5..12.75, "s") { draft.withScreenRefreshSeconds(it) }
        saveButton()
    }

    GroupCard("Broadcasting", Icons.Filled.CellTower, "${ADVERTISING_TYPES[config.advertisingType]}, every ${formatDuration(config.advertisingIntervalRaw * 0.0625)}") {
        Chips("Format", ADVERTISING_TYPES, draft.advertisingType) { draft = draft.withAdvertisingType(it) }
        SwitchRow("Encrypted", draft.encryptedBeacon, "Readable only with the BindKey, not in this app") {
            draft = draft.withEncryptedBeacon(it)
        }
        SwitchRow("Advertising flags", draft.advertisingFlags, "Needed by some gateways") { draft = draft.withAdvertisingFlags(it) }
        number("Broadcast every", draft.advertisingIntervalRaw * 62.5, 1, 62.5..10000.0, "ms", "In steps of 62.5 ms") {
            draft.withAdvertisingIntervalRaw(Math.round(it / 62.5).toInt())
        }
        if (config.version > 0x50) {
            number("Random extra delay", draft.advertisingDelayRaw.toDouble(), 0, 0.0..15.0, "× 0.625 ms") { draft.withAdvertisingDelayRaw(it.toInt()) }
            number("Repeats of an event", draft.eventRepeats.toDouble(), 0, 6.0..255.0) { draft.withEventRepeats(it.toInt()) }
        }
        val powers = if (RF_POWERS.any { it.first == draft.rfTxPowerRaw }) RF_POWERS else RF_POWERS + (draft.rfTxPowerRaw to "Level ${draft.rfTxPowerRaw}")
        Dropdown("Transmit power", powers.map { it.second }, powers.indexOfFirst { it.first == draft.rfTxPowerRaw }) {
            draft = draft.withRfTxPowerRaw(powers[it].first)
        }
        SwitchRow("Bluetooth 5 PHY", draft.bt5PhyEnabled) { draft = draft.withBt5PhyEnabled(it) }
        SwitchRow("Long range", draft.longRangeEnabled, "Only for Bluetooth 5 receivers. Off again after removing the battery.") {
            draft = draft.withLongRangeEnabled(it)
        }
        saveButton()
    }

    GroupCard("Measuring", Icons.Filled.Speed, "Every ${formatDuration(config.advertisingIntervalRaw * 0.0625 * config.measureIntervalMultiplier)}") {
        val measureSeconds = draft.advertisingIntervalRaw * 0.0625 * draft.measureIntervalMultiplier
        number("Measure every … broadcasts", draft.measureIntervalMultiplier.toDouble(), 0, 2.0..255.0, "", "= ${formatDuration(measureSeconds)}") {
            draft.withMeasureIntervalMultiplier(it.toInt())
        }
        number(
            "Store in history every … measurements", draft.averagingMeasurements.toDouble(), 0, 0.0..255.0, "",
            if (draft.averagingMeasurements == 0) "0 = no history" else "= ${formatDuration(measureSeconds * draft.averagingMeasurements)}"
        ) { draft.withAveragingMeasurements(it.toInt()) }
        SwitchRow("Low power sensor", draft.lowPowerMeasurements) { draft = draft.withLowPowerMeasurements(it) }
        SwitchRow("Send all measurements while connected", draft.sendAllMeasurementsConnected) { draft = draft.withSendAllMeasurementsConnected(it) }
        number("Response time while connected", draft.connectLatencyMs.toDouble(), 0, 20.0..1000.0, "ms", "In steps of 20 ms") {
            draft.withConnectLatencyMs(it.toInt())
        }
        saveButton()
        TextButton(onClick = { confirmReset = true }, enabled = state.busy == null) { Text("Reset display, broadcasting and measuring") }
    }

    if (confirmReset) ConfirmDialog(
        "Reset settings?", "Display, broadcasting and measuring go back to default.", "Reset", { confirmReset = false }
    ) { viewModel.resetConfig() }
}

@Composable
private fun ComfortGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState) {
    GroupCard("Comfort limits", Icons.Filled.SentimentSatisfied, state.comfort?.let { "${formatNumber(it.temperatureLow, 1)} – ${formatNumber(it.temperatureHigh, 1)} °C, ${formatNumber(it.humidityLow, 0)} – ${formatNumber(it.humidityHigh, 0)} %" } ?: "When the smiley is happy", onExpand = { viewModel.loadComfort() }) {
        state.comfort?.let { limits ->
            var tLow by remember(state.revision(SettingsGroup.COMFORT)) { mutableStateOf<Double?>(limits.temperatureLow) }
            var tHigh by remember(state.revision(SettingsGroup.COMFORT)) { mutableStateOf<Double?>(limits.temperatureHigh) }
            var hLow by remember(state.revision(SettingsGroup.COMFORT)) { mutableStateOf<Double?>(limits.humidityLow) }
            var hHigh by remember(state.revision(SettingsGroup.COMFORT)) { mutableStateOf<Double?>(limits.humidityHigh) }
            NumberField("Lowest temperature", limits.temperatureLow, 2, -40.0..125.0, state.revision(SettingsGroup.COMFORT), "°C") { tLow = it }
            NumberField("Highest temperature", limits.temperatureHigh, 2, -40.0..125.0, state.revision(SettingsGroup.COMFORT), "°C") { tHigh = it }
            NumberField("Lowest humidity", limits.humidityLow, 2, 0.0..99.99, state.revision(SettingsGroup.COMFORT), "%") { hLow = it }
            NumberField("Highest humidity", limits.humidityHigh, 2, 0.0..99.99, state.revision(SettingsGroup.COMFORT), "%") { hHigh = it }
            val edited = tLow?.let { a -> tHigh?.let { b -> hLow?.let { c -> hHigh?.let { d -> ComfortLimits(a, b, c, d) } } } }
            val ordered = edited != null && edited.temperatureLow < edited.temperatureHigh && edited.humidityLow < edited.humidityHigh
            if (edited != null && !ordered) Text("The lowest value must be below the highest.", color = MaterialTheme.colorScheme.error)
            Button(onClick = { edited?.let(viewModel::saveComfort) }, enabled = ordered && state.busy == null, modifier = Modifier.fillMaxWidth()) { Text("Save") }
        }
        GroupStatus(state, SettingsGroup.COMFORT)
    }
}

/** The offset includes a constant of the sensor chip (often -45 °C), so a correction is relative to the current value. */
private fun offsetHint(current: Double, step: Double, unit: String) =
    "To read ${formatNumber(step, 1)} $unit higher, change it to ${formatNumber(current + step, 2)}"

@Composable
private fun CalibrationGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState) {
    GroupCard("Calibration", Icons.Filled.Tune, "Correct temperature and humidity", onExpand = { viewModel.loadCalibration() }) {
        state.calibration?.let { c ->
            var tempZ by remember(state.revision(SettingsGroup.CALIBRATION)) { mutableStateOf<Double?>(c.tempZ) }
            var humiZ by remember(state.revision(SettingsGroup.CALIBRATION)) { mutableStateOf<Double?>(c.humiZ) }
            var tempK by remember(state.revision(SettingsGroup.CALIBRATION)) { mutableStateOf<Double?>(c.tempK) }
            var humiK by remember(state.revision(SettingsGroup.CALIBRATION)) { mutableStateOf<Double?>(c.humiK) }
            NumberField("Temperature offset", c.tempZ, 2, -327.0..327.0, state.revision(SettingsGroup.CALIBRATION), "°C", offsetHint(c.tempZ, 0.5, "°C")) { tempZ = it }
            NumberField("Humidity offset", c.humiZ, 2, -327.0..327.0, state.revision(SettingsGroup.CALIBRATION), "%", offsetHint(c.humiZ, 2.0, "%")) { humiZ = it }
            NumberField("Temperature slope", c.tempK, 2, 0.01..10000.0, state.revision(SettingsGroup.CALIBRATION), hint = "Factory value of the sensor chip") { tempK = it }
            NumberField("Humidity slope", c.humiK, 2, 0.01..10000.0, state.revision(SettingsGroup.CALIBRATION), hint = "Factory value of the sensor chip") { humiK = it }
            val edited = tempK?.let { a -> humiK?.let { b -> tempZ?.let { d -> humiZ?.let { e -> DeviceCalibration(a, b, d, e) } } } }
            TwoButtons(edited != null && state.busy == null, state.busy == null, "Reset", { edited?.let(viewModel::saveCalibration) }, viewModel::resetCalibration)
        }
        GroupStatus(state, SettingsGroup.CALIBRATION)
    }
}

@Composable
private fun ClockGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState) {
    GroupCard("Clock", Icons.Filled.Schedule, state.clock?.let { formatSensorTime(it.now) } ?: "Set the time and correct drift", onExpand = { viewModel.loadClock() }) {
        state.clock?.let { clock ->
            Text("Sensor time: ${formatSensorTime(clock.now)}")
            if (clock.now < DeviceSettingsViewModel.EARLIEST_REAL_TIME) Text("The clock is not set.")
            Text("Last set: ${if (clock.lastSet == 0L) "never" else formatSensorTime(clock.lastSet)}")
        }
        Button(onClick = { viewModel.setClockToPhone() }, enabled = state.busy == null, modifier = Modifier.fillMaxWidth()) { Text("Set to phone time") }
        state.clockCorrection?.let { current ->
            var correction by remember(state.revision(SettingsGroup.CLOCK)) { mutableStateOf<Double?>(current.toDouble()) }
            NumberField("Clock correction", current.toDouble(), 0, -32767.0..32767.0, state.revision(SettingsGroup.CLOCK), "× 1/16 µs per s") { correction = it }
            TwoButtons(
                correction != null && state.busy == null, state.busy == null, "Automatic",
                { correction?.let { viewModel.saveClockCorrection(it.toInt()) } }, viewModel::correctClockAutomatically
            )
            Text("Automatic works from 3 hours after setting the clock.", style = MaterialTheme.typography.bodySmall)
        }
        GroupStatus(state, SettingsGroup.CLOCK)
    }
}

@Composable
private fun HistoryGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState, sensorName: String) {
    val counts = listOf(50, 200, 1000, DeviceCommands.MAX_HISTORY)
    val app by AppSettings.get(LocalContext.current).options.collectAsState()
    var selected by remember { mutableStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    GroupCard("History", Icons.Filled.History, state.history?.let { "${it.size} measurements loaded" } ?: "Measurements stored in the sensor") {
        Chips("Newest measurements", counts.map { if (it == DeviceCommands.MAX_HISTORY) "All" else "$it" }, selected) { selected = it }
        TwoButtons(state.busy == null, state.busy == null, "Erase", { viewModel.loadHistory(counts[selected]) }, { confirmClear = true }, "Load")
        GroupStatus(state, SettingsGroup.HISTORY)
        state.history?.let { records ->
            if (records.isEmpty()) Text("No stored measurements")
            else {
                Text("${records.size} measurements", fontWeight = FontWeight.Bold)
                Text("Temperature ${app.temperature(records.minOf { it.temperature })} – ${app.temperature(records.maxOf { it.temperature })}")
                Text("Humidity ${formatNumber(records.minOf { it.humidity }, 0)} – ${formatNumber(records.maxOf { it.humidity }, 0)} %")
                val charted = remember(records) { chartRecords(records) }
                if (charted.size > 1) {
                    HistoryChart("Temperature", charted, { it.temperature }, app::temperature, ::formatSensorTime)
                    HistoryChart("Humidity", charted, { it.humidity }, { "${formatNumber(it, 1)}%" }, ::formatSensorTime)
                    HistoryChart("Battery", charted, { it.batteryMv / 1000.0 }, { "${formatNumber(it, 2)} V" }, ::formatSensorTime, minRange = 0.2)
                    Text("Touch or drag to read a value.", style = MaterialTheme.typography.bodySmall)
                    if (charted.size < records.size) Text(
                        "${records.size - charted.size} older measurements are only in the list.", style = MaterialTheme.typography.bodySmall
                    )
                }
                CsvButton("$sensorName ${LocalDate.now()}.csv", records.size) { historyCsv(records, it) }
                HorizontalDivider()
                if (records.size > MAX_SHOWN_RECORDS) Text("The newest $MAX_SHOWN_RECORDS:")
                records.take(MAX_SHOWN_RECORDS).forEach { record ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(formatSensorTime(record.time), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(2f))
                        Text(app.temperature(record.temperature), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text("${formatNumber(record.humidity, 0)} %", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.7f))
                    }
                }
            }
        }
    }
    if (confirmClear) ConfirmDialog(
        "Erase history?", "All stored measurements are deleted. This can't be undone.", "Erase", { confirmClear = false }
    ) { viewModel.clearHistory() }
}

@Composable
private fun ScreenNumberGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState) {
    GroupCard("Own number on screen", Icons.Filled.Pin, "Show a number of your choice") {
        var big by remember { mutableStateOf<Double?>(0.0) }
        var small by remember { mutableStateOf<Double?>(0.0) }
        var seconds by remember { mutableStateOf<Double?>(60.0) }
        var symbol by remember { mutableStateOf(0) }
        var smiley by remember { mutableStateOf(0) }
        var percent by remember { mutableStateOf(false) }
        var battery by remember { mutableStateOf(false) }
        NumberField("Large number", 0.0, 1, -99.5..1999.5, Unit) { big = it }
        NumberField("Small number", 0.0, 0, -9.0..99.0, Unit) { small = it }
        NumberField("Show for", 60.0, 0, 2.0..65535.0, Unit, "s", "65535 = until the sensor restarts") { seconds = it }
        Dropdown("Symbol", SCREEN_SYMBOLS, symbol) { symbol = it }
        Dropdown("Smiley", SMILEYS, smiley) { smiley = it }
        SwitchRow("Show %", percent) { percent = it }
        SwitchRow("Show battery", battery) { battery = it }
        val number = big?.let { b -> small?.let { s -> seconds?.let { t -> ScreenNumber(b, s.toInt(), t.toInt(), smiley, percent, battery, symbol) } } }
        Button(onClick = { number?.let(viewModel::showNumber) }, enabled = number != null && state.busy == null, modifier = Modifier.fillMaxWidth()) { Text("Show") }
        GroupStatus(state, SettingsGroup.SCREEN_NUMBER)
    }
}

@Composable
private fun NameGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState) {
    GroupCard("Name", Icons.AutoMirrored.Filled.Label, state.name ?: "The name the sensor broadcasts", onExpand = { viewModel.loadName() }) {
        state.name?.let { current ->
            var name by remember(state.revision(SettingsGroup.NAME)) { mutableStateOf(current) }
            val valid = name.isNotBlank() && name.length <= DeviceCommands.MAX_NAME_LENGTH && name.all { it in ' '..'~' }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                isError = !valid,
                supportingText = { Text("Up to 18 characters. Some apps only find names with ATC.") },
                modifier = Modifier.fillMaxWidth()
            )
            TwoButtons(valid && name != current && state.busy == null, state.busy == null, "Default", { viewModel.saveName(name) }, { viewModel.saveName("") })
        }
        GroupStatus(state, SettingsGroup.NAME)
    }
}

@Composable
private fun SecurityGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf(false) }
    GroupCard("PIN and BindKey", Icons.Filled.Lock, "Protect the settings and encrypt readings", onExpand = { viewModel.loadBindKey() }) {
        if (state.bindKeyRead) {
            var key by remember(state.revision(SettingsGroup.SECURITY)) { mutableStateOf(state.bindKey ?: "") }
            val valid = key.length == 32 && key.all { it in "0123456789abcdefABCDEF" }
            SelectionContainer { Text("BindKey: ${state.bindKey ?: "none"}") }
            OutlinedTextField(
                value = key,
                onValueChange = { input -> key = input.filterNot { it.isWhitespace() } },
                label = { Text("New BindKey") },
                isError = key.isNotEmpty() && !valid,
                supportingText = { Text("32 characters, 0-9 and a-f. Same as in the receiver.") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { viewModel.saveBindKey(key) },
                enabled = valid && !key.equals(state.bindKey, ignoreCase = true) && state.busy == null,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save BindKey") }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        }
        OutlinedTextField(
            value = pin,
            onValueChange = { input -> pin = input.filter { it in '0'..'9' }.take(6) },
            label = { Text("New PIN (6 digits)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        TwoButtons(
            pin.length == 6 && pin != "000000" && state.busy == null, state.busy == null, "Turn off PIN", { confirmPin = true }, { viewModel.setPin(0) }, "Set PIN"
        )
        GroupStatus(state, SettingsGroup.SECURITY)
    }
    if (confirmPin) ConfirmDialog(
        "Set PIN $pin?",
        "Write it down. A forgotten PIN can only be reset by opening the sensor and flashing it by wire.",
        "Set PIN", { confirmPin = false }
    ) { viewModel.setPin(pin.toInt()) }
}

@Composable
private fun MacGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState) {
    var confirm by remember { mutableStateOf<String?>(null) }
    GroupCard("MAC address", Icons.Filled.Fingerprint, state.mac ?: "The Bluetooth address", onExpand = { viewModel.loadMac() }) {
        state.mac?.let { current ->
            var mac by remember(state.revision(SettingsGroup.MAC)) { mutableStateOf(current) }
            val valid = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}").matches(mac)
            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it.trim() },
                label = { Text("MAC address") },
                singleLine = true,
                isError = !valid,
                supportingText = { Text("Like A4:C1:38:12:34:56") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { confirm = mac.uppercase() },
                enabled = valid && !mac.equals(current, ignoreCase = true) && state.busy == null,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Change address") }
        }
        GroupStatus(state, SettingsGroup.MAC)
    }
    confirm?.let { newMac ->
        ConfirmDialog(
            "Change address to $newMac?",
            "Write down the current address: ${state.mac}. This app and Home Assistant will see it as a new sensor.",
            "Change", { confirm = null }
        ) { viewModel.saveMac(newMac) }
    }
}

@Composable
private fun CopyGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState, sensors: List<DeviceEntity>) {
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    val targets = sensors.filter { it.mac in chosen }

    GroupCard("Copy to other sensors", Icons.Filled.ContentCopy, "Use these settings on more sensors") {
        Text("Display, broadcasting, measuring and comfort limits.")
        Text(
            "Everything else stays as it is, such as calibration and encryption.",
            style = MaterialTheme.typography.bodySmall
        )
        if (sensors.isEmpty()) {
            Text("No other pvvx sensors seen in the last 24 hours.")
            return@GroupCard
        }
        val idle = state.busy == null
        SensorChooser(sensors, chosen, idle, state.copies) { chosen = it }
        GroupStatus(state, SettingsGroup.COPY)
        Button(onClick = { confirm = true }, enabled = idle && targets.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text(if (targets.size == 1) "Copy to 1 sensor" else "Copy to ${targets.size} sensors")
        }
    }
    if (confirm) ConfirmDialog(
        "Copy settings?", "For ${targets.joinToString { it.title }}. You can undo this under Earlier settings.", "Copy", { confirm = false }
    ) { viewModel.copyToOthers(targets.map { it.mac }) }
}

@Composable
private fun EarlierSettingsGroup(viewModel: DeviceSettingsViewModel, state: DeviceSettingsState, earlier: List<SettingsSnapshot>) {
    var confirm by remember { mutableStateOf<SettingsSnapshot?>(null) }
    GroupCard("Earlier settings", Icons.Filled.Restore, if (earlier.isEmpty()) "Nothing kept yet" else "${earlier.size} kept on this phone") {
        Text("Kept before every change. The last 5 stay.")
        if (earlier.isEmpty()) Text("Nothing kept yet.")
        earlier.forEach { snapshot ->
            val config = snapshot.toConfig()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(formatPhoneTime(snapshot.time))
                    Text(
                        "${snapshot.reason} · ${ADVERTISING_TYPES[config.advertisingType]}, every ${formatNumber(config.advertisingIntervalRaw * 0.0625, 1)} s",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                TextButton(onClick = { confirm = snapshot }, enabled = state.busy == null) { Text("Restore") }
            }
        }
        GroupStatus(state, SettingsGroup.RESTORE)
    }
    confirm?.let { snapshot ->
        ConfirmDialog(
            "Restore settings?", "Back to ${formatPhoneTime(snapshot.time)}. The current settings are kept too.", "Restore", { confirm = null }
        ) { viewModel.restore(snapshot) }
    }
}

// --- building blocks ---

@Composable
private fun GroupStatus(state: DeviceSettingsState, group: SettingsGroup) {
    if (state.busy == group) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    state.message?.takeIf { it.group == group }?.let {
        Text(it.text, color = if (it.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, hint: String? = null, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** Reports null while the input isn't a valid number, so it can't be saved as something else. */
@Composable
private fun NumberField(
    label: String, initial: Double, decimals: Int, range: ClosedFloatingPointRange<Double>, resetKey: Any,
    unit: String = "", hint: String? = null, onChange: (Double?) -> Unit
) {
    var text by remember(resetKey) { mutableStateOf(formatNumber(initial, decimals)) }
    fun valid(input: String) = parseNumber(input)?.takeIf { it in range && (decimals > 0 || it % 1.0 == 0.0) }
    val isError = valid(text) == null
    val signed = range.start < 0
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onChange(valid(it)) },
        label = { Text(label) },
        suffix = if (unit.isEmpty()) null else ({ Text(unit) }),
        singleLine = true,
        isError = isError,
        supportingText = if (isError) ({ Text("Enter ${formatNumber(range.start, decimals)} to ${formatNumber(range.endInclusive, decimals)}") })
        else hint?.let { { Text(it) } },
        // Number keyboards often have no minus sign.
        keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Text else if (decimals > 0) KeyboardType.Decimal else KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}
