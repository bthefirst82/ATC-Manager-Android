package com.atcmanager.app.ui.detail

import com.atcmanager.app.ota.FirmwareFlasher
import android.annotation.SuppressLint
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.atcmanager.app.backup.SettingsHistory
import com.atcmanager.app.ui.leaveGuard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextOverflow
import com.atcmanager.app.settings.SettingsCopy
import com.atcmanager.app.ui.settings.SettingsGroup
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.flow.map
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.atcmanager.app.ble.BleGattClient
import com.atcmanager.app.firmware.FirmwareKind
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.firmware.FirmwareOption
import com.atcmanager.app.firmware.FirmwareSource
import com.atcmanager.app.firmware.FirmwareSourceResolver
import com.atcmanager.app.log.ActivityLog
import com.atcmanager.app.ota.DeviceInfo
import com.atcmanager.app.ota.RunningFirmware
import com.atcmanager.app.registry.DeviceRepository
import com.atcmanager.app.registry.MiKeyStore
import com.atcmanager.app.ui.activate.ActivateFlashViewModel
import com.atcmanager.app.ui.activate.CloudSignInState
import kotlinx.coroutines.delay
import com.atcmanager.app.ui.activate.FlashUiState
import com.atcmanager.app.ui.settings.DeviceSettingsSection
import com.atcmanager.app.ui.settings.DeviceSettingsViewModel
import kotlin.math.roundToInt

private enum class DetailTab(val label: String) { FLASH("Flash"), SETTINGS("Settings"), LOG("Log") }

@SuppressLint("MissingPermission") // MainActivity shows nothing else until it is granted
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDetailScreen(
    mac: String,
    context: Context,
    deviceRepository: DeviceRepository,
    firmwareResolver: FirmwareSourceResolver,
    onBack: () -> Unit
) {
    val appContext = context.applicationContext
    val history = SettingsHistory.get(appContext)
    val earlierSettings by history.all.collectAsState()
    val gattClient = remember(mac) {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
        BleGattClient(context.applicationContext, adapter.getRemoteDevice(mac))
    }
    val activateViewModel: ActivateFlashViewModel = viewModel(
        key = "activate-$mac",
        factory = ActivateFlashViewModel.factory(mac, deviceRepository, firmwareResolver, gattClient, MiKeyStore(context, mac))
    )
    val settingsViewModel: DeviceSettingsViewModel = viewModel(
        key = "settings-$mac",
        factory = DeviceSettingsViewModel.factory(
            gattClient,
            copyTo = { target, config, comfort ->
                val adapter = appContext.getSystemService(BluetoothManager::class.java).adapter
                SettingsCopy.copyTo(appContext, adapter.getRemoteDevice(target), config, comfort) { history.add(target, it) }
            },
            keep = { history.add(mac, it) }
        )
    )
    val locate by settingsViewModel.locate.collectAsState()
    LifecycleStartEffect(activateViewModel, settingsViewModel) {
        activateViewModel.onShown()
        onStopOrDispose {
            settingsViewModel.abandonLocating() // first, so blinking can't reconnect afterwards
            activateViewModel.onHidden(settingsViewModel.state.map { it.busy != null })
        }
    }
    val flashState by activateViewModel.uiState.collectAsState()
    val deviceInfo by activateViewModel.deviceInfo.collectAsState()
    val cloudSignIn by activateViewModel.cloudSignIn.collectAsState()
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(cloudSignIn.pageToOpen) {
        cloudSignIn.pageToOpen?.let {
            activateViewModel.onSignInPageOpened()
            uriHandler.openUri(it)
        }
    }
    val lastFlashed by activateViewModel.flashedFirmwareLabel.collectAsState()
    val device by remember(mac) { deviceRepository.observe(mac) }.collectAsState(initial = null)

    val allDevices by remember { deviceRepository.observeAll() }.collectAsState(initial = emptyList())
    val otherSensors = allDevices.filter { it.mac != mac && it.isRecentPvvx() }
    val settingsState by settingsViewModel.state.collectAsState()

    var selectedTab by remember { mutableStateOf(DetailTab.FLASH) }

    // Work that shouldn't be interrupted: keep the screen on and don't leave by accident.
    val flashing = flashState.step == FlashUiState.Step.FLASHING
    val working = flashing || settingsState.busy == SettingsGroup.COPY
    val leave = leaveGuard(
        working,
        title = if (flashing) "Stop flashing?" else "Stop copying?",
        text = when {
            !flashing -> "Sensors not done yet keep their old settings."
            flashState.progressFraction >= 1f -> "The new firmware is still being checked. Better wait."
            else -> "The sensor keeps its current firmware."
        },
        onBack = onBack
    )

    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        RenameDialog(
            current = device?.customName ?: "",
            onDismiss = { renaming = false },
            onSave = { name ->
                renaming = false
                scope.launch { deviceRepository.rename(mac, name) }
            }
        )
    }

    var flashAnyway by remember { mutableStateOf<(() -> Unit)?>(null) }
    flashAnyway?.let { start ->
        AlertDialog(
            onDismissRequest = { flashAnyway = null },
            title = { Text("Battery level unknown") },
            text = { Text("Flashing needs more than ${FirmwareFlasher.MIN_BATTERY_PCT}%. If in doubt, use a new battery.") },
            confirmButton = { TextButton(onClick = { flashAnyway = null; start() }) { Text("Flash") } },
            dismissButton = { TextButton(onClick = { flashAnyway = null }) { Text("Cancel") } }
        )
    }

    var isConnected by remember { mutableStateOf(false) }
    LaunchedEffect(mac) {
        val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
        while (true) {
            isConnected = bluetoothManager.getConnectedDevices(BluetoothProfile.GATT).any { it.address == mac }
            delay(2_000)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                device?.title ?: mac,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            IconButton(onClick = { renaming = true }, enabled = device != null, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Edit, contentDescription = "Change name", modifier = Modifier.size(16.dp))
                            }
                        }
                        if (device != null && device?.title != mac) Text(mac, style = MaterialTheme.typography.bodySmall)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val secondsLeft = locate.secondsLeft
                    TextButton(
                        onClick = { if (secondsLeft == null) settingsViewModel.startLocating() else settingsViewModel.stopLocating() },
                        enabled = flashState.step != FlashUiState.Step.FLASHING && flashState.step != FlashUiState.Step.ACTIVATING
                    ) {
                        Icon(Icons.AutoMirrored.Filled.BluetoothSearching, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(if (secondsLeft == null) "Locate" else "Stop ($secondsLeft)", modifier = Modifier.padding(start = 6.dp))
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).imePadding()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                if (locate.secondsLeft != null) {
                    Text(
                        "Look for the sensor with the blinking screen.",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                locate.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
                DeviceInfoSection(deviceInfo, context, isConnected)
            }

            TabRow(selectedTabIndex = selectedTab.ordinal) {
                DetailTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        text = { Text(tab.label) }
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                when (selectedTab) {
                    DetailTab.FLASH -> {
                        ActivationSection(
                            state = flashState,
                            info = deviceInfo,
                            onReadInfo = { activateViewModel.loadDeviceInfo() },
                            onActivate = { activateViewModel.activate() },
                            onLogin = { activateViewModel.login(it) },
                            cloudSignIn = cloudSignIn,
                            onSignIn = { activateViewModel.signInAtXiaomi() },
                            onCancelSignIn = { activateViewModel.cancelSignIn() },
                            onRestart = { activateViewModel.restartActivation() },
                            onOpenMiHome = { openMiHomeApp(context) }
                        )
                        FlashSection(
                            state = flashState,
                            info = deviceInfo,
                            lastFlashed = lastFlashed,
                            onSignedStockInstalled = { activateViewModel.confirmSignedStockInstalled() },
                            onBlankScreen = { activateViewModel.answerBlankScreen(it) },
                            onFlash = { source, kind, label ->
                                val start = {
                                    settingsViewModel.stopLocating()
                                    activateViewModel.flash(source, kind, label)
                                }
                                if (device?.lastBatteryPct == null) flashAnyway = start else start()
                            }
                        )
                    }
                    DetailTab.SETTINGS -> DeviceSettingsSection(settingsViewModel, flashState.step == FlashUiState.Step.FLASHED, device?.title ?: mac, otherSensors, earlierSettings[mac].orEmpty())
                    DetailTab.LOG -> LogSection()
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Name in this app") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.text.length <= 30) name = it },
                modifier = Modifier.focusRequester(focus),
                singleLine = true,
                placeholder = { Text("For example: Living room") },
                supportingText = { Text("Only in this app. Leave empty for the sensor's own name.") }
            )
        },
        confirmButton = { TextButton(onClick = { onSave(name.text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SectionCard(title: String, icon: ImageVector, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
            content()
        }
    }
}

@Composable
private fun CollapsibleSectionCard(
    title: String,
    icon: ImageVector,
    connected: Boolean,
    modifier: Modifier = Modifier,
    warning: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val rotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "expandRotation")
    Card(modifier = modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (warning) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = "Warning",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp).padding(end = 4.dp)
                    )
                }
                if (connected) {
                    Icon(
                        Icons.Filled.Bluetooth,
                        contentDescription = "Connected",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp).padding(end = 4.dp)
                    )
                }
                Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.rotate(rotation))
            }
            AnimatedVisibility(visible = expanded) {
                Column {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    Column(content = content)
                }
            }
        }
    }
}

// Confirmed against the upstream flasher's own special-cased warning (comment near
// "custcfg" in TelinkMiFlasher.html): LYWSD03MMC firmware 2.1.1_0159 requires the device to
// be registered via the Mi Home app (obtaining a real Xiaomi-cloud token/bindkey) before local
// BLE activation can succeed - see github.com/pvvx/ATC_MiThermometer/issues/602. No amount of
// correct local ECDH/AES-CCM crypto substitutes for that cloud registration step.
private const val MI_HOME_PACKAGE_NAME = "com.xiaomi.smarthome"

@Composable
private fun DeviceInfoSection(info: DeviceInfo?, context: Context, connected: Boolean) {
    val requiresMiHomeRegistration = info?.needsMiHomeLogin == true
    CollapsibleSectionCard("Device info", Icons.Filled.Info, connected, warning = requiresMiHomeRegistration) {
        // `info` itself becomes non-null once a read has completed, even when the device's
        // firmware doesn't expose this GATT service at all (confirmed on real pvvx custom
        // firmware builds) - distinguish that from "still loading" so the row doesn't look stuck.
        val loaded = info != null
        DeviceInfoRow("Hardware", info?.hardwareRevision, loaded)
        DeviceInfoRow("Firmware", info?.firmwareRevision, loaded)
        DeviceInfoRow("Software", info?.softwareRevision, loaded)
        if (requiresMiHomeRegistration) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                "Add this sensor in Mi Home before activating.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = { openMiHomeApp(context) }, modifier = Modifier.padding(top = 2.dp)) {
                Text("Open Mi Home app")
            }
        }
    }
}

@Composable
private fun DeviceInfoRow(label: String, value: String?, loaded: Boolean) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            value ?: if (loaded) "Not available" else "…",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

private fun openMiHomeApp(context: Context) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(MI_HOME_PACKAGE_NAME)
    val intent = launchIntent ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$MI_HOME_PACKAGE_NAME"))
    context.startActivity(intent)
}

@Composable
private fun atcButtonColors() = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.primary,
    contentColor = MaterialTheme.colorScheme.onPrimary
)

@Composable
private fun ActivationSection(
    state: FlashUiState,
    info: DeviceInfo?,
    onReadInfo: () -> Unit,
    onActivate: () -> Unit,
    cloudSignIn: CloudSignInState,
    onSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onLogin: (String) -> Unit,
    onRestart: () -> Unit,
    onOpenMiHome: () -> Unit
) {
    var showLogin by remember { mutableStateOf(false) }
    SectionCard("Activate", Icons.Filled.VpnKey) {
        when (state.step) {
            FlashUiState.Step.FLASHED -> Text("Not needed: this sensor runs custom firmware.")
            FlashUiState.Step.ACTIVATING -> {
                Text("Activating…")
                LinearProgressIndicator(modifier = Modifier.padding(top = 8.dp).fillMaxWidth())
            }
            FlashUiState.Step.ACTIVATED, FlashUiState.Step.FLASHING -> {
                Text("Activated")
                state.deviceKnownId?.let { Text("Device known id: $it") }
                state.miToken?.let { Text("Mi Token: $it") }
                state.miBindKey?.let { Text("Mi Bind Key: $it") }
                if (state.step == FlashUiState.Step.ACTIVATED) TextButton(onClick = onRestart) { Text("Activate again") }
            }
            FlashUiState.Step.NOT_STARTED, FlashUiState.Step.STOCK_FLASHED, FlashUiState.Step.FAILED -> {
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
                if (info == null) {
                    // Which way of activating applies depends on the firmware version.
                    Text("Waiting for the sensor's firmware version…")
                    TextButton(onClick = onReadInfo) { Text("Read again") }
                } else if (info.needsMiHomeLogin) {
                    Text("This firmware needs the key from Mi Home.")
                    MiLoginForm(cloudSignIn, onSignIn, onCancelSignIn, onLogin, onOpenMiHome)
                } else {
                    Button(onClick = onActivate, colors = atcButtonColors(), modifier = Modifier.fillMaxWidth()) { Text("Activate sensor") }
                    if (showLogin) MiLoginForm(cloudSignIn, onSignIn, onCancelSignIn, onLogin, onOpenMiHome)
                    else TextButton(onClick = { showLogin = true }) { Text("I already have a Mi Token") }
                }
            }
        }
    }
}

private const val TOKEN_EXTRACTOR_URL = "https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor"

@Composable
private fun MiLoginForm(
    cloudSignIn: CloudSignInState, onSignIn: () -> Unit, onCancelSignIn: () -> Unit, onLogin: (String) -> Unit, onOpenMiHome: () -> Unit
) {
    var showManual by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text("1. Add the sensor in Mi Home")
        TextButton(onClick = onOpenMiHome) { Text("Open Mi Home app") }
        Text("2. Sign in with the same account, on Xiaomi's own page. The app never sees your password.")
        if (cloudSignIn.progress != null) {
            LinearProgressIndicator(modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth())
            Text(cloudSignIn.progress)
            TextButton(onClick = onCancelSignIn) { Text("Cancel") }
        } else {
            cloudSignIn.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
            Button(onClick = onSignIn, colors = atcButtonColors(), modifier = Modifier.padding(top = 8.dp).fillMaxWidth()) { Text("Sign in at Xiaomi") }
        }
        TextButton(onClick = { showManual = !showManual }) { Text("Enter the token myself") }
        if (!showManual) return@Column
        TextButton(onClick = { uriHandler.openUri(TOKEN_EXTRACTOR_URL) }) { Text("Open token extractor page") }
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("Mi Token (24 characters)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        )
        Button(onClick = { onLogin(token) }, enabled = token.isNotBlank(), colors = atcButtonColors(), modifier = Modifier.fillMaxWidth()) {
            Text("Log in")
        }
    }
}

@Composable
private fun FirmwareDropdown(label: String, options: List<FirmwareOption>, selected: FirmwareOption, onSelected: (FirmwareOption) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = Modifier.padding(bottom = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selected.label)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(option.label) }, onClick = { onSelected(option); expanded = false })
                }
            }
        }
    }
}

/** A bottom sheet instead of a dropdown: the list of releases is too long to scroll comfortably in a menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PvvxVersionPicker(
    firmware: FirmwareCatalog.Options,
    selected: FirmwareOption,
    onSelected: (FirmwareOption) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }

    Column(modifier = Modifier.padding(bottom = 8.dp)) {
        Text("Custom firmware", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected.label)
        }
    }

    if (showPicker) {
        ModalBottomSheet(onDismissRequest = { showPicker = false }) {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                items(firmware.pvvx) { option ->
                    Text(
                        option.label,
                        color = if (option == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelected(option); showPicker = false }
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FlashSection(
    state: FlashUiState,
    info: DeviceInfo?,
    lastFlashed: String?,
    onSignedStockInstalled: () -> Unit,
    onBlankScreen: (Boolean) -> Unit,
    onFlash: (FirmwareSource, FirmwareKind, String?) -> Unit
) {
    // Once on ATC firmware, OTA is always available - no re-activation needed. Re-activation is
    // only required coming from stock firmware (NOT_STARTED) or after installing stock again
    // (STOCK_FLASHED), since that firmware needs the Xiaomi auth unlock before OTA.
    val enabled = state.step == FlashUiState.Step.ACTIVATED || state.step == FlashUiState.Step.FLASHED
    val signedStockFirst = FirmwareCatalog.needsSignedStockFirst(info, lastFlashed)
    val customEnabled = enabled && !signedStockFirst
    val firmware by FirmwareCatalog.options.collectAsState()
    var chosenOption by remember { mutableStateOf<FirmwareOption?>(null) }
    val customOption = chosenOption ?: firmware.newestPvvx
    val stock = FirmwareCatalog.stockFor(info, firmware.stock)
    var chosenStock by remember { mutableStateOf<FirmwareOption?>(null) }
    val stockOption = chosenStock?.takeIf { it in stock.options } ?: stock.options.firstOrNull()
    var customFileUri by remember { mutableStateOf<Uri?>(null) }
    var customFileName by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            customFileUri = uri
            customFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected file"
        }
    }

    SectionCard("Flash", Icons.Filled.SystemUpdate) {
        when (state.step) {
            FlashUiState.Step.FLASHED -> {
                val installed = when (info?.running) {
                    RunningFirmware.PVVX -> "pvvx ${info.softwareRevision ?: ""}"
                    RunningFirmware.ATC1441 -> "ATC1441"
                    else -> "custom firmware"
                }
                Text("Currently: $installed")
                val update = if (info?.running == RunningFirmware.PVVX) firmware.pvvxUpdateFor(info.softwareRevision) else null
                if (info?.running == RunningFirmware.ATC1441) Text("Flash pvvx to change settings and get updates.")
                update?.let { Text("Update available: $it", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
            }
            FlashUiState.Step.FLASHING -> Text("Installing: ${state.installing ?: "firmware"}")
            else -> if (info?.running == RunningFirmware.STOCK) {
                // The signed version reports the same number as the one it replaces.
                val signed = info.needsMiHomeLogin && lastFlashed?.startsWith(FirmwareCatalog.SIGNED_STOCK_VERSION) == true
                Text("Currently: stock firmware ${if (signed) FirmwareCatalog.SIGNED_STOCK_VERSION else info.firmwareRevision ?: ""}")
            }
        }
        // Activation errors are shown in the Activate card.
        if (state.step != FlashUiState.Step.NOT_STARTED) state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.step == FlashUiState.Step.FLASHING && state.busyMessage != null) {
            LinearProgressIndicator(modifier = Modifier.padding(top = 8.dp).fillMaxWidth())
            Text(state.busyMessage, modifier = Modifier.padding(top = 4.dp))
            Text("Still busy, keep the app open and the sensor nearby.")
        } else if (state.step == FlashUiState.Step.FLASHING) {
            LinearProgressIndicator(progress = { state.progressFraction }, modifier = Modifier.padding(top = 8.dp).fillMaxWidth())
            Text(
                "${(state.progressFraction * 100).roundToInt()}%, block ${state.currentBlock}/${state.totalBlocks}",
                modifier = Modifier.padding(top = 4.dp)
            )
            Text("Elapsed ${formatDuration(state.elapsedMs)}, remaining ${state.remainingMs?.let { formatDuration(it) } ?: "…"}")
        } else {
            Spacer(modifier = Modifier.height(4.dp))
            if (state.askBlankScreen) {
                Text("Is the sensor's screen blank now?", fontWeight = FontWeight.Bold)
                Text("Blank means stock ${FirmwareCatalog.SIGNED_STOCK_VERSION} was installed.")
                Row(modifier = Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onBlankScreen(true) }, colors = atcButtonColors(), modifier = Modifier.weight(1f)) { Text("Yes, blank") }
                    OutlinedButton(onClick = { onBlankScreen(false) }, modifier = Modifier.weight(1f)) { Text("No") }
                }
            } else if (signedStockFirst) {
                Text(
                    "Hardware ${info?.hardwareRevision} needs stock ${FirmwareCatalog.SIGNED_STOCK_VERSION} first, otherwise it can hang. The screen then stays blank until custom firmware is flashed."
                )
                Button(
                    onClick = { stock.options.firstOrNull()?.let { onFlash(it.source, FirmwareKind.ORIGINAL, it.label) } },
                    enabled = enabled && stock.options.isNotEmpty(),
                    colors = atcButtonColors(),
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth()
                ) { Text("Flash Stock ${FirmwareCatalog.SIGNED_STOCK_VERSION}") }
                TextButton(onClick = onSignedStockInstalled) { Text("Already done, the screen is blank") }
                Spacer(modifier = Modifier.height(8.dp))
            } else if (info?.needsMiHomeLogin == true && lastFlashed?.startsWith(FirmwareCatalog.SIGNED_STOCK_VERSION) == true) {
                Text("Ready for custom firmware. A blank screen is normal now.")
                Spacer(modifier = Modifier.height(8.dp))
            }
            PvvxVersionPicker(firmware, customOption) { chosenOption = it }
            Button(
                onClick = { onFlash(customOption.source, FirmwareKind.CUSTOM, customOption.label) },
                enabled = customEnabled,
                colors = atcButtonColors(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Flash Custom FW") }

            Spacer(modifier = Modifier.height(16.dp))
            if (stockOption != null) {
                FirmwareDropdown("Stock firmware for hardware ${info?.hardwareRevision ?: ""}", stock.options, stockOption) { chosenStock = it }
            } else {
                Text("Stock firmware", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(stock.blockedReason ?: "", style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(
                onClick = { stockOption?.let { onFlash(it.source, FirmwareKind.ORIGINAL, it.label) } },
                enabled = enabled && stockOption != null,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Flash Stock FW") }

            Spacer(modifier = Modifier.height(16.dp))
            Text("Custom .bin file", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Row(modifier = Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Browse…") }
                Text(
                    customFileName ?: "No file selected",
                    modifier = Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Row(modifier = Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { customFileUri?.let { onFlash(FirmwareSource.LocalFile(it), FirmwareKind.CUSTOM, null) } },
                    enabled = customEnabled && customFileUri != null,
                    colors = atcButtonColors(),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Flash Custom FW") }
                OutlinedButton(
                    onClick = { customFileUri?.let { onFlash(FirmwareSource.LocalFile(it), FirmwareKind.ORIGINAL, null) } },
                    enabled = enabled && customFileUri != null,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier.weight(1f)
                ) { Text("Flash Stock FW") }
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

@Composable
private fun LogSection() {
    val entries by ActivityLog.entries.collectAsState()
    SectionCard("Log", Icons.AutoMirrored.Filled.Article) {
        if (entries.isEmpty()) {
            Text("No activity yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            TextButton(onClick = { ActivityLog.clear() }) { Text("Clear log") }
            entries.asReversed().forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
}
