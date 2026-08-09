package com.syp.autodiagnostic

/**
 * Feature gates are intentionally local in the platform alpha. Later a backend / Play Billing
 * entitlement provider can implement the same contract without changing diagnostic screens.
 */
enum class ProductFeature {
    STANDARD_OBD_SCAN,
    GUIDED_DIAGNOSTICS,
    AI_DIAGNOSIS,
    DIAGNOSTIC_HISTORY,
    PROFESSIONAL_CONNECTORS,
    ACTIVE_TESTS,
    ADAPTATIONS
}

interface EntitlementProvider {
    fun has(feature: ProductFeature): Boolean
}

object PrototypeEntitlements : EntitlementProvider {
    override fun has(feature: ProductFeature): Boolean = when (feature) {
        ProductFeature.STANDARD_OBD_SCAN,
        ProductFeature.GUIDED_DIAGNOSTICS,
        ProductFeature.AI_DIAGNOSIS,
        ProductFeature.DIAGNOSTIC_HISTORY -> true
        ProductFeature.PROFESSIONAL_CONNECTORS,
        ProductFeature.ACTIVE_TESTS,
        ProductFeature.ADAPTATIONS -> false
    }
}

/**
 * Normalized structures that a future Launch/Autel/J2534/vendor-SDK connector can populate.
 * AI and report layers should consume normalized data instead of vendor-specific SDK objects.
 */
data class EcuSnapshot(
    val id: String,
    val name: String,
    val dtcs: List<DtcEntry> = emptyList(),
    val parameters: Map<String, Double> = emptyMap(),
    val textParameters: Map<String, String> = emptyMap()
)

data class VehicleNetworkSnapshot(
    val sourceId: String,
    val sourceName: String,
    val ecus: List<EcuSnapshot>,
    val capturedAtMs: Long = System.currentTimeMillis()
)

interface ProfessionalDiagnosticConnector {
    val id: String
    val displayName: String
    suspend fun connect()
    suspend fun disconnect()
    suspend fun scanAllModules(): VehicleNetworkSnapshot
}
