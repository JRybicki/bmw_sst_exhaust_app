package com.jrybicki.bmwsstexhaust.ui

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jrybicki.bmwsstexhaust.ExhaustApp
import com.jrybicki.bmwsstexhaust.ble.BlePermissions
import com.jrybicki.bmwsstexhaust.ble.TransmitterRepository
import com.jrybicki.bmwsstexhaust.model.BackendType
import com.jrybicki.bmwsstexhaust.model.ConnectionState
import com.jrybicki.bmwsstexhaust.model.ScannedDevice
import com.jrybicki.bmwsstexhaust.model.ValveMode
import com.jrybicki.bmwsstexhaust.prefs.SettingsSnapshot
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val AutomotiveDarkColors = darkColorScheme(
    primary = Color(0xFF3B82F6),
    onPrimary = Color.White,
    secondary = Color(0xFFE53935),
    background = Color(0xFF0E1117),
    surface = Color(0xFF161B22),
    surfaceVariant = Color(0xFF1F2633),
    onBackground = Color(0xFFF0F4F8),
    onSurface = Color(0xFFF0F4F8),
    onSurfaceVariant = Color(0xFF9BA7B4)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        val repo = (application as ExhaustApp).repository
        setContent {
            MaterialTheme(colorScheme = AutomotiveDarkColors) {
                ExhaustControlApp(repository = repo)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val repo = (application as ExhaustApp).repository
        val settings = repo.settingsFlow.value
        val hasSavedDevice = !settings.savedAddressFor(settings.backendType).isNullOrBlank()
        if (hasSavedDevice &&
            BlePermissions.hasAllPermissions(this) &&
            repo.connectionState.value is ConnectionState.Disconnected
        ) {
            repo.connectOnCarLaunch()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExhaustControlApp(repository: TransmitterRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val connectionState by repository.connectionState.collectAsStateWithLifecycle()
    val activeMode by repository.activeMode.collectAsStateWithLifecycle()
    val settings by repository.settingsFlow.collectAsStateWithLifecycle()
    val discoveredDevices by repository.discoveredDevices.collectAsStateWithLifecycle()
    val logs by repository.logs.collectAsStateWithLifecycle()

    var hasBlePermissions by remember {
        mutableStateOf(BlePermissions.hasAllPermissions(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasBlePermissions = BlePermissions.hasAllPermissions(context)
    }

    var showSettings by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "BMW SST Exhaust",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp
                        )
                        Text(
                            text = "433.92 MHz Valve Controller • Android Auto Ready",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!hasBlePermissions) {
                PermissionCard {
                    permissionLauncher.launch(BlePermissions.requiredPermissions())
                }
            }

            BackendSelectorCard(
                selected = settings.backendType,
                onSelect = { repository.selectBackend(it) }
            )

            ConnectionCard(
                state = connectionState,
                settings = settings,
                hasPermissions = hasBlePermissions,
                onConnect = { repository.connect() },
                onDisconnect = { repository.disconnect() },
                onScan = { repository.startScan() }
            )

            if (discoveredDevices.isNotEmpty()) {
                DiscoveredDevicesCard(
                    devices = discoveredDevices,
                    onSelect = { dev ->
                        repository.stopScan()
                        repository.connect(deviceAddress = dev.address, autoConnect = false)
                    }
                )
            }

            ValveControlGrid(
                activeMode = activeMode,
                connectionState = connectionState,
                onModeClick = { mode ->
                    if (!connectionState.isConnected) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Connect to ${settings.backendType.shortName} first")
                        }
                        return@ValveControlGrid
                    }
                    scope.launch {
                        val result = repository.sendMode(mode)
                        result.onSuccess {
                            snackbarHostState.showSnackbar("Sent ${mode.title} (${mode.buttonLetter})")
                        }.onFailure { err ->
                            snackbarHostState.showSnackbar(
                                "Failed: ${err.message ?: "unknown error"}"
                            )
                        }
                    }
                }
            )

            if (activeMode == ValveMode.CLOSED) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF332312),
                    border = BorderStroke(1.dp, Color(0xFFFB8C00))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFFFB74D)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = ValveMode.CLOSED.warningNote.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFE0B2)
                        )
                    }
                }
            }

            SettingsCard(
                expanded = showSettings,
                onToggleExpanded = { showSettings = !showSettings },
                settings = settings,
                onSubPathChange = { mode, path -> repository.settings.setFlipperSubPath(mode, path) },
                onResetPaths = { repository.settings.resetFlipperSubPaths() },
                onTxDurationChange = { repository.settings.setTxDurationMs(it) },
                onAutoConnectChange = { repository.settings.setAutoConnectOnCarStart(it) }
            )

            DebugLogCard(
                expanded = showLogs,
                onToggleExpanded = { showLogs = !showLogs },
                logs = logs,
                onClear = { repository.clearLogs() }
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PermissionCard(onRequest: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2B1B1B)),
        border = BorderStroke(1.dp, Color(0xFFE53935))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Bluetooth Permissions Needed",
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFF8A80)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Grant Bluetooth scan & connect access so both the phone UI and Android Auto can reach your transmitter.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRequest) {
                Text("Grant Bluetooth Permissions")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackendSelectorCard(
    selected: BackendType,
    onSelect: (BackendType) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Transmitter Hardware",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                BackendType.entries.forEachIndexed { index, backend ->
                    SegmentedButton(
                        selected = selected == backend,
                        onClick = { onSelect(backend) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = BackendType.entries.size
                        )
                    ) {
                        Text(backend.shortName, maxLines = 1)
                    }
                }
            }
            if (selected == BackendType.FLIPPER_ZERO) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Pair Flipper Zero in Android Bluetooth settings and close the official Flipper app so BLE isn't held busy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    state: ConnectionState,
    settings: SettingsSnapshot,
    hasPermissions: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onScan: () -> Unit
) {
    val dotColor = when (state) {
        is ConnectionState.Ready -> Color(0xFF4CAF50)
        is ConnectionState.Transmitting -> Color(0xFF29B6F6)
        is ConnectionState.Scanning, is ConnectionState.Connecting -> Color(0xFFFFB74D)
        is ConnectionState.Error -> Color(0xFFE53935)
        ConnectionState.Disconnected -> Color(0xFF757575)
    }

    val icon = when (state) {
        is ConnectionState.Ready, is ConnectionState.Transmitting -> Icons.Default.BluetoothConnected
        is ConnectionState.Scanning, is ConnectionState.Connecting -> Icons.AutoMirrored.Filled.BluetoothSearching
        else -> Icons.Default.Bluetooth
    }

    val statusDetail = when (state) {
        ConnectionState.Disconnected -> {
            val saved = settings.savedNameFor(settings.backendType)
            if (saved != null) "Saved: $saved" else "Not connected"
        }
        ConnectionState.Scanning -> "Scanning nearby BLE..."
        is ConnectionState.Connecting -> "Connecting to ${state.deviceName}..."
        is ConnectionState.Ready -> "${state.deviceName} (${state.deviceAddress})"
        is ConnectionState.Transmitting -> "Transmitting ${state.mode.title} via ${state.deviceName}..."
        is ConnectionState.Error -> state.message
    }

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = icon, contentDescription = null, tint = dotColor)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = state.shortLabel(),
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = statusDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state is ConnectionState.Error) Color(0xFFFF8A80)
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.isConnected || state is ConnectionState.Connecting) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Disconnect")
                    }
                } else {
                    Button(
                        onClick = onConnect,
                        enabled = hasPermissions,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Connect")
                    }
                }
                FilledTonalButton(
                    onClick = onScan,
                    enabled = hasPermissions,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Scan Devices")
                }
            }
        }
    }
}

@Composable
private fun DiscoveredDevicesCard(
    devices: List<ScannedDevice>,
    onSelect: (ScannedDevice) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Available Devices (tap to connect)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            devices.forEachIndexed { idx, device ->
                if (idx > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(device) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = device.name, fontWeight = FontWeight.Medium)
                        Text(
                            text = buildString {
                                append(device.address)
                                if (device.isBonded) append(" • Paired")
                                device.rssi?.let { append(" • ${it} dBm") }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "Connect",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun ValveControlGrid(
    activeMode: ValveMode?,
    connectionState: ConnectionState,
    onModeClick: (ValveMode) -> Unit
) {
    val rows = ValveMode.entries.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Exhaust Flap Control",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        rows.forEach { rowModes ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowModes.forEach { mode ->
                    ValveModeTile(
                        mode = mode,
                        isActive = activeMode == mode,
                        isTransmitting = connectionState is ConnectionState.Transmitting &&
                            connectionState.mode == mode,
                        enabled = connectionState.isConnected &&
                            connectionState !is ConnectionState.Transmitting,
                        onClick = { onModeClick(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ValveModeTile(
    mode: ValveMode,
    isActive: Boolean,
    isTransmitting: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when (mode) {
        ValveMode.OPEN -> Color(0xFFE53935)
        ValveMode.STOCK -> Color(0xFF2196F3)
        ValveMode.FREESTYLE -> Color(0xFFFB8C00)
        ValveMode.CLOSED -> Color(0xFF43A047)
    }

    val containerColor = if (isActive) accent.copy(alpha = 0.22f)
    else MaterialTheme.colorScheme.surface
    val border = if (isActive) BorderStroke(2.dp, accent)
    else BorderStroke(1.dp, Color(0xFF2B3240))

    Card(
        modifier = modifier
            .height(132.dp)
            .clickable(enabled = enabled, onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = border,
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isTransmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 3.dp,
                        color = accent
                    )
                } else {
                    Icon(
                        painter = painterResource(mode.iconRes),
                        contentDescription = mode.title,
                        tint = if (isActive) accent else Color(0xFFD0D7DE),
                        modifier = Modifier.size(30.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accent.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = "BTN ${mode.buttonLetter}",
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                }
            }

            Column {
                Text(
                    text = mode.title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (enabled || isTransmitting || isActive) Color.White
                    else Color(0xFF8B949E)
                )
                Text(
                    text = mode.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    settings: SettingsSnapshot,
    onSubPathChange: (ValveMode, String) -> Unit,
    onResetPaths: () -> Unit,
    onTxDurationChange: (Int) -> Unit,
    onAutoConnectChange: (Boolean) -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Settings & Flipper .sub Paths",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall
                )
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null
                )
            }

            if (expanded) {
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-connect on launch", fontWeight = FontWeight.Medium)
                        Text(
                            text = "Connect automatically when opening the app or Android Auto",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoConnectOnCarStart,
                        onCheckedChange = onAutoConnectChange
                    )
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Flipper TX Burst Duration: ${settings.txDurationMs} ms",
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Keep under 1000 ms (4000+ ms reconfigures SST memory mode)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Slider(
                    value = settings.txDurationMs.toFloat(),
                    onValueChange = { onTxDurationChange((it / 50f).roundToInt() * 50) },
                    valueRange = SettingsSnapshot.MIN_TX_DURATION_MS.toFloat()..
                        SettingsSnapshot.MAX_TX_DURATION_MS.toFloat()
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Flipper SD Card .sub File Paths", fontWeight = FontWeight.Medium)
                    TextButton(onClick = onResetPaths) {
                        Text("Reset")
                    }
                }

                ValveMode.entries.forEach { mode ->
                    var text by remember(settings.flipperSubPaths[mode]) {
                        mutableStateOf(settings.subPathFor(mode))
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            onSubPathChange(mode, it)
                        },
                        label = { Text("${mode.title} (Button ${mode.buttonLetter} • ${mode.princetonKeyHex})") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DebugLogCard(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    logs: List<String>,
    onClear: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "BLE / RPC Log (${logs.size})",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (expanded && logs.isNotEmpty()) {
                        TextButton(onClick = onClear) {
                            Text("Clear")
                        }
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }
            }

            if (expanded) {
                Spacer(Modifier.height(8.dp))
                if (logs.isEmpty()) {
                    Text(
                        text = "No events yet. Tap Connect to start.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Surface(
                        color = Color(0xFF0A0D12),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            logs.takeLast(25).forEach { line ->
                                Text(
                                    text = line,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = Color(0xFFB0BEC5)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
