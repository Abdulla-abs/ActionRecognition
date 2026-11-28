package com.wpsky.action.internal

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

@Serializable
internal data class ActionBundleDefinition(
    val format: String, val schemaVersion: Int, val runtimeAbi: Int, val featureAbi: Int,
    val requiredCapabilities: List<String>, val features: List<FeatureDefinition>,
    val actions: List<ActionDefinition>, val axes: List<AxisDefinition>, val scenes: List<SceneDefinition>,
)

/** Operator-specific fields are checked before decoding; absent operands are never defaults. */
@Serializable
internal data class FeatureDefinition(
    val id: String, val op: String, val joint: String? = null,
    val a: String? = null, val b: String? = null, val vertex: String? = null,
    val point: String? = null, val origin: String? = null, val axis: String? = null,
    val scale: String? = null, val input: String? = null, val windowMs: Int? = null,
    val value: Double? = null, val unit: String = "dimensionless",
    val min: Double? = null, val max: Double? = null, val threshold: Double? = null,
) {
    internal fun references() = listOfNotNull(a, b, vertex, point, origin, scale, input)
}
@Serializable
internal data class ActionDefinition(
    val id: String, val outputId: String, val initialState: String, val maxEvidenceGapMs: Int,
    val requiredJoints: List<String>, val states: List<StateDefinition>,
    val conflictGroup: String? = null, val priority: Int? = null, val conflictResetState: String? = null,
)
@Serializable
internal data class StateDefinition(
    val id: String, val phase: String, val transitions: List<TransitionDefinition>,
    val minResidenceMs: Int = 0, val timeoutMs: Int? = null, val onTimeout: String? = null,
)
@Serializable
internal data class TransitionDefinition(
    val to: String, @SerialName("when") val condition: ConditionDefinition,
    val holdMs: Int, val emit: String? = null,
)
@Serializable
internal data class ConditionDefinition(
    val feature: String? = null, val op: String? = null, val value: Double? = null,
    val min: Double? = null, val max: Double? = null,
    val all: List<ConditionDefinition>? = null, val any: List<ConditionDefinition>? = null,
    val not: ConditionDefinition? = null,
) {
    internal fun children() = all ?: any ?: listOfNotNull(not)
}
@Serializable
// Current example uses 200 ms as a device-validation candidate, not a universal default.
// Source: docs/dynamic-axis-freshness-review-20261114.md, reviewing 2026-10-23/25 device data.
// Preserve each downloaded axis's explicit 100..500 ms configuration; never overwrite it here.
internal data class AxisDefinition(val id: String, val feature: String, val staleAfterMs: Int)
@Serializable
internal data class SceneDefinition(val id: String, val actions: List<String>, val axes: List<String>)

internal data class RuleDiagnostic(val stage: Int, val code: String, val path: String, val warning: Boolean = false)
internal data class CompilationResult(val plan: ActionExecutionPlan?, val diagnostics: List<RuleDiagnostic>)

/** Only the compiler can create a plan. Its definition is decoded from owned bytes. */
internal class ActionExecutionPlan internal constructor(
    internal val definition: ActionBundleDefinition,
    internal val orderedFeatures: List<FeatureDefinition>,
    internal val jointDependencies: Map<String, Set<String>>,
) {
    val sceneIds: List<String> get() = definition.scenes.map { it.id }

    fun sceneInputIds(sceneId: String): Set<String> {
        val scene = definition.scenes.singleOrNull { it.id == sceneId } ?: error("Unknown scene")
        return definition.actions.filter { it.id in scene.actions }.map { it.outputId }.toSet() + scene.axes
    }

    internal fun validateSelection(sceneId: String, enabledInputIds: Set<String>): SceneDefinition {
        val scene = definition.scenes.singleOrNull { it.id == sceneId } ?: error("Unknown scene")
        require(sceneInputIds(sceneId).containsAll(enabledInputIds))
        return scene
    }
}
internal const val NS_PER_MS = 1_000_000L
internal val TORSO_JOINTS = setOf("LeftShoulder", "RightShoulder", "LeftHip", "RightHip")
