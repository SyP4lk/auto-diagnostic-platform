package com.syp.autodiagnostic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdParserTest {
    @Test
    fun parsesRpm() {
        val def = PidCatalog.live.first { it.pid == 0x0C }
        val value = ObdParser.parseLive(def, "41 0C 2B 10")
        assertEquals(2756.0, value?.value ?: 0.0, 0.01)
    }

    @Test
    fun parsesFordCanDtcsWithCountByte() {
        val codes = ObdParser.parseDtcs(
            response = "43 02 00 30 03 01 00",
            responseMode = 0x43,
            status = "confirmed",
            hasCountByte = true,
            expectedCount = 2
        )
        assertEquals(listOf("P0030", "P0301"), codes.map { it.code })
    }

    @Test
    fun parsesFordPendingDtcWithCountByte() {
        val codes = ObdParser.parseDtcs(
            response = "47 01 00 30 00 00 00",
            responseMode = 0x47,
            status = "pending",
            hasCountByte = true
        )
        assertEquals(listOf("P0030"), codes.map { it.code })
    }

    @Test
    fun parsesClassicProtocolDtcsWithoutCountByte() {
        val codes = ObdParser.parseDtcs(
            response = "43 01 71 03 01 00 00",
            responseMode = 0x43,
            status = "confirmed",
            hasCountByte = false
        )
        assertEquals(listOf("P0171", "P0301"), codes.map { it.code })
    }

    @Test
    fun parsesFreezeFrameTrigger() {
        assertEquals("P0301", ObdParser.parseFreezeTrigger("42 02 00 03 01 00 00"))
    }

    @Test
    fun parsesMilAndDtcCount() {
        val status = ObdParser.parseMonitorStatus("41 01 82 27 21 21")
        assertTrue(status?.milOn == true)
        assertEquals(2, status?.confirmedDtcCount)
    }

    @Test
    fun parsesFuelSystemClosedLoop() {
        val status = ObdParser.parseFuelSystemStatus("41 03 02 00")
        assertEquals(2, status?.primaryCode)
        assertTrue(status?.primaryLabel?.contains("CLOSED_LOOP") == true)
    }

    @Test
    fun parsesOxygenSensorVoltage() {
        val def = PidCatalog.live.first { it.pid == 0x14 }
        val value = ObdParser.parseLive(def, "41 14 64 80")
        assertEquals(0.5, value?.value ?: 0.0, 0.001)
    }

    @Test
    fun parsesMode02SupportedPidsWithFrameByte() {
        val pids = ObdParser.parseSupportedPids(
            response = "42 00 00 78 3B 80 00",
            basePid = 0,
            responseMode = 0x42,
            extraBytesAfterPid = 1
        )
        assertTrue(0x02 in pids)
        assertTrue(0x05 in pids)
        assertTrue(0x0C in pids)
    }

    @Test
    fun recognizesCanProtocolNumber() {
        assertEquals("6", ObdParser.parseProtocolNumber("A6\r>"))
        assertTrue(ObdParser.isCanProtocol("6"))
        assertFalse(ObdParser.isCanProtocol("3"))
    }

    @Test
    fun recognizesNegativeResponse() {
        assertTrue(ObdParser.isNegativeResponse("7F 0A 11 00 00 00 00"))
    }
}
