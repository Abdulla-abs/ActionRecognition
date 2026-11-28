package com.wpsky.action.presets

enum class RecognitionDiagKind {
    /** Geometric/evidence candidate first observed. */
    CandidateObserved,

    /** Hold duration satisfied; action phase became Active. */
    EnterActive,

    /** Action edge emitted (ActionCompleted). */
    ActionConfirmed,

    /** Exit criteria met; returned toward Unknown / Cooldown re-arm. */
    ExitObserved,

    /** Evidence present but min hold duration not yet satisfied. */
    SuppressedHold,

    /** Completion geometry seen while in Cooldown / duplicate window. */
    SuppressedCooldown,

    /**
     * Recognition advanced neither because the primary was not Observed
     * (Degraded / Stale / Lost / Candidate) nor because required confidence/evidence
     * was absent. Edge-triggered only — not per-frame.
     */
    SuppressedConfidenceOrState,
}

enum class ActionPhase {
    Unknown,
    Candidate,
    Active,
    Cooldown,
}
