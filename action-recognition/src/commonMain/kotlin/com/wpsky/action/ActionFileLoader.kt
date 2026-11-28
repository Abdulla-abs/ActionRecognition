package com.wpsky.action

import com.wpsky.action.internal.ActionBundleCompiler
import com.wpsky.action.internal.ActionExecutionPlan
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import com.wpsky.action.internal.StrictRuleJson
import com.wpsky.action.presets.*

/** Offline UTF-8 JSON loader. The caller owns assets, file IO and downloads. */
object ActionFileLoader {
    fun load(bytes: ByteArray, capabilities: Set<String> = setOf("pose-2d-v1", "fsm-v1", "axis1d-v1")): ActionFileResult {
        if (bytes.size <= 256 * 1024) {
            val document = try { StrictRuleJson(bytes.decodeToString(throwOnInvalidSequence = true)).read() } catch (_: Exception) { null }
            if (((document as? JsonObject)?.get("format") as? JsonPrimitive)?.contentOrNull == "action-recognition.presets") {
                return try {
                    val file = Json.decodeFromJsonElement<PresetActionFile>(document)
                    require(file.schemaVersion == 1 && file.runtimeAbi == 1 && file.algorithmVersion == 1)
                    require(file.sceneId.isNotBlank() && file.sceneId.length <= 64 && file.actions.size <= 4)
                    require(file.actions.map { it.action }.distinct().size == file.actions.size)
                    require(file.actions.map { it.outputId }.distinct().size == file.actions.size)
                    require(file.actions.all { it.action != ActionKind.None && it.outputId.isNotBlank() && it.outputId.length <= 64 })
                    require(file.featureMinConfidence.isFinite() && file.featureMinConfidence in 0f..1f)
                    validatePresetConfig(file.config)
                    if (!capabilities.containsAll(setOf("pose-2d-v1", "fsm-v1")))
                        return ActionFileResult.Invalid(listOf(ActionFileDiagnostic(6, "UNSUPPORTED_CAPABILITY", "requiredCapabilities", false)))
                    ActionFileResult.Loaded(LoadedActions(null, file), emptyList())
                } catch (_: IllegalArgumentException) {
                    ActionFileResult.Invalid(listOf(ActionFileDiagnostic(1, "INVALID_PRESET", "$", false)))
                }
            }
        }
        val compiled = ActionBundleCompiler(capabilities).compile(bytes)
        val diagnostics = compiled.diagnostics.map { ActionFileDiagnostic(it.stage, it.code, it.path, it.warning) }
        val plan = compiled.plan ?: return ActionFileResult.Invalid(diagnostics)
        return ActionFileResult.Loaded(LoadedActions(plan), diagnostics)
    }

    fun load(json: String): ActionFileResult = load(json.encodeToByteArray())
}

/** Validated immutable rules; each recognizer owns independent temporal state. */
class LoadedActions internal constructor(internal val dynamicPlan: ActionExecutionPlan?, internal val preset: PresetActionFile? = null) {
    internal val plan: ActionExecutionPlan get() = checkNotNull(dynamicPlan)
    private var retained: Set<String>? = null
    val sceneIds: List<String> get() = scenes.map { it.id }

    val outputs: List<ActionOutputDescription> get() = (preset?.actions?.map {
        ActionOutputDescription(it.outputId, ActionOutputKind.Event, it.action.name)
    } ?: (plan.definition.actions.map { ActionOutputDescription(it.outputId, ActionOutputKind.Event, it.id) } +
            plan.definition.axes.map { ActionOutputDescription(it.id, ActionOutputKind.Axis1d, staleAfterMs = it.staleAfterMs) }
        )).filter { retained == null || it.id in retained!! }

    val scenes: List<ActionSceneDescription> get() = preset?.let { listOf(ActionSceneDescription(it.sceneId, outputs)) } ?: plan.definition.scenes.map { scene ->
        val ids = plan.sceneInputIds(scene.id)
        ActionSceneDescription(scene.id, outputs.filter { it.id in ids })
    }

    fun inputIds(sceneId: String): Set<String> = scenes.single { it.id == sceneId }.outputs.map { it.id }.toSet()

    /** Immutable selection; never rewrites compiled instructions or chooses package versions. */
    fun selectOutputs(ids: Set<String>): LoadedActions {
        require(outputs.map { it.id }.containsAll(ids))
        return LoadedActions(dynamicPlan, preset).also { it.retained = ids.toSet() }
    }

    /** Canonical validated file document, not an executable plan or mutable AST. */
    fun toJson(): String = preset?.toJson() ?: Json.encodeToString(plan.definition)

    fun createRecognizer(
        subjectId: String,
        sceneId: String,
        enabledInputIds: Set<String> = inputIds(sceneId),
        diagnostics: ((ActionDiagnostic) -> Unit)? = null,
    ): ActionRecognizer = ActionRecognizer(this, subjectId, sceneId, enabledInputIds, diagnostics)
}
