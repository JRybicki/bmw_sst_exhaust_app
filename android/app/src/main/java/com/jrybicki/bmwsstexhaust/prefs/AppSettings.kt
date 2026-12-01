package com.jrybicki.bmwsstexhaust.prefs

import android.content.Context
import android.content.SharedPreferences
import com.jrybicki.bmwsstexhaust.model.BackendType
import com.jrybicki.bmwsstexhaust.model.ValveMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SettingsSnapshot(
    val backendType: BackendType = BackendType.FLIPPER_ZERO,
    val flipperDeviceAddress: String? = null,
    val flipperDeviceName: String? = null,
    val lilyGoDeviceAddress: String? = null,
    val lilyGoDeviceName: String? = null,
    val flipperSubPaths: Map<ValveMode, String> = ValveMode.entries.associateWith { it.defaultFlipperPath },
    val txDurationMs: Int = DEFAULT_TX_DURATION_MS,
    val autoConnectOnCarStart: Boolean = true,
    val lastMode: ValveMode? = null
) {
    fun savedAddressFor(backend: BackendType): String? = when (backend) {
        BackendType.FLIPPER_ZERO -> flipperDeviceAddress
        BackendType.LILYGO_ESP32 -> lilyGoDeviceAddress
    }

    fun savedNameFor(backend: BackendType): String? = when (backend) {
        BackendType.FLIPPER_ZERO -> flipperDeviceName
        BackendType.LILYGO_ESP32 -> lilyGoDeviceName
    }

    fun subPathFor(mode: ValveMode): String =
        flipperSubPaths[mode]?.takeIf { it.isNotBlank() } ?: mode.defaultFlipperPath

    companion object {
        const val DEFAULT_TX_DURATION_MS = 400
        const val MIN_TX_DURATION_MS = 200
        const val MAX_TX_DURATION_MS = 1000
    }
}

class AppSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _snapshot = MutableStateFlow(load())
    val snapshot: StateFlow<SettingsSnapshot> = _snapshot.asStateFlow()

    private fun load(): SettingsSnapshot {
        val backendName = prefs.getString(KEY_BACKEND, BackendType.FLIPPER_ZERO.name)
        val backend = runCatching { BackendType.valueOf(backendName ?: "") }
            .getOrDefault(BackendType.FLIPPER_ZERO)

        val paths = ValveMode.entries.associateWith { mode ->
            prefs.getString(subPathKey(mode), mode.defaultFlipperPath)
                ?.takeIf { it.isNotBlank() }
                ?: mode.defaultFlipperPath
        }

        val lastModeName = prefs.getString(KEY_LAST_MODE, null)
        val lastMode = lastModeName?.let { runCatching { ValveMode.valueOf(it) }.getOrNull() }

        return SettingsSnapshot(
            backendType = backend,
            flipperDeviceAddress = prefs.getString(KEY_FLIPPER_ADDR, null),
            flipperDeviceName = prefs.getString(KEY_FLIPPER_NAME, null),
            lilyGoDeviceAddress = prefs.getString(KEY_LILYGO_ADDR, null),
            lilyGoDeviceName = prefs.getString(KEY_LILYGO_NAME, null),
            flipperSubPaths = paths,
            txDurationMs = prefs.getInt(KEY_TX_DURATION_MS, SettingsSnapshot.DEFAULT_TX_DURATION_MS)
                .coerceIn(SettingsSnapshot.MIN_TX_DURATION_MS, SettingsSnapshot.MAX_TX_DURATION_MS),
            autoConnectOnCarStart = prefs.getBoolean(KEY_AUTO_CONNECT_CAR, true),
            lastMode = lastMode
        )
    }

    fun setBackendType(backend: BackendType) {
        prefs.edit().putString(KEY_BACKEND, backend.name).apply()
        _snapshot.value = load()
    }

    fun setSavedDevice(backend: BackendType, address: String?, name: String?) {
        prefs.edit().apply {
            when (backend) {
                BackendType.FLIPPER_ZERO -> {
                    putString(KEY_FLIPPER_ADDR, address)
                    putString(KEY_FLIPPER_NAME, name)
                }
                BackendType.LILYGO_ESP32 -> {
                    putString(KEY_LILYGO_ADDR, address)
                    putString(KEY_LILYGO_NAME, name)
                }
            }
        }.apply()
        _snapshot.value = load()
    }

    fun setFlipperSubPath(mode: ValveMode, path: String) {
        prefs.edit().putString(subPathKey(mode), path.trim()).apply()
        _snapshot.value = load()
    }

    fun resetFlipperSubPaths() {
        prefs.edit().apply {
            ValveMode.entries.forEach { remove(subPathKey(it)) }
        }.apply()
        _snapshot.value = load()
    }

    fun setTxDurationMs(durationMs: Int) {
        val clamped = durationMs.coerceIn(
            SettingsSnapshot.MIN_TX_DURATION_MS,
            SettingsSnapshot.MAX_TX_DURATION_MS
        )
        prefs.edit().putInt(KEY_TX_DURATION_MS, clamped).apply()
        _snapshot.value = load()
    }

    fun setAutoConnectOnCarStart(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CONNECT_CAR, enabled).apply()
        _snapshot.value = load()
    }

    fun setLastMode(mode: ValveMode) {
        prefs.edit().putString(KEY_LAST_MODE, mode.name).apply()
        _snapshot.value = load()
    }

    private fun subPathKey(mode: ValveMode) = "flipper_sub_path_${mode.name}"

    companion object {
        private const val PREFS_NAME = "bmw_sst_exhaust_prefs"
        private const val KEY_BACKEND = "backend_type"
        private const val KEY_FLIPPER_ADDR = "flipper_device_addr"
        private const val KEY_FLIPPER_NAME = "flipper_device_name"
        private const val KEY_LILYGO_ADDR = "lilygo_device_addr"
        private const val KEY_LILYGO_NAME = "lilygo_device_name"
        private const val KEY_TX_DURATION_MS = "tx_duration_ms"
        private const val KEY_AUTO_CONNECT_CAR = "auto_connect_car"
        private const val KEY_LAST_MODE = "last_mode"
    }
}
