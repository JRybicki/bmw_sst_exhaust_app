package com.jrybicki.bmwsstexhaust.model

sealed class ConnectionState {
    data object Disconnected : ConnectionState()
    data object Scanning : ConnectionState()
    data class Connecting(val deviceName: String) : ConnectionState()
    data class Ready(val deviceName: String, val deviceAddress: String) : ConnectionState()
    data class Transmitting(val deviceName: String, val mode: ValveMode) : ConnectionState()
    data class Error(val message: String) : ConnectionState()

    val isConnected: Boolean
        get() = this is Ready || this is Transmitting

    fun shortLabel(): String = when (this) {
        Disconnected -> "Disconnected"
        Scanning -> "Scanning..."
        is Connecting -> "Connecting..."
        is Ready -> "Connected"
        is Transmitting -> "Sending ${mode.title}..."
        is Error -> "Error"
    }
}

data class ScannedDevice(
    val name: String,
    val address: String,
    val rssi: Int? = null,
    val isBonded: Boolean = false
)
