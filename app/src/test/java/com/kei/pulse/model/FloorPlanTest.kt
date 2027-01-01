package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The floor contract, pinned against the field report that motivated it (GitHub #24 / #26): on an Odin 3
 * the GPU floor chip read 50 % while `min_pwrlevel` read 13 (160 MHz) instead of 8 (525 MHz).
 */
class FloorPlanTest {

    /**
     * A 14-level Adreno table shaped like the reporter's device. Three entries are the reporter's own
     * anchors — level 13 = 160 MHz, level 8 = 525 MHz, level 6 = 660 MHz; the rest are illustrative.
     */
    private val gpu = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID,
        policyPath = "/sys/class/kgsl/kgsl-3d0",
        scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
        currentMaxFreq = 1_100_000,
        selectableMaxFreq = 1_100_000,
        observedMaxFreq = 1_100_000,
        minFreq = 160_000,
        supportedFrequencies = listOf(
            160_000, 220_000, 285_000, 350_000, 443_000, 525_000, 578_000,
            660_000, 734_000, 800_000, 890_000, 960_000, 1_050_000, 1_100_000,
        ),
    )

    // --- level math (must agree with the apply script) ---

    @Test fun `the reported anchors map to the levels read off the node`() {
        assertEquals(13, FloorPlan.levelForFreq(gpu, 160_000))
        assertEquals(8, FloorPlan.levelForFreq(gpu, 525_000))
        assertEquals(6, FloorPlan.levelForFreq(gpu, 660_000))
        assertEquals(0, FloorPlan.levelForFreq(gpu, 1_100_000))
        assertEquals(13, FloorPlan.slowestLevel(gpu))
    }

    @Test fun `a 50 percent floor is level 8 - the value the chip restored for the reporter`() {
        assertEquals(8, FloorPlan.gpuFloorLevel(gpu, 50))
    }

    @Test fun `a cleared floor is the slowest level`() {
        assertEquals(13, FloorPlan.gpuFloorLevel(gpu, 0))
        assertEquals(13, FloorPlan.gpuFloorLevel(gpu, -5))
    }

    // --- the pin owed after an apply ---

    @Test fun `GitHub 24 - a floor still shown as set is re-pinned after an apply widened it`() {
        // The Power Target slider applies caps with the GPU left at full range (cap level 0). Before the
        // fix nothing re-pinned, so the node stayed at 13 while the chip said 50 %.
        val pin = FloorPlan.gpuPin(FloorPlan.Held(gpuFloorPercent = 50), gpu, capLevel = 0)
        assertEquals(FloorPlan.GpuPin.Floor(8), pin)
    }

    @Test fun `no side control set means no extra write`() {
        assertEquals(FloorPlan.GpuPin.None, FloorPlan.gpuPin(FloorPlan.Held.NONE, gpu, capLevel = 0))
        assertFalse(FloorPlan.Held.NONE.any)
    }

    @Test fun `the lock outranks the floor`() {
        val pin = FloorPlan.gpuPin(FloorPlan.Held(gpuLocked = true, gpuFloorPercent = 50), gpu, capLevel = 3)
        assertEquals(FloorPlan.GpuPin.LockToCap, pin)
    }

    @Test fun `a floor is never faster than the cap`() {
        // Cap at 525 MHz (level 8), floor asks for 75 % (~825 MHz, level 4). Pinning 4 would make the
        // kernel raise the cap to satisfy it; the floor clamps to the cap instead.
        val pin = FloorPlan.gpuPin(FloorPlan.Held(gpuFloorPercent = 75), gpu, capLevel = 8)
        assertEquals(FloorPlan.GpuPin.Floor(8), pin)
    }

    @Test fun `a floor that resolves to the slowest level is no pin at all`() {
        // 10 % of 1100 MHz is nearest to 160 MHz = level 13 = exactly what the apply already wrote.
        assertEquals(FloorPlan.GpuPin.None, FloorPlan.gpuPin(FloorPlan.Held(gpuFloorPercent = 10), gpu, capLevel = 0))
    }

    @Test fun `no GPU or an empty table never pins`() {
        val held = FloorPlan.Held(gpuLocked = true, gpuFloorPercent = 50)
        assertEquals(FloorPlan.GpuPin.None, FloorPlan.gpuPin(held, null, capLevel = 0))
        assertEquals(
            FloorPlan.GpuPin.None,
            FloorPlan.gpuPin(held, gpu.copy(supportedFrequencies = emptyList()), capLevel = 0),
        )
    }

    @Test fun `an unknown cap level leaves the floor unclamped`() {
        assertEquals(
            FloorPlan.GpuPin.Floor(8),
            FloorPlan.gpuPin(FloorPlan.Held(gpuFloorPercent = 50), gpu, capLevel = null),
        )
    }

    // --- game-exit hand-back ---

    @Test fun `GitHub 24 - leaving a game puts the captured floor back`() {
        // Entry captured level 8; the restore apply re-wrote the caps and widened the floor to 13.
        assertEquals(8, FloorPlan.gpuRestoreLevel(capturedMinLevel = 8, restoredCapLevel = 0, gpu = gpu))
    }

    @Test fun `a vendor default floor is handed back too`() {
        // The reporter read level 6 (660 MHz) on a freshly booted, untuned device.
        assertEquals(6, FloorPlan.gpuRestoreLevel(capturedMinLevel = 6, restoredCapLevel = 0, gpu = gpu))
    }

    @Test fun `a pre-game state with no floor needs no write`() {
        assertNull(FloorPlan.gpuRestoreLevel(capturedMinLevel = 13, restoredCapLevel = 0, gpu = gpu))
    }

    @Test fun `nothing captured means nothing restored`() {
        assertNull(FloorPlan.gpuRestoreLevel(capturedMinLevel = null, restoredCapLevel = 0, gpu = gpu))
        assertNull(FloorPlan.gpuRestoreLevel(capturedMinLevel = 8, restoredCapLevel = 0, gpu = null))
    }

    @Test fun `a restored GPU lock comes back as min equals max`() {
        // Locked at level 5 pre-game: captured min 5, restored cap 5, so write 5.
        assertEquals(5, FloorPlan.gpuRestoreLevel(capturedMinLevel = 5, restoredCapLevel = 5, gpu = gpu))
    }

    @Test fun `the restored floor is clamped to the restored cap and to the table`() {
        assertEquals(8, FloorPlan.gpuRestoreLevel(capturedMinLevel = 4, restoredCapLevel = 8, gpu = gpu))
        assertNull(
            "a garbage captured level past the table is no floor",
            FloorPlan.gpuRestoreLevel(capturedMinLevel = 99, restoredCapLevel = 0, gpu = gpu),
        )
        assertEquals(0, FloorPlan.gpuRestoreLevel(capturedMinLevel = -3, restoredCapLevel = null, gpu = gpu))
    }

    // --- who owns the clocks ---

    @Test fun `ambient flags are in force only while AutoTDP is not the global default`() {
        assertEquals(
            FloorPlan.Held(gpuLocked = false, gpuFloorPercent = 50, cpuFloorPercent = 30),
            FloorPlan.ambientHeld(false, 50, 30, autoTdpDefaultEnabled = false),
        )
        // AutoTDP default ON releases the manual caps; the saved flags are remembered, not applied.
        assertEquals(FloorPlan.Held.NONE, FloorPlan.ambientHeld(true, 50, 30, autoTdpDefaultEnabled = true))
    }

    // --- CPU floor: only re-raised when the apply (or a reboot) actually lost it ---

    @Test fun `a normal apply leaves the CPU floor alone`() {
        assertFalse(FloorPlan.cpuFloorOwed(FloorPlan.Held(cpuFloorPercent = 30), applyWasReset = false, afterReboot = false))
    }

    @Test fun `a reset apply or a reboot owes the CPU floor back`() {
        val held = FloorPlan.Held(cpuFloorPercent = 30)
        assertTrue(FloorPlan.cpuFloorOwed(held, applyWasReset = true, afterReboot = false))
        assertTrue(FloorPlan.cpuFloorOwed(held, applyWasReset = false, afterReboot = true))
    }

    @Test fun `no CPU floor set is never owed`() {
        assertFalse(FloorPlan.cpuFloorOwed(FloorPlan.Held(gpuFloorPercent = 50), applyWasReset = true, afterReboot = true))
    }

    // --- the readback expectation ---

    @Test fun `the expected node value follows the pin`() {
        assertEquals(8, FloorPlan.expectedMinLevel(FloorPlan.GpuPin.Floor(8), gpu, capLevel = 0))
        assertEquals(13, FloorPlan.expectedMinLevel(FloorPlan.GpuPin.None, gpu, capLevel = 0))
        assertEquals(5, FloorPlan.expectedMinLevel(FloorPlan.GpuPin.LockToCap, gpu, capLevel = 5))
        assertNull(FloorPlan.expectedMinLevel(FloorPlan.GpuPin.LockToCap, gpu, capLevel = null))
    }

    // --- Held is built from both sources of side-control truth ---

    @Test fun `Held mirrors the live side controls and the saved Custom tuning`() {
        val live = SideControlState.CLEARED.copy(gpuLocked = true, gpuFloorPercent = 40, cpuFloorPercent = 30)
        assertEquals(FloorPlan.Held(true, 40, 30), FloorPlan.Held.of(live))
        val saved = CustomTuning(gpuLocked = false, gpuFloorPercent = 50, cpuFloorPercent = 0)
        assertEquals(FloorPlan.Held(false, 50, 0), FloorPlan.Held.of(saved))
        assertTrue(FloorPlan.Held.of(saved).any)
        assertFalse(FloorPlan.Held.of(SideControlState.CLEARED).any)
    }

    // --- the chip label is the clock the floor really pins (GitHub #33) ---

    @Test fun `each floor chip resolves to the clock the node will hold`() {
        assertEquals(525_000, FloorPlan.gpuFloorKhz(gpu, 50))
        // 75 % of 1100 MHz = 825 MHz; the nearest step on this table is 800 MHz.
        assertEquals(800_000, FloorPlan.gpuFloorKhz(gpu, 75))
        // The label and the apply share one mapping — the clock IS the level the apply pins.
        assertEquals(
            gpu.supportedFrequencies[gpu.supportedFrequencies.lastIndex - FloorPlan.gpuFloorLevel(gpu, 25)],
            FloorPlan.gpuFloorKhz(gpu, 25),
        )
    }

    @Test fun `Off and an empty table have no clock to show`() {
        assertNull(FloorPlan.gpuFloorKhz(gpu, 0))
        assertNull(FloorPlan.gpuFloorKhz(gpu.copy(supportedFrequencies = emptyList()), 50))
    }

    // --- what leaving a game must give back (independent review, 2026-12-21) ---

    @Test fun `a game that only raised a CPU floor still gives it back`() {
        assertTrue(FloorPlan.releaseOwed(emptyMap(), FloorPlan.GpuPin.None, cpuFloorRaised = true))
        assertTrue(FloorPlan.releaseOwed(mapOf(0 to 1), FloorPlan.GpuPin.None, false))
        assertFalse(FloorPlan.releaseOwed(emptyMap(), FloorPlan.GpuPin.None, false))
    }

    @Test fun `a tier drops only a CPU floor PULSE holds, never the vendor's own`() {
        assertTrue(FloorPlan.tierDropsCpuFloor(FloorPlan.ambientHeld(false, 0, 40, autoTdpDefaultEnabled = false)))
        assertFalse("remembered, not held", FloorPlan.tierDropsCpuFloor(FloorPlan.ambientHeld(false, 0, 40, autoTdpDefaultEnabled = true)))
        assertFalse(FloorPlan.tierDropsCpuFloor(FloorPlan.Held.NONE))
    }

    // --- the vendor's launch boost landing inside PULSE's own write (Thor, 2026-12-21) ---
    // PULSE keeps min_pwrlevel read-only. The Thor's boost wrote 0 (top speed) in the instant PULSE had it open, and the
    // lock then kept it: the GPU could not slow down until PULSE's next apply, or a reboot with PULSE off.

    private fun node(vararg boosts: Int?): Pair<() -> Int?, (Int) -> Unit> {
        val pending = ArrayDeque(boosts.toList()) // what the vendor leaves behind after each of our writes (null = nothing)
        var value: Int? = pending.removeFirst()
        return Pair({ value }, { level -> value = pending.removeFirstOrNull() ?: level })
    }

    private val slowest = gpu.supportedFrequencies.lastIndex

    @Test fun `the level an apply must leave is the slowest one, or the pin`() {
        assertEquals(slowest, FloorPlan.expectedMinLevel(FloorPlan.GpuPin.None, gpu, capLevel = 0))
        assertEquals(5, FloorPlan.expectedMinLevel(FloorPlan.GpuPin.Floor(5), gpu, capLevel = 0))
        assertEquals(3, FloorPlan.expectedMinLevel(FloorPlan.GpuPin.LockToCap, gpu, capLevel = 3))
    }

    @Test fun `a boost caught in the write is written over`() {
        val (read, write) = node(0)
        assertEquals(slowest, FloorPlan.settleMinLevel(slowest, read, write))
    }

    @Test fun `even when it lands twice`() {
        val (read, write) = node(0, 0)
        assertEquals(slowest, FloorPlan.settleMinLevel(slowest, read, write))
    }

    @Test fun `a right or unreadable node is not written`() {
        var writes = 0
        assertEquals(slowest, FloorPlan.settleMinLevel(slowest, { slowest }, { writes++ }))
        assertNull(FloorPlan.settleMinLevel(slowest, { null }, { writes++ }))
        assertEquals(0, writes)
    }

    @Test fun `a kernel that keeps its own value is not fought`() {
        var writes = 0
        assertEquals(2, FloorPlan.settleMinLevel(slowest, { 2 }, { writes++ }))
        assertTrue("$writes writes", writes in 1..3)
    }
}
