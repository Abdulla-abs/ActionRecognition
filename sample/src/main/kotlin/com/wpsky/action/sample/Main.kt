package com.wpsky.action.sample

import com.wpsky.action.*
import java.io.File

fun main(args: Array<String>) {
    val file = File(args.firstOrNull() ?: "examples/raise-right-hand.json")
    val loaded = when (val result = ActionFileLoader.load(file.readBytes())) {
        is ActionFileResult.Invalid -> error("动作文件无效：${result.diagnostics}")
        is ActionFileResult.Loaded -> result.actions
    }
    val recognizer = loaded.createRecognizer("person-1", "default")
    fun joints(raised: Boolean) = mapOf(
        Joint.LeftShoulder to SkeletonJoint(200.0, 200.0, 0.9),
        Joint.RightShoulder to SkeletonJoint(300.0, 200.0, 0.9),
        Joint.LeftHip to SkeletonJoint(200.0, 300.0, 0.9),
        Joint.RightHip to SkeletonJoint(300.0, 300.0, 0.9),
        Joint.RightWrist to SkeletonJoint(300.0, if (raised) 150.0 else 250.0, 0.9),
    )
    var count = 0
    // Lower hand, raise and hold, lower to rearm, then raise again.
    for (timeMs in 0L..720L step 40) {
        val raised = timeMs in 80L..280L || timeMs >= 520L
        val result = recognizer.recognize(SkeletonFrame("person-1", timeMs * 1_000_000L,
            640, 480, joints(raised)))
        check(result.status == RecognitionStatus.Accepted)
        result.events.forEach { println("${it.timestampNs / 1_000_000} ms: ${it.actionId}, sequence=${it.sequence}") }
        count += result.events.size
    }
    check(count == 2) { "预期 2 次动作，实际为 $count 次" }
}
