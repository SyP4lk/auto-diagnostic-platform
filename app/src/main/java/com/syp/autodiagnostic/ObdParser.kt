package com.syp.autodiagnostic

import kotlin.math.round

object ObdParser {
    fun normalizedHex(response: String): List<Int> {
        val cleanLines = response
            .replace("\r", "\n")
            .split('\n')
            .map { it.trim() }
            .filter { line ->
                line.isNotBlank() &&
                    line != ">" &&
                    !line.startsWith("SEARCHING", ignoreCase = true) &&
                    !line.startsWith("BUS INIT", ignoreCase = true) &&
                    !line.startsWith("STOPPED", ignoreCase = true) &&
                    !line.startsWith("NO DATA", ignoreCase = true) &&
                    !line.startsWith("UNABLE", ignoreCase = true) &&
                    !line.startsWith("CAN ERROR", ignoreCase = true) &&
                    !line.startsWith("ERROR", ignoreCase = true) &&
                    !line.matches(Regex("^[0-9A-Fa-f]{3}:.*"))
            }

        val tokens = mutableListOf<Int>()
        cleanLines.forEach { originalLine ->
            val line = originalLine
                .replace(Regex("^[0-9A-Fa-f]+:"), "")
                .replace(">", " ")
                .trim()

            val separated = Regex("(?i)(?<![0-9A-F])[0-9A-F]{2}(?![0-9A-F])")
                .findAll(line)
                .map { it.value }
                .toList()
            if (separated.isNotEmpty()) {
                separated.forEach { tokens += it.toInt(16) }
            } else {
                val continuous = line.replace(Regex("[^0-9A-Fa-f]"), "")
                if (continuous.length >= 4 && continuous.length % 2 == 0) {
                    continuous.chunked(2).forEach { tokens += it.toInt(16) }
                }
            }
        }
        return tokens
    }

    fun parseSupportedPids(
        response: String,
        basePid: Int = 0x00,
        responseMode: Int = 0x41,
        extraBytesAfterPid: Int = 0
    ): Set<Int> {
        val bytes = normalizedHex(response)
        val index = bytes.windowed(2).indexOfFirst { it[0] == responseMode && it[1] == basePid }
        val dataStart = index + 2 + extraBytesAfterPid
        if (index < 0 || bytes.size < dataStart + 4) return emptySet()
        val data = bytes.subList(dataStart, dataStart + 4)
        val result = mutableSetOf<Int>()
        data.forEachIndexed { byteIndex, value ->
            for (bit in 0..7) {
                if ((value and (1 shl (7 - bit))) != 0) {
                    result += basePid + byteIndex * 8 + bit + 1
                }
            }
        }
        return result
    }

    fun parseMonitorStatus(response: String): MonitorStatus? {
        val bytes = normalizedHex(response)
        val index = bytes.windowed(2).indexOfFirst { it[0] == 0x41 && it[1] == 0x01 }
        if (index < 0 || bytes.size <= index + 2) return null
        val a = bytes[index + 2]
        return MonitorStatus(
            milOn = (a and 0x80) != 0,
            confirmedDtcCount = a and 0x7F
        )
    }

    fun parseFuelSystemStatus(response: String): FuelSystemStatus? {
        val bytes = normalizedHex(response)
        val index = bytes.windowed(2).indexOfFirst { it[0] == 0x41 && it[1] == 0x03 }
        if (index < 0 || bytes.size <= index + 2) return null
        val first = bytes.getOrNull(index + 2)
        val second = bytes.getOrNull(index + 3)
        return FuelSystemStatus(
            primaryCode = first,
            primaryLabel = fuelSystemLabel(first),
            secondaryCode = second?.takeIf { it != 0 },
            secondaryLabel = if (second == null || second == 0) "не используется" else fuelSystemLabel(second)
        )
    }

    fun fuelSystemLabel(code: Int?): String = when (code) {
        0x01 -> "OPEN_LOOP: двигатель ещё не прогрет"
        0x02 -> "CLOSED_LOOP: коррекция по лямбда-зонду"
        0x04 -> "OPEN_LOOP: нагрузка или торможение двигателем"
        0x08 -> "OPEN_LOOP: неисправность системы"
        0x10 -> "CLOSED_LOOP: используется резервная коррекция"
        null, 0 -> "не используется"
        else -> "неизвестный статус 0x%02X".format(code)
    }

    fun parseLive(definition: PidCatalog.Definition, response: String): LiveValue? {
        val bytes = normalizedHex(response)
        val index = bytes.windowed(2).indexOfFirst { it[0] == 0x41 && it[1] == definition.pid }
        if (index < 0) return null
        val data = bytes.drop(index + 2)
        if (data.isEmpty()) return null

        val a = data.getOrElse(0) { 0 }
        val b = data.getOrElse(1) { 0 }
        val value = when (definition.pid) {
            0x04 -> a * 100.0 / 255.0
            0x05 -> a - 40.0
            0x06, 0x07 -> a * 100.0 / 128.0 - 100.0
            0x0B -> a.toDouble()
            0x0C -> (a * 256 + b) / 4.0
            0x0D -> a.toDouble()
            0x0E -> a / 2.0 - 64.0
            0x0F -> a - 40.0
            0x10 -> (a * 256 + b) / 100.0
            0x11, 0x2F -> a * 100.0 / 255.0
            0x14, 0x15 -> a / 200.0
            0x42 -> (a * 256 + b) / 1000.0
            else -> return null
        }

        return LiveValue(
            key = definition.key,
            label = definition.label,
            value = round(value * 100.0) / 100.0,
            unit = definition.unit,
            rawCommand = definition.command
        )
    }

    fun parseFreezeLive(definition: PidCatalog.Definition, response: String): LiveValue? {
        val bytes = normalizedHex(response)
        val index = bytes.windowed(2).indexOfFirst { it[0] == 0x42 && it[1] == definition.pid }
        if (index < 0) return null
        val data = bytes.drop(index + 3) // mode, pid, freeze-frame number
        if (data.isEmpty()) return null
        val synthetic = buildString {
            append("41 %02X ".format(definition.pid))
            append(data.joinToString(" ") { "%02X".format(it) })
        }
        return parseLive(definition, synthetic)
    }

    fun parseFreezeTrigger(response: String): String? {
        val bytes = normalizedHex(response)
        val index = bytes.windowed(2).indexOfFirst { it[0] == 0x42 && it[1] == 0x02 }
        if (index < 0 || bytes.size <= index + 4) return null
        val first = bytes[index + 3] // skip mode, PID and frame number
        val second = bytes[index + 4]
        return decodeDtc(first, second)
    }

    fun parseDtcs(
        response: String,
        responseMode: Int,
        status: String,
        hasCountByte: Boolean = false,
        expectedCount: Int? = null
    ): List<DtcEntry> {
        val bytes = normalizedHex(response)
        val start = bytes.indexOf(responseMode)
        if (start < 0) return emptyList()
        val rawData = bytes.drop(start + 1)
        if (rawData.isEmpty()) return emptyList()

        fun parse(skipCount: Boolean): List<DtcEntry> {
            val data = if (skipCount && rawData.isNotEmpty()) rawData.drop(1) else rawData
            val maximum = if (skipCount) rawData.firstOrNull()?.coerceAtMost(data.size / 2) else null
            val result = mutableListOf<DtcEntry>()
            var i = 0
            while (i + 1 < data.size && (maximum == null || result.size < maximum)) {
                val first = data[i]
                val second = data[i + 1]
                if (first == 0 && second == 0) {
                    i += 2
                    continue
                }
                result += DtcEntry(code = decodeDtc(first, second), status = status)
                i += 2
            }
            return result.distinctBy { it.code to it.status }
        }

        val withCount = parse(skipCount = true)
        val withoutCount = parse(skipCount = false)
        return when {
            expectedCount != null && withCount.size == expectedCount -> withCount
            expectedCount != null && withoutCount.size == expectedCount -> withoutCount
            hasCountByte -> withCount
            else -> withoutCount
        }
    }

    private fun decodeDtc(first: Int, second: Int): String {
        val family = when ((first and 0xC0) shr 6) {
            0 -> 'P'
            1 -> 'C'
            2 -> 'B'
            else -> 'U'
        }
        val digit1 = (first and 0x30) shr 4
        val digit2 = first and 0x0F
        val digit3 = (second and 0xF0) shr 4
        val digit4 = second and 0x0F
        return "$family$digit1${digit2.toString(16)}${digit3.toString(16)}${digit4.toString(16)}".uppercase()
    }

    fun parseVin(response: String): String? {
        val bytes = normalizedHex(response)
        val modeIndex = bytes.indexOf(0x49)
        if (modeIndex < 0) return null

        val payload = mutableListOf<Int>()
        var i = modeIndex
        while (i < bytes.size) {
            if (bytes[i] == 0x49 && bytes.getOrNull(i + 1) == 0x02) {
                i += 3 // mode, PID, frame counter
                while (i < bytes.size && bytes[i] != 0x49) {
                    payload += bytes[i]
                    i++
                }
            } else {
                i++
            }
        }

        val vin = payload
            .filter { it in 0x20..0x7E }
            .map { it.toChar() }
            .joinToString("")
            .replace("\u0000", "")
            .trim()
        return vin.takeIf { it.length >= 10 }?.take(17)
    }

    fun parseVoltage(response: String): String =
        parseVoltageValue(response)?.let { "%.2f V".format(it) } ?: "—"

    fun parseVoltageValue(response: String): Double? {
        val match = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*V", RegexOption.IGNORE_CASE).find(response)
        return match?.groupValues?.get(1)?.toDoubleOrNull()
    }

    fun parseProtocolNumber(response: String): String? {
        val cleaned = response
            .replace(">", " ")
            .replace("\r", " ")
            .replace("\n", " ")
            .uppercase()
        return Regex("(?:^|\\s)A?([0-9A-C])(?:\\s|$)")
            .find(cleaned)
            ?.groupValues
            ?.get(1)
    }

    fun isCanProtocol(protocolNumber: String?): Boolean =
        protocolNumber?.uppercase() in setOf("6", "7", "8", "9", "A", "B", "C")


    fun classifyResponse(command: String, response: String): CommandStatus {
        val upper = response.uppercase()
        if (response.isBlank()) return CommandStatus.MALFORMED
        if (upper.contains("NO DATA")) return CommandStatus.NO_DATA
        if (upper.contains("UNABLE TO CONNECT") || upper.contains("CAN ERROR") || upper.contains("BUS ERROR") || upper.contains("BUS INIT") && upper.contains("ERROR")) {
            return CommandStatus.BUS_ERROR
        }
        if (upper.contains("?")) return CommandStatus.UNSUPPORTED
        if (isNegativeResponse(response)) {
            val nrc = parseNegativeResponseCode(response)
            return if (nrc == 0x11 || nrc == 0x12 || nrc == 0x31) CommandStatus.UNSUPPORTED else CommandStatus.MALFORMED
        }
        if (upper.contains("ERROR")) return CommandStatus.MALFORMED
        return if (isPositiveResponse(command, response)) CommandStatus.SUCCESS else CommandStatus.MALFORMED
    }

    fun isPositiveResponse(command: String, response: String): Boolean {
        val normalizedCommand = command.trim().uppercase()
        if (normalizedCommand.startsWith("AT")) return !isErrorResponse(response)
        val bytes = normalizedHex(response)
        if (bytes.isEmpty()) return false
        return when {
            normalizedCommand.length >= 4 && normalizedCommand.startsWith("01") -> {
                val pid = normalizedCommand.substring(2, 4).toIntOrNull(16) ?: return false
                bytes.windowed(2).any { it[0] == 0x41 && it[1] == pid }
            }
            normalizedCommand.length >= 4 && normalizedCommand.startsWith("02") -> {
                val pid = normalizedCommand.substring(2, 4).toIntOrNull(16) ?: return false
                bytes.windowed(2).any { it[0] == 0x42 && it[1] == pid }
            }
            normalizedCommand == "03" -> 0x43 in bytes
            normalizedCommand == "07" -> 0x47 in bytes
            normalizedCommand == "0A" -> 0x4A in bytes
            normalizedCommand.length >= 4 && normalizedCommand.startsWith("09") -> {
                val pid = normalizedCommand.substring(2, 4).toIntOrNull(16) ?: return false
                bytes.windowed(2).any { it[0] == 0x49 && it[1] == pid }
            }
            else -> !isErrorResponse(response)
        }
    }

    fun isNegativeResponse(response: String): Boolean {
        val bytes = normalizedHex(response)
        return bytes.firstOrNull() == 0x7F
    }

    fun parseNegativeResponseCode(response: String): Int? {
        val bytes = normalizedHex(response)
        return if (bytes.size >= 3 && bytes[0] == 0x7F) bytes[2] else null
    }

    fun isErrorResponse(response: String): Boolean {
        val upper = response.uppercase()
        return upper.contains("NO DATA") ||
            upper.contains("UNABLE TO CONNECT") ||
            upper.contains("CAN ERROR") ||
            upper.contains("BUS ERROR") ||
            upper.contains("ERROR") ||
            upper.contains("?") ||
            response.isBlank()
    }
}
