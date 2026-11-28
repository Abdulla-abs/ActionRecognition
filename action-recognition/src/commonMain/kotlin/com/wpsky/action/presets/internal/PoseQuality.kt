package com.wpsky.action.presets.internal

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Joint evidence rules used by tracking quality gates and action rules.
 *
 * Missing stays Missing. Predicted/Derived never satisfy requirements that demand
 * Observed evidence. Confidence below the gate is treated as absent for those rules.
 */
internal object PoseQuality {
    const val DEFAULT_MIN_CONFIDENCE: Float = 0.30f

    fun isObservedEvidence(
        sample: JointSample?,
        minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
    ): Boolean {
        if (sample == null) return false
        if (sample.status != LandmarkStatus.Observed) return false
        val confidence = sample.confidence ?: return true
        return confidence >= minConfidence
    }

    fun observed(
        joints: List<JointSample>,
        joint: Joint,
        minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
    ): JointSample? {
        val sample = joints.firstOrNull { it.joint == joint } ?: return null
        return sample.takeIf { isObservedEvidence(it, minConfidence) }
    }

    fun hasRequiredObserved(
        joints: List<JointSample>,
        required: Set<Joint>,
        minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
    ): Boolean = required.all { observed(joints, it, minConfidence) != null }

    /**
     * Body-scale estimate from shoulder–hip torso length when Observed evidence exists.
     * Returns null when the required joints are not Observed.
     */
    fun torsoScale(
        joints: List<JointSample>,
        minConfidence: Float = DEFAULT_MIN_CONFIDENCE,
    ): Float? {
        val ls = observed(joints, Joint.LeftShoulder, minConfidence) ?: return null
        val rs = observed(joints, Joint.RightShoulder, minConfidence) ?: return null
        val lh = observed(joints, Joint.LeftHip, minConfidence) ?: return null
        val rh = observed(joints, Joint.RightHip, minConfidence) ?: return null
        val shoulderX = (ls.x + rs.x) * 0.5f
        val shoulderY = (ls.y + rs.y) * 0.5f
        val hipX = (lh.x + rh.x) * 0.5f
        val hipY = (lh.y + rh.y) * 0.5f
        val dx = shoulderX - hipX
        val dy = shoulderY - hipY
        val scale = sqrt(dx * dx + dy * dy)
        return scale.takeIf { it > 1e-3f }
    }

    fun midpoint(
        a: JointSample,
        b: JointSample,
    ): Pair<Float, Float> = (a.x + b.x) * 0.5f to (a.y + b.y) * 0.5f
}

internal object PoseGeometry {
    fun iou(
        aLeft: Float,
        aTop: Float,
        aRight: Float,
        aBottom: Float,
        bLeft: Float,
        bTop: Float,
        bRight: Float,
        bBottom: Float,
    ): Float {
        val left = maxOf(aLeft, bLeft)
        val top = maxOf(aTop, bTop)
        val right = minOf(aRight, bRight)
        val bottom = minOf(aBottom, bBottom)
        if (right <= left || bottom <= top) return 0f
        val intersection = (right - left) * (bottom - top)
        val areaA = (aRight - aLeft) * (aBottom - aTop)
        val areaB = (bRight - bLeft) * (bBottom - bTop)
        val union = areaA + areaB - intersection
        if (union <= 0f) return 0f
        return intersection / union
    }

    /** Angle at [b] formed by a-b-c, degrees in [0, 180]. Null if degenerate. */
    fun angleDeg(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float,
    ): Float? {
        val v1x = ax - bx
        val v1y = ay - by
        val v2x = cx - bx
        val v2y = cy - by
        val n1 = sqrt(v1x * v1x + v1y * v1y)
        val n2 = sqrt(v2x * v2x + v2y * v2y)
        if (n1 < 1e-6f || n2 < 1e-6f) return null
        val dot = ((v1x * v2x + v1y * v2y) / (n1 * n2)).coerceIn(-1f, 1f)
        return (acos(dot.toDouble()) * 180.0 / PI).toFloat()
    }

    fun distance(
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val dx = ax - bx
        val dy = ay - by
        return sqrt(dx * dx + dy * dy)
    }
}
