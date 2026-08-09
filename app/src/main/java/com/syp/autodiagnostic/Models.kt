package com.syp.autodiagnostic

enum class ConnectionMode { DEMO, BLUETOOTH, WIFI, USB }

enum class AppScreen(val title: String) {
    HOME("Подключение"),
    LIVE("Параметры"),
    ERRORS("Ошибки"),
    TERMINAL("Терминал"),
    AI("ИИ"),
    REPORT("Отчёт")
}

enum class DiagnosticPhase(val title: String) {
    IGNITION_ON("Зажигание включено"),
    ENGINE_START("Запуск двигателя"),
    WARMUP("Прогрев"),
    IDLE("Холостой ход"),
    RPM_2500("2500 об/мин"),
    DRIVING("Поездка"),
    DECELERATION("Сброс газа"),
    ENGINE_OFF("Двигатель выключен")
}

enum class GuidedTestStage(val title: String, val instruction: String) {
    NOT_STARTED("Не запущен", "Полностью прогрейте двигатель и запустите сценарий."),
    CHECKING_TEMPERATURE("Проверка температуры", "Считываю температуру охлаждающей жидкости."),
    IDLE_FIRST("Холостой ход", "Не нажимайте педаль газа. Оставьте двигатель на холостом ходу."),
    RPM_2500("2500 об/мин", "Плавно удерживайте примерно 2500 об/мин."),
    IDLE_FINAL("Повторный холостой ход", "Отпустите газ и оставьте двигатель на холостом ходу."),
    COMPLETED("Завершено", "Сценарий завершён. Перейдите в отчёт и экспортируйте ZIP."),
    CANCELLED("Отменено", "Сценарий остановлен пользователем.")
}

enum class PollRate { FAST, SLOW }

enum class ReadStatus(val title: String) {
    NOT_READ("не считано"),
    SUCCESS("считано"),
    EMPTY("считано: данных нет"),
    UNSUPPORTED("не поддерживается"),
    FAILED("ошибка чтения")
}

enum class PidAvailability { UNKNOWN, SUPPORTED, UNSUPPORTED }

enum class CommandStatus {
    SUCCESS,
    NO_DATA,
    UNSUPPORTED,
    BUS_ERROR,
    TIMEOUT,
    TRANSPORT_ERROR,
    MALFORMED
}

enum class EcuConnectionState(val title: String) {
    UNKNOWN("не проверена"),
    CONNECTED("связь стабильна"),
    DEGRADED("связь нестабильна"),
    LOST("связь с ЭБУ потеряна"),
    RECOVERING("восстановление связи")
}

data class ObdCommandResult(
    val command: String,
    val response: String? = null,
    val status: CommandStatus,
    val attempts: Int = 1,
    val message: String? = null
) {
    val isSuccess: Boolean get() = status == CommandStatus.SUCCESS
}

data class DtcReadState(
    val confirmed: ReadStatus = ReadStatus.NOT_READ,
    val pending: ReadStatus = ReadStatus.NOT_READ,
    val permanent: ReadStatus = ReadStatus.NOT_READ,
    val lastReadAtMs: Long? = null
) {
    val anyFailed: Boolean get() = listOf(confirmed, pending, permanent).any { it == ReadStatus.FAILED }
    val allRead: Boolean get() = listOf(confirmed, pending, permanent).all {
        it == ReadStatus.SUCCESS || it == ReadStatus.EMPTY || it == ReadStatus.UNSUPPORTED
    }
}

data class DataQualityState(
    val pidDiscovery: ReadStatus = ReadStatus.NOT_READ,
    val monitor: ReadStatus = ReadStatus.NOT_READ,
    val vin: ReadStatus = ReadStatus.NOT_READ,
    val freezeFrame: ReadStatus = ReadStatus.NOT_READ,
    val dtc: DtcReadState = DtcReadState(),
    val warnings: List<String> = emptyList(),
    val lastQuickScanAtMs: Long? = null,
    val staleSamplesSuppressed: Int = 0,
    val rawLogTruncated: Boolean = false
)

data class BondedDevice(
    val name: String,
    val address: String
)

data class UsbSerialDeviceInfo(
    val deviceId: Int,
    val name: String,
    val vendorId: Int,
    val productId: Int,
    val driverName: String,
    val portCount: Int,
    val hasPermission: Boolean
)

data class VehicleInfo(
    val brand: String = "",
    val model: String = "",
    val year: String = "",
    val engine: String = "",
    val mileageKm: String = ""
)

data class AdapterInfo(
    val name: String = "—",
    val version: String = "—",
    val protocol: String = "—",
    val protocolNumber: String = "—",
    val voltage: String = "—",
    val averageResponseMs: Long = 0,
    val timeouts: Int = 0,
    val invalidResponses: Int = 0,
    val busErrors: Int = 0
)

data class MonitorStatus(
    val milOn: Boolean = false,
    val confirmedDtcCount: Int = 0
)

data class FuelSystemStatus(
    val primaryCode: Int? = null,
    val primaryLabel: String = "не считан",
    val secondaryCode: Int? = null,
    val secondaryLabel: String = "не используется"
)

data class DtcEntry(
    val code: String,
    val status: String,
    val description: String = DtcDictionary.description(code)
)

data class LiveValue(
    val key: String,
    val label: String,
    val value: Double,
    val unit: String,
    val rawCommand: String,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun ageMs(nowMs: Long = System.currentTimeMillis()): Long = (nowMs - updatedAtMs).coerceAtLeast(0)
}

data class LiveSample(
    val timestampMs: Long,
    val phase: DiagnosticPhase,
    val values: Map<String, Double>,
    val textValues: Map<String, String> = emptyMap()
)

data class SessionEvent(
    val timestampMs: Long,
    val type: String,
    val message: String
)

data class RawLogEntry(
    val timestampMs: Long,
    val direction: String,
    val text: String,
    val elapsedMs: Long? = null
)

data class ProtocolProbeResult(
    val protocolNumber: String,
    val protocolName: String,
    val status: CommandStatus,
    val elapsedMs: Long? = null,
    val responsePreview: String = "",
    val selected: Boolean = false
)

data class GrokUsage(
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val totalTokens: Int? = null
)

data class FreezeFrameData(
    val triggeredBy: String? = null,
    val values: Map<String, Double> = emptyMap(),
    val rawResponses: Map<String, String> = emptyMap(),
    val supportedPids: Set<Int> = emptySet()
)

data class DiagnosticUiState(
    val screen: AppScreen = AppScreen.HOME,
    val connectionMode: ConnectionMode = ConnectionMode.BLUETOOTH,
    val bondedDevices: List<BondedDevice> = emptyList(),
    val selectedDeviceAddress: String? = null,
    val wifiHost: String = "192.168.0.10",
    val wifiPort: String = "35000",
    val usbDevices: List<UsbSerialDeviceInfo> = emptyList(),
    val selectedUsbDeviceId: Int? = null,
    val usbBaudRate: String = "38400",
    val permissionsGranted: Boolean = false,
    val isBluetoothAvailable: Boolean = true,
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val connectionLabel: String = "Не подключено",
    val ecuConnectionState: EcuConnectionState = EcuConnectionState.UNKNOWN,
    val communicationMessage: String = "",
    val adapterInfo: AdapterInfo = AdapterInfo(),
    val vehicle: VehicleInfo = VehicleInfo(),
    val vin: String = "",
    val includeSensitiveIdentifiers: Boolean = false,
    val supportedPids: Set<Int> = emptySet(),
    val pidAvailability: Map<Int, PidAvailability> = emptyMap(),
    val dataQuality: DataQualityState = DataQualityState(),
    val monitorStatus: MonitorStatus = MonitorStatus(),
    val fuelSystemStatus: FuelSystemStatus = FuelSystemStatus(),
    val dtcs: List<DtcEntry> = emptyList(),
    val freezeFrame: FreezeFrameData = FreezeFrameData(),
    val liveValues: Map<String, LiveValue> = emptyMap(),
    val samples: List<LiveSample> = emptyList(),
    val events: List<SessionEvent> = emptyList(),
    val rawLog: List<RawLogEntry> = emptyList(),
    val isRecording: Boolean = false,
    val recordingStartedAtMs: Long? = null,
    val phase: DiagnosticPhase = DiagnosticPhase.DRIVING,
    val guidedTestRunning: Boolean = false,
    val guidedTestStage: GuidedTestStage = GuidedTestStage.NOT_STARTED,
    val guidedSecondsRemaining: Int = 0,
    val selectedSymptoms: Set<String> = emptySet(),
    val notes: String = "",
    val terminalCommand: String = "010C",
    val terminalResponse: String = "",
    val statusMessage: String = "Выберите адаптер и подключитесь",
    val lastExportPath: String? = null,
    val quickScanRunning: Boolean = false,
    val protocolScanRunning: Boolean = false,
    val protocolProbeResults: List<ProtocolProbeResult> = emptyList(),
    val vehiclePackage: VehiclePackageMatch? = null,
    val packageCatalogStatus: String = "Встроенный каталог готов",
    val aiAudience: DiagnosticAudience = DiagnosticAudience.OWNER,
    val grokApiKey: String = "",
    val grokModels: List<String> = emptyList(),
    val grokSelectedModel: String = "",
    val grokKeyStatus: String = "Ключ не проверен",
    val grokLoading: Boolean = false,
    val grokDiagnosis: String = "",
    val grokError: String? = null,
    val grokUsage: GrokUsage = GrokUsage(),
    val grokLastPromptChars: Int = 0,
    val aiLastTask: String = "diagnosis"
)

object DtcDictionary {
    private val descriptions = mapOf(
        "P0030" to "Цепь управления нагревателем кислородного датчика, банк 1 датчик 1",
        "P0171" to "Слишком бедная смесь, банк 1",
        "P0172" to "Слишком богатая смесь, банк 1",
        "P0300" to "Случайные или множественные пропуски зажигания",
        "P0301" to "Пропуски зажигания в цилиндре 1",
        "P0302" to "Пропуски зажигания в цилиндре 2",
        "P0303" to "Пропуски зажигания в цилиндре 3",
        "P0304" to "Пропуски зажигания в цилиндре 4",
        "P0420" to "Низкая эффективность катализатора, банк 1",
        "P0101" to "Неверный диапазон или производительность датчика MAF",
        "P0113" to "Высокий уровень сигнала датчика температуры воздуха",
        "P0128" to "Температура охлаждающей жидкости ниже нормы термостата",
        "P0130" to "Неисправность цепи кислородного датчика, банк 1 датчик 1",
        "P0442" to "Малая утечка системы улавливания паров топлива"
    )

    fun description(code: String): String = descriptions[code] ?: "Стандартный диагностический код OBD-II"
}

object PidCatalog {
    data class Definition(
        val pid: Int,
        val key: String,
        val label: String,
        val unit: String,
        val command: String,
        val rate: PollRate
    )

    val live = listOf(
        Definition(0x04, "engine_load", "Нагрузка двигателя", "%", "0104", PollRate.SLOW),
        Definition(0x05, "coolant_c", "Температура ОЖ", "°C", "0105", PollRate.SLOW),
        Definition(0x06, "stft_b1", "Краткосрочная коррекция B1", "%", "0106", PollRate.FAST),
        Definition(0x07, "ltft_b1", "Долгосрочная коррекция B1", "%", "0107", PollRate.FAST),
        Definition(0x0B, "map_kpa", "Давление MAP", "кПа", "010B", PollRate.FAST),
        Definition(0x0C, "rpm", "Обороты", "об/мин", "010C", PollRate.FAST),
        Definition(0x0D, "speed_kmh", "Скорость", "км/ч", "010D", PollRate.SLOW),
        Definition(0x0E, "timing_advance", "Опережение зажигания", "°", "010E", PollRate.SLOW),
        Definition(0x0F, "intake_c", "Температура воздуха", "°C", "010F", PollRate.SLOW),
        Definition(0x10, "maf_gps", "Расход воздуха MAF", "г/с", "0110", PollRate.SLOW),
        Definition(0x11, "throttle", "Положение дросселя", "%", "0111", PollRate.SLOW),
        Definition(0x14, "o2_b1s1_v", "Лямбда B1S1", "В", "0114", PollRate.FAST),
        Definition(0x15, "o2_b1s2_v", "Лямбда B1S2", "В", "0115", PollRate.FAST),
        Definition(0x2F, "fuel_level", "Уровень топлива", "%", "012F", PollRate.SLOW),
        Definition(0x42, "module_voltage", "Напряжение ЭБУ", "В", "0142", PollRate.SLOW)
    )
}
