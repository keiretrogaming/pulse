package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A game-exit restore must never put the fan back into PULSE's manual passthrough with nothing driving it. */
class SnapshotFanRestoreTest {

    private val smart = 4
    private val sport = 5
    private val passthrough = SnapshotFanRestore.MANUAL_PASSTHROUGH

    @Test fun `with no PULSE fan mode set, the captured vendor mode is restored exactly`() {
        // The system tile owns the fan then: a game's own fan hands back to what the user had before the game.
        assertEquals(sport, SnapshotFanRestore.modeToWrite(snapshotFan = sport, managedFanMode = null, releaseMode = smart))
        assertEquals(smart, SnapshotFanRestore.modeToWrite(snapshotFan = smart, managedFanMode = null, releaseMode = smart))
    }

    @Test fun `with a PULSE fan mode set, an exit writes nothing - PULSE puts its own mode back`() {
        // Odin 3, 2026-11-26: the global Custom fan was resting on Smart (cool chip) when a game started, so every
        // exit wrote Smart (through Silent) and Custom re-engaged a moment later: the system fan tile flipped to
        // Smart for nothing.
        assertNull(SnapshotFanRestore.modeToWrite(smart, managedFanMode = passthrough, releaseMode = smart))
        assertNull(SnapshotFanRestore.modeToWrite(sport, managedFanMode = passthrough, releaseMode = smart))
        assertNull(SnapshotFanRestore.modeToWrite(smart, managedFanMode = sport, releaseMode = smart))
    }

    @Test fun `passthrough with the global Custom fan still set is left to PULSE's own loop`() {
        // Odin 2026-11-14: restored=…fan=6 after an install-restart, then a fan-strand alert.
        assertNull(SnapshotFanRestore.modeToWrite(passthrough, managedFanMode = passthrough, releaseMode = smart))
    }

    @Test fun `passthrough with a different global fan mode set is left to the arbiter too`() {
        assertNull(SnapshotFanRestore.modeToWrite(passthrough, managedFanMode = sport, releaseMode = smart))
    }

    @Test fun `passthrough with no PULSE fan mode set any more goes to the release mode, never to passthrough`() {
        assertEquals(smart, SnapshotFanRestore.modeToWrite(passthrough, managedFanMode = null, releaseMode = smart))
    }

    @Test fun `nothing captured writes nothing`() {
        assertNull(SnapshotFanRestore.modeToWrite(null, managedFanMode = null, releaseMode = smart))
    }
}
