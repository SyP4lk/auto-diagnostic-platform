package com.syp.autodiagnostic

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private val AppBackground = Color(0xFF071019)
private val AppSurface = Color(0xFF0E1923)
private val AppSurfaceRaised = Color(0xFF142330)
private val AppPrimary = Color(0xFF78E6D0)
private val AppSecondary = Color(0xFF7BB7FF)
private val AppText = Color(0xFFF4F7FA)
private val AppMuted = Color(0xFF9BAEBC)
private val AppError = Color(0xFFFF7777)
private val AppWarning = Color(0xFFFFC766)

private val AutoDiagColors = darkColorScheme(
    primary = AppPrimary,
    onPrimary = Color(0xFF03241E),
    primaryContainer = Color(0xFF123B35),
    onPrimaryContainer = Color(0xFFC9FFF4),
    secondary = AppSecondary,
    onSecondary = Color(0xFF071B31),
    secondaryContainer = Color(0xFF152E48),
    onSecondaryContainer = Color(0xFFD6E8FF),
    background = AppBackground,
    onBackground = AppText,
    surface = AppSurface,
    onSurface = AppText,
    surfaceVariant = AppSurfaceRaised,
    onSurfaceVariant = AppMuted,
    error = AppError,
    errorContainer = Color(0xFF3A1B1D),
    onErrorContainer = Color(0xFFFFDADA),
    outline = Color(0xFF2C4150)
)

private val AutoDiagTypography = Typography(
    headlineLarge = Typography().headlineLarge.copy(fontSize = 32.sp, fontWeight = FontWeight.Bold),
    headlineSmall = Typography().headlineSmall.copy(fontWeight = FontWeight.Bold),
    titleLarge = Typography().titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Typography().titleMedium.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = Typography().bodyLarge.copy(lineHeight = 23.sp),
    bodyMedium = Typography().bodyMedium.copy(lineHeight = 20.sp),
    labelLarge = Typography().labelLarge.copy(fontWeight = FontWeight.SemiBold)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = AutoDiagColors, typography = AutoDiagTypography) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AutoDiagnosticApp()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutoDiagnosticApp(vm: DiagnosticViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result -> vm.setPermissionsGranted(result.values.all { it }) }

    fun shareExport(uri: android.net.Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Отправить диагностический архив"))
    }

    val mainScreens = listOf(AppScreen.HOME, AppScreen.LIVE, AppScreen.REPORT)
    val isAdvanced = state.screen !in mainScreens

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (isAdvanced) {
                        TextButton(onClick = { vm.setScreen(AppScreen.HOME) }) {
                            Text("‹  Назад")
                        }
                        Text(state.screen.title, style = MaterialTheme.typography.titleMedium)
                    } else {
                        Column {
                            Text("AutoDiag", style = MaterialTheme.typography.titleLarge)
                            Text("alpha ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall, color = AppMuted)
                        }
                        StatusPill(state)
                    }
                }
            }
        },
        bottomBar = {
            if (!isAdvanced) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    mainScreens.forEach { screen ->
                        val label = when (screen) {
                            AppScreen.HOME -> "Диагностика"
                            AppScreen.LIVE -> "Данные"
                            AppScreen.REPORT -> "Отчёт"
                            else -> screen.title
                        }
                        NavigationBarItem(
                            selected = state.screen == screen,
                            onClick = { vm.setScreen(screen) },
                            icon = {
                                Box(
                                    Modifier
                                        .size(if (state.screen == screen) 8.dp else 6.dp)
                                        .background(
                                            if (state.screen == screen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            CircleShape
                                        )
                                )
                            },
                            label = { Text(label, maxLines = 1) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Surface(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            color = MaterialTheme.colorScheme.background
        ) {
            when (state.screen) {
                AppScreen.HOME -> DashboardScreen(
                    state = state,
                    onMode = vm::setConnectionMode,
                    onPermission = { permissionLauncher.launch(DiagnosticViewModel.requiredPermissions()) },
                    onRefreshBluetooth = vm::refreshBondedDevices,
                    onSelectDevice = vm::selectDevice,
                    onWifiHost = vm::setWifiHost,
                    onWifiPort = vm::setWifiPort,
                    onRefreshUsb = vm::refreshUsbDevices,
                    onSelectUsb = vm::selectUsbDevice,
                    onUsbPermission = vm::requestUsbPermission,
                    onUsbBaud = vm::setUsbBaudRate,
                    onConnect = vm::connect,
                    onDisconnect = vm::disconnect,
                    onToggleRecording = vm::toggleRecording,
                    onQuickScan = vm::runQuickScan,
                    onProtocolScan = vm::runProtocolScan,
                    onErrors = { vm.setScreen(AppScreen.ERRORS) },
                    onAi = { vm.setScreen(AppScreen.AI) },
                    onTerminal = { vm.setScreen(AppScreen.TERMINAL) },
                    onExport = { vm.export(context, ::shareExport) }
                )

                AppScreen.LIVE -> LiveScreen(
                    state = state,
                    onPhase = vm::setPhase,
                    onToggleRecording = vm::toggleRecording,
                    onStartGuided = vm::startWarmEngineTest,
                    onCancelGuided = vm::cancelWarmEngineTest,
                    onClear = vm::clearLiveSession
                )

                AppScreen.ERRORS -> ErrorsScreen(state, onRefreshDtc = vm::refreshDtcsAfterSession)

                AppScreen.TERMINAL -> TerminalScreen(
                    state = state,
                    onCommand = vm::setTerminalCommand,
                    onSend = vm::sendTerminalCommand
                )

                AppScreen.AI -> AiScreen(
                    state = state,
                    onAudience = vm::setAiAudience,
                    onApiKey = vm::setGrokApiKey,
                    onCheckKey = vm::validateGrokKeyAndLoadModels,
                    onModel = vm::setGrokModel,
                    onAnalyze = vm::runGrokDiagnosis,
                    onTroubleshoot = vm::runGrokConnectionTroubleshooting,
                    onClear = vm::clearGrokSession
                )

                AppScreen.REPORT -> ReportScreen(
                    state = state,
                    symptomOptions = vm.symptomOptions,
                    onToggleSymptom = vm::toggleSymptom,
                    onNotes = vm::setNotes,
                    onVehicleField = vm::setVehicleField,
                    onSensitive = vm::setIncludeSensitiveIdentifiers,
                    onExport = { vm.export(context, ::shareExport) },
                    onErrors = { vm.setScreen(AppScreen.ERRORS) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DashboardScreen(
    state: DiagnosticUiState,
    onMode: (ConnectionMode) -> Unit,
    onPermission: () -> Unit,
    onRefreshBluetooth: () -> Unit,
    onSelectDevice: (String) -> Unit,
    onWifiHost: (String) -> Unit,
    onWifiPort: (String) -> Unit,
    onRefreshUsb: () -> Unit,
    onSelectUsb: (Int) -> Unit,
    onUsbPermission: () -> Unit,
    onUsbBaud: (String) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onToggleRecording: () -> Unit,
    onQuickScan: () -> Unit,
    onProtocolScan: () -> Unit,
    onErrors: () -> Unit,
    onAi: () -> Unit,
    onTerminal: () -> Unit,
    onExport: () -> Unit
) {
    val hasSession = state.samples.isNotEmpty() || state.rawLog.isNotEmpty() || state.dtcs.isNotEmpty()
    val busy = state.isConnecting || state.quickScanRunning || state.protocolScanRunning

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { HeroPanel(state) }

        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepChip("1", "Подключить", state.isConnected)
                StepChip("2", if (state.isRecording) "Запись идёт" else "Записать", state.isRecording || state.samples.isNotEmpty())
                StepChip("3", "ZIP", state.lastExportPath != null)
            }
        }

        item {
            ModernCard(title = if (state.isConnected) "Адаптер подключён" else "Подключение") {
                if (!state.isConnected) {
                    Text("Выберите тип адаптера", color = AppMuted, style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ConnectionMode.BLUETOOTH, ConnectionMode.WIFI, ConnectionMode.USB).forEach { mode ->
                            FilterChip(
                                selected = state.connectionMode == mode,
                                onClick = { onMode(mode) },
                                label = { Text(connectionModeLabel(mode)) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    when (state.connectionMode) {
                        ConnectionMode.BLUETOOTH -> BluetoothSetup(state, onPermission, onRefreshBluetooth, onSelectDevice)
                        ConnectionMode.WIFI -> WifiSetup(state, onWifiHost, onWifiPort)
                        ConnectionMode.USB -> UsbSetup(state, onRefreshUsb, onSelectUsb, onUsbPermission, onUsbBaud)
                        ConnectionMode.DEMO -> Text("Демо-режим", color = AppMuted)
                    }

                    Button(
                        onClick = onConnect,
                        enabled = !busy && connectionReady(state),
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        if (state.isConnecting) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Подключаюсь…")
                        } else {
                            Text("Подключить адаптер")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(state.connectionLabel, style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOfNotNull(
                                    state.adapterInfo.version.takeUnless { it == "—" },
                                    state.adapterInfo.protocol.takeUnless { it == "—" }
                                ).joinToString("  •  ").ifBlank { "Адаптер готов" },
                                color = AppMuted,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = onDisconnect, enabled = !state.isRecording) { Text("Отключить") }
                    }
                    ConnectionHealthLine(state)
                }
            }
        }

        item {
            RecordingPanel(
                state = state,
                onToggleRecording = onToggleRecording,
                onExport = onExport,
                hasSession = hasSession
            )
        }

        if (busy) {
            item {
                ModernCard {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(state.statusMessage, color = AppMuted)
                }
            }
        } else if (state.statusMessage.isNotBlank()) {
            item { InlineStatus(state.statusMessage) }
        }

        if (state.dtcs.isNotEmpty() || state.dataQuality.dtc.confirmed != ReadStatus.NOT_READ) {
            item {
                ModernCard(title = "Что уже найдено") {
                    val confirmed = state.dtcs.filter { it.status == "confirmed" }
                    if (confirmed.isEmpty()) {
                        Text(
                            if (state.dataQuality.dtc.confirmed == ReadStatus.EMPTY) "Подтверждённых DTC нет" else "Confirmed DTC считаны не полностью",
                            color = AppMuted
                        )
                    } else {
                        confirmed.take(3).forEach { dtc ->
                            DtcCompactRow(dtc)
                        }
                    }
                    OutlinedButton(onClick = onErrors, modifier = Modifier.fillMaxWidth()) {
                        Text("Открыть ошибки и локальный анализ")
                    }
                }
            }
        }

        item {
            ModernCard(title = "Расширенный режим") {
                Text(
                    "Для обычного теста сюда заходить не нужно. Здесь протоколы, Vehicle Package, терминал и ИИ-разбор.",
                    color = AppMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onQuickScan,
                        enabled = state.isConnected && !state.isRecording && !busy
                    ) { Text("Быстрый скан") }
                    OutlinedButton(
                        onClick = onProtocolScan,
                        enabled = state.isConnected && !state.isRecording && !busy
                    ) { Text("Протоколы") }
                    OutlinedButton(onClick = onAi) { Text("ИИ") }
                    OutlinedButton(onClick = onTerminal, enabled = state.isConnected) { Text("Терминал") }
                }
                VehiclePackageMini(state)
            }
        }

        item { SafetyNote() }
    }
}

@Composable
private fun HeroPanel(state: DiagnosticUiState) {
    val title = when {
        state.isRecording -> "Собираем данные"
        state.isConnected -> "Готово к поездке"
        else -> "Диагностика без лишних экранов"
    }
    val subtitle = when {
        state.isRecording -> "Едьте как обычно. Телефон можно убрать, запись продолжится в фоне."
        state.isConnected -> "Нажмите «Начать запись». Перед стартом AutoDiag сам проверит базовые данные автомобиля."
        else -> "Подключите ELM/VCI по Bluetooth, Wi‑Fi или USB, затем нажмите одну кнопку записи."
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF123933), Color(0xFF11293E), Color(0xFF111A24))
                )
            )
            .border(1.dp, Color(0xFF244957), RoundedCornerShape(28.dp))
            .padding(22.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(subtitle, color = Color(0xFFC5D4DE), style = MaterialTheme.typography.bodyLarge)
            if (state.vin.isNotBlank()) {
                Text("VIN  ${maskedVin(state.vin)}", color = AppPrimary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun StepChip(number: String, label: String, done: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (done) Color(0xFF14352F) else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (done) Color(0xFF2B6E60) else MaterialTheme.colorScheme.outline, RoundedCornerShape(999.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            Modifier.size(20.dp).background(if (done) AppPrimary else AppSurfaceRaised, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(number, color = if (done) Color(0xFF06211C) else AppMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (done) AppText else AppMuted)
    }
}

@Composable
private fun BluetoothSetup(
    state: DiagnosticUiState,
    onPermission: () -> Unit,
    onRefresh: () -> Unit,
    onSelect: (String) -> Unit
) {
    if (!state.isBluetoothAvailable) {
        Text("Bluetooth на устройстве не найден", color = AppError)
        return
    }
    if (!state.permissionsGranted) {
        OutlinedButton(onClick = onPermission, modifier = Modifier.fillMaxWidth()) { Text("Разрешить Bluetooth") }
        return
    }
    if (state.bondedDevices.isEmpty()) {
        Text("Сначала спарьте ELM в настройках Android.", color = AppMuted)
        OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Обновить список") }
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.bondedDevices, key = { it.address }) { device ->
            val selected = state.selectedDeviceAddress == device.address
            Surface(
                modifier = Modifier
                    .width(210.dp)
                    .border(1.dp, if (selected) AppPrimary else MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp)),
                shape = RoundedCornerShape(16.dp),
                color = if (selected) Color(0xFF12332E) else MaterialTheme.colorScheme.surfaceVariant,
                onClick = { onSelect(device.address) }
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(device.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(maskAddress(device.address), style = MaterialTheme.typography.labelSmall, color = AppMuted)
                }
            }
        }
    }
    TextButton(onClick = onRefresh) { Text("Обновить Bluetooth") }
}

@Composable
private fun WifiSetup(state: DiagnosticUiState, onHost: (String) -> Unit, onPort: (String) -> Unit) {
    Text("Телефон должен быть подключён к Wi‑Fi сети адаптера.", color = AppMuted, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.wifiHost,
            onValueChange = onHost,
            label = { Text("IP / host") },
            singleLine = true,
            modifier = Modifier.weight(1.7f)
        )
        OutlinedTextField(
            value = state.wifiPort,
            onValueChange = onPort,
            label = { Text("Порт") },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun UsbSetup(
    state: DiagnosticUiState,
    onRefresh: () -> Unit,
    onSelect: (Int) -> Unit,
    onPermission: () -> Unit,
    onBaud: (String) -> Unit
) {
    Text("USB Serial через OTG. J2534/профессиональные VCI будут подключаться отдельными драйверами.", color = AppMuted, style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(
        value = state.usbBaudRate,
        onValueChange = onBaud,
        label = { Text("Baud rate") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    if (state.usbDevices.isEmpty()) {
        OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Найти USB-адаптер") }
    } else {
        state.usbDevices.forEach { device ->
            val selected = state.selectedUsbDeviceId == device.deviceId
            Surface(
                modifier = Modifier.fillMaxWidth().border(
                    1.dp,
                    if (selected) AppPrimary else MaterialTheme.colorScheme.outline,
                    RoundedCornerShape(14.dp)
                ),
                color = if (selected) Color(0xFF12332E) else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                onClick = { onSelect(device.deviceId) }
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selected, onClick = { onSelect(device.deviceId) })
                    Column(Modifier.weight(1f)) {
                        Text(device.name, fontWeight = FontWeight.SemiBold)
                        Text("VID %04X • PID %04X • ${device.driverName}".format(device.vendorId, device.productId), color = AppMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (selected && !device.hasPermission) {
                OutlinedButton(onClick = onPermission, modifier = Modifier.fillMaxWidth()) { Text("Разрешить доступ к USB") }
            }
        }
        TextButton(onClick = onRefresh) { Text("Обновить USB") }
    }
}

@Composable
private fun ConnectionHealthLine(state: DiagnosticUiState) {
    val color = when (state.ecuConnectionState) {
        EcuConnectionState.CONNECTED -> AppPrimary
        EcuConnectionState.DEGRADED, EcuConnectionState.RECOVERING -> AppWarning
        EcuConnectionState.LOST -> AppError
        EcuConnectionState.UNKNOWN -> AppMuted
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text("ЭБУ: ${state.ecuConnectionState.title}", style = MaterialTheme.typography.bodySmall, color = color)
        if (state.adapterInfo.averageResponseMs > 0) {
            Text("• ${state.adapterInfo.averageResponseMs} мс", style = MaterialTheme.typography.bodySmall, color = AppMuted)
        }
    }
}

@Composable
private fun RecordingPanel(
    state: DiagnosticUiState,
    onToggleRecording: () -> Unit,
    onExport: () -> Unit,
    hasSession: Boolean
) {
    ModernCard {
        val elapsed = state.recordingStartedAtMs?.let { (System.currentTimeMillis() - it).coerceAtLeast(0) }
        if (state.isRecording) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).background(AppError, CircleShape))
                Column {
                    Text("Запись идёт", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${elapsed?.let(::formatDuration) ?: "00:00"}  •  ${state.samples.size} точек",
                        color = AppMuted,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            Text(
                if (hasSession) "Сессия готова" else "Одна кнопка для полевого теста",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                if (hasSession) "Можно записать ещё или сразу отправить ZIP." else "AutoDiag сам сделает базовый скан, затем начнёт запись live data.",
                color = AppMuted
            )
        }

        Button(
            onClick = onToggleRecording,
            enabled = state.isConnected && !state.guidedTestRunning && !state.protocolScanRunning && !state.isConnecting,
            modifier = Modifier.fillMaxWidth().height(70.dp),
            shape = RoundedCornerShape(22.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (state.isRecording) AppError else AppPrimary,
                contentColor = if (state.isRecording) Color(0xFF280809) else Color(0xFF06211C)
            )
        ) {
            Box(Modifier.size(12.dp).background(if (state.isRecording) Color(0xFF280809) else Color(0xFF06211C), if (state.isRecording) RoundedCornerShape(3.dp) else CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(if (state.isRecording) "Остановить запись" else "Начать запись", style = MaterialTheme.typography.titleMedium)
        }

        if (!state.isRecording && hasSession) {
            OutlinedButton(
                onClick = onExport,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Text("Экспортировать ZIP")
            }
            state.lastExportPath?.let {
                Text("Последний ZIP готов", color = AppPrimary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun InlineStatus(message: String) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).padding(13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(Modifier.size(7.dp).background(AppSecondary, CircleShape))
        Text(message, color = AppMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun VehiclePackageMini(state: DiagnosticUiState) {
    val pkg = state.vehiclePackage ?: return
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    Text("Vehicle Package", color = AppMuted, style = MaterialTheme.typography.labelSmall)
    Text(pkg.title, fontWeight = FontWeight.SemiBold)
    Text("${pkg.packageId}  •  ${pkg.version}  •  ${pkg.confidencePercent}%", color = AppMuted, style = MaterialTheme.typography.bodySmall)
    if (pkg.networks.isNotEmpty()) {
        Text(pkg.networks.joinToString("  •  ") { it.kind.title }, color = AppMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun LiveScreen(
    state: DiagnosticUiState,
    onPhase: (DiagnosticPhase) -> Unit,
    onToggleRecording: () -> Unit,
    onStartGuided: () -> Unit,
    onCancelGuided: () -> Unit,
    onClear: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("RPM", state.liveValues["rpm"]?.let { formatValue(it.value) } ?: "—", "об/мин", Modifier.weight(1f))
                MetricTile("ОЖ", state.liveValues["coolant_c"]?.let { formatValue(it.value) } ?: "—", "°C", Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile("Скорость", state.liveValues["speed_kmh"]?.let { formatValue(it.value) } ?: "—", "км/ч", Modifier.weight(1f))
                MetricTile("Напряжение", state.liveValues["adapter_voltage"]?.let { formatValue(it.value) } ?: "—", "В", Modifier.weight(1f))
            }
        }

        item {
            ModernCard(title = "Запись") {
                ConnectionHealthLine(state)
                Button(
                    onClick = onToggleRecording,
                    enabled = state.isConnected && !state.guidedTestRunning && !state.quickScanRunning,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (state.isRecording) AppError else AppPrimary)
                ) {
                    Text(if (state.isRecording) "Остановить" else "Начать запись")
                }
                Text("Сохранено ${state.samples.size} свежих точек. Stale отброшено: ${state.dataQuality.staleSamplesSuppressed}.", color = AppMuted, style = MaterialTheme.typography.bodySmall)
            }
        }

        item {
            ModernCard(title = "Прогретый тест 60 / 30 / 30") {
                Text(state.guidedTestStage.instruction, color = AppMuted)
                if (state.guidedTestRunning) {
                    Text("${state.guidedSecondsRemaining} сек", style = MaterialTheme.typography.headlineSmall, color = AppPrimary)
                    OutlinedButton(onClick = onCancelGuided, modifier = Modifier.fillMaxWidth()) { Text("Остановить тест") }
                } else {
                    OutlinedButton(
                        onClick = onStartGuided,
                        enabled = state.isConnected && !state.isRecording && !state.quickScanRunning,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Запустить тест") }
                }
            }
        }

        item {
            ModernCard(title = "Фаза записи") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DiagnosticPhase.entries) { phase ->
                        FilterChip(
                            selected = state.phase == phase,
                            onClick = { onPhase(phase) },
                            enabled = !state.guidedTestRunning,
                            label = { Text(phase.title) }
                        )
                    }
                }
            }
        }

        if (state.liveValues.isEmpty()) {
            item { EmptyState("Пока нет live data", "Подключите адаптер и начните запись.") }
        } else {
            item { Text("Все параметры", style = MaterialTheme.typography.titleMedium, color = AppMuted) }
            items(state.liveValues.values.sortedBy { it.label }, key = { it.key }) { value ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(value.label, fontWeight = FontWeight.Medium)
                            val age = value.ageMs()
                            Text(
                                if (age < 2_000) "свежее • ${value.rawCommand}" else "возраст ${age / 1000}с • ${value.rawCommand}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (age < 5_000) AppMuted else AppWarning
                            )
                        }
                        Text("${formatValue(value.value)} ${value.unit}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            TextButton(onClick = onClear, enabled = !state.isRecording && !state.guidedTestRunning, modifier = Modifier.fillMaxWidth()) {
                Text("Очистить текущую live-сессию")
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, color = AppMuted, style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(value, style = MaterialTheme.typography.headlineSmall)
                Text(unit, color = AppMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ErrorsScreen(state: DiagnosticUiState, onRefreshDtc: () -> Unit) {
    val findings = LocalDiagnosticEngine.analyze(state)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ModernCard(title = "Статус чтения") {
                KeyValue("Confirmed", state.dataQuality.dtc.confirmed.title)
                KeyValue("Pending", state.dataQuality.dtc.pending.title)
                KeyValue("Permanent", state.dataQuality.dtc.permanent.title)
                KeyValue("Freeze frame", state.dataQuality.freezeFrame.title)
                OutlinedButton(
                    onClick = onRefreshDtc,
                    enabled = state.isConnected && !state.quickScanRunning && !state.isRecording && !state.guidedTestRunning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Повторно считать DTC") }
            }
        }
        if (state.dtcs.isEmpty()) {
            item {
                EmptyState(
                    if (state.dataQuality.dtc.confirmed == ReadStatus.EMPTY) "DTC не обнаружены" else "DTC пока не подтверждены",
                    if (state.dataQuality.dtc.confirmed == ReadStatus.EMPTY) "ЭБУ ответил, список confirmed пуст." else "Пустой список не трактуется как отсутствие ошибок."
                )
            }
        } else {
            items(state.dtcs, key = { "${it.status}-${it.code}" }) { dtc -> DtcCard(dtc) }
        }
        if (findings.isNotEmpty()) {
            item { Text("Локальный анализ", style = MaterialTheme.typography.titleMedium, color = AppMuted) }
            items(findings, key = { "${it.severity}-${it.title}" }) { FindingCard(it) }
        }
        if (state.freezeFrame.values.isNotEmpty()) {
            item {
                ModernCard(title = "Freeze frame") {
                    state.freezeFrame.triggeredBy?.let { KeyValue("DTC", it) }
                    state.freezeFrame.values.forEach { (key, value) -> KeyValue(key, formatValue(value)) }
                }
            }
        }
    }
}

@Composable
private fun DtcCard(dtc: DtcEntry) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(dtc.code, style = MaterialTheme.typography.titleLarge, color = if (dtc.status == "confirmed") AppError else AppWarning)
                Text(dtc.status, color = AppMuted, style = MaterialTheme.typography.labelMedium)
            }
            Text(dtc.description, color = Color(0xFFD6E0E7))
        }
    }
}

@Composable
private fun DtcCompactRow(dtc: DtcEntry) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Text(dtc.code, fontWeight = FontWeight.Bold, color = AppError)
        Text(dtc.description, modifier = Modifier.weight(1f), color = Color(0xFFD6E0E7), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TerminalScreen(state: DiagnosticUiState, onCommand: (String) -> Unit, onSend: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ModernCard(title = "Raw OBD / AT") {
            Text("Экспертный инструмент. Команды отправляются напрямую адаптеру.", color = AppWarning, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = state.terminalCommand,
                onValueChange = onCommand,
                label = { Text("Команда") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = onSend, enabled = state.isConnected && !state.isRecording && !state.guidedTestRunning && !state.quickScanRunning, modifier = Modifier.fillMaxWidth()) {
                Text("Отправить")
            }
            SelectionContainer { Text(state.terminalResponse.ifBlank { "—" }, fontFamily = FontFamily.Monospace) }
        }
        Text("Последние raw-сообщения", color = AppMuted, style = MaterialTheme.typography.labelLarge)
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(state.rawLog.takeLast(250).reversed()) { entry ->
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface) {
                    Text(
                        "[${entry.direction}] ${entry.text.replace("\r", " ").replace("\n", " ")}",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun AiScreen(
    state: DiagnosticUiState,
    onAudience: (DiagnosticAudience) -> Unit,
    onApiKey: (String) -> Unit,
    onCheckKey: () -> Unit,
    onModel: (String) -> Unit,
    onAnalyze: () -> Unit,
    onTroubleshoot: () -> Unit,
    onClear: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF182D45), Color(0xFF12382E))))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("AI Diagnostic Agent", style = MaterialTheme.typography.titleLarge)
                    Text("Диагноз, разбор проблем связи и Vehicle Package. Прямой xAI API пока остаётся экспериментальным.", color = Color(0xFFC6D8E4))
                }
            }
        }
        item {
            ModernCard(title = "Режим") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(DiagnosticAudience.entries) { audience ->
                        FilterChip(
                            selected = state.aiAudience == audience,
                            onClick = { onAudience(audience) },
                            enabled = !state.grokLoading,
                            label = { Text(audience.title) }
                        )
                    }
                }
            }
        }
        item {
            ModernCard(title = "xAI / Grok") {
                OutlinedTextField(
                    value = state.grokApiKey,
                    onValueChange = onApiKey,
                    label = { Text("API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.grokLoading
                )
                Button(
                    onClick = onCheckKey,
                    enabled = state.grokApiKey.isNotBlank() && !state.grokLoading,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (state.grokLoading && state.grokModels.isEmpty()) "Проверяю…" else "Проверить ключ") }
                KeyValue("Статус", state.grokKeyStatus)
                state.grokError?.let { Text(it, color = AppError, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (state.grokModels.isNotEmpty()) {
            item {
                ModernCard(title = "Модель") {
                    OutlinedTextField(
                        value = state.grokSelectedModel,
                        onValueChange = onModel,
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.grokLoading
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.grokModels, key = { it }) { model ->
                            FilterChip(selected = state.grokSelectedModel == model, onClick = { onModel(model) }, label = { Text(model, maxLines = 1) })
                        }
                    }
                }
            }
        }
        item {
            ModernCard(title = "Запуск") {
                Button(
                    onClick = onAnalyze,
                    enabled = !state.grokLoading && state.grokApiKey.isNotBlank() && state.grokSelectedModel.isNotBlank() &&
                        (state.dtcs.isNotEmpty() || state.samples.isNotEmpty() || state.liveValues.isNotEmpty()),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Диагностировать") }
                OutlinedButton(
                    onClick = onTroubleshoot,
                    enabled = !state.grokLoading && state.grokApiKey.isNotBlank() && state.grokSelectedModel.isNotBlank() && state.isConnected,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Разобрать связь / протокол") }
                Text("AI не выполняет активные тесты, кодирование и случайные команды из интернета.", color = AppMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state.grokDiagnosis.isNotBlank()) {
            item {
                ModernCard(title = "Ответ") {
                    SelectionContainer { Text(state.grokDiagnosis) }
                    if (state.grokUsage.totalTokens != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        KeyValue("Токены", state.grokUsage.totalTokens.toString())
                    }
                }
            }
        }
        item { TextButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Очистить AI-сессию") } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportScreen(
    state: DiagnosticUiState,
    symptomOptions: List<Pair<String, String>>,
    onToggleSymptom: (String) -> Unit,
    onNotes: (String) -> Unit,
    onVehicleField: (String, String) -> Unit,
    onSensitive: (Boolean) -> Unit,
    onExport: () -> Unit,
    onErrors: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val findings = LocalDiagnosticEngine.analyze(state)
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF12372F), Color(0xFF12263A))))
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Отчёт сессии", style = MaterialTheme.typography.headlineSmall)
                Text("${state.samples.size} live-точек  •  ${state.dtcs.size} DTC  •  ${state.rawLog.size} raw-записей", color = Color(0xFFC6D8E4))
                state.vehiclePackage?.let { Text(it.title, color = AppPrimary, style = MaterialTheme.typography.labelLarge) }
            }
        }

        if (state.dtcs.isNotEmpty() || findings.isNotEmpty()) {
            ModernCard(title = "Краткий результат") {
                state.dtcs.filter { it.status == "confirmed" }.take(4).forEach { DtcCompactRow(it) }
                findings.take(3).forEach { finding ->
                    Text("• ${finding.title} (${finding.confidencePercent}%)", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = onErrors, modifier = Modifier.fillMaxWidth()) { Text("Подробный анализ") }
            }
        }

        ModernCard(title = "Автомобиль") {
            OutlinedTextField(value = state.vehicle.brand, onValueChange = { onVehicleField("brand", it) }, label = { Text("Марка") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = state.vehicle.model, onValueChange = { onVehicleField("model", it) }, label = { Text("Модель") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = state.vehicle.year, onValueChange = { onVehicleField("year", it) }, label = { Text("Год") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = state.vehicle.engine, onValueChange = { onVehicleField("engine", it) }, label = { Text("Двигатель") }, singleLine = true, modifier = Modifier.weight(1.6f))
            }
            OutlinedTextField(value = state.vehicle.mileageKm, onValueChange = { onVehicleField("mileage", it) }, label = { Text("Пробег, км") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            state.vin.takeIf { it.isNotBlank() }?.let { KeyValue("VIN", maskedVin(it)) }
        }

        ModernCard(title = "Симптомы") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                symptomOptions.forEach { (key, label) ->
                    FilterChip(
                        selected = key in state.selectedSymptoms,
                        onClick = { onToggleSymptom(key) },
                        label = { Text(label) }
                    )
                }
            }
            OutlinedTextField(
                value = state.notes,
                onValueChange = onNotes,
                label = { Text("Комментарий") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
        }

        ModernCard(title = "Конфиденциальность") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Полный VIN и Bluetooth MAC")
                    Text("По умолчанию маскируются в ZIP.", color = AppMuted, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = state.includeSensitiveIdentifiers, onCheckedChange = onSensitive)
            }
        }

        Button(
            onClick = onExport,
            modifier = Modifier.fillMaxWidth().height(60.dp),
            enabled = state.isConnected || state.samples.isNotEmpty() || state.rawLog.isNotEmpty(),
            shape = RoundedCornerShape(20.dp)
        ) { Text("Экспортировать ZIP", style = MaterialTheme.typography.titleMedium) }
        state.lastExportPath?.let { Text("ZIP сформирован и готов к отправке", color = AppPrimary, style = MaterialTheme.typography.bodySmall) }
        SafetyNote()
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun ModernCard(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            content()
        }
    }
}

@Composable
private fun FindingCard(finding: DiagnosticFinding) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(finding.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${finding.confidencePercent}%", color = AppPrimary, fontWeight = FontWeight.Bold)
            }
            Text(finding.severity.title, color = AppWarning, style = MaterialTheme.typography.labelMedium)
            Text(finding.evidence, color = Color(0xFFD4DEE5), style = MaterialTheme.typography.bodySmall)
            Text("Дальше: ${finding.nextStep}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun EmptyState(title: String, text: String) {
    ModernCard {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, color = AppMuted)
    }
}

@Composable
private fun SafetyNote() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF211D14)
    ) {
        Text(
            "Во время движения не работайте с телефоном. Эта alpha только читает данные и не выполняет адаптации, кодирование или активные тесты.",
            modifier = Modifier.padding(14.dp),
            color = Color(0xFFE8D8B3),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun StatusPill(state: DiagnosticUiState) {
    val (label, color) = when {
        state.isRecording -> "REC" to AppError
        state.isConnected -> "ONLINE" to AppPrimary
        else -> "OFFLINE" to AppMuted
    }
    Row(
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun KeyValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(label, color = AppMuted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Text(value, modifier = Modifier.weight(1.4f), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
    }
}

private fun connectionModeLabel(mode: ConnectionMode): String = when (mode) {
    ConnectionMode.DEMO -> "Демо"
    ConnectionMode.BLUETOOTH -> "Bluetooth"
    ConnectionMode.WIFI -> "Wi‑Fi"
    ConnectionMode.USB -> "USB"
}

private fun connectionReady(state: DiagnosticUiState): Boolean = when (state.connectionMode) {
    ConnectionMode.DEMO -> true
    ConnectionMode.BLUETOOTH -> state.permissionsGranted && !state.selectedDeviceAddress.isNullOrBlank()
    ConnectionMode.WIFI -> state.wifiHost.isNotBlank() && state.wifiPort.toIntOrNull() != null
    ConnectionMode.USB -> state.selectedUsbDeviceId != null && state.usbDevices.firstOrNull { it.deviceId == state.selectedUsbDeviceId }?.hasPermission == true
}

private fun maskAddress(address: String): String = address.takeLast(8).padStart(address.length.coerceAtMost(8), '•')

private fun maskedVin(vin: String): String = when {
    vin.length <= 6 -> "••••••"
    else -> vin.take(3) + "••••••••" + vin.takeLast(4)
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1_000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}

private fun formatValue(value: Double): String = when {
    value % 1.0 == 0.0 -> value.toInt().toString()
    else -> "%.2f".format(value)
}
