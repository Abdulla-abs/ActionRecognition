package com.wpsky.action.presets.internal

import com.wpsky.action.presets.*


import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeatureExtractorTest {
    private val extractor = FeatureExtractor()

    @Test
    fun extractsNormalizedAnglesAndScale_fromObservedJoints() {
        val person = PersonPose(
            trackId = "t1",
            playerSlot = 1,
            quality = PoseAvailability.Observed,
            joints = DetectionFixtures.standing().joints,
        )
        val features = extractor.extract(person)
        assertNotNull(features.bodyScale)
        assertNotNull(features.meanKneeAngleDeg)
        assertTrue(features.meanKneeAngleDeg!! > 140f)
        assertTrue(features.hasTorsoObserved)
        assertTrue(features.hasLowerBodyObserved)
    }

    @Test
    fun missingRequiredJoints_omitDependentFeatures() {
        val person = PersonPose(
            trackId = "t1",
            playerSlot = 1,
            quality = PoseAvailability.Observed,
            joints = DetectionFixtures.missingLowerBody().joints,
        )
        val features = extractor.extract(person)
        assertNull(features.leftKneeAngleDeg)
        assertNull(features.rightKneeAngleDeg)
        assertFalse(features.hasLowerBodyObserved)
        assertNotNull(features.bodyScale)
    }

    @Test
    fun predictedJoints_doNotSatisfyObservedEvidence() {
        val person = PersonPose(
            trackId = "t1",
            playerSlot = 1,
            quality = PoseAvailability.Observed,
            joints = DetectionFixtures.predictedOnlyKnees().joints,
        )
        val features = extractor.extract(person)
        assertNull(features.meanKneeAngleDeg)
        assertFalse(features.hasLowerBodyObserved)
    }

    @Test
    fun lowConfidenceJoints_doNotSatisfyObservedEvidence() {
        val person = PersonPose(
            trackId = "t1",
            playerSlot = 1,
            quality = PoseAvailability.Observed,
            joints = DetectionFixtures.lowConfidenceKnees().joints,
        )
        val features = extractor.extract(person)
        assertNull(features.meanKneeAngleDeg)
    }
}
