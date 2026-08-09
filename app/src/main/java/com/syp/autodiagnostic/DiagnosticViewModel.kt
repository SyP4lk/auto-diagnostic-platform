package com.syp.autodiagnostic

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

class DiagnosticViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(DiagnosticUiState())
    val state: StateFlow<DiagnosticUiState> = _state.asStateFlow()

    private var transport: ObdTransport? = null
    private var recordingJob: Job? = null
    private var guidedTestJob: Job? = null
    private val pollCycle = AtomicInteger(0)
    private val commandMutex = Mutex()
    private val pidTimeoutCounts = mutableMapOf<Int, Int>()
    private val pidProbeBusErrors = mutableMapOf<Int, Int>()
    private var consecutiveFailedPollCycles = 0
    private var lastRecoveryAttemptMs = 0L
    private val aiProvider: AiDiagnosticProvider = GrokApiClient()
    private val preferences by lazy {
        getApplication<Application>().getSharedPreferences("autodiag", Context.MODE_PRIVATE)
    }

    val symptomOptions = listOf(
        "check_engine" to "Горит Check Engine",
        "flashing_check_engine" to "Check Engine мигает",
        "rough_idle" to "Неровный холостой ход",
        "hard_cold_start" to "Плохо заводится на холодную",
        "hard_hot_start" to "Плохо заводится на горячую",
        "loss_of_power" to "Потеря мощности",
        "high_fuel_consumption" to "Повышенный расход топлива",
        "fuel_smell" to "Запах топлива",
        "stalls" to "Двигатель глохнет"
    )

    init {
        val app = getApplication<Application>()
        val manager = app.getSystemService(BluetoothManager::class.java)
        val savedMode = runCatching {
            ConnectionMode.valueOf(preferences.getString("connectionMode", ConnectionMode.BLUETOOTH.name) ?: ConnectionMode.BLUETOOTH.name)
        }.getOrDefault(ConnectionMode.BLUETOOTH)
        val savedVehicle = VehicleInfo(
            brand = preferences.getString("vehicleBrand", "").orEmpty(),
            model = preferences.getString("vehicleModel", "").orEmpty(),
            year = preferences.getString("vehicleYear", "").orEmpty(),
            engine = preferences.getString("vehicleEngine", "").orEmpty(),
            mileageKm = preferences.getString("vehicleMileage", "").orEmpty()
        )
        _state.value = _state.value.copy(
            connectionMode = savedMode,
            vehicle = savedVehicle,
            selectedDeviceAddress = preferences.getString("bluetoothAddress", null),
            wifiHost = preferences.getString("wifiHost", _state.value.wifiHost) ?: _state.value.wifiHost,
            wifiPort = preferences.getString("wifiPort", _state.value.wifiPort) ?: _state.value.wifiPort,
            usbBaudRate = preferences.getString("usbBaudRate", _state.value.usbBaudRate) ?: _state.value.usbBaudRate,
            isBluetoothAvailable = manager?.adapter != null,
            permissionsGranted = hasBluetoothPermission(app),
            vehiclePackage = VehiclePackageResolver.resolve(savedVehicle, _state.value.vin)
        )
        if (_state.value.permissionsGranted) refreshBondedDevices()
        refreshUsbDevices()
    }

    fun setScreen(screen: AppScreen) {
        _state.value = _state.value.copy(screen = screen)
    }

    fun setConnectionMode(mode: ConnectionMode) {
        if (_state.value.isConnected) return
        val message = when (mode) {
            ConnectionMode.DEMO -> "Демо-режим работает без автомобиля"
            ConnectionMode.BLUETOOTH -> "Выберите заранее спаренный Bluetooth Classic ELM/VCI"
            ConnectionMode.WIFI -> "Подключитесь к Wi‑Fi сети адаптера и укажите его IP/порт"
            ConnectionMode.USB -> "Подключите USB/OTG адаптер, затем обновите список устройств"
        }
        _state.value = _state.value.copy(connectionMode = mode, statusMessage = message)
        preferences.edit().putString("connectionMode", mode.name).apply()
        when (mode) {
            ConnectionMode.BLUETOOTH -> refreshBondedDevices()
            ConnectionMode.USB -> refreshUsbDevices()
            else -> Unit
        }
    }

    fun setWifiHost(value: String) {
        if (_state.value.isConnected) return
        val normalized = value.trim()
        _state.value = _state.value.copy(wifiHost = normalized)
        preferences.edit().putString("wifiHost", normalized).apply()
    }

    fun setWifiPort(value: String) {
        if (_state.value.isConnected) return
        val normalized = value.filter { it.isDigit() }.take(5)
        _state.value = _state.value.copy(wifiPort = normalized)
        preferences.edit().putString("wifiPort", normalized).apply()
    }

    fun setUsbBaudRate(value: String) {
        if (_state.value.isConnected) return
        val normalized = value.filter { it.isDigit() }.take(7)
        _state.value = _state.value.copy(usbBaudRate = normalized)
        preferences.edit().putString("usbBaudRate", normalized).apply()
    }

    fun refreshUsbDevices() {
        val context = getApplication<Application>()
        val devices = runCatching { UsbSerialDeviceScanner.list(context) }.getOrDefault(emptyList())
        _state.value = _state.value.copy(
            usbDevices = devices,
            selectedUsbDeviceId = _state.value.selectedUsbDeviceId?.takeIf { id -> devices.any { it.deviceId == id } }
                ?: devices.firstOrNull()?.deviceId,
            statusMessage = if (_state.value.connectionMode == ConnectionMode.USB) {
                if (devices.isEmpty()) "Совместимые USB Serial устройства не найдены" else "Найдено USB Serial устройств: ${devices.size}"
            } else _state.value.statusMessage
        )
    }

    fun selectUsbDevice(deviceId: Int) {
        if (_state.value.isConnected) return
        _state.value = _state.value.copy(selectedUsbDeviceId = deviceId)
    }

    fun requestUsbPermission() {
        val context = getApplication<Application>()
        val selectedId = _state.value.selectedUsbDeviceId ?: return
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val device = manager.deviceList.values.firstOrNull { it.deviceId == selectedId } ?: run {
            _state.value = _state.value.copy(statusMessage = "USB-устройство больше не подключено")
            return
        }
        val intent = PendingIntent.getBroadcast(
            context,
            selectedId,
            Intent("${context.packageName}.USB_PERMISSION"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        manager.requestPermission(device, intent)
        _state.value = _state.value.copy(statusMessage = "Подтвердите доступ Android к USB-устройству")
        viewModelScope.launch {
            repeat(6) {
                delay(1_500)
                refreshUsbDevices()
                val selected = _state.value.usbDevices.firstOrNull { it.deviceId == selectedId }
                if (selected?.hasPermission == true) {
                    _state.value = _state.value.copy(statusMessage = "USB-доступ получен. Можно подключаться.")
                    return@launch
                }
            }
        }
    }

    fun setPermissionsGranted(granted: Boolean) {
        _state.value = _state.value.copy(
            permissionsGranted = granted,
            statusMessage = if (granted) "Разрешение Bluetooth получено" else "Разрешение Bluetooth не выдано"
        )
        if (granted) refreshBondedDevices()
    }

    @SuppressLint("MissingPermission")
    fun refreshBondedDevices() {
        val context = getApplication<Application>()
        if (!hasBluetoothPermission(context)) {
            _state.value = _state.value.copy(permissionsGranted = false)
            return
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val devices = adapter?.bondedDevices.orEmpty()
            .map { BondedDevice(it.name ?: "Без имени", it.address) }
            .sortedBy { it.name.lowercase() }
        val selected = _state.value.selectedDeviceAddress?.takeIf { address -> devices.any { it.address == address } }
            ?: devices.firstOrNull()?.address
        _state.value = _state.value.copy(
            bondedDevices = devices,
            selectedDeviceAddress = selected,
            statusMessage = if (devices.isEmpty()) {
                "Спаренные Bluetooth-устройства не найдены. Сначала добавьте адаптер в настройках Android."
            } else {
                "Найдено спаренных устройств: ${devices.size}"
            }
        )
    }

    fun selectDevice(address: String) {
        _state.value = _state.value.copy(selectedDeviceAddress = address)
        preferences.edit().putString("bluetoothAddress", address).apply()
    }

    fun connect() {
        if (_state.value.isConnecting || _state.value.isConnected) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isConnecting = true, statusMessage = "Подключение…")
            try {
                val snapshot = _state.value
                transport = when (snapshot.connectionMode) {
                    ConnectionMode.DEMO -> DemoObdTransport(::appendRawLog)
                    ConnectionMode.BLUETOOTH -> BluetoothClassicObdTransport(getApplication(), ::appendRawLog)
                    ConnectionMode.WIFI -> WifiTcpObdTransport(::appendRawLog)
                    ConnectionMode.USB -> UsbSerialObdTransport(getApplication(), ::appendRawLog)
                }
                val endpoint = when (snapshot.connectionMode) {
                    ConnectionMode.DEMO -> null
                    ConnectionMode.BLUETOOTH -> snapshot.selectedDeviceAddress
                    ConnectionMode.WIFI -> "${snapshot.wifiHost}:${snapshot.wifiPort}"
                    ConnectionMode.USB -> snapshot.selectedUsbDeviceId?.let { "$it@${snapshot.usbBaudRate}" }
                }
                transport!!.connect(endpoint)
                _state.value = _state.value.copy(
                    isConnected = true,
                    connectionLabel = transport!!.displayName,
                    ecuConnectionState = EcuConnectionState.UNKNOWN,
                    communicationMessage = "Адаптер подключён; ЭБУ ещё не проверен",
                    statusMessage = "Адаптер подключён. Выполняется инициализация…"
                )
                addEvent("connection", "Подключён ${transport!!.displayName}")
                initializeElm()
            } catch (error: Throwable) {
                transport = null
                _state.value = _state.value.copy(
                    isConnected = false,
                    statusMessage = "Ошибка подключения: ${error.message ?: error::class.simpleName}"
                )
                addEvent("error", "Ошибка подключения: ${error.message}")
            } finally {
                _state.value = _state.value.copy(isConnecting = false)
            }
        }
    }

    fun disconnect() {
        recordingJob?.cancel()
        guidedTestJob?.cancel()
        recordingJob = null
        guidedTestJob = null
        setRecordingForeground(false)
        viewModelScope.launch {
            runCatching { transport?.disconnect() }
            transport = null
            _state.value = _state.value.copy(
                isConnected = false,
                isRecording = false,
                recordingStartedAtMs = null,
                guidedTestRunning = false,
                connectionLabel = "Не подключено",
                ecuConnectionState = EcuConnectionState.UNKNOWN,
                communicationMessage = "",
                statusMessage = "Соединение закрыто"
            )
            addEvent("connection", "Соединение закрыто")
        }
    }

    private suspend fun initializeElm() {
        val reset = safeCommand("ATZ", 7_000)
        safeCommand("ATE0")
        safeCommand("ATL0")
        safeCommand("ATS1")
        safeCommand("ATH0")
        safeCommand("ATSP0")
        val version = safeCommand("ATI").cleanElmText()
        val protocol = safeCommand("ATDP").cleanElmText()
        val protocolNumber = ObdParser.parseProtocolNumber(safeCommand("ATDPN")) ?: "—"
        val voltageResponse = safeCommand("ATRV")
        val elapsed = _state.value.rawLog.mapNotNull { it.elapsedMs }
        val average = if (elapsed.isEmpty()) 0L else elapsed.average().toLong()
        _state.value = _state.value.copy(
            adapterInfo = AdapterInfo(
                name = transport?.displayName ?: "ELM327",
                version = version.ifBlank { reset.cleanElmText() },
                protocol = protocol,
                protocolNumber = protocolNumber,
                voltage = ObdParser.parseVoltage(voltageResponse),
                averageResponseMs = average,
                timeouts = _state.value.adapterInfo.timeouts,
                invalidResponses = _state.value.adapterInfo.invalidResponses
            ),
            statusMessage = "Инициализация завершена. Можно запускать сканирование."
        )
        addEvent("adapter", "ELM инициализирован: $version, $protocol, protocol=$protocolNumber")
    }


    fun runProtocolScan() {
        if (!_state.value.isConnected || _state.value.protocolScanRunning || _state.value.quickScanRunning || _state.value.isRecording || _state.value.guidedTestRunning) return
        viewModelScope.launch {
            _state.value = _state.value.copy(
                protocolScanRunning = true,
                protocolProbeResults = emptyList(),
                statusMessage = "Проверяю OBD-протоколы. Это может занять до минуты…"
            )
            val results = mutableListOf<ProtocolProbeResult>()
            try {
                for (definition in ElmProtocolCatalog.passengerObd) {
                    val setResult = commandResult("ATSP${definition.number}", attempts = 1)
                    if (!setResult.isSuccess) {
                        results += ProtocolProbeResult(
                            protocolNumber = definition.number,
                            protocolName = definition.title,
                            status = setResult.status,
                            responsePreview = setResult.response?.cleanElmText().orEmpty().take(120)
                        )
                        _state.value = _state.value.copy(protocolProbeResults = results.toList())
                        continue
                    }
                    val started = System.currentTimeMillis()
                    val probe = commandResult(definition.testCommand, timeoutMs = 5_500, attempts = 1)
                    val elapsed = System.currentTimeMillis() - started
                    results += ProtocolProbeResult(
                        protocolNumber = definition.number,
                        protocolName = definition.title,
                        status = probe.status,
                        elapsedMs = elapsed,
                        responsePreview = probe.response?.cleanElmText().orEmpty().take(160)
                    )
                    _state.value = _state.value.copy(protocolProbeResults = results.toList())
                }

                val best = results.firstOrNull { it.status == CommandStatus.SUCCESS }
                if (best != null) {
                    commandResult("ATSP${best.protocolNumber}", attempts = 1)
                    commandResult("0100", timeoutMs = 8_000, attempts = 1)
                    val protocol = commandResult("ATDP", attempts = 1).response?.cleanElmText().orEmpty()
                    val number = commandResult("ATDPN", attempts = 1).response?.let(ObdParser::parseProtocolNumber) ?: best.protocolNumber
                    val marked = results.map { it.copy(selected = it.protocolNumber == best.protocolNumber) }
                    _state.value = _state.value.copy(
                        protocolProbeResults = marked,
                        adapterInfo = _state.value.adapterInfo.copy(
                            protocol = protocol.ifBlank { best.protocolName },
                            protocolNumber = number
                        ),
                        ecuConnectionState = EcuConnectionState.CONNECTED,
                        communicationMessage = "Рабочий OBD-протокол найден: ${best.protocolName}",
                        statusMessage = "Протокол найден: ${best.protocolName}"
                    )
                    addEvent("protocol_scan", "Выбран ${best.protocolNumber}: ${best.protocolName}")
                } else {
                    commandResult("ATSP0", attempts = 1)
                    _state.value = _state.value.copy(
                        ecuConnectionState = EcuConnectionState.LOST,
                        communicationMessage = "Ни один стандартный passenger OBD-II протокол не подтвердился",
                        statusMessage = "Рабочий стандартный OBD-II протокол не найден"
                    )
                    addEvent("protocol_scan", "Стандартный OBD-II протокол не найден")
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                commandResult("ATSP0", attempts = 1)
                _state.value = _state.value.copy(statusMessage = "Ошибка сканирования протоколов: ${error.message}")
                addEvent("protocol_scan_error", error.message ?: "unknown")
            } finally {
                _state.value = _state.value.copy(protocolScanRunning = false)
            }
        }
    }

    fun runQuickScan() {
        if (!_state.value.isConnected || _state.value.quickScanRunning || _state.value.isRecording || _state.value.guidedTestRunning) return
        viewModelScope.launch { performQuickScan() }
    }

    private suspend fun performQuickScan(): Boolean {
        if (!_state.value.isConnected || _state.value.quickScanRunning || _state.value.guidedTestRunning) return false
        _state.value = _state.value.copy(
            quickScanRunning = true,
            statusMessage = "Читаю данные автомобиля…",
            dtcs = emptyList(),
            freezeFrame = FreezeFrameData(),
            dataQuality = DataQualityState(
                staleSamplesSuppressed = _state.value.dataQuality.staleSamplesSuppressed,
                rawLogTruncated = _state.value.dataQuality.rawLogTruncated
            )
        )
        val warnings = mutableListOf<String>()
        return try {
            val pids = mutableSetOf<Int>()
            val first = commandResult("0100", timeoutMs = 12_000, attempts = 2, retryDelayMs = 350)
            val pidDiscoveryStatus = if (first.isSuccess) {
                consecutiveFailedPollCycles = 0
                _state.value = _state.value.copy(
                    ecuConnectionState = EcuConnectionState.CONNECTED,
                    communicationMessage = "ЭБУ отвечает на стандартные OBD-II запросы"
                )
                pids += ObdParser.parseSupportedPids(first.response.orEmpty(), 0x00)
                if (0x20 in pids) {
                    val second = commandResult("0120", attempts = 2)
                    if (second.isSuccess) pids += ObdParser.parseSupportedPids(second.response.orEmpty(), 0x20)
                    else warnings += "Не удалось считать блок supported PID 0x21–0x40"
                }
                if (0x40 in pids) {
                    val third = commandResult("0140", attempts = 2)
                    if (third.isSuccess) pids += ObdParser.parseSupportedPids(third.response.orEmpty(), 0x40)
                    else warnings += "Не удалось считать блок supported PID 0x41–0x60"
                }
                ReadStatus.SUCCESS
            } else {
                _state.value = _state.value.copy(
                    ecuConnectionState = if (first.status == CommandStatus.BUS_ERROR) EcuConnectionState.LOST else EcuConnectionState.DEGRADED,
                    communicationMessage = "Стандартный OBD-II запрос 0100 не получил надёжного ответа"
                )
                warnings += "Список supported PID не считан после ${first.attempts} попыток; live data будет определяться пробными запросами и кэшироваться."
                ReadStatus.FAILED
            }

            val availability = PidCatalog.live.associate { definition ->
                definition.pid to when {
                    pidDiscoveryStatus == ReadStatus.SUCCESS && definition.pid in pids -> PidAvailability.SUPPORTED
                    pidDiscoveryStatus == ReadStatus.SUCCESS -> PidAvailability.UNSUPPORTED
                    else -> PidAvailability.UNKNOWN
                }
            }.toMutableMap()
            availability[0x03] = when {
                pidDiscoveryStatus == ReadStatus.SUCCESS && 0x03 in pids -> PidAvailability.SUPPORTED
                pidDiscoveryStatus == ReadStatus.SUCCESS -> PidAvailability.UNSUPPORTED
                else -> PidAvailability.UNKNOWN
            }

            val protocolResponse = commandResult("ATDP")
            val protocolNumberResponse = commandResult("ATDPN")
            val resolvedProtocol = protocolResponse.response?.cleanElmText().orEmpty()
                .ifBlank { _state.value.adapterInfo.protocol }
            val resolvedProtocolNumber = protocolNumberResponse.response
                ?.let(ObdParser::parseProtocolNumber)
                ?: _state.value.adapterInfo.protocolNumber
            _state.value = _state.value.copy(
                adapterInfo = _state.value.adapterInfo.copy(
                    protocol = resolvedProtocol,
                    protocolNumber = resolvedProtocolNumber
                )
            )

            val vinResult = commandResult("0902", timeoutMs = 6_000, attempts = 2)
            val vin = if (vinResult.isSuccess) ObdParser.parseVin(vinResult.response.orEmpty()).orEmpty() else ""
            val vinStatus = when {
                vinResult.isSuccess && vin.isNotBlank() -> ReadStatus.SUCCESS
                vinResult.isSuccess || vinResult.status == CommandStatus.NO_DATA -> ReadStatus.EMPTY
                vinResult.status == CommandStatus.UNSUPPORTED -> ReadStatus.UNSUPPORTED
                else -> ReadStatus.FAILED
            }
            if (vinStatus == ReadStatus.FAILED) warnings += "VIN не удалось считать"

            val monitorResult = commandResult("0101", attempts = 2)
            val parsedMonitor = if (monitorResult.isSuccess) ObdParser.parseMonitorStatus(monitorResult.response.orEmpty()) else null
            val monitorStatus = when {
                parsedMonitor != null -> ReadStatus.SUCCESS
                monitorResult.status == CommandStatus.UNSUPPORTED -> ReadStatus.UNSUPPORTED
                else -> ReadStatus.FAILED
            }
            if (monitorStatus == ReadStatus.FAILED) warnings += "Статус MIL/DTC count не считан; значение 0 не следует трактовать как отсутствие ошибок."
            val monitor = parsedMonitor ?: MonitorStatus()

            val isCan = ObdParser.isCanProtocol(resolvedProtocolNumber)
            val dtcSnapshot = readDtcSnapshot(isCan, monitor.takeIf { monitorStatus == ReadStatus.SUCCESS }, warnings)

            val fuelStatus = when (availability[0x03] ?: PidAvailability.UNKNOWN) {
                PidAvailability.UNSUPPORTED -> FuelSystemStatus(primaryLabel = "PID 0103 не поддерживается")
                else -> {
                    val result = commandResult("0103", attempts = 2)
                    when {
                        result.isSuccess -> {
                            availability[0x03] = PidAvailability.SUPPORTED
                            ObdParser.parseFuelSystemStatus(result.response.orEmpty()) ?: FuelSystemStatus()
                        }
                        result.status == CommandStatus.NO_DATA || result.status == CommandStatus.UNSUPPORTED -> {
                            availability[0x03] = PidAvailability.UNSUPPORTED
                            FuelSystemStatus(primaryLabel = "PID 0103 не поддерживается")
                        }
                        else -> FuelSystemStatus(primaryLabel = "не удалось считать")
                    }
                }
            }

            val freezeResult = readFreezeFrame(pids)
            val completedAt = System.currentTimeMillis()
            val packageMatch = VehiclePackageResolver.resolve(_state.value.vehicle, vin)
            _state.value = _state.value.copy(
                supportedPids = pids,
                pidAvailability = availability,
                vin = vin,
                monitorStatus = monitor,
                fuelSystemStatus = fuelStatus,
                dtcs = dtcSnapshot.entries,
                freezeFrame = freezeResult.data,
                vehiclePackage = packageMatch,
                dataQuality = DataQualityState(
                    pidDiscovery = pidDiscoveryStatus,
                    monitor = monitorStatus,
                    vin = vinStatus,
                    freezeFrame = freezeResult.status,
                    dtc = dtcSnapshot.state,
                    warnings = warnings.distinct(),
                    lastQuickScanAtMs = completedAt,
                    staleSamplesSuppressed = _state.value.dataQuality.staleSamplesSuppressed,
                    rawLogTruncated = _state.value.dataQuality.rawLogTruncated
                ),
                statusMessage = if (warnings.isEmpty()) {
                    "Быстрое сканирование завершено"
                } else {
                    "Сканирование завершено с предупреждениями: ${warnings.size}"
                }
            )
            pollLiveOnce(saveSample = true, forceSlow = true)
            addEvent("scan", "Сканирование завершено: ${dtcSnapshot.entries.size} DTC; warnings=${warnings.size}; package=${packageMatch.packageId}")
            true
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val quality = _state.value.dataQuality
            _state.value = _state.value.copy(
                statusMessage = "Сканирование завершилось ошибкой: ${error.message}",
                dataQuality = quality.copy(warnings = (quality.warnings + "Критическая ошибка Quick Scan: ${error.message}").distinct())
            )
            addEvent("error", "Ошибка сканирования: ${error.message}")
            false
        } finally {
            _state.value = _state.value.copy(quickScanRunning = false)
        }
    }

    private data class DtcSnapshot(val entries: List<DtcEntry>, val state: DtcReadState)
    private data class FreezeReadResult(val data: FreezeFrameData, val status: ReadStatus)

    private suspend fun readDtcSnapshot(
        isCan: Boolean,
        monitor: MonitorStatus?,
        warnings: MutableList<String> = mutableListOf()
    ): DtcSnapshot {
        val now = System.currentTimeMillis()
        val all = mutableListOf<DtcEntry>()

        fun statusFor(result: ObdCommandResult, parsed: List<DtcEntry>): ReadStatus = when {
            result.isSuccess && parsed.isNotEmpty() -> ReadStatus.SUCCESS
            result.isSuccess -> ReadStatus.EMPTY
            result.status == CommandStatus.NO_DATA -> ReadStatus.EMPTY
            result.status == CommandStatus.UNSUPPORTED -> ReadStatus.UNSUPPORTED
            else -> ReadStatus.FAILED
        }

        val confirmedResult = commandResult("03", attempts = 2)
        val confirmed = if (confirmedResult.isSuccess) {
            ObdParser.parseDtcs(
                response = confirmedResult.response.orEmpty(),
                responseMode = 0x43,
                status = "confirmed",
                hasCountByte = isCan,
                expectedCount = monitor?.confirmedDtcCount
            )
        } else emptyList()
        val confirmedStatus = statusFor(confirmedResult, confirmed)
        if (confirmedStatus == ReadStatus.FAILED) warnings += "Confirmed DTC не считаны"
        all += confirmed

        val pendingResult = commandResult("07", attempts = 2)
        val pending = if (pendingResult.isSuccess) {
            ObdParser.parseDtcs(pendingResult.response.orEmpty(), 0x47, "pending", hasCountByte = isCan)
        } else emptyList()
        val pendingStatus = statusFor(pendingResult, pending)
        if (pendingStatus == ReadStatus.FAILED) warnings += "Pending DTC не считаны"
        all += pending

        val permanentResult = commandResult("0A", attempts = 1)
        val permanentNegativeResponse = permanentResult.isSuccess && ObdParser.isNegativeResponse(permanentResult.response.orEmpty())
        val permanent = if (permanentResult.isSuccess && !permanentNegativeResponse) {
            ObdParser.parseDtcs(permanentResult.response.orEmpty(), 0x4A, "permanent", hasCountByte = isCan)
        } else emptyList()
        val permanentStatus = when {
            permanentNegativeResponse -> ReadStatus.UNSUPPORTED
            permanentResult.isSuccess && permanent.isNotEmpty() -> ReadStatus.SUCCESS
            permanentResult.isSuccess || permanentResult.status == CommandStatus.NO_DATA -> ReadStatus.EMPTY
            permanentResult.status == CommandStatus.UNSUPPORTED -> ReadStatus.UNSUPPORTED
            else -> ReadStatus.FAILED
        }
        // Mode 0A отсутствует на части старых автомобилей; это не повод считать весь scan проваленным.
        if (permanentStatus == ReadStatus.FAILED) warnings += "Permanent DTC не считаны"
        all += permanent

        return DtcSnapshot(
            entries = all.distinctBy { it.code to it.status },
            state = DtcReadState(
                confirmed = confirmedStatus,
                pending = pendingStatus,
                permanent = permanentStatus,
                lastReadAtMs = now
            )
        )
    }

    fun refreshDtcsAfterSession() {
        if (!_state.value.isConnected || _state.value.quickScanRunning || _state.value.isRecording || _state.value.guidedTestRunning) return
        viewModelScope.launch { refreshDtcsAfterSessionInternal("ручной повторный запрос") }
    }

    private suspend fun refreshDtcsAfterSessionInternal(reason: String) {
        // После поездки AUTO protocol уже должен быть определён адаптером. Обновляем ATDP/ATDPN,
        // чтобы CAN DTC не были разобраны как старый протокол с другой раскладкой байтов.
        val protocolResult = commandResult("ATDP", attempts = 1)
        val protocolNumberResult = commandResult("ATDPN", attempts = 1)
        val resolvedProtocol = protocolResult.response?.cleanElmText().orEmpty().ifBlank { _state.value.adapterInfo.protocol }
        val resolvedProtocolNumber = protocolNumberResult.response?.let(ObdParser::parseProtocolNumber)
            ?: _state.value.adapterInfo.protocolNumber
        _state.value = _state.value.copy(
            adapterInfo = _state.value.adapterInfo.copy(
                protocol = resolvedProtocol,
                protocolNumber = resolvedProtocolNumber
            )
        )
        val isCan = ObdParser.isCanProtocol(resolvedProtocolNumber)
        val warnings = mutableListOf<String>()

        val monitorResult = commandResult("0101", attempts = 2)
        val monitor = if (monitorResult.isSuccess) ObdParser.parseMonitorStatus(monitorResult.response.orEmpty()) else null
        val monitorStatus = if (monitor != null) ReadStatus.SUCCESS else ReadStatus.FAILED
        val dtcSnapshot = readDtcSnapshot(isCan, monitor, warnings)
        val quality = _state.value.dataQuality
        val previous = _state.value
        val mergedDtcs = mergeDtcByReadState(previous.dtcs, dtcSnapshot.entries, dtcSnapshot.state)
        _state.value = previous.copy(
            monitorStatus = monitor ?: previous.monitorStatus,
            dtcs = mergedDtcs,
            dataQuality = quality.copy(
                monitor = monitorStatus,
                dtc = dtcSnapshot.state,
                warnings = (quality.warnings + warnings).distinct()
            ),
            statusMessage = if (dtcSnapshot.state.anyFailed) {
                "Повторное чтение DTC завершено не полностью; предыдущие значения не затёрты"
            } else {
                "DTC повторно считаны после сессии"
            }
        )
        addEvent("dtc_rescan", "$reason: ${dtcSnapshot.entries.size} DTC")
    }


    private fun mergeDtcByReadState(
        previous: List<DtcEntry>,
        fresh: List<DtcEntry>,
        readState: DtcReadState
    ): List<DtcEntry> {
        fun statusForName(name: String): ReadStatus = when (name) {
            "confirmed" -> readState.confirmed
            "pending" -> readState.pending
            "permanent" -> readState.permanent
            else -> ReadStatus.FAILED
        }
        val preserved = previous.filter { entry -> statusForName(entry.status) == ReadStatus.FAILED }
        return (preserved + fresh).distinctBy { it.code to it.status }
    }

    private suspend fun readFreezeFrame(mode01Pids: Set<Int>): FreezeReadResult {
        val raw = linkedMapOf<String, String>()
        val values = linkedMapOf<String, Double>()

        val dtcResult = commandResult("020200", attempts = 2)
        dtcResult.response?.let { raw["020200"] = it }
        val triggering = if (dtcResult.isSuccess) ObdParser.parseFreezeTrigger(dtcResult.response.orEmpty()) else null
        if (!dtcResult.isSuccess) {
            val status = when (dtcResult.status) {
                CommandStatus.NO_DATA -> ReadStatus.EMPTY
                CommandStatus.UNSUPPORTED -> ReadStatus.UNSUPPORTED
                else -> ReadStatus.FAILED
            }
            return FreezeReadResult(FreezeFrameData(rawResponses = raw), status)
        }

        val supportedResult = commandResult("020000", attempts = 1)
        supportedResult.response?.let { raw["020000"] = it }
        val supportedMode02 = if (supportedResult.isSuccess) {
            ObdParser.parseSupportedPids(
                response = supportedResult.response.orEmpty(),
                basePid = 0x00,
                responseMode = 0x42,
                extraBytesAfterPid = 1
            )
        } else emptySet()

        val conservativeFallback = setOf(0x05, 0x06, 0x07, 0x0B, 0x0C)
        val selectedPids = if (supportedMode02.isNotEmpty()) {
            supportedMode02
        } else {
            conservativeFallback.intersect(mode01Pids)
        }

        PidCatalog.live
            .filter { it.pid in selectedPids }
            .forEach { definition ->
                val command = "02%02X00".format(definition.pid)
                val result = commandResult(command, attempts = 1)
                result.response?.let { raw[command] = it }
                if (result.isSuccess) {
                    ObdParser.parseFreezeLive(definition, result.response.orEmpty())?.let { values[it.key] = it.value }
                }
            }

        val data = FreezeFrameData(
            triggeredBy = triggering,
            values = values,
            rawResponses = raw,
            supportedPids = supportedMode02
        )
        val status = when {
            triggering != null || values.isNotEmpty() -> ReadStatus.SUCCESS
            else -> ReadStatus.EMPTY
        }
        return FreezeReadResult(data, status)
    }

    fun toggleRecording() {
        if (_state.value.guidedTestRunning) return
        if (_state.value.isRecording) {
            stopRecording()
            return
        }
        if (!_state.value.isConnected || recordingJob != null || _state.value.quickScanRunning) return
        viewModelScope.launch {
            if (_state.value.dataQuality.lastQuickScanAtMs == null) {
                _state.value = _state.value.copy(statusMessage = "Проверяю автомобиль перед записью…")
                val ok = performQuickScan()
                if (!ok && _state.value.isConnected) {
                    addEvent("scan_warning", "Quick Scan не завершён надёжно; запись продолжена для сбора raw-данных")
                    _state.value = _state.value.copy(
                        statusMessage = "Базовый скан неполный. Запись всё равно запускается для диагностики связи."
                    )
                }
                if (!_state.value.isConnected) return@launch
            }
            startRecordingInternal()
        }
    }

    private fun startRecordingInternal() {
        if (!_state.value.isConnected || recordingJob != null || _state.value.quickScanRunning) return
        setRecordingForeground(true)
        _state.value = _state.value.copy(
            isRecording = true,
            recordingStartedAtMs = System.currentTimeMillis(),
            phase = DiagnosticPhase.DRIVING,
            statusMessage = "Запись диагностики идёт"
        )
        addEvent("recording", "Запись начата, фаза ${_state.value.phase.name}")
        recordingJob = viewModelScope.launch {
            try {
                while (true) {
                    pollLiveOnce(saveSample = true)
                    delay(100)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _state.value = _state.value.copy(statusMessage = "Запись остановлена из-за ошибки: ${error.message}")
                addEvent("error", "Ошибка записи: ${error.message}")
            } finally {
                _state.value = _state.value.copy(isRecording = false, recordingStartedAtMs = null)
                recordingJob = null
                if (!_state.value.guidedTestRunning) setRecordingForeground(false)
            }
        }
    }

    private fun stopRecording() {
        recordingJob?.cancel()
        recordingJob = null
        _state.value = _state.value.copy(
            isRecording = false,
            recordingStartedAtMs = null,
            statusMessage = "Запись остановлена. Проверяю ошибки после поездки…"
        )
        addEvent("recording", "Запись остановлена")
        if (_state.value.isConnected) {
            viewModelScope.launch {
                try {
                    refreshDtcsAfterSessionInternal("автоматически после остановки записи")
                } finally {
                    setRecordingForeground(false)
                }
            }
        } else {
            setRecordingForeground(false)
        }
    }

    fun startWarmEngineTest() {
        if (!_state.value.isConnected || _state.value.guidedTestRunning || _state.value.quickScanRunning) return
        if (_state.value.isRecording) return
        setRecordingForeground(true)
        guidedTestJob = viewModelScope.launch {
            try {
                if (_state.value.dataQuality.lastQuickScanAtMs == null) {
                    _state.value = _state.value.copy(statusMessage = "Перед guided test выполняю Quick Scan…")
                    val ok = performQuickScan()
                    if (!ok) return@launch
                }
                _state.value = _state.value.copy(
                    guidedTestRunning = true,
                    guidedTestStage = GuidedTestStage.CHECKING_TEMPERATURE,
                    guidedSecondsRemaining = 0,
                    statusMessage = "Проверяю температуру двигателя…"
                )
                pollLiveOnce(saveSample = false, forceSlow = true)
                val coolant = _state.value.liveValues["coolant_c"]?.value
                if (coolant == null) {
                    _state.value = _state.value.copy(
                        guidedTestRunning = false,
                        guidedTestStage = GuidedTestStage.NOT_STARTED,
                        statusMessage = "Не удалось считать температуру ОЖ. Выполните быстрое сканирование и попробуйте снова."
                    )
                    return@launch
                }
                if (coolant < 80.0) {
                    _state.value = _state.value.copy(
                        guidedTestRunning = false,
                        guidedTestStage = GuidedTestStage.NOT_STARTED,
                        statusMessage = "Двигатель прогрет только до ${coolant.toInt()} °C. Прогрейте минимум до 80 °C."
                    )
                    addEvent("guided_test", "Сценарий не запущен: coolant=$coolant °C")
                    return@launch
                }

                addEvent("guided_test", "Сценарий прогретого двигателя начат при $coolant °C")
                runGuidedStage(GuidedTestStage.IDLE_FIRST, DiagnosticPhase.IDLE, 60)
                runGuidedStage(GuidedTestStage.RPM_2500, DiagnosticPhase.RPM_2500, 30)
                runGuidedStage(GuidedTestStage.IDLE_FINAL, DiagnosticPhase.IDLE, 30)

                _state.value = _state.value.copy(
                    guidedTestRunning = false,
                    guidedTestStage = GuidedTestStage.COMPLETED,
                    guidedSecondsRemaining = 0,
                    statusMessage = "Сценарий завершён. Повторно читаю DTC…"
                )
                refreshDtcsAfterSessionInternal("автоматически после guided test")
                _state.value = _state.value.copy(statusMessage = "Сценарий прогретого двигателя завершён")
                addEvent("guided_test", "Сценарий прогретого двигателя завершён")
            } catch (error: Throwable) {
                if (error is CancellationException) {
                    _state.value = _state.value.copy(
                        guidedTestRunning = false,
                        guidedTestStage = GuidedTestStage.CANCELLED,
                        guidedSecondsRemaining = 0,
                        statusMessage = "Сценарий остановлен"
                    )
                    throw error
                }
                _state.value = _state.value.copy(
                    guidedTestRunning = false,
                    guidedTestStage = GuidedTestStage.CANCELLED,
                    guidedSecondsRemaining = 0,
                    statusMessage = "Ошибка сценария: ${error.message}"
                )
                addEvent("error", "Ошибка сценария: ${error.message}")
            } finally {
                guidedTestJob = null
                setRecordingForeground(false)
            }
        }
    }

    private suspend fun runGuidedStage(stage: GuidedTestStage, phase: DiagnosticPhase, seconds: Int) {
        _state.value = _state.value.copy(
            guidedTestStage = stage,
            phase = phase,
            guidedSecondsRemaining = seconds,
            statusMessage = stage.instruction
        )
        addEvent("guided_stage", "${stage.name}: ${stage.instruction}")
        val finishAt = System.currentTimeMillis() + seconds * 1_000L
        while (System.currentTimeMillis() < finishAt) {
            pollLiveOnce(saveSample = true)
            val remaining = ((finishAt - System.currentTimeMillis() + 999) / 1_000).toInt().coerceAtLeast(0)
            _state.value = _state.value.copy(guidedSecondsRemaining = remaining)
            delay(100)
        }
    }

    fun cancelWarmEngineTest() {
        guidedTestJob?.cancel()
        guidedTestJob = null
    }

    fun clearLiveSession() {
        if (_state.value.isRecording || _state.value.guidedTestRunning) return
        _state.value = _state.value.copy(
            samples = emptyList(),
            liveValues = emptyMap(),
            guidedTestStage = GuidedTestStage.NOT_STARTED,
            guidedSecondsRemaining = 0,
            statusMessage = "Данные live-сессии очищены"
        )
        pollCycle.set(0)
        addEvent("session", "Live-сессия очищена")
    }

    private suspend fun pollLiveOnce(saveSample: Boolean, forceSlow: Boolean = false) {
        val cycle = pollCycle.incrementAndGet()
        val querySlow = forceSlow || cycle % 5 == 0
        val availability = _state.value.pidAvailability.toMutableMap()
        val cachedValues = _state.value.liveValues.toMutableMap()
        val freshValues = linkedMapOf<String, LiveValue>()
        var freshFuelStatus: FuelSystemStatus? = null
        var ecuSuccesses = 0
        var communicationFailures = 0

        fun shouldQuery(pid: Int): Boolean = when (availability[pid] ?: PidAvailability.UNKNOWN) {
            PidAvailability.SUPPORTED -> true
            PidAvailability.UNSUPPORTED -> false
            PidAvailability.UNKNOWN -> true
        }

        if (shouldQuery(0x03)) {
            val result = commandResult("0103", attempts = 1)
            when {
                result.isSuccess -> {
                    ecuSuccesses++
                    availability[0x03] = PidAvailability.SUPPORTED
                    pidTimeoutCounts.remove(0x03)
                    pidProbeBusErrors.remove(0x03)
                    ObdParser.parseFuelSystemStatus(result.response.orEmpty())?.let {
                        freshFuelStatus = it
                        _state.value = _state.value.copy(fuelSystemStatus = it)
                    }
                }
                result.status == CommandStatus.NO_DATA || result.status == CommandStatus.UNSUPPORTED -> {
                    if ((availability[0x03] ?: PidAvailability.UNKNOWN) == PidAvailability.UNKNOWN) {
                        availability[0x03] = PidAvailability.UNSUPPORTED
                        addEvent("pid_unsupported", "PID 0103 не поддерживается; дальнейший опрос отключён")
                    }
                }
                result.status == CommandStatus.BUS_ERROR -> {
                    if ((availability[0x03] ?: PidAvailability.UNKNOWN) == PidAvailability.UNKNOWN) {
                        suppressUnknownPidAfterBusError(0x03, availability)
                    } else communicationFailures++
                }
                result.status == CommandStatus.TIMEOUT -> {
                    communicationFailures++
                    registerPidTimeout(0x03, availability)
                }
                result.status == CommandStatus.TRANSPORT_ERROR -> communicationFailures++
                else -> Unit
            }
        }

        val definitions = PidCatalog.live.filter { definition ->
            shouldQuery(definition.pid) && (definition.rate == PollRate.FAST || querySlow)
        }

        definitions.forEach { definition ->
            val result = commandResult(definition.command, attempts = 1)
            when {
                result.isSuccess -> {
                    ecuSuccesses++
                    availability[definition.pid] = PidAvailability.SUPPORTED
                    pidTimeoutCounts.remove(definition.pid)
                    pidProbeBusErrors.remove(definition.pid)
                    ObdParser.parseLive(definition, result.response.orEmpty())?.let { value ->
                        freshValues[value.key] = value
                        cachedValues[value.key] = value
                    }
                }
                result.status == CommandStatus.NO_DATA || result.status == CommandStatus.UNSUPPORTED -> {
                    if ((availability[definition.pid] ?: PidAvailability.UNKNOWN) == PidAvailability.UNKNOWN) {
                        availability[definition.pid] = PidAvailability.UNSUPPORTED
                        addEvent("pid_unsupported", "PID 0x%02X не поддерживается; дальнейший опрос отключён".format(definition.pid))
                    } else {
                        addEvent("pid_response_error", "PID 0x%02X временно не ответил; ранее поддержка была подтверждена".format(definition.pid))
                    }
                }
                result.status == CommandStatus.BUS_ERROR -> {
                    if ((availability[definition.pid] ?: PidAvailability.UNKNOWN) == PidAvailability.UNKNOWN) {
                        suppressUnknownPidAfterBusError(definition.pid, availability)
                    } else {
                        communicationFailures++
                    }
                }
                result.status == CommandStatus.TIMEOUT -> {
                    communicationFailures++
                    registerPidTimeout(definition.pid, availability)
                }
                result.status == CommandStatus.TRANSPORT_ERROR -> communicationFailures++
                else -> Unit
            }
        }

        if (forceSlow || cycle % 10 == 0) {
            val voltageResult = commandResult("ATRV", attempts = 1)
            if (voltageResult.isSuccess) {
                ObdParser.parseVoltageValue(voltageResult.response.orEmpty())?.let { voltage ->
                    val value = LiveValue(
                        key = "adapter_voltage",
                        label = "Напряжение на OBD-разъёме",
                        value = voltage,
                        unit = "В",
                        rawCommand = "ATRV"
                    )
                    freshValues[value.key] = value
                    cachedValues[value.key] = value
                    _state.value = _state.value.copy(
                        adapterInfo = _state.value.adapterInfo.copy(voltage = "%.2f V".format(voltage))
                    )
                }
            }
        }

        _state.value = _state.value.copy(
            pidAvailability = availability,
            liveValues = cachedValues
        )

        when {
            ecuSuccesses > 0 -> {
                if (_state.value.ecuConnectionState != EcuConnectionState.CONNECTED) {
                    addEvent("ecu_connection", "Связь с ЭБУ подтверждена после деградации")
                }
                consecutiveFailedPollCycles = 0
                _state.value = _state.value.copy(
                    ecuConnectionState = EcuConnectionState.CONNECTED,
                    communicationMessage = "Получены свежие OBD-данные"
                )
            }
            communicationFailures > 0 -> {
                consecutiveFailedPollCycles++
                val connectionState = if (consecutiveFailedPollCycles >= 3) EcuConnectionState.LOST else EcuConnectionState.DEGRADED
                _state.value = _state.value.copy(
                    ecuConnectionState = connectionState,
                    communicationMessage = "Нет свежих данных: ошибок связи в цикле $communicationFailures, подряд циклов $consecutiveFailedPollCycles"
                )
                if (consecutiveFailedPollCycles >= 3) attemptProtocolRecovery()
            }
        }

        if (freshValues.isNotEmpty()) {
            val fuel = freshFuelStatus
            val numericValues = freshValues.mapValues { it.value.value }.toMutableMap().apply {
                fuel?.primaryCode?.let { put("fuel_system_1_code", it.toDouble()) }
                fuel?.secondaryCode?.let { put("fuel_system_2_code", it.toDouble()) }
            }
            val textValues = buildMap {
                fuel?.let {
                    put("fuel_system_1_status", it.primaryLabel)
                    put("fuel_system_2_status", it.secondaryLabel)
                }
            }
            val sample = LiveSample(
                timestampMs = System.currentTimeMillis(),
                phase = _state.value.phase,
                values = numericValues,
                textValues = textValues
            )
            if (saveSample) {
                _state.value = _state.value.copy(samples = (_state.value.samples + sample).takeLast(20_000))
            }
        } else if (saveSample && cachedValues.isNotEmpty()) {
            val quality = _state.value.dataQuality
            _state.value = _state.value.copy(
                dataQuality = quality.copy(staleSamplesSuppressed = quality.staleSamplesSuppressed + 1)
            )
        }
    }

    private fun suppressUnknownPidAfterBusError(pid: Int, availability: MutableMap<Int, PidAvailability>) {
        val count = (pidProbeBusErrors[pid] ?: 0) + 1
        pidProbeBusErrors[pid] = count
        // В probe-режиме CAN ERROR может означать, что конкретный PID/режим не поддержан. После
        // первой ошибки исключаем неизвестный PID из этой сессии, но не штрафуем качество адаптера.
        availability[pid] = PidAvailability.UNSUPPORTED
        addEvent("pid_probe_unavailable", "PID 0x%02X дал BUS/CAN ERROR при первичной пробе и отключён для текущей сессии".format(pid))
    }

    private suspend fun attemptProtocolRecovery() {
        val now = System.currentTimeMillis()
        if (now - lastRecoveryAttemptMs < 10_000) return
        lastRecoveryAttemptMs = now
        _state.value = _state.value.copy(
            ecuConnectionState = EcuConnectionState.RECOVERING,
            communicationMessage = "Пробую переинициализировать автоматический протокол"
        )
        addEvent("ecu_recovery", "Начата переинициализация ATSP0 после $consecutiveFailedPollCycles неуспешных циклов")
        commandResult("ATSP0", attempts = 1)
        val probe = commandResult("0100", timeoutMs = 12_000, attempts = 2, retryDelayMs = 350)
        if (probe.isSuccess) {
            val protocol = commandResult("ATDP", attempts = 1).response?.cleanElmText().orEmpty()
            val protocolNumber = commandResult("ATDPN", attempts = 1).response?.let(ObdParser::parseProtocolNumber)
            consecutiveFailedPollCycles = 0
            _state.value = _state.value.copy(
                ecuConnectionState = EcuConnectionState.CONNECTED,
                communicationMessage = "Связь восстановлена",
                adapterInfo = _state.value.adapterInfo.copy(
                    protocol = protocol.ifBlank { _state.value.adapterInfo.protocol },
                    protocolNumber = protocolNumber ?: _state.value.adapterInfo.protocolNumber
                )
            )
            addEvent("ecu_recovery", "Связь восстановлена: ${_state.value.adapterInfo.protocol}")
        } else {
            _state.value = _state.value.copy(
                ecuConnectionState = EcuConnectionState.LOST,
                communicationMessage = "Автоматическое восстановление не удалось: ${probe.status}"
            )
            addEvent("ecu_lost", "Связь с ЭБУ не восстановлена: ${probe.status}")
        }
    }

    private fun registerPidTimeout(pid: Int, availability: MutableMap<Int, PidAvailability>) {
        val failures = (pidTimeoutCounts[pid] ?: 0) + 1
        pidTimeoutCounts[pid] = failures
        if (failures >= 2 && (availability[pid] ?: PidAvailability.UNKNOWN) == PidAvailability.UNKNOWN) {
            // Не объявляем PID неподдерживаемым после одного случайного таймаута. После двух пробных
            // таймаутов временно исключаем его из текущей сессии, чтобы не разрушать запись.
            availability[pid] = PidAvailability.UNSUPPORTED
            addEvent("pid_suppressed", "PID 0x%02X временно отключён после двух таймаутов".format(pid))
        }
    }

    fun setPhase(phase: DiagnosticPhase) {
        if (_state.value.guidedTestRunning) return
        _state.value = _state.value.copy(phase = phase)
        addEvent("phase", "Фаза изменена: ${phase.name}")
    }

    fun toggleSymptom(key: String) {
        val symptoms = _state.value.selectedSymptoms.toMutableSet()
        if (!symptoms.add(key)) symptoms.remove(key)
        _state.value = _state.value.copy(selectedSymptoms = symptoms)
    }

    fun setNotes(notes: String) {
        _state.value = _state.value.copy(notes = notes)
    }

    fun setVehicleField(field: String, value: String) {
        val vehicle = _state.value.vehicle
        val updated = when (field) {
            "brand" -> vehicle.copy(brand = value)
            "model" -> vehicle.copy(model = value)
            "year" -> vehicle.copy(year = value)
            "engine" -> vehicle.copy(engine = value)
            "mileage" -> vehicle.copy(mileageKm = value.filter { it.isDigit() })
            else -> vehicle
        }
        _state.value = _state.value.copy(
            vehicle = updated,
            vehiclePackage = VehiclePackageResolver.resolve(updated, _state.value.vin)
        )
        preferences.edit()
            .putString("vehicleBrand", updated.brand)
            .putString("vehicleModel", updated.model)
            .putString("vehicleYear", updated.year)
            .putString("vehicleEngine", updated.engine)
            .putString("vehicleMileage", updated.mileageKm)
            .apply()
    }

    fun setIncludeSensitiveIdentifiers(include: Boolean) {
        _state.value = _state.value.copy(includeSensitiveIdentifiers = include)
    }

    fun setTerminalCommand(command: String) {
        _state.value = _state.value.copy(terminalCommand = command.uppercase())
    }

    fun sendTerminalCommand() {
        if (!_state.value.isConnected) return
        if (_state.value.isRecording || _state.value.guidedTestRunning || _state.value.quickScanRunning) {
            _state.value = _state.value.copy(terminalResponse = "Остановите запись/сканирование перед ручной командой")
            return
        }
        viewModelScope.launch {
            val response = runCatching { safeCommand(_state.value.terminalCommand) }
                .getOrElse { "ERROR: ${it.message}" }
            _state.value = _state.value.copy(terminalResponse = response)
        }
    }

    fun setAiAudience(audience: DiagnosticAudience) {
        _state.value = _state.value.copy(
            aiAudience = audience,
            grokDiagnosis = "",
            grokError = null
        )
    }

    fun setGrokApiKey(value: String) {
        _state.value = _state.value.copy(
            grokApiKey = value.trim(),
            grokKeyStatus = if (value.isBlank()) "Ключ не введён" else "Ключ изменён — нажмите «Проверить ключ»",
            grokError = null
        )
    }

    fun setGrokModel(model: String) {
        _state.value = _state.value.copy(grokSelectedModel = model.trim(), grokError = null)
    }

    fun validateGrokKeyAndLoadModels() {
        val key = _state.value.grokApiKey
        if (key.isBlank() || _state.value.grokLoading) return
        viewModelScope.launch {
            _state.value = _state.value.copy(
                grokLoading = true,
                grokKeyStatus = "Проверяю ключ и загружаю модели…",
                grokError = null
            )
            try {
                val models = aiProvider.listModels(key)
                if (models.isEmpty()) error("Ключ принят, однако API не вернул доступных моделей")
                val current = _state.value.grokSelectedModel
                val preferred = when {
                    current in models -> current
                    "grok-4.5" in models -> "grok-4.5"
                    else -> models.first()
                }
                _state.value = _state.value.copy(
                    grokModels = models,
                    grokSelectedModel = preferred,
                    grokKeyStatus = "Ключ работает. Доступно моделей: ${models.size}",
                    statusMessage = "xAI API подключён",
                    grokError = null
                )
            } catch (error: Throwable) {
                _state.value = _state.value.copy(
                    grokModels = emptyList(),
                    grokKeyStatus = "Проверка ключа не пройдена",
                    grokError = error.message ?: "Неизвестная ошибка xAI API"
                )
            } finally {
                _state.value = _state.value.copy(grokLoading = false)
            }
        }
    }

    fun runGrokDiagnosis() {
        val snapshot = _state.value
        if (snapshot.grokLoading) return
        if (snapshot.grokApiKey.isBlank()) {
            _state.value = snapshot.copy(grokError = "Введите xAI API key")
            return
        }
        if (snapshot.grokSelectedModel.isBlank()) {
            _state.value = snapshot.copy(grokError = "Сначала проверьте ключ и выберите модель")
            return
        }
        if (snapshot.dtcs.isEmpty() && snapshot.samples.isEmpty() && snapshot.liveValues.isEmpty()) {
            _state.value = snapshot.copy(grokError = "Сначала выполните быстрое сканирование или запишите live data")
            return
        }

        val prompt = DiagnosticAiPromptBuilder.build(snapshot, snapshot.aiAudience)
        viewModelScope.launch {
            _state.value = _state.value.copy(
                grokLoading = true,
                grokError = null,
                grokDiagnosis = "",
                grokUsage = GrokUsage(),
                grokLastPromptChars = prompt.length,
                statusMessage = "Grok анализирует диагностику…"
            )
            try {
                val result = aiProvider.diagnose(
                    apiKey = snapshot.grokApiKey,
                    model = snapshot.grokSelectedModel,
                    prompt = prompt,
                    audience = snapshot.aiAudience
                )
                _state.value = _state.value.copy(
                    grokDiagnosis = result.text,
                    grokSelectedModel = result.model,
                    grokUsage = result.usage,
                    grokKeyStatus = "API работает",
                    statusMessage = "ИИ-анализ получен"
                )
                addEvent("ai", "Получен Grok-анализ моделью ${result.model}; promptChars=${prompt.length}")
            } catch (error: Throwable) {
                _state.value = _state.value.copy(
                    grokError = error.message ?: "Ошибка Grok API",
                    statusMessage = "Ошибка ИИ-анализа"
                )
                addEvent("ai_error", "Ошибка Grok API: ${error.message}")
            } finally {
                _state.value = _state.value.copy(grokLoading = false)
            }
        }
    }

    fun runGrokConnectionTroubleshooting() {
        val snapshot = _state.value
        if (snapshot.grokLoading) return
        if (snapshot.grokApiKey.isBlank()) {
            _state.value = snapshot.copy(grokError = "Введите xAI API key")
            return
        }
        if (snapshot.grokSelectedModel.isBlank()) {
            _state.value = snapshot.copy(grokError = "Сначала проверьте ключ и выберите модель")
            return
        }
        val prompt = DiagnosticAiPromptBuilder.buildConnectionTroubleshooting(snapshot)
        viewModelScope.launch {
            _state.value = _state.value.copy(
                grokLoading = true,
                grokError = null,
                grokDiagnosis = "",
                grokUsage = GrokUsage(),
                grokLastPromptChars = prompt.length,
                aiLastTask = "connection_troubleshooting",
                statusMessage = "ИИ разбирает протокол/подключение…"
            )
            try {
                val result = aiProvider.diagnose(
                    apiKey = snapshot.grokApiKey,
                    model = snapshot.grokSelectedModel,
                    prompt = prompt,
                    audience = DiagnosticAudience.PROFESSIONAL
                )
                _state.value = _state.value.copy(
                    grokDiagnosis = result.text,
                    grokSelectedModel = result.model,
                    grokUsage = result.usage,
                    grokKeyStatus = "API работает",
                    statusMessage = "ИИ-разбор подключения получен"
                )
                addEvent("ai_protocol", "Получен AI protocol/package troubleshooting")
            } catch (error: Throwable) {
                _state.value = _state.value.copy(
                    grokError = error.message ?: "Ошибка Grok API",
                    statusMessage = "Ошибка ИИ-разбора подключения"
                )
                addEvent("ai_error", "Ошибка protocol troubleshooting: ${error.message}")
            } finally {
                _state.value = _state.value.copy(grokLoading = false)
            }
        }
    }

    fun clearGrokSession() {
        _state.value = _state.value.copy(
            grokApiKey = "",
            grokModels = emptyList(),
            grokSelectedModel = "",
            grokKeyStatus = "Ключ не проверен",
            grokLoading = false,
            grokDiagnosis = "",
            grokError = null,
            grokUsage = GrokUsage(),
            grokLastPromptChars = 0
        )
    }

    fun export(context: Context, onReady: (Uri) -> Unit) {
        viewModelScope.launch {
            try {
                _state.value = _state.value.copy(statusMessage = "Формирую диагностический ZIP…")
                val result = withContext(Dispatchers.IO) { DiagnosticExporter.export(context, _state.value) }
                _state.value = _state.value.copy(
                    lastExportPath = result.file.absolutePath,
                    statusMessage = "ZIP сформирован: ${result.file.name}"
                )
                addEvent("export", "Экспортирован ${result.file.name}")
                onReady(result.uri)
            } catch (error: Throwable) {
                _state.value = _state.value.copy(statusMessage = "Ошибка экспорта: ${error.message}")
            }
        }
    }

    private suspend fun commandResult(
        command: String,
        timeoutMs: Long = 4_000,
        attempts: Int = 1,
        retryDelayMs: Long = 180
    ): ObdCommandResult {
        val current = transport ?: error("Адаптер не подключён")
        var lastStatus = CommandStatus.TRANSPORT_ERROR
        var lastResponse: String? = null
        var lastMessage: String? = null

        repeat(attempts.coerceAtLeast(1)) { index ->
            try {
                val response = commandMutex.withLock { current.command(command, timeoutMs) }
                lastResponse = response
                val status = ObdParser.classifyResponse(command, response)
                lastStatus = status
                if (status == CommandStatus.MALFORMED) {
                    _state.value = _state.value.copy(
                        adapterInfo = _state.value.adapterInfo.copy(
                            invalidResponses = _state.value.adapterInfo.invalidResponses + 1
                        )
                    )
                }
                if (status == CommandStatus.BUS_ERROR) {
                    _state.value = _state.value.copy(
                        adapterInfo = _state.value.adapterInfo.copy(
                            busErrors = _state.value.adapterInfo.busErrors + 1
                        )
                    )
                }
                if (status == CommandStatus.SUCCESS) {
                    return ObdCommandResult(command, response, status, index + 1)
                }
                if ((status == CommandStatus.NO_DATA || status == CommandStatus.UNSUPPORTED) && index + 1 >= attempts) {
                    return ObdCommandResult(command, response, status, index + 1)
                }
                lastMessage = response.cleanElmText().ifBlank { status.name }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                lastStatus = CommandStatus.TIMEOUT
                lastMessage = "Таймаут"
                _state.value = _state.value.copy(
                    adapterInfo = _state.value.adapterInfo.copy(timeouts = _state.value.adapterInfo.timeouts + 1)
                )
                appendRawLog(RawLogEntry(System.currentTimeMillis(), "TIMEOUT", command))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                lastStatus = CommandStatus.TRANSPORT_ERROR
                lastMessage = error.message ?: error::class.simpleName
                appendRawLog(RawLogEntry(System.currentTimeMillis(), "TRANSPORT_ERROR", "$command: $lastMessage"))
            }

            if (index + 1 < attempts) {
                appendRawLog(RawLogEntry(System.currentTimeMillis(), "RETRY", "$command attempt ${index + 2}/$attempts"))
                delay(retryDelayMs)
            }
        }
        return ObdCommandResult(command, lastResponse, lastStatus, attempts.coerceAtLeast(1), lastMessage)
    }

    private suspend fun safeCommand(command: String, timeoutMs: Long = 4_000): String {
        val result = commandResult(command, timeoutMs = timeoutMs, attempts = 1)
        return result.response ?: throw IllegalStateException("${result.status}: ${result.message ?: command}")
    }

    private fun setRecordingForeground(active: Boolean) {
        if (_state.value.connectionMode == ConnectionMode.DEMO) return
        if (active) RecordingForegroundService.start(getApplication())
        else RecordingForegroundService.stop(getApplication())
    }

    private fun appendRawLog(entry: RawLogEntry) {
        val previous = _state.value
        val maxEntries = 100_000
        val combined = previous.rawLog + entry
        val truncated = combined.size > maxEntries
        val logs = if (truncated) combined.takeLast(maxEntries) else combined
        val elapsed = logs.mapNotNull { it.elapsedMs }
        _state.value = previous.copy(
            rawLog = logs,
            dataQuality = previous.dataQuality.copy(
                rawLogTruncated = previous.dataQuality.rawLogTruncated || truncated
            ),
            adapterInfo = previous.adapterInfo.copy(
                averageResponseMs = if (elapsed.isEmpty()) 0L else elapsed.average().toLong()
            )
        )
    }

    private fun addEvent(type: String, message: String) {
        _state.value = _state.value.copy(
            events = (_state.value.events + SessionEvent(System.currentTimeMillis(), type, message)).takeLast(3_000)
        )
    }

    override fun onCleared() {
        recordingJob?.cancel()
        guidedTestJob?.cancel()
        setRecordingForeground(false)
        super.onCleared()
    }

    companion object {
        fun requiredPermissions(): Array<String> = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
            else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        fun hasBluetoothPermission(context: Context): Boolean = requiredPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}

private fun String.cleanElmText(): String = this
    .replace(">", "")
    .replace("\r", " ")
    .replace("\n", " ")
    .replace(Regex("\\s+"), " ")
    .trim()
