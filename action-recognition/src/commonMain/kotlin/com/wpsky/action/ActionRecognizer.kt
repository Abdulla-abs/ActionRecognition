package com.wpsky.action

import com.wpsky.action.internal.DynamicActionRuntime
import com.wpsky.action.internal.DynamicIdentity
import com.wpsky.action.internal.DynamicJoint
import com.wpsky.action.internal.DynamicRuntimeOutput
import com.wpsky.action.presets.ActionDiagnostic
import com.wpsky.action.presets.ActionPhase
import com.wpsky.action.presets.internal.PresetRuntime

/**
 * One skeleton stream, one serial caller. This class never starts threads, schedules
 * ticks, tracks people, smooths joints, or performs image inference.
 * Use a separate instance per subject. Reset when the source or person changes.
 */
class ActionRecognizer internal constructor(
    private val actions: LoadedActions,
    val subjectId: String,
    sceneId: String,
    enabledInputIds: Set<String>,
    diagnostics: ((ActionDiagnostic) -> Unit)? = null,
) {
    private val identity = DynamicIdentity(subjectId, 0)
    private val runtime = actions.dynamicPlan?.let(::DynamicActionRuntime)
    private val classic = actions.preset?.let { PresetRuntime(it, subjectId, diagnostics) }
    private var scene = sceneId
    private var enabled = enabledInputIds.toSet()
    private var geometry: Pair<Int, Int>? = null

    init {
        require(actions.inputIds(scene).containsAll(enabled))
        require(subjectId.isNotBlank())
        runtime?.activate(identity, scene, enabled)
        classic?.reset(enabled)
    }

    /** Rejects invalid geometry/foreign subjects without consuming their timestamp. */
    fun recognize(frame: SkeletonFrame): ActionResult {
        if (frame.subjectId != subjectId) return rejected("SUBJECT_MISMATCH")
        if (frame.timestampNs < 0) return rejected("INVALID_TIMESTAMP")
        val unknownSize = frame.imageWidth == 0 && frame.imageHeight == 0 && frame.coordinateSpace == CoordinateSpace.ImagePixels
        if (!unknownSize && (frame.imageWidth <= 0 || frame.imageHeight <= 0)) return rejected("INVALID_IMAGE_SIZE")
        val size = frame.imageWidth to frame.imageHeight
        if (geometry != null && geometry != size) return rejected("IMAGE_SIZE_CHANGED_RESET_REQUIRED")
        classic?.let { engine ->
            val result = engine.process(frame)
            if (result.status == RecognitionStatus.Accepted) geometry = size
            return result
        }
        val normalized = frame.coordinateSpace == CoordinateSpace.NormalizedImage
        val joints = frame.joints.mapKeys { it.key.name }.mapValues { (_, joint) ->
            DynamicJoint(
                joint.x * if (normalized) frame.imageWidth else 1,
                joint.y * if (normalized) frame.imageHeight else 1,
                joint.confidence,
                joint.observed,
            )
        }
        val output = checkNotNull(runtime).onFrame(identity, frame.timestampNs, joints,
            axisSampleTimeNs = frame.sampleTimeNs,
            imageWidth = frame.imageWidth, imageHeight = frame.imageHeight)
        if (!output.ignored && output.fault == null) geometry = size
        return result(output)
    }

    /** Advances timeouts and axis expiry without adding observed action evidence. */
    fun tick(timestampNs: Long): ActionResult {
        if (timestampNs < 0) return rejected("INVALID_TIMESTAMP")
        return classic?.tick(timestampNs) ?: result(checkNotNull(runtime).tick(timestampNs))
    }

    /** Sending/polling never advances recognition time or revives an unknown value. */
    fun readAxes(nowNs: Long): List<ActionAxis> {
        require(nowNs >= 0)
        return runtime?.currentAxes(nowNs).orEmpty().map { ActionAxis(it.inputId, it.available, it.value, it.lastValidSampleNs) }
    }

    /** A caller-owned source retirement; stays stopped until explicit reset. */
    fun stop(reason: String): ActionResult {
        require(reason.isNotBlank())
        return classic?.stop(reason) ?: result(checkNotNull(runtime).stop(reason))
    }

    fun phaseOf(actionId: String): ActionPhase? = classic?.phase(actionId)

    /** Read-only diagnostic state; does not advance the recognition clock. */
    fun stateOf(actionId: String): String? = classic?.phase(actionId)?.name ?: runtime?.stateOf(actionId)

    /** Validates the selection before clearing all event counters, windows and action state. */
    fun reset(sceneId: String = scene, enabledInputIds: Set<String> =
        if (sceneId == scene) enabled else actions.inputIds(sceneId)) {
        val selection = enabledInputIds.toSet()
        require(actions.inputIds(sceneId).containsAll(selection))
        runtime?.activate(identity, sceneId, selection)
        classic?.reset(selection)
        scene = sceneId
        enabled = selection
        geometry = null
    }

    private fun rejected(code: String) = ActionResult(RecognitionStatus.Rejected, diagnostics = listOf(code))

    private fun result(output: DynamicRuntimeOutput): ActionResult = ActionResult(
        status = when {
            output.fault != null -> RecognitionStatus.Stopped
            output.ignored -> RecognitionStatus.Ignored
            else -> RecognitionStatus.Accepted
        },
        events = output.events.map { event ->
            val actionId = actions.plan.definition.actions.single { it.outputId == event.inputId }.id
            ActionEvent(subjectId, actionId, event.inputId, event.sequence, event.sampleTimeNs)
        },
        axes = runtime?.currentAxes().orEmpty().map { ActionAxis(it.inputId, it.available, it.value, it.lastValidSampleNs) },
        diagnostics = output.diagnostics.toList(),
        fault = output.fault,
    )
}
