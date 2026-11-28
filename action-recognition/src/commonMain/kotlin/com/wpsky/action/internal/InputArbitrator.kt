package com.wpsky.action.internal

internal data class ActionCandidate(val action: ActionDefinition, val transition: TransitionDefinition)

/** Stateless same-frame arbitration; phase labels and previous frames confer no group lock. */
internal object InputArbitrator {
    fun winners(candidates: List<ActionCandidate>): Set<String> {
        val winners = mutableSetOf<String>()
        val groups = mutableSetOf<String>()
        candidates.sortedWith(compareByDescending<ActionCandidate> { it.action.priority ?: 0 }.thenBy { it.action.id }).forEach {
            val group = it.action.conflictGroup
            if (group == null || groups.add(group)) winners += it.action.id
        }
        return winners
    }
}
