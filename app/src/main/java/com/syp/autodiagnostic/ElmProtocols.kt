package com.syp.autodiagnostic

data class ElmProtocolDefinition(
    val number: String,
    val title: String,
    val testCommand: String = "0100"
)

object ElmProtocolCatalog {
    val passengerObd = listOf(
        ElmProtocolDefinition("6", "ISO 15765-4 CAN 11-bit / 500 kbit/s"),
        ElmProtocolDefinition("7", "ISO 15765-4 CAN 29-bit / 500 kbit/s"),
        ElmProtocolDefinition("8", "ISO 15765-4 CAN 11-bit / 250 kbit/s"),
        ElmProtocolDefinition("9", "ISO 15765-4 CAN 29-bit / 250 kbit/s"),
        ElmProtocolDefinition("5", "ISO 14230-4 KWP fast init"),
        ElmProtocolDefinition("4", "ISO 14230-4 KWP 5-baud init"),
        ElmProtocolDefinition("3", "ISO 9141-2"),
        ElmProtocolDefinition("2", "SAE J1850 VPW"),
        ElmProtocolDefinition("1", "SAE J1850 PWM")
    )

    fun title(number: String): String = passengerObd.firstOrNull { it.number == number }?.title ?: "ELM protocol $number"
}
