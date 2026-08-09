package com.syp.autodiagnostic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VehiclePackageRegressionTest {
    @Test
    fun winstornC100ResolvesToGmPackage() {
        val match = VehiclePackageResolver.resolve(
            VehicleInfo(
                brand = "Daewoo",
                model = "Winstorm",
                year = "2008",
                engine = "2.0 VCDi"
            )
        )
        assertEquals("gm.c100.winstorm-captiva", match.packageId)
        assertTrue(match.confidencePercent >= 90)
        assertTrue(match.networks.any { it.kind == VehicleNetworkKind.LS_GMLAN })
    }

    @Test
    fun unknownVehicleFallsBackToGenericObd() {
        val match = VehiclePackageResolver.resolve(VehicleInfo())
        assertEquals("generic.obd2", match.packageId)
    }

    @Test
    fun protocolCatalogContainsCanAndLegacyObd() {
        assertTrue(ElmProtocolCatalog.passengerObd.any { it.number == "6" })
        assertTrue(ElmProtocolCatalog.passengerObd.any { it.number == "3" })
        assertTrue(ElmProtocolCatalog.passengerObd.any { it.number == "1" })
    }
}
