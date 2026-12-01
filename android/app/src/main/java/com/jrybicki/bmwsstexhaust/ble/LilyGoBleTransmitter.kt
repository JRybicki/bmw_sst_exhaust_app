package com.jrybicki.bmwsstexhaust.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import com.jrybicki.bmwsstexhaust.model.BackendType
import com.jrybicki.bmwsstexhaust.model.ConnectionState
import com.jrybicki.bmwsstexhaust.model.ScannedDevice
import com.jrybicki.bmwsstexhaust.model.ValveMode
import com.jrybicki.bmwsstexhaust.prefs.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * BLE GATT client for the LilyGO LoRa32 V2.1 433 MHz (SX1278) ESP32 bridge.
 *
 * Uses a lightweight 1-byte command characteristic defined in docs/ble_protocol.md:
 *  - 0x01 = Open (A / 0xBFC058)
 *  - 0x02 = Closed (B / 0xBFC054)
 *  - 0x03 = Stock (C / 0xBFC052)
 *  - 0x04 = Freestyle (D / 0xBFC051)
 */
@SuppressLint("MissingPermission")
class LilyGoBleTransmitter(
    private val context: Context,
    private val settings: AppSettings,
    private val onModeReported: (ValveMode) -> Unit,
    private val onLog: (String) -> Unit
) : ExhaustTransmitter {

    override val backendType: BackendType = BackendType.LILYGO_ESP32

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<ScannedDevice>>(emptyList())
    override val discoveredDevices: StateFlow<List<ScannedDevice>> = _discoveredDevices.asStateFlow()

    private val txMutex = Mutex()
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var cmdChar: BluetoothGattCharacteristic? = null
    @Volatile private var connectedName: String = DEFAULT_DEVICE_NAME
    @Volatile private var connectedAddress: String = ""
    @Volatile private var pendingWriteAck: CompletableDeferred<Int>? = null
    @Volatile private var activeScanCallback: ScanCallback? = null
    private var scanStopJob: Job? = null

    override suspend fun connect(deviceAddress: String?, autoConnect: Boolean) {
        if (!BlePermissions.hasAllPermissions(context)) {
            _connectionState.value = ConnectionState.Error("Bluetooth permissions not granted")
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = ConnectionState.Error("Bluetooth is turned off")
            return
        }

        if (!deviceAddress.isNullOrBlank()) {
            val dev = runCatching { adapter.getRemoteDevice(deviceAddress) }.getOrNull()
            if (dev != null) {
                connectToDevice(dev, autoConnect)
                return
            }
        }

        _connectionState.value = ConnectionState.Scanning
        onLog("LilyGO: scanning for $DEFAULT_DEVICE_NAME ($SERVICE_UUID)...")
        val found = scanForFirstLilyGo(timeoutMs = 8_000L)
        if (found != null) {
            connectToDevice(found, autoConnect = false)
        } else {
            _connectionState.value = ConnectionState.Error(
                "LilyGO board not found. Make sure it is powered on."
            )
            onLog("LilyGO: scan timed out")
        }
    }

    private fun connectToDevice(device: BluetoothDevice, autoConnect: Boolean) {
        stopScan()
        disconnectInternal(updateState = false)
        connectedName = device.name?.takeIf { it.isNotBlank() } ?: DEFAULT_DEVICE_NAME
        connectedAddress = device.address
        _connectionState.value = ConnectionState.Connecting(connectedName)
        onLog("LilyGO: connecting to $connectedName ($connectedAddress), autoConnect=$autoConnect")
        gatt = device.connectGatt(context, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    override fun startScan(durationMs: Long) {
        if (!BlePermissions.hasAllPermissions(context)) return
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        stopScan()

        val foundMap = LinkedHashMap<String, ScannedDevice>()
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val name = result.scanRecord?.deviceName ?: dev.name ?: DEFAULT_DEVICE_NAME
                foundMap[dev.address] = ScannedDevice(
                    name = name,
                    address = dev.address,
                    rssi = result.rssi,
                    isBonded = dev.bondState == BluetoothDevice.BOND_BONDED
                )
                _discoveredDevices.value = foundMap.values.toList()
            }
        }
        activeScanCallback = cb
        scanner.startScan(
            listOf(filter),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            cb
        )
        scanStopJob = scope.launch {
            delay(durationMs)
            stopScan()
        }
    }

    override fun stopScan() {
        scanStopJob?.cancel()
        scanStopJob = null
        activeScanCallback?.let { cb ->
            runCatching { bluetoothAdapter?.bluetoothLeScanner?.stopScan(cb) }
        }
        activeScanCallback = null
    }

    private suspend fun scanForFirstLilyGo(timeoutMs: Long): BluetoothDevice? {
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return null
        val found = CompletableDeferred<BluetoothDevice?>()
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!found.isCompleted) found.complete(result.device)
            }

            override fun onScanFailed(errorCode: Int) {
                if (!found.isCompleted) found.complete(null)
            }
        }
        scanner.startScan(
            listOf(filter),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            cb
        )
        return try {
            withTimeoutOrNull(timeoutMs) { found.await() }
        } finally {
            runCatching { scanner.stopScan(cb) }
        }
    }

    override suspend fun sendMode(mode: ValveMode): Result<Unit> = txMutex.withLock {
        val activeGatt = gatt
        val targetChar = cmdChar
        if (!_connectionState.value.isConnected || activeGatt == null || targetChar == null) {
            return Result.failure(IllegalStateException("LilyGO board is not connected"))
        }

        _connectionState.value = ConnectionState.Transmitting(connectedName, mode)
        onLog("LilyGO: writing 0x%02X (%s)".format(mode.commandByte, mode.title))

        return try {
            val ack = CompletableDeferred<Int>()
            pendingWriteAck = ack
            val payload = byteArrayOf(mode.commandByte)
            val started = writeCharacteristicCompat(
                activeGatt,
                targetChar,
                payload,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            )
            if (!started) {
                pendingWriteAck = null
                throw IllegalStateException("Failed to start GATT write")
            }
            val status = withTimeout(3_000L) { ack.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                throw IllegalStateException("GATT write error ($status)")
            }
            onLog("LilyGO: ${mode.title} command acknowledged")
            Result.success(Unit)
        } catch (t: Throwable) {
            onLog("LilyGO: sendMode(${mode.title}) failed: ${t.message}")
            Result.failure(t)
        } finally {
            if (_connectionState.value is ConnectionState.Transmitting) {
                _connectionState.value = ConnectionState.Ready(connectedName, connectedAddress)
            }
        }
    }

    override fun disconnect() {
        stopScan()
        disconnectInternal(updateState = true)
    }

    private fun disconnectInternal(updateState: Boolean) {
        val oldGatt = gatt
        gatt = null
        cmdChar = null
        pendingWriteAck?.let { if (!it.isCompleted) it.completeExceptionally(IllegalStateException("Disconnected")) }
        pendingWriteAck = null
        runCatching {
            oldGatt?.disconnect()
            oldGatt?.close()
        }
        if (updateState) {
            _connectionState.value = ConnectionState.Disconnected
            onLog("LilyGO: disconnected")
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    onLog("LilyGO: GATT connected; discovering services...")
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    disconnectInternal(updateState = true)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = ConnectionState.Error("Service discovery failed ($status)")
                return
            }
            val service = gatt.getService(SERVICE_UUID)
            val foundCmd = service?.getCharacteristic(CHAR_COMMAND_UUID)
            if (service == null || foundCmd == null) {
                _connectionState.value = ConnectionState.Error("SST Exhaust BLE service not found")
                return
            }
            cmdChar = foundCmd

            // Subscribe to optional status notifications
            service.getCharacteristic(CHAR_STATUS_UUID)?.let { statusChar ->
                gatt.setCharacteristicNotification(statusChar, true)
                statusChar.getDescriptor(CCCD_UUID)?.let { cccd ->
                    writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                }
            }

            settings.setSavedDevice(BackendType.LILYGO_ESP32, connectedAddress, connectedName)
            _connectionState.value = ConnectionState.Ready(connectedName, connectedAddress)
            onLog("LilyGO: READY ($connectedName)")
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            pendingWriteAck?.let { if (!it.isCompleted) it.complete(status) }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == CHAR_STATUS_UUID && value.isNotEmpty()) {
                ValveMode.fromCommandByte(value[0])?.let(onModeReported)
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            if (characteristic.uuid == CHAR_STATUS_UUID && value.isNotEmpty()) {
                ValveMode.fromCommandByte(value[0])?.let(onModeReported)
            }
        }
    }

    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray,
        writeType: Int
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, data, writeType) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.writeType = writeType
            @Suppress("DEPRECATION")
            characteristic.value = data
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    companion object {
        const val DEFAULT_DEVICE_NAME = "BMW-SST-Exhaust"
        val SERVICE_UUID: UUID = UUID.fromString("6e400001-b5a3-4f93-a0e9-535354455848")
        val CHAR_COMMAND_UUID: UUID = UUID.fromString("6e400002-b5a3-4f93-a0e9-535354455848")
        val CHAR_STATUS_UUID: UUID = UUID.fromString("6e400003-b5a3-4f93-a0e9-535354455848")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
