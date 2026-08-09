package com.syp.autodiagnostic

enum class VehicleNetworkKind(val title: String) {
    GENERIC_OBD("Generic OBD-II"),
    HS_CAN("High-Speed CAN / GMLAN"),
    LS_GMLAN("Low-Speed GMLAN / SW-CAN"),
    MS_CAN("Medium-Speed CAN"),
    K_LINE("K-Line / ISO 9141 / KWP"),
    CAN_FD("CAN FD"),
    DOIP("DoIP")
}

enum class PackageFeature(val title: String) {
    GENERIC_DTC("Generic DTC"),
    GENERIC_LIVE_DATA("Generic live data"),
    ECU_DISCOVERY("Поиск блоков"),
    MANUFACTURER_DTC("Марочные DTC"),
    MANUFACTURER_PARAMETERS("Марочные параметры"),
    ACTIVE_TESTS("Активные тесты"),
    ADAPTATIONS("Адаптации"),
    CODING("Кодирование")
}

data class VehicleNetworkRequirement(
    val kind: VehicleNetworkKind,
    val requiredForBasicScan: Boolean,
    val detail: String
)

data class VehiclePackageDefinition(
    val id: String,
    val version: String,
    val title: String,
    val makeAliases: Set<String>,
    val modelAliases: Set<String>,
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val engineHints: Set<String> = emptySet(),
    val networks: List<VehicleNetworkRequirement>,
    val expectedModules: List<String>,
    val features: Set<PackageFeature>,
    val notes: String
)

data class VehiclePackageMatch(
    val packageId: String,
    val version: String,
    val title: String,
    val confidencePercent: Int,
    val source: String,
    val networks: List<VehicleNetworkRequirement>,
    val expectedModules: List<String>,
    val features: Set<PackageFeature>,
    val notes: String
)

object BuiltInVehiclePackages {
    val generic = VehiclePackageDefinition(
        id = "generic.obd2",
        version = "1.0.0",
        title = "Generic OBD-II",
        makeAliases = emptySet(),
        modelAliases = emptySet(),
        networks = listOf(
            VehicleNetworkRequirement(VehicleNetworkKind.GENERIC_OBD, true, "Стандартная emissions-диагностика через доступный OBD-II транспорт")
        ),
        expectedModules = listOf("Powertrain / emissions ECU"),
        features = setOf(PackageFeature.GENERIC_DTC, PackageFeature.GENERIC_LIVE_DATA),
        notes = "Безопасный встроенный fallback. Не обещает доступ к кузовным блокам и марочным функциям."
    )

    val fordFiesta = VehiclePackageDefinition(
        id = "ford.fiesta.2002-2008.generic",
        version = "0.1.0",
        title = "Ford Fiesta 2002–2008 — базовый профиль",
        makeAliases = setOf("ford"),
        modelAliases = setOf("fiesta"),
        yearFrom = 2002,
        yearTo = 2008,
        networks = listOf(
            VehicleNetworkRequirement(VehicleNetworkKind.GENERIC_OBD, true, "Generic OBD-II; фактический транспорт определяется ELM")
        ),
        expectedModules = listOf("ECM/PCM"),
        features = setOf(PackageFeature.GENERIC_DTC, PackageFeature.GENERIC_LIVE_DATA),
        notes = "Профиль регрессионного автомобиля. Марочные Ford-команды пока не включены."
    )

    val gmC100 = VehiclePackageDefinition(
        id = "gm.c100.winstorm-captiva",
        version = "0.1.0",
        title = "GM C100 — Daewoo Winstorm / Chevrolet Captiva",
        makeAliases = setOf("daewoo", "chevrolet", "gm"),
        modelAliases = setOf("winstorm", "win storm", "captiva", "c100"),
        yearFrom = 2006,
        yearTo = 2011,
        engineHints = setOf("2.0", "diesel", "vcdi", "z20s"),
        networks = listOf(
            VehicleNetworkRequirement(VehicleNetworkKind.HS_CAN, true, "Основная high-speed сеть силовых/части шасси блоков"),
            VehicleNetworkRequirement(VehicleNetworkKind.LS_GMLAN, false, "Часть кузовных блоков может требовать low-speed GM сеть и совместимый VCI")
        ),
        expectedModules = listOf("ECM", "TCM", "ABS/EBCM", "SRS/SDM", "BCM", "AWD"),
        features = setOf(
            PackageFeature.GENERIC_DTC,
            PackageFeature.GENERIC_LIVE_DATA,
            PackageFeature.ECU_DISCOVERY
        ),
        notes = "Первый сложный платформенный профиль. В 0.4.0 используется для планирования сетей и объяснения ограничений адаптера; марочные команды будут наращиваться после полевых логов."
    )

    val all: List<VehiclePackageDefinition> = listOf(fordFiesta, gmC100, generic)
}

object VehiclePackageResolver {
    fun resolve(vehicle: VehicleInfo, vin: String = ""): VehiclePackageMatch {
        val brand = normalize(vehicle.brand)
        val model = normalize(vehicle.model)
        val engine = normalize(vehicle.engine)
        val year = vehicle.year.toIntOrNull()

        val candidates = BuiltInVehiclePackages.all
            .filter { it.id != BuiltInVehiclePackages.generic.id }
            .map { definition -> definition to score(definition, brand, model, engine, year) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }

        val (definition, score) = candidates.firstOrNull() ?: (BuiltInVehiclePackages.generic to 35)
        return VehiclePackageMatch(
            packageId = definition.id,
            version = definition.version,
            title = definition.title,
            confidencePercent = score.coerceIn(0, 100),
            source = "built-in",
            networks = definition.networks,
            expectedModules = definition.expectedModules,
            features = definition.features,
            notes = definition.notes + if (vin.isNotBlank()) " VIN считан и может использоваться будущим backend-resolver без передачи в AI." else ""
        )
    }

    private fun score(
        definition: VehiclePackageDefinition,
        brand: String,
        model: String,
        engine: String,
        year: Int?
    ): Int {
        var result = 0
        if (definition.makeAliases.any { alias -> brand.contains(normalize(alias)) }) result += 35
        if (definition.modelAliases.any { alias -> model.contains(normalize(alias)) }) result += 45
        if (year != null && definition.yearFrom != null && definition.yearTo != null && year in definition.yearFrom..definition.yearTo) result += 10
        if (definition.engineHints.any { hint -> engine.contains(normalize(hint)) }) result += 10
        return result
    }

    private fun normalize(value: String): String = value.trim().lowercase()
}

/**
 * Future backend contract. The APK keeps a small trusted catalog; a server can later return
 * signed data packages without replacing the application. The alpha intentionally does not
 * download executable code from arbitrary URLs.
 */
interface RemoteVehiclePackageSource {
    suspend fun resolve(vehicle: VehicleInfo, vinHash: String? = null): VehiclePackageMatch?
    suspend fun downloadPackage(packageId: String, version: String): ByteArray
}

object PackageSafetyPolicy {
    fun canAutoExecute(feature: PackageFeature): Boolean = when (feature) {
        PackageFeature.GENERIC_DTC,
        PackageFeature.GENERIC_LIVE_DATA,
        PackageFeature.ECU_DISCOVERY,
        PackageFeature.MANUFACTURER_DTC,
        PackageFeature.MANUFACTURER_PARAMETERS -> true
        PackageFeature.ACTIVE_TESTS,
        PackageFeature.ADAPTATIONS,
        PackageFeature.CODING -> false
    }
}
