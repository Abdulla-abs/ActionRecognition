package com.wpsky.action.presets.internal

import com.wpsky.action.presets.*

fun interface RecognitionDiagListener {
    fun onDiag(sample: RecognitionDiagSample)
}

data class RecognitionDiagSample(
    val monoTimeNs: Long,
    val trackId: String?,
    val playerSlot: Int?,
    val action: ActionKind?,
    val kind: RecognitionDiagKind,
    val fromPhase: ActionPhase? = null,
    val toPhase: ActionPhase? = null,
)
