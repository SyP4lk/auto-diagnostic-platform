package com.syp.autodiagnostic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdParserRegressionTest {
    @Test
    fun fordFiestaCanDtcResponseParsesP0030AndP0301() {
        val monitor = ObdParser.parseMonitorStatus("41 01 82 27 21 21\r>")
        assertEquals(true, monitor?.milOn)
        assertEquals(2, monitor?.confirmedDtcCount)

        val dtcs = ObdParser.parseDtcs(
            response = "43 02 00 30 03 01 00\r>",
            responseMode = 0x43,
            status = "confirmed",
            hasCountByte = true,
            expectedCount = 2
        )
        assertEquals(listOf("P0030", "P0301"), dtcs.map { it.code })
    }

    @Test
    fun freezeFrameTriggerParsesP0301() {
        assertEquals("P0301", ObdParser.parseFreezeTrigger("42 02 00 03 01 00 00\r>"))
    }

    @Test
    fun unsupportedPidResponseIsNotMalformed() {
        assertEquals(CommandStatus.BUS_ERROR, ObdParser.classifyResponse("0110", "CAN ERROR\r>"))
        assertEquals(CommandStatus.NO_DATA, ObdParser.classifyResponse("012F", "NO DATA\r>"))
    }

    @Test
    fun normalLiveResponseIsPositive() {
        assertTrue(ObdParser.isPositiveResponse("010C", "41 0C 0C 38\r>"))
    }
}
