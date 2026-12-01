package com.jrybicki.bmwsstexhaust.ble

import com.jrybicki.bmwsstexhaust.model.BackendType
import com.jrybicki.bmwsstexhaust.model.ConnectionState
import com.jrybicki.bmwsstexhaust.model.ScannedDevice
import com.jrybicki.bmwsstexhaust.model.ValveMode
import kotlinx.coroutines.flow.StateFlow

interface ExhaustTransmitter {
    val backendType: BackendType
    val connectionState: StateFlow<ConnectionState>
    val discoveredDevices: StateFlow<List<ScannedDevice>>

    /**
     * Connects to [deviceAddress] if provided, otherwise attempts to locate a matching
     * bonded or advertising device automatically.
     */
    suspend fun connect(deviceAddress: String? = null, autoConnect: Boolean = false)

    /**
     * Scans for nearby compatible BLE devices and updates [discoveredDevices].
     */
    fun startScan(durationMs: Long = 8_000L)

    fun stopScan()

    /**
     * Sends the requested exhaust valve mode command.
     * Returns [Result.success] if transmitted/acknowledged, or [Result.failure] with reason.
     */
    suspend fun sendMode(mode: ValveMode): Result<Unit>

    fun disconnect()
}
