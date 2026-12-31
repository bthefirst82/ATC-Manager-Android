package com.atcmanager.app.ui

import androidx.compose.material.icons.filled.Build
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.atcmanager.app.ui.sensors.SensorsScreen
import com.atcmanager.app.ui.sensors.SensorsViewModel
import android.bluetooth.BluetoothManager
import com.atcmanager.app.backup.SettingsHistory
import com.atcmanager.app.ota.SensorUpdater
import com.atcmanager.app.settings.SettingsCopy
import com.atcmanager.app.settings.SettingsSnapshot
import com.atcmanager.app.ui.settingstab.BackupViewModel
import com.atcmanager.app.ui.update.UpdateScreen
import com.atcmanager.app.ui.update.UpdateViewModel
import android.content.Context
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.firmware.FirmwareSourceResolver
import com.atcmanager.app.firmware.GithubBinUpdater
import com.atcmanager.app.registry.DeviceRepository
import com.atcmanager.app.ui.detail.DeviceDetailScreen
import com.atcmanager.app.ui.devices.DevicesTabScreen
import com.atcmanager.app.ui.scan.ScanViewModel
import com.atcmanager.app.ui.settingstab.SettingsTabScreen
import com.atcmanager.app.ui.settingstab.SettingsTabViewModel
import com.atcmanager.app.ui.webtools.WebToolsScreen

private const val ROUTE_DEVICES = "devices"
private const val ROUTE_WEB_TOOLS = "webTools"
private const val ROUTE_SETTINGS_TAB = "settingsTab"
private const val ROUTE_UPDATE = "update"
private const val ROUTE_TOOLS = "tools"

private class TopLevelTab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    TopLevelTab(ROUTE_DEVICES, "Devices", Icons.Default.Thermostat),
    TopLevelTab(ROUTE_TOOLS, "Tools", Icons.Default.Build),
    TopLevelTab(ROUTE_WEB_TOOLS, "Web tools", Icons.Default.Language),
    TopLevelTab(ROUTE_SETTINGS_TAB, "Settings", Icons.Default.Settings)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AtcManagerNavHost(
    context: Context,
    scanViewModel: ScanViewModel,
    deviceRepository: DeviceRepository,
    firmwareResolver: FirmwareSourceResolver,
    githubBinUpdater: GithubBinUpdater
) {
    val appContext = context.applicationContext
    val deviceFor = { mac: String -> appContext.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(mac) }
    val navController: NavHostController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // A second quick tap would otherwise close the list too and leave an empty screen.
    val goBack: () -> Unit = { if (navController.previousBackStackEntry != null) navController.popBackStack() }
    val openUpdate: () -> Unit = { navController.navigate(ROUTE_UPDATE) { launchSingleTop = true } }

    val openTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(ROUTE_DEVICES)
            launchSingleTop = true
        }
    }
    // The Tools tab may still be working, so it decides itself when to make way for another tab.
    var tabAfterTools by remember { mutableStateOf<String?>(null) }

    val currentTab = TABS.firstOrNull { it.route == currentRoute }
    // Offline: only the versions this app knows.
    LaunchedEffect(Unit) { runCatching { FirmwareCatalog.refreshPvvx(githubBinUpdater) } }
    LaunchedEffect(Unit) { runCatching { FirmwareCatalog.refreshStock(githubBinUpdater) } }

    Scaffold(
        // The sensor screen has its own Scaffold that already keeps clear of the system bars.
        contentWindowInsets = if (currentTab != null) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        topBar = {
            if (currentTab != null) {
                TopAppBar(
                    title = { Text(if (currentRoute == ROUTE_DEVICES) "ATC Manager" else currentTab.label, fontWeight = FontWeight.Bold) },
                    actions = {
                        if (currentRoute == ROUTE_DEVICES) {
                            IconButton(onClick = { scanViewModel.restartScanning() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (currentTab != null) {
                NavigationBar {
                    TABS.forEach { tab ->
                        NavigationBarItem(
                            selected = tab == currentTab,
                            onClick = {
                                if (currentRoute != ROUTE_TOOLS) openTab(tab.route)
                                else if (tab != currentTab) tabAfterTools = tab.route
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = ROUTE_DEVICES,
            modifier = Modifier.padding(padding),
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None }
        ) {
            composable(ROUTE_DEVICES) {
                DevicesTabScreen(viewModel = scanViewModel, onUpdateAll = openUpdate, onDeviceClick = { mac ->
                    navController.navigate("detail/$mac") { launchSingleTop = true }
                })
            }
            composable(ROUTE_WEB_TOOLS) { WebToolsScreen() }
            composable(ROUTE_SETTINGS_TAB) {
                val viewModel: SettingsTabViewModel = viewModel(
                    factory = SettingsTabViewModel.factory(githubBinUpdater, firmwareResolver)
                )
                val backupViewModel: BackupViewModel = viewModel(
                    factory = BackupViewModel.factory(deviceRepository, SettingsHistory.get(appContext)) { mac ->
                        SettingsCopy.withSensor(appContext, deviceFor(mac)) { SettingsSnapshot.read("Backup", it::readConfig, it::command) }
                    }
                )
                SettingsTabScreen(viewModel, backupViewModel)
            }
            composable(ROUTE_TOOLS) {
                val viewModel: SensorsViewModel = viewModel(factory = SensorsViewModel.factory(appContext, deviceRepository))
                SensorsScreen(viewModel, tabAfterTools, onAsked = { tabAfterTools = null }, onLeave = { openTab(it ?: ROUTE_DEVICES) }, onUpdate = openUpdate)
            }
            composable(ROUTE_UPDATE) {
                val viewModel: UpdateViewModel = viewModel(
                    factory = UpdateViewModel.factory(deviceRepository, firmwareResolver, SensorUpdater(appContext, deviceFor, deviceRepository))
                )
                UpdateScreen(viewModel, onBack = goBack)
            }
            composable(
                route = "detail/{mac}",
                arguments = listOf(navArgument("mac") { type = NavType.StringType })
            ) { entry ->
                val mac = entry.arguments?.getString("mac") ?: return@composable
                DeviceDetailScreen(
                    mac = mac,
                    context = context,
                    deviceRepository = deviceRepository,
                    firmwareResolver = firmwareResolver,
                    onBack = goBack
                )
            }
        }
    }
}
