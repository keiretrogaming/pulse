package com.kei.pulse.model

import com.kei.pulse.data.AutoTuneController
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Executable sync guard for a constant mirrored across the module boundary.
 *
 * [SelfDiagnostics.SETTLE_WALL_PK] must equal the controller's private `CPU_CORE_WALL`
 * (AutoTuneController.kt) — the settle-stuck rule's "no engage evidence" bound IS the controller's
 * engage bound. `model/` cannot depend on `data/`, so the main-source mirror is a hand-kept comment;
 * this test (test sources may depend on `data/`) reads the private const via reflection and turns the
 * comment's promise into a failing build. The wall has been retuned before (65 -> 90 in the Megabonk
 * hunt) and the likelier future edit is on the controller side — the direction a comment can't guard:
 * if the wall moves without SETTLE_WALL_PK, latches legitimately engaged just under the new wall would
 * read as "stuck" and settle-stuck would false-fire (or go blind, in the other direction).
 */
class SettleWallSyncTest {

    @Test
    fun settleWallMirrorsControllerCpuCoreWall() {
        // A Kotlin companion `private const val` compiles to a private static field on the class.
        val field = AutoTuneController::class.java.getDeclaredField("CPU_CORE_WALL")
        field.isAccessible = true
        val controllerWall = field.getInt(null)
        assertEquals(
            "SelfDiagnostics.SETTLE_WALL_PK must mirror AutoTuneController.CPU_CORE_WALL — " +
                "update BOTH (and the settle-stuck fixture calibration) together",
            controllerWall,
            SelfDiagnostics.SETTLE_WALL_PK,
        )
    }
}
