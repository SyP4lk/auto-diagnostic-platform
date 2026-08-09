package com.syp.autodiagnostic

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sin

interface ObdTransport {
    val displayName: String
    suspend fun connect(deviceAddress: String? = null)
    suspend fun disconnect()
    suspend fun command(command: String, timeoutMs: Long = 4_000): String
}

private suspend fun commandOverStreams(
    command: String,
    timeoutMs: Long,
    input: InputStream,
    output: OutputStream,
    logger: (RawLogEntry) -> Unit
): String {
    val normalized = command.trim().uppercase()
    val started = System.currentTimeMillis()
    logger(RawLogEntry(started, "TX", normalized))

    while (input.available() > 0) input.read()
    output.write((normalized + "\r").toByteArray(Charsets.US_ASCII))
    output.flush()

    val builder = StringBuilder()
    val response = withTimeout(timeoutMs) {
        while (true) {
            if (input.available() > 0) {
                val value = input.read()
                if (value < 0) error("Соединение закрыто адаптером")
                val char = value.toChar()
                builder.append(char)
                if (char == '>') break
            } else {
                delay(10)
            }
        }
        builder.toString()
    }
    val elapsed = System.currentTimeMillis() - started
    logger(RawLogEntry(System.currentTimeMillis(), "RX", response.trim(), elapsed))
    return response
}

class DemoObdTransport(
    private val logger: (RawLogEntry) -> Unit
) : ObdTransport {
    override val displayName: String = "Встроенный симулятор ELM327"
    private var connected = false
    private val startedAt = System.currentTimeMillis()
    private var selectedProtocol = "6"

    override suspend fun connect(deviceAddress: String?) {
        delay(250)
        connected = true
        logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "Демо-адаптер подключён"))
    }

    override suspend fun disconnect() {
        connected = false
        logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "Демо-адаптер отключён"))
    }

    override suspend fun command(command: String, timeoutMs: Long): String {
        check(connected) { "Демо-адаптер не подключён" }
        val normalized = command.trim().uppercase()
        val started = System.currentTimeMillis()
        logger(RawLogEntry(started, "TX", normalized))
        delay(30)
        val response = demoResponse(normalized)
        logger(RawLogEntry(System.currentTimeMillis(), "RX", response, System.currentTimeMillis() - started))
        return response
    }

    private fun demoResponse(command: String): String {
        val t = (System.currentTimeMillis() - startedAt) / 1000.0
        if (command.matches(Regex("ATSP[0-9A-C]"))) {
            val protocol = command.removePrefix("ATSP")
            selectedProtocol = if (protocol == "0") "6" else protocol
            return "OK\r>"
        }
        return when (command) {
            "ATZ" -> "ELM327 v1.5\r>"
            "ATE0", "ATL0", "ATS0", "ATS1", "ATH0" -> "OK\r>"
            "ATI" -> "ELM327 v1.5 DEMO\r>"
            "ATDP" -> if (selectedProtocol == "6") "ISO 15765-4 (CAN 11/500)\r>" else "PROTOCOL $selectedProtocol\r>"
            "ATDPN" -> "A$selectedProtocol\r>"
            "ATRV" -> "13.90V\r>"
            "0100" -> if (selectedProtocol == "6") "41 00 BF BF B9 93\r>" else "UNABLE TO CONNECT\r>"
            "0120" -> "41 20 80 00 00 01\r>"
            "0140" -> "41 40 40 00 00 00\r>"
            "0101" -> "41 01 82 27 21 21\r>"
            "0103" -> "41 03 02 00\r>"
            "03" -> "43 02 00 30 03 01 00\r>"
            "07" -> "47 01 00 30 00 00 00\r>"
            "0A" -> "7F 0A 11 00 00 00 00\r>"
            "0902" -> "49 02 01 57 46 30 48 58 58\r49 02 02 57 50 4A 48 37 4A\r49 02 03 38 36 35 34 39 00\r>"
            "020000" -> "42 00 00 78 3B 80 00\r>"
            "020200" -> "42 02 00 03 01 00 00\r>"
            "020C00" -> "42 0C 00 0E D8\r>"
            "020500" -> "42 05 00 4F\r>"
            "020600" -> "42 06 00 80\r>"
            "020700" -> "42 07 00 93\r>"
            "020B00" -> "42 0B 00 26\r>"
            "0104" -> byteResponse(0x04, ((24 + sin(t) * 2) * 255 / 100).roundToInt())
            "0105" -> byteResponse(0x05, 91 + 40)
            "0106" -> byteResponse(0x06, ((4 + sin(t / 2) * 3 + 100) * 128 / 100).roundToInt())
            "0107" -> byteResponse(0x07, ((18.8 + 100) * 128 / 100).roundToInt())
            "010B" -> byteResponse(0x0B, (31 + sin(t) * 2).roundToInt())
            "010C" -> twoByteResponse(0x0C, (785 + sin(t * 2) * 18).roundToInt() * 4)
            "010D" -> byteResponse(0x0D, 0)
            "010E" -> byteResponse(0x0E, ((8.0 + 64.0) * 2).roundToInt())
            "010F" -> byteResponse(0x0F, 37 + 40)
            "0110", "012F", "0142" -> "NO DATA\r>"
            "0111" -> byteResponse(0x11, (9.8 * 255 / 100).roundToInt())
            "0114" -> {
                val volts = 0.45 + sin(t * 4) * 0.35
                "41 14 %02X 80\r>".format((volts.coerceIn(0.05, 0.9) * 200).roundToInt())
            }
            "0115" -> "41 15 78 80\r>"
            else -> "NO DATA\r>"
        }
    }

    private fun byteResponse(pid: Int, value: Int): String =
        "41 %02X %02X\r>".format(pid, value.coerceIn(0, 255))

    private fun twoByteResponse(pid: Int, value: Int): String =
        "41 %02X %02X %02X\r>".format(pid, (value shr 8) and 0xFF, value and 0xFF)
}

class BluetoothClassicObdTransport(
    private val context: Context,
    private val logger: (RawLogEntry) -> Unit
) : ObdTransport {
    override val displayName: String = "Bluetooth Classic ELM327"

    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    @SuppressLint("MissingPermission")
    override suspend fun connect(deviceAddress: String?) = withContext(Dispatchers.IO) {
        require(!deviceAddress.isNullOrBlank()) { "Не выбран Bluetooth-адаптер" }
        val bluetoothAdapter = adapter ?: error("Bluetooth отсутствует на устройстве")
        require(bluetoothAdapter.isEnabled) { "Bluetooth выключен" }
        bluetoothAdapter.cancelDiscovery()
        val device: BluetoothDevice = bluetoothAdapter.getRemoteDevice(deviceAddress)
        val sppUuid = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val candidate = runCatching {
            device.createRfcommSocketToServiceRecord(sppUuid).also { it.connect() }
        }.getOrElse { secureError ->
            logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "Secure RFCOMM не подключился: ${secureError.message}; пробую insecure SPP"))
            device.createInsecureRfcommSocketToServiceRecord(sppUuid).also { it.connect() }
        }
        socket = candidate
        input = candidate.inputStream
        output = candidate.outputStream
        logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "Bluetooth: ${device.name ?: device.address}"))
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
        logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "Bluetooth-соединение закрыто"))
    }

    override suspend fun command(command: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        commandOverStreams(
            command,
            timeoutMs,
            input ?: error("Нет Bluetooth-подключения"),
            output ?: error("Нет Bluetooth-подключения"),
            logger
        )
    }
}

class WifiTcpObdTransport(
    private val logger: (RawLogEntry) -> Unit
) : ObdTransport {
    override val displayName: String = "Wi‑Fi / TCP ELM327"
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override suspend fun connect(deviceAddress: String?) = withContext(Dispatchers.IO) {
        val endpoint = deviceAddress.orEmpty().trim()
        val split = endpoint.substringBeforeLast(":", endpoint) to endpoint.substringAfterLast(":", "35000")
        val host = split.first.ifBlank { "192.168.0.10" }
        val port = split.second.toIntOrNull() ?: error("Некорректный TCP-порт")
        val candidate = Socket()
        candidate.tcpNoDelay = true
        candidate.connect(InetSocketAddress(host, port), 6_000)
        socket = candidate
        input = candidate.getInputStream()
        output = candidate.getOutputStream()
        logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "Wi‑Fi TCP подключён: $host:$port"))
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
        logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "Wi‑Fi TCP соединение закрыто"))
    }

    override suspend fun command(command: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        commandOverStreams(
            command,
            timeoutMs,
            input ?: error("Нет Wi‑Fi подключения"),
            output ?: error("Нет Wi‑Fi подключения"),
            logger
        )
    }
}

class UsbSerialObdTransport(
    private val context: Context,
    private val logger: (RawLogEntry) -> Unit
) : ObdTransport {
    override val displayName: String = "USB Serial ELM/VCI"
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var port: UsbSerialPort? = null

    override suspend fun connect(deviceAddress: String?) = withContext(Dispatchers.IO) {
        val raw = deviceAddress.orEmpty()
        val deviceId = raw.substringBefore('@').toIntOrNull() ?: error("Не выбрано USB-устройство")
        val baudRate = raw.substringAfter('@', "38400").toIntOrNull() ?: 38400
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)
            .firstOrNull { it.device.deviceId == deviceId }
            ?: error("Совместимый USB Serial адаптер не найден")
        require(usbManager.hasPermission(driver.device)) { "Нет разрешения на USB-устройство" }
        val connection = usbManager.openDevice(driver.device) ?: error("Не удалось открыть USB-устройство")
        val candidate = driver.ports.firstOrNull() ?: error("USB Serial порт отсутствует")
        candidate.open(connection)
        candidate.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        runCatching { candidate.dtr = true }
        runCatching { candidate.rts = true }
        port = candidate
        logger(
            RawLogEntry(
                System.currentTimeMillis(),
                "SYSTEM",
                "USB Serial подключён: VID=%04X PID=%04X baud=%d".format(driver.device.vendorId, driver.device.productId, baudRate)
            )
        )
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { port?.close() }
        port = null
        logger(RawLogEntry(System.currentTimeMillis(), "SYSTEM", "USB Serial соединение закрыто"))
    }

    override suspend fun command(command: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        val current = port ?: error("Нет USB-подключения")
        val normalized = command.trim().uppercase()
        val started = System.currentTimeMillis()
        logger(RawLogEntry(started, "TX", normalized))
        runCatching { current.purgeHwBuffers(true, true) }
        current.write((normalized + "\r").toByteArray(Charsets.US_ASCII), timeoutMs.toInt().coerceAtLeast(1_000))
        val builder = StringBuilder()
        val buffer = ByteArray(256)
        val response = withTimeout(timeoutMs) {
            while (true) {
                val len = current.read(buffer, 80)
                if (len > 0) {
                    for (index in 0 until len) {
                        val char = buffer[index].toInt().and(0xFF).toChar()
                        builder.append(char)
                        if (char == '>') return@withTimeout builder.toString()
                    }
                } else {
                    delay(8)
                }
            }
            @Suppress("UNREACHABLE_CODE")
            builder.toString()
        }
        logger(RawLogEntry(System.currentTimeMillis(), "RX", response.trim(), System.currentTimeMillis() - started))
        response
    }
}

object UsbSerialDeviceScanner {
    fun list(context: Context): List<UsbSerialDeviceInfo> {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return UsbSerialProber.getDefaultProber().findAllDrivers(manager).map { driver ->
            val device = driver.device
            UsbSerialDeviceInfo(
                deviceId = device.deviceId,
                name = device.productName ?: device.deviceName ?: "USB Serial",
                vendorId = device.vendorId,
                productId = device.productId,
                driverName = driver::class.simpleName ?: "UsbSerialDriver",
                portCount = driver.ports.size,
                hasPermission = manager.hasPermission(device)
            )
        }.sortedBy { it.name.lowercase() }
    }
}
