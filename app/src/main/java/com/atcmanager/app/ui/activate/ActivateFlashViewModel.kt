package com.atcmanager.app.ui.activate

import com.atcmanager.app.ota.FlashRules
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.atcmanager.app.ble.IdleRelease
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import com.atcmanager.app.cloud.MiCloudClient
import kotlinx.coroutines.Job
import android.bluetooth.BluetoothGatt
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.atcmanager.app.ble.BleGattClient
import com.atcmanager.app.firmware.FirmwareCatalog
import com.atcmanager.app.firmware.FirmwareKind
import com.atcmanager.app.firmware.FirmwareSource
import com.atcmanager.app.firmware.FirmwareSourceResolver
import com.atcmanager.app.log.ActivityLog
import com.atcmanager.app.ota.DeviceInfo
import com.atcmanager.app.ota.DeviceInfoClient
import com.atcmanager.app.ota.FirmwareFlasher
import com.atcmanager.app.ota.FirmwareImage
import com.atcmanager.app.ota.RunningFirmware
import com.atcmanager.app.ota.XiaomiAuthClient
import com.atcmanager.app.registry.DeviceRepository
import com.atcmanager.app.registry.DeviceState
import com.atcmanager.app.registry.MiKeyStore
import com.atcmanager.app.registry.MiKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

data class FlashUiState(
    val step: Step = Step.NOT_STARTED,
    val progressFraction: Float = 0f,
    val currentBlock: Int = 0,
    val totalBlocks: Int = 0,
    val elapsedMs: Long = 0L,
    val remainingMs: Long? = null,
    /** What is being flashed, while flashing. */
    val installing: String? = null,
    /** What happens before and after the transfer itself, when there is no progress to show. */
    val busyMessage: String? = null,
    val deviceKnownId: String? = null,
    val miToken: String? = null,
    val miBindKey: String? = null,
    val errorMessage: String? = null,
    /** Whether the signed stock firmware was installed shows only on the sensor's screen. */
    val askBlankScreen: Boolean = false
) {
    enum class Step { NOT_STARTED, ACTIVATING, ACTIVATED, FLASHING, FLASHED, STOCK_FLASHED, FAILED }
}

/** [pageToOpen] is Xiaomi's sign-in page, until it has been opened. */
data class CloudSignInState(val progress: String? = null, val pageToOpen: String? = null, val error: String? = null)

class ActivateFlashViewModel(
    private val mac: String,
    private val deviceRepository: DeviceRepository,
    private val firmwareResolver: FirmwareSourceResolver,
    private val gattClient: BleGattClient,
    private val keyStore: MiKeyStore
) : ViewModel() {

    /** The connection that is logged in; stock firmware forgets the login when it drops. */
    private var loggedInGatt: BluetoothGatt? = null

    private val _uiState = MutableStateFlow(FlashUiState())
    val uiState: StateFlow<FlashUiState> = _uiState.asStateFlow()

    private val _deviceInfo = MutableStateFlow<DeviceInfo?>(null)
    val deviceInfo: StateFlow<DeviceInfo?> = _deviceInfo.asStateFlow()

    private val _flashedFirmwareLabel = MutableStateFlow<String?>(null)
    val flashedFirmwareLabel: StateFlow<String?> = _flashedFirmwareLabel.asStateFlow()

    // Remembered info is good enough to show, not to decide which image is safe to flash.
    private var infoIsLive = false

    private val idleRelease = IdleRelease(viewModelScope) {
        gattClient.exclusive { gattClient.disconnect() } // after a read that is still running
    }

    /** The app or this screen became visible: connects, unless the connection is still there. */
    fun onShown() {
        if (idleRelease.onShown() && !isBusy(_uiState.value)) loadDeviceInfo()
    }

    /** Disconnects as soon as nothing is running, neither here nor in the settings. */
    fun onHidden(settingsBusy: Flow<Boolean>) =
        idleRelease.onHidden(combine(uiState, settingsBusy) { state, settings -> settings || isBusy(state) })

    private fun isBusy(state: FlashUiState) =
        state.step == FlashUiState.Step.FLASHING || state.step == FlashUiState.Step.ACTIVATING

    override fun onCleared() = gattClient.disconnect()

    fun loadDeviceInfo() {
        viewModelScope.launch { readDeviceInfo() }
    }

    private suspend fun readDeviceInfo() {
        try {
            val info = gattClient.exclusive { gattClient.retryWhenDropped { DeviceInfoClient.read(gattClient) } }
            if (!info.isComplete && _deviceInfo.value != null) return // keep what was remembered
            _deviceInfo.value = info
            infoIsLive = info.isComplete
            deviceRepository.saveDeviceInfo(mac, info)
            // Earlier app versions reported unverified flashes as successful.
            if (info.running != RunningFirmware.PVVX && _flashedFirmwareLabel.value?.startsWith("pvvx") == true) {
                deviceRepository.updateFlashedFirmwareLabel(mac, null)
                _flashedFirmwareLabel.value = null
            }
            updateStepFor(info)
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            ActivityLog.add("Could not read device info: ${e.message}") // the remembered info stays visible
        }
    }

    private fun showBusy(message: String) {
        _uiState.value = _uiState.value.copy(busyMessage = message)
    }

    fun answerBlankScreen(blank: Boolean) {
        if (blank) confirmSignedStockInstalled()
        else _uiState.value = _uiState.value.copy(
            askBlankScreen = false, errorMessage = "Stock ${FirmwareCatalog.SIGNED_STOCK_VERSION} was probably not installed. Flash it again."
        )
    }

    /** Also for a sensor that already got the signed stock firmware from the web tools. */
    fun confirmSignedStockInstalled() {
        _uiState.value = _uiState.value.copy(askBlankScreen = false, errorMessage = null)
        viewModelScope.launch {
            deviceRepository.updateFlashedFirmwareLabel(mac, FirmwareCatalog.SIGNED_STOCK_VERSION)
            _flashedFirmwareLabel.value = FirmwareCatalog.SIGNED_STOCK_VERSION
        }
    }

    /** What the sensor really runs wins over what was remembered, e.g. after using the web flasher. */
    private fun updateStepFor(info: DeviceInfo) {
        val step = _uiState.value.step
        if (step == FlashUiState.Step.ACTIVATING || step == FlashUiState.Step.FLASHING) return
        val actual = when {
            info.running != RunningFirmware.STOCK -> FlashUiState.Step.FLASHED
            keyStore.load() != null -> FlashUiState.Step.ACTIVATED
            else -> FlashUiState.Step.NOT_STARTED
        }
        _uiState.value = _uiState.value.copy(step = actual)
    }

    private fun showKeys(keys: MiKeys) {
        _uiState.value = _uiState.value.copy(deviceKnownId = keys.deviceKnownId, miToken = keys.token, miBindKey = keys.bindKey)
    }

    init {
        keyStore.load()?.let { showKeys(it) }
        viewModelScope.launch {
            val initialStep = when (deviceRepository.getState(mac)) {
                // DeviceState.Flashing deliberately maps back to ACTIVATED, not FLASHING: it only
                // means "a flash was in progress last time the app saw this device" - if that
                // attempt was interrupted (app killed, connection dropped), there's no coroutine
                // left running to ever finish it. Landing on ACTIVATED re-shows the flash buttons
                // so the user can just retry, instead of the screen dead-ending on a permanent
                // empty progress bar.
                is DeviceState.Activated, is DeviceState.Flashing -> FlashUiState.Step.ACTIVATED
                is DeviceState.Flashed, is DeviceState.AlreadyCustom -> FlashUiState.Step.FLASHED
                else -> FlashUiState.Step.NOT_STARTED
            }
            _uiState.value = _uiState.value.copy(step = initialStep, progressFraction = if (initialStep == FlashUiState.Step.FLASHED) 1f else 0f)
            _flashedFirmwareLabel.value = deviceRepository.getFlashedFirmwareLabel(mac)
            val remembered = deviceRepository.getDeviceInfo(mac)
            if (remembered != null && _deviceInfo.value == null) {
                _deviceInfo.value = remembered
                updateStepFor(remembered)
            }
        }
    }

    /** Shows the activation options again, e.g. when the sensor was re-registered and the keys changed. */
    fun restartActivation() {
        _uiState.value = _uiState.value.copy(step = FlashUiState.Step.NOT_STARTED, errorMessage = null)
    }

    fun login(tokenInput: String) {
        val token = tokenInput.filterNot { it.isWhitespace() }.lowercase()
        val problem = when {
            token.any { it !in "0123456789abcdef" } -> "The Mi Token only contains 0-9 and a-f"
            token.length == 32 -> "This looks like the Bind Key. The Mi Token has 24 characters"
            token.length != 24 -> "The Mi Token has 24 characters, this has ${token.length}"
            else -> null
        }
        if (problem != null) {
            _uiState.value = _uiState.value.copy(errorMessage = problem)
            return
        }
        loginWithAny(listOf(token))
    }

    private val _cloudSignIn = MutableStateFlow(CloudSignInState())
    val cloudSignIn: StateFlow<CloudSignInState> = _cloudSignIn.asStateFlow()
    private var cloudJob: Job? = null

    /** Lets the user sign in on Xiaomi's page, looks up this sensor's token and logs in to the sensor with it. */
    fun signInAtXiaomi() {
        if (cloudJob?.isActive == true) return
        cloudJob = viewModelScope.launch {
            _cloudSignIn.value = CloudSignInState(progress = "Contacting Xiaomi…")
            try {
                val client = MiCloudClient()
                val signIn = client.startSignIn()
                _cloudSignIn.value = CloudSignInState("Sign in in your browser. Return here when it shows your Xiaomi account.", signIn.pageUrl)
                val session = client.awaitSignIn(signIn)
                _cloudSignIn.value = CloudSignInState(progress = "Signed in. Looking for this sensor…")
                val (devices, failedRegions) = client.listDevices(session)
                val tokens = devices.filter { it.mac == mac.uppercase() && it.token.length == 24 }.map { it.token }.distinct()
                check(tokens.isNotEmpty()) {
                    "this sensor is not in your Xiaomi account (${devices.size} devices found). " +
                        if (failedRegions.isEmpty()) "Add it in Mi Home first"
                        else "Not every region answered (${failedRegions.joinToString()}), try again first"
                }
                ActivityLog.add("Mi Token found in the Xiaomi account")
                _cloudSignIn.value = CloudSignInState()
                loginWithAny(tokens)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ActivityLog.add("Xiaomi sign-in failed: ${e.message}")
                _cloudSignIn.value = CloudSignInState(error = "Failed: ${e.message}")
            }
        }
    }

    fun onSignInPageOpened() {
        _cloudSignIn.value = _cloudSignIn.value.copy(pageToOpen = null)
    }

    fun cancelSignIn() {
        cloudJob?.cancel()
        _cloudSignIn.value = CloudSignInState()
    }

    /** The cloud can know several tokens for one sensor (one per region); only the latest registration works. */
    private fun loginWithAny(tokens: List<String>) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(step = FlashUiState.Step.ACTIVATING, errorMessage = null)
            ActivityLog.add("Mi Home login started")
            try {
                var token = tokens.first()
                for ((index, candidate) in tokens.withIndex()) {
                    token = candidate
                    try {
                        gattClient.exclusive { withTimeout(60_000) { loginOnce(candidate) } }
                        break
                    } catch (e: Exception) {
                        if (e is CancellationException && e !is TimeoutCancellationException) throw e
                        if (index == tokens.lastIndex) throw e
                        gattClient.disconnect()
                        delay(2_000)
                    }
                }
                val keys = keyStore.load()?.takeIf { it.token == token } ?: MiKeys(token)
                keyStore.save(keys)
                showKeys(keys)
                deviceRepository.updateState(mac, DeviceState.Activated)
                ActivityLog.add("Mi Home login succeeded")
                _uiState.value = _uiState.value.copy(step = FlashUiState.Step.ACTIVATED)
            } catch (e: Exception) {
                ActivityLog.add("Mi Home login failed: ${e.message}")
                _uiState.value = _uiState.value.copy(step = FlashUiState.Step.NOT_STARTED, errorMessage = "Login failed: ${e.message}")
            }
        }
    }

    private suspend fun loginOnce(token: String) {
        val gatt = gattClient.connectIfNeeded()
        if (gatt === loggedInGatt) return
        XiaomiAuthClient.login(gattClient, token.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        loggedInGatt = gatt
    }

    fun activate() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(step = FlashUiState.Step.ACTIVATING, errorMessage = null)
            ActivityLog.add("Activation started")
            try {
                // Confirmed on real hardware: without this real register+login handshake, the OTA
                // characteristic still accepts every write and the transfer "completes" with a
                // valid CRC, but the bootloader silently never swaps to the new firmware - the
                // device was never actually unlocked. See XiaomiAuthClient's kdoc.
                val result = gattClient.exclusive {
                    withTimeout(60_000) { XiaomiAuthClient.activate(gattClient) }.also { loggedInGatt = gattClient.connectIfNeeded() }
                }
                deviceRepository.updateState(mac, DeviceState.Activated)
                ActivityLog.add("Activation succeeded")
                val keys = with(XiaomiAuthClient) { MiKeys(result.token.toHex(), result.deviceKnownId.toHex(), result.bindKey.toHex()) }
                keyStore.save(keys)
                showKeys(keys)
                _uiState.value = _uiState.value.copy(step = FlashUiState.Step.ACTIVATED)
            } catch (e: Exception) {
                ActivityLog.add("Activation failed: ${e.message}")
                _uiState.value = _uiState.value.copy(step = FlashUiState.Step.NOT_STARTED, errorMessage = "Activation failed: ${e.message}")
            }
        }
    }

    fun flash(source: FirmwareSource, kind: FirmwareKind, firmwareLabel: String? = null) {
        viewModelScope.launch {
            val stepBefore = _uiState.value.step
            val battery = deviceRepository.getBatteryPct(mac)
            if (battery != null && battery <= FirmwareFlasher.MIN_BATTERY_PCT) {
                _uiState.value = _uiState.value.copy(errorMessage = "Battery is at $battery%, flashing needs more than ${FirmwareFlasher.MIN_BATTERY_PCT}%")
                return@launch
            }
            _uiState.value = _uiState.value.copy(
                step = FlashUiState.Step.FLASHING, progressFraction = 0f, currentBlock = 0, totalBlocks = 0,
                elapsedMs = 0L, remainingMs = null, errorMessage = null, busyMessage = "Preparing…", askBlankScreen = false,
                installing = when {
                    firmwareLabel == null -> "your own .bin file"
                    kind == FirmwareKind.ORIGINAL -> "stock firmware $firmwareLabel"
                    else -> firmwareLabel
                }
            )
            ActivityLog.add("Flash started (${kind.name.lowercase()})")

            var firmwareBytes = try {
                firmwareResolver.resolve(source)
            } catch (e: Exception) {
                ActivityLog.add("Firmware download/read failed: ${e.message}")
                _uiState.value = _uiState.value.copy(step = stepBefore, errorMessage = "Could not load firmware: ${e.message}")
                return@launch
            }
            val imageValidation = FirmwareImage.validate(firmwareBytes)
            if (imageValidation is FirmwareImage.Result.Invalid) {
                ActivityLog.add("Invalid firmware image: ${imageValidation.reason}")
                _uiState.value = _uiState.value.copy(step = stepBefore, errorMessage = "Invalid firmware image: ${imageValidation.reason}")
                return@launch
            }

            val info = try {
                val current = _deviceInfo.value?.takeIf { infoIsLive }
                    ?: gattClient.exclusive { gattClient.retryWhenDropped { DeviceInfoClient.read(gattClient) } }.also { _deviceInfo.value = it }
                FlashRules.refusal(current, kind, source, _flashedFirmwareLabel.value)?.let { error(it) }
                firmwareBytes = FlashRules.prepareImage(
                    current, firmwareBytes, (imageValidation as FirmwareImage.Result.Valid).headerSize
                ) { firmwareResolver.resolve(FirmwareCatalog.stockSignature) }
                current
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                ActivityLog.add("Flash not started: ${e.message}")
                _uiState.value = _uiState.value.copy(step = stepBefore, errorMessage = "Not flashed: ${e.message}")
                return@launch
            }

            val previousState = deviceRepository.getState(mac)
            deviceRepository.updateState(mac, DeviceState.Flashing)
            try {
                flasher.send(firmwareBytes)

                ActivityLog.add("Transfer complete, checking which firmware is running")
                val after = flasher.readResult()
                FlashRules.resultProblem(kind, firmwareLabel, info, after)?.let { error(it) }

                val custom = kind == FirmwareKind.CUSTOM
                val unsure = FlashRules.onlyUserCanTell(kind, info, after)
                if (!unsure) {
                    deviceRepository.updateFlashedFirmwareLabel(mac, firmwareLabel)
                    _flashedFirmwareLabel.value = firmwareLabel
                }
                ActivityLog.add("Flash finished: sensor runs ${after.running} ${after.softwareRevision ?: after.firmwareRevision ?: ""}")
                deviceRepository.updateState(mac, if (custom) DeviceState.Flashed else DeviceState.Identified(original = true))
                deviceRepository.saveDeviceInfo(mac, after)
                _deviceInfo.value = after
                infoIsLive = true
                _uiState.value = _uiState.value.copy(
                    step = if (custom) FlashUiState.Step.FLASHED else FlashUiState.Step.STOCK_FLASHED, progressFraction = 1f,
                    askBlankScreen = unsure && FirmwareCatalog.needsSignedStockFirst(after, _flashedFirmwareLabel.value)
                )
                updateStepFor(after)
            } catch (e: Exception) {
                // The new firmware may be running after all: nothing that was known can be trusted.
                infoIsLive = false
                withContext(NonCancellable) {
                    previousState?.let { deviceRepository.updateState(mac, it) }
                    deviceRepository.invalidateDeviceInfo(mac)
                }
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                ActivityLog.add("Flash failed: ${e.message}")
                _uiState.value = _uiState.value.copy(step = stepBefore, errorMessage = "Flashing failed: ${e.message}")
                readDeviceInfo()
            }
        }
    }

    private val flasher = FirmwareFlasher(
        gattClient,
        log = { ActivityLog.add(it) },
        onBusy = { showBusy(it) },
        onProgress = {
            _uiState.value = _uiState.value.copy(
                progressFraction = it.done / it.total.toFloat(), busyMessage = null,
                currentBlock = it.done, totalBlocks = it.total, elapsedMs = it.elapsedMs, remainingMs = it.remainingMs
            )
        },
        prepare = { gatt ->
            if (RunningFirmware.detect(gatt) == RunningFirmware.STOCK) {
                loginOnce(keyStore.load()?.token ?: throw XiaomiAuthClient.ActivationFailedException("activate the sensor first"))
            }
        }
    )

    companion object {
        fun factory(mac: String, deviceRepository: DeviceRepository, firmwareResolver: FirmwareSourceResolver, gattClient: BleGattClient, keyStore: MiKeyStore) =
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    ActivateFlashViewModel(mac, deviceRepository, firmwareResolver, gattClient, keyStore) as T
            }
    }
}
