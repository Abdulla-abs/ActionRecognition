package com.wpsky.action.internal

import kotlinx.serialization.json.*
import kotlin.test.*

internal val identity = DynamicIdentity("track", 0)
internal fun joints(height: Double = -0.3): Map<String, DynamicJoint> = mapOf(
    "LeftShoulder" to DynamicJoint(0.0, 0.0, 0.9), "RightShoulder" to DynamicJoint(100.0, 0.0, 0.9),
    "LeftHip" to DynamicJoint(0.0, 100.0, 0.9), "RightHip" to DynamicJoint(100.0, 100.0, 0.9),
    "RightWrist" to DynamicJoint(100.0, -height * 100.0, 0.9),
)
internal fun runtime(d: ActionBundleDefinition = exampleDefinition(), id: DynamicIdentity = identity): DynamicActionRuntime =
    DynamicActionRuntime(compileDefinition(d)).apply { activate(id, "rally", d.actions.map { it.outputId }.toSet() + d.axes.map { it.id }) }
internal fun values(height: Double?, speed: Double? = 0.0, axis: Double? = null) = mapOf(
    "height" to (height?.let(FeatureValue::Scalar) ?: FeatureValue.Unknown),
    "speed" to (speed?.let(FeatureValue::Scalar) ?: FeatureValue.Unknown),
    "axis_value" to (axis?.let(FeatureValue::Scalar) ?: FeatureValue.Unknown),
)

class DynamicActionRuntimeTest {
    @Test fun cameraAt30FpsRemainsAvailableWhenGamePollsAt10To20Fps() {
        for (gamePeriodMs in listOf(50L, 67L, 100L)) {
            val r = runtime()
            var reads = 0
            for (now in 30L..1030L) {
                if ((now - 30) % 33L == 0L) {
                    assertFalse(r.onFrame(identity, (now - 2) * NS_PER_MS, joints(),
                        (now - 27) * NS_PER_MS).ignored)
                }
                if (now % gamePeriodMs == 0L) {
                    val value = r.currentAxes(now * NS_PER_MS).single()
                    assertTrue(value.available, "period=$gamePeriodMs now=$now")
                    reads++
                }
            }
            assertTrue(reads >= 10)
            val expired = r.currentAxes(1300 * NS_PER_MS).single()
            assertFalse(expired.available)
            assertEquals(0.0, expired.value)
        }
    }

    @Test fun pollingDoesNotReviveUnknownAxisOrExtendOriginalSampleLifetime() {
        val r = runtime()
        r.onFrame(identity, 100 * NS_PER_MS, joints(), 40 * NS_PER_MS)
        assertTrue(r.currentAxes(239 * NS_PER_MS).single().available)
        assertFalse(r.currentAxes(240 * NS_PER_MS).single().available)
        assertFalse(r.currentAxes(39 * NS_PER_MS).single().available)
        r.onFeatures(identity, 250 * NS_PER_MS, values(null), false)
        assertFalse(r.currentAxes(251 * NS_PER_MS).single().available)
        assertTrue(r.onFrame(identity, 249 * NS_PER_MS, joints()).ignored)
    }

    private val cases = Json.parseToJsonElement(DynamicRuleFixtures.runtime).jsonObject.getValue("cases").jsonArray
    private fun steps(id: String) = cases.single { it.jsonObject["id"]!!.jsonPrimitive.content == id }.jsonObject.getValue("steps").jsonArray
    private fun initial(state: String): ActionBundleDefinition = exampleDefinition().let { it.copy(actions = it.actions.map { a -> a.copy(initialState = state) }) }
    private fun run(id: String, d: ActionBundleDefinition = exampleDefinition()): Pair<DynamicActionRuntime, List<Pair<Long, DynamicRuntimeOutput>>> {
        val r = runtime(d)
        if (id == "T04" || id == "T05") r.enterStateForTest("lift_detector", "armed", 0)
        val out = steps(id).map { item ->
            val s = item.jsonObject; val time = s["timeMs"]!!.jsonPrimitive.long
            val result = if (s["kind"]!!.jsonPrimitive.content == "tick") r.tick(time * NS_PER_MS) else {
                val fs = s["features"]!!.jsonObject.mapValues { (_, v) -> v.jsonPrimitive.doubleOrNull?.let(FeatureValue::Scalar) ?: FeatureValue.Unknown }
                r.onFeatures(identity, time * NS_PER_MS, fs, s["requiredJointsObserved"]!!.jsonPrimitive.boolean)
            }
            time to result
        }
        return r to out
    }
    @Test fun T01_cooldownAccumulatesHold() {
        val r = runtime().apply { enterStateForTest("lift_detector", "recovery", 0) }
        steps("T01").forEach { val t = it.jsonObject["timeMs"]!!.jsonPrimitive.long
            assertTrue(r.onFeatures(identity, t * NS_PER_MS, values(-0.3), true).events.isEmpty())
            assertEquals(if (t < 250) "recovery" else "armed", r.stateOf("lift_detector"))
        }
    }
    @Test fun T02_unknownResetsHold() {
        val r = runtime()
        steps("T02").forEach { val s = it.jsonObject; val t = s["timeMs"]!!.jsonPrimitive.long
            r.onFeatures(identity, t * NS_PER_MS, values(-0.3), s["requiredJointsObserved"]!!.jsonPrimitive.boolean)
            assertEquals(if (t < 240) "idle" else "armed", r.stateOf("lift_detector"))
        }
    }
    @Test fun T03_windowWarmupIsNotRawEvidenceLoss() {
        val d = exampleDefinition().let { it.copy(actions = it.actions.map { a -> a.copy(maxEvidenceGapMs = 50) }) }
        val r = runtime(d); val graph = FeatureGraph(compileDefinition(d))
        listOf(0L, 40, 80, 120).forEach { t ->
            val v = graph.evaluate(t * NS_PER_MS, joints())
            if (t < 100) assertEquals(FeatureValue.Warmup, v["speed"])
            val out = r.onFrame(identity, t * NS_PER_MS, joints())
            assertTrue(out.diagnostics.none { it.startsWith("EVIDENCE_GAP_RESET") })
            assertEquals(if (t < 120) "idle" else "armed", r.stateOf("lift_detector"))
        }
    }
    @Test fun T04_timeoutBeatsEmit() {
        val (r, out) = run("T04")
        assertEquals("idle", r.stateOf("lift_detector")); assertTrue(out.all { it.second.events.isEmpty() })
    }
    @Test fun T05_recoveryFrameOnlyResets() {
        val (r, out) = run("T05")
        assertEquals("idle", r.stateOf("lift_detector")); assertTrue(out.all { it.second.events.isEmpty() })
    }
    @Test fun T06_actionResetPreservesSharedHistory() {
        val base = exampleDefinition()
        val fs = listOf(FeatureDefinition("ls", "joint", joint = "LeftShoulder"), FeatureDefinition("rs", "joint", joint = "RightShoulder"),
            FeatureDefinition("scale", "torso_scale"), FeatureDefinition("h", "relative_axis", point = "rs", origin = "ls", scale = "scale", axis = "right"),
            FeatureDefinition("v", "velocity", input = "h", windowMs = 100), FeatureDefinition("axis", "clamp", input = "h", min = -1.0, max = 1.0))
        fun action(id: String, output: String, wrist: Boolean) = ActionDefinition(id, output, "idle", 100,
            TORSO_JOINTS.toList() + if (wrist) listOf("RightWrist") else emptyList(), listOf(
                StateDefinition("idle", "Unknown", listOf(TransitionDefinition("done", ConditionDefinition(feature = "v", op = "gt", value = 0.9), 150, output))),
                StateDefinition("done", "Cooldown", emptyList())))
        val d = base.copy(features = fs, actions = listOf(action("a", "00000001", true), action("b", "00000002", false)),
            axes = emptyList(), scenes = listOf(SceneDefinition("rally", listOf("a", "b"), emptyList())))
        val r = runtime(d); var gapResets = 0; val events = mutableListOf<DynamicActionEvent>()
        (0L..250L step 50).forEach { t ->
            val js = joints().toMutableMap()
            // Translate both right torso joints equally: scale stays 100, shoulder span grows linearly.
            js["RightShoulder"] = DynamicJoint(t / 10.0, 0.0, 0.9)
            js["RightHip"] = DynamicJoint(t / 10.0, 100.0, 0.9)
            if (t > 0) js.remove("RightWrist")
            val out = r.onFrame(identity, t * NS_PER_MS, js)
            gapResets += out.diagnostics.count { it == "EVIDENCE_GAP_RESET:a" }
            events += out.events
            if (t == 250L) assertEquals(1.0, (r.featureOf("v") as FeatureValue.Scalar).value, 1e-9)
        }
        assertEquals(1, gapResets)
        assertEquals("idle", r.stateOf("a")); assertEquals(listOf("00000002"), events.map { it.inputId })
    }
    @Test fun T07_sustainedPoseDoesNotRepeat() {
        val (r, out) = run("T07")
        assertEquals(listOf(160L), out.flatMap { it.second.events }.map { it.sampleTimeNs / NS_PER_MS })
        assertEquals("recovery", r.stateOf("lift_detector"))
    }
    private fun candidate(name: String, priority: Int) = ActionCandidate(
        exampleDefinition().actions.single().copy(id = name, priority = priority),
        TransitionDefinition("recovery", ConditionDefinition(feature = "height", op = "gt", value = 0.0), 0, "000000A1"))
    @Test fun T08_sameFrameArbitrationAndTieBreak() {
        assertEquals(setOf("b"), InputArbitrator.winners(listOf(candidate("a", 10), candidate("b", 20))))
        assertEquals(setOf("a"), InputArbitrator.winners(listOf(candidate("b", 10), candidate("a", 10))))
        val d = initial("armed"); val a = d.actions.single().copy(conflictResetState = "idle")
        val b = a.copy(id = "b", outputId = "000000A2", priority = 20, states = a.states.map { s -> s.copy(transitions = s.transitions.map { t -> t.copy(emit = t.emit?.let { "000000A2" }) }) })
        val r = runtime(d.copy(actions = listOf(a, b), scenes = listOf(SceneDefinition("rally", listOf(a.id, b.id), emptyList()))).copy(axes = emptyList()))
        val out = r.onFeatures(identity, 100 * NS_PER_MS, values(0.2, 1.0), true)
        assertEquals(listOf("000000A2"), out.events.map { it.inputId }); assertEquals(1L, out.events.single().sequence)
        assertEquals("idle", r.stateOf(a.id)); assertEquals("recovery", r.stateOf(b.id))
    }
    @Test fun T09_adjacentFramesHaveNoImplicitGroupLock() {
        val d = initial("armed"); val a = d.actions.single()
        val b = a.copy(id = "b", outputId = "000000A2", priority = 20, states = a.states.map { s ->
            s.copy(transitions = s.transitions.map { t -> if (t.emit == null) t else t.copy(
                condition = ConditionDefinition(feature = "height", op = "lt", value = -0.5), emit = "000000A2") })
        })
        val r = runtime(d.copy(actions = listOf(a, b), axes = emptyList(),
            scenes = listOf(SceneDefinition("rally", listOf(a.id, b.id), emptyList()))))
        val first = r.onFeatures(identity, 100 * NS_PER_MS, values(0.2, 1.0), true)
        assertEquals("armed", r.stateOf("b"))
        val second = r.onFeatures(identity, 133 * NS_PER_MS, values(-0.6, 0.0), true)
        assertEquals(listOf("000000A1", "000000A2"), (first.events + second.events).map { it.inputId })
        assertEquals(listOf(1L, 2L), (first.events + second.events).map { it.sequence })
    }
    @Test fun T10_tickExpiresAxisWithoutRefreshingSample() {
        val d = exampleDefinition().let { it.copy(axes = it.axes.map { a -> a.copy(staleAfterMs = 150) }) }
        val r = runtime(d); r.onFeatures(identity, 0, values(null, axis = 0.5), true)
        assertTrue(r.tick(149 * NS_PER_MS).axes.isEmpty()); assertTrue(r.currentAxes().single().available)
        assertFalse(r.tick(150 * NS_PER_MS).axes.single().available)
        assertTrue(r.tick(200 * NS_PER_MS).axes.isEmpty())
        assertEquals(DynamicAxisValue("000000B1", false, 0.0, 0), r.currentAxes().single())
    }
    @Test fun axisLifetimeIncludesInferenceAndExpiresAtConfigured200ms() {
        assertEquals(200, exampleDefinition().axes.single().staleAfterMs)
        val r = runtime()
        r.onFrame(identity, 100 * NS_PER_MS, joints(), 40 * NS_PER_MS)
        assertTrue(r.currentAxes().single().available)
        assertEquals(40 * NS_PER_MS, r.currentAxes().single().lastValidSampleNs)
        r.tick(239 * NS_PER_MS)
        assertTrue(r.currentAxes().single().available)
        r.tick(240 * NS_PER_MS)
        assertFalse(r.currentAxes().single().available)
    }
    @Test fun missingFutureAndExpiredSampleOriginsCannotMakeAxisAvailable() {
        for (origin in listOf(null, -1L, 301 * NS_PER_MS, 100 * NS_PER_MS)) {
            val r = runtime()
            r.onFrame(identity, 300 * NS_PER_MS, joints(), origin)
            assertFalse(r.currentAxes().single().available)
            assertEquals(0.0, r.currentAxes().single().value)
        }
        val r = runtime()
        r.onFrame(identity, 100 * NS_PER_MS, joints(), 80 * NS_PER_MS)
        r.onFrame(identity, 120 * NS_PER_MS, joints(), 70 * NS_PER_MS)
        assertFalse(r.currentAxes().single().available)
        assertEquals(80 * NS_PER_MS, r.currentAxes().single().lastValidSampleNs)
    }
    @Test fun T11_unknownImmediatelyInvalidatesAxis() {
        val r = runtime(); r.onFeatures(identity, 0, values(null, axis = 0.5), true)
        val invalid = r.onFeatures(identity, 30 * NS_PER_MS, values(null), true).axes.single()
        assertFalse(invalid.available); assertEquals(0.0, invalid.value)
        val valid = r.onFeatures(identity, 60 * NS_PER_MS, values(null, axis = 0.2), true).axes.single()
        assertTrue(valid.available); assertEquals(0.2, valid.value)
    }
    @Test fun T12_duplicateAndOutOfOrderFramesIgnored() {
        val r = runtime(); var ignored = 0; var firstArmed: Long? = null
        steps("T12").forEach { step ->
            val t = step.jsonObject["timeMs"]!!.jsonPrimitive.long
            if (r.onFeatures(identity, t * NS_PER_MS, values(-0.3), true).ignored) ignored++
            if (r.stateOf("lift_detector") == "armed" && firstArmed == null) firstArmed = t
        }
        assertEquals(2, ignored); assertEquals(120L, firstArmed)
    }
    @Test fun T13_rawGeometryAndConfidence() {
        val g = FeatureGraph(compileDefinition(exampleDefinition())); val js = joints(0.5)
        val v = g.evaluate(0, js)
        assertEquals(100.0, (v["scale"] as FeatureValue.Scalar).value, 1e-9)
        assertEquals(0.5, (v["height"] as FeatureValue.Scalar).value, 1e-9)
        assertEquals(FeatureValue.Unknown, g.evaluate(1, js + ("RightWrist" to js.getValue("RightWrist").copy(confidence = null)))["height"])
        listOf(-0.1, 0.29, 1.1, Double.NaN).forEach { c -> assertNull(DynamicJoint(0.0, 0.0, c).point()) }
        assertNull(DynamicJoint(0.0, 0.0, 0.9, false).point())
    }
    @Test fun T14_irregularWindowInterpolatesBoundary() {
        val g = FeatureGraph(listOf(FeatureDefinition("p", "joint", joint = "RightWrist"), FeatureDefinition("o", "joint", joint = "RightShoulder"),
            FeatureDefinition("s", "constant", value = 100.0, unit = "image_length"),
            FeatureDefinition("h", "relative_axis", point = "p", origin = "o", scale = "s", axis = "up"),
            FeatureDefinition("v", "velocity", input = "h", windowMs = 100), FeatureDefinition("d", "displacement", input = "h", windowMs = 100)))
        g.evaluate(0, joints(0.0)); g.evaluate(60 * NS_PER_MS, joints(0.06))
        val v = g.evaluate(130 * NS_PER_MS, joints(0.13))
        assertEquals(1.0, (v["v"] as FeatureValue.Scalar).value, 1e-9)
        assertEquals(0.1, (v["d"] as FeatureValue.Scalar).value, 1e-9)
    }
    @Test fun T15_windowCannotCrossUnknown() {
        val g = FeatureGraph(compileDefinition(exampleDefinition()))
        g.evaluate(0, joints(0.0)); g.evaluate(50 * NS_PER_MS, joints().minus("RightWrist"))
        assertEquals(FeatureValue.Unknown, g.evaluate(100 * NS_PER_MS, joints(0.1))["speed"])
    }
    @Test fun T16_sceneAndPlayerIsolation() {
        val one = runtime(); val id2 = identity.copy(subjectId = "second"); val two = runtime(id = id2)
        listOf(0L, 60, 120, 180).forEach { t -> one.onFrame(identity, t * NS_PER_MS, joints()); two.onFrame(id2, t * NS_PER_MS, joints()) }
        assertEquals("armed", one.stateOf("lift_detector")); assertEquals("armed", two.stateOf("lift_detector"))
        one.activate(identity, "lobby", emptySet()); assertTrue(one.onFrame(identity, 200 * NS_PER_MS, joints()).axes.isEmpty())
        one.activate(identity, "rally", setOf("000000A1", "000000B1"))
        assertEquals("idle", one.stateOf("lift_detector")); assertEquals("armed", two.stateOf("lift_detector"))
        assertTrue(one.currentAxes().all { !it.available && it.lastValidSampleNs == null })
        assertTrue(one.onFrame(identity.copy(generation = 1), 220 * NS_PER_MS, joints()).ignored)
        assertTrue(one.onFrame(identity, 240 * NS_PER_MS, joints(0.2)).events.isEmpty())
        assertEquals("000000A1", two.onFrame(id2, 240 * NS_PER_MS, joints(0.2)).events.single().inputId)
        assertEquals(FeatureValue.Warmup, one.featureOf("speed"))
        assertTrue(two.featureOf("speed") is FeatureValue.Scalar)
        val replacement = identity.copy(generation = 2)
        one.activate(replacement, "rally", setOf("000000A1"))
        assertTrue(one.onFrame(identity, 200 * NS_PER_MS, joints()).ignored)
        one.onTrackLost(); assertTrue(one.onFrame(identity, 240 * NS_PER_MS, joints()).ignored)
    }
    @Test fun T17_allTransitionsAccumulateDuringResidence() {
        val d = exampleDefinition(); val a = d.actions.single(); val condition = ConditionDefinition(feature = "height", op = "lt", value = 0.0)
        val states = listOf(StateDefinition("idle", "Cooldown", listOf(TransitionDefinition("x", condition, 300), TransitionDefinition("y", condition, 100)), minResidenceMs = 200),
            StateDefinition("x", "Unknown", emptyList()), StateDefinition("y", "Unknown", emptyList()))
        val r = runtime(d.copy(actions = listOf(a.copy(states = states, conflictResetState = "idle"))))
        listOf(0L, 50, 100, 150, 200).forEach {
            assertTrue(r.onFeatures(identity, it * NS_PER_MS, values(-0.3), true).events.isEmpty())
            assertEquals(if (it < 200) "idle" else "y", r.stateOf(a.id))
        }
        assertEquals("y", r.stateOf(a.id))
    }
    @Test fun T18_tickDoesNotAccumulateHoldAndRejectsLateFrame() {
        val (r, out) = run("T18"); assertEquals("idle", r.stateOf("lift_detector")); assertTrue(out.last().second.ignored)
        assertTrue(out.all { it.second.events.isEmpty() })
    }
    @Test fun T19_numericBoundariesAndThreeValuedLogic() {
        val g = FeatureGraph(listOf(FeatureDefinition("a", "constant", value = 1e308), FeatureDefinition("b", "constant", value = 0.0),
            FeatureDefinition("mul", "multiply", a = "a", b = "a"), FeatureDefinition("div", "divide", a = "a", b = "b")))
        val v = g.evaluate(0, emptyMap()); assertEquals(FeatureValue.Unknown, v["mul"]); assertEquals(FeatureValue.Unknown, v["div"])
        assertTrue("NUMERIC_NONFINITE" in g.diagnostics)
        val c = ConditionDefinition(feature = "a", op = "between", min = 1.0, max = 1.0)
        assertEquals(Truth.True, c.evaluate(mapOf("a" to FeatureValue.Scalar(1.0))))
        assertEquals(Truth.Unknown, ConditionDefinition(not = c).evaluate(emptyMap()))
        assertEquals(Truth.False, ConditionDefinition(all = listOf(c, c.copy(feature = "unknown"))).evaluate(mapOf("a" to FeatureValue.Scalar(2.0))))
        assertEquals(Truth.True, ConditionDefinition(any = listOf(c, c.copy(feature = "unknown"))).evaluate(mapOf("a" to FeatureValue.Scalar(1.0))))
    }
    @Test fun T20_secondLegitimateActionEmitsAgain() {
        val (_, out) = run("T20")
        assertEquals(listOf(160L, 450L), out.flatMap { it.second.events }.map { it.sampleTimeNs / NS_PER_MS })
        assertEquals(listOf(1L, 2L), out.flatMap { it.second.events }.map { it.sequence })
        assertTrue(out.flatMap { it.second.events }.all { it.inputId == "000000A1" })
    }
    @Test fun historyBudgetStopsInstanceAndInvalidatesAxes() {
        val r = runtime(); var last = DynamicRuntimeOutput()
        repeat(513) { last = r.onFrame(identity, it.toLong(), joints()) }
        assertEquals("RESOURCE_LIMIT", last.fault); assertTrue(last.axes.all { !it.available })
        assertTrue(r.onFrame(identity, 600, joints()).ignored)
    }
    @Test fun enabledSetsSupportEventsAxesMixedAndEmptyWithoutPlaceholders() {
        val plan = compileDefinition(exampleDefinition())
        listOf(emptySet(), setOf("000000A1"), setOf("000000B1"), setOf("000000A1", "000000B1")).forEach { enabled ->
            val r = DynamicActionRuntime(plan).apply { activate(identity, "rally", enabled) }
            val outputs = listOf(0L, 60, 120, 160).map { t ->
                r.onFrame(identity, t * NS_PER_MS, joints(if (t < 160) -0.3 else 0.2))
            }
            assertEquals(if ("000000A1" in enabled) 1 else 0, outputs.sumOf { it.events.size })
            assertTrue(outputs.all { it.axes.map { a -> a.inputId }.toSet() == enabled.filter { id -> id == "000000B1" }.toSet() })
        }
    }
    @Test fun angleIntermediateOverflowIsUnknownNotAClampedAngle() {
        val g = FeatureGraph(listOf(FeatureDefinition("a", "joint", joint = "LeftWrist"),
            FeatureDefinition("b", "joint", joint = "RightWrist"), FeatureDefinition("o", "joint", joint = "Nose"),
            FeatureDefinition("angle", "angle", a = "a", b = "b", vertex = "o")))
        val out = g.evaluate(0, mapOf("LeftWrist" to DynamicJoint(1e200, 0.0, 0.9),
            "RightWrist" to DynamicJoint(0.0, 1e200, 0.9), "Nose" to DynamicJoint(0.0, 0.0, 0.9)))
        assertEquals(FeatureValue.Unknown, out["angle"])
        assertEquals(listOf("NUMERIC_NONFINITE"), g.diagnostics)
    }
    @Test fun rawGapBoundaryAndUnknownConditionDoNotAccumulateHold() {
        val d = exampleDefinition().let { it.copy(actions = it.actions.map { a -> a.copy(maxEvidenceGapMs = 500) }) }
        val r = runtime(d)
        r.onFeatures(identity, 0, values(-0.3), true)
        r.onFeatures(identity, 101 * NS_PER_MS, values(-0.3), true)
        r.onFeatures(identity, 160 * NS_PER_MS, values(-0.3), true)
        assertEquals("idle", r.stateOf("lift_detector"))
        r.onFeatures(identity, 180 * NS_PER_MS, values(null), true)
        r.onFeatures(identity, 200 * NS_PER_MS, values(-0.3), true)
        r.onFeatures(identity, 260 * NS_PER_MS, values(-0.3), true)
        assertEquals("idle", r.stateOf("lift_detector"))
        r.onFeatures(identity, 320 * NS_PER_MS, values(-0.3), true)
        assertEquals("armed", r.stateOf("lift_detector"))
    }
    @Test fun watchdogResetsOnceAndTimeoutRunsWithoutRawEvidence() {
        val r = runtime().apply { enterStateForTest("lift_detector", "armed", 0) }
        r.onFeatures(identity, 0, values(0.0), true)
        assertTrue(r.tick(100 * NS_PER_MS).diagnostics.isEmpty())
        assertEquals(listOf("EVIDENCE_GAP_RESET:lift_detector"), r.tick(101 * NS_PER_MS).diagnostics)
        assertTrue(r.tick(500 * NS_PER_MS).diagnostics.isEmpty())
        assertTrue(r.onFeatures(identity, 501 * NS_PER_MS, values(0.2, 1.0), true).events.isEmpty())
        assertEquals("idle", r.stateOf("lift_detector"))
        val d = exampleDefinition().let { it.copy(actions = it.actions.map { a -> a.copy(maxEvidenceGapMs = 2000) }) }
        val t = runtime(d).apply { enterStateForTest("lift_detector", "armed", 0) }
        t.onFeatures(identity, 0, values(0.0), true)
        assertTrue(t.tick(1200 * NS_PER_MS).events.isEmpty())
        assertEquals("idle", t.stateOf("lift_detector"))
    }
}
