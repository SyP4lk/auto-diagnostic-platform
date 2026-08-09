package com.syp.autodiagnostic

import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticPlatformRegressionTest {
    @Test
    fun unsupportedPidsDoNotDestroyAdapterScore() {
        val availability = mapOf(
            0x0C to PidAvailability.SUPPORTED,
            0x05 to PidAvailability.SUPPORTED,
            0x10 to PidAvailability.UNSUPPORTED,
            0x2F to PidAvailability.UNSUPPORTED,
            0x42 to PidAvailability.UNSUPPORTED
        )
        val state = DiagnosticUiState(
            isConnected = true,
            connectionMode = ConnectionMode.BLUETOOTH,
            adapterInfo = AdapterInfo(
                version = "ELM327 v2.1",
                averageResponseMs = 150,
                timeouts = 2,
                invalidResponses = 0
            ),
            pidAvailability = availability
        )
        val assessment = AdapterCapabilityResolver.resolve(state)
        assertTrue("score=${assessment.score}", assessment.score >= 80)
    }

    @Test
    fun warmedOpenLoopCreatesFinding() {
        val samples = (0 until 12).map { index ->
            LiveSample(
                timestampMs = index.toLong(),
                phase = DiagnosticPhase.DRIVING,
                values = mapOf(
                    "coolant_c" to 95.0,
                    "rpm" to 1500.0,
                    "fuel_system_1_code" to 1.0
                ),
                textValues = mapOf("fuel_system_1_status" to "OPEN_LOOP: двигатель ещё не прогрет")
            )
        }
        val findings = LocalDiagnosticEngine.analyze(DiagnosticUiState(samples = samples))
        assertTrue(findings.any { "OPEN LOOP" in it.title })
    }
}
