package com.kei.pulse.data

import com.kei.pulse.model.CapMechanism
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The exact root commands are the executable spec — both shapes are hardware-proven, and a wrong one is
 * silent (a rejected `cmd game` prints an error nobody reads while the game runs uncapped). The A13 path
 * exists at all because "Android 13 has no per-app fps cap" was a SYNTAX error, not a missing capability:
 * `cmd game -h` on the A13 RP6 lists `set --mode [2|3] --fps [...]`, and the working path is the
 * `game_overlay` intervention. `set --mode 1` — what PULSE shipped as its clear — is INVALID syntax there
 * and cleared nothing for 13 days while logging its own failure text at INFO.
 */
class FrameLimiterTest {

    private val pkg = "com.unknownworlds.subnautica"

    // ── Command shapes ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `A15 Odin uses the custom game mode with an fps override`() {
        assertEquals(
            listOf("cmd game set --mode 4 --fps 40 $pkg"),
            FrameLimiter.capCommands(CapMechanism.GAME_MODE_CUSTOM, pkg, 40),
        )
        assertEquals(
            listOf("cmd game set --mode 1 $pkg"),
            FrameLimiter.clearCommands(CapMechanism.GAME_MODE_CUSTOM, pkg),
        )
    }

    @Test
    fun `A13 also sends the shell override — an app can forbid the game_overlay fps (2026-11-21, Thor)`() {
        // DroidDeck 0.7.1's game_mode_config: allowGameFpsOverride=false. The overlay entry was ignored (no modes, the game
        // ran 113-120 fps under a 60 cap); `cmd game set --mode 2 --fps 30` registered Fps:30, set SurfaceFlinger's
        // frameRateOverride and paced a flat 30.0; `cmd game reset` removed it. Only A13 has this step.
        val pkg = "com.droiddeck.launcher"
        // the Thor (shellOverride): the override after the overlay, and the clear starts with the reset
        assertEquals("cmd game set --mode 2 --fps 60 $pkg", FrameLimiter.overrideCommand(CapMechanism.GAME_MODE_OVERLAY, pkg, 60, shellOverride = true))
        assertEquals(
            listOf("cmd game reset $pkg", "cmd game mode standard $pkg", "device_config delete game_overlay $pkg"),
            FrameLimiter.clearCommands(CapMechanism.GAME_MODE_OVERLAY, pkg, shellOverride = true),
        )
        assertEquals(null, FrameLimiter.overrideCommand(CapMechanism.GAME_MODE_CUSTOM, pkg, 60, shellOverride = true))
        assertEquals(null, FrameLimiter.overrideCommand(CapMechanism.GAME_MODE_OVERLAY, pkg, 0, shellOverride = true))
        // every other device (the RP6 shares the A13 mechanism): no override, the original clear — byte for byte
        assertEquals(null, FrameLimiter.overrideCommand(CapMechanism.GAME_MODE_OVERLAY, pkg, 60))
        // a non-game refuses it — and IS recognised as a refusal (the caller downgrades it to a warning)
        assertTrue(FrameLimiter.isRejection("Game mode: 2 not supported by com.android.settings"))
    }

    @Test
    fun `A13 uses the game_overlay intervention — ORDER IS LOAD-BEARING`() {
        // The device_config entry is what makes mode 2 "supported": a bare `cmd game mode` REFUSES a
        // package with no game-mode config, so the put must come first.
        assertEquals(
            listOf(
                "device_config put game_overlay $pkg 'mode=2,fps=30'",
                "cmd game mode performance $pkg",
            ),
            FrameLimiter.capCommands(CapMechanism.GAME_MODE_OVERLAY, pkg, 30),
        )
        // Clearing reverses it: DEACTIVATE first, then delete the config. Deleting while mode 2 is still
        // active leaves the intervention applied with nothing left to describe it.
        assertEquals(
            listOf(
                "cmd game mode standard $pkg",
                "device_config delete game_overlay $pkg",
            ),
            FrameLimiter.clearCommands(CapMechanism.GAME_MODE_OVERLAY, pkg),
        )
    }

    @Test
    fun `NONE hardware emits no commands at all — never a speculative persistent write`() {
        assertEquals(emptyList<String>(), FrameLimiter.capCommands(CapMechanism.NONE, pkg, 60))
        assertEquals(emptyList<String>(), FrameLimiter.clearCommands(CapMechanism.NONE, pkg))
    }

    @Test
    fun `a blank package or non-positive fps emits nothing`() {
        assertEquals(emptyList<String>(), FrameLimiter.capCommands(CapMechanism.GAME_MODE_CUSTOM, "", 60))
        assertEquals(emptyList<String>(), FrameLimiter.capCommands(CapMechanism.GAME_MODE_CUSTOM, pkg, 0))
        assertEquals(emptyList<String>(), FrameLimiter.capCommands(CapMechanism.GAME_MODE_OVERLAY, "   ", 60))
        assertEquals(emptyList<String>(), FrameLimiter.clearCommands(CapMechanism.GAME_MODE_OVERLAY, ""))
    }

    @Test
    fun `package names are sanitised before reaching the shell`() {
        val nasty = "com.evil; rm -rf /data"
        for (m in listOf(CapMechanism.GAME_MODE_CUSTOM, CapMechanism.GAME_MODE_OVERLAY)) {
            for (cmd in FrameLimiter.capCommands(m, nasty, 60) + FrameLimiter.clearCommands(m, nasty)) {
                assertFalse(cmd, cmd.contains(";"))
                assertFalse(cmd, cmd.contains("rm -rf"))
                assertFalse(cmd, cmd.contains(" /data"))
            }
        }
    }

    // ── Reply parsing ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun `applied fps is token-anchored on both reply shapes`() {
        assertEquals(60, FrameLimiter.parseAppliedFps("fps-override: 60"))
        assertEquals(30, FrameLimiter.parseAppliedFps("mode=2,fps=30"))
        assertNull(FrameLimiter.parseAppliedFps(null))
        assertNull(FrameLimiter.parseAppliedFps(""))
        assertNull(FrameLimiter.parseAppliedFps("Invalid game mode: 1"))
    }

    @Test
    fun `never a bare first-number grab — the Odin reply contains a decoy zero`() {
        // The real A15 reply carries ``user `0``` ahead of the value; grabbing the first integer reports a
        // successfully-applied 0 fps. This is the false positive that makes a broken cap look healthy.
        assertEquals(40, FrameLimiter.parseAppliedFps("Set game mode for user `0` package `x` to `4` fps-override: 40"))
    }

    // ── Failure classification (the defect that hid a 13-day-old bug) ──────────────────────────────

    @Test
    fun `the exact reply that was logged as SUCCESS thirteen times is a rejection`() {
        assertTrue(FrameLimiter.isRejection("Invalid game mode: 1"))
    }

    @Test
    fun `known firmware refusals are rejections`() {
        for (reply in listOf(
            "Invalid game mode: 1",
            "Error: package not found",
            "usage: cmd game [subcommand]",
            "Game mode is not supported for package com.x",
            "java.lang.SecurityException: no permission",
            "Failed to put property",
            "Permission denied",
            "No such file or directory",
        )) {
            assertTrue(reply, FrameLimiter.isRejection(reply))
        }
    }

    @Test
    fun `a silent or echoing reply is NOT a rejection — most successful writes print nothing`() {
        // RootSupport already reports genuine PServer failures (health streak + a rate-limited PulseLog.e);
        // a blank reply here is the NORMAL shape of a successful write. Treating it as failure would make
        // this log cry wolf on every apply, which is as useless as the silence it replaces.
        assertFalse(FrameLimiter.isRejection(null))
        assertFalse(FrameLimiter.isRejection(""))
        assertFalse(FrameLimiter.isRejection("   "))
        assertFalse(FrameLimiter.isRejection("fps-override: 60"))
        assertFalse(FrameLimiter.isRejection("mode=2,fps=30"))
    }

    @Test
    fun `deleting an already-absent key is NOT a rejection — it is the end state we wanted`() {
        // Observed live on the Thor 2026-07-24: `cmd game mode standard` clears the game_overlay config
        // itself, so the follow-up `device_config delete` replies "Failed to delete <pkg> from game_overlay"
        // on a clear that fully SUCCEEDED (list empty, frameRateOverride gone). Matching the generic
        // \bfailed\b there would fire "the game MAY STAY frame-capped" every single game exit — a log that
        // cries wolf is as useless as the silence it replaced.
        assertFalse(FrameLimiter.isRejection("Failed to delete $pkg from game_overlay"))
        // …but a failed WRITE is still a real failure: the cap did not land.
        assertTrue(FrameLimiter.isRejection("Failed to put property"))
    }

    @Test
    fun `a package name that merely embeds a marker word is not a rejection`() {
        assertFalse(FrameLimiter.isRejection("mode=2,fps=30 com.errorgames.title"))
        assertFalse(FrameLimiter.isRejection("fps-override: 60 com.invalidate.app"))
    }

    // ── The invariant ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun `every mechanism that can cap can also clear — a cap with no clear is a persistent bug`() {
        // The 2026-07-11 dev build wrote a device_config cap whose clear path did not exist in the build
        // that followed it; the intervention then outlived a full rollback. Pairing is the invariant.
        for (m in CapMechanism.entries) {
            val caps = FrameLimiter.capCommands(m, pkg, 60)
            val clears = FrameLimiter.clearCommands(m, pkg)
            assertEquals("mechanism $m", caps.isEmpty(), clears.isEmpty())
        }
    }

    // --- send a cap only when it changes within a session (Odin 2026-11-14: a re-sent identical cap re-paced Nine Kings) ---

    @Test
    fun `the first cap of a session is always sent`() {
        assertTrue(FrameLimiter.needsSend(sentThisSession = null, wanted = 60))
        assertTrue(FrameLimiter.needsSend(sentThisSession = null, wanted = FrameLimiter.CLEARED))
    }

    @Test
    fun `an identical cap is not re-sent on a live bias or park edit`() {
        assertFalse(FrameLimiter.needsSend(sentThisSession = 60, wanted = 60))
        assertFalse(FrameLimiter.needsSend(FrameLimiter.CLEARED, FrameLimiter.CLEARED))
    }

    @Test
    fun `a changed target, or a switch between capped and uncapped, is sent`() {
        assertTrue(FrameLimiter.needsSend(60, 40))
        assertTrue(FrameLimiter.needsSend(60, FrameLimiter.CLEARED))
        assertTrue(FrameLimiter.needsSend(FrameLimiter.CLEARED, 30))
    }
}
