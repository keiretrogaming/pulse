package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoTdpNoteTest {
    @Test fun `nothing to say while the limit holds and the device is fine`() {
        assertNull(AutoTdpNote.text(thermalProtecting = false, overPowerLimit = false, drawW = 9.6f, limitW = 11f, targetFps = 60))
    }

    @Test fun `a small overshoot at a solid 60 says nothing - Queen's normal city, 12-12_5 W on Efficient`() {
        // user feedback 2026-11-23: "needs 12 W, limit 11 W, try 40 fps" while it held a solid 60 at 12.5 W is nagging
        assertNull(AutoTdpNote.text(thermalProtecting = false, overPowerLimit = true, drawW = 12.5f, limitW = 11f, targetFps = 60))
        assertNull(AutoTdpNote.text(thermalProtecting = false, overPowerLimit = true, drawW = 13.6f, limitW = 11f, targetFps = 60))
    }

    @Test fun `a big overshoot states the draw and the mode's limit and suggests 40 fps`() {
        // user, 2026-11-24: "NEEDS 13 W · LIMIT 8.3 W" made no sense — "needs" was a guess (it is what the device draws with
        // every lever PULSE may trim at its floor) and 8.3 was a heat-cut number the user never chose
        assertEquals(
            "19 W · OVER 11 W · TRY 40 FPS",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = true, drawW = 18.6f, limitW = 11f, targetFps = 60),
        )
        assertEquals(
            "16 W · OVER 12.5 W · TRY 40 FPS",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = true, drawW = 16.4f, limitW = 12.5f, targetFps = 60),
        )
    }

    @Test fun `the heat-cut budget never stands in for the mode's limit`() {
        // 13 W against Efficient's 11 W at a solid 60 is the small overshoot the user asked not to be nagged about
        assertNull(AutoTdpNote.text(thermalProtecting = false, overPowerLimit = true, drawW = 13f, limitW = 11f, targetFps = 60, budgetW = 8.3f))
    }

    @Test fun `no 40 fps tip when the target is already 40 or lower`() {
        assertEquals(
            "15 W · OVER 11 W",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = true, drawW = 14.8f, limitW = 11f, targetFps = 40),
        )
    }

    @Test fun `a flag without a real overshoot (draw back under) says nothing`() {
        assertNull(AutoTdpNote.text(thermalProtecting = false, overPowerLimit = true, drawW = 10.2f, limitW = 11f, targetFps = 60))
    }

    @Test fun `a held budget that costs frames says so and suggests 40 fps`() {
        // THERMAL_BUDGET (2026-11-24): the draw is HELD at the limit, so the overshoot note can't fire — the honest line is
        // the cap's cost, with the heat-cut budget's real number when heat has lowered it
        assertEquals(
            "CAPPED AT 11 W · TRY 40 FPS",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = false, drawW = 11f, limitW = 11f, targetFps = 60, budgetCapping = true),
        )
        assertEquals(
            "HOT · CAPPED AT 9.5 W · TRY 40 FPS",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = false, drawW = 9.5f, limitW = 11f, targetFps = 60, budgetCapping = true, budgetW = 9.5f),
        )
        assertEquals(
            "CAPPED AT 11 W",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = false, drawW = 11f, limitW = 11f, targetFps = 40, budgetCapping = true),
        )
        assertEquals(
            "COOLING · DEVICE OVERHEATING",
            AutoTdpNote.text(thermalProtecting = true, overPowerLimit = false, drawW = 11f, limitW = 11f, targetFps = 60, budgetCapping = true),
        )
    }

    @Test fun `overheating outranks the watt note`() {
        assertEquals(
            "COOLING · DEVICE OVERHEATING",
            AutoTdpNote.text(thermalProtecting = true, overPowerLimit = true, drawW = 19f, limitW = 11f, targetFps = 60),
        )
    }

    @Test fun `a target the game does not hold is said plainly, with the fps it runs at`() {
        assertEquals(
            "40 FPS NOT HOLDING · RUNS AT 60",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = false, drawW = 4f, limitW = 11f, targetFps = 40, runsAtFps = 60),
        )
    }

    @Test fun `overheating still comes first`() {
        assertEquals(
            "COOLING · DEVICE OVERHEATING",
            AutoTdpNote.text(thermalProtecting = true, overPowerLimit = false, drawW = 4f, limitW = 11f, targetFps = 40, runsAtFps = 60),
        )
    }

    @Test fun `Quick Access says what the game does and which target would hold`() {
        // Loop Hero on the Thor: 40 ran at 60, 30 held a flat 33.3 ms (measured 2026-12-21)
        assertEquals("This game isn't holding 40. It runs at 60. Try 30.", AutoTdpNote.holdHint(40, 60, listOf(30, 40, 60, 120)))
    }

    @Test fun `with no target that would hold it only states the fact`() {
        assertEquals("This game isn't holding 60. It runs at 75.", AutoTdpNote.holdHint(60, 75, listOf(30, 40, 60, 120)))
        assertEquals("This game isn't holding 30. It runs at 60.", AutoTdpNote.holdHint(30, 60, listOf(30, 60)))
    }

    @Test fun `no hint while the target holds`() {
        assertNull(AutoTdpNote.holdHint(60, null, listOf(30, 60)))
    }

    @Test fun `a game running ABOVE its target is said before the watt limit`() {
        // both at once: "capped at 11 W, try 40 fps" would be wrong advice to someone whose 40 is being ignored
        assertEquals(
            "40 FPS NOT HOLDING · RUNS AT 60",
            AutoTdpNote.text(thermalProtecting = false, overPowerLimit = false, drawW = 11f, limitW = 11f, targetFps = 40, budgetCapping = true, runsAtFps = 60),
        )
    }
}
