package com.jrybicki.bmwsstexhaust.ble

import android.content.Context
import android.util.Log
import com.jrybicki.bmwsstexhaust.model.BackendType
import com.jrybicki.bmwsstexhaust.model.ConnectionState
import com.jrybicki.bmwsstexhaust.model.ScannedDevice
import com.jrybicki.bmwsstexhaust.model.ValveMode
import com.jrybicki.bmwsstexhaust.prefs.AppSettings
import com.jrybicki.bmwsstexhaust.prefs.SettingsSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single source of truth shared between the Phone UI and Android Auto CarAppService.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TransmitterRepository(
    private val context: Context,
    val settings: AppSettings
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _activeMode = MutableStateFlow(settings.snapshot.value.lastMode)
    val activeMode: StateFlow<ValveMode?> = _activeMode.asStateFlow()

    val settingsFlow: StateFlow<SettingsSnapshot> = settings.snapshot

    private val flipperTransmitter = FlipperZeroTransmitter(
        context = context,
        settings = settings,
        onLog = ::appendLog
    )

    private val lilyGoTransmitter = LilyGoBleTransmitter(
        context = context,
        settings = settings,
        onModeReported = { mode ->
            _activeMode.value = mode
            settings.setLastMode(mode)
        },
        onLog = ::appendLog
    )

    private fun transmitterFor(backend: BackendType): ExhaustTransmitter = when (backend) {
        BackendType.FLIPPER_ZERO -> flipperTransmitter
        BackendType.LILYGO_ESP32 -> lilyGoTransmitter
    }

    private fun currentTransmitter(): ExhaustTransmitter =
        transmitterFor(settings.snapshot.value.backendType)

    val connectionState: StateFlow<ConnectionState> = settings.snapshot
        .map { it.backendType }
        .flatMapLatest { backend -> transmitterFor(backend).connectionState }
        .stateIn(scope, SharingStarted.Eagerly, ConnectionState.Disconnected)

    val discoveredDevices: StateFlow<List<ScannedDevice>> = settings.snapshot
        .map { it.backendType }
        .flatMapLatest { backend -> transmitterFor(backend).discoveredDevices }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun selectBackend(backend: BackendType) {
        val current = settings.snapshot.value.backendType
        if (current == backend) return
        transmitterFor(current).disconnect()
        settings.setBackendType(backend)
        appendLog("Switched backend to ${backend.displayName}")
    }

    fun connect(deviceAddress: String? = null, autoConnect: Boolean = false) {
        val snapshot = settings.snapshot.value
        val addressToUse = deviceAddress ?: snapshot.savedAddressFor(snapshot.backendType)
        scope.launch {
            currentTransmitter().connect(deviceAddress = addressToUse, autoConnect = autoConnect)
        }
    }

    fun connectOnCarLaunch() {
        val snapshot = settings.snapshot.value
        if (!snapshot.autoConnectOnCarStart) return
        if (connectionState.value.isConnected || connectionState.value is ConnectionState.Connecting) {
            return
        }
        val savedAddr = snapshot.savedAddressFor(snapshot.backendType)
        scope.launch {
            // For LilyGO we can use passive autoConnect when MAC is known; for Flipper active connect is snappier
            val useAutoConnect = snapshot.backendType == BackendType.LILYGO_ESP32 && !savedAddr.isNullOrBlank()
            currentTransmitter().connect(deviceAddress = savedAddr, autoConnect = useAutoConnect)
        }
    }

    fun disconnect() {
        currentTransmitter().disconnect()
    }

    fun startScan() {
        currentTransmitter().startScan()
    }

    fun stopScan() {
        currentTransmitter().stopScan()
    }

    suspend fun sendMode(mode: ValveMode): Result<Unit> {
        val result = currentTransmitter().sendMode(mode)
        if (result.isSuccess) {
            _activeMode.value = mode
            settings.setLastMode(mode)
        }
        return result
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    private fun appendLog(message: String) {
        Log.d(TAG, message)
        val entry = "[${timeFmt.format(Date())}] $message"
        val updated = (_logs.value + entry).takeLast(MAX_LOG_ENTRIES)
        _logs.value = updated
    }

    companion object {
        private const val TAG = "SstExhaust"
        private const val MAX_LOG_ENTRIES = 80
    }
}
