package com.kei.pulse.model

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C4 (2026-11-14 audit): a single-panel device whose refresh setting had NEVER been set got PULSE's 120/120
 * write for every AutoTDP session and kept it forever — the snapshot captured `null` and the restore skipped
 * it. "Was unset" is now captured explicitly and restored as a delete.
 */
class RefreshUnsetRestoreTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test fun `a captured rate is what the chain and the restore see`() {
        assertEquals(120, PerAppRestoreState(refreshRateHz = 120).capturedRefreshOrUnset)
    }

    @Test fun `a never-set refresh setting is captured as the UNSET sentinel, not as nothing`() {
        val s = PerAppRestoreState(refreshWasUnset = true)
        assertEquals(RefreshRatePlan.UNSET_HZ, s.capturedRefreshOrUnset)
    }

    @Test fun `no capture at all still means leave the refresh alone`() {
        assertNull(PerAppRestoreState().capturedRefreshOrUnset)
    }

    @Test fun `the chain treats UNSET as already captured - a second game must not capture PULSE's own 120`() {
        val plan = ChainTransition.onSwitch(
            snapshotFan = null,
            snapshotRefresh = PerAppRestoreState(refreshWasUnset = true).capturedRefreshOrUnset,
            incoming = ChainTransition.Incoming(setsFan = false, setsRefresh = true),
        )
        assertFalse(plan.captureRefresh)
    }

    @Test fun `leaving the chain for a game that sets no refresh hands back UNSET`() {
        val plan = ChainTransition.onSwitch(null, RefreshRatePlan.UNSET_HZ, ChainTransition.Incoming(false, false))
        assertEquals(RefreshRatePlan.UNSET_HZ, plan.restoreRefresh)
    }

    @Test fun `the unset hand-back deletes exactly PULSE's two keys`() {
        assertEquals(
            "settings delete system peak_refresh_rate; settings delete system min_refresh_rate",
            RefreshRatePlan.UNSET_COMMAND,
        )
    }

    @Test fun `UNSET can never collide with a real panel rate`() {
        assertTrue(RefreshRatePlan.UNSET_HZ <= 0)
    }

    @Test fun `snapshots from older builds decode as 'not unset' and the flag round-trips`() {
        val old = json.decodeFromString<PerAppRestoreState>("""{"values":{"0":2227200},"refreshRateHz":120}""")
        assertFalse(old.refreshWasUnset)
        assertEquals(120, old.capturedRefreshOrUnset)
        val round = json.decodeFromString<PerAppRestoreState>(json.encodeToString(PerAppRestoreState(refreshWasUnset = true)))
        assertTrue(round.refreshWasUnset)
    }

    @Test fun `a 90 Hz rate saved by 1_19_6 is snapped onto a real panel mode before it is restored`() {
        assertEquals(120, RefreshRatePlan.snapSaved(90, listOf(60, 120)))
    }
}
