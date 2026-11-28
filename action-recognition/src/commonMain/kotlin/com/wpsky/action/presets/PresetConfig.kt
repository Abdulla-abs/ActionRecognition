package com.wpsky.action.presets

import kotlinx.serialization.Serializable

@Serializable
enum class ActionKind { None, Squat, Jump, JumpingJack, Wave }

@Serializable
data class ActionRecognizerConfig(
    val ruleRevision: Int = 7,
    val duplicateSuppressionNs: Long = 250_000_000L,
    val defaultMinEvidenceNs: Long = 120_000_000L,
    val defaultTimeoutNs: Long = 2_000_000_000L,
    val defaultCooldownNs: Long = 500_000_000L,
    val squat: SquatRule = SquatRule(),
    val jump: JumpRule = JumpRule(),
    val jumpingJack: JumpingJackRule = JumpingJackRule(),
    val wave: WaveRule = WaveRule(),
) {
    fun ruleFor(action: ActionKind): ActionRule = when (action) {
        ActionKind.Squat -> squat
        ActionKind.Jump -> jump
        ActionKind.JumpingJack -> jumpingJack
        ActionKind.Wave -> wave
        ActionKind.None -> error("None is not a recognisable action")
    }
}

@Serializable
sealed interface ActionRule {
    /** Minimum Candidate hold before Active (enter hysteresis time). */
    val minEvidenceNs: Long
    val timeoutNs: Long
    /** Cooldown / re-arm duration after a confirmed completion. */
    val cooldownNs: Long
    /** Minimum continuous critical-evidence hold before latching progress. */
    val minCriticalHoldNs: Long
}

@Serializable
data class SquatRule(
    override val minEvidenceNs: Long = 120_000_000L,
    override val timeoutNs: Long = 2_500_000_000L,
    override val cooldownNs: Long = 600_000_000L,
    override val minCriticalHoldNs: Long = 80_000_000L,
    val standingKneeDeg: Float = 150f,
    /** Enter-deep threshold (stricter). */
    val deepKneeDeg: Float = 120f,
    /** Exit-deep threshold (hysteresis; once deep, leave only above this). */
    val deepKneeExitDeg: Float = 130f,
    val hipDropNorm: Float = 0.12f,
    val hipDropExitNorm: Float = 0.08f,
) : ActionRule

@Serializable
data class JumpRule(
    override val minEvidenceNs: Long = 80_000_000L,
    override val timeoutNs: Long = 1_800_000_000L,
    override val cooldownNs: Long = 250_000_000L,
    override val minCriticalHoldNs: Long = 50_000_000L,
    val takeoffRiseNorm: Float = 0.10f,
    val takeoffRiseExitNorm: Float = 0.06f,
    /** V6: slightly wider than V3–V5 so near-miss landings (~1 px) still complete. */
    val landToleranceNorm: Float = 0.08f,
    /** V3: both feet must rise with the hips, not just a noisy hip center. */
    val minAnkleRiseNorm: Float = 0.08f,
    /** V3: reject a collapsed torso scale before normalized rise can be amplified. */
    val minTorsoScaleRatio: Float = 0.6f,
    /** V4: reject sudden apparent growth from a bad or replaced pose. */
    val maxTorsoScaleRatio: Float = 1.5f,
    /** V3/V6: evidence gaps beyond this cancel; brief gaps within it may hold (V6). */
    val maxEvidenceGapNs: Long = 150_000_000L,
) : ActionRule

@Serializable
data class JumpingJackRule(
    override val minEvidenceNs: Long = 120_000_000L,
    override val timeoutNs: Long = 2_500_000_000L,
    override val cooldownNs: Long = 600_000_000L,
    override val minCriticalHoldNs: Long = 80_000_000L,
    val openArmElevationNorm: Float = 0.35f,
    val openArmElevationExitNorm: Float = 0.25f,
    val openAnkleSpreadRatio: Float = 1.35f,
    val openAnkleSpreadExitRatio: Float = 1.20f,
    val closeArmElevationNorm: Float = 0.10f,
    val closeAnkleSpreadRatio: Float = 1.10f,
) : ActionRule

@Serializable
data class WaveRule(
    override val minEvidenceNs: Long = 150_000_000L,
    override val timeoutNs: Long = 2_500_000_000L,
    override val cooldownNs: Long = 500_000_000L,
    override val minCriticalHoldNs: Long = 80_000_000L,
    val minElevationNorm: Float = 0.20f,
    val minElevationExitNorm: Float = 0.12f,
    val minAmplitudeNorm: Float = 0.18f,
    val requiredDirectionChanges: Int = 2,
) : ActionRule
