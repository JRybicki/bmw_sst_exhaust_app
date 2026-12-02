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
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import com.jrybicki.bmwsstexhaust.model.BackendType
import com.jrybicki.bmwsstexhaust.model.ConnectionState
import com.jrybicki.bmwsstexhaust.model.ScannedDevice
import com.jrybicki.bmwsstexhaust.model.ValveMode
import com.jrybicki.bmwsstexhaust.prefs.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * BLE GATT + Protobuf RPC client for Flipper Zero.
 *
 * Verified against flipperdevices/flipperzero-firmware:
 *  - targets/f7/ble_glue/services/serial_service_uuid.inc
 *  - targets/f7/ble_glue/services/serial_service.c (TX uses INDICATE, RX uses WRITE)
 *  - applications/main/subghz/scenes/subghz_scene_rpc.c
 */
@SuppressLint("MissingPermission")
class FlipperZeroTransmitter(
    private val context: Context,
    private val settings: AppSettings,
    private val onLog: (String) -> Unit
) : ExhaustTransmitter {

    override val backendType: BackendType = BackendType.FLIPPER_ZERO

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<ScannedDevice>>(emptyList())
    override val discoveredDevices: StateFlow<List<ScannedDevice>> = _discoveredDevices.asStateFlow()

    private val streamDecoder = FlipperProtobuf.StreamDecoder()
    private val commandIdCounter = AtomicInteger(1)
    private val pendingResponses = ConcurrentHashMap<Int, CompletableDeferred<FlipperProtobuf.DecodedMain>>()
    private val appStateEvents = MutableSharedFlow<FlipperProtobuf.AppState>(extraBufferCapacity = 16)

    private val writeMutex = Mutex()
    private val txMutex = Mutex()
    private val discoveryStarted = AtomicBoolean(false)
    private val setupStarted = AtomicBoolean(false)

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var rxChar: BluetoothGattCharacteristic? = null
    @Volatile private var txChar: BluetoothGattCharacteristic? = null
    @Volatile private var currentMtu: Int = 23
    @Volatile private var connectedName: String = "Flipper Zero"
    @Volatile private var connectedAddress: String = ""

    @Volatile private var pendingWriteAck: CompletableDeferred<Int>? = null
    @Volatile private var pendingDescriptorAck: CompletableDeferred<Int>? = null
    @Volatile private var activeScanCallback: ScanCallback? = null
    private var scanStopJob: Job? = null

    override suspend fun connect(deviceAddress: String?, autoConnect: Boolean) {
        if (!BlePermissions.hasAllPermissions(context)) {
            _connectionState.value = ConnectionState.Error("Bluetooth permissions not granted")
            onLog("Flipper: missing Bluetooth permissions")
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = ConnectionState.Error("Bluetooth is turned off")
            onLog("Flipper: Bluetooth adapter unavailable or disabled")
            return
        }

        val targetDevice: BluetoothDevice? = when {
            !deviceAddress.isNullOrBlank() -> runCatching { adapter.getRemoteDevice(deviceAddress) }.getOrNull()
            else -> findBondedFlipper(adapter)
        }

        if (targetDevice != null) {
            connectToDevice(targetDevice, autoConnect)
            return
        }

        // No saved/bonded Flipper found yet — scan briefly and auto-connect to first Flipper seen
        onLog("Flipper: no saved/bonded Flipper found; scanning nearby BLE...")
        _connectionState.value = ConnectionState.Scanning
        val found = scanForFirstFlipper(timeoutMs = 8_000L)
        if (found != null) {
            connectToDevice(found, autoConnect = false)
        } else {
            _connectionState.value = ConnectionState.Error(
                "No Flipper Zero found. Pair Flipper in Android Bluetooth or turn BLE on."
            )
            onLog("Flipper: scan timed out with no Flipper found")
        }
    }

    private fun findBondedFlipper(adapter: BluetoothAdapter): BluetoothDevice? {
        val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
        return bonded.firstOrNull { dev ->
            val name = dev.name.orEmpty()
            name.startsWith("Flipper", ignoreCase = true)
        }
    }

    private fun connectToDevice(device: BluetoothDevice, autoConnect: Boolean) {
        stopScan()
        disconnectInternal(updateState = false)

        connectedName = device.name?.takeIf { it.isNotBlank() } ?: "Flipper Zero"
        connectedAddress = device.address
        discoveryStarted.set(false)
        setupStarted.set(false)
        _connectionState.value = ConnectionState.Connecting(connectedName)
        onLog("Flipper: connecting to $connectedName ($connectedAddress), autoConnect=$autoConnect")

        gatt = device.connectGatt(
            context,
            autoConnect,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE
        )
    }

    override fun startScan(durationMs: Long) {
        if (!BlePermissions.hasAllPermissions(context)) {
            onLog("Flipper: cannot scan without Bluetooth permissions")
            return
        }
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return

        stopScan()

        val foundMap = LinkedHashMap<String, ScannedDevice>()
        // Seed with bonded devices so already-paired Flippers appear instantly
        runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
            .filter { it.name.orEmpty().contains("Flipper", ignoreCase = true) }
            .forEach { dev ->
                foundMap[dev.address] = ScannedDevice(
                    name = dev.name ?: "Flipper Zero",
                    address = dev.address,
                    rssi = null,
                    isBonded = true
                )
            }
        _discoveredDevices.value = foundMap.values.toList()

        val scanner = adapter.bluetoothLeScanner ?: return
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val advName = result.scanRecord?.deviceName ?: dev.name.orEmpty()
                val hasFlipperService = result.scanRecord?.serviceUuids?.any {
                    it.uuid == SERVICE_SERIAL_UUID || it.uuid == SERVICE_FLIPPER_ADV_UUID
                } == true

                if (advName.contains("Flipper", ignoreCase = true) || hasFlipperService) {
                    val displayName = advName.ifBlank { "Flipper (${dev.address.takeLast(5)})" }
                    foundMap[dev.address] = ScannedDevice(
                        name = displayName,
                        address = dev.address,
                        rssi = result.rssi,
                        isBonded = dev.bondState == BluetoothDevice.BOND_BONDED
                    )
                    _discoveredDevices.value = foundMap.values.toList()
                }
            }

            override fun onScanFailed(errorCode: Int) {
                onLog("Flipper: BLE scan failed (code=$errorCode)")
            }
        }

        activeScanCallback = callback
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, scanSettings, callback)
        onLog("Flipper: started BLE scan (${durationMs}ms)")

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

    private suspend fun scanForFirstFlipper(timeoutMs: Long): BluetoothDevice? {
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return null
        val found = CompletableDeferred<BluetoothDevice?>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val advName = result.scanRecord?.deviceName ?: dev.name.orEmpty()
                val hasUuid = result.scanRecord?.serviceUuids?.any {
                    it.uuid == SERVICE_SERIAL_UUID || it.uuid == SERVICE_FLIPPER_ADV_UUID
                } == true
                if (advName.contains("Flipper", ignoreCase = true) || hasUuid) {
                    if (!found.isCompleted) found.complete(dev)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                if (!found.isCompleted) found.complete(null)
            }
        }
        scanner.startScan(
            null,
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
        if (!_connectionState.value.isConnected || rxChar == null || gatt == null) {
            return Result.failure(IllegalStateException("Flipper Zero is not connected"))
        }

        val snapshot = settings.snapshot.value
        val subPath = snapshot.subPathFor(mode)
        val txDurationMs = snapshot.txDurationMs.toLong()
        var startedSubGhz = false
        var buttonPressed = false

        _connectionState.value = ConnectionState.Transmitting(connectedName, mode)
        onLog("Flipper: sending ${mode.title} (${mode.buttonLetter}) -> $subPath (${txDurationMs}ms)")

        return try {
            // 1. Launch Sub-GHz app in RPC mode
            var startResp = sendRpcCommand("AppStart(Sub-GHz)") { id ->
                FlipperProtobuf.encodeAppStartRequest(id, name = "Sub-GHz", args = "RPC")
            }

            // If another app was left open on Flipper, close it once and retry
            if (startResp.status == FlipperProtobuf.CommandStatus.ERROR_APP_SYSTEM_LOCKED) {
                onLog("Flipper: app system locked; sending AppExit and retrying...")
                runCatching {
                    sendRpcCommand("AppExit(cleanup)") { id ->
                        FlipperProtobuf.encodeAppExitRequest(id)
                    }
                }
                delay(250)
                startResp = sendRpcCommand("AppStart(Sub-GHz retry)") { id ->
                    FlipperProtobuf.encodeAppStartRequest(id, name = "Sub-GHz", args = "RPC")
                }
            }

            if (startResp.status != FlipperProtobuf.CommandStatus.OK) {
                throw IllegalStateException("Could not start Sub-GHz app: ${startResp.status}")
            }
            startedSubGhz = true

            // Wait briefly for APP_STARTED state notification from Flipper firmware
            val appState = withTimeoutOrNull(1_200L) {
                appStateEvents.first { it == FlipperProtobuf.AppState.APP_STARTED }
            }
            if (appState == null) {
                // Some firmware builds enter RPC scene synchronously; give a tiny settle buffer
                delay(150)
            }

            // 2. Load the .sub file from Flipper SD card
            val loadResp = sendRpcCommand("AppLoadFile($subPath)") { id ->
                FlipperProtobuf.encodeAppLoadFileRequest(id, path = subPath)
            }
            if (loadResp.status != FlipperProtobuf.CommandStatus.OK) {
                val detail = fetchAppErrorText()
                throw IllegalStateException(
                    "Failed to load $subPath (${loadResp.status}${detail?.let { ": $it" } ?: ""})"
                )
            }

            // 3. Press virtual button to begin RF transmission
            val pressResp = sendRpcCommand("AppButtonPress") { id ->
                FlipperProtobuf.encodeAppButtonPressRequest(id)
            }
            if (pressResp.status != FlipperProtobuf.CommandStatus.OK) {
                val detail = fetchAppErrorText()
                throw IllegalStateException(
                    "TX start failed (${pressResp.status}${detail?.let { ": $it" } ?: ""})"
                )
            }
            buttonPressed = true

            // 4. Hold transmission for configured burst (default 400ms, well under 4s reconfig hold)
            delay(txDurationMs)

            // 5. Release button to stop RF transmission
            val releaseResp = sendRpcCommand("AppButtonRelease") { id ->
                FlipperProtobuf.encodeAppButtonReleaseRequest(id)
            }
            buttonPressed = false
            if (releaseResp.status != FlipperProtobuf.CommandStatus.OK) {
                onLog("Flipper: AppButtonRelease returned ${releaseResp.status}")
            }

            onLog("Flipper: ${mode.title} transmitted cleanly")
            Result.success(Unit)
        } catch (t: Throwable) {
            onLog("Flipper: sendMode(${mode.title}) failed: ${t.message}")
            Result.failure(t)
        } finally {
            withContext(NonCancellable) {
                // Safety: always release button and exit Sub-GHz cleanly so TX never hangs
                if (buttonPressed) {
                    runCatching {
                        sendRpcCommand("AppButtonRelease(finally)", timeoutMs = 2_000L) { id ->
                            FlipperProtobuf.encodeAppButtonReleaseRequest(id)
                        }
                    }
                }
                if (startedSubGhz) {
                    runCatching {
                        sendRpcCommand("AppExit(finally)", timeoutMs = 2_000L) { id ->
                            FlipperProtobuf.encodeAppExitRequest(id)
                        }
                    }
                }
                if (_connectionState.value is ConnectionState.Transmitting) {
                    _connectionState.value = ConnectionState.Ready(connectedName, connectedAddress)
                }
            }
        }
    }

    private suspend fun fetchAppErrorText(): String? = runCatching {
        val errResp = sendRpcCommand("AppGetError", timeoutMs = 2_000L) { id ->
            FlipperProtobuf.encodeAppGetErrorRequest(id)
        }
        errResp.appError?.text?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private suspend fun sendRpcCommand(
        label: String,
        timeoutMs: Long = RPC_TIMEOUT_MS,
        encoder: (commandId: Int) -> ByteArray
    ): FlipperProtobuf.DecodedMain {
        val cmdId = commandIdCounter.getAndIncrement()
        val deferred = CompletableDeferred<FlipperProtobuf.DecodedMain>()
        pendingResponses[cmdId] = deferred
        return try {
            val frame = encoder(cmdId)
            writeRxBytes(frame)
            withTimeout(timeoutMs) { deferred.await() }
        } catch (t: Throwable) {
            onLog("Flipper: RPC $label (id=$cmdId) error: ${t.message}")
            throw t
        } finally {
            pendingResponses.remove(cmdId)
        }
    }

    private suspend fun writeRxBytes(payload: ByteArray) = writeMutex.withLock {
        val activeGatt = gatt ?: throw IllegalStateException("GATT disconnected")
        val targetChar = rxChar ?: throw IllegalStateException("RX characteristic missing")

        val maxChunk = (currentMtu - 3).coerceAtLeast(20)
        var offset = 0
        while (offset < payload.size) {
            val end = (offset + maxChunk).coerceAtMost(payload.size)
            val chunk = payload.copyOfRange(offset, end)
            val ack = CompletableDeferred<Int>()
            pendingWriteAck = ack

            val started = writeCharacteristicCompat(
                activeGatt,
                targetChar,
                chunk,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            )
            if (!started) {
                pendingWriteAck = null
                throw IllegalStateException("Failed to initiate GATT write to Flipper RX")
            }
            val status = withTimeout(3_000L) { ack.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                throw IllegalStateException("Flipper RX write failed with GATT status $status")
            }
            offset = end
        }
    }

    override fun disconnect() {
        stopScan()
        disconnectInternal(updateState = true)
    }

    private fun disconnectInternal(updateState: Boolean) {
        val oldGatt = gatt
        gatt = null
        rxChar = null
        txChar = null
        discoveryStarted.set(false)
        setupStarted.set(false)
        streamDecoder.reset()
        failAllPending(IllegalStateException("Disconnected"))
        runCatching {
            oldGatt?.disconnect()
            oldGatt?.close()
        }
        if (updateState) {
            _connectionState.value = ConnectionState.Disconnected
            onLog("Flipper: disconnected")
        }
    }

    private fun failAllPending(cause: Throwable) {
        pendingResponses.values.forEach { if (!it.isCompleted) it.completeExceptionally(cause) }
        pendingResponses.clear()
        pendingWriteAck?.let { if (!it.isCompleted) it.completeExceptionally(cause) }
        pendingWriteAck = null
        pendingDescriptorAck?.let { if (!it.isCompleted) it.completeExceptionally(cause) }
        pendingDescriptorAck = null
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== this@FlipperZeroTransmitter.gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                onLog("Flipper: connection error/dropped (status=$status)")
                disconnectInternal(updateState = false)
                _connectionState.value = ConnectionState.Error(
                    "Connection lost (GATT $status). Close official Flipper app if open."
                )
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    onLog("Flipper: GATT connected; requesting MTU 512")
                    streamDecoder.reset()
                    if (!gatt.requestMtu(512)) {
                        if (discoveryStarted.compareAndSet(false, true)) {
                            gatt.discoverServices()
                        }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    onLog("Flipper: GATT disconnected")
                    disconnectInternal(updateState = true)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (gatt !== this@FlipperZeroTransmitter.gatt) return
            currentMtu = if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23
            if (discoveryStarted.compareAndSet(false, true)) {
                onLog("Flipper: MTU negotiated = $currentMtu; discovering services...")
                gatt.discoverServices()
            } else {
                onLog("Flipper: MTU updated = $currentMtu")
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== this@FlipperZeroTransmitter.gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = ConnectionState.Error("Service discovery failed ($status)")
                return
            }
            if (!setupStarted.compareAndSet(false, true)) {
                return
            }
            val serialSvc = gatt.getService(SERVICE_SERIAL_UUID)
            if (serialSvc == null) {
                _connectionState.value = ConnectionState.Error(
                    "Flipper Serial Service not found on device"
                )
                onLog("Flipper: missing service $SERVICE_SERIAL_UUID")
                return
            }

            val foundRx = serialSvc.getCharacteristic(CHAR_RX_UUID)
            val foundTx = serialSvc.getCharacteristic(CHAR_TX_UUID)
            val flowCtrlChar = serialSvc.getCharacteristic(CHAR_FLOW_CONTROL_UUID)

            if (foundRx == null || foundTx == null) {
                _connectionState.value = ConnectionState.Error("Flipper RX/TX characteristics missing")
                return
            }
            rxChar = foundRx
            txChar = foundTx

            // Enable INDICATIONS on TX (critical: Flipper TX is CHAR_PROP_INDICATE)
            scope.launch {
                try {
                    enableCccd(gatt, foundTx, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
                    if (flowCtrlChar != null) {
                        runCatching {
                            enableCccd(gatt, flowCtrlChar, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        }
                    }

                    // Verify RPC session responds to Ping
                    onLog("Flipper: TX indications enabled; sending RPC ping...")
                    val pingResp = sendRpcCommand("Ping", timeoutMs = 4_000L) { id ->
                        FlipperProtobuf.encodePingRequest(id)
                    }
                    if (pingResp.status == FlipperProtobuf.CommandStatus.OK) {
                        settings.setSavedDevice(BackendType.FLIPPER_ZERO, connectedAddress, connectedName)
                        _connectionState.value = ConnectionState.Ready(connectedName, connectedAddress)
                        onLog("Flipper: RPC session READY ($connectedName)")
                    } else {
                        _connectionState.value = ConnectionState.Error("RPC ping failed: ${pingResp.status}")
                    }
                } catch (t: Throwable) {
                    onLog("Flipper: setup failed: ${t.message}")
                    _connectionState.value = ConnectionState.Error(
                        "Flipper RPC handshake failed: ${t.message}"
                    )
                }
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            pendingDescriptorAck?.let {
                if (!it.isCompleted) it.complete(status)
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            pendingWriteAck?.let {
                if (!it.isCompleted) it.complete(status)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleIncomingCharacteristic(characteristic.uuid, value)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            handleIncomingCharacteristic(characteristic.uuid, value)
        }
    }

    private fun handleIncomingCharacteristic(uuid: UUID, value: ByteArray) {
        if (uuid != CHAR_TX_UUID) return
        val messages = streamDecoder.feed(value)
        for (msg in messages) {
            msg.appState?.let { state ->
                onLog("Flipper: app_state_response = $state")
                appStateEvents.tryEmit(state)
            }
            if (msg.commandId != 0) {
                pendingResponses[msg.commandId]?.let { deferred ->
                    if (!deferred.isCompleted) deferred.complete(msg)
                }
            }
        }
    }

    private suspend fun enableCccd(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ) = writeMutex.withLock {
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            throw IllegalStateException("setCharacteristicNotification failed for ${characteristic.uuid}")
        }
        val cccd = characteristic.getDescriptor(CCCD_UUID)
            ?: throw IllegalStateException("CCCD missing for ${characteristic.uuid}")
        val ack = CompletableDeferred<Int>()
        pendingDescriptorAck = ack
        val writeResult = writeDescriptorCompat(gatt, cccd, value)
        if (writeResult != BluetoothGatt.GATT_SUCCESS) {
            pendingDescriptorAck = null
            throw IllegalStateException(
                "writeDescriptor failed to start (code=$writeResult) for ${characteristic.uuid}"
            )
        }
        val status = withTimeout(5_000L) { ack.await() }
        if (status != BluetoothGatt.GATT_SUCCESS) {
            throw IllegalStateException(
                "CCCD write failed (status=$status). Ensure Flipper is paired in Android Bluetooth."
            )
        }
    }

    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray,
        writeType: Int
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, data, writeType) ==
                BluetoothGatt.GATT_SUCCESS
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
    ): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value)
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            if (gatt.writeDescriptor(descriptor)) BluetoothGatt.GATT_SUCCESS else -1
        }
    }

    companion object {
        // Flipper Zero Serial Service & Characteristic UUIDs (serial_service_uuid.inc)
        val SERVICE_SERIAL_UUID: UUID = UUID.fromString("8fe5b3d5-2e7f-4a98-2a48-7acc60fe0000")
        val CHAR_TX_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e61fe0000")
        val CHAR_RX_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e62fe0000")
        val CHAR_FLOW_CONTROL_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e63fe0000")
        val CHAR_RPC_STATUS_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e64fe0000")

        // Flipper Zero BLE advertising 16-bit service UUID (0x3082 = Black/White Flipper)
        val SERVICE_FLIPPER_ADV_UUID: UUID = UUID.fromString("00003082-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private const val RPC_TIMEOUT_MS = 5_000L
    }
}
