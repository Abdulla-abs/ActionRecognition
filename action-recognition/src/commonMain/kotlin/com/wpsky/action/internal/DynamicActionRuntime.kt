package com.wpsky.action.internal

internal data class DynamicIdentity(val subjectId: String, val generation: Long)

internal data class DynamicActionEvent(val inputId: String, val sequence: Long, val sampleTimeNs: Long)
internal data class DynamicAxisValue(val inputId: String, val available: Boolean, val value: Double, val lastValidSampleNs: Long?)
internal data class DynamicRuntimeOutput(
    val events: List<DynamicActionEvent> = emptyList(), val axes: List<DynamicAxisValue> = emptyList(),
    val diagnostics: List<String> = emptyList(), val ignored: Boolean = false, val fault: String? = null,
)

/** Single-consumer instance. The caller owns the skeleton stream identity. */
internal class DynamicActionRuntime(private val plan: ActionExecutionPlan) {
    private class ActionState(val definition: ActionDefinition) {
        var id = definition.initialState
        var entered: Long? = null
        var evidence: Long? = null
        var gapReset = false
        val holds = mutableMapOf<Int, Long>()
        fun enter(target: String, time: Long?) { id = target; entered = time; holds.clear() }
    }
    private var identity: DynamicIdentity? = null
    private var graph = FeatureGraph(emptyList())
    private var actions = emptyList<ActionState>()
    private var axes = emptyList<AxisDefinition>()
    private val axisValues = mutableMapOf<String, DynamicAxisValue>()
    private var frameTime: Long? = null
    private var tickTime: Long? = null
    private var sequence = 0L
    private var fault: String? = null
    private var lastFeatures: Map<String, FeatureValue> = emptyMap()
    private val maintenanceDiagnostics = mutableListOf<String>()
    internal fun featureOf(id: String): FeatureValue? = lastFeatures[id]

    /** Replacing scene, enabled set or identity clears the entire instance, even when equal. */
    fun activate(identity: DynamicIdentity, sceneId: String, enabledInputIds: Set<String>) {
        require(identity.subjectId.isNotBlank() && identity.generation >= 0)
        val scene = plan.validateSelection(sceneId, enabledInputIds)
        val sceneActions = plan.definition.actions.filter { it.id in scene.actions }
        reset()
        this.identity = identity
        actions = sceneActions.filter { it.outputId in enabledInputIds }.map(::ActionState)
        axes = plan.definition.axes.filter { it.id in scene.axes && it.id in enabledInputIds }
        val needed = mutableSetOf<String>()
        fun condition(c: ConditionDefinition) { c.feature?.let(needed::add); c.children().forEach(::condition) }
        actions.forEach { it.definition.states.forEach { s -> s.transitions.forEach { t -> condition(t.condition) } } }
        needed.addAll(axes.map { it.feature })
        plan.orderedFeatures.asReversed().forEach { if (it.id in needed) needed.addAll(it.references()) }
        graph = FeatureGraph(plan.orderedFeatures.filter { it.id in needed })
        axes.forEach { axisValues[it.id] = DynamicAxisValue(it.id, false, 0.0, null) }
    }

    fun reset() {
        identity = null; actions = emptyList(); axes = emptyList(); axisValues.clear()
        graph.reset(); frameTime = null; tickTime = null; sequence = 0; fault = null
        lastFeatures = emptyMap(); maintenanceDiagnostics.clear()
    }
    fun onTrackLost() = reset()
    fun stateOf(actionId: String): String? = actions.firstOrNull { it.definition.id == actionId }?.id
    internal fun enterStateForTest(actionId: String, stateId: String, timeNs: Long) {
        val state = actions.single { it.definition.id == actionId }
        require(state.definition.states.any { it.id == stateId })
        state.enter(stateId, timeNs)
    }
    fun currentAxes(): List<DynamicAxisValue> = axes.map { axisValues.getValue(it.id) }

    /** Sending/polling must not advance the recognition clock past an in-flight camera result. */
    fun currentAxes(nowNs: Long): List<DynamicAxisValue> = axes.map { axis ->
        val value = axisValues.getValue(axis.id)
        val sample = value.lastValidSampleNs
        if (sample == null || nowNs < sample || nowNs - sample >= axis.staleAfterMs * NS_PER_MS)
            value.copy(available = false, value = 0.0)
        else value
    }

    // timeNs drives recognition; axisSampleTimeNs is the original same-clock submission time.
    // Review: docs/dynamic-axis-freshness-review-20261114.md (2026-10-25 phone processing mean 42.73 ms).
    // Using inference completion for axis age would silently omit that processing interval.
    fun onFrame(identity: DynamicIdentity, timeNs: Long, joints: Map<String, DynamicJoint>,
                axisSampleTimeNs: Long? = timeNs, imageWidth: Int = 0, imageHeight: Int = 0): DynamicRuntimeOutput {
        if (!accept(identity, timeNs)) return DynamicRuntimeOutput(ignored = true, fault = fault)
        return try {
            val values = graph.evaluate(timeNs, joints, imageWidth, imageHeight)
            process(timeNs, values, { a -> a.requiredJoints.all { joints[it]?.point() != null } }, graph.diagnostics, axisSampleTimeNs)
        } catch (_: RuntimeBudgetException) { stop("RESOURCE_LIMIT") }
    }

    /** Test-only feature seam: does not claim to validate geometry or camera adaptation. */
    internal fun onFeatures(identity: DynamicIdentity, timeNs: Long, values: Map<String, FeatureValue>, evidence: Boolean): DynamicRuntimeOutput {
        if (!accept(identity, timeNs)) return DynamicRuntimeOutput(ignored = true, fault = fault)
        return process(timeNs, values, { evidence }, emptyList())
    }
    private fun accept(id: DynamicIdentity, time: Long): Boolean = fault == null && identity == id && time >= 0 &&
        (frameTime == null || time > frameTime!!) && (tickTime == null || time >= tickTime!!)

    private fun maintain(a: ActionState, time: Long, valid: Boolean, tick: Boolean): Boolean {
        val last = a.evidence
        val longGap = last != null && time - last > a.definition.maxEvidenceGapMs * NS_PER_MS
        if (longGap && !a.gapReset) {
            maintenanceDiagnostics += "EVIDENCE_GAP_RESET:${a.definition.id}"
            a.enter(a.definition.initialState, null); a.gapReset = true
            if (valid) { a.evidence = time; a.gapReset = false }
            return true
        }
        if (valid && a.gapReset) {
            a.evidence = time; a.gapReset = false; a.enter(a.definition.initialState, null)
            return true
        }
        if (valid) a.evidence = time
        if (!valid && !tick) a.holds.clear()
        val s = a.definition.states.first { it.id == a.id }
        val entered = a.entered
        if (entered != null && s.timeoutMs != null && time - entered >= s.timeoutMs * NS_PER_MS) {
            a.enter(s.onTimeout!!, time); return true
        }
        return tick || !valid
    }

    private fun process(time: Long, values: Map<String, FeatureValue>, observed: (ActionDefinition) -> Boolean,
                        diagnostics: List<String>, axisSampleTimeNs: Long? = time): DynamicRuntimeOutput {
        lastFeatures = values.toMap(); maintenanceDiagnostics.clear()
        val gap = frameTime?.let { time - it > 100 * NS_PER_MS } ?: false
        frameTime = time
        val candidates = mutableListOf<ActionCandidate>()
        actions.forEach { a ->
            if (gap) a.holds.clear()
            if (maintain(a, time, observed(a.definition), false)) return@forEach
            if (a.entered == null) a.entered = time
            val s = a.definition.states.first { it.id == a.id }
            s.transitions.forEachIndexed { i, t ->
                if (t.condition.evaluate(values) == Truth.True) a.holds.getOrPut(i) { time } else a.holds.remove(i)
            }
            if (time - a.entered!! < s.minResidenceMs * NS_PER_MS) return@forEach
            val t = s.transitions.withIndex().firstOrNull { (i, t) -> a.holds[i]?.let { time - it >= t.holdMs * NS_PER_MS } == true }?.value
                ?: return@forEach
            if (t.emit == null) a.enter(t.to, time) else candidates += ActionCandidate(a.definition, t)
        }
        val winners = InputArbitrator.winners(candidates)
        val events = mutableListOf<DynamicActionEvent>()
        candidates.sortedBy { it.action.id }.forEach { c ->
            val state = actions.first { it.definition.id == c.action.id }
            if (c.action.id in winners) {
                if (sequence == Long.MAX_VALUE) return stop("SEQUENCE_EXHAUSTED")
                state.enter(c.transition.to, time)
                events += DynamicActionEvent(c.action.outputId, ++sequence, time)
            } else state.enter(c.action.conflictResetState!!, time)
        }
        axes.forEach { a ->
            val n = (values[a.feature] as? FeatureValue.Scalar)?.value?.takeIf { it.isFinite() }
            if (n != null && n !in -1.0..1.0) return stop("AXIS_INVARIANT")
            val old = axisValues.getValue(a.id)
            val sample = axisSampleTimeNs?.takeIf { it in 0..time && it >= (old.lastValidSampleNs ?: 0) }
            val fresh = n != null && sample != null && time - sample < a.staleAfterMs * NS_PER_MS
            axisValues[a.id] = DynamicAxisValue(a.id, fresh, if (fresh) n else 0.0,
                if (n != null && sample != null) sample else old.lastValidSampleNs)
        }
        return DynamicRuntimeOutput(events, currentAxes(), diagnostics + maintenanceDiagnostics)
    }

    /** Tick and sample timestamps share the same monotonic clock; no synthetic observations. */
    fun tick(timeNs: Long): DynamicRuntimeOutput {
        if (identity == null || fault != null || timeNs < 0 || timeNs < (frameTime ?: 0) || timeNs <= (tickTime ?: -1))
            return DynamicRuntimeOutput(ignored = true, fault = fault)
        tickTime = timeNs
        maintenanceDiagnostics.clear()
        actions.forEach { maintain(it, timeNs, false, true) }
        val expired = mutableListOf<DynamicAxisValue>()
        axes.forEach { a ->
            val v = axisValues.getValue(a.id)
            if (v.available && v.lastValidSampleNs != null && timeNs - v.lastValidSampleNs >= a.staleAfterMs * NS_PER_MS) {
                val invalid = v.copy(available = false, value = 0.0)
                axisValues[a.id] = invalid; expired += invalid
            }
        }
        return DynamicRuntimeOutput(axes = expired, diagnostics = maintenanceDiagnostics.toList())
    }
    internal fun stop(code: String): DynamicRuntimeOutput {
        fault = code; actions.forEach { it.holds.clear() }; graph.reset()
        lastFeatures = emptyMap()
        axes.forEach { a -> axisValues[a.id] = axisValues.getValue(a.id).copy(available = false, value = 0.0) }
        return DynamicRuntimeOutput(axes = currentAxes(), fault = code)
    }
}
