package com.wpsky.action.presets.internal

import com.wpsky.action.presets.*
internal data class DetectionCandidate(
    val boxLeft: Float?,
    val boxTop: Float?,
    val boxRight: Float?,
    val boxBottom: Float?,
    val joints: List<JointSample>,
    val personScore: Float,
    val observedJointCount: Int,
) {
    val boxWidth: Float?
        get() = if (boxLeft != null && boxRight != null) boxRight - boxLeft else null

    val boxHeight: Float?
        get() = if (boxTop != null && boxBottom != null) boxBottom - boxTop else null

    val boxArea: Float?
        get() {
            val w = boxWidth ?: return null
            val h = boxHeight ?: return null
            return if (w > 0f && h > 0f) w * h else null
        }

    fun centerX(): Float? {
        val left = boxLeft
        val right = boxRight
        if (left != null && right != null) return (left + right) * 0.5f
        val observed = joints.filter { it.status == LandmarkStatus.Observed }
        if (observed.isEmpty()) return null
        return observed.map { it.x }.average().toFloat()
    }

    fun centerY(): Float? {
        val top = boxTop
        val bottom = boxBottom
        if (top != null && bottom != null) return (top + bottom) * 0.5f
        val observed = joints.filter { it.status == LandmarkStatus.Observed }
        if (observed.isEmpty()) return null
        return observed.map { it.y }.average().toFloat()
    }
}
