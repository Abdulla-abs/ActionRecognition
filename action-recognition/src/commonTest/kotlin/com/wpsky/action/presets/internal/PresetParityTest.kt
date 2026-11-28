package com.wpsky.action.presets.internal

import com.wpsky.action.*
import com.wpsky.action.presets.*
import kotlin.test.*

class PresetParityTest {
    @Test fun fileDrivenPublicApiPreservesClassicEventsAndTimingForAllFourActions() {
        for (kind in listOf(ActionKind.Squat, ActionKind.Jump, ActionKind.JumpingJack, ActionKind.Wave)) {
            val baseline = ClassicActionRecognizer(setOf(kind))
            val file = PresetActionFile(actions = listOf(PresetActionDefinition(kind)), allowMissingConfidence = true)
            val runtime = (ActionFileLoader.load(file.toJson()) as ActionFileResult.Loaded).actions.createRecognizer("track", "default")
            val expected = mutableListOf<Pair<Long, String>>()
            val actual = mutableListOf<Pair<Long, String>>()
            repeat(30) { i ->
                val candidate = when (kind) {
                    ActionKind.Squat -> if (i in 5..11) DetectionFixtures.squatDeep() else DetectionFixtures.standing()
                    ActionKind.Jump -> if (i in 4..7) DetectionFixtures.jumpPeak() else DetectionFixtures.standing()
                    ActionKind.JumpingJack -> if (i in 4..9) DetectionFixtures.jumpingJackOpen() else DetectionFixtures.standing()
                    else -> if (i < 6) DetectionFixtures.standing() else DetectionFixtures.waveAt(if (i < 12 && i % 2 == 0) -.45f else .45f)
                }
                val time = i * 33_000_000L
                val person = PersonPose("track", null, PoseAvailability.Observed, candidate.joints)
                val old = baseline.onFeatures("track", null, FeatureExtractor().extract(person), time, 0, "local")
                expected += old.filterIsInstance<RecognitionEvent.ActionCompleted>().map { time to it.action.name }
                val bones = candidate.joints.associate { it.joint to SkeletonJoint(it.x.toDouble(), it.y.toDouble(), it.confidence?.toDouble(), it.status == LandmarkStatus.Observed) }
                actual += runtime.recognize(SkeletonFrame("track", time, 640, 480, bones)).events.map { it.timestampNs to it.actionId }
            }
            assertEquals(1, expected.size, kind.name)
            assertEquals(expected, actual, kind.name)
        }
    }
}
