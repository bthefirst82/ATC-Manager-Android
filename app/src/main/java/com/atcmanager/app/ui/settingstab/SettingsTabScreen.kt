package com.atcmanager.app.ui.settingstab

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import com.atcmanager.app.firmware.FirmwareSource
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.settings.AppOptions
import com.atcmanager.app.settings.AppSettings
import com.atcmanager.app.settings.AppTheme
import com.atcmanager.app.ui.Chips
import com.atcmanager.app.ui.GroupCard
import com.atcmanager.app.ui.InfoRow
import com.atcmanager.app.ui.SectionLabel
import com.atcmanager.app.ui.TwoButtons

private val LOW_BATTERY = listOf(0 to "Off", 10 to "10%", 15 to "15%", 20 to "20%", 30 to "30%")
private val LISTED = listOf(30 to "30 s", 120 to "2 min", 600 to "10 min")

@Composable
fun SettingsTabScreen(viewModel: SettingsTabViewModel, backupViewModel: BackupViewModel) {
    val appSettings = AppSettings.get(LocalContext.current)
    val app by appSettings.options.collectAsState()
    val status by viewModel.status.collectAsState()
    val stockStatus by viewModel.stockStatus.collectAsState()
    val downloads by viewModel.downloads.collectAsState()
    val firmware by FirmwareCatalog.options.collectAsState()

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        SectionLabel("App")
        AppearanceCard(app, appSettings::save)
        SensorListCard(app, appSettings::save)
        SectionLabel("Firmware")
        CustomFirmwareCard(status, firmware.newestPvvx.label.substringBefore(" ("), viewModel::checkCustom)
        StockFirmwareCard(stockStatus, FirmwareCatalog.stockVersions(firmware.stock), downloads, viewModel::download, viewModel::checkStock)
        SectionLabel("Data")
        BackupCard(backupViewModel)
        AboutCard()
    }
}

@Composable
private fun AppearanceCard(app: AppOptions, save: (AppOptions) -> Unit) {
    val unit = if (app.fahrenheit) "°F" else "°C"
    GroupCard("Appearance", Icons.Filled.Palette, "${app.theme.label} theme, $unit") {
        Chips("Theme", AppTheme.entries.map { it.label }, app.theme.ordinal) { save(app.copy(theme = AppTheme.entries[it])) }
        Chips("Temperatures in this app", listOf("°C", "°F"), if (app.fahrenheit) 1 else 0) { save(app.copy(fahrenheit = it == 1)) }
        Text(
            "Only for the list and the history.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun SensorListCard(app: AppOptions, save: (AppOptions) -> Unit) {
    val battery = if (app.lowBatteryPct == 0) "No battery warning" else "Battery warning below ${app.lowBatteryPct}%"
    GroupCard("Sensor list", Icons.AutoMirrored.Filled.List, battery) {
        Chips("Battery icon blinks below", LOW_BATTERY.map { it.second }, LOW_BATTERY.indexOfFirst { it.first == app.lowBatteryPct }) {
            save(app.copy(lowBatteryPct = LOW_BATTERY[it].first))
        }
        Chips("Keep in the list after the last signal", LISTED.map { it.second }, LISTED.indexOfFirst { it.first == app.listedSeconds }) {
            save(app.copy(listedSeconds = LISTED[it].first))
        }
    }
}

@Composable
private fun CustomFirmwareCard(status: String, newest: String, onCheck: () -> Unit) {
    GroupCard("Custom firmware", Icons.Filled.SystemUpdate, "Newest: $newest") {
        InfoRow("In this app", "pvvx ${FirmwareCatalog.BUNDLED_PVVX_VERSION}")
        InfoRow("Newest known", newest)
        Text(status)
        OutlinedButton(onClick = onCheck, enabled = status != CHECKING, modifier = Modifier.fillMaxWidth()) { Text("Check") }
    }
}

@Composable
private fun StockFirmwareCard(
    status: String, versions: List<FirmwareCatalog.StockVersion>, downloads: Downloads, onDownload: (List<FirmwareSource>) -> Unit, onCheck: () -> Unit
) {
    val missing = versions.map { it.option.source }.filter { it !in downloads.stored }
    GroupCard("Stock firmware", Icons.Filled.Memory, "${versions.size - missing.size} of ${versions.size} versions on this phone") {
        versions.forEach { stock ->
            val source = stock.option.source
            Row(modifier = Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stock.version + if (stock.isNew) " (new)" else "", color = MaterialTheme.colorScheme.primary)
                    Text(stock.fits, style = MaterialTheme.typography.bodySmall)
                }
                when (source) {
                    in downloads.stored -> Text("On this phone", fontWeight = FontWeight.Medium)
                    in downloads.busy -> Text("Downloading…", fontWeight = FontWeight.Medium)
                    else -> TextButton(onClick = { onDownload(listOf(source)) }) { Text("Download") }
                }
            }
        }
        downloads.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(status)
        TwoButtons(missing.any { it !in downloads.busy }, status != CHECKING, "Check", { onDownload(missing) }, onCheck, "Download all")
    }
}

@Composable
private fun AboutCard() {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?" }
    GroupCard("About", Icons.Filled.Info, "Version $version") {
        InfoRow("App version", version)
        InfoRow("Works with", "LYWSD03MMC")
        InfoRow("Made by", "bthefirst with Claude Code")
        OutlinedButton(
            onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Permissions and storage") }
    }
}
