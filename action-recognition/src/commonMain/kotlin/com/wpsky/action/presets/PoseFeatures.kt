package com.wpsky.action.presets

data class PoseFeatures(
    val bodyScale: Float?,
    val leftKneeAngleDeg: Float?,
    val rightKneeAngleDeg: Float?,
    val leftElbowAngleDeg: Float?,
    val rightElbowAngleDeg: Float?,
    val shoulderWidth: Float?,
    val hipWidth: Float?,
    val hipCenterY: Float?,
    val leftAnkleY: Float?,
    val rightAnkleY: Float?,
    val shoulderCenterY: Float?,
    val ankleSpread: Float?,
    val leftWristElevationNorm: Float?,
    val rightWristElevationNorm: Float?,
    val leftWristRelXNorm: Float?,
    val rightWristRelXNorm: Float?,
    val hasTorsoObserved: Boolean,
    val hasLowerBodyObserved: Boolean,
    val hasBothWristsObserved: Boolean,
    val hasBothAnklesObserved: Boolean,
) {
    val meanKneeAngleDeg: Float?
        get() {
            val l = leftKneeAngleDeg ?: return rightKneeAngleDeg
            val r = rightKneeAngleDeg ?: return l
            return (l + r) * 0.5f
        }
}
