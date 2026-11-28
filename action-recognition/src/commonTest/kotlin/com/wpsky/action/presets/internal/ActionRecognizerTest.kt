package com.wpsky.action.presets.internal

import com.wpsky.action.presets.*


import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActionRecognizerTest {
    private val extractor = FeatureExtractor()
    private val stepNs = 33_000_000L // ~30 FPS

    @Test
    fun squat_positiveReplay_emitsSingleCompletion() {
        val events = replayAction(ActionKind.Squat) { t ->
            when {
                t < 5 -> DetectionFixtures.standing()
                t < 12 -> DetectionFixtures.squatDeep()
                else -> DetectionFixtures.standing()
            }
        }
        assertEquals(1, events.size)
        assertEquals(ActionKind.Squat, events.single().action)
    }

    @Test
    fun squat_nearNegative_noCompletion() {
        val events = replayAction(ActionKind.Squat) { _ ->
            DetectionFixtures.standing()
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun jump_positiveReplay_emitsSingleCompletion() {
        val events = replayAction(ActionKind.Jump) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 8 -> DetectionFixtures.jumpPeak()
                else -> DetectionFixtures.standing()
            }
        }
        assertEquals(1, events.size)
        assertEquals(ActionKind.Jump, events.single().action)
    }

    @Test
    fun jump_twoCyclesWithinPreviousCooldown_completeBothWithRevision7() {
        val events = replayAction(ActionKind.Jump, frames = 34) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 8 -> DetectionFixtures.jumpPeak()
                t < 20 -> DetectionFixtures.standing()
                t < 24 -> DetectionFixtures.jumpPeak()
                else -> DetectionFixtures.standing()
            }
        }
        assertEquals(2, events.size)
        assertTrue(events.all { it.ruleRevision == 7 })
    }

    @Test
    fun jump_lateTakeoffAfterLongActiveStillCompletesWithRevision7() {
        val events = replayAction(ActionKind.Jump, frames = 75) { t ->
            when {
                t < 54 -> DetectionFixtures.standing()
                t < 59 -> DetectionFixtures.jumpPeak()
                else -> DetectionFixtures.standing()
            }
        }
        assertEquals(1, events.size)
        assertEquals(7, events.single().ruleRevision)
    }

    @Test
    fun jump_revision6LateTakeoffStillTimesOut() {
        val events = replayAction(
            ActionKind.Jump,
            frames = 75,
            config = ActionRecognizerConfig(ruleRevision = 6),
        ) { t ->
            when {
                t < 54 -> DetectionFixtures.standing()
                t < 59 -> DetectionFixtures.jumpPeak()
                else -> DetectionFixtures.standing()
            }
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun jump_afterSlowPositionDriftStillCompletes() {
        val events = replayAction(ActionKind.Jump, frames = 30) { t ->
            when {
                t < 14 -> DetectionFixtures.standing(cy = 240f + t * 2.5f)
                t < 19 -> DetectionFixtures.jumpPeak(cy = 272.5f)
                else -> DetectionFixtures.standing(cy = 272.5f)
            }
        }
        assertEquals(1, events.size)
    }

    @Test
    fun jump_hipOnlyMotionDoesNotCompleteWithoutFootLift() {
        val events = replayAction(ActionKind.Jump) { t ->
            val standing = DetectionFixtures.standing()
            if (t in 4..7) {
                val peak = DetectionFixtures.jumpPeak()
                peak.copy(joints = peak.joints.map { joint ->
                    if (joint.joint == Joint.LeftAnkle || joint.joint == Joint.RightAnkle) {
                        standing.joints.first { it.joint == joint.joint }
                    } else joint
                })
            } else standing
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun jump_revision2ReplayRetainsHistoricalHipOnlyRule() {
        val events = replayAction(
            ActionKind.Jump,
            config = ActionRecognizerConfig(ruleRevision = 2),
        ) { t ->
            val standing = DetectionFixtures.standing()
            if (t in 4..7) {
                val peak = DetectionFixtures.jumpPeak()
                peak.copy(joints = peak.joints.map { joint ->
                    if (joint.joint == Joint.LeftAnkle || joint.joint == Joint.RightAnkle) {
                        standing.joints.first { it.joint == joint.joint }
                    } else joint
                })
            } else standing
        }
        assertEquals(1, events.size)
        assertEquals(2, events.single().ruleRevision)
    }

    @Test
    fun jump_missingFootDuringPeakCancelsEvidence() {
        val events = replayAction(ActionKind.Jump) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 8 -> DetectionFixtures.jumpPeak().copy(joints =
                    DetectionFixtures.jumpPeak().joints.map { joint ->
                        if (joint.joint == Joint.RightAnkle) {
                            joint.copy(status = LandmarkStatus.Missing, confidence = 0f)
                        } else joint
                    },
                )
                else -> DetectionFixtures.standing()
            }
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun jump_briefMissingFootAfterPeakStillCompletesWithRevision6() {
        val events = replayAction(ActionKind.Jump) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 8 -> DetectionFixtures.jumpPeak()
                t == 8 -> DetectionFixtures.standing().copy(joints =
                    DetectionFixtures.standing().joints.map { joint ->
                        if (joint.joint == Joint.RightAnkle) {
                            joint.copy(status = LandmarkStatus.Missing, confidence = 0f)
                        } else joint
                    },
                )
                else -> DetectionFixtures.standing()
            }
        }
        assertEquals(1, events.size)
        assertEquals(7, events.single().ruleRevision)
    }

    @Test
    fun jump_missingFootGapExceedsLimitStillCancels() {
        val gapFrames = 6 // ~198 ms at 33 ms/frame > 150 ms maxEvidenceGapNs
        val events = replayAction(ActionKind.Jump, frames = 20) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 8 -> DetectionFixtures.jumpPeak()
                t < 8 + gapFrames -> DetectionFixtures.standing().copy(joints =
                    DetectionFixtures.standing().joints.map { joint ->
                        if (joint.joint == Joint.RightAnkle) {
                            joint.copy(status = LandmarkStatus.Missing, confidence = 0f)
                        } else joint
                    },
                )
                else -> DetectionFixtures.standing()
            }
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun jump_revision5MissingFootAfterPeakStillCancels() {
        val events = replayAction(
            ActionKind.Jump,
            config = ActionRecognizerConfig(
                ruleRevision = 5,
                jump = JumpRule(landToleranceNorm = 0.06f),
            ),
        ) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 8 -> DetectionFixtures.jumpPeak()
                t == 8 -> DetectionFixtures.standing().copy(joints =
                    DetectionFixtures.standing().joints.map { joint ->
                        if (joint.joint == Joint.RightAnkle) {
                            joint.copy(status = LandmarkStatus.Missing, confidence = 0f)
                        } else joint
                    },
                )
                else -> DetectionFixtures.standing()
            }
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun jump_collapsedTorsoScaleDoesNotComplete() {
        val events = replayAction(ActionKind.Jump) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 8 -> DetectionFixtures.jumpPeak().copy(joints =
                    DetectionFixtures.jumpPeak().joints.map { joint ->
                        if (joint.joint == Joint.LeftShoulder || joint.joint == Joint.RightShoulder) {
                            joint.copy(y = 205f)
                        } else joint
                    },
                )
                else -> DetectionFixtures.standing()
            }
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun jumpingJack_positiveReplay_emitsSingleCompletion() {
        val events = replayAction(ActionKind.JumpingJack) { t ->
            when {
                t < 4 -> DetectionFixtures.standing()
                t < 10 -> DetectionFixtures.jumpingJackOpen()
                else -> DetectionFixtures.standing()
            }
        }
        assertEquals(1, events.size)
        assertEquals(ActionKind.JumpingJack, events.single().action)
    }

    @Test
    fun wave_positiveReplay_emitsSingleCompletion() {
        val pattern = listOf(-0.45f, 0.45f, -0.45f, 0.45f, -0.45f, 0.45f)
        val events = replayAction(ActionKind.Wave, frames = 30) { t ->
            when {
                t < 6 -> DetectionFixtures.standing()
                t < 6 + pattern.size -> DetectionFixtures.waveAt(pattern[t - 6])
                else -> DetectionFixtures.waveAt(pattern.last())
            }
        }
        assertEquals(1, events.size)
        assertEquals(ActionKind.Wave, events.single().action)
    }

    @Test
    fun predictedOnlyEvidence_cannotCompleteSquat() {
        val events = replayAction(ActionKind.Squat) { t ->
            when {
                t < 5 -> DetectionFixtures.standing()
                t < 12 -> DetectionFixtures.predictedOnlyKnees()
                else -> DetectionFixtures.standing()
            }
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun missingRequiredJoints_cannotCompleteSquat() {
        val events = replayAction(ActionKind.Squat) { t ->
            when {
                t < 5 -> DetectionFixtures.standing()
                t < 12 -> DetectionFixtures.missingLowerBody()
                else -> DetectionFixtures.standing()
            }
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun cooldown_suppressesImmediateSecondCompletion() {
        val recognizer = ClassicActionRecognizer(setOf(ActionKind.Squat))
        recognizer.reset(1L, "src")
        val completions = mutableListOf<RecognitionEvent.ActionCompleted>()

        fun feed(candidate: DetectionCandidate, frameIndex: Int) {
            val person = PersonPose(
                trackId = "track-1",
                playerSlot = 1,
                quality = PoseAvailability.Observed,
                joints = candidate.joints,
            )
            completions += recognizer.onFeatures(
                trackId = "track-1",
                playerSlot = 1,
                features = extractor.extract(person),
                monoTimeNs = frameIndex * stepNs,
                sessionEpoch = 1L,
                sourceEpoch = "src",
            ).filterIsInstance<RecognitionEvent.ActionCompleted>()
        }

        // First squat cycle (deep hold must exceed minCriticalHoldNs)
        repeat(5) { feed(DetectionFixtures.standing(), it) }
        repeat(8) { feed(DetectionFixtures.squatDeep(), 5 + it) }
        repeat(5) { feed(DetectionFixtures.standing(), 13 + it) }
        assertEquals(1, completions.size)
        assertEquals(ActionPhase.Cooldown, recognizer.phaseOf("track-1", ActionKind.Squat))

        // Immediate second cycle during cooldown
        repeat(8) { feed(DetectionFixtures.squatDeep(), 18 + it) }
        repeat(5) { feed(DetectionFixtures.standing(), 26 + it) }
        assertEquals(1, completions.size)

        // After cooldown (~600ms) a new cycle may complete
        val afterCooldownStart = 26 + (600_000_000L / stepNs).toInt() + 2
        repeat(5) { feed(DetectionFixtures.standing(), afterCooldownStart + it) }
        repeat(8) { feed(DetectionFixtures.squatDeep(), afterCooldownStart + 5 + it) }
        repeat(5) { feed(DetectionFixtures.standing(), afterCooldownStart + 13 + it) }
        assertEquals(2, completions.size)
    }

    @Test
    fun trackLost_clearsOnlyThatTrack_cooldownCannotLeakToReplacementId() {
        val recognizer = ClassicActionRecognizer(setOf(ActionKind.Squat))
        recognizer.reset(1L, "src")
        val completions = mutableListOf<RecognitionEvent.ActionCompleted>()

        fun feed(trackId: String, candidate: DetectionCandidate, frameIndex: Int) {
            completions += recognizer.onFeatures(
                trackId = trackId,
                playerSlot = 1,
                features = extractor.extract(
                    PersonPose(trackId, 1, PoseAvailability.Observed, candidate.joints),
                ),
                monoTimeNs = frameIndex * stepNs,
                sessionEpoch = 1L,
                sourceEpoch = "src",
            ).filterIsInstance<RecognitionEvent.ActionCompleted>()
        }

        repeat(5) { feed("track-1", DetectionFixtures.standing(), it) }
        repeat(8) { feed("track-1", DetectionFixtures.squatDeep(), 5 + it) }
        repeat(5) { feed("track-1", DetectionFixtures.standing(), 13 + it) }
        assertEquals(1, completions.size)

        recognizer.onTrackLost("track-1")
        assertNull(recognizer.phaseOf("track-1", ActionKind.Squat))

        // Replacement identity may complete immediately (no inherited cooldown).
        repeat(5) { feed("track-2", DetectionFixtures.standing(), 20 + it) }
        repeat(8) { feed("track-2", DetectionFixtures.squatDeep(), 25 + it) }
        repeat(5) { feed("track-2", DetectionFixtures.standing(), 33 + it) }
        assertEquals(2, completions.size)
        assertEquals("track-2", completions.last().trackId)
    }

    @Test
    fun timeout_cancelsWithoutCompletion() {
        val recognizer = ClassicActionRecognizer(
            enabledActions = setOf(ActionKind.Squat),
            config = ActionRecognizerConfig(
                squat = SquatRule(timeoutNs = 200_000_000L),
            ),
        )
        recognizer.reset(1L, "src")
        val completions = mutableListOf<RecognitionEvent.ActionCompleted>()
        // Enter deep and stay there past timeout without returning to stand.
        repeat(20) { i ->
            val person = PersonPose(
                trackId = "track-1",
                playerSlot = 1,
                quality = PoseAvailability.Observed,
                joints = if (i < 3) {
                    DetectionFixtures.standing().joints
                } else {
                    DetectionFixtures.squatDeep().joints
                },
            )
            completions += recognizer.onFeatures(
                trackId = "track-1",
                playerSlot = 1,
                features = extractor.extract(person),
                monoTimeNs = i * stepNs,
                sessionEpoch = 1L,
                sourceEpoch = "src",
            ).filterIsInstance<RecognitionEvent.ActionCompleted>()
        }
        assertTrue(completions.isEmpty())
    }

    @Test
    fun fpsEquivalentMotion_sameCompletionCount() {
        fun runAt(dtNs: Long): Int {
            val recognizer = ClassicActionRecognizer(setOf(ActionKind.Squat))
            recognizer.reset(1L, "src")
            var count = 0
            val totalMs = 900L
            val frames = (totalMs * 1_000_000L / dtNs).toInt()
            for (i in 0 until frames) {
                val progress = i.toFloat() / frames
                val candidate = when {
                    progress < 0.25f -> DetectionFixtures.standing()
                    progress < 0.60f -> DetectionFixtures.squatDeep()
                    else -> DetectionFixtures.standing()
                }
                val person = PersonPose(
                    trackId = "track-1",
                    playerSlot = 1,
                    quality = PoseAvailability.Observed,
                    joints = candidate.joints,
                )
                count += recognizer.onFeatures(
                    trackId = "track-1",
                    playerSlot = 1,
                    features = extractor.extract(person),
                    monoTimeNs = i * dtNs,
                    sessionEpoch = 1L,
                    sourceEpoch = "src",
                ).size
            }
            return count
        }
        assertEquals(1, runAt(100_000_000L)) // 10 FPS
        assertEquals(1, runAt(66_000_000L)) // ~15 FPS
        assertEquals(1, runAt(33_000_000L)) // ~30 FPS
    }

    private fun replayAction(
        action: ActionKind,
        frames: Int = 24,
        config: ActionRecognizerConfig = ActionRecognizerConfig(),
        candidateAt: (Int) -> DetectionCandidate,
    ): List<RecognitionEvent.ActionCompleted> {
        val recognizer = ClassicActionRecognizer(setOf(action), config)
        recognizer.reset(1L, "src")
        val out = mutableListOf<RecognitionEvent.ActionCompleted>()
        for (i in 0 until frames) {
            val person = PersonPose(
                trackId = "track-1",
                playerSlot = 1,
                quality = PoseAvailability.Observed,
                joints = candidateAt(i).joints,
            )
            out += recognizer.onFeatures(
                trackId = "track-1",
                playerSlot = 1,
                features = extractor.extract(person),
                monoTimeNs = i * stepNs,
                sessionEpoch = 1L,
                sourceEpoch = "src",
            ).filterIsInstance<RecognitionEvent.ActionCompleted>()
        }
        return out
    }
}
