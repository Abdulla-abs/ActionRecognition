package com.wpsky.action.presets.internal

import com.wpsky.action.presets.PoseFeatures

/**
 * Normalized geometric features derived from semantic joints only.
 *
 * Rules must never read raw model keypoint indices. Features that lack Observed evidence
 * for their required joints are omitted (null / false), never invented from Predicted/Derived.
 */
internal class FeatureExtractor(
    private val minConfidence: Float = PoseQuality.DEFAULT_MIN_CONFIDENCE,
) {
    fun extract(person: PersonPose): PoseFeatures {
        val joints = person.joints
        val scale = PoseQuality.torsoScale(joints, minConfidence)
        val leftKnee = kneeAngle(joints, Joint.LeftHip, Joint.LeftKnee, Joint.LeftAnkle)
        val rightKnee = kneeAngle(joints, Joint.RightHip, Joint.RightKnee, Joint.RightAnkle)
        val leftElbow = kneeAngle(joints, Joint.LeftShoulder, Joint.LeftElbow, Joint.LeftWrist)
        val rightElbow = kneeAngle(joints, Joint.RightShoulder, Joint.RightElbow, Joint.RightWrist)

        val ls = PoseQuality.observed(joints, Joint.LeftShoulder, minConfidence)
        val rs = PoseQuality.observed(joints, Joint.RightShoulder, minConfidence)
        val lh = PoseQuality.observed(joints, Joint.LeftHip, minConfidence)
        val rh = PoseQuality.observed(joints, Joint.RightHip, minConfidence)
        val la = PoseQuality.observed(joints, Joint.LeftAnkle, minConfidence)
        val ra = PoseQuality.observed(joints, Joint.RightAnkle, minConfidence)
        val lw = PoseQuality.observed(joints, Joint.LeftWrist, minConfidence)
        val rw = PoseQuality.observed(joints, Joint.RightWrist, minConfidence)

        val shoulderWidth = if (ls != null && rs != null) {
            PoseGeometry.distance(ls.x, ls.y, rs.x, rs.y)
        } else {
            null
        }
        val hipWidth = if (lh != null && rh != null) {
            PoseGeometry.distance(lh.x, lh.y, rh.x, rh.y)
        } else {
            null
        }
        val hipCenterY = if (lh != null && rh != null) (lh.y + rh.y) * 0.5f else null
        val shoulderCenterY = if (ls != null && rs != null) (ls.y + rs.y) * 0.5f else null
        val ankleSpread = if (la != null && ra != null) {
            PoseGeometry.distance(la.x, la.y, ra.x, ra.y)
        } else {
            null
        }

        val leftWristElev = elevationAbove(lw, ls, scale)
        val rightWristElev = elevationAbove(rw, rs, scale)
        val leftWristRelX = relativeX(lw, ls, scale)
        val rightWristRelX = relativeX(rw, rs, scale)

        return PoseFeatures(
            bodyScale = scale,
            leftKneeAngleDeg = leftKnee,
            rightKneeAngleDeg = rightKnee,
            leftElbowAngleDeg = leftElbow,
            rightElbowAngleDeg = rightElbow,
            shoulderWidth = shoulderWidth,
            hipWidth = hipWidth,
            hipCenterY = hipCenterY,
            leftAnkleY = la?.y,
            rightAnkleY = ra?.y,
            shoulderCenterY = shoulderCenterY,
            ankleSpread = ankleSpread,
            leftWristElevationNorm = leftWristElev,
            rightWristElevationNorm = rightWristElev,
            leftWristRelXNorm = leftWristRelX,
            rightWristRelXNorm = rightWristRelX,
            hasTorsoObserved = scale != null,
            hasLowerBodyObserved = leftKnee != null && rightKnee != null,
            hasBothWristsObserved = lw != null && rw != null,
            hasBothAnklesObserved = la != null && ra != null,
        )
    }

    private fun kneeAngle(
        joints: List<JointSample>,
        a: Joint,
        b: Joint,
        c: Joint,
    ): Float? {
        val pa = PoseQuality.observed(joints, a, minConfidence) ?: return null
        val pb = PoseQuality.observed(joints, b, minConfidence) ?: return null
        val pc = PoseQuality.observed(joints, c, minConfidence) ?: return null
        return PoseGeometry.angleDeg(pa.x, pa.y, pb.x, pb.y, pc.x, pc.y)
    }

    /** Positive when wrist is above shoulder (smaller y). Normalized by body scale. */
    private fun elevationAbove(
        wrist: JointSample?,
        shoulder: JointSample?,
        scale: Float?,
    ): Float? {
        if (wrist == null || shoulder == null || scale == null || scale < 1e-3f) return null
        return (shoulder.y - wrist.y) / scale
    }

    private fun relativeX(
        wrist: JointSample?,
        shoulder: JointSample?,
        scale: Float?,
    ): Float? {
        if (wrist == null || shoulder == null || scale == null || scale < 1e-3f) return null
        return (wrist.x - shoulder.x) / scale
    }
}
