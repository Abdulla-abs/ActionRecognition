package com.wpsky.action

data class ActionEvent(
    val subjectId: String,
    val actionId: String,
    val outputId: String,
    val sequence: Long,
    val timestampNs: Long,
)

/** Optional continuous output declared by the action file, in [-1, 1]. */
data class ActionAxis(
    val inputId: String,
    val available: Boolean,
    val value: Double,
    val lastValidSampleNs: Long?,
)

enum class RecognitionStatus { Accepted, Ignored, Rejected, Stopped }

data class ActionResult(
    val status: RecognitionStatus,
    val events: List<ActionEvent> = emptyList(),
    val axes: List<ActionAxis> = emptyList(),
    val diagnostics: List<String> = emptyList(),
    val fault: String? = null,
)

data class ActionFileDiagnostic(
    val stage: Int,
    val code: String,
    val path: String,
    val warning: Boolean,
)

sealed interface ActionFileResult {
    data class Loaded(val actions: LoadedActions, val diagnostics: List<ActionFileDiagnostic>) : ActionFileResult
    data class Invalid(val diagnostics: List<ActionFileDiagnostic>) : ActionFileResult
}
