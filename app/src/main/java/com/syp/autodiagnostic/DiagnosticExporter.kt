package com.syp.autodiagnostic

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DiagnosticExporter {
    data class Result(val file: File, val uri: Uri)

    fun export(context: Context, state: DiagnosticUiState): Result {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
            .withZone(ZoneId.systemDefault())
            .format(Instant.now())
        val zipFile = File(exportDir, "AutoDiagnostic_$timestamp.zip")

        ZipOutputStream(FileOutputStream(zipFile)).use { zip ->
            addText(zip, "manifest.json", manifestJson(state).toString(2))
            addText(zip, "vehicle.json", vehicleJson(state).toString(2))
            addText(zip, "adapter.json", adapterJson(state).toString(2))
            addText(zip, "platform-assessment.json", platformAssessmentJson(state).toString(2))
            addText(zip, "vehicle-package.json", vehiclePackageJson(state).toString(2))
            addText(zip, "protocol-scan.json", protocolScanJson(state).toString(2))
            addText(zip, "data-quality.json", dataQualityJson(state).toString(2))
            addText(zip, "engine-status.json", engineStatusJson(state).toString(2))
            addText(zip, "supported-pids.json", supportedPidsJson(state).toString(2))
            addText(zip, "dtc.json", dtcJson(state).toString(2))
            addText(zip, "freeze-frame.json", freezeFrameJson(state).toString(2))
            addText(zip, "symptoms.json", symptomsJson(state).toString(2))
            addText(zip, "session-events.json", eventsJson(state).toString(2))
            addText(zip, "live-data.csv", liveDataCsv(state))
            addText(zip, "raw-obd.log", rawLog(state))
            addText(zip, "summary.txt", readableSummary(state))
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile
        )
        return Result(zipFile, uri)
    }

    private fun addText(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        BufferedWriter(OutputStreamWriter(zip, Charsets.UTF_8)).apply {
            write(text)
            flush()
        }
        zip.closeEntry()
    }

    private fun manifestJson(state: DiagnosticUiState) = JSONObject().apply {
        put("format", "auto-diagnostic-mvp")
        put("formatVersion", 5)
        put("appVersion", BuildConfig.VERSION_NAME)
        put("createdAt", Instant.now().toString())
        put("timezone", ZoneId.systemDefault().id)
        put("connectionMode", state.connectionMode.name.lowercase())
        put("sampleCount", state.samples.size)
        put("eventCount", state.events.size)
        put("rawLogCount", state.rawLog.size)
        put("fullIdentifiersIncluded", state.includeSensitiveIdentifiers)
        put("guidedTestStage", state.guidedTestStage.name)
        put("aiAudience", state.aiAudience.name.lowercase())
        put("aiLastTask", state.aiLastTask)
        put("ecuConnectionState", state.ecuConnectionState.name.lowercase())
        put("warning", "Предварительные диагностические данные. Не заменяют физическую проверку автомобиля.")
    }

    private fun vehicleJson(state: DiagnosticUiState) = JSONObject().apply {
        put("vin", exportedVin(state))
        put("vinMasked", !state.includeSensitiveIdentifiers && state.vin.isNotBlank())
        put("brand", state.vehicle.brand.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        put("model", state.vehicle.model.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        put("year", state.vehicle.year.toIntOrNull() ?: JSONObject.NULL)
        put("engine", state.vehicle.engine.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        put("mileageKm", state.vehicle.mileageKm.toLongOrNull() ?: JSONObject.NULL)
    }

    private fun adapterJson(state: DiagnosticUiState) = JSONObject().apply {
        put("name", state.adapterInfo.name)
        put("version", state.adapterInfo.version)
        put("protocol", state.adapterInfo.protocol)
        put("protocolNumber", state.adapterInfo.protocolNumber)
        put("voltage", state.adapterInfo.voltage)
        put("averageResponseMs", state.adapterInfo.averageResponseMs)
        put("timeouts", state.adapterInfo.timeouts)
        put("invalidResponses", state.adapterInfo.invalidResponses)
        put("busErrors", state.adapterInfo.busErrors)
        put("connectionMode", state.connectionMode.name.lowercase())
        put("connectionLabel", state.connectionLabel)
        put("ecuConnectionState", state.ecuConnectionState.name.lowercase())
        put("communicationMessage", state.communicationMessage)
        if (state.connectionMode == ConnectionMode.WIFI) {
            put("wifiHost", state.wifiHost)
            put("wifiPort", state.wifiPort.toIntOrNull() ?: JSONObject.NULL)
        }
        if (state.connectionMode == ConnectionMode.USB) {
            val usb = state.usbDevices.firstOrNull { it.deviceId == state.selectedUsbDeviceId }
            put("usb", if (usb == null) JSONObject.NULL else JSONObject().apply {
                put("vendorId", usb.vendorId)
                put("productId", usb.productId)
                put("driver", usb.driverName)
                put("portCount", usb.portCount)
                put("baudRate", state.usbBaudRate.toIntOrNull() ?: JSONObject.NULL)
            })
        }
        val address = state.selectedDeviceAddress
        put(
            "selectedBluetoothAddress",
            when {
                address.isNullOrBlank() -> JSONObject.NULL
                state.includeSensitiveIdentifiers -> address
                else -> maskMac(address)
            }
        )
    }

    private fun platformAssessmentJson(state: DiagnosticUiState) = JSONObject().apply {
        val assessment = AdapterCapabilityResolver.resolve(state)
        put("adapterScore", assessment.score)
        put("adapterTitle", assessment.title)
        put("adapterSummary", assessment.summary)
        put("likelyClone", assessment.likelyClone)
        put("coverageLevel", assessment.coverageLevel.name.lowercase())
        put("standardCoveragePercent", DiagnosticCoverageSummary.percent(state))
        put("capabilities", JSONArray().apply {
            assessment.capabilities.forEach { capability ->
                put(JSONObject().apply {
                    put("id", capability.id)
                    put("title", capability.title)
                    put("status", capability.status.name.lowercase())
                    put("detail", capability.detail)
                })
            }
        })
        put("localFindings", JSONArray().apply {
            LocalDiagnosticEngine.analyze(state).forEach { finding ->
                put(JSONObject().apply {
                    put("severity", finding.severity.name.lowercase())
                    put("title", finding.title)
                    put("evidence", finding.evidence)
                    put("nextStep", finding.nextStep)
                    put("confidencePercent", finding.confidencePercent)
                })
            }
        })
    }

    private fun vehiclePackageJson(state: DiagnosticUiState) = JSONObject().apply {
        val pkg = state.vehiclePackage
        if (pkg == null) {
            put("resolved", false)
        } else {
            put("resolved", true)
            put("id", pkg.packageId)
            put("version", pkg.version)
            put("title", pkg.title)
            put("confidencePercent", pkg.confidencePercent)
            put("source", pkg.source)
            put("networks", JSONArray().apply {
                pkg.networks.forEach { network ->
                    put(JSONObject().apply {
                        put("kind", network.kind.name.lowercase())
                        put("requiredForBasicScan", network.requiredForBasicScan)
                        put("detail", network.detail)
                    })
                }
            })
            put("expectedModules", JSONArray(pkg.expectedModules))
            put("features", JSONArray(pkg.features.map { it.name.lowercase() }))
            put("notes", pkg.notes)
        }
        put("catalogStatus", state.packageCatalogStatus)
        put("safety", "remote packages are intended to be declarative/signed; arbitrary executable code is not loaded")
    }

    private fun protocolScanJson(state: DiagnosticUiState) = JSONObject().apply {
        put("selectedProtocol", state.adapterInfo.protocolNumber)
        put("selectedProtocolName", state.adapterInfo.protocol)
        put("ecuConnectionState", state.ecuConnectionState.name.lowercase())
        put("results", JSONArray().apply {
            state.protocolProbeResults.forEach { result ->
                put(JSONObject().apply {
                    put("protocolNumber", result.protocolNumber)
                    put("protocolName", result.protocolName)
                    put("status", result.status.name.lowercase())
                    put("elapsedMs", result.elapsedMs ?: JSONObject.NULL)
                    put("selected", result.selected)
                    put("responsePreview", result.responsePreview)
                })
            }
        })
    }

    private fun dataQualityJson(state: DiagnosticUiState) = JSONObject().apply {
        val quality = state.dataQuality
        put("pidDiscovery", quality.pidDiscovery.name.lowercase())
        put("monitor", quality.monitor.name.lowercase())
        put("vin", quality.vin.name.lowercase())
        put("freezeFrame", quality.freezeFrame.name.lowercase())
        put("dtc", JSONObject().apply {
            put("confirmed", quality.dtc.confirmed.name.lowercase())
            put("pending", quality.dtc.pending.name.lowercase())
            put("permanent", quality.dtc.permanent.name.lowercase())
            put("lastReadAt", quality.dtc.lastReadAtMs?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
        })
        put("lastQuickScanAt", quality.lastQuickScanAtMs?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
        put("warnings", JSONArray(quality.warnings))
        put("staleSamplesSuppressed", quality.staleSamplesSuppressed)
        put("rawLogTruncated", quality.rawLogTruncated)
        put("pidAvailability", JSONObject().apply {
            state.pidAvailability.toSortedMap().forEach { (pid, availability) ->
                put("0x%02X".format(pid), availability.name.lowercase())
            }
        })
        put("note", "unsupported/no-data/BUS errors from unknown PID probes are separated from malformed adapter responses; samples contain only fresh values from their polling cycle")
    }

    private fun engineStatusJson(state: DiagnosticUiState) = JSONObject().apply {
        put("monitorReadStatus", state.dataQuality.monitor.name.lowercase())
        put("milOn", if (state.dataQuality.monitor == ReadStatus.SUCCESS) state.monitorStatus.milOn else JSONObject.NULL)
        put("confirmedDtcCountReportedByEcu", if (state.dataQuality.monitor == ReadStatus.SUCCESS) state.monitorStatus.confirmedDtcCount else JSONObject.NULL)
        put("fuelSystem1", JSONObject().apply {
            put("code", state.fuelSystemStatus.primaryCode ?: JSONObject.NULL)
            put("status", state.fuelSystemStatus.primaryLabel)
        })
        put("fuelSystem2", JSONObject().apply {
            put("code", state.fuelSystemStatus.secondaryCode ?: JSONObject.NULL)
            put("status", state.fuelSystemStatus.secondaryLabel)
        })
    }

    private fun supportedPidsJson(state: DiagnosticUiState) = JSONObject().apply {
        val mode01 = JSONArray()
        state.supportedPids.sorted().forEach { pid -> mode01.put("0x%02X".format(pid)) }
        val mode02 = JSONArray()
        state.freezeFrame.supportedPids.sorted().forEach { pid -> mode02.put("0x%02X".format(pid)) }
        put("mode01", mode01)
        put("mode01DiscoveryStatus", state.dataQuality.pidDiscovery.name.lowercase())
        put("availability", JSONObject().apply {
            state.pidAvailability.toSortedMap().forEach { (pid, availability) -> put("0x%02X".format(pid), availability.name.lowercase()) }
        })
        put("mode02FreezeFrame", mode02)
    }

    private fun dtcJson(state: DiagnosticUiState) = JSONObject().apply {
        fun entries(status: String): JSONArray = JSONArray().apply {
            state.dtcs.filter { it.status == status }.forEach { entry ->
                put(JSONObject().apply {
                    put("code", entry.code)
                    put("status", entry.status)
                    put("description", entry.description)
                })
            }
        }
        put("readStatus", JSONObject().apply {
            put("confirmed", state.dataQuality.dtc.confirmed.name.lowercase())
            put("pending", state.dataQuality.dtc.pending.name.lowercase())
            put("permanent", state.dataQuality.dtc.permanent.name.lowercase())
            put("lastReadAt", state.dataQuality.dtc.lastReadAtMs?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
        })
        put("confirmed", entries("confirmed"))
        put("pending", entries("pending"))
        put("permanent", entries("permanent"))
    }

    private fun freezeFrameJson(state: DiagnosticUiState) = JSONObject().apply {
        put("triggeredBy", state.freezeFrame.triggeredBy ?: JSONObject.NULL)
        put("values", JSONObject().apply {
            state.freezeFrame.values.forEach { (key, value) -> put(key, value) }
        })
        put("supportedPids", JSONArray().apply {
            state.freezeFrame.supportedPids.sorted().forEach { put("0x%02X".format(it)) }
        })
        put("rawResponses", JSONObject().apply {
            state.freezeFrame.rawResponses.forEach { (key, value) -> put(key, value) }
        })
    }

    private fun symptomsJson(state: DiagnosticUiState) = JSONObject().apply {
        put("selected", JSONArray(state.selectedSymptoms.sorted()))
        put("notes", state.notes)
    }

    private fun eventsJson(state: DiagnosticUiState) = JSONArray().apply {
        state.events.forEach { event ->
            put(JSONObject().apply {
                put("timestampMs", event.timestampMs)
                put("timestamp", Instant.ofEpochMilli(event.timestampMs).toString())
                put("type", event.type)
                put("message", event.message)
            })
        }
    }

    private fun liveDataCsv(state: DiagnosticUiState): String {
        val numericKeys = buildList {
            addAll(PidCatalog.live.map { it.key })
            add("adapter_voltage")
            add("fuel_system_1_code")
            add("fuel_system_2_code")
        }.distinct()
        val textKeys = listOf("fuel_system_1_status", "fuel_system_2_status")
        val header = buildList {
            add("timestamp_ms")
            add("timestamp_iso")
            add("phase")
            addAll(numericKeys)
            addAll(textKeys)
        }.joinToString(",")

        return buildString {
            appendLine(header)
            state.samples.forEach { sample ->
                val row = buildList {
                    add(sample.timestampMs.toString())
                    add(Instant.ofEpochMilli(sample.timestampMs).toString())
                    add(sample.phase.name)
                    numericKeys.forEach { key -> add(sample.values[key]?.toString() ?: "") }
                    textKeys.forEach { key -> add(csvEscape(sample.textValues[key].orEmpty())) }
                }
                appendLine(row.joinToString(","))
            }
        }
    }

    private fun rawLog(state: DiagnosticUiState): String = buildString {
        var lastCommand: String? = null
        state.rawLog.forEach { entry ->
            val time = Instant.ofEpochMilli(entry.timestampMs)
            append(time)
            append(" [")
            append(entry.direction)
            append("] ")

            if (entry.direction == "TX") lastCommand = entry.text.trim().uppercase()
            var text = entry.text.replace("\r", "\\r").replace("\n", "\\n")
            if (!state.includeSensitiveIdentifiers) {
                text = if (entry.direction == "RX" && lastCommand == "0902") {
                    "[VIN RESPONSE MASKED]"
                } else {
                    state.vin.takeIf { it.isNotBlank() }?.let { text = text.replace(it, maskVin(it)) }
                    state.selectedDeviceAddress?.let { text = text.replace(it, maskMac(it)) }
                    text
                }
            }
            append(text)
            entry.elapsedMs?.let { append(" (${it}ms)") }
            appendLine()
        }
    }

    private fun readableSummary(state: DiagnosticUiState): String = buildString {
        appendLine("AUTO DIAGNOSTIC MVP ${BuildConfig.VERSION_NAME} — ЭКСПОРТ ДЛЯ АНАЛИЗА")
        appendLine("Создан: ${Instant.now()}")
        appendLine()
        appendLine("Автомобиль: ${state.vehicle.brand} ${state.vehicle.model} ${state.vehicle.year}, ${state.vehicle.engine}")
        appendLine("Пробег: ${state.vehicle.mileageKm.ifBlank { "не указан" }} км")
        appendLine("VIN: ${exportedVin(state)}")
        appendLine("Адаптер: ${state.adapterInfo.name}")
        appendLine("Версия: ${state.adapterInfo.version}")
        appendLine("Транспорт: ${state.connectionMode} / ${state.connectionLabel}")
        appendLine("Протокол: ${state.adapterInfo.protocol} (${state.adapterInfo.protocolNumber})")
        appendLine("Связь с ЭБУ: ${state.ecuConnectionState.title} — ${state.communicationMessage}")
        appendLine("Напряжение: ${state.adapterInfo.voltage}")
        val assessment = AdapterCapabilityResolver.resolve(state)
        appendLine("Качество связи: ${assessment.score}/100 — ${assessment.title}")
        appendLine("Уровень данных: ${assessment.coverageLevel.title}; стандартное покрытие ${DiagnosticCoverageSummary.percent(state)}%")
        appendLine("Режим ИИ: ${state.aiAudience.title}; lastTask=${state.aiLastTask}")
        state.vehiclePackage?.let { pkg ->
            appendLine("Vehicle Package: ${pkg.title} (${pkg.packageId} ${pkg.version}), confidence=${pkg.confidencePercent}%")
            appendLine("Ожидаемые сети: ${pkg.networks.joinToString { it.kind.name }}")
        }
        appendLine()
        appendLine("Локальные предварительные наблюдения:")
        val findings = LocalDiagnosticEngine.analyze(state)
        if (findings.isEmpty()) appendLine("- нет") else findings.forEach { finding ->
            appendLine("- ${finding.severity.title}: ${finding.title} (${finding.confidencePercent}%) — ${finding.evidence}")
        }
        appendLine()
        appendLine("Check Engine: ${when (state.dataQuality.monitor) {
            ReadStatus.SUCCESS -> if (state.monitorStatus.milOn) "включён" else "выключен"
            else -> "не определён (${state.dataQuality.monitor.title})"
        }}")
        appendLine("DTC count PID 0101: ${if (state.dataQuality.monitor == ReadStatus.SUCCESS) state.monitorStatus.confirmedDtcCount else "не считан"}")
        appendLine("Статус чтения DTC: confirmed=${state.dataQuality.dtc.confirmed.title}; pending=${state.dataQuality.dtc.pending.title}; permanent=${state.dataQuality.dtc.permanent.title}")
        appendLine("Топливная система 1: ${state.fuelSystemStatus.primaryLabel}")
        appendLine("Топливная система 2: ${state.fuelSystemStatus.secondaryLabel}")
        appendLine()
        appendLine("Ошибки:")
        if (state.dtcs.isEmpty()) {
            if (state.dataQuality.dtc.confirmed == ReadStatus.EMPTY && state.dataQuality.dtc.pending == ReadStatus.EMPTY) {
                appendLine("- считаны: confirmed/pending DTC не обнаружены")
            } else {
                appendLine("- список пуст, однако чтение DTC не было полностью подтверждено")
            }
        }
        state.dtcs.forEach { appendLine("- ${it.code} [${it.status}]: ${it.description}") }
        appendLine()
        appendLine("Freeze frame: ${state.freezeFrame.triggeredBy ?: "код не определён"}")
        appendLine("Симптомы: ${state.selectedSymptoms.joinToString().ifBlank { "не указаны" }}")
        appendLine("Комментарий: ${state.notes.ifBlank { "нет" }}")
        appendLine()
        appendLine("Записано свежих точек live data: ${state.samples.size}")
        appendLine("Stale-точек подавлено: ${state.dataQuality.staleSamplesSuppressed}")
        appendLine("Raw log entries: ${state.rawLog.size}; truncated=${state.dataQuality.rawLogTruncated}")
        appendLine("Текущая диагностическая фаза: ${state.phase.name}")
        appendLine("Сценарий прогретого двигателя: ${state.guidedTestStage.title}")
        appendLine()
        appendLine("Качество данных:")
        appendLine("- supported PID: ${state.dataQuality.pidDiscovery.title}")
        appendLine("- monitor/MIL: ${state.dataQuality.monitor.title}")
        appendLine("- VIN: ${state.dataQuality.vin.title}")
        appendLine("- freeze frame: ${state.dataQuality.freezeFrame.title}")
        state.dataQuality.warnings.forEach { appendLine("- предупреждение: $it") }
        appendLine()
        appendLine("Важно: файл предназначен для предварительного анализа. Не удаляйте ошибки до сохранения freeze frame и исходного отчёта.")
    }

    private fun exportedVin(state: DiagnosticUiState): Any = when {
        state.vin.isBlank() -> JSONObject.NULL
        state.includeSensitiveIdentifiers -> state.vin
        else -> maskVin(state.vin)
    }

    private fun maskVin(vin: String): String = when {
        vin.length < 8 -> "***"
        else -> vin.take(3) + "*".repeat((vin.length - 7).coerceAtLeast(1)) + vin.takeLast(4)
    }

    private fun maskMac(address: String): String {
        val parts = address.split(":")
        return if (parts.size == 6) "**:**:**:**:${parts[4]}:${parts[5]}" else "***"
    }

    private fun csvEscape(value: String): String {
        if (value.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return value
        return "\"${value.replace("\"", "\"\"")}\""
    }
}
