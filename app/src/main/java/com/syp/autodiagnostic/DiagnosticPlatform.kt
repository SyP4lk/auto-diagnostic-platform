package com.syp.autodiagnostic

import kotlin.math.roundToInt

enum class DiagnosticAudience(val title: String) {
    OWNER("Владелец"),
    PROFESSIONAL("Специалист")
}

enum class DiagnosticCoverageLevel(val title: String) {
    BASIC("Базовый OBD"),
    STANDARD("Стандартный OBD"),
    EXTENDED("Расширенный OBD"),
    PROFESSIONAL("Профессиональная диагностика")
}

enum class CapabilityStatus { AVAILABLE, LIMITED, UNAVAILABLE, FUTURE }

data class DiagnosticCapability(
    val id: String,
    val title: String,
    val status: CapabilityStatus,
    val detail: String
)

data class AdapterAssessment(
    val score: Int,
    val title: String,
    val summary: String,
    val likelyClone: Boolean,
    val coverageLevel: DiagnosticCoverageLevel,
    val capabilities: List<DiagnosticCapability>
)

object AdapterCapabilityResolver {
    fun resolve(state: DiagnosticUiState): AdapterAssessment {
        if (!state.isConnected) {
            return AdapterAssessment(
                score = 0,
                title = "Не подключён",
                summary = "Подключите адаптер и выполните быстрое сканирование.",
                likelyClone = false,
                coverageLevel = DiagnosticCoverageLevel.BASIC,
                capabilities = baseCapabilities(state, connected = false)
            )
        }

        var score = 100
        val avg = state.adapterInfo.averageResponseMs
        if (avg > 1_000) score -= 35
        else if (avg > 600) score -= 25
        else if (avg > 350) score -= 15
        else if (avg > 220) score -= 7
        score -= (state.adapterInfo.timeouts * 5).coerceAtMost(30)
        // invalidResponses означает только реально повреждённый/неожиданный ответ. NO DATA и
        // неподдерживаемые PID сюда не попадают и не должны портить рейтинг адаптера.
        score -= (state.adapterInfo.invalidResponses * 8).coerceAtMost(24)
        score = score.coerceIn(0, 100)

        val version = state.adapterInfo.version.lowercase()
        val likelyClone = state.connectionMode != ConnectionMode.DEMO &&
            ("v2.1" in version || "elm327" in version && "v1.5" in version)

        val provenPids = state.supportedPids + state.pidAvailability
            .filterValues { it == PidAvailability.SUPPORTED }
            .keys
        val level = when {
            state.connectionMode == ConnectionMode.DEMO -> DiagnosticCoverageLevel.STANDARD
            provenPids.size >= 28 && hasUsefulEngineSet(provenPids) -> DiagnosticCoverageLevel.EXTENDED
            provenPids.size >= 12 -> DiagnosticCoverageLevel.STANDARD
            else -> DiagnosticCoverageLevel.BASIC
        }

        val title = when {
            score >= 90 -> "Отличное соединение"
            score >= 75 -> "Хорошее соединение"
            score >= 55 -> "Приемлемое соединение"
            else -> "Нестабильное соединение"
        }
        val note = buildString {
            append("Средний ответ ${avg} мс, таймаутов ${state.adapterInfo.timeouts}, BUS/CAN ошибок ${state.adapterInfo.busErrors}, повреждённых/неожиданных ответов ${state.adapterInfo.invalidResponses}.")
            if (likelyClone) {
                append(" Версия адаптера похожа на распространённый ELM327-клон; это не мешает базовой диагностике, если связь стабильна.")
            }
        }
        return AdapterAssessment(
            score = score,
            title = title,
            summary = note,
            likelyClone = likelyClone,
            coverageLevel = level,
            capabilities = baseCapabilities(state, connected = true)
        )
    }

    private fun baseCapabilities(state: DiagnosticUiState, connected: Boolean): List<DiagnosticCapability> {
        fun available(condition: Boolean, yes: String, no: String): Pair<CapabilityStatus, String> =
            if (connected && condition) CapabilityStatus.AVAILABLE to yes
            else if (connected) CapabilityStatus.LIMITED to no
            else CapabilityStatus.UNAVAILABLE to "Нужно подключить адаптер"

        val provenPids = state.supportedPids + state.pidAvailability.filterValues { it == PidAvailability.SUPPORTED }.keys
        val dtcRead = state.dataQuality.dtc.confirmed == ReadStatus.SUCCESS || state.dataQuality.dtc.confirmed == ReadStatus.EMPTY
        val dtc = available(dtcRead, "Стандартные OBD-II коды считаны", "DTC не удалось надёжно считать")
        val vin = available(state.dataQuality.vin == ReadStatus.SUCCESS, "VIN считан через Mode 09", if (state.dataQuality.vin == ReadStatus.EMPTY) "Автомобиль не отдал VIN" else "VIN не считан")
        val freeze = available(state.dataQuality.freezeFrame == ReadStatus.SUCCESS, "Freeze frame доступен", if (state.dataQuality.freezeFrame == ReadStatus.EMPTY) "Freeze frame отсутствует" else "Freeze frame не считан")
        val trims = available(0x06 in provenPids || 0x07 in provenPids, "STFT/LTFT доступны", "Коррекции смеси не подтверждены")
        val oxygen = available((0x14 in provenPids) || (0x15 in provenPids), "Кислородные датчики доступны", "Стандартные O2 PID не подтверждены")
        val live = available(provenPids.isNotEmpty(), "${provenPids.size} PID подтверждено", "Поддерживаемые live PID ещё не определены")

        return listOf(
            DiagnosticCapability("dtc", "Ошибки двигателя", dtc.first, dtc.second),
            DiagnosticCapability("vin", "VIN", vin.first, vin.second),
            DiagnosticCapability("freeze", "Freeze frame", freeze.first, freeze.second),
            DiagnosticCapability("live", "Live data", live.first, live.second),
            DiagnosticCapability("fuel_trims", "Топливные коррекции", trims.first, trims.second),
            DiagnosticCapability("oxygen", "Лямбда / O2", oxygen.first, oxygen.second),
            DiagnosticCapability(
                "other_ecu",
                "ABS / SRS / BCM / TCM",
                if (state.vehiclePackage?.features?.contains(PackageFeature.ECU_DISCOVERY) == true) CapabilityStatus.LIMITED else CapabilityStatus.FUTURE,
                if (state.vehiclePackage?.features?.contains(PackageFeature.ECU_DISCOVERY) == true)
                    "Vehicle Package знает ожидаемые блоки; активный марочный ECU scan будет наращиваться по полевым логам"
                else "Нужен марочный Vehicle Package и совместимый интерфейс"
            ),
            DiagnosticCapability("active_tests", "Активные тесты", CapabilityStatus.FUTURE, "Будут доступны только через поддерживаемые профессиональные интерфейсы"),
            DiagnosticCapability("coding", "Адаптации и кодирование", CapabilityStatus.FUTURE, "Не выполняются через текущий массовый ELM-профиль")
        )
    }

    private fun hasUsefulEngineSet(pids: Set<Int>): Boolean {
        val wanted = setOf(0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0E, 0x0F, 0x10, 0x11)
        return wanted.count { it in pids } >= 7
    }
}

enum class FindingSeverity(val title: String) {
    INFO("Информация"),
    ATTENTION("Обратить внимание"),
    WARNING("Важно"),
    CRITICAL("Критично")
}

data class DiagnosticFinding(
    val severity: FindingSeverity,
    val title: String,
    val evidence: String,
    val nextStep: String,
    val confidencePercent: Int
)

object LocalDiagnosticEngine {
    fun analyze(state: DiagnosticUiState): List<DiagnosticFinding> {
        val findings = mutableListOf<DiagnosticFinding>()
        val codes = state.dtcs.map { it.code }.toSet()

        if (state.ecuConnectionState == EcuConnectionState.LOST || state.ecuConnectionState == EcuConnectionState.DEGRADED) {
            findings += DiagnosticFinding(
                FindingSeverity.ATTENTION,
                "Связь с ЭБУ нестабильна",
                state.communicationMessage.ifBlank { "В текущей сессии были циклы без свежих OBD-ответов." },
                "Не трактуйте старые значения как новые. Проверьте питание адаптера, транспорт и выполните сканирование протоколов/Vehicle Package.",
                96
            )
        }

        if (!state.dataQuality.dtc.allRead && state.dataQuality.dtc.lastReadAtMs != null) {
            findings += DiagnosticFinding(
                FindingSeverity.INFO,
                "DTC считаны не полностью",
                "Часть групп ошибок не удалось надёжно прочитать. Пустой список DTC в такой ситуации не означает исправность автомобиля.",
                "Повторите чтение DTC при стабильном соединении; приложение делает это автоматически после записи поездки.",
                99
            )
        }

        if ("flashing_check_engine" in state.selectedSymptoms) {
            findings += DiagnosticFinding(
                FindingSeverity.CRITICAL,
                "Отмечен мигающий Check Engine",
                "Мигающий MIL часто сопровождает активные пропуски воспламенения и риск перегрева катализатора.",
                "Не нагружайте двигатель. Если мотор заметно трясёт, остановите поездку и подтвердите причину пропусков.",
                95
            )
        }

        val misfireCodes = codes.filter { it.matches(Regex("P030[0-9]")) }
        if (misfireCodes.isNotEmpty()) {
            findings += DiagnosticFinding(
                FindingSeverity.WARNING,
                "Есть ошибки по пропускам воспламенения",
                "Считаны ${misfireCodes.sorted().joinToString()}. Код указывает на факт пропусков, а не автоматически на конкретную деталь.",
                "Начните со свечей и системы зажигания соответствующего цилиндра, затем переходите к форсунке, подсосу и компрессии.",
                90
            )
        }

        if ("P0030" in codes) {
            findings += DiagnosticFinding(
                FindingSeverity.ATTENTION,
                "Цепь нагревателя переднего O2-датчика",
                "Считан P0030. Неисправность относится к цепи нагревателя Bank 1 Sensor 1.",
                "Проверьте разъём, проводку, питание и сопротивление нагревателя до покупки датчика.",
                92
            )
        }

        val warmSamples = state.samples.filter { (it.values["coolant_c"] ?: -100.0) >= 80.0 }
        if (warmSamples.size >= 8) {
            val fuelCodes = warmSamples.mapNotNull { it.values["fuel_system_1_code"]?.toInt() }
            val closedSeen = fuelCodes.any { it == 0x02 || it == 0x10 }
            val openFaultSeen = fuelCodes.any { it == 0x08 }
            val openOnly = fuelCodes.isNotEmpty() && !closedSeen && fuelCodes.all { it == 0x01 || it == 0x04 || it == 0x08 }
            if (openOnly) {
                val maxCoolant = warmSamples.mapNotNull { it.values["coolant_c"] }.maxOrNull() ?: 0.0
                findings += DiagnosticFinding(
                    if (openFaultSeen) FindingSeverity.WARNING else FindingSeverity.ATTENTION,
                    "Прогретый двигатель остаётся в OPEN LOOP",
                    "При температуре ОЖ до ${"%.0f".format(java.util.Locale.US, maxCoolant)} °C в записанных точках не подтверждён CLOSED LOOP.${if (openFaultSeen) " ЭБУ также сообщал OPEN LOOP из-за неисправности системы." else ""}",
                    "Сопоставьте это с DTC и работой B1S1. При ошибках нагревателя/лямбды сначала проверьте цепь датчика, затем повторите запись после ремонта.",
                    if (openFaultSeen) 92 else 82
                )
            }
        }

        val ltft = allValues(state, "ltft_b1")
        if (ltft.isNotEmpty()) {
            val avg = ltft.average()
            if (avg >= 15.0) {
                val closedLoopSeen = state.samples.any {
                    it.textValues["fuel_system_1_status"]?.contains("closed", ignoreCase = true) == true ||
                        it.textValues["fuel_system_1_status"]?.contains("замк", ignoreCase = true) == true
                } || state.fuelSystemStatus.primaryLabel.contains("closed", ignoreCase = true)
                findings += DiagnosticFinding(
                    FindingSeverity.ATTENTION,
                    "Повышена долговременная коррекция топлива",
                    "Средний LTFT B1 около ${"%.1f".format(java.util.Locale.US, avg)}%. ЭБУ длительно добавляет топливо.${if (!closedLoopSeen) " В записи не подтверждён устойчивый closed loop, поэтому вывод предварительный." else ""}",
                    "На прогретом моторе сравните STFT/LTFT на холостом ходу и при 2500 об/мин; затем проверяйте подсос воздуха, подачу топлива и корректность показаний датчиков.",
                    if (closedLoopSeen) 80 else 62
                )
            }
        }

        val idleLtft = state.samples.filter {
            val rpm = it.values["rpm"] ?: return@filter false
            rpm in 650.0..950.0
        }.mapNotNull { it.values["ltft_b1"] }
        val midLtft = state.samples.filter {
            val rpm = it.values["rpm"] ?: return@filter false
            rpm in 1800.0..2600.0
        }.mapNotNull { it.values["ltft_b1"] }
        if (idleLtft.size >= 5 && midLtft.size >= 5) {
            val idleAvg = idleLtft.average()
            val midAvg = midLtft.average()
            if (idleAvg >= 15.0 && idleAvg - midAvg >= 5.0) {
                findings += DiagnosticFinding(
                    FindingSeverity.ATTENTION,
                    "LTFT заметно выше на холостом ходу",
                    "Средний LTFT около ${"%.1f".format(java.util.Locale.US, idleAvg)}% при 650–950 об/мин и ${"%.1f".format(java.util.Locale.US, midAvg)}% при 1800–2600 об/мин.",
                    "Такой профиль совместим с влиянием немеренного воздуха/подсоса, однако подтверждать гипотезу лучше после устойчивого CLOSED LOOP и целевого дым-теста впуска.",
                    72
                )
            }
        }

        val coolant = allValues(state, "coolant_c")
        if (coolant.any { it >= 112.0 }) {
            findings += DiagnosticFinding(
                FindingSeverity.CRITICAL,
                "Высокая температура охлаждающей жидкости",
                "В записи есть температура ОЖ не ниже 112 °C.",
                "Снизьте нагрузку и проверьте систему охлаждения. При дальнейшем росте температуры остановите двигатель безопасным способом.",
                95
            )
        }

        val adapter = AdapterCapabilityResolver.resolve(state)
        if (state.isConnected && adapter.score < 55) {
            findings += DiagnosticFinding(
                FindingSeverity.ATTENTION,
                "Качество адаптера может влиять на данные",
                adapter.summary,
                "Повторите запись и сравните результаты. Для профессиональных решений используйте более стабильный интерфейс.",
                85
            )
        }

        if (findings.isEmpty() && (state.dtcs.isNotEmpty() || state.samples.isNotEmpty())) {
            findings += DiagnosticFinding(
                FindingSeverity.INFO,
                "Явных критических признаков локальные правила не нашли",
                "Это не означает, что автомобиль полностью исправен: правила анализируют только доступные стандартные OBD-II данные.",
                "Используйте ИИ-анализ и целевые диагностические сценарии для более содержательного вывода.",
                70
            )
        }
        return findings
    }

    private fun allValues(state: DiagnosticUiState, key: String): List<Double> {
        val fromSamples = state.samples.mapNotNull { it.values[key] }
        return if (fromSamples.isNotEmpty()) fromSamples else listOfNotNull(state.liveValues[key]?.value)
    }
}

object DiagnosticCoverageSummary {
    fun percent(state: DiagnosticUiState): Int {
        val assessment = AdapterCapabilityResolver.resolve(state)
        val weighted = assessment.capabilities.filter { it.status != CapabilityStatus.FUTURE }
        if (weighted.isEmpty()) return 0
        val points = weighted.map { capability ->
            when (capability.status) {
                CapabilityStatus.AVAILABLE -> 100
                CapabilityStatus.LIMITED -> 45
                CapabilityStatus.UNAVAILABLE -> 0
                CapabilityStatus.FUTURE -> 0
            }
        }.sum()
        return (points.toDouble() / weighted.size).roundToInt().coerceIn(0, 100)
    }
}
