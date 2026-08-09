package com.syp.autodiagnostic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

data class AiDiagnosisResult(
    val text: String,
    val model: String,
    val usage: GrokUsage
)

interface AiDiagnosticProvider {
    suspend fun listModels(apiKey: String): List<String>
    suspend fun diagnose(apiKey: String, model: String, prompt: String, audience: DiagnosticAudience): AiDiagnosisResult
}

class GrokApiClient(
    private val baseUrl: String = "https://api.x.ai/v1"
) : AiDiagnosticProvider {

    override suspend fun listModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val body = request(
            method = "GET",
            path = "/models",
            apiKey = apiKey,
            jsonBody = null,
            readTimeoutMs = 30_000
        )
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        val all = buildList {
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                if (id.isNotBlank()) add(id)
            }
        }.distinct()

        val languageModels = all.filter { id ->
            id.contains("grok", ignoreCase = true) &&
                !id.contains("image", ignoreCase = true) &&
                !id.contains("video", ignoreCase = true) &&
                !id.contains("embedding", ignoreCase = true)
        }
        (languageModels.ifEmpty { all }).sorted()
    }

    override suspend fun diagnose(apiKey: String, model: String, prompt: String, audience: DiagnosticAudience): AiDiagnosisResult =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().apply {
                put("model", model)
                put("stream", false)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put(
                            "content",
                            when (audience) {
                                DiagnosticAudience.OWNER ->
                                    "Ты автомобильный диагностический ассистент для обычного владельца. Объясняй простым русским языком, " +
                                        "не перегружай жаргоном. Анализируй только предоставленные данные, отделяй факты от гипотез, " +
                                        "не объявляй деталь неисправной без доказательств. Обязательно скажи, насколько срочна проблема, " +
                                        "можно ли продолжать эксплуатацию и какие недорогие проверки сделать следующими."
                                DiagnosticAudience.PROFESSIONAL ->
                                    "Ты технический ассистент автомобильного диагноста. Отвечай на русском языке, используй точные PID/DTC/режимы, " +
                                        "отделяй факты от гипотез, ранжируй причины и явно указывай аргументы за и против. " +
                                        "Предлагай следующий тест с максимальной диагностической ценностью, не заменяй физические измерения догадками."
                            }
                        )
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    })
                })
            }

            val body = request(
                method = "POST",
                path = "/chat/completions",
                apiKey = apiKey,
                jsonBody = payload.toString(),
                readTimeoutMs = 120_000
            )
            val json = JSONObject(body)
            val choice = json.optJSONArray("choices")?.optJSONObject(0)
                ?: throw IllegalStateException("xAI вернул ответ без choices")
            val message = choice.optJSONObject("message")
                ?: throw IllegalStateException("xAI вернул ответ без message")
            val text = extractContent(message.opt("content")).trim()
            if (text.isBlank()) throw IllegalStateException("xAI вернул пустой текст")

            val usageJson = json.optJSONObject("usage")
            val usage = GrokUsage(
                inputTokens = usageJson?.optNullableInt("prompt_tokens"),
                outputTokens = usageJson?.optNullableInt("completion_tokens"),
                totalTokens = usageJson?.optNullableInt("total_tokens")
            )
            AiDiagnosisResult(
                text = text,
                model = json.optString("model").ifBlank { model },
                usage = usage
            )
        }

    private fun request(
        method: String,
        path: String,
        apiKey: String,
        jsonBody: String?,
        readTimeoutMs: Int
    ): String {
        require(apiKey.isNotBlank()) { "API-ключ пуст" }
        val connection = (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "AutoDiagnosticMVP/${BuildConfig.VERSION_NAME}")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }

        try {
            if (jsonBody != null) {
                connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(jsonBody) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream.readFully()
            if (code !in 200..299) {
                val message = runCatching {
                    val json = JSONObject(body)
                    val error = json.opt("error")
                    when (error) {
                        is JSONObject -> error.optString("message").ifBlank { error.toString() }
                        is String -> error
                        else -> body.take(800)
                    }
                }.getOrElse { body.take(800) }
                throw IllegalStateException("xAI HTTP $code: $message")
            }
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun extractContent(value: Any?): String = when (value) {
        is String -> value
        is JSONArray -> buildString {
            for (i in 0 until value.length()) {
                val item = value.opt(i)
                when (item) {
                    is String -> append(item)
                    is JSONObject -> {
                        val text = item.optString("text")
                        if (text.isNotBlank()) append(text)
                    }
                }
            }
        }
        else -> value?.toString().orEmpty()
    }

    private fun InputStream?.readFully(): String {
        if (this == null) return ""
        return BufferedReader(InputStreamReader(this, Charsets.UTF_8)).use { reader ->
            buildString {
                var line: String?
                while (true) {
                    line = reader.readLine() ?: break
                    append(line)
                    append('\n')
                }
            }
        }
    }

    private fun JSONObject.optNullableInt(name: String): Int? =
        if (has(name) && !isNull(name)) optInt(name) else null
}

object DiagnosticAiPromptBuilder {
    private val diagnosticKeys = listOf(
        "rpm",
        "coolant_c",
        "engine_load",
        "stft_b1",
        "ltft_b1",
        "map_kpa",
        "maf_gps",
        "throttle",
        "o2_b1s1_v",
        "o2_b1s2_v",
        "timing_advance",
        "module_voltage",
        "adapter_voltage",
        "speed_kmh"
    )

    fun build(state: DiagnosticUiState, audience: DiagnosticAudience = state.aiAudience): String = buildString {
        appendLine("Нужно дать предварительное диагностическое заключение по OBD-II данным автомобиля.")
        appendLine("Не подменяй физические измерения и не утверждай, что конкретная деталь сломана, если данных недостаточно.")
        appendLine()
        appendLine("АВТОМОБИЛЬ")
        appendLine("Марка: ${state.vehicle.brand.ifBlank { "не указана" }}")
        appendLine("Модель: ${state.vehicle.model.ifBlank { "не указана" }}")
        appendLine("Год: ${state.vehicle.year.ifBlank { "не указан" }}")
        appendLine("Двигатель: ${state.vehicle.engine.ifBlank { "не указан" }}")
        appendLine("Пробег: ${state.vehicle.mileageKm.ifBlank { "не указан" }} км")
        appendLine("VIN: считан=${state.vin.isNotBlank()} (сам VIN намеренно не передаётся ИИ)")
        appendLine()
        appendLine("АДАПТЕР И СВЯЗЬ")
        appendLine("ELM: ${state.adapterInfo.version}; протокол: ${state.adapterInfo.protocol} (${state.adapterInfo.protocolNumber})")
        appendLine("Напряжение: ${state.adapterInfo.voltage}; средний ответ: ${state.adapterInfo.averageResponseMs} мс; таймауты: ${state.adapterInfo.timeouts}; malformed: ${state.adapterInfo.invalidResponses}")
        val adapterAssessment = AdapterCapabilityResolver.resolve(state)
        appendLine("Оценка связи: ${adapterAssessment.score}/100, уровень данных: ${adapterAssessment.coverageLevel.title}")
        appendLine("Режим ответа: ${audience.title}")
        appendLine()
        appendLine("ЛОКАЛЬНЫЕ ПРЕДВАРИТЕЛЬНЫЕ НАБЛЮДЕНИЯ")
        val localFindings = LocalDiagnosticEngine.analyze(state)
        if (localFindings.isEmpty()) appendLine("Нет") else localFindings.forEach { finding ->
            appendLine("- ${finding.severity.title}: ${finding.title}; evidence=${finding.evidence}; next=${finding.nextStep}; confidence=${finding.confidencePercent}%")
        }
        appendLine()
        appendLine("КАЧЕСТВО ЧТЕНИЯ")
        appendLine("supported PID: ${state.dataQuality.pidDiscovery.name}; monitor: ${state.dataQuality.monitor.name}; VIN: ${state.dataQuality.vin.name}; freeze: ${state.dataQuality.freezeFrame.name}")
        appendLine("DTC read: confirmed=${state.dataQuality.dtc.confirmed.name}; pending=${state.dataQuality.dtc.pending.name}; permanent=${state.dataQuality.dtc.permanent.name}")
        if (state.dataQuality.warnings.isNotEmpty()) appendLine("Warnings: ${state.dataQuality.warnings.joinToString(" | ")}")
        appendLine("ВАЖНО: FAILED/NOT_READ нельзя интерпретировать как нулевое значение или отсутствие неисправности.")
        appendLine()
        appendLine("СОСТОЯНИЕ ЭБУ")
        appendLine("MIL/Check Engine: ${if (state.dataQuality.monitor == ReadStatus.SUCCESS) state.monitorStatus.milOn else "UNKNOWN"}; confirmed DTC count ECU: ${if (state.dataQuality.monitor == ReadStatus.SUCCESS) state.monitorStatus.confirmedDtcCount else "UNKNOWN"}")
        appendLine("Fuel system 1: ${state.fuelSystemStatus.primaryLabel}")
        appendLine("Fuel system 2: ${state.fuelSystemStatus.secondaryLabel}")
        appendLine()
        appendLine("DTC")
        if (state.dtcs.isEmpty()) {
            if (state.dataQuality.dtc.confirmed == ReadStatus.EMPTY && state.dataQuality.dtc.pending == ReadStatus.EMPTY) {
                appendLine("Confirmed/pending DTC надёжно считаны: список пуст")
            } else {
                appendLine("Список DTC пуст, однако чтение не подтверждено полностью. Не делай вывод 'ошибок нет'.")
            }
        } else {
            state.dtcs.forEach { appendLine("- ${it.status}: ${it.code} — ${it.description}") }
        }
        appendLine()
        appendLine("FREEZE FRAME")
        appendLine("Trigger: ${state.freezeFrame.triggeredBy ?: "не определён"}")
        if (state.freezeFrame.values.isEmpty()) appendLine("Нет данных")
        else state.freezeFrame.values.toSortedMap().forEach { (key, value) -> appendLine("- $key=$value") }
        appendLine()
        appendLine("СИМПТОМЫ ВЛАДЕЛЬЦА")
        appendLine(if (state.selectedSymptoms.isEmpty()) "Не отмечены" else state.selectedSymptoms.sorted().joinToString(", "))
        appendLine("Комментарий: ${state.notes.ifBlank { "нет" }}")
        appendLine()
        appendLine("LIVE DATA: СТАТИСТИКА ПО ФАЗАМ")
        appendPhaseStatistics(state)
        appendLine()
        appendLine("КРИТИЧЕСКИЕ СЫРЫЕ OBD-ОТВЕТЫ")
        appendCriticalRaw(state)
        appendLine()
        appendLine("Сформируй ответ для режима: ${audience.title}.")
        when (audience) {
            DiagnosticAudience.OWNER -> {
                appendLine("1. Что происходит простыми словами.")
                appendLine("2. Насколько это срочно: низкая/средняя/высокая срочность.")
                appendLine("3. Что подтверждается данными, а что пока только вероятно.")
                appendLine("4. Что проверить первым, начиная с простого и дешёвого.")
                appendLine("5. Можно ли ездить сейчас и при каких признаках нужно остановиться.")
                appendLine("6. Какие дополнительные данные нужно снять приложением.")
            }
            DiagnosticAudience.PROFESSIONAL -> {
                appendLine("1. Technical summary.")
                appendLine("2. Evidence: DTC/freeze frame/live data с конкретными значениями.")
                appendLine("3. Differential diagnosis по убыванию вероятности, аргументы за/против.")
                appendLine("4. Следующий диагностический тест и ожидаемый результат для каждой гипотезы.")
                appendLine("5. Ограничения текущего OBD-набора и какие manufacturer-specific данные были бы полезны.")
                appendLine("6. Уровень уверенности.")
            }
        }
    }

    fun buildConnectionTroubleshooting(state: DiagnosticUiState): String = buildString {
        appendLine("Нужно разобрать проблему связи автомобильного диагностического приложения с автомобилем.")
        appendLine("Это режим protocol/package troubleshooting. Не выдумывай поддержку сети или команды, если она не подтверждена.")
        appendLine("Текущий direct API НЕ имеет гарантированного web-research: опирайся только на переданный контекст и явно перечисляй, что нужно проверить по документации/внешним источникам.")
        appendLine()
        appendLine("АВТОМОБИЛЬ")
        appendLine("${state.vehicle.brand} ${state.vehicle.model} ${state.vehicle.year}; engine=${state.vehicle.engine}")
        appendLine("VIN считан=${state.vin.isNotBlank()}, сам VIN не передаётся")
        appendLine()
        appendLine("ТРАНСПОРТ И АДАПТЕР")
        appendLine("transport=${state.connectionMode}; channel=${state.connectionLabel}")
        appendLine("ELM=${state.adapterInfo.version}; protocol=${state.adapterInfo.protocol} (${state.adapterInfo.protocolNumber})")
        appendLine("ECU link=${state.ecuConnectionState.name}; message=${state.communicationMessage}")
        appendLine("avg=${state.adapterInfo.averageResponseMs}ms; timeouts=${state.adapterInfo.timeouts}; busErrors=${state.adapterInfo.busErrors}; malformed=${state.adapterInfo.invalidResponses}")
        appendLine()
        appendLine("VEHICLE PACKAGE")
        val pkg = state.vehiclePackage
        if (pkg == null) {
            appendLine("package=not resolved")
        } else {
            appendLine("id=${pkg.packageId}; version=${pkg.version}; confidence=${pkg.confidencePercent}%; source=${pkg.source}")
            appendLine("networks=${pkg.networks.joinToString { it.kind.name + ":" + it.requiredForBasicScan }}")
            appendLine("expectedModules=${pkg.expectedModules.joinToString()}")
            appendLine("features=${pkg.features.joinToString { it.name }}")
            appendLine("notes=${pkg.notes}")
        }
        appendLine()
        appendLine("PROTOCOL PROBES")
        if (state.protocolProbeResults.isEmpty()) appendLine("Не выполнялись") else state.protocolProbeResults.forEach {
            appendLine("${it.protocolNumber} ${it.protocolName}: ${it.status}; ${it.elapsedMs ?: -1}ms; selected=${it.selected}; response=${it.responsePreview}")
        }
        appendLine()
        appendLine("DATA QUALITY")
        appendLine("pidDiscovery=${state.dataQuality.pidDiscovery}; monitor=${state.dataQuality.monitor}; VIN=${state.dataQuality.vin}; freeze=${state.dataQuality.freezeFrame}")
        appendLine("DTC confirmed=${state.dataQuality.dtc.confirmed}; pending=${state.dataQuality.dtc.pending}; permanent=${state.dataQuality.dtc.permanent}")
        appendLine("warnings=${state.dataQuality.warnings.joinToString(" | ")}")
        appendLine()
        appendLine("RECENT COMMUNICATION EVENTS")
        state.events.takeLast(40).forEach { appendLine("${it.type}: ${it.message}") }
        appendLine()
        appendLine("RECENT RAW ERRORS")
        state.rawLog.filter { it.direction in setOf("TIMEOUT", "TRANSPORT_ERROR") || it.text.contains("ERROR", true) || it.text.contains("NO DATA", true) }
            .takeLast(40)
            .forEach { appendLine("${it.direction}: ${it.text.take(240)}") }
        appendLine()
        appendLine("Ответь по структуре:")
        appendLine("1. На каком слое наиболее вероятна проблема: телефон↔адаптер / ELM↔авто / физическая сеть / протокол / ECU address/session / vehicle package.")
        appendLine("2. Какие факты это подтверждают.")
        appendLine("3. Какие безопасные read-only проверки сделать следующими.")
        appendLine("4. Похоже ли это на отсутствие/неполноту Vehicle Package, и что именно пакет должен знать.")
        appendLine("5. Есть ли признаки аппаратного ограничения адаптера, которое нельзя исправить программой.")
        appendLine("6. Какие внешние документы/источники нужно исследовать позже backend AI-agent'ом.")
        appendLine("Не предлагай автоматически выполнять write/actuation/coding команды.")
    }

    private fun StringBuilder.appendPhaseStatistics(state: DiagnosticUiState) {
        if (state.samples.isEmpty()) {
            appendLine("Нет записанной live-сессии. Текущие значения:")
            state.liveValues.values.sortedBy { it.key }.forEach {
                appendLine("- ${it.key}=${fmt(it.value)} ${it.unit}")
            }
            return
        }

        state.samples.groupBy { it.phase }.forEach { (phase, samples) ->
            appendLine("Фаза ${phase.name}, точек=${samples.size}")
            diagnosticKeys.forEach { key ->
                val values = samples.mapNotNull { it.values[key] }
                if (values.isNotEmpty()) {
                    val stats = stats(values)
                    appendLine("- $key: min=${fmt(stats.min)}, avg=${fmt(stats.avg)}, max=${fmt(stats.max)}, sd=${fmt(stats.sd)}, n=${values.size}")
                    if (key == "o2_b1s1_v" || key == "o2_b1s2_v") {
                        appendLine("  crossings_0.45V=${crossings(values, 0.45)}")
                    }
                }
            }
            val statuses = samples.mapNotNull { it.textValues["fuel_system_1_status"] }.distinct()
            if (statuses.isNotEmpty()) appendLine("- fuel_system_1_status: ${statuses.joinToString(" | ")}")
        }
    }

    private fun StringBuilder.appendCriticalRaw(state: DiagnosticUiState) {
        val interesting = setOf("0101", "0103", "03", "07", "0A", "020200")
        var lastTx: String? = null
        var emitted = 0
        state.rawLog.forEach { entry ->
            if (entry.direction == "TX") {
                lastTx = entry.text.trim().uppercase()
            } else if (entry.direction == "RX" && lastTx in interesting && emitted < 20) {
                val cleaned = entry.text.replace("\r", " ").replace("\n", " ").replace(Regex("\\s+"), " ").trim().take(500)
                appendLine("$lastTx -> $cleaned")
                emitted++
            }
        }
        if (emitted == 0) appendLine("Нет подходящих сырых ответов")
    }

    private data class Stats(val min: Double, val avg: Double, val max: Double, val sd: Double)

    private fun stats(values: List<Double>): Stats {
        val avg = values.average()
        val variance = values.sumOf { (it - avg) * (it - avg) } / values.size.coerceAtLeast(1)
        return Stats(values.minOrNull() ?: 0.0, avg, values.maxOrNull() ?: 0.0, sqrt(variance))
    }

    private fun crossings(values: List<Double>, threshold: Double): Int {
        if (values.size < 2) return 0
        var count = 0
        var previous = values.first() >= threshold
        values.drop(1).forEach { value ->
            val current = value >= threshold
            if (current != previous) count++
            previous = current
        }
        return count
    }

    private fun fmt(value: Double): String = "%.3f".format(java.util.Locale.US, value)
}
