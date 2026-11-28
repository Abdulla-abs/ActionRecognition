package com.wpsky.action

import com.wpsky.action.presets.*
import kotlin.test.*

class PresetValidationTest {
    private val defaults = ActionRecognizerConfig()
    private fun load(config: ActionRecognizerConfig, action: ActionKind) = ActionFileLoader.load(
        PresetActionFile(actions = listOf(PresetActionDefinition(action)), config = config).toJson())

    @Test fun fileAndParameterApiRejectTheSameInvalidRelations() {
        val cases = listOf(
            ActionKind.Squat to defaults.copy(squat = SquatRule(deepKneeDeg = 140f, deepKneeExitDeg = 130f)),
            ActionKind.Squat to defaults.copy(squat = SquatRule(deepKneeExitDeg = 150f)),
            ActionKind.Squat to defaults.copy(squat = SquatRule(hipDropExitNorm = .12f)),
            ActionKind.Jump to defaults.copy(jump = JumpRule(takeoffRiseExitNorm = .1f)),
            ActionKind.Jump to defaults.copy(jump = JumpRule(minTorsoScaleRatio = 1.5f)),
            ActionKind.Jump to defaults.copy(jump = JumpRule(maxEvidenceGapNs = 1_800_000_000L)),
            ActionKind.JumpingJack to defaults.copy(jumpingJack = JumpingJackRule(closeArmElevationNorm = .25f)),
            ActionKind.JumpingJack to defaults.copy(jumpingJack = JumpingJackRule(openAnkleSpreadExitRatio = 1.35f)),
            ActionKind.Wave to defaults.copy(wave = WaveRule(minElevationExitNorm = .2f)),
            ActionKind.Wave to defaults.copy(wave = WaveRule(minCriticalHoldNs = 3_000_000_000L, timeoutNs = 1_000_000_000L)),
        ) + ActionKind.entries.filter { it != ActionKind.None }.map { kind ->
            val cfg = when (kind) {
                ActionKind.Squat -> defaults.copy(squat = SquatRule(minEvidenceNs = 2_500_000_000L))
                ActionKind.Jump -> defaults.copy(jump = JumpRule(minEvidenceNs = 1_800_000_000L))
                ActionKind.JumpingJack -> defaults.copy(jumpingJack = JumpingJackRule(minEvidenceNs = 2_500_000_000L))
                else -> defaults.copy(wave = WaveRule(minEvidenceNs = 2_500_000_000L))
            }
            kind to cfg
        }
        for ((kind, cfg) in cases) {
            assertFailsWith<IllegalArgumentException>(kind.name) { applyRuleParameters(cfg, kind, emptyMap()) }
            val rejected = assertIs<ActionFileResult.Invalid>(load(cfg, kind), kind.name)
            assertEquals("INVALID_PRESET", rejected.diagnostics.single().code)
        }
    }

    @Test fun bothEntryPointsRejectInvalidRangesInFinalConfig() {
        val cases = listOf(
            defaults.copy(squat = SquatRule(standingKneeDeg = 181f)),
            defaults.copy(wave = WaveRule(requiredDirectionChanges = 0)),
            defaults.copy(wave = WaveRule(requiredDirectionChanges = 9)),
            defaults.copy(jump = JumpRule(landToleranceNorm = 4.1f)),
            defaults.copy(squat = SquatRule(cooldownNs = -1)),
            defaults.copy(defaultTimeoutNs = defaults.defaultMinEvidenceNs),
        )
        for (cfg in cases) {
            assertIs<ActionFileResult.Invalid>(load(cfg, ActionKind.Squat))
            assertFailsWith<IllegalArgumentException> { applyRuleParameters(cfg, ActionKind.Squat, emptyMap()) }
        }
    }

    @Test fun validZeroDurationsAndHysteresisEdgesLoadWithoutChangingRules() {
        val cfg = defaults.copy(squat = SquatRule(minEvidenceNs = 0, minCriticalHoldNs = 0, cooldownNs = 0,
            deepKneeDeg = 0f, deepKneeExitDeg = 1f, standingKneeDeg = 180f, hipDropExitNorm = 0f))
        assertIs<ActionFileResult.Loaded>(load(cfg, ActionKind.Squat))
        assertEquals(cfg, applyRuleParameters(cfg, ActionKind.Squat, emptyMap()))
    }

    @Test fun validOverridesCanBeLoadedThroughTheFileInterface() {
        for (kind in ActionKind.entries.filter { it != ActionKind.None }) {
            val cfg = applyRuleParameters(defaults, kind, mapOf("minEvidenceMs" to 80.0, "minCriticalHoldMs" to 40.0))
            val loaded = assertIs<ActionFileResult.Loaded>(load(cfg, kind)).actions
            assertIs<ActionFileResult.Loaded>(ActionFileLoader.load(loaded.toJson()))
        }
    }
}
