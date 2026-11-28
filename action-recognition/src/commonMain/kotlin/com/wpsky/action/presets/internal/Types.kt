package com.wpsky.action.presets.internal

import com.wpsky.action.presets.ActionKind

internal typealias Joint = com.wpsky.action.Joint
internal enum class LandmarkStatus { Observed, Predicted, Derived, Missing }
internal enum class PoseAvailability { Observed, Degraded, Stale, Unavailable }
internal data class JointSample(val joint: Joint, val x: Float, val y: Float, val z: Float? = null,
    val confidence: Float? = null, val status: LandmarkStatus = LandmarkStatus.Observed)
internal data class PersonPose(val trackId: String, val playerSlot: Int?, val quality: PoseAvailability, val joints: List<JointSample>)
internal sealed interface RecognitionEvent {
    data class ActionCompleted(val eventId: String, val sessionEpoch: Long, val trackId: String,
        val playerSlot: Int?, val action: ActionKind, val ruleRevision: Int) : RecognitionEvent
}
