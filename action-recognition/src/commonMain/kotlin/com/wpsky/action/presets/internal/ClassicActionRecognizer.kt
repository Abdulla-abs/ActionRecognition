package com.wpsky.action.presets.internal

import com.wpsky.action.presets.*

/**
 * Deterministic action recognizer for the approved B5 replay set:
 * [ActionKind.Squat], [ActionKind.Jump], [ActionKind.JumpingJack], [ActionKind.Wave].
 *
 * Explicit lifecycle per action, per stable track identity:
 * Unknown → Candidate → Active → Completed|Cancelled → Cooldown → Unknown
 *
 * Timing uses [PoseFeatures] frame [monoTimeNs] only (no wall clock). Stale frames must not
 * advance state — callers skip [onFeatures] when the selector marks the frame stale.
 *
 * Temporal recognition state is isolated by [trackId]. Track loss / replacement / sourceEpoch
 * change cannot inherit prior gesture, hold, or cooldown state.
 */
internal class ClassicActionRecognizer(
    private val enabledActions: Set<ActionKind>,
    private val config: ActionRecognizerConfig = ActionRecognizerConfig(),
    private val diagListener: RecognitionDiagListener? = null,
) {
    private val players = linkedMapOf<String, PlayerRecognitionState>()
    private var sessionEpoch: Long = Long.MIN_VALUE
    private var sourceEpoch: String? = null

    fun reset(sessionEpoch: Long, sourceEpoch: String) {
        this.sessionEpoch = sessionEpoch
        this.sourceEpoch = sourceEpoch
        players.clear()
    }

    /** Clears temporal state for one lost track. Other tracks are untouched. */
    fun onTrackLost(trackId: String) {
        players.remove(trackId)
    }

    /** Clears all track recognition state (e.g. when no primary remains). */
    fun onAllTracksLost() {
        players.clear()
    }

    /**
     * Probe current phase for deterministic acceptance tests.
     * Returns null when the track or action is not present.
     */
    fun phaseOf(trackId: String, action: ActionKind): ActionPhase? =
        players[trackId]?.machines?.get(action)?.phase

    /**
     * @param monoTimeNs monotonic time from the detection frame
     * @return zero or one [RecognitionEvent.ActionCompleted] (duplicate-suppressed)
     *
     * Foreign-generation input is side-effect-free. Generation replacement requires [reset].
     */
    fun onFeatures(
        trackId: String,
        playerSlot: Int?,
        features: PoseFeatures,
        monoTimeNs: Long,
        sessionEpoch: Long,
        sourceEpoch: String,
    ): List<RecognitionEvent> {
        when {
            this.sourceEpoch == null -> {
                // Bootstrap only when unset; never adopt a foreign generation over an
                // already-accepted baseline (that requires [reset]).
                this.sessionEpoch = sessionEpoch
                this.sourceEpoch = sourceEpoch
            }
            this.sourceEpoch != sourceEpoch || this.sessionEpoch != sessionEpoch -> {
                return emptyList()
            }
        }
        val player = players.getOrPut(trackId) {
            PlayerRecognitionState(enabledActions, config)
        }
        val events = mutableListOf<RecognitionEvent>()
        for (machine in player.machines.values) {
            when (
                val outcome = machine.step(
                    features = features,
                    monoTimeNs = monoTimeNs,
                    trackId = trackId,
                    playerSlot = playerSlot,
                    diag = diagListener,
                )
            ) {
                is MachineOutcome.Completed -> {
                    val event = player.maybeEmitCompleted(
                        trackId = trackId,
                        playerSlot = playerSlot,
                        action = machine.action,
                        monoTimeNs = monoTimeNs,
                        sessionEpoch = sessionEpoch,
                        config = config,
                        diag = diagListener,
                    )
                    if (event != null) {
                        events += event
                    }
                }
                MachineOutcome.None -> Unit
            }
        }
        return events
    }
}

private class PlayerRecognitionState(
    enabledActions: Set<ActionKind>,
    config: ActionRecognizerConfig,
) {
    val machines = linkedMapOf<ActionKind, ActionMachine>()
    private var eventSeq: Long = 1L
    private var lastCompletedAction: ActionKind? = null
    private var lastCompletedAtNs: Long = Long.MIN_VALUE
    private var lastCompletedEventKey: String? = null

    init {
        for (action in enabledActions) {
            if (action == ActionKind.None) continue
            machines[action] = ActionMachine(action, config.ruleFor(action), config.ruleRevision)
        }
    }

    fun maybeEmitCompleted(
        trackId: String,
        playerSlot: Int?,
        action: ActionKind,
        monoTimeNs: Long,
        sessionEpoch: Long,
        config: ActionRecognizerConfig,
        diag: RecognitionDiagListener?,
    ): RecognitionEvent.ActionCompleted? {
        val key = "$trackId:$action:$sessionEpoch"
        if (lastCompletedEventKey == key &&
            lastCompletedAtNs != Long.MIN_VALUE &&
            monoTimeNs - lastCompletedAtNs < config.duplicateSuppressionNs
        ) {
            diag?.onDiag(
                RecognitionDiagSample(
                    monoTimeNs = monoTimeNs,
                    trackId = trackId,
                    playerSlot = playerSlot,
                    action = action,
                    kind = RecognitionDiagKind.SuppressedCooldown,
                    fromPhase = ActionPhase.Cooldown,
                    toPhase = ActionPhase.Cooldown,
                ),
            )
            return null
        }
        lastCompletedAction = action
        lastCompletedAtNs = monoTimeNs
        lastCompletedEventKey = key
        val id = "action-$eventSeq"
        eventSeq += 1
        diag?.onDiag(
            RecognitionDiagSample(
                monoTimeNs = monoTimeNs,
                trackId = trackId,
                playerSlot = playerSlot,
                action = action,
                kind = RecognitionDiagKind.ActionConfirmed,
                fromPhase = ActionPhase.Active,
                toPhase = ActionPhase.Cooldown,
            ),
        )
        return RecognitionEvent.ActionCompleted(
            eventId = id,
            sessionEpoch = sessionEpoch,
            trackId = trackId,
            playerSlot = playerSlot,
            action = action,
            ruleRevision = config.ruleRevision,
        )
    }
}


private sealed interface MachineOutcome {
    data object None : MachineOutcome
    data object Completed : MachineOutcome
}

private class ActionMachine(
    val action: ActionKind,
    private val rule: ActionRule,
    private val ruleRevision: Int,
) {
    var phase: ActionPhase = ActionPhase.Unknown
        private set
    private var phaseSinceNs: Long = 0L
    private var baselineHipY: Float? = null
    private var deepestHipY: Float? = null
    private var peakHipY: Float? = null
    private var baselineLeftAnkleY: Float? = null
    private var baselineRightAnkleY: Float? = null
    private var baselineTorsoScale: Float? = null
    private var lastJumpEvidenceNs: Long = Long.MIN_VALUE
    private var sawDeep: Boolean = false
    private var sawOpen: Boolean = false
    private var criticalSinceNs: Long = Long.MIN_VALUE
    private var waveDir: Int = 0
    private var waveChanges: Int = 0
    private var waveLastX: Float? = null
    private var waveSide: WaveSide = WaveSide.Either
    private var holdSuppressEmitted: Boolean = false
    private var cooldownSuppressEmitted: Boolean = false

    fun step(
        features: PoseFeatures,
        monoTimeNs: Long,
        trackId: String,
        playerSlot: Int?,
        diag: RecognitionDiagListener?,
    ): MachineOutcome {
        when (phase) {
            ActionPhase.Cooldown -> {
                if (meetsCompletionGeometry(features)) {
                    if (!cooldownSuppressEmitted) {
                        cooldownSuppressEmitted = true
                        emitDiag(
                            diag, trackId, playerSlot, monoTimeNs,
                            RecognitionDiagKind.SuppressedCooldown,
                            ActionPhase.Cooldown, ActionPhase.Cooldown,
                        )
                    }
                }
                if (monoTimeNs - phaseSinceNs >= rule.cooldownNs) {
                    transition(
                        ActionPhase.Unknown, monoTimeNs, trackId, playerSlot, diag,
                        RecognitionDiagKind.ExitObserved,
                    )
                    clearEvidence()
                }
                return MachineOutcome.None
            }
            ActionPhase.Unknown -> {
                if (enterCandidate(features)) {
                    transition(
                        ActionPhase.Candidate, monoTimeNs, trackId, playerSlot, diag,
                        RecognitionDiagKind.CandidateObserved,
                    )
                    onEnterCandidate(features)
                }
                return MachineOutcome.None
            }
            ActionPhase.Candidate -> {
                if (!holdCandidate(features)) {
                    transition(
                        ActionPhase.Unknown, monoTimeNs, trackId, playerSlot, diag,
                        RecognitionDiagKind.ExitObserved,
                    )
                    clearEvidence()
                    return MachineOutcome.None
                }
                if (monoTimeNs - phaseSinceNs >= rule.minEvidenceNs) {
                    transition(
                        ActionPhase.Active, monoTimeNs, trackId, playerSlot, diag,
                        RecognitionDiagKind.EnterActive,
                    )
                } else if (!holdSuppressEmitted) {
                    holdSuppressEmitted = true
                    emitDiag(
                        diag, trackId, playerSlot, monoTimeNs,
                        RecognitionDiagKind.SuppressedHold,
                        ActionPhase.Candidate, ActionPhase.Candidate,
                    )
                }
                return MachineOutcome.None
            }
            ActionPhase.Active -> {
                if (monoTimeNs - phaseSinceNs > rule.timeoutNs) {
                    transition(
                        ActionPhase.Unknown, monoTimeNs, trackId, playerSlot, diag,
                        RecognitionDiagKind.ExitObserved,
                    )
                    clearEvidence()
                    return MachineOutcome.None
                }
                return when (val progress = advanceActive(features, monoTimeNs)) {
                    ActiveProgress.Completed -> {
                        phase = ActionPhase.Cooldown
                        phaseSinceNs = monoTimeNs
                        cooldownSuppressEmitted = false
                        clearEvidence()
                        MachineOutcome.Completed
                    }
                    ActiveProgress.Cancelled -> {
                        transition(
                            ActionPhase.Unknown, monoTimeNs, trackId, playerSlot, diag,
                            RecognitionDiagKind.ExitObserved,
                        )
                        clearEvidence()
                        MachineOutcome.None
                    }
                    ActiveProgress.Continue -> MachineOutcome.None
                }
            }
        }
    }

    private fun transition(
        next: ActionPhase,
        monoTimeNs: Long,
        trackId: String,
        playerSlot: Int?,
        diag: RecognitionDiagListener?,
        kind: RecognitionDiagKind,
    ) {
        val from = phase
        phase = next
        phaseSinceNs = monoTimeNs
        if (next == ActionPhase.Candidate) holdSuppressEmitted = false
        if (next == ActionPhase.Cooldown) cooldownSuppressEmitted = false
        emitDiag(diag, trackId, playerSlot, monoTimeNs, kind, from, next)
    }

    private fun emitDiag(
        diag: RecognitionDiagListener?,
        trackId: String,
        playerSlot: Int?,
        monoTimeNs: Long,
        kind: RecognitionDiagKind,
        from: ActionPhase?,
        to: ActionPhase?,
    ) {
        diag?.onDiag(
            RecognitionDiagSample(
                monoTimeNs = monoTimeNs,
                trackId = trackId,
                playerSlot = playerSlot,
                action = action,
                kind = kind,
                fromPhase = from,
                toPhase = to,
            ),
        )
    }

    private fun enterCandidate(features: PoseFeatures): Boolean = when (action) {
        ActionKind.Squat -> features.hasLowerBodyObserved && features.hasTorsoObserved
        ActionKind.Jump -> features.hasTorsoObserved && features.hipCenterY != null &&
            (ruleRevision < 3 ||
                (features.leftAnkleY != null && features.rightAnkleY != null))
        ActionKind.JumpingJack ->
            features.hasBothWristsObserved &&
                features.hasBothAnklesObserved &&
                features.hasTorsoObserved &&
                features.shoulderWidth != null
        ActionKind.Wave ->
            (features.leftWristElevationNorm != null || features.rightWristElevationNorm != null) &&
                features.hasTorsoObserved
        ActionKind.None -> false
    }

    /**
     * Exit hysteresis: once Candidate, tolerate brief missing secondary evidence so
     * near-threshold joint confidence jitter does not flap Candidate ↔ Unknown.
     */
    private fun holdCandidate(features: PoseFeatures): Boolean = when (action) {
        ActionKind.Squat -> features.hasTorsoObserved
        ActionKind.Jump -> features.hasTorsoObserved
        ActionKind.JumpingJack -> features.hasTorsoObserved && features.shoulderWidth != null
        ActionKind.Wave -> features.hasTorsoObserved
        ActionKind.None -> false
    }

    private fun onEnterCandidate(features: PoseFeatures) {
        baselineHipY = features.hipCenterY
        baselineLeftAnkleY = features.leftAnkleY
        baselineRightAnkleY = features.rightAnkleY
        baselineTorsoScale = features.bodyScale
        lastJumpEvidenceNs = Long.MIN_VALUE
        deepestHipY = features.hipCenterY
        peakHipY = features.hipCenterY
        sawDeep = false
        sawOpen = false
        criticalSinceNs = Long.MIN_VALUE
        waveDir = 0
        waveChanges = 0
        waveLastX = null
        waveSide = when {
            (features.leftWristElevationNorm ?: Float.NEGATIVE_INFINITY) >=
                (features.rightWristElevationNorm ?: Float.NEGATIVE_INFINITY) -> WaveSide.Left
            else -> WaveSide.Right
        }
    }

    private fun advanceActive(features: PoseFeatures, monoTimeNs: Long): ActiveProgress {
        return when (action) {
            ActionKind.Squat -> advanceSquat(features, monoTimeNs)
            ActionKind.Jump -> if (ruleRevision >= 3) {
                advanceJumpV3(features, monoTimeNs)
            } else {
                advanceJump(features, monoTimeNs)
            }
            ActionKind.JumpingJack -> advanceJumpingJack(features, monoTimeNs)
            ActionKind.Wave -> advanceWave(features, monoTimeNs)
            ActionKind.None -> ActiveProgress.Cancelled
        }
    }

    private fun meetsCompletionGeometry(features: PoseFeatures): Boolean = when (action) {
        ActionKind.Squat -> {
            val rule = rule as SquatRule
            val knee = features.meanKneeAngleDeg ?: return false
            val hipY = features.hipCenterY ?: return false
            val scale = features.bodyScale ?: return false
            val baseline = baselineHipY ?: hipY
            knee >= rule.standingKneeDeg &&
                (hipY - baseline) / scale <= rule.hipDropNorm * 0.5f
        }
        else -> false
    }

    private fun advanceSquat(features: PoseFeatures, monoTimeNs: Long): ActiveProgress {
        val rule = rule as SquatRule
        if (!features.hasLowerBodyObserved || !features.hasTorsoObserved) {
            return ActiveProgress.Continue
        }
        val knee = features.meanKneeAngleDeg ?: return ActiveProgress.Continue
        val hipY = features.hipCenterY ?: return ActiveProgress.Continue
        val scale = features.bodyScale ?: return ActiveProgress.Continue
        val baseline = baselineHipY ?: hipY.also { baselineHipY = it }
        deepestHipY = maxOf(deepestHipY ?: hipY, hipY)
        val drop = ((deepestHipY ?: hipY) - baseline) / scale

        val enterDeep = knee <= rule.deepKneeDeg && drop >= rule.hipDropNorm
        val stayDeep = knee <= rule.deepKneeExitDeg && drop >= rule.hipDropExitNorm
        if (enterDeep || (criticalSinceNs != Long.MIN_VALUE && stayDeep)) {
            if (criticalSinceNs == Long.MIN_VALUE) criticalSinceNs = monoTimeNs
            if (monoTimeNs - criticalSinceNs >= rule.minCriticalHoldNs) {
                sawDeep = true
            }
        } else if (!stayDeep) {
            criticalSinceNs = Long.MIN_VALUE
        }

        if (sawDeep &&
            knee >= rule.standingKneeDeg &&
            (hipY - baseline) / scale <= rule.hipDropNorm * 0.5f
        ) {
            return ActiveProgress.Completed
        }
        return ActiveProgress.Continue
    }

    private fun advanceJump(features: PoseFeatures, monoTimeNs: Long): ActiveProgress {
        val rule = rule as JumpRule
        val hipY = features.hipCenterY ?: return ActiveProgress.Continue
        val scale = features.bodyScale ?: return ActiveProgress.Continue
        val baseline = baselineHipY ?: hipY.also { baselineHipY = it }
        peakHipY = minOf(peakHipY ?: hipY, hipY) // upward = smaller y
        val rise = (baseline - (peakHipY ?: hipY)) / scale

        val enterPeak = rise >= rule.takeoffRiseNorm
        val stayPeak = rise >= rule.takeoffRiseExitNorm
        if (enterPeak || (criticalSinceNs != Long.MIN_VALUE && stayPeak)) {
            if (criticalSinceNs == Long.MIN_VALUE) criticalSinceNs = monoTimeNs
            if (monoTimeNs - criticalSinceNs >= rule.minCriticalHoldNs) {
                sawDeep = true // reuse as "sawPeak"
            }
        } else if (!stayPeak) {
            criticalSinceNs = Long.MIN_VALUE
        }

        if (sawDeep) {
            val landed = kotlin.math.abs(hipY - baseline) / scale <= rule.landToleranceNorm
            if (landed && hipY > (peakHipY ?: hipY) + scale * 0.04f) {
                return ActiveProgress.Completed
            }
        }
        return ActiveProgress.Continue
    }

    private fun advanceJumpV3(features: PoseFeatures, monoTimeNs: Long): ActiveProgress {
        val rule = rule as JumpRule
        val hipY = features.hipCenterY
        val leftAnkleY = features.leftAnkleY
        val rightAnkleY = features.rightAnkleY
        val scale = features.bodyScale
        val baselineHip = baselineHipY
        val baselineLeft = baselineLeftAnkleY
        val baselineRight = baselineRightAnkleY
        val baselineScale = baselineTorsoScale

        // V6: brief missing ankles/hips hold within maxEvidenceGapNs instead of hard cancel.
        // V3–V5 cancelled on any missing required joint, which aborted near-complete landings.
        if (hipY == null || leftAnkleY == null || rightAnkleY == null || scale == null ||
            baselineHip == null || baselineLeft == null || baselineRight == null ||
            baselineScale == null
        ) {
            return if (ruleRevision >= 6 &&
                lastJumpEvidenceNs != Long.MIN_VALUE &&
                monoTimeNs >= lastJumpEvidenceNs &&
                monoTimeNs - lastJumpEvidenceNs <= rule.maxEvidenceGapNs
            ) {
                ActiveProgress.Continue
            } else {
                ActiveProgress.Cancelled
            }
        }

        if (scale < baselineScale * rule.minTorsoScaleRatio ||
            (ruleRevision >= 4 && scale > baselineScale * rule.maxTorsoScaleRatio) ||
            (lastJumpEvidenceNs != Long.MIN_VALUE &&
                (monoTimeNs <= lastJumpEvidenceNs ||
                    monoTimeNs - lastJumpEvidenceNs > rule.maxEvidenceGapNs))
        ) {
            return ActiveProgress.Cancelled
        }
        lastJumpEvidenceNs = monoTimeNs

        peakHipY = minOf(peakHipY ?: hipY, hipY)
        val hipRise = (baselineHip - hipY) / baselineScale
        val leftRise = (baselineLeft - leftAnkleY) / baselineScale
        val rightRise = (baselineRight - rightAnkleY) / baselineScale
        val enterPeak = hipRise >= rule.takeoffRiseNorm &&
            leftRise >= rule.minAnkleRiseNorm && rightRise >= rule.minAnkleRiseNorm
        val stayPeak = hipRise >= rule.takeoffRiseExitNorm &&
            leftRise >= rule.minAnkleRiseNorm * 0.5f &&
            rightRise >= rule.minAnkleRiseNorm * 0.5f
        if (enterPeak || (criticalSinceNs != Long.MIN_VALUE && stayPeak)) {
            if (criticalSinceNs == Long.MIN_VALUE) {
                criticalSinceNs = monoTimeNs
                // V7: baseline-chase standing can burn most of Active timeoutNs before takeoff.
                // Restart the Active deadline at first takeoff lock so landing gets a full window.
                if (ruleRevision >= 7) {
                    phaseSinceNs = monoTimeNs
                }
            }
            if (monoTimeNs - criticalSinceNs >= rule.minCriticalHoldNs) sawDeep = true
        } else if (!stayPeak) {
            criticalSinceNs = Long.MIN_VALUE
        }

        // Follow slow changes in camera position while the person is grounded. A baseline
        // frozen at Candidate entry makes later jumps invisible after walking toward/away
        // from the camera. Once takeoff begins, keep the baseline fixed through landing.
        if (ruleRevision >= 4 && criticalSinceNs == Long.MIN_VALUE && !sawDeep) {
            baselineHipY = hipY
            baselineLeftAnkleY = leftAnkleY
            baselineRightAnkleY = rightAnkleY
            baselineTorsoScale = scale
            peakHipY = hipY
        }

        if (sawDeep) {
            val hipsLanded = if (ruleRevision >= 4) {
                hipY >= baselineHip - baselineScale * rule.landToleranceNorm
            } else {
                kotlin.math.abs(hipY - baselineHip) / baselineScale <= rule.landToleranceNorm
            }
            val feetLanded = when {
                // V6: one recovered ankle is enough; MediaPipe often drops one foot on landing.
                ruleRevision >= 6 ->
                    leftAnkleY >= baselineLeft - baselineScale * rule.landToleranceNorm ||
                        rightAnkleY >= baselineRight - baselineScale * rule.landToleranceNorm
                ruleRevision >= 4 ->
                    leftAnkleY >= baselineLeft - baselineScale * rule.landToleranceNorm &&
                        rightAnkleY >= baselineRight - baselineScale * rule.landToleranceNorm
                else ->
                    kotlin.math.abs(leftAnkleY - baselineLeft) / baselineScale <=
                        rule.landToleranceNorm &&
                        kotlin.math.abs(rightAnkleY - baselineRight) / baselineScale <=
                            rule.landToleranceNorm
            }
            if (hipsLanded && feetLanded &&
                hipY > (peakHipY ?: hipY) + baselineScale * 0.04f
            ) {
                return ActiveProgress.Completed
            }
        }
        return ActiveProgress.Continue
    }

    private fun advanceJumpingJack(features: PoseFeatures, monoTimeNs: Long): ActiveProgress {
        val rule = rule as JumpingJackRule
        val shoulderW = features.shoulderWidth ?: return ActiveProgress.Continue
        val ankleSpread = features.ankleSpread ?: return ActiveProgress.Continue
        val leftElev = features.leftWristElevationNorm ?: return ActiveProgress.Continue
        val rightElev = features.rightWristElevationNorm ?: return ActiveProgress.Continue

        val enterOpen =
            leftElev >= rule.openArmElevationNorm &&
                rightElev >= rule.openArmElevationNorm &&
                ankleSpread >= shoulderW * rule.openAnkleSpreadRatio
        val stayOpen =
            leftElev >= rule.openArmElevationExitNorm &&
                rightElev >= rule.openArmElevationExitNorm &&
                ankleSpread >= shoulderW * rule.openAnkleSpreadExitRatio
        if (enterOpen || (criticalSinceNs != Long.MIN_VALUE && stayOpen)) {
            if (criticalSinceNs == Long.MIN_VALUE) criticalSinceNs = monoTimeNs
            if (monoTimeNs - criticalSinceNs >= rule.minCriticalHoldNs) {
                sawOpen = true
            }
        } else if (!stayOpen) {
            criticalSinceNs = Long.MIN_VALUE
        }

        if (sawOpen) {
            val closeArms = leftElev <= rule.closeArmElevationNorm &&
                rightElev <= rule.closeArmElevationNorm
            val closeLegs = ankleSpread <= shoulderW * rule.closeAnkleSpreadRatio
            if (closeArms && closeLegs) {
                return ActiveProgress.Completed
            }
        }
        return ActiveProgress.Continue
    }

    private fun advanceWave(features: PoseFeatures, monoTimeNs: Long): ActiveProgress {
        val rule = rule as WaveRule
        val leftElev = features.leftWristElevationNorm
        val rightElev = features.rightWristElevationNorm
        val leftX = features.leftWristRelXNorm
        val rightX = features.rightWristRelXNorm

        val useLeft = when {
            leftElev != null && rightElev != null -> leftElev >= rightElev
            leftElev != null -> true
            rightElev != null -> false
            else -> return ActiveProgress.Continue
        }
        waveSide = if (useLeft) WaveSide.Left else WaveSide.Right
        val elev = if (useLeft) leftElev else rightElev
        val relX = if (useLeft) leftX else rightX
        if (elev == null || relX == null) return ActiveProgress.Continue

        val elevated = elev >= rule.minElevationNorm
        val stayElevated = elev >= rule.minElevationExitNorm
        if (!elevated && !(criticalSinceNs != Long.MIN_VALUE && stayElevated)) {
            criticalSinceNs = Long.MIN_VALUE
            return ActiveProgress.Continue
        }
        if (criticalSinceNs == Long.MIN_VALUE) criticalSinceNs = monoTimeNs
        if (monoTimeNs - criticalSinceNs < rule.minCriticalHoldNs) {
            waveLastX = relX
            return ActiveProgress.Continue
        }

        val last = waveLastX
        if (last != null) {
            val delta = relX - last
            val dir = when {
                delta > rule.minAmplitudeNorm * 0.35f -> 1
                delta < -rule.minAmplitudeNorm * 0.35f -> -1
                else -> 0
            }
            if (dir != 0 && waveDir != 0 && dir != waveDir) {
                waveChanges += 1
            }
            if (dir != 0) waveDir = dir
        }
        waveLastX = relX
        if (waveChanges >= rule.requiredDirectionChanges) {
            return ActiveProgress.Completed
        }
        return ActiveProgress.Continue
    }

    private fun clearEvidence() {
        baselineHipY = null
        baselineLeftAnkleY = null
        baselineRightAnkleY = null
        baselineTorsoScale = null
        lastJumpEvidenceNs = Long.MIN_VALUE
        deepestHipY = null
        peakHipY = null
        sawDeep = false
        sawOpen = false
        criticalSinceNs = Long.MIN_VALUE
        waveDir = 0
        waveChanges = 0
        waveLastX = null
        waveSide = WaveSide.Either
        holdSuppressEmitted = false
    }

    private enum class ActiveProgress {
        Continue,
        Completed,
        Cancelled,
    }

    private enum class WaveSide {
        Left,
        Right,
        Either,
    }
}
