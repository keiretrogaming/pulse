package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The expectation table is the Android analog of Desktop's `TelemetryExpectation` — it keeps a rule
 * SILENT on a device where the condition it watches is absent by design (a single-panel device has no
 * Screen-2; a device with the QA combo off can't wedge it; a device with no custom-fan node can't fan-
 * oscillate). Only a NON-silenced rule is ever allowed to arm, so these predicates are what stop a
 * "clean subsystem" from reading as a false anomaly on the wrong hardware.
 */
class DiagnosticsExpectationTest {

    private val dual = DiagDeviceContext(dualPanel = true, comboEnabled = true, customFanCapable = true)
    private val single = DiagDeviceContext(dualPanel = false, comboEnabled = false, customFanCapable = false)

    @Test
    fun refreshScreen2SilencedOnSinglePanelDevice() {
        assertTrue(DiagnosticsExpectation.isSilenced("refresh-screen2", single))
    }

    @Test
    fun refreshScreen2ArmedOnDualPanelDevice() {
        assertFalse(DiagnosticsExpectation.isSilenced("refresh-screen2", dual))
    }

    @Test
    fun comboWedgeSilencedWhenComboDisabled() {
        assertTrue(DiagnosticsExpectation.isSilenced("combo-wedge", single))
        assertFalse(DiagnosticsExpectation.isSilenced("combo-wedge", dual))
    }

    @Test
    fun fanOscillationSilencedWhenNoCustomFan() {
        assertTrue(DiagnosticsExpectation.isSilenced("fan-oscillation", single))
        assertFalse(DiagnosticsExpectation.isSilenced("fan-oscillation", dual))
    }

    @Test
    fun universalRuleIsNeverSilencedOnAnyDevice() {
        assertFalse(DiagnosticsExpectation.isSilenced("thermal-storm", single))
        assertFalse(DiagnosticsExpectation.isSilenced("thermal-storm", dual))
        assertFalse(DiagnosticsExpectation.isSilenced("stranded-park", single))
        assertFalse(DiagnosticsExpectation.isSilenced("store-corrupt", single))
        assertFalse(DiagnosticsExpectation.isSilenced("autotdp-oscillation", single))
    }

    @Test
    fun unknownRuleDefaultsToArmed() {
        // A rule with no expectation entry must default to armed (fail-loud), never silently silenced.
        assertFalse(DiagnosticsExpectation.isSilenced("some-future-rule", single))
    }
}
