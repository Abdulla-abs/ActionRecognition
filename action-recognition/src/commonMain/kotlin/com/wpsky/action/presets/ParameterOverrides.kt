package com.wpsky.action.presets

/** Typed authoring adapter for millisecond-based geometric action parameters. */
fun applyRuleParameters(config: ActionRecognizerConfig, action: ActionKind, p: Map<String, Double>): ActionRecognizerConfig {
    val timing = setOf("minEvidenceMs", "timeoutMs", "cooldownMs", "minCriticalHoldMs")
    val geometry = when (action) {
        ActionKind.Squat -> setOf("standingKneeDeg", "deepKneeDeg", "deepKneeExitDeg", "hipDropNorm", "hipDropExitNorm")
        ActionKind.Jump -> setOf("takeoffRiseNorm", "takeoffRiseExitNorm", "landToleranceNorm", "minAnkleRiseNorm",
            "minTorsoScaleRatio", "maxTorsoScaleRatio", "maxEvidenceGapMs")
        ActionKind.JumpingJack -> setOf("openArmElevationNorm", "openArmElevationExitNorm", "openAnkleSpreadRatio",
            "openAnkleSpreadExitRatio", "closeArmElevationNorm", "closeAnkleSpreadRatio")
        ActionKind.Wave -> setOf("minElevationNorm", "minElevationExitNorm", "minAmplitudeNorm", "requiredDirectionChanges")
        ActionKind.None -> throw IllegalArgumentException("None is not a rule")
    }
    require(p.keys.all { it in timing || it in geometry })
    require(p.values.all { it.isFinite() && it > 0 && it <= 10_000 })
    fun ns(key: String, fallback: Long) = p[key]?.let {
        require(it >= 1 && it <= 10_000 && it % 1.0 == 0.0)
        (it * 1_000_000).toLong()
    } ?: fallback
    fun f(key: String, fallback: Float) = p[key]?.let {
        require(it <= if (key.endsWith("Deg")) 180.0 else 4.0)
        it.toFloat()
    } ?: fallback
    return when (action) {
        ActionKind.Squat -> config.squat.let { r -> r.copy(
            minEvidenceNs = ns("minEvidenceMs", r.minEvidenceNs), timeoutNs = ns("timeoutMs", r.timeoutNs),
            cooldownNs = ns("cooldownMs", r.cooldownNs), minCriticalHoldNs = ns("minCriticalHoldMs", r.minCriticalHoldNs),
            standingKneeDeg = f("standingKneeDeg", r.standingKneeDeg), deepKneeDeg = f("deepKneeDeg", r.deepKneeDeg),
            deepKneeExitDeg = f("deepKneeExitDeg", r.deepKneeExitDeg), hipDropNorm = f("hipDropNorm", r.hipDropNorm),
            hipDropExitNorm = f("hipDropExitNorm", r.hipDropExitNorm),
        ) }.let { config.copy(squat = it) }
        ActionKind.Jump -> config.jump.let { r -> r.copy(
            minEvidenceNs = ns("minEvidenceMs", r.minEvidenceNs), timeoutNs = ns("timeoutMs", r.timeoutNs),
            cooldownNs = ns("cooldownMs", r.cooldownNs), minCriticalHoldNs = ns("minCriticalHoldMs", r.minCriticalHoldNs),
            takeoffRiseNorm = f("takeoffRiseNorm", r.takeoffRiseNorm), takeoffRiseExitNorm = f("takeoffRiseExitNorm", r.takeoffRiseExitNorm),
            landToleranceNorm = f("landToleranceNorm", r.landToleranceNorm), minAnkleRiseNorm = f("minAnkleRiseNorm", r.minAnkleRiseNorm),
            minTorsoScaleRatio = f("minTorsoScaleRatio", r.minTorsoScaleRatio), maxTorsoScaleRatio = f("maxTorsoScaleRatio", r.maxTorsoScaleRatio),
            maxEvidenceGapNs = ns("maxEvidenceGapMs", r.maxEvidenceGapNs),
        ) }.let { config.copy(jump = it) }
        ActionKind.JumpingJack -> config.jumpingJack.let { r -> r.copy(
            minEvidenceNs = ns("minEvidenceMs", r.minEvidenceNs), timeoutNs = ns("timeoutMs", r.timeoutNs),
            cooldownNs = ns("cooldownMs", r.cooldownNs), minCriticalHoldNs = ns("minCriticalHoldMs", r.minCriticalHoldNs),
            openArmElevationNorm = f("openArmElevationNorm", r.openArmElevationNorm), openArmElevationExitNorm = f("openArmElevationExitNorm", r.openArmElevationExitNorm),
            openAnkleSpreadRatio = f("openAnkleSpreadRatio", r.openAnkleSpreadRatio), openAnkleSpreadExitRatio = f("openAnkleSpreadExitRatio", r.openAnkleSpreadExitRatio),
            closeArmElevationNorm = f("closeArmElevationNorm", r.closeArmElevationNorm), closeAnkleSpreadRatio = f("closeAnkleSpreadRatio", r.closeAnkleSpreadRatio),
        ) }.let { config.copy(jumpingJack = it) }
        ActionKind.Wave -> config.wave.let { r -> r.copy(
            minEvidenceNs = ns("minEvidenceMs", r.minEvidenceNs), timeoutNs = ns("timeoutMs", r.timeoutNs),
            cooldownNs = ns("cooldownMs", r.cooldownNs), minCriticalHoldNs = ns("minCriticalHoldMs", r.minCriticalHoldNs),
            minElevationNorm = f("minElevationNorm", r.minElevationNorm), minElevationExitNorm = f("minElevationExitNorm", r.minElevationExitNorm),
            minAmplitudeNorm = f("minAmplitudeNorm", r.minAmplitudeNorm), requiredDirectionChanges = p["requiredDirectionChanges"]?.let {
                require(it % 1.0 == 0.0 && it in 1.0..8.0); it.toInt()
            } ?: r.requiredDirectionChanges,
        ) }.let { config.copy(wave = it) }
        ActionKind.None -> throw IllegalArgumentException("None is not a rule")
    }.also(::validatePresetConfig)
}
