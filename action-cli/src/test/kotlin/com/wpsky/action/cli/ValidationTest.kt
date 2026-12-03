package com.wpsky.action.cli

import java.io.File
import kotlin.test.*
import com.wpsky.action.*

class ValidationTest {
    private fun sample() = File("examples/raise-right-hand.json").readBytes()
    private fun contract(inputs: String = "00000001") = """{"format":"wpsky.game-input-contract","version":1,"sceneId":"default","inputs":[{"id":"$inputs","type":"event"}]}""".toByteArray()
    @Test fun loadableDoesNotClaimBinding() { assertEquals("loadable", validate(sample()).report["status"].toString().trim('"')) }
    @Test fun bindingChecksActualGameInputs() { assertEquals(0, validate(sample(), contract()).exitCode); assertEquals(1, validate(sample(), contract("00000002")).exitCode) }
    @Test fun rejectsDuplicateContractKeys() { assertEquals(1, validate(sample(), contract().toString(Charsets.UTF_8).replace("\"version\":1", "\"version\":1,\"version\":1").toByteArray()).exitCode) }
    @Test fun sdkPresetNamesAreNotWireIds() { assertEquals(1, validate(File("examples/classic-fitness.json").readBytes()).exitCode) }
    @Test fun rejectsOversizeAndMalformedFiles() { assertEquals(1, validate(ByteArray(8193)).exitCode); assertEquals(1, validate(byteArrayOf(0xff.toByte())).exitCode) }
    @Test fun doesNotRewriteRules() { val original = sample(); val copy = original.copyOf(); validate(original, contract()); assertContentEquals(copy, original) }
    @Test fun shippedTemplatesRecoverWithoutRepeatingHeldPose() {
        for (side in listOf("right", "left")) {
            val bytes = File("tools/action-authoring/skills/wpsky-actions/assets/raise-$side-hand.json").readBytes()
            assertEquals(0, validate(bytes).exitCode)
            val actions = (ActionFileLoader.load(bytes) as ActionFileResult.Loaded).actions
            val recognizer = actions.createRecognizer("person", "default")
            fun pump(from: Long, to: Long, raised: Boolean): Int = (from..to step 40L).sumOf { t ->
                recognizer.recognize(SkeletonFrame("person", t * 1_000_000, 640, 480, mapOf(
                    Joint.LeftShoulder to SkeletonJoint(200.0, 200.0, 0.9), Joint.RightShoulder to SkeletonJoint(300.0, 200.0, 0.9),
                    Joint.LeftHip to SkeletonJoint(200.0, 300.0, 0.9), Joint.RightHip to SkeletonJoint(300.0, 300.0, 0.9),
                    (if (side == "right") Joint.RightWrist else Joint.LeftWrist) to SkeletonJoint(250.0, if (raised) 150.0 else 250.0, 0.9),
                ))).events.size
            }
            assertEquals(1, pump(0, 240, true))
            assertEquals(0, pump(280, 480, true))
            assertEquals(0, pump(520, 720, false))
            assertEquals(1, pump(760, 1000, true))
        }
    }
}
