package com.atcmanager.app.ui.scan

import kotlinx.coroutines.flow.update
import com.atcmanager.app.settings.AppOptions
import com.atcmanager.app.settings.AppSettings
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.atcmanager.app.ble.BleGattClient
import com.atcmanager.app.ble.ScannerService
import com.atcmanager.app.ota.DeviceInfoClient
import com.atcmanager.app.registry.DeviceEntity
import com.atcmanager.app.registry.DeviceRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class ScanViewModel(
    private val repository: DeviceRepository,
    private val scanner: ScannerService,
    private val bluetoothManager: BluetoothManager,
    private val appOptions: StateFlow<AppOptions>,
    private val gattClientFor: (mac: String) -> BleGattClient
) : ViewModel() {

    private var scanJob: Job? = null
    private var infoJob: Job? = null
    private var infoClient: BleGattClient? = null
    private val nextInfoAttempt = mutableMapOf<String, Long>()
    private val now = MutableStateFlow(System.currentTimeMillis())

    // Not every BLE advertising packet from a given device carries its local name - readings
    // (temperature/humidity via service data) and the name often arrive in separate, alternating
    // packets. Requiring the name on every single event would drop most readings from an
    // already-allowed device, so a MAC is remembered here permanently once its name matches.
    private val allowedMacs = mutableSetOf<String>()

    val devices: StateFlow<List<DeviceEntity>> =
        combine(repository.observeAll(), now, appOptions) { list, nowMs, app ->
            list.filter { nowMs - it.lastSeenEpochMs <= app.listedSeconds * 1_000L }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // MACs the Android BLE stack currently reports as GATT-connected (by any app, including a
    // flash/settings screen of ours) - polled rather than pushed since there's no callback for
    // "some other connection's state changed" at this level.
    private val _connectedMacs = MutableStateFlow<Set<String>>(emptySet())
    val connectedMacs: StateFlow<Set<String>> = _connectedMacs.asStateFlow()

    /** Averaged a little: a single packet can be 10 dB off. */
    private val _signals = MutableStateFlow<Map<String, Int>>(emptyMap())
    val signals: StateFlow<Map<String, Int>> = _signals.asStateFlow()

    private val _bluetoothOn = MutableStateFlow(scanner.isOn)
    val bluetoothOn: StateFlow<Boolean> = _bluetoothOn.asStateFlow()

    init {
        viewModelScope.launch {
            while (isActive) {
                _bluetoothOn.value = scanner.isOn
                delay(3_000)
                now.value = System.currentTimeMillis()
                _connectedMacs.value = connectedMacsNow()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectedMacsNow(): Set<String> =
        bluetoothManager.getConnectedDevices(BluetoothProfile.GATT).mapTo(mutableSetOf()) { it.address }

    fun startScanning() {
        startReadingInfo()
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            // A sensor that was opened in this app stays allowed when it gets another name.
            repository.observeAll().first().filter { it.firmwareVersion != null }.mapTo(allowedMacs) { it.mac }
            scanner.scan()
                .collect { event ->
                    val name = event.bleName
                    if (name != null && ALLOWED_NAME_PREFIXES.any { name.startsWith(it, ignoreCase = true) }) {
                        allowedMacs += event.mac
                    }
                    if (event.mac !in allowedMacs) return@collect
                    _signals.update { it + (event.mac to ((it[event.mac] ?: event.signalDbm) * 3 + event.signalDbm) / 4) }
                    repository.upsertFromReading(event.mac, event.reading, event.bleName)
                }
        }
    }

    /** Reads the firmware and hardware version of sensors that are new or changed, one at a time. */
    private fun startReadingInfo() {
        if (infoJob?.isActive == true) return
        infoJob = viewModelScope.launch {
            while (isActive) {
                val nowMs = System.currentTimeMillis()
                val next = repository.observeAll().first()
                    .filter { nowMs - it.lastSeenEpochMs <= RECENTLY_HEARD_MS && it.mac in allowedMacs }
                    .filter { DeviceRepository.needsInfoRead(it, nowMs) && nowMs >= (nextInfoAttempt[it.mac] ?: 0) }
                    .minByOrNull { it.infoReadEpochMs ?: 0 }
                if (next != null) {
                    nextInfoAttempt[next.mac] = nowMs + if (readInfo(next.mac)) INFO_PAUSE_MS else INFO_RETRY_MS
                }
                delay(if (next == null) 2_000 else 300)
            }
        }
    }

    private suspend fun readInfo(mac: String): Boolean {
        val client = gattClientFor(mac)
        infoClient = client
        return try {
            val info = withTimeout(20_000) { DeviceInfoClient.read(client) }
            repository.saveDeviceInfo(mac, info)
            info.isComplete
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive() // the list was left: stop altogether
            false
        } finally {
            client.disconnect()
        }
    }

    fun stopScanning() {
        infoJob?.cancel()
        infoJob = null
        // Right away, so the sensor that is being opened isn't kept waiting.
        infoClient?.disconnect()
        infoClient = null
        scanJob?.cancel()
        scanJob = null
    }

    fun restartScanning() {
        scanJob?.cancel()
        scanJob = null
        startScanning()
    }

    companion object {
        private const val RECENTLY_HEARD_MS = 10_000L
        private const val INFO_RETRY_MS = 60_000L
        private const val INFO_PAUSE_MS = 5 * 60_000L // never read the same sensor over and over

        /** Only these BLE advertised-name prefixes are recognized as our devices; everything else is ignored. */
        private val ALLOWED_NAME_PREFIXES = listOf("LYWSD03", "ATC")

        fun factory(context: Context, repository: DeviceRepository, bluetoothManager: BluetoothManager) =
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    ScanViewModel(repository, ScannerService(bluetoothManager.adapter), bluetoothManager, AppSettings.get(context).options) { mac ->
                        BleGattClient(context.applicationContext, bluetoothManager.adapter.getRemoteDevice(mac), quiet = true)
                    } as T
            }
    }
}
