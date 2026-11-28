package com.wpsky.action

import kotlin.test.*
import com.wpsky.action.presets.*

class IntegrationContractTest {
    private val axesJson = """{"format":"wpsky.dynamic-actions","schemaVersion":1,"runtimeAbi":1,"featureAbi":1,
      "requiredCapabilities":["pose-2d-v1","axis1d-v1"],"features":[
      {"id":"wrist","op":"joint","joint":"RightWrist"},
      {"id":"position","op":"image_axis","point":"wrist","axis":"x"},
      {"id":"axis","op":"clamp","input":"position","min":-1,"max":1}],
      "actions":[],"axes":[{"id":"00000002","feature":"axis","staleAfterMs":200}],
      "scenes":[{"id":"default","actions":[],"axes":["00000002"]}]}"""
    private fun actions() = assertIs<ActionFileResult.Loaded>(ActionFileLoader.load(axesJson)).actions
    private fun frame(time: Long, sample: Long?) = SkeletonFrame("p", time * 1_000_000, 640, 480,
        mapOf(Joint.RightWrist to SkeletonJoint(400.0, 200.0, .9)), sampleTimeNs = sample?.times(1_000_000))

    @Test fun freshnessIncludesProcessingAndExpiresAtOriginalSampleBoundary() {
        val r = actions().createRecognizer("p", "default")
        val first = r.recognize(frame(100, 40)).axes.single()
        assertEquals(40_000_000L, first.lastValidSampleNs)
        assertTrue(r.readAxes(239_000_000).single().available)
        assertFalse(r.readAxes(240_000_000).single().available)
        assertEquals(RecognitionStatus.Accepted, r.recognize(frame(133, 73)).status)
    }
    @Test fun missingFutureAndNegativeOriginsNeverBecomeFresh() {
        for (sample in listOf<Long?>(null, -1, 101)) {
            val r = actions().createRecognizer("p", "default")
            assertFalse(r.recognize(frame(100, sample)).axes.single().available)
            assertFalse(r.readAxes(110_000_000).single().available)
        }
    }
    @Test fun descriptionsAndSelectionsAreReadOnlyAndKeepTimeouts() {
        val a = actions()
        val output = a.scenes.single().outputs.single()
        assertEquals(ActionOutputKind.Axis1d, output.kind)
        assertEquals(200, output.staleAfterMs)
        assertEquals(1, a.outputs.size)
        val empty = a.selectOutputs(emptySet())
        assertTrue(empty.outputs.isEmpty())
        assertTrue(empty.createRecognizer("p", "default").recognize(frame(100, 40)).axes.isEmpty())
        assertEquals(1, a.outputs.size)
        assertFails { empty.createRecognizer("p", "default", setOf("00000002")) }
    }
    @Test fun stopNeutralizesAxesUntilExplicitReset() {
        val r = actions().createRecognizer("p", "default")
        r.recognize(frame(100, 40))
        assertTrue(r.stop("source_lost").axes.all { !it.available && it.value == 0.0 })
        assertEquals(RecognitionStatus.Stopped, r.recognize(frame(133, 73)).status)
        r.reset()
        assertTrue(r.recognize(frame(100, 40)).axes.single().available)
    }
    @Test fun presetsAreLoadedAsFilesAndHaveNoHostAuthorizationFields() {
        val file = PresetActionFile(actions = listOf(PresetActionDefinition(ActionKind.Squat)))
        val loaded = assertIs<ActionFileResult.Loaded>(ActionFileLoader.load(file.toJson())).actions
        assertEquals("Squat", loaded.outputs.single().actionId)
        assertEquals(ActionOutputKind.Event, loaded.outputs.single().kind)
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load(file.copy(algorithmVersion = 999).toJson()))
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load(file.copy(actions = file.actions + file.actions).toJson()))
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load(file.copy(config = file.config.copy(squat = SquatRule(deepKneeDeg = -1f))).toJson()))
        assertIs<ActionFileResult.Invalid>(ActionFileLoader.load(file.toJson().encodeToByteArray(), emptySet()))
        assertEquals(80_000_000L, applyRuleParameters(file.config, ActionKind.Squat, mapOf("minEvidenceMs" to 80.0)).squat.minEvidenceNs)
        assertFailsWith<IllegalArgumentException> { applyRuleParameters(file.config, ActionKind.Squat, mapOf("deepKneeExitDeg" to 110.0)) }
    }
    @Test fun shippedClassicFileLoadsAllFourActionsThroughPublicApi() {
        val loaded = assertIs<ActionFileResult.Loaded>(ActionFileLoader.load(classicFitnessJson)).actions
        assertEquals(setOf("Squat", "Jump", "JumpingJack", "Wave"), loaded.outputs.map { it.actionId }.toSet())
        val result = loaded.createRecognizer("p", "default").recognize(SkeletonFrame("p", 0, 640, 480, emptyMap()))
        assertEquals(RecognitionStatus.Accepted, result.status)
        assertTrue(result.events.isEmpty())
    }
}
