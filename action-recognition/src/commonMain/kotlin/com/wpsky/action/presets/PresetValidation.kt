package com.wpsky.action.presets

/** Shared final-config validation for file loading and typed parameter overrides. */
internal fun validatePresetConfig(config: ActionRecognizerConfig) {
    require(config.ruleRevision in 1..7)
    require(config.duplicateSuppressionNs >= 0 && config.defaultCooldownNs >= 0)
    require(config.defaultMinEvidenceNs >= 0 && config.defaultMinEvidenceNs < config.defaultTimeoutNs)
    for (action in ActionKind.entries.filter { it != ActionKind.None }) {
        val rule = config.ruleFor(action)
        require(rule.timeoutNs > 0 && rule.cooldownNs >= 0)
        require(rule.minEvidenceNs >= 0 && rule.minEvidenceNs < rule.timeoutNs)
        require(rule.minCriticalHoldNs >= 0 && rule.minCriticalHoldNs < rule.timeoutNs)
    }
    fun scalar(vararg values: Float, max: Float = 4f) {
        require(values.all { it.isFinite() && it >= 0f && it <= max })
    }
    with(config.squat) {
        scalar(standingKneeDeg, deepKneeDeg, deepKneeExitDeg, max = 180f)
        scalar(hipDropNorm, hipDropExitNorm)
        require(deepKneeDeg < deepKneeExitDeg && deepKneeExitDeg < standingKneeDeg)
        require(hipDropExitNorm < hipDropNorm)
    }
    with(config.jump) {
        scalar(takeoffRiseNorm, takeoffRiseExitNorm, landToleranceNorm, minAnkleRiseNorm,
            minTorsoScaleRatio, maxTorsoScaleRatio)
        require(takeoffRiseExitNorm < takeoffRiseNorm && minTorsoScaleRatio < maxTorsoScaleRatio)
        require(maxEvidenceGapNs >= 0 && maxEvidenceGapNs < timeoutNs)
    }
    with(config.jumpingJack) {
        scalar(openArmElevationNorm, openArmElevationExitNorm, openAnkleSpreadRatio,
            openAnkleSpreadExitRatio, closeArmElevationNorm, closeAnkleSpreadRatio)
        require(closeArmElevationNorm < openArmElevationExitNorm && openArmElevationExitNorm < openArmElevationNorm)
        require(closeAnkleSpreadRatio < openAnkleSpreadExitRatio && openAnkleSpreadExitRatio < openAnkleSpreadRatio)
    }
    with(config.wave) {
        scalar(minElevationNorm, minElevationExitNorm, minAmplitudeNorm)
        require(minElevationExitNorm < minElevationNorm)
        require(requiredDirectionChanges in 1..8)
    }
}
