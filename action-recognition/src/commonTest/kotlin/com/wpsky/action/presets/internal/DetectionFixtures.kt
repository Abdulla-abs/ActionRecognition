package com.wpsky.action.presets.internal

import com.wpsky.action.presets.*


/**
 * Deterministic synthetic body poses for B5-004 recognition tests.
 * Coordinates are pixel-space on a 640×480 frame; torso scale ≈ 100px.
 */
internal object DetectionFixtures {
    const val IMAGE_WIDTH: Int = 640
    const val IMAGE_HEIGHT: Int = 480

    fun standing(
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
    ): DetectionCandidate = body(
        cx = cx,
        cy = cy,
        kneeBendDeg = 170f,
        hipDrop = 0f,
        armElevation = 0f,
        ankleSpread = 40f,
        wristOscillation = 0f,
        score = score,
    )

    fun squatDeep(
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
        kneeConfidence: Float = 0.9f,
    ): DetectionCandidate {
        val base = body(
            cx = cx,
            cy = cy,
            kneeBendDeg = 100f,
            hipDrop = 35f,
            armElevation = 0f,
            ankleSpread = 45f,
            wristOscillation = 0f,
            score = score,
        )
        if (kneeConfidence == 0.9f) return base
        return base.copy(
            joints = base.joints.map { sample ->
                when (sample.joint) {
                    Joint.LeftKnee, Joint.RightKnee -> sample.copy(confidence = kneeConfidence)
                    else -> sample
                }
            },
        )
    }

    /**
     * Near the squat enter threshold but intentionally below it
     * (knee ≈ 125°, hip drop ≈ 0.10 torso) — must not latch deep evidence.
     */
    fun squatNearThreshold(
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
    ): DetectionCandidate = body(
        cx = cx,
        cy = cy,
        kneeBendDeg = 125f,
        hipDrop = 10f,
        armElevation = 0f,
        ankleSpread = 45f,
        wristOscillation = 0f,
        score = score,
    )

    /**
     * Inside deep-enter band but only for short-spike fixtures
     * (still geometrically deep; duration is what the recognizer rejects).
     */
    fun squatBarelyDeep(
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
    ): DetectionCandidate = body(
        cx = cx,
        cy = cy,
        kneeBendDeg = 118f,
        hipDrop = 14f,
        armElevation = 0f,
        ankleSpread = 45f,
        wristOscillation = 0f,
        score = score,
    )

    fun jumpPeak(
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
    ): DetectionCandidate = body(
        cx = cx,
        cy = cy,
        kneeBendDeg = 160f,
        hipDrop = -30f, // upward
        armElevation = 0.1f,
        ankleSpread = 40f,
        wristOscillation = 0f,
        score = score,
    )

    fun jumpingJackOpen(
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
    ): DetectionCandidate = body(
        cx = cx,
        cy = cy,
        kneeBendDeg = 170f,
        hipDrop = 0f,
        armElevation = 1.2f,
        ankleSpread = 140f,
        wristOscillation = 0f,
        score = score,
    )

    fun waveAt(
        relX: Float,
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
    ): DetectionCandidate = body(
        cx = cx,
        cy = cy,
        kneeBendDeg = 170f,
        hipDrop = 0f,
        armElevation = 1.0f,
        ankleSpread = 40f,
        wristOscillation = relX,
        score = score,
        waveRightOnly = true,
    )

    fun missingLowerBody(
        cx: Float = 320f,
        cy: Float = 240f,
    ): DetectionCandidate {
        val base = standing(cx, cy)
        val joints = base.joints.map { sample ->
            when (sample.joint) {
                Joint.LeftKnee, Joint.RightKnee, Joint.LeftAnkle, Joint.RightAnkle ->
                    JointSample(sample.joint, 0f, 0f, status = LandmarkStatus.Missing)
                else -> sample
            }
        }
        return base.copy(
            joints = joints,
            observedJointCount = joints.count { it.status == LandmarkStatus.Observed },
        )
    }

    /** Standing pose with selected joints marked Missing (for ENTRY vs TRACKING gate tests). */
    fun standingWithMissing(
        vararg missing: Joint,
        cx: Float = 320f,
        cy: Float = 240f,
        score: Float = 0.9f,
    ): DetectionCandidate {
        val base = standing(cx, cy, score)
        val missingSet = missing.toSet()
        val joints = base.joints.map { sample ->
            if (sample.joint in missingSet) {
                JointSample(sample.joint, 0f, 0f, status = LandmarkStatus.Missing)
            } else {
                sample
            }
        }
        return base.copy(
            joints = joints,
            observedJointCount = joints.count { it.status == LandmarkStatus.Observed },
        )
    }

    fun lowConfidenceKnees(
        cx: Float = 320f,
        cy: Float = 240f,
    ): DetectionCandidate {
        val base = squatDeep(cx, cy)
        val joints = base.joints.map { sample ->
            when (sample.joint) {
                Joint.LeftKnee, Joint.RightKnee, Joint.LeftAnkle, Joint.RightAnkle ->
                    sample.copy(confidence = 0.05f)
                else -> sample
            }
        }
        return base.copy(joints = joints)
    }

    fun predictedOnlyKnees(
        cx: Float = 320f,
        cy: Float = 240f,
    ): DetectionCandidate {
        val base = squatDeep(cx, cy)
        val joints = base.joints.map { sample ->
            when (sample.joint) {
                Joint.LeftKnee, Joint.RightKnee, Joint.LeftAnkle, Joint.RightAnkle ->
                    sample.copy(status = LandmarkStatus.Predicted, confidence = 0.95f)
                else -> sample
            }
        }
        return base.copy(
            joints = joints,
            observedJointCount = joints.count { it.status == LandmarkStatus.Observed },
        )
    }

    fun body(
        cx: Float,
        cy: Float,
        kneeBendDeg: Float,
        hipDrop: Float,
        armElevation: Float,
        ankleSpread: Float,
        wristOscillation: Float,
        score: Float,
        waveRightOnly: Boolean = false,
    ): DetectionCandidate {
        val torso = 100f
        val shoulderY = cy - 50f + hipDrop * 0.25f
        val hipY = cy + 50f + hipDrop
        val shoulderHalf = 35f
        val hipHalf = 30f

        // Approximate knee/ankle from bend: smaller angle → knee projects forward (x) and lower.
        val bendFactor = ((180f - kneeBendDeg) / 80f).coerceIn(0f, 1.5f)
        val kneeY = hipY + 55f + bendFactor * 15f
        val ankleY = hipY + 110f - bendFactor * 10f
        val ankleHalf = ankleSpread * 0.5f
        // Forward knee offset creates a real hip–knee–ankle angle instead of a vertical line.
        val kneeForward = bendFactor * 40f

        val wristLift = armElevation * torso
        val waveDx = wristOscillation * torso
        val leftLift = if (waveRightOnly) 0f else wristLift
        val rightLift = wristLift

        val joints = listOf(
            joint(Joint.Nose, cx, shoulderY - 40f),
            joint(Joint.LeftShoulder, cx - shoulderHalf, shoulderY),
            joint(Joint.RightShoulder, cx + shoulderHalf, shoulderY),
            joint(Joint.LeftElbow, cx - shoulderHalf - 10f, shoulderY + 40f - leftLift * 0.5f),
            joint(Joint.RightElbow, cx + shoulderHalf + 10f, shoulderY + 40f - rightLift * 0.5f),
            joint(
                Joint.LeftWrist,
                cx - shoulderHalf - 10f + if (waveRightOnly) 0f else waveDx,
                shoulderY + 70f - leftLift,
            ),
            joint(
                Joint.RightWrist,
                cx + shoulderHalf + 10f + if (waveRightOnly) waveDx else 0f,
                shoulderY + 70f - rightLift,
            ),
            joint(Joint.LeftHip, cx - hipHalf, hipY),
            joint(Joint.RightHip, cx + hipHalf, hipY),
            joint(Joint.LeftKnee, cx - hipHalf + kneeForward, kneeY),
            joint(Joint.RightKnee, cx + hipHalf + kneeForward, kneeY),
            joint(Joint.LeftAnkle, cx - ankleHalf, ankleY),
            joint(Joint.RightAnkle, cx + ankleHalf, ankleY),
        )

        val left = cx - 80f
        val top = shoulderY - 50f
        val right = cx + 80f
        val bottom = ankleY + 10f
        return DetectionCandidate(
            boxLeft = left,
            boxTop = top,
            boxRight = right,
            boxBottom = bottom,
            joints = joints,
            personScore = score,
            observedJointCount = joints.size,
        )
    }

    private fun joint(
        joint: Joint,
        x: Float,
        y: Float,
        confidence: Float = 0.9f,
        status: LandmarkStatus = LandmarkStatus.Observed,
    ): JointSample = JointSample(
        joint = joint,
        x = x,
        y = y,
        confidence = confidence,
        status = status,
    )
}
