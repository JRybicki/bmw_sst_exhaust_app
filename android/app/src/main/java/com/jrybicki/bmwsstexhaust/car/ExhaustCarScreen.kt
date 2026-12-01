package com.jrybicki.bmwsstexhaust.car

import android.graphics.Color
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import com.jrybicki.bmwsstexhaust.R
import com.jrybicki.bmwsstexhaust.ble.BlePermissions
import com.jrybicki.bmwsstexhaust.ble.TransmitterRepository
import com.jrybicki.bmwsstexhaust.model.ConnectionState
import com.jrybicki.bmwsstexhaust.model.ValveMode
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Main Android Auto IOT GridTemplate screen displaying the 4 SST exhaust flap modes
 * in the same A/B/C/D order as the physical remote:
 * Open (A), Closed (B), Stock (C), and Freestyle (D).
 */
class ExhaustCarScreen(
    carContext: CarContext,
    private val repository: TransmitterRepository
) : Screen(carContext) {

    private var currentState: ConnectionState = repository.connectionState.value
    private var currentMode: ValveMode? = repository.activeMode.value

    init {
        lifecycleScope.launch {
            combine(
                repository.connectionState,
                repository.activeMode,
                repository.settingsFlow
            ) { state, mode, settings ->
                Triple(state, mode, settings.backendType)
            }.distinctUntilChanged().collect { (state, mode, _) ->
                currentState = state
                currentMode = mode
                invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        if (!BlePermissions.hasAllPermissions(carContext)) {
            return MessageTemplate.Builder(
                "Bluetooth permissions are required.\nOpen the SST Exhaust app on your phone once to grant access."
            )
                .setTitle("SST Exhaust")
                .setHeaderAction(Action.APP_ICON)
                .addAction(
                    Action.Builder()
                        .setTitle("Refresh")
                        .setOnClickListener { invalidate() }
                        .build()
                )
                .build()
        }

        val state = currentState
        val backendShort = repository.settingsFlow.value.backendType.shortName
        val headerTitle = "SST Exhaust • ${state.shortLabel()}"

        val listBuilder = ItemList.Builder()
        ValveMode.entries.forEach { mode ->
            val isTransmittingThis = state is ConnectionState.Transmitting && state.mode == mode
            val isActive = currentMode == mode

            val itemBuilder = GridItem.Builder()
                .setTitle(if (isActive) "${mode.title} ✓" else mode.title)
                .setText(mode.carSubtitle)

            if (isTransmittingThis) {
                // Car App Library rule: when isLoading is true, do not set image or click listener
                itemBuilder.setLoading(true)
            } else {
                val tint = when {
                    isActive -> activeColorFor(mode)
                    else -> CarColor.createCustom(Color.parseColor("#B0BEC5"), Color.parseColor("#CFD8DC"))
                }
                val icon = CarIcon.Builder(IconCompat.createWithResource(carContext, mode.iconRes))
                    .setTint(tint)
                    .build()
                itemBuilder
                    .setImage(icon, GridItem.IMAGE_TYPE_ICON)
                    .setOnClickListener { onModeTapped(mode) }
            }

            listBuilder.addItem(itemBuilder.build())
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(buildConnectionAction(state, backendShort))
            .build()

        return GridTemplate.Builder()
            .setTitle(headerTitle)
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(actionStrip)
            .setSingleList(listBuilder.build())
            .build()
    }

    private fun buildConnectionAction(state: ConnectionState, backendShort: String): Action {
        val label = when (state) {
            is ConnectionState.Ready -> backendShort
            is ConnectionState.Transmitting -> "Sending"
            is ConnectionState.Scanning, is ConnectionState.Connecting -> "Connecting"
            ConnectionState.Disconnected, is ConnectionState.Error -> "Connect"
        }
        val tint = when (state) {
            is ConnectionState.Ready -> CarColor.GREEN
            is ConnectionState.Transmitting -> CarColor.BLUE
            is ConnectionState.Error -> CarColor.RED
            else -> CarColor.DEFAULT
        }
        val icon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_bluetooth))
            .setTint(tint)
            .build()

        return Action.Builder()
            .setTitle(label)
            .setIcon(icon)
            .setOnClickListener {
                if (state.isConnected) {
                    CarToast.makeText(
                        carContext,
                        "$backendShort connected",
                        CarToast.LENGTH_SHORT
                    ).show()
                } else {
                    CarToast.makeText(
                        carContext,
                        "Connecting to $backendShort...",
                        CarToast.LENGTH_SHORT
                    ).show()
                    repository.connect()
                }
            }
            .build()
    }

    private fun onModeTapped(mode: ValveMode) {
        val state = currentState
        if (!state.isConnected) {
            CarToast.makeText(
                carContext,
                "Not connected — connecting now...",
                CarToast.LENGTH_SHORT
            ).show()
            repository.connect()
            return
        }

        if (state is ConnectionState.Transmitting) {
            return
        }

        lifecycleScope.launch {
            val result = repository.sendMode(mode)
            result.onSuccess {
                val msg = if (mode == ValveMode.CLOSED) {
                    "Exhaust CLOSED (avoid high load)"
                } else {
                    "Exhaust set to ${mode.title.uppercase()}"
                }
                CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
            }.onFailure { err ->
                CarToast.makeText(
                    carContext,
                    "Failed: ${err.message ?: "unknown error"}",
                    CarToast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun activeColorFor(mode: ValveMode): CarColor = when (mode) {
        ValveMode.OPEN -> CarColor.createCustom(
            Color.parseColor("#E53935"),
            Color.parseColor("#FF5252")
        )
        ValveMode.STOCK -> CarColor.createCustom(
            Color.parseColor("#1E88E5"),
            Color.parseColor("#42A5F5")
        )
        ValveMode.FREESTYLE -> CarColor.createCustom(
            Color.parseColor("#FB8C00"),
            Color.parseColor("#FFA726")
        )
        ValveMode.CLOSED -> CarColor.createCustom(
            Color.parseColor("#43A047"),
            Color.parseColor("#66BB6A")
        )
    }
}
