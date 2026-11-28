package com.wpsky.action

enum class ActionOutputKind { Event, Axis1d }

data class ActionOutputDescription(
    val id: String,
    val kind: ActionOutputKind,
    val actionId: String? = null,
    val staleAfterMs: Int? = null,
)

data class ActionSceneDescription(val id: String, val outputs: List<ActionOutputDescription>)
