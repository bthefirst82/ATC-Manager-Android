package com.atcmanager.app.ble

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.atcmanager.app.log.ActivityLog
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Connecting failed several times in a row. */
class NotReachableException(cause: Exception) : IllegalStateException("the sensor is not reachable (${cause.message})", cause)

/** [quiet]: background work stays out of the Log tab, which is about the opened sensor. */
class BleGattClient(private val context: Context, private val device: BluetoothDevice, private val quiet: Boolean = false) {
    private var gatt: BluetoothGatt? = null
    @Volatile private var ready = false // connected and services discovered

    // Android delivers every GATT callback to the single BluetoothGattCallback passed to
    // connectGatt() - there is no way to register a second callback later. All characteristic
    // change notifications are fanned out through this shared flow instead.
    private val characteristicChanges = MutableSharedFlow<Pair<UUID, ByteArray>>(extraBufferCapacity = 256)

    private fun log(message: String) {
        if (!quiet) ActivityLog.add(message)
    }

    // The Android BLE stack only allows one writeCharacteristic()/writeDescriptor() in flight at
    // a time per connection - a second call before its own callback fires for the first is
    // rejected ("prior command is not finished"), confirmed on real hardware during OTA. write()
    // and notifications() below park their continuation here and only resume once the relevant
    // callback actually fires.
    private var pendingWrite: CancellableContinuation<Unit>? = null
    private var pendingDescriptorWrite: CancellableContinuation<Unit>? = null
    private var pendingRead: CancellableContinuation<ByteArray>? = null
    private var pendingReadUuid: UUID? = null
    private var pendingConnect: CancellableContinuation<BluetoothGatt>? = null
    private var timesReleased = 0

    @SuppressLint("MissingPermission")
    suspend fun connect(): BluetoothGatt = suspendCancellableCoroutine { cont ->
        // Close any previous connection first - connect() may be called again to reconnect
        // after the device drops the link (e.g. post-activation restart into OTA mode).
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
        ready = false
        pendingWrite = null
        pendingDescriptorWrite = null
        pendingRead = null

        pendingConnect = cont

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                Log.d(TAG, "onConnectionStateChange status=$status newState=$newState")
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        // Confirmed on real hardware: Android caches a device's GATT service table
                        // across reconnects by MAC address and does not notice when the peripheral's
                        // actual database changes (e.g. after flashing new firmware) - a device
                        // reconnected right after flashing kept returning the OLD (stock firmware)
                        // service list, missing the settings service the new firmware exposes.
                        // refresh() (hidden API, no public equivalent) forces Android to discard that
                        // cache so discoverServices() below actually re-reads the device.
                        refreshServiceCache(g)
                        // Confirmed on real hardware: right after a post-activation reboot into
                        // OTA mode, the device isn't ready to answer a service discovery request
                        // the instant the ACL connects - calling discoverServices() immediately
                        // silently does nothing and the link just times out ~5s later. A short
                        // delay before the first attempt, plus a retry if the call itself reports
                        // failure to even start, works around this.
                        Handler(Looper.getMainLooper()).postDelayed({
                            if (!g.discoverServices()) {
                                Handler(Looper.getMainLooper()).postDelayed({ g.discoverServices() }, 500)
                            }
                        }, 400)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        ready = false
                        log("Disconnected (status=$status)")
                        pendingWrite?.let { if (it.isActive) it.resumeWithException(IllegalStateException("Disconnected mid-write")) }
                        pendingWrite = null
                        pendingDescriptorWrite?.let { if (it.isActive) it.resumeWithException(IllegalStateException("Disconnected mid-descriptor-write")) }
                        pendingDescriptorWrite = null
                        pendingRead?.let { if (it.isActive) it.resumeWithException(IllegalStateException("Disconnected mid-read")) }
                        pendingRead = null
                        if (cont.isActive) cont.resumeWithException(IllegalStateException("Disconnected before services were discovered (status=$status)"))
                    }
                }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                Log.d(TAG, "onServicesDiscovered status=$status")
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    ready = true
                    log("Connected, services discovered")
                    if (cont.isActive) cont.resume(g)
                } else if (cont.isActive) {
                    // Without its services every sensor would look like one with stock firmware.
                    cont.resumeWithException(IllegalStateException("Could not read the sensor's services (status=$status)"))
                }
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
                Log.d(TAG, "onCharacteristicChanged uuid=${ch.uuid} ${value.size} bytes")
                characteristicChanges.tryEmit(ch.uuid to value)
            }
            override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
                Log.d(TAG, "onCharacteristicWrite uuid=${ch.uuid} status=$status")
                val writeCont = pendingWrite ?: return
                pendingWrite = null
                if (!writeCont.isActive) return
                if (status == BluetoothGatt.GATT_SUCCESS) writeCont.resume(Unit)
                else {
                    log("Write failed (status=$status)")
                    writeCont.resumeWithException(IllegalStateException("Write failed, status=$status"))
                }
            }
            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                Log.d(TAG, "onDescriptorWrite uuid=${descriptor.uuid} status=$status")
                val descCont = pendingDescriptorWrite ?: return
                pendingDescriptorWrite = null
                if (!descCont.isActive) return
                if (status == BluetoothGatt.GATT_SUCCESS) descCont.resume(Unit)
                else descCont.resumeWithException(IllegalStateException("CCCD write failed, status=$status"))
            }
            // Before Android 13 only these versions without the value are called.
            @Deprecated("Deprecated in Java")
            @Suppress("DEPRECATION")
            override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCharacteristicRead(g, ch, ch.value ?: ByteArray(0), status)
            }

            @Deprecated("Deprecated in Java")
            @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onCharacteristicChanged(g, ch, ch.value ?: ByteArray(0))
            }

            override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                if (ch.uuid != pendingReadUuid) return // late answer to a read that was given up
                Log.d(TAG, "onCharacteristicRead uuid=${ch.uuid} status=$status ${value.size} bytes")
                val readCont = pendingRead ?: return
                pendingRead = null
                if (!readCont.isActive) return
                if (status == BluetoothGatt.GATT_SUCCESS) readCont.resume(value)
                else readCont.resumeWithException(IllegalStateException("Read failed, status=$status"))
            }
        }
        // Captured immediately (not just in onServicesDiscovered) so disconnect() can always
        // close this BluetoothGatt, even if the caller navigates away before the connection
        // sequence finishes - otherwise each abandoned in-flight connect() leaks a GATT client
        // registration until the app is killed.
        gatt = device.connectGatt(context, false, callback)
    }

    /** Reuses the live connection when there is one, so e.g. an activation login stays valid. */
    suspend fun connectIfNeeded(): BluetoothGatt =
        gatt?.takeIf { ready } ?: try {
            withTimeout(40_000) { retryWhenDropped { connect() } } // Android gives up after 10 s per attempt
        } catch (e: IllegalStateException) {
            throw if (e is CancellationException) e else NotReachableException(e)
        }

    /**
     * With a weak signal the connection sometimes drops right away. Only for connecting and
     * reading: [block] runs again from the start. Doesn't reconnect after [disconnect].
     */
    suspend fun <T> retryWhenDropped(block: suspend () -> T): T {
        val releasedBefore = timesReleased
        repeat(2) {
            try {
                return block()
            } catch (e: IllegalStateException) {
                if (e is CancellationException || e is NotReachableException || ready || timesReleased != releasedBefore) throw e
            }
            delay(1_000)
            check(timesReleased == releasedBefore) { "Disconnected" }
        }
        return block()
    }

    private val sessionLock = Mutex()

    /** The screen's tabs share this client: without this they'd tear down each other's connection. */
    suspend fun <T> exclusive(block: suspend () -> T): T = sessionLock.withLock { block() }

    val isReady: Boolean get() = ready

    /** Short connection interval: OTA is thousands of small writes. */
    @SuppressLint("MissingPermission")
    fun requestHighPriority() {
        gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
    }

    /**
     * Subscribes to notifications for [characteristic] and returns a Flow of its notified
     * values. `setCharacteristicNotification()` only toggles Android's local delivery filter -
     * it does NOT tell the remote device to actually start sending notifications. That requires
     * writing 0x0100 to the characteristic's Client Characteristic Configuration Descriptor
     * (CCCD, UUID 0x2902). Missing this write is a classic BLE bug: everything looks like it
     * works (no errors), but no notification ever arrives - confirmed as the root cause of OTA
     * status readbacks silently timing out on real hardware.
     */
    @SuppressLint("MissingPermission")
    suspend fun notifications(characteristic: BluetoothGattCharacteristic): Flow<ByteArray> {
        val g = gatt ?: error("connect() must complete before subscribing to notifications")
        g.setCharacteristicNotification(characteristic, true)

        val cccd = characteristic.getDescriptor(CCCD_UUID)
        Log.d(
            TAG,
            "notifications() uuid=${characteristic.uuid} properties=${characteristic.properties} " +
                "(NOTIFY=${characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0}, " +
                "INDICATE=${characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0}) cccdPresent=${cccd != null}"
        )
        if (cccd != null) {
            suspendCancellableCoroutine<Unit> { cont ->
                pendingDescriptorWrite = cont
                val enableValue = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                }
                val started = startWrite(g, cccd, enableValue)
                if (!started) {
                    pendingDescriptorWrite = null
                    cont.resumeWithException(IllegalStateException("writeDescriptor() failed to start"))
                }
            }
        }

        return characteristicChanges
            .filter { (uuid, _) -> uuid == characteristic.uuid }
            .map { (_, value) -> value }
    }

    @SuppressLint("MissingPermission")
    private fun refreshServiceCache(g: BluetoothGatt) {
        try {
            val method = g.javaClass.getMethod("refresh")
            method.invoke(g)
        } catch (e: Exception) {
            Log.w(TAG, "refresh() reflection failed, service cache may be stale: ${e.message}")
        }
    }

    // Android 13 replaced the calls that keep the value inside the characteristic itself.
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun startWrite(g: BluetoothGatt, target: BluetoothGattCharacteristic, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(target, value, target.writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            target.value = value
            g.writeCharacteristic(target)
        }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun startWrite(g: BluetoothGatt, target: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(target, value) == BluetoothStatusCodes.SUCCESS
        } else {
            target.value = value
            g.writeDescriptor(target)
        }

    @SuppressLint("MissingPermission")
    suspend fun write(characteristic: BluetoothGattCharacteristic, value: ByteArray): Unit =
        suspendCancellableCoroutine { cont ->
            val g = gatt ?: error("connect() must complete before writing")
            pendingWrite = cont
            val started = startWrite(g, characteristic, value)
            if (!started) {
                pendingWrite = null
                cont.resumeWithException(IllegalStateException("writeCharacteristic() failed to start"))
            }
        }

    // Some Telink OTA status readbacks are only available via an explicit read of the
    // characteristic, not a pushed notification - confirmed on real hardware: the CCCD write for
    // this characteristic succeeds, but no onCharacteristicChanged callback ever fires.
    @SuppressLint("MissingPermission")
    suspend fun read(characteristic: BluetoothGattCharacteristic): ByteArray = suspendCancellableCoroutine { cont ->
        val g = gatt ?: error("connect() must complete before reading")
        pendingRead = cont
        pendingReadUuid = characteristic.uuid
        Log.d(TAG, "read() starting uuid=${characteristic.uuid} properties=${characteristic.properties}")
        val started = g.readCharacteristic(characteristic)
        Log.d(TAG, "read() readCharacteristic() started=$started")
        if (!started) {
            pendingRead = null
            cont.resumeWithException(IllegalStateException("readCharacteristic() failed to start"))
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        ready = false
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        // No callbacks follow after close(): whoever still waits has to hear it here.
        val waiting = listOf<CancellableContinuation<*>?>(pendingConnect, pendingWrite, pendingDescriptorWrite, pendingRead)
        timesReleased++
        pendingConnect = null
        pendingWrite = null
        pendingDescriptorWrite = null
        pendingRead = null
        waiting.forEach { if (it?.isActive == true) it.resumeWithException(IllegalStateException("Disconnected")) }
    }

    companion object {
        private const val TAG = "BleGattClient"
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
