package com.wpsky.action

import kotlin.test.*

class ActionSdkTest {
    private val json = raiseRightHandJson
    private fun load() = assertIs<ActionFileResult.Loaded>(ActionFileLoader.load(json)).actions
    private fun recognizer(id: String = "p1") = load().createRecognizer(id, "default")
    private fun frame(timeMs: Long, raised: Boolean = true, subjectId: String = "p1"): SkeletonFrame = SkeletonFrame(
        subjectId, timeMs * 1_000_000, 640, 480, mapOf(
            Joint.LeftShoulder to SkeletonJoint(200.0, 200.0, 0.9),
            Joint.RightShoulder to SkeletonJoint(300.0, 200.0, 0.9),
            Joint.LeftHip to SkeletonJoint(200.0, 300.0, 0.9),
            Joint.RightHip to SkeletonJoint(300.0, 300.0, 0.9),
            Joint.RightWrist to SkeletonJoint(300.0, if (raised) 150.0 else 250.0, 0.9),
        ),
    )
    private fun pump(r: ActionRecognizer, times: LongProgression, raised: Boolean = true) =
        times.flatMap { r.recognize(frame(it, raised, r.subjectId)).events }

    @Test fun fileLoadsAndExposesSceneAndInputIds() {
        val actions = load()
        assertEquals(listOf("default"), actions.sceneIds)
        assertEquals(setOf("00000001"), actions.inputIds("default"))
        assertFailsWith<IllegalArgumentException> { actions.createRecognizer("", "default") }
        assertFails { actions.createRecognizer("p1", "unknown") }
        assertFails { actions.createRecognizer("p1", "default", setOf("unknown")) }
    }

    @Test fun actualSkeletonEmitsNamedActionAfterHoldAndRequiresRearming() {
        val r = recognizer()
        assertTrue(pump(r, 0L..80L step 40).isEmpty())
        val event = r.recognize(frame(120)).events.single()
        assertEquals("raise_right_hand", event.actionId)
        assertEquals("00000001", event.outputId)
        assertEquals("p1", event.subjectId)
        assertEquals(1L, event.sequence)
        assertEquals(120_000_000L, event.timestampNs)
        assertTrue(pump(r, 160L..400L step 40).isEmpty())
        pump(r, 440L..560L step 40, raised = false)
        val next = pump(r, 600L..720L step 40).single()
        assertEquals(2L, next.sequence)
    }

    @Test fun normalizedAndPixelCoordinatesProduceIdenticalResults() {
        val a = recognizer(); val b = recognizer()
        for (ms in 0L..240L step 40) {
            val pixels = frame(ms)
            val normalized = pixels.copy(coordinateSpace = CoordinateSpace.NormalizedImage,
                joints = pixels.joints.mapValues { (_, j) -> j.copy(x = j.x / 640, y = j.y / 480) })
            assertEquals(a.recognize(pixels), b.recognize(normalized))
        }
    }

    @Test fun invalidJointsBreakEvidenceWithoutFabricatingPositions() {
        for (bad in listOf<SkeletonJoint?>(null, SkeletonJoint(300.0, 150.0, null),
            SkeletonJoint(300.0, 150.0, 0.29), SkeletonJoint(Double.NaN, 150.0, 0.9),
            SkeletonJoint(300.0, 150.0, 0.9, observed = false),
            SkeletonJoint(300.0, 150.0, Double.POSITIVE_INFINITY))) {
            val r = recognizer()
            pump(r, 0L..80L step 40)
            val missing = frame(120).joints.toMutableMap()
            if (bad == null) missing.remove(Joint.RightWrist) else missing[Joint.RightWrist] = bad
            assertTrue(r.recognize(frame(120).copy(joints = missing)).events.isEmpty())
            assertTrue(pump(r, 160L..240L step 40).isEmpty())
            assertEquals(1, r.recognize(frame(280)).events.size)
        }
    }

    @Test fun duplicateAndOutOfOrderFramesDoNotAdvanceActionEvidence() {
        val r = recognizer()
        r.recognize(frame(0)); r.recognize(frame(40))
        assertEquals(RecognitionStatus.Ignored, r.recognize(frame(40)).status)
        assertEquals(RecognitionStatus.Ignored, r.recognize(frame(20)).status)
        assertTrue(r.recognize(frame(80)).events.isEmpty())
        assertEquals(1, r.recognize(frame(120)).events.size)
    }

    @Test fun foreignSubjectsAndInvalidGeometryDoNotConsumeTimestamp() {
        val r = recognizer()
        assertEquals(RecognitionStatus.Rejected, r.recognize(frame(1000, subjectId = "other")).status)
        assertEquals(RecognitionStatus.Rejected, r.recognize(frame(1000).copy(imageWidth = 0)).status)
        assertEquals(RecognitionStatus.Rejected, r.recognize(frame(-1)).status)
        assertEquals(1, pump(r, 0L..120L step 40).size)
        assertEquals(RecognitionStatus.Rejected, r.recognize(frame(160).copy(imageWidth = 800)).status)
        r.reset()
        assertEquals(RecognitionStatus.Accepted, r.recognize(frame(0).copy(imageWidth = 800)).status)
    }

    @Test fun ticksNeverCompleteAnActionAndLateFramesStayIgnored() {
        val r = recognizer()
        r.recognize(frame(0))
        assertTrue(r.tick(60_000_000).events.isEmpty())
        assertTrue(r.tick(240_000_000).events.isEmpty())
        assertEquals(RecognitionStatus.Ignored, r.recognize(frame(200)).status)
        assertTrue(r.recognize(frame(280)).events.isEmpty())
    }

    @Test fun recognizersShareRulesButNeverShareEvidence() {
        val actions = load()
        val a = actions.createRecognizer("a", "default")
        val b = actions.createRecognizer("b", "default")
        pump(a, 0L..80L step 40)
        assertTrue(b.recognize(frame(120, subjectId = "b")).events.isEmpty())
        assertEquals(1, a.recognize(frame(120, subjectId = "a")).events.size)
        assertTrue(b.recognize(frame(160, subjectId = "b")).events.isEmpty())
    }

    @Test fun resetClearsHistoryAndPreservesExplicitEnabledSelection() {
        val r = recognizer()
        assertEquals(1, pump(r, 0L..120L step 40).size)
        r.reset()
        assertTrue(pump(r, 0L..80L step 40).isEmpty())
        assertEquals(1L, r.recognize(frame(120)).events.single().sequence)
        r.reset(enabledInputIds = emptySet())
        assertTrue(pump(r, 0L..120L step 40).isEmpty())
        r.reset()
        assertTrue(pump(r, 0L..120L step 40).isEmpty())
    }

    @Test fun invalidResetAndInvalidFileLeaveExistingEvidenceIntact() {
        val r = recognizer()
        pump(r, 0L..80L step 40)
        assertFails { r.reset("missing") }
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load("{}"))
        assertEquals(1, r.recognize(frame(120)).events.size)
    }

    @Test fun malformedUtf8AndOversizedFilesAreRejected() {
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load(byteArrayOf(0xc3.toByte(), 0x28)))
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load(ByteArray(256 * 1024 + 1)))
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load(json.decodeToString().replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")))
    }
}
