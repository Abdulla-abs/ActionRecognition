package com.wpsky.action.presets.internal

import com.wpsky.action.*
import com.wpsky.action.presets.*

internal class PresetRuntime(private val file: PresetActionFile, private val subjectId: String,
                             private val diag: ((ActionDiagnostic) -> Unit)?) {
    private var engine = ClassicActionRecognizer(emptySet())
    private var lastFrame: Long? = null
    private var lastTick: Long? = null
    private var fault: String? = null

    fun reset(enabled: Set<String>) {
        val selected = file.actions.filter { it.outputId in enabled }.map { it.action }.toSet()
        engine = ClassicActionRecognizer(selected, file.config, diag?.let { listener ->
            RecognitionDiagListener { s -> listener(ActionDiagnostic(s.monoTimeNs, s.trackId, s.action, s.kind, s.fromPhase, s.toPhase)) }
        })
        engine.reset(0, "local")
        lastFrame = null; lastTick = null; fault = null
    }

    fun process(frame: SkeletonFrame): ActionResult {
        fault?.let { return ActionResult(RecognitionStatus.Stopped, fault = it) }
        if (lastFrame?.let { frame.timestampNs <= it } == true || lastTick?.let { frame.timestampNs < it } == true)
            return ActionResult(RecognitionStatus.Ignored)
        lastFrame = frame.timestampNs
        val features = measureSkeleton(frame, file.featureMinConfidence, file.allowMissingConfidence)
        val events = engine.onFeatures(subjectId, null, features, frame.timestampNs, 0, "local").filterIsInstance<RecognitionEvent.ActionCompleted>()
        return ActionResult(RecognitionStatus.Accepted, events.map { e ->
            val output = file.actions.single { it.action == e.action }
            ActionEvent(subjectId, e.action.name, output.outputId, e.eventId.removePrefix("action-").toLong(), frame.timestampNs)
        })
    }
    fun tick(time: Long): ActionResult {
        fault?.let { return ActionResult(RecognitionStatus.Stopped, fault = it) }
        if (time < (lastFrame ?: 0) || time <= (lastTick ?: -1)) return ActionResult(RecognitionStatus.Ignored)
        lastTick = time
        return ActionResult(RecognitionStatus.Accepted)
    }
    fun phase(action: String): ActionPhase? = ActionKind.entries.firstOrNull { it.name == action }?.let { engine.phaseOf(subjectId, it) }
    fun stop(reason: String): ActionResult { fault = reason; return ActionResult(RecognitionStatus.Stopped, fault = reason) }
}
