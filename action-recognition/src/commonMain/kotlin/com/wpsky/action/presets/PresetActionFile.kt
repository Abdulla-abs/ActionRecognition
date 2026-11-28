package com.wpsky.action.presets

import com.wpsky.action.*
import com.wpsky.action.presets.internal.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val presetJson = Json { encodeDefaults = true }

/** Versioned geometric algorithms, chosen and configured entirely by an action file. */
@Serializable
data class PresetActionFile(
    val format: String = "action-recognition.presets",
    val schemaVersion: Int = 1,
    val runtimeAbi: Int = 1,
    val algorithmVersion: Int = 1,
    val sceneId: String = "default",
    val actions: List<PresetActionDefinition>,
    val config: ActionRecognizerConfig = ActionRecognizerConfig(),
    val featureMinConfidence: Float = 0.3f,
    val allowMissingConfidence: Boolean = false,
) {
    fun toJson(): String = presetJson.encodeToString(this)
}

@Serializable
data class PresetActionDefinition(val action: ActionKind, val outputId: String = action.name)

data class ActionDiagnostic(val timestampNs: Long, val subjectId: String?, val action: ActionKind?,
    val kind: RecognitionDiagKind, val fromPhase: ActionPhase?, val toPhase: ActionPhase?)

/** Optional action measurements for diagnostics. Always takes bones, never model-specific data. */
fun measureSkeleton(frame: SkeletonFrame, minConfidence: Float = 0.3f,
                    allowMissingConfidence: Boolean = false): PoseFeatures =
    FeatureExtractor(minConfidence).extract(PersonPose(frame.subjectId, null, PoseAvailability.Observed,
        presetJoints(frame, allowMissingConfidence)))

internal fun presetJoints(frame: SkeletonFrame, allowMissingConfidence: Boolean): List<JointSample> =
    frame.joints.map { (joint, sample) ->
        val observed = sample.observed && sample.x.isFinite() && sample.y.isFinite() &&
            (sample.confidence?.let { it.isFinite() && it in 0.0..1.0 } ?: allowMissingConfidence)
        val normalized = frame.coordinateSpace == CoordinateSpace.NormalizedImage
        JointSample(joint,
            (sample.x * if (normalized) frame.imageWidth else 1).toFloat(),
            (sample.y * if (normalized) frame.imageHeight else 1).toFloat(),
            confidence = sample.confidence?.toFloat(),
            status = if (observed) LandmarkStatus.Observed else LandmarkStatus.Missing)
    }
